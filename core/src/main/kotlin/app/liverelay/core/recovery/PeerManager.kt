package app.liverelay.core.recovery

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType
import app.liverelay.core.alerts.ScreenChat
import app.liverelay.core.model.LiveJson
import app.liverelay.core.model.Versions
import app.liverelay.core.store.LiveStore
import app.liverelay.core.team.Shared
import app.liverelay.core.team.ScreenTarget
import app.liverelay.core.team.TeamMsg
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import java.net.*
import java.util.concurrent.ConcurrentHashMap

fun interface RelayDialer { suspend fun connect(relayUrl: String, mailbox: String): PeerLink }

data class PeerStatus(
    val peerId: String, val name: String, val online: Boolean = false, val transport: String? = null, val hello: Hello? = null, val health: PeerHealth? = null,
    val problem: String? = null, val syncing: Boolean = false, val lastSyncAt: Long? = null, val lastReport: SyncReport? = null, val relayUrl: String? = null,
    /** The other app keeps the lists together with this one. False while it is away, and for versions before 1.10. */
    val team: Boolean = false,
    /** It has heard of every change made here. */
    val told: Boolean = false,
    val history: String? = null, val checkingHistory: Boolean = false,
    /** The streamer lets nobody else change the lists. Remembered while the phone is away. */
    val locked: Boolean = false,
    val deviceId: String? = null,
)

internal fun PeerStatus.savedPhone(): ScreenTarget? =
    deviceId?.let { ScreenTarget(it, name) }?.takeIf { it.valid() }

/** What a connection needs to know about the lists that paired apps keep together. */
class TeamSide(val records: () -> List<Shared>, val locked: () -> Boolean, /** From the app with this name. */ val take: (String, List<Shared>) -> Unit)

/** The code shown as a QR. It works once and for five minutes; the lasting secret is created during pairing. */
data class PairingOffer(val pairId: String, val secret: ByteArray, val port: Int, val hosts: List<String>, val relay: String?, val expiresAt: Long,
    /** The same offer for somebody who types: see [ShortCode]. */
    val short: String = "") {
    /** For the QR. The last field was the computer's name until 1.8.0; older apps still expect the field. */
    fun code() = listOf("LRP1", pairId, Crypto.b64(secret), port, hosts.joinToString(","), Crypto.b64((relay ?: "").toByteArray()), "").joinToString(";")
    companion object {
        fun parse(code: String): PairingOffer? = try {
            val p = code.trim().split(';'); require(p.size == 7 && p[0] == "LRP1")
            val secret = Crypto.unb64(p[2]); require(secret.size == 32 && Crypto.unb64(p[1]).size == 16)
            val hosts = p[4].split(',').filter { Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(it) }.take(8)
            PairingOffer(p[1], secret, p[3].toInt().also { require(it in 1..65535) }, hosts, String(Crypto.unb64(p[5])).takeIf { it.isNotEmpty() }, 0)
        } catch (_: Exception) { null }
    }
}

/**
 * Connects this app with its paired apps. Windows is the host (it listens); Android dials: last known address, then a
 * broadcast on the local network, then the relay if one is configured. Monitoring never depends on any of this.
 */
