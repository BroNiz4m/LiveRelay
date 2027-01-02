package app.liverelay.core.monitor

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random

enum class Phase(val label: String) {
    IDLE("Disconnected"), CHECKING("Checking"), WAITING("Not live, waiting"), NOT_LIVE("Not live"), NO_USER("User not found"),
    CONNECTING("Connecting"), CONNECTED("Recording"), RECONNECTING("Reconnecting"), ENDED("LIVE ended"), FAILED("Connection failed");
    val active get() = this in setOf(CHECKING, WAITING, CONNECTING, CONNECTED, RECONNECTING)
}

data class MonitorState(
    val phase: Phase = Phase.IDLE, val username: String? = null, val sessionId: String? = null, val roomId: String? = null,
    val detail: String? = null, val attempt: Int = 0, val retryAt: Long? = null, val connectedSince: Long? = null, val paused: Boolean = false,
    /** Estimated TikTok clock minus this device's clock. */
    val serverOffset: Long = 0,
) {
    /** A LIVE is being recorded, or was until a moment ago and is being reached again. Waiting for one to start is not that. */
    val recording get() = sessionId != null && phase in setOf(Phase.CONNECTING, Phase.CONNECTED, Phase.RECONNECTING)
}

data class MonitorConfig(
    val backoffMs: List<Long> = listOf(2_000, 4_000, 8_000, 16_000, 32_000, 60_000),
    val waitPollMs: Long = 45_000, val batchMs: Long = 250, val batchSize: Int = 200,
    /** Kept below the 1,500 requests a day of Euler Stream's free plan. */
    val dailySignBudget: Int = 1_000, val budgetPauseMs: Long = 600_000, val aliveMs: Long = 5_000, val stableMs: Long = 60_000,
)