class PeerManager(
    private val store: LiveStore, private val host: Boolean, private val deviceName: String, private val platform: String, private val diag: Diagnostics,
    private val scope: CoroutineScope, private val beat: () -> Beat, private val currentRoom: () -> String?, private val relay: RelayDialer? = null,
    val leases: LeaseBook = LeaseBook(), private val tcpPort: Int = TCP_PORT, private val udpPort: Int = UDP_PORT, private val clock: () -> Long = System::currentTimeMillis,
    private val retryMs: List<Long> = listOf(3_000, 5_000, 10_000, 30_000), private val beatMs: Long = 5_000, private val syncMs: Long = 60_000,
    private val protocol: IntRange = Versions.RECOVERY_PROTOCOL_MIN..Versions.RECOVERY_PROTOCOL,
    /** Shows a comment here for the paired app with this name, or throws a [PeerError] that says why not. */
    private val showComment: (String, CommentAsk) -> Unit = { _, _ -> throw PeerError("OFF") },
    /** The same for a donation. */
    private val showDonation: (String, DonationAsk) -> Unit = { _, _ -> throw PeerError("OFF") },
    /** The paired app shares its connection to Sociabuzz. */
    private val takeSociabuzz: (String, app.liverelay.core.donations.DonationSetup) -> Unit = { _, _ -> throw PeerError("OFF") },
    private val team: TeamSide? = null,
    private val showGuest: (String, GuestAsk) -> Unit = { _, _ -> throw PeerError("OFF") },
    /** What was missed in this room has just arrived. */
    private val recovered: (String, SyncReport) -> Unit = { _, _ -> },
    /** The invitation this phone waited with has been used: paired with the computer of this name. */
    private val joined: (Invite, String) -> Unit = { _, _ -> },
    /** How often to say that we are here while neither app records. The relay sleeps in between, which costs nothing. */
    private val idleBeatMs: Long = 60_000,
    private val adjust: ((app.liverelay.core.alerts.OverlayEdit) -> Unit)? = null,
    private val receiveFeed: ((String, List<CanonicalEvent>, Boolean) -> Unit)? = null,
) {
    var hasScreen: () -> Boolean = { false }
    var onControl: (suspend (Control) -> Control)? = null
    var onMirror: ((String, app.liverelay.core.alerts.OverlayEdit) -> Unit)? = null
    suspend fun mirror(edit: app.liverelay.core.alerts.OverlayEdit) {
        for (a in live.values) if (a.hello?.motion == true) {
            try { a.session.send(Msg("MIRROR", layoutEdit = edit)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The final layout travels in the next heartbeat. */ }
        }
    }
    private val _screens = MutableStateFlow<List<ScreenRoute>>(emptyList())
    val screens: StateFlow<List<ScreenRoute>> = _screens

    suspend fun control(request: Control): Control {
        if (live.values.any { it.hello?.deviceId == request.target && it.hello?.remote == true })
            return relayControl(request.copy(path = listOf(request.target)))
        val route = screens.value.firstOrNull { it.target.id == request.target } ?: throw PeerError("Phone offline")
        return relayControl(request.copy(path = route.path))
    }

    private suspend fun relayControl(c: Control): Control {
        if (c.path.size !in 1..5 || c.path.last() != c.target || store.deviceId in c.path) throw PeerError("Invalid route")
        val next = live.values.firstOrNull { it.hello?.deviceId == c.path.first() && it.hello?.remote == true }
            ?: throw PeerError("Phone offline")
        return next.session.request(Msg("CONTROL", control = c), if (c.action == "drag") 1200 else 12_000).control ?: throw PeerError("No acknowledgement")
    }
    private val engine = SyncEngine(store)
    private val _peers = MutableStateFlow<List<PeerStatus>>(emptyList())
    val peers: StateFlow<List<PeerStatus>> = _peers
    private val live = ConcurrentHashMap<String, Active>()
    private val dialers = ConcurrentHashMap<String, Job>()
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var job: Job? = null
    @Volatile private var offer: PairingOffer? = null
    @Volatile var listenProblem: String? = null; private set
    val port: Int? get() = server?.localPort

    private class Active(val session: PeerSession, val wake: Channel<Unit> = Channel(Channel.CONFLATED), val lock: kotlinx.coroutines.sync.Mutex = kotlinx.coroutines.sync.Mutex()) { @Volatile var hello: Hello? = null
        @Volatile var resend = false
        val history = Channel<Unit>(Channel.CONFLATED)
        val feed = Channel<Unit>(Channel.CONFLATED)
        val pulse = Channel<Unit>(Channel.CONFLATED); val tell = Channel<Unit>(Channel.CONFLATED)
        /** The newest version of each thing that the other app has, as far as we know. */
        val heard = ConcurrentHashMap<String, Long>(); @Volatile var heardLocked: Boolean? = null; @Volatile var seenAt = 0L }

    @Synchronized fun start() {
        if (job != null) return
        val j = SupervisorJob(scope.coroutineContext[Job]); job = j
        reload()
        scope.launch(j) {
            store.donationsRevision.drop(1).collect {
                delay(121_000)
                notifyHistory()
            }
        }
        if (host) startHost(CoroutineScope(scope.coroutineContext + j))
        store.read { it.activePeers().executeAsList() }.forEach { p -> if (p.role == CLIENT || p.relay_url != null) dial(p.peer_id) }
        if (host) store.setting(OPEN)?.let { runCatching { LiveJson.decodeFromString(OpenInvite.serializer(), it) }.getOrNull() }?.let { if (clock() < it.expiresAt) open(it) else store.putSetting(OPEN, null) }
        else store.setting(WAITING)?.let(Invite::parse)?.let(::wait)
    }

    @Synchronized fun stop() {
        job?.cancel(); job = null; dialers.clear()
        runCatching { server?.close() }; runCatching { udp?.close() }; server = null; udp = null
        live.values.forEach { it.session.close() }
    }

    // Load saved identities before the first connection, even if the streaming phone is offline.
    var onRemoved: (String?, Boolean) -> Unit = { _, _ -> }
    init { reload() }

    @Synchronized private fun reload() {
        val old = _peers.value.associateBy { it.peerId }
        _peers.value = store.read { it.activePeers().executeAsList() }.map { p ->
            (old[p.peer_id] ?: PeerStatus(p.peer_id, p.name, locked = store.setting(LOCKED + p.peer_id) != null))
                .copy(name = p.name, relayUrl = p.relay_url, deviceId = store.setting(DEVICE + p.peer_id))
        }
    }
    private fun update(id: String, f: (PeerStatus) -> PeerStatus) = _peers.update { l -> l.map { if (it.peerId == id) f(it) else it } }

    /** Wakes the sync loop, for example right after monitoring reconnected. */
    fun nudge() = live.values.forEach { it.wake.trySend(Unit); it.feed.trySend(Unit) }
    private suspend fun notifyHistory(except: String? = null, refresh: Boolean = false) {
        for ((id, a) in live) if (id != except && a.hello?.archive == true) {
            try { a.session.send(Msg(if (refresh) "HISTORY_REFRESH" else "HISTORY_CHANGED")) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The next connection checks again. */ }
        }
    }

    fun syncAllHistory() {
        live.values.filter { it.hello?.archive == true }.forEach { it.history.trySend(Unit) }
        job?.let { parent -> scope.launch(parent) { notifyHistory(refresh = true) } }
    }

    /** Something on the lists that are kept together has changed. */
    fun tell() = live.values.forEach { it.tell.trySend(Unit) }

    private val networkBack = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Tries paired apps again at once instead of after the usual pause. */
    fun networkBack() { networkBack.tryEmit(Unit) }

    /** True when some paired app has just proved that it is recording this LIVE. */
    fun backupHealthy(): Boolean = _peers.value.any { it.online && it.health?.backupFor(currentRoom(), clock()) == true }

    // ------------------------------------------------------------------ pairing

    fun offer(relayUrl: String? = null): PairingOffer {
        val o = PairingOffer(Crypto.b64(Crypto.random(16)), Crypto.random(32), port ?: tcpPort, localAddresses(), relayUrl?.takeIf { it.isNotBlank() }, clock() + OFFER_MS, ShortCode.create())
        offer = o; tries = 0
        // Waits again after a mistyped code, and as long as the code is shown.
        if (o.relay != null && relay != null) for (box in listOf(mailbox(o.secret), ShortCode.mailbox(o.short))) scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(OFFER_MS) { while (offer === o) { try { serveHost(relay.connect(o.relay, box)) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (offer === o) diag.info("recovery", "Relay pairing: ${e.message}") }; delay(1_000) } }
        }
        return o
    }
    fun cancelOffer() { offer = null }
    val offerActive: Boolean get() = offer?.let { clock() < it.expiresAt } == true
    @Volatile private var tries = 0

    /** Android side: uses a scanned or typed code. [relayUrl] finds a computer on another network. Returns the name of the paired computer. */
    suspend fun accept(code: String, relayUrl: String? = null): String {
        ShortCode.read(code)?.let { return acceptShort(it, relayUrl?.takeIf { u -> u.isNotBlank() }) }
        val o = PairingOffer.parse(code) ?: throw PeerError("This is not a LiveRelay code. It looks like K7QM-4XRD.")
        var last: Exception? = null
        val dials = o.hosts.map { h -> suspend { TcpLink.connect(h, o.port, 2_500) as PeerLink } to h } + listOfNotNull(if (o.relay != null && relay != null) suspend { relay.connect(o.relay, mailbox(o.secret)) } to null else null)
        for ((dial, h) in dials) try {
            return withTimeout(15_000) {
                pairAsClient(SecureLink.asClient(dial(), o.pairId, o.secret), h, o.port, o.relay)
            }
        } catch (e: Exception) { last = e; currentCoroutineContext().ensureActive() }
        throw PeerError(when (last) { is UnauthorizedPeer -> "The code has expired. Create a new one."; null -> "The code contains no usable address"
            else -> "The computer could not be reached. If it is on another network, ask for an invite link instead." })
    }

    private suspend fun pairAsClient(secure: SecureLink, h: String?, port: Int?, relayUrl: String?): String = coroutineScope {
        val s = PeerSession(secure) { null }
        val run = launch { runCatching { s.run() } }
        val r = try { s.request(Msg("PAIR", hello = hello()), 10_000) } finally { s.close() }
        run.join()
        val name = r.hello?.name?.take(60) ?: "Computer"
        store.update { it.putPeer(secure.pairId, CLIENT, name, r.secret ?: throw PeerError("The other app sent no key"), h, port?.toLong(), relayUrl, clock()) }; replaces(secure.pairId, r.hello)
        diag.info("recovery", "Paired with $name")
        reload(); if (job != null) dial(secure.pairId)
        name
    }

    /** Looks for the computer that shows this code: on this network first, then at the relay. */
    private suspend fun acceptShort(code: String, relayUrl: String?): String {
        var wrong = false
        suspend fun pair(link: PeerLink, h: String?, port: Int?): String? = try {
            withTimeout(15_000) {
                val x = ShortCode.Exchange(code); link.send(byteArrayOf(SHORT) + x.mine)
                val a = link.receive(); if (a?.size != ShortCode.SIZE + 16) throw UnauthorizedPeer("no answer to a short code")
                val id = a.copyOfRange(ShortCode.SIZE, a.size); val theirs = a.copyOf(ShortCode.SIZE)
                wrong = true; pairAsClient(SecureLink.asClient(link, Crypto.b64(id), x.key(theirs, x.mine, theirs, id)), h, port, relayUrl)
            }
        } catch (e: Exception) { currentCoroutineContext().ensureActive(); diag.info("recovery", "Short code: ${e.message}"); null } finally { link.close() }
        var at: Pair<String, Int>? = null
        repeat(2) { if (at == null) discover("LRQ2".toByteArray() + ShortCode.place(code).toByteArray()) { h, port -> at = h to port }?.let { l -> pair(l, at?.first, at?.second)?.let { return it } } }
        if (!wrong && relayUrl != null && relay != null) try { withTimeout(20_000) { relay.connect(relayUrl, ShortCode.mailbox(code)) }.let { l -> pair(l, null, null)?.let { return it } } } catch (e: Exception) { currentCoroutineContext().ensureActive(); diag.info("recovery", "Short code: ${e.message}") }
        throw PeerError(when { wrong -> "This code is not right. Compare it with the one on the computer, or make a new one there."
            relayUrl == null -> "No computer with this code was found. If it is on another network, ask for an invite link instead."
            else -> "No computer with this code was found. Keep the code open on the computer and try again, or ask for an invite link." })
    }

    // Only an authenticated, explicit removal ends the relationship. A timeout cannot do that.
    fun removePairing(peerId: String) {
        val active = live[peerId]
        if (active?.hello?.supportsUnpair != true) return unpair(peerId)
        scope.launch(Dispatchers.IO) {
            try { runCatching { active.session.request(Msg("UNPAIR"), 2000) } }
            finally { unpair(peerId) }
        }
    }

    @Synchronized fun unpair(peerId: String) {
        val device = store.setting(DEVICE + peerId)
        store.update { it.revokePeer(clock(), peerId) }
        dialers.remove(peerId)?.cancel(); live.remove(peerId)?.session?.close(); reload(); if (open?.pairId == peerId) cancelInvite()
        store.putSetting(LOCKED + peerId, null); store.putSetting(DEVICE + peerId, null)
        if (peers.value.none { device != null && it.deviceId == device }) onRemoved(device, peers.value.isEmpty())
        diag.info("recovery", "Pairing removed")
    }
    /** Paired once more with a device we know: the old pairing would only be a second entry for the same device. */
    private fun replaces(peerId: String, h: Hello?) {
        val device = h?.deviceId ?: return
        store.putSetting(DEVICE + peerId, device)
        store.read { it.activePeers().executeAsList() }.filter {
            it.peer_id != peerId && store.setting(DEVICE + it.peer_id) == device
        }.forEach { unpair(it.peer_id) }
    }
    fun setRelay(peerId: String, url: String?) { store.update { it.setPeerRelay(url?.takeIf { u -> u.isNotBlank() }, peerId) }; reload(); if (job != null) dial(peerId) }

    // ------------------------------------------------------------------ invitations

    /** [by] and [key]: the phone that has used it and the secret it was given. If the answer got lost on the way, the same phone may ask again. */
    @Serializable private data class OpenInvite(val pairId: String, val secret: String, val relay: String, val expiresAt: Long, val by: String? = null, val key: String? = null) {
        fun invite() = Invite(pairId, Crypto.unb64(secret), relay, expiresAt) }
    @Volatile private var open: OpenInvite? = null
    private var inviting: Job? = null
    private val _invite = MutableStateFlow<Invite?>(null)
    /** Computer: the invitation that nobody has used yet. */
    val invite: StateFlow<Invite?> = _invite

    /** Computer: makes an invitation and waits for the phone at the relay, also after a restart, until it is used or its time is over. */
    @Synchronized fun createInvite(relayUrl: String): Invite {
        val url = relayUrl.trim().trimEnd('/'); require(Invite.usable(url)) { "The address of the relay is not right" }
        val o = OpenInvite(Crypto.b64(Crypto.random(16)), Crypto.b64(Crypto.random(32)), url, clock() + Invite.VALID_MS); keep(o); open(o); return o.invite()
    }
    @Synchronized fun cancelInvite() { inviting?.cancel(); inviting = null; keep(null) }
    private fun keep(o: OpenInvite?) { open = o; _invite.value = o?.takeIf { it.by == null }?.invite(); store.putSetting(OPEN, o?.let { LiveJson.encodeToString(OpenInvite.serializer(), it) }) }
    @Synchronized private fun open(o: OpenInvite) {
        open = o; _invite.value = o.takeIf { it.by == null }?.invite(); inviting?.cancel(); val parent = job ?: return; val dialer = relay ?: return
        val same = PairingOffer(o.pairId, Crypto.unb64(o.secret), 0, emptyList(), o.relay, o.expiresAt)
        inviting = CoroutineScope(scope.coroutineContext + parent).launch(Dispatchers.IO) { var n = 0
            while (open?.pairId == o.pairId && clock() < o.expiresAt) {
                try { withTimeoutOrNull(o.expiresAt - clock()) { serveHost(dialer.connect(o.relay, mailbox(same.secret)), same) }; n = 0 } catch (e: CancellationException) { throw e } catch (e: Exception) { diag.info("recovery", "Invitation: ${e.message}") }
                if (withTimeoutOrNull(retryMs[n.coerceAtMost(retryMs.lastIndex)]) { networkBack.first() } != null) n = 0 else n++
            }
            if (open?.pairId == o.pairId) keep(null)
        }
    }

    private val _waiting = MutableStateFlow<Invite?>(null)
    /** Phone: the invitation that was accepted while the computer was away. */
    val waiting: StateFlow<Invite?> = _waiting
    private val _refused = MutableStateFlow<String?>(null)
    /** Phone: why the last invitation led nowhere. */
    val refused: StateFlow<String?> = _refused
    fun refusalSeen() { _refused.value = null }
    /** Phone: keeps the invitation and pairs as soon as the computer is there. */
    fun accept(i: Invite) { if (relay == null) return; _refused.value = null; store.putSetting(WAITING, i.code()); wait(i) }
    @Synchronized fun forgetInvite() { inviting?.cancel(); inviting = null; _waiting.value = null; store.putSetting(WAITING, null) }
    @Synchronized private fun wait(i: Invite) {
        _waiting.value = i; inviting?.cancel(); val parent = job ?: return; val dialer = relay ?: return
        inviting = CoroutineScope(scope.coroutineContext + parent).launch(Dispatchers.IO) { var n = 0; var why = "The invitation has expired. Ask for a new link."
            fun over(name: String?) { synchronized(this@PeerManager) { if (_waiting.value !== i) return; _waiting.value = null; store.putSetting(WAITING, null) }; if (name != null) joined(i, name) else { _refused.value = why; diag.info("recovery", "Invitation: $why") } }
            while (!i.expired(clock())) {
                try { val link = dialer.connect(i.relay, mailbox(i.secret)); try { over(withTimeout(20_000) { pairAsClient(SecureLink.asClient(link, i.pairId, i.secret), null, null, i.relay) }); return@launch } finally { link.close() } }
                catch (e: CancellationException) { if (!isActive) throw e } catch (e: Exception) { diag.info("recovery", "Invitation: ${e.message}"); if (e is PeerError && e.message == "USED") { why = "The invitation was already used on another phone. Ask for a new link."; break } }
                if (withTimeoutOrNull(retryMs[n.coerceAtMost(retryMs.lastIndex)]) { networkBack.first() } != null) { n = 0; delay(400) } else n++
            }
            over(null)
        }
    }

    // ------------------------------------------------------------------ connections

    private fun startHost(s: CoroutineScope) {
        val sock = try { ServerSocket(tcpPort) } catch (_: Exception) { try { ServerSocket(0) } catch (e: Exception) { listenProblem = e.message; diag.error("recovery", "Cannot listen: ${e.message}"); return } }
        server = sock
        s.launch(Dispatchers.IO) {
            val slots = kotlinx.coroutines.sync.Semaphore(12)
            while (isActive) {
                val c = try { runInterruptible { sock.accept() } } catch (_: Exception) { break }
                if (!slots.tryAcquire()) { c.close(); continue }
                launch { try { serveHost(TcpLink(c)) } catch (e: CancellationException) { throw e } catch (e: Exception) { report(e) } finally { slots.release(); runCatching { c.close() } } }
            }
        }
        s.launch(Dispatchers.IO) {
            val u = try { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(udpPort)) } } catch (e: Exception) { diag.warn("recovery", "Discovery is unavailable: ${e.message}"); return@launch }
            udp = u; val buf = ByteArray(64)
            while (isActive) try {
                val p = DatagramPacket(buf, buf.size); runInterruptible { u.receive(p) }
                val mine = when { p.length == 20 && String(buf, 0, 4) == "LRQ1" -> store.read { it.peerById(Crypto.b64(buf.copyOfRange(4, 20))).executeAsOneOrNull() } != null
                    p.length == 8 && String(buf, 0, 4) == "LRQ2" -> offer?.takeIf { clock() < it.expiresAt }?.let { ShortCode.place(it.short) } == String(buf, 4, 4); else -> false }
                if (mine) { val a = "LRA1${sock.localPort}".toByteArray(); u.send(DatagramPacket(a, a.size, p.socketAddress)) }
            } catch (_: Exception) { if (u.isClosed) break }
        }
    }

    private suspend fun serveHost(link: PeerLink, o: PairingOffer? = offer) {
        val secure = try {
            // At the relay both are there when this begins. A phone that has just vanished must not block the next one for long.
            withTimeoutOrNull(if (link is TcpLink) 10_000 else 30_000) {
                val first = link.receive() ?: throw UnauthorizedPeer("closed before the handshake")
                if (first.size == 1 + ShortCode.SIZE && first[0] == SHORT) return@withTimeoutOrNull shortAsHost(link, first.copyOfRange(1, first.size), o)
                SecureLink.asHost(link, first) { id -> if (o != null && id == o.pairId && clock() < o.expiresAt) o.secret else store.read { it.peerById(id).executeAsOneOrNull() }?.let { Crypto.unb64(it.secret) } }
            } ?: throw java.io.IOException("no greeting")
        } catch (e: Exception) { link.close(); throw e }
        if (o != null && secure.pairId == o.pairId) pairAsHost(secure, o) else serve(secure)
    }

    /** Every answer is one chance to guess the second half of the code, so there are only a few. */
    private suspend fun shortAsHost(link: PeerLink, theirs: ByteArray, o: PairingOffer?): SecureLink {
        if (o == null || o.short.isEmpty() || clock() >= o.expiresAt || offer !== o) throw UnauthorizedPeer("no code is shown here")
        if (++tries > ShortCode.TRIES) { offer = null; diag.warn("recovery", "The pairing code was entered wrongly too often and is no longer valid"); throw UnauthorizedPeer("too many tries") }
        val x = ShortCode.Exchange(o.short); val id = Crypto.unb64(o.pairId); link.send(x.mine + id); val key = x.key(theirs, theirs, x.mine, id)
        return SecureLink.asHost(link) { if (it == o.pairId) key else null }
    }

    private suspend fun pairAsHost(secure: SecureLink, o: PairingOffer) {
        lateinit var s: PeerSession
        s = PeerSession(secure) { m ->
            val i = open?.takeIf { it.pairId == o.pairId && clock() < it.expiresAt }; val device = m.hello?.deviceId.orEmpty()
            if (m.t != "PAIR" || i == null && offer !== o) throw PeerError("NOT_PAIRED")
            if (i?.by != null && i.by != device) throw PeerError("USED")
            val secret = i?.key ?: Crypto.b64(Crypto.random(32)); val name = m.hello?.name?.take(60) ?: "Android"
            if (i == null) offer = null else keep(i.copy(by = device, key = secret))
            store.update { it.putPeer(o.pairId, HOST, name, secret, null, null, o.relay, clock()) }; replaces(o.pairId, m.hello)
            diag.info("recovery", "Paired with $name"); reload(); if (o.relay != null && job != null) dial(o.pairId)
            Msg("PAIR", hello = hello(), secret = secret)
        }
        withTimeoutOrNull(30_000) { s.run() }
        s.close()
    }

    @Synchronized private fun dial(peerId: String) {
        val parent = job ?: return
        dialers.remove(peerId)?.cancel()
        dialers[peerId] = CoroutineScope(scope.coroutineContext + parent).launch(Dispatchers.IO) {
            var n = 0
            while (isActive) {
                val p = store.read { it.peerById(peerId).executeAsOneOrNull() } ?: break
                try {
                    val link = if (p.role == CLIENT) reach(p.peer_id, p.host, p.port?.toInt(), p.relay_url, p.secret) else relay?.connect(p.relay_url!!, mailbox(Crypto.unb64(p.secret)))
                    if (link != null) {
                        if (p.role == CLIENT) serve(withTimeout(10_000) { SecureLink.asClient(link, peerId, Crypto.unb64(p.secret)) }) else serveHost(link)
                        n = 0
                    } else update(peerId) { if (it.online) it else it.copy(problem = "Not found on this network") }
                } catch (e: CancellationException) { if (!isActive) throw e } catch (e: Exception) { report(e); update(peerId) { if (it.online) it else it.copy(problem = if (e is UnauthorizedPeer) "The other app no longer accepts this pairing" else "Could not connect") } }
                if (withTimeoutOrNull(retryMs[n.coerceAtMost(retryMs.lastIndex)]) { networkBack.first() } != null) { n = 0; delay(400) } else n++
            }
        }
    }

    private suspend fun reach(id: String, host: String?, port: Int?, relayUrl: String?, secret: String): PeerLink? {
        if (host != null && port != null) try { return TcpLink.connect(host, port) } catch (_: java.io.IOException) {}
        discover("LRQ1".toByteArray() + Crypto.unb64(id)) { h, port -> store.update { u -> u.setPeerAddress(h, port.toLong(), id) } }?.let { return it }
        return if (relayUrl != null && relay != null) relay.connect(relayUrl, mailbox(Crypto.unb64(secret))) else null
    }

    /** Asks every local network who has this pairing, or shows this code, and connects to the first answer that works: a computer with virtual adapters answers from several addresses. */
    private suspend fun discover(q: ByteArray, found: (String, Int) -> Unit): PeerLink? = withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; val end = System.nanoTime() + 1_200_000_000L; val tried = HashSet<Pair<String, Int>>()
                (listOf("255.255.255.255") + broadcasts()).distinct().forEach { runCatching { s.send(DatagramPacket(q, q.size, InetAddress.getByName(it), udpPort)) } }
                while (true) {
                    ensureActive(); s.soTimeout = ((end - System.nanoTime()) / 1_000_000).toInt().coerceAtLeast(1)
                    val p = DatagramPacket(ByteArray(32), 32); s.receive(p)
                    val a = String(p.data, 0, p.length); val port = a.removePrefix("LRA1").toIntOrNull(); if (!a.startsWith("LRA1") || port == null) continue
                    val h = plainAddress(p.address); if (!tried.add(h to port)) continue
                    try { return@withContext TcpLink.connect(h, port).also { found(h, port) } } catch (_: java.io.IOException) {}
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    private suspend fun serve(link: SecureLink) = coroutineScope {
        val id = link.pairId; val peerHello = CompletableDeferred<Hello>()
        val session = PeerSession(link) { m ->
            when (m.t) {
                "HELLO" -> { m.hello?.let { peerHello.complete(it) }; Msg("HELLO", hello = hello()) }
                "BEAT" -> { m.beat?.let { b -> val old = _peers.value.find { it.peerId == id }?.health?.beat; update(id) { it.copy(health = PeerHealth(b, clock())) }
                    // Both begin to report often as soon as one of them records, and fetch from each other what the other has.
                    if (old == null || old.chat != b.chat || old.roomId != b.roomId || old.phase != b.phase) live[id]?.feed?.trySend(Unit)
                    if (old == null || old.recording != b.recording || old.roomId != b.roomId) live[id]?.let { it.wake.trySend(Unit); if (old != null) { it.pulse.trySend(Unit); if (!b.recording) it.history.trySend(Unit) } } }; null }
                "LEASE" -> { val b = beat(); Msg("LEASE", lease = m.lease?.let { leases.answer(it, if (b.connected && !b.updating) b.roomId else null) }) }
                else -> { if (!peerHello.isCompleted) throw PeerError("HELLO_FIRST")
                    val from = _peers.value.find { it.peerId == id }?.name ?: "a paired app"
                    when (m.t) {
                        "HISTORY_REFRESH" -> {
                            if (host) live.values.forEach { it.history.trySend(Unit) }
                            else live[id]?.history?.trySend(Unit)
                            null
                        }
                        "HISTORY_CHANGED" -> { live[id]?.history?.trySend(Unit); null }
                        "UNPAIR" -> {
                            unpair(id)
                            null
                        }
                        "COMMENT" -> { showComment(from, m.comment ?: throw PeerError("NO_COMMENT")); Msg("COMMENT") }; "DONATION" -> { showDonation(from, m.donation ?: throw PeerError("NO_DONATION")); Msg("DONATION") }
                        "MIRROR" -> {
                            val h = live[id]?.hello
                            val edit = m.layoutEdit
                            if (h?.motion == true && edit != null && edit.position != null && edit.valid())
                                onMirror?.invoke(h.deviceId, edit)
                            null
                        }
                        "CONTROL" -> {
                            val c = m.control ?: throw PeerError("Missing control")
                            if (live[id]?.hello?.remote != true || c.path.firstOrNull() != store.deviceId || c.target != c.path.last() ||
                                c.path.distinct().size != c.path.size || c.path.size > 5 || c.text.length > 360000) throw PeerError("Invalid control")
                            val result = if (c.path.size == 1) onControl?.invoke(c) ?: throw PeerError("Unsupported")
                                else relayControl(c.copy(path = c.path.drop(1)))
                            Msg("CONTROL", control = result)
                        }
                        "REFRESH" -> {
                            if (!host || currentRoom() != m.room) throw PeerError("Different LIVE")
                            val a = live[id] ?: throw PeerError("Offline")
                            a.resend = true
                            a.feed.trySend(Unit)
                            Msg("REFRESH")
                        }
                        "FEED" -> {
                            val room = m.room ?: return@PeerSession null
                            if (!host && live[id]?.hello?.overlay == true && currentRoom() == room && m.events != null && m.events.size <= 200) {
                                val items = m.events.mapNotNull { wire ->
                                    if (wire.body.length > 16_384) null else runCatching {
                                        LiveJson.decodeFromString(CanonicalEvent.serializer(), wire.body)
                                    }.getOrNull()
                                }
                                receiveFeed?.invoke(room, items, m.mode == "recent")
                            }
                            null
                        }
                        "LAYOUT" -> {
                            val edit = m.layoutEdit ?: throw PeerError("INVALID")
                            if (host || live[id]?.hello?.team == null || !edit.valid()) throw PeerError("INVALID")
                            adjust?.invoke(edit) ?: throw PeerError("UNSUPPORTED")
                            beatNow()
                            Msg("LAYOUT")
                        }
                        "GUEST" -> { showGuest(from, m.guest ?: throw PeerError("NO_NAME")); Msg("GUEST") }
                        "TEAM" -> { val x = m.team ?: throw PeerError("NO_RECORDS"); val t = team ?: throw PeerError("UNSUPPORTED"); taken(id, from, x, t); Msg("TEAM", team = TeamMsg(locked = t.locked())) }
                        "SOCIABUZZ" -> { takeSociabuzz(from, m.sociabuzz ?: throw PeerError("NO_SETUP")); Msg("SOCIABUZZ") }; else -> engine.answer(m) } }
            }
        }
        val active = Active(session)
        live.put(id, active)?.session?.close()
        val run = launch { session.run() }
        try {
            val h = session.request(Msg("HELLO", hello = hello()), 10_000).hello ?: throw PeerError("No greeting")
            peerHello.complete(h); active.hello = h
            if (Negotiation.choose(h, protocol.first, protocol.last) == null) {
                update(id) { it.copy(online = false, hello = h, problem = "Versions are not compatible. Update ${if ((h.protocol.lastOrNull() ?: 0) < protocol.first) "the other app" else "this app"}.") }
                diag.warn("recovery", "Incompatible recovery protocol ${h.protocol}"); delay(10_000); return@coroutineScope
            }
            store.update { it.setPeerName(h.name.take(60), id) }; if (store.setting(DEVICE + id) != h.deviceId) store.putSetting(DEVICE + id, h.deviceId)
            // The secret from the pairing works, so the phone has it and the invitation has done its work.
            if (open?.pairId == id) cancelInvite()
            update(id) { it.copy(online = true, deviceId = h.deviceId, name = h.name.take(60), transport = session.transport, hello = h, problem = null, team = team != null && h.team >= 1, told = false) }
            diag.info("recovery", "Connected to ${h.name} ${h.appVersion} over ${session.transport}")
            fun recording() = beat().recording || _peers.value.find { it.peerId == id }?.health?.beat?.recording == true
            // On the same network a silent connection counts as lost after 30 seconds, and a beat costs nothing there.
            val beats = launch { while (true) { session.send(Msg("BEAT", beat = beat().copy(
                screens = screens.value.filterNot { h.deviceId in it.path },
                phones = if (host) peers.value.mapNotNull { it.savedPhone() }.take(32) else emptyList()
            ))); withTimeoutOrNull(if (session.transport == "LAN" || recording()) beatMs else idleBeatMs) { active.pulse.receive() } } }
            // Keep archive transfers separate from the active recording and its recovery lock.
            val history = launch {
                if (!h.archive) return@launch
                active.history.trySend(Unit)
                for (signal in active.history) {
                    update(id) { it.copy(checkingHistory = true, history = "Checking history…") }
                    try {
                        val changed = engine.archive.pull(id, h.dbEpoch,
                            { currentRoom()?.takeIf { beat().recording } },
                            { status -> update(id) { it.copy(history = status) } }, team) { active.session.request(it) }
                        if (changed) notifyHistory(id)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        diag.warn("recovery", "History: ${e.message}")
                        update(id) { it.copy(history = "History incomplete · retrying", checkingHistory = false) }
                        withTimeoutOrNull(60_000) { active.history.receive() }
                        active.history.trySend(Unit)
                    } finally {
                        update(id) { it.copy(checkingHistory = false) }
                    }
                }
            }
            val syncs = launch { var older = true; while (true) { currentRoom()?.let { room -> runCatching { sync(id, active, room) }.onFailure { e -> if (e is CancellationException) throw e } }
                // Older LIVEs once in every connection, and again when a LIVE has ended.
                if (!h.archive && h.lives >= 1 && (older || !recording())) { runCatching { past(id, active) }.onSuccess { older = false }.onFailure { e -> if (e is CancellationException) throw e; diag.info("recovery", "Older LIVEs: ${e.message}") } }
                withTimeoutOrNull(if (recording()) syncMs else Long.MAX_VALUE) { active.wake.receive() } } }
            val lists = launch { if (team != null && h.team >= 1) keepTold(id, active, team) }
            val feed = launch {
                if (host && h.overlay) {
                    active.feed.trySend(Unit)
                    shareFeed(id, active)
                }
            }
            run.join(); history.cancel(); feed.cancel(); beats.cancel(); syncs.cancel(); lists.cancel()
        } finally {
            session.close()
            if (live.remove(id, active)) update(id) { it.copy(online = false, transport = null, health = null, syncing = false, checkingHistory = false, history = null, team = false, told = false) }
            run.cancel()
        }
    }

    // No command execution, media playback or notification delivery on this channel.
    fun refreshChat() {
        if (host) live.values.forEach { it.resend = true; it.feed.trySend(Unit) }
    }

    private val buffer = ArrayDeque<CanonicalEvent>()
    fun forward(e: CanonicalEvent) {
        if (!host || (e.type != EventType.CHAT && e.type != EventType.GIFT)) return
        if (e.type == EventType.CHAT && !ScreenChat.eligible(e)) return
        synchronized(buffer) {
            if (buffer.lastOrNull()?.roomId != e.roomId) buffer.clear()
            buffer.addLast(e)
            if (buffer.size > 200) buffer.removeFirst()
        }
        live.values.forEach { it.feed.trySend(Unit) }
    }

    private suspend fun shareFeed(id: String, a: Active) {
        var room: String? = null
        var cursor: String? = null
        while (true) {
            a.feed.receive()
            delay(100)
            val remote = _peers.value.firstOrNull { it.peerId == id }?.health?.beat
            val here = currentRoom()
            if (here == null || remote?.roomId != here || !remote.recording ||
                remote.chat !in listOf(ChatState.SHOWN.name, ChatState.FOLDED.name)) {
                room = null
                continue
            }
            val events = synchronized(buffer) { buffer.filter { it.roomId == here } }
            val index = events.indexOfLast { it.key == cursor }
            val recent = a.resend || room != here || (cursor != null && index < 0)
            a.resend = false
            val outgoing = if (recent) {
                val history = try {
                    store.comments(here, 200).asReversed().filter(ScreenChat::eligible)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    diag.warn("recovery", "Recent comments unavailable: ${e.javaClass.simpleName}")
                    emptyList()
                }
                (history + events).distinctBy { it.key }.sortedBy { it.serverTime }.takeLast(200)
            } else events.drop(index + 1)
            val entries = outgoing.mapNotNull { e ->
                LiveJson.encodeToString(CanonicalEvent.serializer(), e).takeIf { it.length <= 16_384 }?.let { Wire(0, it) }
            }
            if (entries.isNotEmpty() && currentRoom() == here) {
                a.session.send(Msg("FEED", room = here, mode = if (recent) "recent" else "live", events = entries))
            }
            room = here
            cursor = events.lastOrNull()?.key
        }
    }

    /** Tells the other app everything it has not heard yet, now and after every change. Whatever it does not confirm is told again. */
    private suspend fun keepTold(id: String, a: Active, t: TeamSide) {
        while (true) {
            val locked = t.locked(); val new = t.records().filter { a.heard[it.key] != it.stamp &&
                (a.hello?.overlay == true || it.key != "SWITCH:announcement") &&
                (a.hello?.motion == true || it.key != "SWITCH:announcement2") }
            if (new.isNotEmpty() || a.heardLocked != locked) try {
                update(id) { it.copy(told = false) }
                for (part in new.chunked(200).ifEmpty { listOf(emptyList()) }) { val r = a.session.request(Msg("TEAM", team = TeamMsg(part, locked)), 20_000); part.forEach { a.heard[it.key] = it.stamp }; a.heardLocked = locked; r.team?.let { closed(id, a, it.locked) } }
            } catch (e: PeerError) { diag.info("recovery", "Lists: ${e.message}")
                // No answer: the connection is dead although nobody has noticed. Anything else is about the lists alone and must not disturb the rest.
                if (e.message == PeerSession.NO_ANSWER) { a.session.close(); return }; withTimeoutOrNull(60_000) { a.tell.receive() }; continue }
            update(id) { it.copy(told = true) }
            a.tell.receive(); delay(150)   // several changes in a row are told together
        }
    }
    @Synchronized private fun taken(id: String, from: String, m: TeamMsg, t: TeamSide) { val a = live[id] ?: return
        m.records.take(1_000).forEach { a.heard[it.key] = it.stamp }; closed(id, a, m.locked); t.take(from, m.records.take(1_000)); a.tell.trySend(Unit) }
    /** The streamer closed or opened the lists. What was refused while they were closed is offered once more. */
    private fun closed(id: String, a: Active, locked: Boolean) { val was = _peers.value.find { it.peerId == id }?.locked ?: return; if (was == locked) return
        store.putSetting(LOCKED + id, if (locked) "1" else null); update(id) { it.copy(locked = locked) }; if (!locked) { a.heard.clear(); a.tell.trySend(Unit) } }

    /** Pulls [room] from one peer (or every connected one) now and reports what happened. */
    suspend fun requestFeed(room: String) {
        val candidates = peers.value.filter { it.online && it.hello?.remote == true && it.health?.beat?.roomId == room }
        if (candidates.none { p -> runCatching { live[p.peerId]?.session?.request(Msg("REFRESH", room = room), 4000) }.getOrNull() != null })
            throw PeerError("No paired computer monitoring this LIVE")
    }

    suspend fun syncNow(room: String, peerId: String? = null): SyncReport {
        val targets = live.filter { (peerId == null || it.key == peerId) && it.value.hello != null }
        if (targets.isEmpty()) throw PeerError("No paired app is connected")
        return targets.map { sync(it.key, it.value, room) }.last()
    }

    private suspend fun sync(id: String, a: Active, room: String): SyncReport = a.lock.run {
        lock()
        try {
            update(id) { it.copy(syncing = true) }
            val r = engine.pull(room, id, a.hello!!.dbEpoch, a.session.transport) { a.session.request(it) }
            // Every like changes when somebody was last seen, so not as often as the events.
            if (a.hello!!.lives >= 1 && (clock() - a.seenAt >= SEEN_MS || !beat().recording)) { a.seenAt = clock(); engine.pullSeen(room, id, a.hello!!.dbEpoch) { a.session.request(it) } }
            if (r.merged > 0) diag.info("recovery", "Recovered ${r.merged} events (${r.duplicates} already here, ${r.insideOverlap} missed while connected)")
            if (r.divergentMinutes > 0) diag.warn("recovery", "${r.divergentMinutes} minutes still differ from the other app")
            update(id) { it.copy(lastSyncAt = clock(), lastReport = r, problem = null) }
            if (r.merged > 0 && !beat().recording) notifyHistory(id)
            if (r.gifts.isNotEmpty()) recovered(room, r)
            r
        } catch (e: PeerError) { if (e.message !in setOf("NO_SESSION")) diag.warn("recovery", "Sync: ${e.message}"); throw PeerError(EXPLAIN[e.message] ?: e.message!!) } finally { update(id) { it.copy(syncing = false) }; unlock() }
    }

    private suspend fun past(id: String, a: Active) { a.lock.lock(); try { val n = engine.pullPast(id, a.hello!!.dbEpoch, a.session.transport, currentRoom()) { a.session.request(it) }; if (n > 0) diag.info("recovery", "Compared $n older LIVEs with the other app") } finally { a.lock.unlock() } }

    /** Asks every connected app to show a comment now. With each name comes null when it did, or the reason why not. */
    suspend fun show(c: CommentAsk) = ask(Msg("COMMENT", comment = c))
    suspend fun show(d: DonationAsk) = ask(Msg("DONATION", donation = d))
    suspend fun adjustOverlay(peerId: String, edit: app.liverelay.core.alerts.OverlayEdit) =
        ask(Msg("LAYOUT", layoutEdit = edit), peerId).singleOrNull()?.let { it.second == null } == true

    suspend fun showGuest(g: GuestAsk) = ask(Msg("GUEST", guest = g))
    suspend fun share(s: app.liverelay.core.donations.DonationSetup, peerId: String? = null) = ask(Msg("SOCIABUZZ", sociabuzz = s), peerId)
    private suspend fun ask(m: Msg, peerId: String? = null): List<Pair<String, String?>> = coroutineScope {
        live.filter { it.value.hello != null && (peerId == null || it.key == peerId) }.map { (id, a) -> async { (_peers.value.find { it.peerId == id }?.name ?: "the paired app") to try { a.session.request(m, 3_000); null } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "LOST" } } }.awaitAll()
    }

    /** Something in our state that the other app shows has just changed; the next beat would come too late. */
    fun trackScreens() = scope.launch {
        if (host) launch { peers.map { list -> list.mapNotNull { it.savedPhone() } }.distinctUntilChanged().collect { beatNow() } }
        peers.map { routes(store.deviceId, it) }.distinctUntilChanged().collect { _screens.value = it; beatNow() }
    }

    fun beatNow() = live.values.forEach { it.pulse.trySend(Unit) }

    // ------------------------------------------------------------------ update lease

    /** Asks the backup app to keep recording while this one installs an update. */
    suspend fun requestLease(room: String): LeaseMsg {
        val ask = leases.begin() ?: return LeaseMsg("REQUEST", reason = "The other app is updating right now")
        var answer: LeaseMsg? = null
        try {
            for ((id, a) in live) {
                if (_peers.value.find { it.peerId == id }?.health?.backupFor(room, clock()) != true) continue
                answer = try { a.session.request(Msg("LEASE", lease = ask.copy(roomId = room)), 5_000).lease } catch (_: PeerError) { null }
                if (answer?.granted == true) break
            }
        } finally { leases.finish(answer) }
        return answer ?: LeaseMsg("REQUEST", reason = "No paired app is recording this LIVE")
    }
    suspend fun resumed(leaseId: String) { leases.endMine(); live.values.forEach { runCatching { it.session.request(Msg("LEASE", lease = LeaseMsg("RESUMED", leaseId)), 5_000) } } }

    private fun report(e: Exception) { if (e is UnauthorizedPeer) diag.warn("recovery", "UNAUTHORIZED_PEER: ${e.message}") else diag.info("recovery", "Peer connection: ${e.message}") }
    private fun hello() = Hello(store.deviceId, deviceName, platform, store.appVersion, listOf(protocol.first, protocol.last), listOf(Versions.EVENT_SCHEMA_MIN_READ, Versions.EVENT_SCHEMA), store.epoch, if (team != null) 1 else 0, 1, overlay = receiveFeed != null, remote = onControl != null, hasScreen = hasScreen(), supportsUnpair = true, archive = true, motion = true)

    companion object {
        const val TCP_PORT = 47655; const val UDP_PORT = 47654; const val OFFER_MS = 300_000L; private const val SEEN_MS = 300_000L; private const val SHORT: Byte = 2
        /** Role stored for the other app's pairing: did we dial it, or does it dial us? */
        const val CLIENT = "CLIENT"; const val HOST = "HOST"
        private const val OPEN = "open_invite"; private const val WAITING = "waiting_invite"; private const val LOCKED = "lists_locked:"; private const val DEVICE = "device_of:"
        private val EXPLAIN = mapOf("NO_SESSION" to "The other app has not recorded this LIVE", "MODE_MISMATCH" to "The other app is in a different mode")

        /** Unguessable address on the relay; the relay itself cannot read anything. */
        fun mailbox(secret: ByteArray) = Crypto.hkdf(secret, ByteArray(0), "liverelay/1/mailbox").let { b -> b.joinToString("") { "%02x".format(it) } }

        private fun interfaces() = runCatching { NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback } }.getOrDefault(emptyList())
            .sortedBy { n -> if (listOf("virtual", "hyper-v", "vethernet", "vmware", "docker", "wsl", "tap", "tun").any { it in "${n.name} ${n.displayName}".lowercase() }) 1 else 0 }
        fun localAddresses(): List<String> = interfaces().flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.mapNotNull { it.hostAddress }.distinct().take(4)
        /** Windows reports self-assigned IPv4 addresses (169.254…) as IPv6 with a scope, which cannot be connected to. */
        internal fun plainAddress(a: InetAddress): String { val b = a.address; return if (b.size == 16 && (0..9).all { b[it] == 0.toByte() } && b[10] == (-1).toByte() && b[11] == (-1).toByte()) InetAddress.getByAddress(b.copyOfRange(12, 16)).hostAddress!! else a.hostAddress!! }
        private fun broadcasts() = interfaces().flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast?.hostAddress }
    }
}