/** Keeps one LIVE monitored: look up, connect, store, reconnect. Identical on Android and Windows. */
class Monitor(
    private val store: LiveStore, private val connector: LiveConnector, private val scope: CoroutineScope,
    private val diag: Diagnostics, private val config: MonitorConfig = MonitorConfig(), private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(MonitorState())
    val state: StateFlow<MonitorState> = _state

    /** Events just received live by this device: the only source of alerts. Never contains recovered or historic events. */
    private val _live = MutableSharedFlow<CanonicalEvent>(extraBufferCapacity = 4096)
    val live: SharedFlow<CanonicalEvent> = _live

    private var job: Job? = null
    val serverNow: Long get() = clock() + _state.value.serverOffset

    @Synchronized fun start(username: String, waitForLive: Boolean = false) {
        val name = cleanUsername(username) ?: run { _state.value = MonitorState(Phase.FAILED, username, detail = "That is not a valid TikTok username"); return }
        val previous = job; wait = waitForLive
        store.addRecentUser(name)
        store.putSetting(INTENT, name)
        _state.value = MonitorState(Phase.CHECKING, name)
        job = scope.launch { previous?.cancelAndJoin(); run(name) }
    }
    @Volatile private var wait = false
    /** Changes the choice made at [start]. Counts at once, also for a check that is already running. */
    fun waitForLive(on: Boolean) { wait = on }

    /** Stops because the user asked. An update or a crash does not call this, so monitoring resumes afterwards. */
    suspend fun stop() {
        store.putSetting(INTENT, null)
        halt()
        _state.update { MonitorState(Phase.IDLE, it.username, it.sessionId) }
    }

    /** Stops without forgetting that monitoring was wanted: used right before installing an update. */
    suspend fun halt(reason: String = "USER") { stopReason = reason; val j = synchronized(this) { job.also { job = null } }; j?.cancelAndJoin(); stopReason = "USER"; _state.update { it.copy(phase = Phase.IDLE, connectedSince = null, retryAt = null) } }
    @Volatile private var stopReason = "USER"

    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** The device has a network again: do not sit out the rest of the waiting time. Never shortens a wait that a server asked for. */
    fun networkBack() { wake.trySend(Unit) }
    @Volatile private var connection: Job? = null
    @Volatile private var requested: Job? = null
    fun reconnect() {
        check(state.value.recording) { "No active monitor" }
        connection?.let { requested = it; it.cancel() }
        networkBack()
    }

    /** Continues after a restart, crash or update if monitoring was running before. */
    fun resumeIfWanted(waitForLive: Boolean = false, restoring: (List<String>) -> Unit = {}): Boolean {
        val interrupted = store.closeInterruptedSpans()
        if (interrupted.isNotEmpty()) restoring(interrupted)
        interrupted.forEach { id ->
            store.session(id)?.takeIf { it.status == LiveStore.ACTIVE }?.let { store.setStatus(id, LiveStore.INTERRUPTED) }
            store.reprocess(id, Normalizer(store.deviceId), 1_000)
        }
        val name = store.setting(INTENT) ?: return false
        diag.info("monitor", "Resuming @$name after restart")
        start(name, waitForLive)
        return true
    }

    /** Asks once whether a LIVE that is not recorded any more is still running. If not, it is marked as over. Null: no answer. */
    suspend fun stillOn(s: app.liverelay.db.Session): Boolean? {
        if (_state.value.phase.active) return null
        val room = try { when (val l = connector.lookup(s.streamer_handle)) { is Lookup.Live -> l.room.roomId; Lookup.NotLive -> null; Lookup.NoSuchUser -> return null } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { diag.info("monitor", "Is the LIVE over? No answer: ${e.message}"); return null }
        if (_state.value.phase.active) return null   // Connect was pressed meanwhile and finds out by itself
        store.settle(s.streamer_handle, room); return room == s.room_id
    }

    private suspend fun run(username: String) {
        var room: Room? = null
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            if (signsToday() >= config.dailySignBudget) {
                diag.warn("monitor", "Daily signing budget of ${config.dailySignBudget} used")
                pause(attempt, "Daily connection budget used", config.budgetPauseMs); continue
            }
            try {
                val found = try { connector.lookup(username) } catch (e: ConnectorException) {
                    // Losing the lookup must not lose a LIVE we already know.
                    room?.let { diag.warn("monitor", "Lookup failed (${e.message}); reusing known room"); Lookup.Live(it) } ?: throw e
                }
                when (found) {
                    Lookup.NoSuchUser -> { set(Phase.NO_USER, username); store.putSetting(INTENT, null); return }
                    Lookup.NotLive -> {
                        store.settle(username, null)
                        if (room != null) { finish(username); if (!wait) return; room = null; attempt = 0 }
                        if (!wait) { store.putSetting(INTENT, null); set(Phase.NOT_LIVE, username); if (!wait) return; store.putSetting(INTENT, username) }
                        _state.value = MonitorState(Phase.WAITING, username, retryAt = clock() + config.waitPollMs)
                        delay(config.waitPollMs); continue
                    }
                    is Lookup.Live -> {
                        store.settle(username, found.room.roomId)
                        room = found.room
                    }
                }
                val sessionId = store.openSession(room.roomId, username, room.streamerId, room.title, room.startedAt)
                _state.update { it.copy(phase = if (attempt == 0) Phase.CONNECTING else Phase.RECONNECTING, sessionId = sessionId, roomId = room.roomId, retryAt = null, paused = false) }
                val began = clock()
                val ended = streamOnce(room, sessionId)
                if (ended == ControlAction.ENDED) { finish(username); if (!wait) return; room = null; attempt = 0; continue }
                if (ended == MANUAL) { delay(SETTLE_MS); continue }
                if (clock() - began > config.stableMs) attempt = 0
                attempt++
                pause(attempt, if (ended == ControlAction.SUSPENDED) "LIVE suspended by TikTok; checking again" else "Connection closed")
            } catch (e: ConnectorException) {
                attempt++
                diag.warn("monitor", "${e.kind.text}: ${e.message}")
                if (_state.value.sessionId == null && !wait && e.kind == ConnectorException.Kind.PROTOCOL && attempt >= 3) {
                    store.putSetting(INTENT, null)
                    set(Phase.FAILED, username, "${e.kind.text}: ${e.message}"); return
                }
                pause(attempt, e.kind.text, e.retryAfterMs ?: if (e.kind == ConnectorException.Kind.RATE_LIMITED) 300_000 else null)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                attempt++
                diag.error("monitor", "Internal error: ${e.javaClass.simpleName}: ${e.message}")
                pause(attempt, "Events could not be saved (${e.message ?: e.javaClass.simpleName})", 5_000)
            }
        }
    }

    private fun set(phase: Phase, username: String, detail: String? = null) { _state.update { MonitorState(phase, username, it.sessionId, it.roomId, detail) } }

    private fun finish(username: String) {
        if (!wait) store.setting(INTENT)?.let { store.putSetting(INTENT, null) }   // waiting for the next LIVE goes on after a restart
        diag.info("monitor", "LIVE of @$username ended")
        set(Phase.ENDED, username)
    }

    private suspend fun pause(attempt: Int, why: String, atLeast: Long? = null) {
        diag.reconnects.incrementAndGet()
        val base = config.backoffMs[(attempt - 1).coerceIn(0, config.backoffMs.lastIndex)]
        val wait = maxOf(atLeast ?: 0, base + Random.nextLong(base / 4 + 1))
        _state.update { it.copy(phase = Phase.RECONNECTING, detail = why, attempt = attempt, retryAt = clock() + wait, connectedSince = null) }
        while (wake.tryReceive().isSuccess) { /* an old signal says nothing about now */ }
        if (atLeast != null) delay(wait) else if (withTimeoutOrNull(wait) { wake.receive() } != null) { _state.update { it.copy(retryAt = clock() + SETTLE_MS) }; delay(SETTLE_MS) }
    }

    /** One connection. Returns the control action that ended it, or null. */
    private suspend fun streamOnce(room: Room, sessionId: String): Int? = coroutineScope {
        val normalizer = Normalizer(store.deviceId)
        val queue = Channel<RawMessage>(maxOf(512, config.batchSize * 4))
        var span: Long? = null
        var openedAt = 0L
        var ended: Int? = null
        // A stop cancels the reader. Drain all accepted messages before closing the span.
        val owner = coroutineContext.job
        lateinit var reader: Job
        val writer = launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + Dispatchers.IO) {
                val batch = ArrayList<RawMessage>()
                while (true) {
                    batch += queue.receiveCatching().getOrNull() ?: break
                    withTimeoutOrNull(config.batchMs) { while (batch.size < config.batchSize) batch += queue.receiveCatching().getOrNull() ?: break }
                    val r = store.ingest(sessionId, batch, normalizer)
                    batch.clear()
                    diag.stored.addAndGet(r.inserted.size.toLong()); diag.duplicates.addAndGet(r.duplicates.toLong())
                    diag.collisions.addAndGet(r.collisions.toLong()); diag.decodeErrors.addAndGet(r.failed.size.toLong())
                    r.ignored.forEach { (k, n) -> diag.ignoredTypes.merge(k, n.toLong(), Long::plus) }
                    r.failed.take(3).forEach { diag.error("decode", it) }
                    r.inserted.lastOrNull()?.let { diag.lastEventAt = it.receivedAt; diag.lastDelayMs = it.receivedAt - it.serverTime }
                    // The first answer repeats a few messages from before we connected; those are stored but never alerted.
                    for (event in r.inserted) if (event.serverTime >= openedAt - 5_000) {
                        if (owner.isActive && !_live.tryEmit(event) && event.type in listOf(EventType.CHAT, EventType.GIFT)) {
                            // The row has been saved. Wait for a slot rather than silently losing its overlay.
                            while (owner.isActive && !_live.tryEmit(event)) delay(5)
                        }
                    }
                    for (e in r.inserted) if (e.type == EventType.CONTROL) when (e.action) {
                        ControlAction.ENDED -> { ended = ControlAction.ENDED; store.setStatus(sessionId, LiveStore.ENDED, e.serverTime) }
                        ControlAction.SUSPENDED -> { ended = ControlAction.SUSPENDED; store.setStatus(sessionId, LiveStore.SUSPENDED) }
                        ControlAction.PAUSED -> _state.update { it.copy(paused = true) }
                        ControlAction.UNPAUSED -> _state.update { it.copy(paused = false) }
                    }
                    if (ended != null) reader.cancel()
            }
            }
        }
        var failure: Throwable? = null
        reader = launch(start = CoroutineStart.LAZY) {
            try {
                connector.stream(room, store.setting("cursor:$sessionId"), object : LiveConnector.Sink {
                    override suspend fun opened(serverNow: Long?) {
                        val offset = serverNow?.let { it - clock() } ?: _state.value.serverOffset
                        openedAt = clock() + offset
                        span = store.openSpan(sessionId, openedAt)
                        diag.connects.incrementAndGet()
                        diag.info("monitor", "Connected to room ${room.roomId}")
                        _state.update { it.copy(phase = Phase.CONNECTED, detail = null, connectedSince = clock(), retryAt = null, attempt = 0, serverOffset = offset) }
                    }
                    override suspend fun messages(batch: List<RawMessage>, cursor: String?) { diag.countReceived(batch.size); batch.forEach { queue.send(it) } }
                    override fun signRequest() { diag.signRequests.incrementAndGet(); countSign() }
                })
            } catch (e: ConnectorException) { failure = e }
        }
        val alive = launch { while (true) { delay(config.aliveMs); span?.let { store.touchSpan(it, serverNow); store.timeoutStreaks(sessionId, serverNow) } } }
        var reason = "DISCONNECT"
        connection = reader
        reader.start()
        try { reader.join() } catch (e: CancellationException) { reason = stopReason; throw e } finally {
            withContext(NonCancellable) {
                if (connection === reader) connection = null
                reader.cancelAndJoin(); alive.cancel(); queue.close(); writer.join()
                span?.let { store.closeSpan(it, serverNow, if (ended == ControlAction.ENDED) "ENDED" else if (ended == ControlAction.SUSPENDED) "SUSPENDED" else reason) }
                _state.update { it.copy(connectedSince = null) }
            }
        }
        val manual = requested === reader
        if (manual) requested = null
        if (ended == null) failure?.let { throw it }
        if (manual && ended == null) return@coroutineScope MANUAL
        ended
    }

    private fun signKey() = "signs:" + LocalDate.now(ZoneOffset.UTC)
    fun signsToday(): Int = store.setting(signKey())?.toIntOrNull() ?: 0
    @Synchronized private fun countSign() = store.putSetting(signKey(), (signsToday() + 1).toString())

    companion object {
        const val INTENT = "monitoring_intent"
        private const val MANUAL = -1
        /** A route is usually not usable in the first moments after the system reports it. */
        private const val SETTLE_MS = 400L
        /** Accepts "name", "@name" or a pasted profile/LIVE link. */
        fun cleanUsername(input: String): String? {
            val s = input.trim()
            val name = Regex("""tiktok\.com/@([A-Za-z0-9._]+)""").find(s)?.groupValues?.get(1) ?: s.removePrefix("@")
            return name.lowercase().takeIf { Regex("""[a-z0-9._]{2,24}""").matches(it) }
        }
    }
}
