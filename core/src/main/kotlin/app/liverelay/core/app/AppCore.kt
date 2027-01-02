package app.liverelay.core.app

import app.liverelay.core.alerts.*
import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.donations.*
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.highlight.*
import app.liverelay.core.players.*
import app.liverelay.core.recovery.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimConnector
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.sim.SimUser
import app.liverelay.core.store.*
import app.liverelay.core.team.*
import app.liverelay.core.team.Shared
import app.liverelay.core.update.*
import app.liverelay.db.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File

/** What the two platforms do differently. */
interface Platform {
    val name: String
    val deviceName: String
    val version: String
    val dataDir: File
    fun openStore(mode: Mode, fileName: String = mode.file): LiveStore
    val connector: (apiKey: () -> String?) -> LiveConnector
    val relay: RelayDialer?
    val donations: DonationSource? get() = null
    val exchangeRates: RateSource? get() = null
    val isHost: Boolean
    /** True when the system still asks the user after [install] and then ends this app itself: recording goes on until that moment. */
    val installerAsksFirst: Boolean get() = false
    /** Only test builds return true. The signature is checked either way. */
    val plainHttpUpdates: Boolean get() = false
    val updateUrl: String
    val updateKey: String
    fun asset(m: Manifest): Asset?
    /** Plays one sound and returns when it has finished. Throws when it cannot be played. */
    suspend fun play(job: SoundJob)
    /** Plays a sound from the internet, a voice message for example, and returns when it has finished. */
    suspend fun stream(url: String, volume: Int) { error("not possible on this device") }
    /** A video can be shown above other apps here. */
    val showsVideo: Boolean get() = false
    /** Where the streamer's own sounds are kept. */
    val soundsDir: File get() = File(dataDir, "sounds")
    /** Reads a sound file of any kind this system understands. */
    suspend fun decode(file: File): Pcm = Pcm.fromWav(file.readBytes())
    /** Sounds packed into a build made for one person. The public builds have none. */
    fun starterSounds(): Map<AlertKind, ByteArray> = emptyMap()
    /** False when the system keeps pop-ups away from the screen: the streamer has not allowed them yet. */
    val popupsSeen: Boolean get() = true
    /** An update waited for the end of the LIVE. True when the system lets the user begin it instead, for example with a notification. */
    fun announceUpdate(m: Manifest): Boolean = false
    /** A new version is out: tells the user outside of the app. [open] brings LiveRelay to the front, with its page Updates. */
    fun announceVersion(m: Manifest, open: () -> Unit) {}
    /** The user has seen it. */
    fun forgetVersion() {}
    /** Starts the system installer. Returns an error text, or null when it was started. */
    suspend fun install(file: File, m: Manifest): String?
}

/** How the screens look; AUTO follows the phone or Windows. */
@Serializable enum class Look(val label: String) { LIGHT("Light"), DARK("Dark"), AUTO("Automatic") }

@Serializable
data class AppSettings(
    val apiKey: String = "", val waitForLive: Boolean = false, val relayUrl: String = "", val alertsOnThisDevice: Boolean = true, val rawDays: Int = 7,
    val autoCheckUpdates: Boolean = true, val simulationAlerts: Boolean = true, val shareDiagnostics: Boolean = false, val alerts: AlertConfig = AlertConfig(),
    /** The user does not want to be asked again to allow pop-ups. */
    val popupHintOff: Boolean = false,
    /** Somebody has opened a card, or does not want to be told that it can be opened. */
    val cardHintOff: Boolean = false,
    /** TikTok usernames that may use the player commands without being a moderator. */
    val look: Look = Look.LIGHT,
    /** On the streamer's phone: the paired computer may only look at Players, VIPs and special guests. */
    val listsLocked: Boolean = false,
    /** The comments above the game, on the streamer's phone. Whether they are there is kept together with the paired app. */
    val chat: ChatConfig = ChatConfig(),
    val overlays: OverlayOptions = OverlayOptions(),
)

/** Everything a screen needs about one session, read in one go. */
data class Snapshot(
    val mode: Mode, val session: Session?, val stats: SessionStats?, val gifters: List<Gifter>, val activity: List<LiveStore.Activity>, val coverage: Coverage,
    val giftTypes: List<GiftTypeTotals>, val viewers: List<Pair<Long, Long>>, val giftTimes: List<Pair<Long, Long>>, val takenAt: Long,
    /** This LIVE is being recorded right now. */
    val recording: Boolean = false,
    /** Ten people who tapped most in this LIVE. */
    val tappers: List<Viewer> = emptyList(),
) {
    /** Length of the LIVE so far, or of what we watched when TikTok did not say when it began. */
    val durationMs: Long? get() = session?.let { s -> val start = s.live_started_at ?: coverage.segments.firstOrNull()?.from ?: return@let null
        maxOf(0, (s.live_ended_at ?: if (recording) takenAt else coverage.segments.lastOrNull()?.to ?: takenAt) - start) }
    /** Until when this device recorded the LIVE on screen, if that stopped before anybody saw its end and no paired app went on. */
    val until: Long? get() = if (recording || session == null || session.live_ended_at != null) null else coverage.segments.lastOrNull()?.takeIf { it.kind == Coverage.Kind.LOCAL }?.to
    /** False until the database has been read once: "nothing recorded" would be a false alarm before that. */
    val loaded get() = takenAt > 0
    companion object { fun empty(mode: Mode) = Snapshot(mode, null, null, emptyList(), emptyList(), Coverage(emptyList(), false), emptyList(), emptyList(), emptyList(), 0) }
}

/** A LIVE that is over and that the user has not been told about yet. */
data class EndedLive(val session: Session, val gaps: Int, val missingMs: Long,
    /** Set when recording stopped before the end. */
    val until: Long? = null)
/** The LIVE on the pages goes on at TikTok, but this device has not recorded it since [until]. */
data class MissedLive(val session: Session, val until: Long)

/** Gifts that a paired app recorded while this one was away. They never pop up, so this is how the streamer hears of them. */
data class Away(val sessionId: String, val gifts: Long, val people: List<String>)

data class Notice(val text: String, val error: Boolean = false, val at: Long = System.currentTimeMillis())

/** The whole application without its screens. Android and Windows run the same instance of this class. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppCore(val platform: Platform, private val scope: CoroutineScope) {
    val diag = Diagnostics(File(platform.dataDir, "logs"))
    private val guard = CoroutineExceptionHandler { _, e -> diag.error("app", "${e.javaClass.simpleName}: ${e.message}") }
    private val bg = CoroutineScope(scope.coroutineContext + Dispatchers.Default + guard)

    inner class Lane(val mode: Mode, val connector: LiveConnector, val store: LiveStore, val diag: Diagnostics) {
        init { store.serverOffset = { monitor.state.value.serverOffset } }
        val monitor: Monitor = Monitor(store, connector, bg, diag)
        internal val watch = if (mode != Mode.PRODUCTION) GuestWatch() else GuestWatch(store.setting(GUESTS_TOLD)?.let { runCatching { LiveJson.decodeFromString(TOLD_AT, it) }.getOrNull() }.orEmpty()) { store.putSetting(GUESTS_TOLD, LiveJson.encodeToString(TOLD_AT, it)) }
        val alerts = AlertEngine(AlertConfig(), slots = ::places, followedBefore = store::followedBefore, quiet = { _donation.value == null }) { kind, key, outcome, detail -> log(key, kind, outcome, detail) }
        /** The newest comments, for the streamer's screen. */
        internal val chat = ScreenChat()
        internal val firsts = LiveWatch({ places(AlertKind.TOP) }, { places(AlertKind.TAPPER) }, { team.goal(it.takeIf { mode == Mode.PRODUCTION }) },
            if (mode != Mode.PRODUCTION) Led() else store.setting(LED)?.let { runCatching { LiveJson.decodeFromString(Led.serializer(), it) }.getOrNull() } ?: Led(), alerts, { monitor.state.value.sessionId?.let(store::session)?.let { s -> s.live_started_at != null && s.first_monitored <= s.live_started_at + 3 * 60_000 } == true },
            { u -> monitor.state.value.sessionId?.let { store.tapper(it, u) }?.let(::tapper) }, { monitor.state.value.sessionId?.let(store::countTappers) ?: 0 }) { if (mode == Mode.PRODUCTION) store.putSetting(LED, LiveJson.encodeToString(Led.serializer(), it)) }
        private fun places(k: AlertKind): List<Place> { val id = monitor.state.value.sessionId ?: return emptyList(); return if (k == AlertKind.TOP) store.top(id, 50).map { Place(it.user_id, it.displayName, it.total_coins, it.avatar_url) } else store.topTappers(id, 3).map(::tapper) }
        private fun tapper(v: Viewer) = Place(v.user_id, v.displayName, v.taps, v.avatar_url)
        internal fun log(key: String?, kind: AlertKind, outcome: AlertOutcome, detail: String?) = store.update { it.insertDelivery(monitor.state.value.sessionId, key, kind.name, outcome.name, store.clock(), detail) }
    }
    /** How many pop-ups fit on the screen at once. Set by the platform: three upright, two sideways. */
    @Volatile var popupPlaces = 3
    private val _donation = MutableStateFlow<DonationCard?>(null)
    /** How many of them have room beside the donation that is up. Set by whoever draws it; the others wait until it is over. */
    @Volatile var popupsBesideDonation = 3
    private fun places() = if (_donation.value == null) popupPlaces else minOf(popupPlaces, popupsBesideDonation)

    val production: Lane = Lane(Mode.PRODUCTION, platform.connector { settings.value.apiKey }, platform.openStore(Mode.PRODUCTION), diag)
    val settings: MutableStateFlow<AppSettings> = MutableStateFlow(production.store.setting(SETTINGS)?.let { runCatching { LiveJson.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }?.let { it.copy(alerts = it.alerts.cleaned()) } ?: AppSettings(alertsOnThisDevice = platform.name == "android"))
    /** What this app and the paired one keep together. Beside the settings, so it stays when recorded LIVEs are deleted. */
    private val team = TeamBook(production.store, bg)
    /** Players the owner of the LIVE lets go first. */
    val vips: StateFlow<List<Vip>> = team.vips
    fun saveVip(vip: Vip) = change { team.saveVip(vip) }
    fun removeVip(id: String) = change { team.removeVip(id) }
    /** One match was played. */
    fun useVipMatch(id: String) = change { team.useVipMatch(id) }
    /** People whose arrival is announced to the streamer. */
    val guests: StateFlow<List<Guest>> = team.guests
    /** When they last came, by username. */
    val came: StateFlow<Map<String, Came>> = team.came
    /** Returns false when this is no TikTok username. */
    fun addGuest(username: String): Boolean { val h = Monitor.cleanUsername(username) ?: return false; change { team.addGuest(h) }; return true }
    fun removeGuest(handle: String) = change { team.removeGuest(handle) }
    /** Whose card is open, above any page. */
    val personCard = MutableStateFlow<String?>(null)
    /** The page shows the card itself, beside its list. */
    val cardBeside = MutableStateFlow(false)
    fun showPerson(userId: String?) { if (userId.isNullOrBlank() || userId == LiveStore.UNKNOWN_USER) return; personCard.value = userId; if (!settings.value.cardHintOff) saveSettings { it.copy(cardHintOff = true) } }
    /** The same for somebody of whom only the username is known. */
    fun showPersonCalled(handle: String) { bg.launch { lane.value.store.userCalled(handle)?.let(::showPerson) ?: run { notice.value = Notice("@$handle is in no recorded LIVE yet") } } }
    /** The goal for the likes of the LIVE in [room], which has [likes] now. 0 when there is none. */
    fun likeGoal(room: String?, likes: Long): Long = team.goal(room).let { if (it.on) it.at(likes).second else 0 }
    /** Moves when a like goal was typed here or on the paired app. */
    val likeGoals = team.goals
    /** Returns what is wrong with the number, or null. 0 switches the goal off. */
    fun setLikeGoal(goal: Long, room: String?, likes: Long): String? { if (goal !in 0..LikeGoal.MOST) return "Please type a smaller number."; if (goal in 1 until LikeGoal.LEAST) return "The smallest goal is ${"%,d".format(LikeGoal.LEAST)} likes."; if (goal in 1..likes) return "There are ${"%,d".format(likes)} likes already. Please type a higher number."
        if (goal != likeGoal(room, likes)) change { team.setGoal(goal, room, likes) }; return null }
    /** The streamer has closed the lists, so this app may only look at them. */
    val listsClosed: StateFlow<Boolean> by lazy { peers.peers.map { l -> l.any { it.locked } }.stateIn(bg, SharingStarted.Eagerly, false) }
    private fun change(f: () -> Unit) { if (listsClosed.value) notice.value = Notice(CLOSED, true) else f() }
    /** Sessions run in these two never touch the production database; each has its own file. */
    val observer by lazy { Lane(Mode.OBSERVER, platform.connector { settings.value.apiKey }, platform.openStore(Mode.OBSERVER), Diagnostics(null)) }
    private var sim: SimConnector? = null
    private val simState = MutableStateFlow<Lane?>(null)
    private var simLane: Lane? get() = simState.value; set(v) { simState.value = v }
    private var simAlerts: Job? = null
    private val simStore by lazy { platform.openStore(Mode.SIMULATION) }

    private val _mode = MutableStateFlow(Mode.PRODUCTION)
    val mode: StateFlow<Mode> = _mode
    private val laneFlow = MutableStateFlow(production)
    val lane: StateFlow<Lane> = laneFlow
    val monitorState: StateFlow<MonitorState> = laneFlow.flatMapLatest { it.monitor.state }.stateIn(bg, SharingStarted.Eagerly, MonitorState())
    /** A past session chosen by the user; null follows the current one. */
    val viewing = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<Notice?>(null)
    @Volatile private var updating = false

    val peers: PeerManager = PeerManager(production.store, platform.isHost, platform.deviceName, platform.name, diag, bg, ::beat, { production.monitor.state.value.roomId }, platform.relay, showComment = ::commentFrom, showDonation = ::donationFrom, takeSociabuzz = ::sociabuzzFrom,
        team = TeamSide(team::records, { isScreen() && settings.value.listsLocked }, { _, records -> team.take(records, isScreen() && settings.value.listsLocked) }), adjust = ::editOverlay, showGuest = ::guestFrom, receiveFeed = ::receiveFeed, recovered = ::recovered, joined = { i, _ -> if (settings.value.relayUrl.isBlank()) saveSettings { it.copy(relayUrl = i.relay) }; notice.value = Notice("The two devices are paired") })

    // ------------------------------------------------------------------ while this app was away

    private val _away = MutableStateFlow<Away?>(null)
    /** Shown once, until somebody closes or opens it. */
    val away: StateFlow<Away?> = _away
    private val missed = HashMap<String, MutableSet<String>>()
    /** Gifts that came between two of our own recordings, or since the last one. What came before we first looked is a late start, and what we missed while connected is too little to speak of. */
    private fun recovered(room: String, r: SyncReport) { val m = production.monitor.state.value; if (m.roomId != room || m.sessionId == null) return; val s = production.store; val id = m.sessionId
        val mine = s.spans(id).filter { it.origin == "LOCAL" }.map { it.started_at..(it.ended_at ?: Long.MAX_VALUE) }; val first = mine.minOfOrNull { it.first } ?: return
        val new = r.gifts.filter { (at, _) -> at > first && mine.none { at in it } }.map { it.second }; if (new.isEmpty()) return
        synchronized(missed) { missed.keys.retainAll(setOf(id)); val streaks = missed.getOrPut(id) { HashSet() }; streaks += new
            val all = s.allTransactions(id).filter { it.streak_key in streaks && it.provenance == "PEER" }; if (all.isEmpty()) return; val names = s.gifters(id).associate { it.user_id to it.displayName }
            val people = all.groupBy { it.user_id }.entries.sortedByDescending { (_, l) -> l.sumOf { it.quantity * (it.unit_coins ?: 0) } }.map { names[it.key] ?: "Someone" }
            _away.value = Away(id, all.sumOf { it.quantity }, people) } }
    fun awaySeen() { synchronized(missed) { missed.clear() }; _away.value = null }


    // ------------------------------------------------------------------ sounds and pop-ups

    private val library = SoundLibrary(platform.soundsDir)
    /** Every sound the streamer added, as used in [AlertRule.sound]. */
    val sounds = MutableStateFlow(library.list())
    /** Tries out settings: same rules, same pop-ups, same sounds, nothing stored. */
    private val trial = AlertEngine(AlertConfig(), slots = ::places, comboMs = 5_000, quiet = { _donation.value == null })
    /** Two sounds never play over each other, whatever they belong to. */
    private val speaker = Mutex()
    /** True while the streamer drags the pop-up to where it should be. */
    val placing = MutableStateFlow(false)
    /** True while the player list is on the phone's screen: pop-ups would cover the player who is next. Sounds go on. */
    val popupsInTheWay = MutableStateFlow(false)
    /** LiveRelay itself is in front, so its own words must not show through the pop-ups. Not set where the see-through is chosen. */
    val inFront = MutableStateFlow(false)
    /** What is to be drawn above everything else right now. */
    val popups: StateFlow<List<AlertCard>> = combine(production.alerts.cards, trial.cards, simState.flatMapLatest { it?.alerts?.cards ?: flowOf(emptyList()) }, popupsInTheWay) { real, test, sim, hide ->
        if (hide) emptyList() else (real + test.map { it.copy(id = "t" + it.id, simulated = it.kind.isArrival) } + sim.map { it.copy(id = "s" + it.id, simulated = true) }).take(places()) }.stateIn(bg, SharingStarted.Eagerly, emptyList())

    // ------------------------------------------------------------------ comments on the screen

    /** The switch that both apps share: comments above the game on the streamer's phone. */
    val screen = team.screen
    val self = ScreenTarget(production.store.deviceId, platform.deviceName.take(60).ifBlank { "Phone" })
    init {
        peers.onRemoved = { device, last ->
            if (last) team.leaveTeam() else if (platform.isHost) team.releaseTarget(device)
        }
        val paired = peers.peers.value
        if (paired.isEmpty()) team.leaveTeam()
    }

    fun isScreen() = !platform.isHost && (screen.value?.id?.let { it == self.id } ?: peers.peers.value.isEmpty())
    val isStreaming = combine(screen, peers.peers) { _, _ -> isScreen() }
        .stateIn(bg, SharingStarted.Eagerly, isScreen())
    /** The directory includes offline phones. It never grants an online route. */
    fun streamingPhones(paired: List<PeerStatus> = peers.peers.value,
                        routes: List<ScreenRoute> = peers.screens.value): List<ScreenTarget> {
        if (paired.isEmpty()) return emptyList()
        val known = if (platform.isHost) paired.mapNotNull { it.savedPhone() }
        else listOf(self) + paired.filter { it.online }
            .flatMap { it.health?.beat?.phones.orEmpty().take(32) }
        val computers = if (platform.isHost) setOf(self.id) else paired.mapNotNull { it.deviceId }.toSet()
        return (known + routes.map { it.target }).filter { it.valid() && it.id !in computers }
            .distinctBy { it.id }.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
    }

    fun selectScreen(phone: ScreenTarget) {
        val choice = streamingPhones().firstOrNull { it.id == phone.id } ?: return
        if (screen.value?.id != choice.id) team.select(choice)
    }
    val overlayIssue = MutableStateFlow<String?>(null)
    val refreshOverlay = MutableStateFlow(0)
    val muted = MutableStateFlow(false)
    private val remoteSounds = RemoteSounds(platform, library, ::saveAlerts, { settings.value.alerts }, muted, speaker) {
        sounds.value = library.list()
    }

    // At most one in flight and one queued sample. A final edit invalidates queued previews.
    private val motionLock = Mutex()
    private val outgoing = kotlinx.coroutines.channels.Channel<Pair<Long, Control>>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val generation = java.util.concurrent.atomic.AtomicLong()
    private val transient = MutableStateFlow<Control?>(null)
    val motion = transient.asStateFlow()
    private var expiry: Job? = null

    @Synchronized private fun displayMotion(c: Control?) {
        expiry?.cancel()
        transient.value = c
        if (c != null) expiry = bg.launch {
            delay(1200)
            transient.compareAndSet(c, null)
        }
    }

    fun moving(edit: OverlayEdit) {
        if (edit.position == null || !edit.valid()) return
        val local = isScreen()
        val target = if (local) self.id else screen.value?.id ?: return
        if (!local && peers.screens.value.none { it.target.id == target && it.layout?.highlight != null }) return
        outgoing.trySend(generation.get() to Control(target, if (local) "mirror" else "drag", edit = edit))
    }

    private fun startMotion() {
        peers.onMirror = { id, e ->
            if (id == screen.value?.id && !isScreen()) displayMotion(Control(id, "mirror", edit = e))
        }
        bg.launch {
            for ((stamp, c) in outgoing) {
                try {
                    motionLock.withLock {
                        if (stamp == generation.get()) {
                            if (c.action == "mirror" && isScreen()) peers.mirror(c.edit!!)
                            else if (c.action == "drag" && c.target == screen.value?.id) peers.control(c)
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* A preview may be dropped. The final control reports errors. */ }
                delay(45)
            }
        }
    }

    suspend fun remote(c: Control): Control {
        if (c.target != screen.value?.id) throw PeerError("Streaming device changed")
        if (c.action == "layout") {
            generation.incrementAndGet()
            return motionLock.withLock {
                if (c.target != screen.value?.id) throw PeerError("Streaming device changed")
                if (isScreen()) handleRemote(c) else peers.control(c)
            }
        }
        return if (isScreen()) handleRemote(c) else peers.control(c)
    }
    suspend fun sendSound(id: String, k: AlertKind, name: String, file: File) =
        remoteSounds.send(id, k, name, file, ::remote)

    private suspend fun handleRemote(c: Control): Control {
        // The first control can beat the initial team snapshot on a fresh connection.
        // Wait for our assignment, never display on an unassigned phone.
        if (!platform.isHost && c.target == self.id && screen.value == null)
            withTimeoutOrNull(2500) { screen.first { it != null } }
        if (screen.value?.id != self.id || !isScreen() || c.target != self.id) throw PeerError("Streaming device changed")
        val monitor = production.monitor
        when (c.action) {
            "highlight" -> commentFrom("Moderator", c.comment ?: throw PeerError("Missing comment"))
            "drag" -> {
                val edit = c.edit ?: throw PeerError("Missing edit")
                val layout = phoneLayout()?.expanded() ?: throw PeerError("OFF")
                if (edit.position == null || !edit.valid() || layout.wide != edit.wide ||
                    layout.layers[edit.layer]?.locked != false) throw PeerError("Invalid position")
                displayMotion(Control(self.id, "drag", edit = edit))
                return Control(self.id, "ok")
            }
            "layout" -> editOverlay(c.edit ?: throw PeerError("Missing edit"))
            "refresh", "sync" -> {
                val room = monitor.state.value.roomId ?: throw PeerError("No LIVE")
                if (c.action == "sync") {
                    peers.syncNow(room)
                    try { peers.requestFeed(room) } catch (_: PeerError) { /* log can outlive the live feed */ }
                } else peers.requestFeed(room)
            }
            "restart" -> {
                if (!platform.popupsSeen) throw PeerError("Allow overlays on the phone")
                refreshOverlay.update { it + 1 }
            }
            "reset" -> {
                val wide = phoneLayout()?.wide ?: throw PeerError("Screen unavailable")
                editOverlay(OverlayEdit(Layer.CHAT, wide, position = ChatConfig().place(wide)))
            }
            "reconnect" -> monitor.reconnect()
            else -> return remoteSounds.apply(c, ::isScreen)
        }
        peers.beatNow()
        return Control(self.id, "ok")
    }

    val announcement = team.announcement
    val secondAnnouncement = team.second
    fun announce(value: Announcement, second: Boolean = false) = team.announce(value, second)
    fun moveAnnouncement(drag: AnnouncementDrag, second: Boolean = false) = team.moveAnnouncement(drag, second)
    // The queue uses the recording session, never the past session open on the dashboard.
    val queuePlayers = MutableStateFlow<List<Waiting>>(emptyList())
    private val queueRoom = MutableStateFlow<String?>(null)
    val queueVisible = combine(queueRoom, isStreaming) { room, active -> room != null && active }.stateIn(bg, SharingStarted.Eagerly, false)
    private var queueTimer: Job? = null

    private var answeredRoom: String? = null
    private var answeredAt = 0L
    @Synchronized private fun answerQuestion(room: String, now: Long) {
        if (!isScreen() || queueRoom.value != null || production.monitor.state.value.roomId != room ||
            (answeredRoom == room && now - answeredAt < 60_000)) return
        answeredRoom = room
        answeredAt = now
        displayQueue(QueueRequest.TIMED)
    }

    @Synchronized fun displayQueue(request: QueueRequest) {
        val m = production.monitor.state.value
        if (request != QueueRequest.HIDE && (!isScreen() || !m.recording || m.roomId == null)) return
        if (request == QueueRequest.TIMED && queueRoom.value != null && queueTimer == null) return
        if (request != QueueRequest.HIDE) production.alerts.queue(PlayerQueue(emptyList()), m.roomId!!)
        queueTimer?.cancel()
        queueTimer = null
        queueRoom.value = m.roomId.takeUnless { request == QueueRequest.HIDE }
        if (request == QueueRequest.TIMED) queueTimer = bg.launch {
            delay(10_000)
            synchronized(this@AppCore) {
                if (queueTimer == coroutineContext[Job]) queueRoom.value = null
            }
        }
    }

    val phoneSize = MutableStateFlow(0 to 0)
    val noticeSize = MutableStateFlow(0 to 0)
    val secondSize = MutableStateFlow(0 to 0)
    fun phoneLayout(): OverlayLayout? {
        val (w, h) = phoneSize.value
        if (platform.isHost || w <= 0 || h <= 0) return null
        val s = settings.value
        val options = s.overlays
        val b = secondAnnouncement.value
        val a = announcement.value
        val c = s.chat
        val p = s.alerts.popup
        val layers = mapOf(
            Layer.CHAT to LayerConfig(c.upright, c.sideways, c.size, options.chatOpacity, options.chatLocked, chatOn.value),
            Layer.NOTICE to LayerConfig(a.upright, a.sideways, a.size, options.noticeOpacity, a.stay, a.enabled),
            Layer.QUEUE to options.queue.copy(shown = queueRoom.value != null),
            Layer.ALERTS to LayerConfig(p.upright, p.sideways, p.size, p.opacity, options.alertsLocked, p.enabled),
            Layer.DONATION to (options.donation ?: LayerConfig(PopupPlace(.5f, s.alerts.donations.place), PopupPlace(.5f, .32f), p.size))
        )
        return OverlayLayout(w, h, layers, queuePlayers.value.size, noticeSize.value.first, noticeSize.value.second,
            platform.popupsSeen, production.monitor.state.value.recording,
            LayerConfig(b.upright, b.sideways, b.size, options.secondOpacity, b.stay, b.enabled),
            options.card(c).copy(shown = s.alerts.comment.enabled), secondSize.value.first, secondSize.value.second)
    }

    @Synchronized fun editOverlay(e: OverlayEdit) {
        if (!isScreen()) throw PeerError("Wrong phone")
        val layout = phoneLayout()?.expanded() ?: throw PeerError("OFF")
        if (!e.valid() || (e.reset || e.position != null) && e.wide != layout.wide) throw PeerError("STALE")
        val original = layout.layers.getValue(e.layer)
        if ((e.position != null || e.reset) && original.locked) throw PeerError("LOCKED")
        val s = settings.value
        val v = if (!e.reset) original.edit(e) else {
            val at = when (e.layer) {
                Layer.CHAT -> ChatConfig().place(e.wide)
                Layer.HIGHLIGHT -> s.chat.place(e.wide)
                Layer.NOTICE -> Announcement().place(e.wide)
                Layer.NOTICE2 -> Announcement.second().place(e.wide)
                Layer.QUEUE -> OverlayOptions().queue.at(e.wide)
                Layer.ALERTS -> PopupConfig().place(e.wide)
                Layer.DONATION -> PopupPlace(.5f, if (e.wide) .32f else s.alerts.donations.place)
            }
            original.edit(OverlayEdit(e.layer, e.wide, position = at))
        }
        if (e.layer == Layer.ALERTS && v.locked) placing.value = false
        if (e.layer == Layer.HIGHLIGHT && !v.shown) comments.clear()
        when (e.layer) {
            Layer.CHAT -> {
                e.shown?.let(::setChat)
                saveSettings { s -> s.copy(chat = s.chat.copy(upright = v.portrait, sideways = v.landscape, size = v.size),
                    overlays = s.overlays.copy(chatLocked = v.locked, chatOpacity = v.opacity)) }
            }
            Layer.NOTICE, Layer.NOTICE2 -> {
                val second = e.layer == Layer.NOTICE2
                if (e.opacity != null) saveSettings { it.copy(overlays = if (second)
                    it.overlays.copy(secondOpacity = v.opacity) else it.overlays.copy(noticeOpacity = v.opacity)) }
                else announce((if (second) secondAnnouncement else announcement).value.copy(
                    enabled = v.shown, stay = v.locked, size = v.size, upright = v.portrait, sideways = v.landscape), second)
            }
            Layer.HIGHLIGHT -> saveSettings { current ->
                val options = current.overlays
                val move = e.position != null || e.reset
                current.copy(overlays = options.copy(highlight = v,
                    detachedPortrait = if (move && !e.wide) !e.reset else options.detachedPortrait,
                    detachedLandscape = if (move && e.wide) !e.reset else options.detachedLandscape),
                    alerts = current.alerts.copy(comment = current.alerts.comment.copy(enabled = v.shown)))
            }
            Layer.QUEUE -> if (e.shown != null) {
                if (!layout.recording && e.shown) throw PeerError("OFF")
                displayQueue(if (e.shown) QueueRequest.PIN else QueueRequest.HIDE)
            } else saveSettings { it.copy(overlays = it.overlays.copy(queue = v.copy(shown = true))) }
            Layer.ALERTS -> saveSettings { s -> s.copy(alerts = s.alerts.copy(popup = s.alerts.popup.copy(
                upright = v.portrait, sideways = v.landscape, size = v.size, opacity = v.opacity, enabled = v.shown)),
                overlays = s.overlays.copy(alertsLocked = v.locked)) }
            Layer.DONATION -> saveSettings { it.copy(overlays = it.overlays.copy(donation = v)) }
        }
        if (motion.value?.edit?.layer == e.layer) displayMotion(null)
    }

    private fun watchLayout() {
        if (platform.isHost) return
        bg.launch {
            production.current().collect { (id, live) ->
                if (!live || id == null || queueRoom.value != production.monitor.state.value.roomId) displayQueue(QueueRequest.HIDE)
            }
        }
        bg.launch {
            merge(phoneSize, noticeSize, secondSize, settings, announcement, secondAnnouncement, chatOn, queueRoom, queuePlayers)
                .map { phoneLayout() }.distinctUntilChanged().collect { peers.beatNow() }
        }
    }

    // The compact feed is immediately available, including on the first open.
    private data class Preview(val source: ScreenChat, val session: String, val rows: List<ChatLine>)
    @Volatile private var preview: Preview? = null
    fun historyPreview(view: ChatView): ChatPage {
        val source = chatFrom.value
        val lane = if (source === production.chat) production else simLane
        val cached = preview?.takeIf { it.source === source && it.session == lane?.monitor?.state?.value?.sessionId }
        return ChatPage(cached?.rows?.takeIf { it.lastOrNull()?.id == view.lines.lastOrNull()?.id && it.lastOrNull()?.gift == view.lines.lastOrNull()?.gift } ?: view.lines)
    }

    fun fullHistory() = history(ChatReader()).map { it.rows }

    fun history(reader: ChatReader): Flow<ChatPage> = chatFrom.flatMapLatest { source ->
        val l = when (source) {
            production.chat -> production
            simLane?.chat -> simLane
            else -> null
        }
        if (source == null) return@flatMapLatest flowOf(ChatPage(emptyList()))
        if (l == null) return@flatMapLatest trialHistory.map { ChatPage(it, arrivals = it.size.toLong()) }
        l.current().flatMapLatest { (id, live) ->
            if (id == null || !live) return@flatMapLatest flowOf(ChatPage(emptyList()))
            flow {
                val badges = ChatVips()
                val window = ChatHistory(l.store, id)
                val pages = combine(l.store.revision.conflateRevisions(), reader.request) { _, _ -> Unit }
                    .transform { if (window.update(reader)) emit(window.page()) }
                val roles = combine(activeChatVips, guests, came) { active, list, seen ->
                    Triple(active, list.mapTo(hashSetOf()) { it.handle.lowercase() },
                        list.mapNotNullTo(hashSetOf()) { seen[it.handle]?.userId })
                }.distinctUntilChanged()
                combine(pages, roles) { page, (active, handles, ids) ->
                    val mapped = if (l === production && active.isNotEmpty()) badges.apply(page.rows, active) else page.rows
                    val rows = if (handles.isEmpty() && ids.isEmpty()) mapped else mapped.map { row ->
                        row.copy(special = row.handle?.lowercase() in handles || row.userId in ids)
                    }
                    if (page.after == null) preview = Preview(l.chat, id, rows.takeLast(32))
                    page.copy(rows = rows)
                }.collect { emit(it) }
            }
        }
    }.flowOn(Dispatchers.IO)

    // Coalesce database writes, but never delay a user request for a page.
    private fun Flow<Long>.conflateRevisions() = flow {
        collect { emit(it); delay(250) }
    }

    fun acceptWebChat(backup: WebChatBackup, room: String, rows: List<WebChatLine>, received: Long): Int {
        val m = production.monitor.state.value
        if (!platform.isHost || !m.recording || m.roomId != room || lane.value !== production) return 0
        val result = backup.accept(rows, received + m.serverOffset, received)
        if (production.monitor.state.value.roomId == room) {
            if (result.added.size > result.fresh.size) peers.refreshChat()
            for (e in result.fresh) {
                production.chat.offer(e)
                peers.forward(e)
                lastComment = room to e.key
            }
        }
        return result.added.size
    }

    fun chatStats() = production.chat.summary()
    fun chatSkipped() = production.chat.skipped()
    fun chatRendered(ids: List<String>) { if (chatFrom.value === production.chat) production.chat.rendered(ids) }

    private fun receiveFeed(room: String, events: List<CanonicalEvent>, history: Boolean) {
        val m = production.monitor.state.value
        val id = m.sessionId ?: return
        if (!isScreen() || !chatOn.value || !m.recording || room != m.roomId) return
        val now = production.monitor.serverNow
        val items = events.filter { e ->
            e.roomId == room && e.serverTime in (now - 600_000)..(now + 30_000) &&
                e.key.length in 3..80 && e.user != null && e.user.id.length in 1..80 &&
                (e.user.avatar == null || picture(e.user.avatar)) &&
                e.stickers.orEmpty().all { it.url == null || picture(it.url) } &&
                when (e.type) {
                    EventType.CHAT -> e.gift == null && ScreenChat.eligible(e)
                    EventType.GIFT -> e.gift != null && e.gift.repeatCount in 1..1_000_000 &&
                        e.gift.groupCount in 0..100_000 && (e.gift.icon == null || picture(e.gift.icon))
                    else -> false
                }
        }
        if (items.isEmpty()) return
        production.chat.supplement(room, items, history)
        // Give the direct TikTok stream first claim. Store only missing ordinary comments.
        val comments = items.filter { it.type == EventType.CHAT }
        if (comments.isNotEmpty()) bg.launch(Dispatchers.IO) {
            delay(5_000)
            runCatching { production.store.restoreComments(id, comments) }
                .onFailure { diag.warn("recovery", "Chat backlog: ${it.javaClass.simpleName}") }
        }
    }

    val chatOn: StateFlow<Boolean> = team.chat
    fun setChat(on: Boolean) { if (on != chatOn.value) team.setChat(on) }
    /** Invented comments, while somebody tries out how it looks. */
    private val chatTrial = MutableStateFlow<ScreenChat?>(null); val chatTried: StateFlow<Boolean> = chatTrial.map { it != null }.stateIn(bg, SharingStarted.Eagerly, false)
    private val recovering = MutableStateFlow<String?>(null)
    private val chatLive = combine(production.monitor.state, recovering) { state, room ->
        state.recording || room != null && (state.phase == Phase.IDLE || state.phase == Phase.CHECKING)
    }.distinctUntilChanged()

    private fun restoreChat(ids: List<String>) {
        if (platform.isHost || !chatOn.value) return
        runCatching {
            val store = production.store
            val handle = store.setting(Monitor.INTENT) ?: return
            val session = ids.mapNotNull(store::session).filter {
                it.status == LiveStore.ACTIVE && it.streamer_handle.equals(handle, true)
            }.maxByOrNull(store::lastSeen) ?: return
            if (store.clock() - store.lastSeen(session) !in -60_000L..120_000L) return
            val room = session.room_id
            val near = store.comments(room, 40).filter { store.clock() - it.receivedAt in -60_000L..600_000L }
            production.chat.fill(room, near.asReversed())
            recovering.value = room
            bg.launch {
                withTimeoutOrNull(60_000) {
                    production.monitor.state.first { it.phase != Phase.IDLE && it.phase != Phase.CHECKING }
                }
                recovering.value = null
            }
        }.onFailure { diag.warn("alerts", "Restore comments: ${it.javaClass.simpleName}") }
    }
    private val chatFrom: StateFlow<ScreenChat?> = combine(chatTrial, team.chat.combine(isStreaming) { on, active -> on && active }, chatLive, simState.flatMapLatest { l -> l?.monitor?.state?.map { if (it.recording) l else null } ?: flowOf(null) }.distinctUntilChanged()) { test, on, live, sim ->
        test ?: if (platform.isHost || !on) null else sim?.chat ?: production.chat.takeIf { live } }.stateIn(bg, SharingStarted.Eagerly, null)
    /** What stands on this screen. Null: nothing, because it is switched off, no LIVE is recorded, or this is not the streamer's phone. */
    private val activeChatVips = vips.flatMapLatest { list ->
        flow {
            while (true) {
                val now = System.currentTimeMillis()
                val active = list.filter { it.active(now) }
                emit(active)
                val next = active.mapNotNull { it.until }.filter { it > now }.minOrNull() ?: break
                delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            }
        }
    }
    private val chatVips = ChatVips()
    /** Latest compact rows and the LIVE counters. */
    val chat: StateFlow<ChatView?> = chatFrom.flatMapLatest { source ->
        if (source !== production.chat) source?.view ?: flowOf(null)
        else combine(source.view, activeChatVips, guests, came) { view, active, list, known ->
            val lines = chatVips.apply(view.lines, active).map { line ->
                line.copy(special = list.any { g -> g.handle.equals(line.handle, true) || known[g.handle]?.userId == line.userId })
            }
            view.copy(lines = lines)
        }
    }.stateIn(bg, SharingStarted.Eagerly, null)
    // Counter changes belong to the bar. Keep them out of the Android card surface.
    val compactChat = chat.map { view ->
        view?.let { ChatView(if (it.folded) emptyList() else it.lines.takeLast(2), folded = it.folded) }
    }.distinctUntilChanged()

    /** The streamer taps the bar: the comments fold into it, only on this phone. */
    fun foldChat(on: Boolean) { chatFrom.value?.fold(on) }
    fun saveChat(f: (ChatConfig) -> ChatConfig) = saveSettings {
        val next = f(it.chat)
        it.copy(chat = if (it.overlays.chatLocked) next.copy(upright = it.chat.upright, sideways = it.chat.sideways) else next)
    }
    fun chatState() = if (!isScreen()) null else (if (!chatOn.value) ChatState.OFF else if (!platform.popupsSeen) ChatState.FORBIDDEN else if (!production.monitor.state.value.recording) ChatState.WAITING else if (production.chat.view.value.folded) ChatState.FOLDED else ChatState.SHOWN).name
    /** Switched on again, or a new LIVE: they come out in full, and with what was said a moment ago. */
    private suspend fun followChat() = coroutineScope {
        launch { chatOn.collect { on -> if (on) { production.chat.fold(false); simLane?.chat?.fold(false) }; peers.beatNow() } }
        launch { production.chat.view.map { it.folded }.distinctUntilChanged().collect { peers.beatNow() } }
        production.monitor.state.map { it.sessionId.takeIf { _ -> it.recording } to it.roomId }.distinctUntilChanged().collect { (id, room) -> if (id == null || room == null) return@collect
            runCatching { withContext(Dispatchers.IO) { val s = production.store; val near = s.comments(room, 40); val newest = near.firstOrNull()?.serverTime ?: 0; val x = s.stats(id); production.chat.fill(room, near.filter { newest - it.serverTime < 10 * 60_000 }.asReversed(), x.likesRoomTotal, x.viewers) } }.onFailure { diag.warn("alerts", "Comments: ${it.javaClass.simpleName}") } }
    }
    /** A few invented comments, one after the other, with the places and the glass as they are set. */
    private val trialHistory = MutableStateFlow<List<ChatLine>>(emptyList())
    fun previewChat() = test({ false }) { val t = ScreenChat(); val r = Normalizer("trial"); fun say(n: Int) { (r.normalize(sample.chat(sample.users[n % 12], SimFactory.SAID[n % SimFactory.SAID.size]), "0") as? Normalizer.Result.Event)?.let { t.offer(it.event)
            ScreenChat.historyLine(it.event)?.let { row -> trialHistory.update { history -> history + row } }
        } }
        try { trialHistory.value = emptyList(); for (n in 0..3) say(n); t.fill("0", emptyList(), 7_914, 31); chatTrial.value = t; for (n in 4..9) { delay(1_600); say(n) }; delay(1_500) } finally { chatTrial.value = null; trialHistory.value = emptyList() } }

    // ------------------------------------------------------------------ highlighted comments

    /** The comment in the middle of the screen. */
    val comments = CommentBoard()
    private val _highlighted = MutableStateFlow<Highlighted?>(null)
    /** What the last "!show" meant, also on a device that shows no pop-ups itself. */
    val highlighted: StateFlow<Highlighted?> = _highlighted
    /** The comment whose code is on screen, chosen with its Highlight button. */
    val highlighting = MutableStateFlow<ByCode?>(null)
    /** [note]: why the comment could not go straight to the paired app. */
    data class ByCode(val comment: CanonicalEvent, val note: String? = null)

    private fun highlight(l: Lane, e: CanonicalEvent, c: HighlightCommand) {
        if (!l.store.mayCommand(e)) return
        if (c !is HighlightCommand.Show) { comments.close(); _highlighted.value = null; return }
        val near = l.store.comments(e.roomId, Highlights.LOOK_BACK, e.serverTime)
        val found = if (near.size < Highlights.LOOK_BACK) Highlights.find(c, near)
            else (if (Highlights.usesCode(c)) null else Highlights.find(c, near)) ?: Highlights.find(c, near + l.store.comments(e.roomId, Highlights.LOOK_FURTHER - near.size, e.serverTime, near.size.toLong()))
        _highlighted.value = Highlighted(e.roomId, e.user!!, e.text.orEmpty(), found, System.currentTimeMillis())
        if (found == null) return
        val on = showsComments(l.mode)
        l.store.update { it.insertDelivery(l.monitor.state.value.sessionId, e.key, "COMMENT", (if (on) AlertOutcome.SHOWN else AlertOutcome.SUPPRESSED_DISABLED).name, l.store.clock(), null) }
        if (on && (l !== production || isScreen())) showComment(found, l.mode == Mode.SIMULATION)
    }
    private fun showsComments(m: Mode): Boolean { val s = settings.value; return s.alerts.comment.enabled && s.alerts.popup.enabled && if (m == Mode.SIMULATION) s.simulationAlerts else s.alertsOnThisDevice && s.alerts.enabled }
    /**
     * The Highlight button. A paired app that records this LIVE shows the comment at once, as often as the button is
     * pressed, and nothing is written in the chat. Without such an app the code for the chat appears instead.
     */
    fun highlight(e: CanonicalEvent) = bg.launch {
        val l = lane.value
        // The streamer's own phone: what is pressed here belongs on this screen.
        if (isScreen() && platform.popupsSeen && showsComments(l.mode)) { _highlighted.value = Highlighted(e.roomId, EventUser("", nickname = platform.deviceName), "", e, System.currentTimeMillis()); showComment(e, l.mode == Mode.SIMULATION, true); notice.value = Notice("Shown on this phone"); return@launch }
        val target = screen.value ?: if (peers.peers.value.any { it.online && it.hello?.remote == true })
            withTimeoutOrNull(2500) { screen.first { it != null } } else null
        val ask = CommentAsk(e.roomId, e.key, e.user?.nickname ?: e.user?.handle, e.user?.avatar, e.text.orEmpty(), e.stickers.orEmpty().mapNotNull { it.url })
        val asked = when {
            l.mode != Mode.PRODUCTION -> emptyList()
            target == null -> if (peers.peers.value.filter { it.online }.singleOrNull()?.hello?.remote == false) peers.show(ask) else emptyList()
            isScreen() || peers.peers.value.none { it.online } -> emptyList()
            else -> listOf(target.name to runCatching { remote(Control(target.id, "highlight", comment = ask)) }.exceptionOrNull()?.message)
        }
        val there = asked.filter { it.second == null }.map { it.first }
        if (there.isEmpty()) { val away = peers.peers.value.firstOrNull { !it.online }?.name.takeIf { l.mode == Mode.PRODUCTION && asked.isEmpty() }
            highlighting.value = ByCode(e, if (showsComments(l.mode)) null else asked.firstOrNull()?.let { (name, why) -> explainComment(name, why!!) } ?: away?.let { "$it is not connected, so the comment has to go through the chat." }); return@launch }
        highlighting.value = null; _highlighted.value = Highlighted(e.roomId, EventUser("", nickname = platform.deviceName), "", e, System.currentTimeMillis())
        notice.value = Notice("On the screen of ${there.joinToString(" and ")}: “${e.text.orEmpty().trim().take(60).ifEmpty { "Sticker" }}”")
    }
    private fun explainComment(name: String, why: String) = when (why) { "OFF" -> "Highlighted comments are switched off on $name."; "OTHER_LIVE" -> "$name is not recording this LIVE."; "NO_PERMISSION" -> "$name is not allowed to show pop-ups above TikTok. LiveRelay asks for it there under Sounds and pop-ups."
        "UNSUPPORTED" -> "$name needs the newest LiveRelay before a comment can go there directly."; else -> "$name did not answer, so the comment has to go through the chat." }
    /** A paired app wants a comment on this screen. Being paired is the permission; the switch for highlighted comments turns this off too. */
    private fun commentFrom(name: String, c: CommentAsk) {
        if (!isScreen()) throw PeerError("OFF")
        if (production.monitor.state.value.roomId != c.roomId) throw PeerError("OTHER_LIVE")
        if (!showsComments(Mode.PRODUCTION)) throw PeerError("OFF"); if (!platform.popupsSeen) throw PeerError("NO_PERMISSION")
        // Our own copy when there is one. This connection may have missed the comment, so the other app sends it along.
        val e = production.store.event(c.roomId, c.key) ?: CanonicalEvent(key = c.key.take(80), roomId = c.roomId, type = EventType.CHAT, serverTime = 0, receivedAt = 0, receivedBy = "", user = EventUser("", nickname = c.name?.take(80), avatar = c.avatar?.takeIf(::picture)), text = c.text.take(500), stickers = c.stickers.filter(::picture).take(10).mapIndexed { i, u -> Sticker("$i", u) }.ifEmpty { null })
        if (e.text.isNullOrBlank() && e.stickers.isNullOrEmpty()) throw PeerError("NO_TEXT")
        production.store.update { it.insertDelivery(production.monitor.state.value.sessionId, e.key, "COMMENT", AlertOutcome.SHOWN.name, production.store.clock(), "from $name") }
        _highlighted.value = Highlighted(c.roomId, EventUser("", nickname = name), "", e, System.currentTimeMillis()); showComment(e, now = true)
    }
    private fun picture(url: String) = url.startsWith("https://") && url.length < 1_000
    /** Shows a comment on this device, whoever asked for it. */
    fun showComment(e: CanonicalEvent, simulated: Boolean = false, now: Boolean = false) { comments.seconds = settings.value.alerts.comment.seconds.coerceIn(3, 30); comments.show(CommentCard(e.key, e.user?.nickname?.takeIf { it.isNotBlank() } ?: e.user?.handle ?: "Someone", e.user?.avatar, e.text.orEmpty().trim(), simulated, e.stickers.orEmpty().mapNotNull { it.url }), now) }
    fun previewComment() = test({ comments.card.value?.simulated == true }) { val u = sample.users[samples++ % 12]; comments.seconds = settings.value.alerts.comment.seconds.coerceIn(3, 30); comments.show(CommentCard("example$samples", u.nickname, null, "Bang, kalau MVP dapat main lagi kan?", true)) }
    /** What to write in the chat for exactly this comment. */
    fun highlightCode(e: CanonicalEvent): String { val s = lane.value.store; val near = s.comments(e.roomId, Highlights.LOOK_BACK)
        return "${Highlights.SHOW} ${Highlights.shortCode(e, if (near.size < Highlights.LOOK_BACK) near else near + s.comments(e.roomId, Highlights.LOOK_FURTHER - near.size, skip = near.size.toLong()))}" }

    // ------------------------------------------------------------------ donations through Sociabuzz

    val sociabuzz = DonationBox(production.store, platform.donations, diag, bg)
    /** Always from the real recordings: a simulation has no donations. */
    private val seenDonations = MutableStateFlow(production.store.setting(DONATIONS_SEEN)?.toLongOrNull() ?: 0L)
    /** A donation came that nobody has looked at on this device. Tests do not count. */
    val unseenDonation: StateFlow<Boolean> by lazy { combine(donations, seenDonations) { p, at -> (p.live + p.outside).any { it.test == 0L && it.at > at } }.stateIn(bg, SharingStarted.WhileSubscribed(5_000), false) }
    fun donationsSeen() { val at = donations.value.let { it.live + it.outside }.maxOfOrNull { it.at } ?: return; if (at <= seenDonations.value) return; seenDonations.value = at; bg.launch(Dispatchers.IO) { production.store.putSetting(DONATIONS_SEEN, "$at") } }
    val donations: StateFlow<DonationPage> = combine(combine(laneFlow, viewing) { l, v -> v.takeIf { l === production } }, production.store.donationsRevision, production.monitor.state.map { it.sessionId to it.recording }.distinctUntilChanged(), sociabuzz.state.map { it.setup.streamer }.distinctUntilChanged(), team.donationBook) { viewed, _, (current, recording), streamer, book ->
        val s = production.store; val all = s.donations(); val id = shown(production, viewed); fun mine(x: Session) = streamer.isEmpty() || x.streamer_handle.equals(streamer, true)
        val times = s.sessions().filter(::mine).associate { it.id to s.donationTime(it, recording && it.id == current) }; val here = id?.let { times[it] }; val live = if (here == null) emptyList() else all.filter { it.at in here }
        DonationPage(id, live, all.filter { d -> times.values.none { d.at in it } }, Donations.top(live, book), Donations.top(all, book), true, book, all)
    }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.WhileSubscribed(5_000), DonationPage())

    // One after the other, whoever asked. A line of its own: donations must not wait for gifts, nor take their places.
    private class Turn(val ask: DonationAsk, /** Somebody has just asked for it, so it appears although donations may be switched off. */ val asked: Boolean)
    private val turns = kotlinx.coroutines.channels.Channel<Turn>(kotlinx.coroutines.channels.Channel.UNLIMITED); private val inLine = java.util.concurrent.atomic.AtomicInteger()
    /** The donation on the screen of this device. */
    val donation: StateFlow<DonationCard?> = _donation
    private val announcing = MutableStateFlow<String?>(null)
    /** Key of the donation that is on a screen now, on this device or on the paired one. None can be shown again until it is over. */
    val donationBusy: StateFlow<String?> = combine(announcing, peers.peers.map { l -> l.firstNotNullOfOrNull { p -> p.takeIf { it.online }?.health?.beat?.donation } }) { mine, theirs -> mine ?: theirs }.stateIn(bg, SharingStarted.Eagerly, null)
    @Volatile private var turn: Job? = null
    @Volatile private var videoOver: CompletableDeferred<Unit>? = null
    /** The video on the screen has ended, or cannot be played. */
    fun videoEnded(problem: String? = null) { problem?.let { diag.warn("sociabuzz", "Video: $it") }; videoOver?.complete(Unit) }

    private fun announce(d: DonationAsk, asked: Boolean) { inLine.incrementAndGet(); turns.trySend(Turn(d, asked)) }
    private suspend fun CoroutineScope.takeTurns() { for (t in turns) { inLine.decrementAndGet(); val j = launch { runCatching { onScreen(t) }.onFailure { if (it is CancellationException) throw it; diag.warn("sociabuzz", "Donation: ${it.message}") } }; turn = j; j.join(); turn = null; delay(250) } }
    private suspend fun onScreen(t: Turn) = coroutineScope { val d = t.ask; val a = settings.value.alerts; val look = a.donations; val r = a.donation
        val media = d.media.filter { it.valid }; val video = if (d.video) media.firstOrNull { it.embeds } else null
        val card = DonationCard("${d.key}:${samples++}", Donations.clean(d.name, look).ifEmpty { "Someone" }, Donations.short(d.cents, d.currency), if (look.message) Donations.clean(d.message, look).take(160) else "", d.test, media, video)
        announcing.value = d.key; peers.beatNow(); var failed: Throwable? = null
        suspend fun play(longest: Long, f: suspend () -> Unit) = try { speaker.withLock { withTimeout(longest) { f() } } } catch (e: TimeoutCancellationException) { } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e; diag.warn("sociabuzz", "Could not play: ${e.message}") }
        try {
            if (t.asked || a.popup.enabled && r.popup) _donation.value = card
            // Many at once: each is still seen, but nobody has to wait for minutes.
            val stay = launch { delay(look.seconds.coerceIn(3, 30).let { if (inLine.get() >= 3) minOf(it, 5) else it } * 1000L) }
            if (video != null) { val over = CompletableDeferred<Unit>(); videoOver = over; withTimeoutOrNull(LONGEST_VIDEO) { over.await() }; stay.cancel() }
            else {
                if (!muted.value && (r.sound.isNotEmpty() || r.vibrate)) play(30_000) { if (r.sound.isNotEmpty() && !library.exists(r.sound)) error("the sound file is missing"); platform.play(SoundJob(AlertKind.DONATION, r.sound, r.volume, r.vibrate, d.key)) }
                if (look.voice && !muted.value) media.firstOrNull { it.kind == DonationMedia.VOICE }?.let { play(LONGEST_VOICE) { platform.stream(it.url, r.volume) } }
            }
            stay.join()
        } finally { _donation.value = null; announcing.value = null; videoOver = null; peers.beatNow()
            if (!d.test) production.log(d.key, AlertKind.DONATION, if (failed != null) AlertOutcome.FAILED else if (r.sound.isEmpty()) AlertOutcome.SHOWN else AlertOutcome.PLAYED, failed?.message) }
    }

    private fun ask(d: Donation, video: Boolean = false) = DonationAsk(d.key, d.name, d.cents, d.currency, d.message, d.test != 0L, d.sent, video)
    /** A new donation. Below the smallest amount it is only listed; other currencies cannot be compared with it. */
    private fun donated(d: Donation) { val s = settings.value
        if (!s.alertsOnThisDevice || !s.alerts.enabled || !s.alerts.donation.enabled) production.log(d.key, AlertKind.DONATION, AlertOutcome.SUPPRESSED_DISABLED, "")
        else if (d.currency == Donations.RM && d.cents < s.alerts.donations.minCents && d.test == 0L) production.log(d.key, AlertKind.DONATION, AlertOutcome.SUPPRESSED_DISABLED, "below the smallest amount")
        else announce(ask(d), false) }
    /** "Show again" and "Play video": on the paired app when it is connected, because that is the screen of the LIVE. [open]: a video that can only be played by its own page. */
    fun showDonation(d: Donation, video: Boolean = false, open: (String) -> Unit = {}) = bg.launch {
        // The combined peer status can lag a newly visible local card by one dispatch.
        if (announcing.value != null || donationBusy.value != null) return@launch
        val a = ask(d, video); val clip = d.sent.firstOrNull { it.isVideo }
        val asked = if (!platform.isHost || video && clip?.embeds != true) emptyList() else peers.show(a); val there = asked.filter { it.second == null }.map { it.first }
        if (there.isNotEmpty()) { notice.value = Notice("On the screen of ${there.joinToString(" and ")}: ${d.name}, ${Donations.money(d.cents, d.currency)}"); return@launch }
        asked.firstOrNull { it.second == "BUSY" }?.let { notice.value = Notice("${it.first} is still showing a donation."); return@launch }
        if (video && clip != null && (!clip.embeds || !platform.showsVideo)) open(clip.url) else announce(a, true) }
    /** Takes the donation away that is on the screen now, here or on the paired app. The next one in line follows. */
    fun stopDonation() { if (announcing.value != null) turn?.cancel() else donationBusy.value?.let { key -> bg.launch { peers.show(DonationAsk(key, "", 0, "", stop = true)) } } }
    private fun donationFrom(name: String, d: DonationAsk) { if (d.stop) { turn?.cancel(); return }
        val s = settings.value; if (!s.alertsOnThisDevice || !s.alerts.enabled || !s.alerts.popup.enabled || !s.alerts.donation.enabled) throw PeerError("OFF"); if (!platform.popupsSeen) throw PeerError("NO_PERMISSION"); if (announcing.value != null) throw PeerError("BUSY")
        if (d.cents <= 0) throw PeerError("NO_AMOUNT"); diag.info("sociabuzz", "$name shows a donation again"); announce(d.copy(key = d.key.take(80), name = d.name.take(80), currency = d.currency.take(5), message = d.message.take(500), media = d.media.take(4), video = d.video && platform.showsVideo), true) }
    fun previewDonation() = test({ donationBusy.value != null }) { announce(DonationAsk("example${samples++}", sample.users[samples % 12].nickname, listOf(500L, 1_000L, 2_550L)[samples % 3], Donations.RM, "Terbaik bang, main elok-elok!", true), true) }

    /** Copies the streamer's own picture or GIF into the app and uses it for donations. The old one goes. */
    suspend fun addDonationPicture(name: String, file: File) = withContext(Dispatchers.IO) { require(file.length() in 1..10L * 1024 * 1024) { "The file is empty or larger than 10 MB" }
        val dir = File(platform.dataDir, "pictures").apply { mkdirs() }; val to = File(dir, "donation-${System.currentTimeMillis()}.${name.substringAfterLast('.', "gif").filter(Char::isLetterOrDigit).take(5).ifEmpty { "gif" }}")
        file.copyTo(to); saveAlerts { it.copy(donations = it.donations.copy(picture = DonationPicture.OWN, own = to.path)) }; dir.listFiles()?.filter { it != to }?.forEach { it.delete() } }

    /** Connects this app: the address for Sociabuzz exists from then on. */
    fun connectSociabuzz(url: String, streamer: String) { useRelay(url.trim()); sociabuzz.save(DonationSetup(url.trim().trimEnd('/'), Donations.newKey(), Monitor.cleanUsername(streamer).orEmpty())) }
    /** Uses the connection of another app. Returns false when the text is no such code. */
    fun joinSociabuzz(code: String): Boolean = Donations.fromCode(code)?.let { adopt(it); true } ?: false
    private fun adopt(s: DonationSetup) { sociabuzz.save(s); if (settings.value.relayUrl.isBlank()) useRelay(s.url) }
    /** The same relay joins the paired apps when they are on different networks. The answer to the other app has to leave first: this begins a new connection. */
    fun useRelay(url: String) { if (url == settings.value.relayUrl) return; saveSettings { it.copy(relayUrl = url) }; bg.launch(Dispatchers.IO) { delay(1_500); peers.peers.value.forEach { if (it.relayUrl.orEmpty() != url) peers.setRelay(it.peerId, url) } } }
    private fun sociabuzzFrom(name: String, s: DonationSetup) { if (!Donations.valid(s)) throw PeerError("NO_SETUP"); val mine = sociabuzz.state.value.setup; if (mine.ready && mine.key != s.key) throw PeerError("ALREADY"); if (mine.ready) return; adopt(s); notice.value = Notice("Connected to Sociabuzz through $name") }
    /** Every paired app gets the connection by itself, once. Whoever disconnects it there afterwards is not connected again against their will. */
    private suspend fun passSociabuzz() = combine(peers.peers.map { l -> l.filter { it.team }.map { it.peerId to it.name } }.distinctUntilChanged(), sociabuzz.state.map { it.setup }.distinctUntilChanged()) { there, s -> there to s }.collectLatest { (there, s) -> if (s.ready) for ((id, name) in there) {
        val known = "$GIVEN$id"; if (production.store.setting(known) == s.key) continue; val why = peers.share(s, id).firstOrNull()?.second ?: "OK"
        if (why == "OK" || why == "ALREADY") { production.store.putSetting(known, s.key); diag.info("sociabuzz", if (why == "OK") "$name has the connection too" else "$name uses another connection") } } }
    /** Gives the connection to every paired app that is online. */
    fun shareSociabuzz() = bg.launch { val r = peers.share(sociabuzz.state.value.setup); val ok = r.filter { it.second == null }.map { it.first }
        notice.value = if (ok.isNotEmpty()) Notice("${ok.joinToString(" and ")} is connected to Sociabuzz too") else r.firstOrNull().let { x -> Notice(when { x == null -> "No paired app is connected right now."; x.second == "ALREADY" -> "${x.first} already uses another Sociabuzz connection. Disconnect it there first."; x.second == "UNSUPPORTED" -> "${x.first} needs the newest LiveRelay first."; else -> "${x.first} did not answer." }, true) } }

    val updater = Updater(platform.updateUrl, platform.updateKey, platform.version, File(platform.dataDir, "updates"), platform::asset, platform.plainHttpUpdates)

    /** The version that can be installed, for the mark on "Updates". It stays while the app looks again. */
    val newVersion: StateFlow<String?> = updater.state.runningFold(null as String?) { old, s -> when (s) { is UpdateState.Available -> s.m.version; is UpdateState.Downloading -> s.m.version; is UpdateState.Ready -> s.m.version; is UpdateState.Installing -> s.m.version; is UpdateState.Failed -> s.m?.version ?: old; UpdateState.Checking -> old; else -> null } }.stateIn(bg, SharingStarted.Eagerly, null)
    /** The version whose card was put off, and until when. */
    private val putOff = MutableStateFlow(production.store.setting(PUT_OFF)?.split('|')?.takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0) } ?: ("" to 0L))
    /**
     * The card about a new version on the Dashboard. Null when there is none, while a LIVE is recorded, and until the next
     * morning after [updateLater]. It stays while the app looks again or cannot reach the server.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val updateCard: StateFlow<UpdateState?> = combine(updater.state.runningFold(null as UpdateState?) { old, s -> when (s) { is UpdateState.Available, is UpdateState.Downloading, is UpdateState.Ready, is UpdateState.Installing -> s; is UpdateState.Failed -> if (s.m != null) s else old; UpdateState.Checking -> old; else -> null } },
        production.monitor.state.map { it.recording }.distinctUntilChanged(), putOff) { s, live, off -> Triple(s, live, off) }.transformLatest { (s, live, off) ->
        if (s == null || live) return@transformLatest emit(null)
        val wait = if (off.first == s.manifest?.version && s !is UpdateState.Installing) off.second - System.currentTimeMillis() else 0
        if (wait > 0) { emit(null); delay(wait) }; emit(s) }.stateIn(bg, SharingStarted.Eagerly, null)
    /** Hides the card until the next morning. The page Updates goes on showing the version, and a newer one gets a card of its own. */
    fun updateLater() { val v = updateCard.value?.manifest?.version ?: return; val until = nextMorning(System.currentTimeMillis()); putOff.value = v to until; bg.launch(Dispatchers.IO) { production.store.putSetting(PUT_OFF, "$v|$until") } }

    /** Downloads in the background: leaving the page does not stop it. */
    fun downloadUpdate(m: Manifest) { if (downloading?.isActive == true) return; updater.set(UpdateState.Downloading(m, 0)); downloading = bg.launch { updater.download(m) } }
    @Volatile private var downloading: Job? = null

    /** A page to open, asked for from outside the screens. */
    val goTo = MutableStateFlow<String?>(null)
    /** The page Updates is open: there is nothing to announce. */
    @Volatile private var updatesOpen = false
    fun updatesOpen(on: Boolean) { updatesOpen = on; if (on) { platform.forgetVersion(); newVersion.value?.let { v -> bg.launch(Dispatchers.IO) { production.store.putSetting(TOLD, v) } } } }
    private val telling = Mutex()
    /** Once for each version, and never while a LIVE is recorded: that would disturb the streamer. */
    private suspend fun tell(m: Manifest) = telling.withLock { if (production.store.setting(TOLD) != m.version) { if (!updatesOpen) platform.announceVersion(m) { goTo.value = UPDATES }; production.store.putSetting(TOLD, m.version) } }
    /** For the system, which wakes the app now and then while it is closed. */
    suspend fun lookForUpdate() { if (settings.value.autoCheckUpdates && !production.monitor.state.value.recording) updater.check()?.let { tell(it) } }

    val snapshot: StateFlow<Snapshot> = combine(laneFlow, viewing) { l, v -> l to v }.flatMapLatest { (l, v) ->
        flow {
            combine(l.store.revision, l.monitor.state.map { it.sessionId }.distinctUntilChanged(), ticker()) { _, _, _ -> }.conflate().collect {
                val t = System.nanoTime()
                emit(read(l, v))
                // The bigger the session, the less often it is read: never more than a quarter of one core.
                delay(((System.nanoTime() - t) / 1_000_000 * 3).coerceIn(400, 5_000))
            }
        }
    }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.WhileSubscribed(2_000), Snapshot.empty(Mode.PRODUCTION))

    /** The LIVE on screen: one opened from Sessions, else the running one. Null when it is over: then the pages are empty. */
    private fun shown(l: Lane, viewed: String?): String? { if (viewed != null) return viewed; val s = l.monitor.state.value; if (s.recording) return s.sessionId
        return (s.sessionId?.let(l.store::session) ?: l.store.sessions().firstOrNull())?.takeUnless(l.store::over)?.id }
    private fun Lane.current() = monitor.state.map { it.sessionId to it.recording }.distinctUntilChanged()

    private val toldEnded = MutableStateFlow(production.store.setting(ENDED_SEEN))
    /** The newest LIVE when it is over, until the user has opened it or closed the message. */
    val endedLive: StateFlow<EndedLive?> = combine(laneFlow, viewing, production.current(), toldEnded, production.store.playersRevision) { l, v, (_, recording), told, _ ->
        if (l !== production || v != null || recording) return@combine null
        val s = production.store.sessions().firstOrNull()?.takeIf { it.id != told && it.status == LiveStore.ENDED && System.currentTimeMillis() - production.store.lastSeen(it) < 48 * LiveStore.HOUR } ?: return@combine null
        val c = production.store.coverage(s.id, System.currentTimeMillis()); EndedLive(s, c.gaps.size, c.gaps.sumOf { it.length }, if (s.live_ended_at == null) production.store.lastSeen(s) else null)
    }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.WhileSubscribed(5_000), null)
    fun endedSeen(id: String) { toldEnded.value = id; bg.launch(Dispatchers.IO) { production.store.putSetting(ENDED_SEEN, id) } }

    private val lookAgain = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    /** Somebody opened the app, or there is a network again: find out now whether the LIVE on the pages is over. */
    fun look() { lookAgain.trySend(Unit) }
    /** Follows a LIVE whose recording stopped before its end. While somebody looks, TikTok is asked at once and then every few minutes; when it is over the pages become empty. */
    val missedLive: StateFlow<MissedLive?> = combine(laneFlow, viewing, production.monitor.state.map { it.phase.active }.distinctUntilChanged(), production.store.playersRevision) { l, v, active, _ -> if (l !== production || v != null || active) null else shown(production, null) }.distinctUntilChanged().flatMapLatest { id -> flow {
        emit(null); while (id != null) {
            val s = production.store.session(id)?.takeUnless(production.store::over) ?: break
            lookAgain.tryReceive(); val on = production.monitor.stillOn(s); if (on == false) break; if (on == true) production.store.spans(id).filter { it.origin == "LOCAL" }.maxOfOrNull { it.ended_at ?: it.last_alive }?.let { emit(MissedLive(s, it)) }
            withTimeoutOrNull(if (on == null) 60_000 else 180_000) { lookAgain.receive() }
        }; emit(null) }
    }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.WhileSubscribed(5_000), null)

    /** The player list of the LIVE on screen. Read only when it changed. */
    val players: StateFlow<PlayerList> = combine(laneFlow, viewing) { l, v -> l to v }.flatMapLatest { (l, v) ->
        combine(l.store.playersRevision, l.current(), team.vips) { _, _, vips ->
            shown(l, v)?.let { roster(l, it, vips) } ?: PlayerList(earlier = l.store.lastWaiting())
        }
    }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.Eagerly, PlayerList())
    /** The player list of one LIVE, VIPs in front. */
    private fun roster(l: Lane, id: String, vips: List<Vip>): PlayerList {
        val all = l.store.players(id); val (waiting, rest) = all.partition { it.state == PlayerState.WAITING }
        val since = l.store.session(id)?.takeIf { it.status == LiveStore.ACTIVE }?.first_monitored; val at = since ?: System.currentTimeMillis()
        val left = vips.filter { it.active(at) }; val here = if (left.isEmpty()) emptyMap() else buildMap { for (p in all) Vips.find(left, p.game_id, p.name)?.let { put(p.game_id, it) } }
        return PlayerList(id, Vips.first(waiting) { it.game_id in here }, rest.sortedByDescending { it.done_at ?: 0 }, if (all.isEmpty()) l.store.earlierWaiting(id) else emptyList(), here, since)
    }
    private fun PlayerList.queue() = waiting.map { Waiting(it.game_id, it.displayName, it.game_id in vips) }
    /** What moderators wrote in the LIVE on screen, newest first, without commands. Followed only while somebody looks. */
    val moderators: StateFlow<List<LiveStore.Activity>> = combine(laneFlow, viewing) { l, v -> l to v }.flatMapLatest { (l, v) -> flow {
        var id: String? = null; var seq = 0L; val found = ArrayDeque<LiveStore.Activity>(); emit(emptyList())
        combine(l.store.revision, l.current()) { _, _ -> }.conflate().collect {
            val now = shown(l, v); var new = now != id; if (new) { id = now; seq = 0; found.clear() }
            while (now != null) { val page = l.store.chatAfter(now, seq); if (page.isEmpty()) break
                seq = page.last().first; for ((n, e) in page) if (l.store.byModerator(e) && Highlights.usable(e) && PlayerCommands.parse(e.text).isEmpty()) { found.addFirst(LiveStore.Activity(n, e, "LOCAL")); if (found.size > 500) found.removeLast(); new = true } }
            if (new) emit(found.toList()); delay(500)
        }
    } }.flowOn(Dispatchers.IO).stateIn(bg, SharingStarted.WhileSubscribed(5_000), emptyList())
    private fun onPlayers(f: (LiveStore, String) -> Unit) { val l = lane.value; val id = players.value.sessionId ?: return; bg.launch(Dispatchers.IO) { f(l.store, id) } }
    /** Only the lists of real LIVEs are shared. */
    private fun changePlayers(f: (LiveStore, String) -> Unit) = if (lane.value === production) change { onPlayers(f) } else onPlayers(f)
    fun setPlayer(gameId: String, state: String) = changePlayers { s, id -> s.setPlayer(id, gameId, state) }
    fun addPlayers(new: List<PlayerCommand.Add>) = changePlayers { s, id -> s.addPlayers(id, new) }
    fun bringPlayers() = changePlayers { s, id -> s.bringPlayers(id) }

    /** Keeps the clock and coverage moving while nothing happens. */
    private fun ticker() = flow { while (true) { emit(Unit); delay(1_000) } }

    private fun read(l: Lane, viewed: String?): Snapshot {
        val state = l.monitor.state.value
        val id = shown(l, viewed) ?: return Snapshot.empty(l.mode).copy(takenAt = System.currentTimeMillis())
        val now = System.currentTimeMillis() + state.serverOffset
        return Snapshot(l.mode, l.store.session(id), l.store.stats(id), l.store.gifters(id), l.store.activity(id, 200), l.store.coverage(id, now), l.store.giftTypes(id), l.store.viewerSeries(id), l.store.giftTimes(id), now, state.recording && state.sessionId == id, l.store.topTappers(id))
    }

    // ------------------------------------------------------------------ lifecycle

    private var started = false
    /** Safe to call again. Continues monitoring if it was running when the app last stopped. */
    @Synchronized fun start() {
        if (started) return
        started = true
        diag.info("app", "LiveRelay ${platform.version} started on ${platform.name}")
        val update = Updater.afterRestart(production.store)
        update?.let { (p, ok) -> notice.value = if (ok) Notice("Updated to ${platform.version}") else Notice("The update to ${p.to} was not installed. Version ${platform.version} is still running.", true); diag.info("update", "Update ${p.from} -> ${p.to}: ${if (ok) "installed" else "not installed"}") }
        platform.exchangeRates?.let { source -> bg.launch(Dispatchers.IO) { RateWorker(production.store, team, source).run() } }
        peers.hasScreen = { screen.value != null }
        peers.onControl = ::handleRemote
        startMotion()
        peers.trackScreens()
        if (!platform.isHost) bg.launch {
            // Compare actual comment IDs for this LIVE. Silence alone never means a fault.
            while (isActive) {
                delay(7000)
                val m = production.monitor.state.value
                val room = m.roomId ?: continue
                if (!isScreen() || !chatOn.value || !m.recording) continue
                val missing = peers.peers.value.mapNotNull { it.health?.beat?.takeIf { b -> b.roomId == room && b.recording }?.lastComment }
                    .firstOrNull { !production.chat.received(it) } ?: continue
                delay(2000)
                if (production.monitor.state.value.roomId == room && !production.chat.received(missing)) {
                    runCatching { peers.requestFeed(room) }
                    delay(20000)
                }
            }
        }
        bg.launch { screen.collect {
            if (!isScreen()) { displayQueue(QueueRequest.HIDE); comments.close(); muted.value = false }
            peers.beatNow()
        } }
        bg.launch { overlayIssue.collect { peers.beatNow() } }
        watchLayout()
        attachAlerts(production); bg.launch { perform(trial, null) }; bg.launch { takeTurns() }
        bg.launch { settings.collect { s -> production.alerts.configure(s.alerts.copy(enabled = s.alerts.enabled && s.alertsOnThisDevice)); simLane?.alerts?.configure(s.alerts.copy(enabled = s.simulationAlerts)) } }
        bg.launch { while (true) { comments.card.first { it != null }; delay(200); comments.tick() } }
        bg.launch { _installLater.collectLatest { on -> while (on) { awaitEnd(); bg.launch { installDue() }.join(); production.monitor.state.first { it.recording } } } }
        bg.launch(Dispatchers.IO) { addStarterSounds() }
        bg.launch { production.monitor.state.map { it.phase }.distinctUntilChanged().collect { peers.beatNow(); if (it == Phase.CONNECTED || it == Phase.ENDED) peers.nudge()
            if (it == Phase.ENDED || it == Phase.IDLE) peers.syncAllHistory() } }
        bg.launch { merge(team.revision, production.store.playersRevision, settings.map { it.listsLocked }.distinctUntilChanged()).collect { peers.tell() } }
        bg.launch(Dispatchers.IO) { passSociabuzz() }; bg.launch { followChat() }
        bg.launch(Dispatchers.IO) { production.store.pruneRaw(settings.value.rawDays); production.store.update { it.trimDeliveries() }; production.store.forgetLostPlayers() }
        // Everybody in the LIVEs of older versions first, so that the paired app is told about them at once. In a very long history it goes on beside the connection.
        bg.launch(Dispatchers.IO) { val all = launch { while (production.store.fillViewers()) yield(); while (production.store.fillFollows()) yield() }; withTimeoutOrNull(10_000) { all.join() }; peers.start() }
        bg.launch { sociabuzz.fresh.collect { d -> runCatching { donated(d) }.onFailure { diag.warn("sociabuzz", "Pop-up: ${it.javaClass.simpleName}") } } }; sociabuzz.start()
        val resumed = production.monitor.resumeIfWanted(settings.value.waitForLive, ::restoreChat)
        update?.first?.leaseId?.let { lease -> bg.launch { giveBack(lease, resumed) } }
        bg.launch(Dispatchers.IO) { updater.state.collectLatest { s -> if (s is UpdateState.Available) { if (production.monitor.state.value.recording) awaitEnd(); tell(s.m) } } }
        bg.launch { while (true) { if (settings.value.autoCheckUpdates && updater.state.value.let { it is UpdateState.Idle || it is UpdateState.UpToDate || it is UpdateState.Failed || it is UpdateState.Available }) updater.check(); delay(6 * 3_600_000L) } }
    }

    /** The other app is told only after we record again and have pulled what we missed, or after two minutes. */
    private suspend fun giveBack(leaseId: String, resumed: Boolean) {
        if (resumed) withTimeoutOrNull(120_000) {
            production.monitor.state.first { it.phase == Phase.CONNECTED }
            val room = production.monitor.state.value.roomId!!
            peers.peers.first { l -> l.any { it.online } }
            while (runCatching { peers.syncNow(room) }.isFailure) delay(2_000)
        } else withTimeoutOrNull(60_000) { peers.peers.first { l -> l.any { it.online } } }
        peers.resumed(leaseId)
        diag.info("update", "Told the backup app that monitoring is back")
    }

    @Volatile private var lastComment: Pair<String, String>? = null
    internal fun beat(): Beat {
        val s = production.monitor.state.value
        return Beat(s.phase.name, s.roomId, s.phase == Phase.CONNECTED, diag.lastEventAt?.plus(s.serverOffset), diag.lastEventAt?.let { System.currentTimeMillis() - it }, updating || leaseBusy(), if (settings.value.shareDiagnostics) sharedReport(s) else null, announcing.value, chatState(), if (platform.isHost) null else phoneLayout(), overlayIssue = overlayIssue.value, lastComment = lastComment?.takeIf { it.first == s.roomId }?.second)
    }
    @Volatile private var previousExit: String? = null
    @Volatile private var lastArrival: String? = null
    fun reportProcessExit(reason: String, whenMs: Long, startup: Long) {
        val at = java.text.SimpleDateFormat("dd MMM HH:mm:ss", java.util.Locale.ENGLISH).format(java.util.Date(whenMs))
        previousExit = "$at · $reason · restart after ${(startup - whenMs).coerceAtLeast(0) / 1000}s"
        diag.warn("app", "Android exit: $previousExit")
        peers.beatNow()
    }
    /** No names, addresses or keys. */
    private fun sharedReport(s: MonitorState) = linkedMapOf("State" to s.phase.label, "Events per second" to "%.1f (1 min) · %.1f (5 min)".format(diag.rate(60), diag.rate(300)), "Connected / reconnected" to "${diag.connects} / ${diag.reconnects}",
        "Stored" to "${diag.stored.get()}", "Duplicates ignored" to "${diag.duplicates.get()}", "Could not be read" to "${diag.decodeErrors.get()}", "Database" to "${databaseBytes() / 1_048_576} MB").apply {
        previousExit?.let { put("Android exit", it) }
        lastArrival?.let { put("Last arrival", it) }
        put("Chat and gifts", chatStats())
        put("Skipped on screen", chatSkipped())
    }
    private fun leaseBusy() = peers.leases.isUpdating

    // ------------------------------------------------------------------ monitoring

    fun connect(username: String) { viewing.value = null; val l = lane.value; if (l.mode != Mode.SIMULATION) l.monitor.start(username, settings.value.waitForLive) }
    /** The switch beside the username. Turned on after "is not live right now", it starts waiting at once instead of after another press of Connect. */
    fun waitForLive(on: Boolean, username: String) {
        saveSettings { it.copy(waitForLive = on) }; val m = lane.value.monitor; m.waitForLive(on)
        val s = m.state.value; if (on && s.phase == Phase.NOT_LIVE && Monitor.cleanUsername(username) == s.username) connect(username)
    }
    /** Called by the platform when a network appears. */
    fun networkBack() { look(); production.monitor.networkBack(); peers.networkBack(); sociabuzz.networkBack() }
    fun disconnect() { val l = lane.value; bg.launch { l.monitor.stop(); l.alerts.clear(); l.chat.clear(); comments.clear() } }
    /** Uses a scanned or typed code. On another network the computer is found through the relay that Sociabuzz uses too. */
    suspend fun pair(code: String): String = peers.accept(code, settings.value.relayUrl)
    /** An invitation that was opened as a link or pasted. The phone asks before anything happens. */
    val invited = MutableStateFlow<Invite?>(null)
    fun useInvite() { val i = invited.value ?: return; invited.value = null; peers.accept(i); goTo.value = PAIRING }
    /** Returns false when [text] holds no invitation at all. One that is broken or too old is explained. */
    fun openInvite(text: String): Boolean { if (!Invite.looksLike(text)) return false; val i = Invite.parse(text)
        if (i == null) notice.value = Notice("The link is not complete. Copy all of it once more.", true) else if (i.expired(System.currentTimeMillis())) notice.value = Notice("This invitation has expired. Ask for a new link.", true)
        else if (platform.isHost) notice.value = Notice("This link is for the streamer's phone.", true) else invited.value = i; return true }
    fun saveSettings(f: (AppSettings) -> AppSettings) { settings.update(f)
        // Always the newest state: a slider saves many times in a row, and the writes may overtake each other.
        bg.launch(Dispatchers.IO) { synchronized(settings) { production.store.putSetting(SETTINGS, LiveJson.encodeToString(AppSettings.serializer(), settings.value)) } } }

    /** Changes what is shown. Production monitoring keeps running whatever is on screen. */
    fun switchMode(m: Mode) {
        if (m != Mode.OBSERVER && _mode.value == Mode.OBSERVER) bg.launch { observer.monitor.stop() }
        if (m != Mode.SIMULATION) stopSimulation()
        viewing.value = null; _mode.value = m
        laneFlow.value = when (m) { Mode.PRODUCTION -> production; Mode.OBSERVER -> observer; Mode.SIMULATION -> simLane ?: newSim(5.0, null) }
    }

    private fun attachAlerts(l: Lane): Job = bg.launch { perform(l.alerts, l)
        // One after the other, but beside the alerts: looking for an old comment in a fast chat takes a moment.
        val commands = kotlinx.coroutines.channels.Channel<Pair<CanonicalEvent, HighlightCommand>>(64, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
        launch(Dispatchers.IO) { for ((e, c) in commands) runCatching { highlight(l, e, c) }.onFailure { diag.warn("alerts", "Highlight: ${it.javaClass.simpleName} ${it.message}") } }
        // Reading the first places takes a moment too, and in a rush of likes twice a second is enough.
        val soon = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        launch(Dispatchers.IO) { while (true) { val at = l.firsts.next(); if (at == null) soon.receive() else withTimeoutOrNull((at - System.currentTimeMillis()).coerceAtLeast(1)) { soon.receive() }
            runCatching { val room = l.monitor.state.value.roomId; for (s in l.firsts.look(System.currentTimeMillis())) if (room != null) l.alerts.play(s, room) }.onFailure { diag.warn("alerts", "First places: ${it.javaClass.simpleName} ${it.message}") }
            delay(500) } }
        // The player list as a pop-up: after every change, whoever made it on whichever device, and when a viewer asks for the turn.
        launch(Dispatchers.IO) { val watch = QueueWatch(); combine(l.store.playersRevision, l.current(), team.vips) { _, now, vips -> now to vips }.conflate().collect { (now, vips) -> val (id, recording) = now; runCatching {
            val p = if (id != null && recording) roster(l, id, vips) else null; val m = l.monitor.state.value
            if (l === production && !platform.isHost) queuePlayers.value = p?.queue().orEmpty()
            watch.look(id.takeIf { p != null }, p?.let { it.waiting + it.done }.orEmpty(), p?.queue().orEmpty(), System.currentTimeMillis() + m.serverOffset)?.let { (q, tell) -> m.roomId?.let { if (l !== production || queueRoom.value == null && isScreen()) l.alerts.queue(q, it, tell = tell) } } }.onFailure { diag.warn("alerts", "Player queue: ${it.javaClass.simpleName} ${it.message}") } } }
        val questions = kotlinx.coroutines.channels.Channel<CanonicalEvent>(kotlinx.coroutines.channels.Channel.CONFLATED)
        launch(Dispatchers.IO) {
            for (e in questions) runCatching {
                val waiting = roster(l, l.store.sessionId(e.roomId), team.vips.value).queue()
                if (l !== production) l.alerts.queueAsked(PlayerQueue(waiting), e.roomId, e.key)
                else if (waiting.isNotEmpty()) answerQuestion(e.roomId, System.currentTimeMillis())
            }.onFailure { diag.warn("alerts", "Player queue: ${it.message}") }
        }
        l.monitor.live.collect { e -> guest(l, e); l.alerts.offer(e); if (l.firsts.see(e)) soon.trySend(Unit); l.chat.offer(e); if (l === production && platform.isHost) peers.forward(e); e.likeTotal?.let { l.alerts.likes(it, e.roomId) }; if (e.type == EventType.CHAT) {
            if (l === production && ScreenChat.eligible(e)) lastComment = e.roomId to e.key
            val request = QueueRequest.parse(e.text)
            if (request == null) {
                if (QueueQuestions.asks(e.text)) questions.trySend(e)
            } else if (l === production && isScreen() && e.roomId == l.monitor.state.value.roomId && l.store.mayCommand(e)) {
                displayQueue(request)
            }
        }
        if (e.type == EventType.CHAT) Highlights.parse(e.text)?.let { c -> commands.trySend(e to c) } } }

    /** Real LIVEs only are remembered: a guest in a simulation has not come. */
    private fun guest(l: Lane, e: CanonicalEvent) { val on = guests.value; val seen = if (on.isEmpty()) emptyMap() else came.value; val owner = l.monitor.state.value.username
        val s = l.watch.see(e, on.mapTo(HashSet()) { it.handle }, buildMap { for ((h, c) in seen) c.userId?.let { put(it, h) } }, owner) { if (owner == null) emptyMap() else l.store.levels(owner, l.store.sessionId(e.roomId)) } ?: return; val u = e.user!!; val name = u.nickname?.takeIf { it.isNotBlank() } ?: (s.handle ?: u.handle)?.let { "@$it" } ?: "Someone"
        if (l === production && s.handle != null) team.came(s.handle, Came(e.serverTime, u.nickname?.take(80), u.avatar?.takeIf(::picture), u.id.take(40)))
        if (s.tell) l.alerts.arrival(s.kind, name, u.avatar, u.id, e.roomId, e.key, s.joined, s.level, s.reached) { queued, displayed ->
            val source = if (s.joined) "Join" else "Activity"
            val incoming = e.receivedAt + l.monitor.state.value.serverOffset - e.serverTime
            val wait = displayed - e.receivedAt
            if (l === production) lastArrival = "$source · source ~${incoming}ms · app ${wait}ms"
            l.diag.info("arrival", "$source server=${e.serverTime} received=${e.receivedAt} popup=$displayed queue=${displayed-queued}ms")
        } }
    /** The newest guest, as an example of how it looks. Nothing is stored. */
    private fun guestExample(): Pair<String, String?> = guests.value.firstOrNull()?.let { g -> came.value[g.handle]?.let { c -> c.name?.let { it to c.avatar } } ?: ("@${g.handle}" to null) } ?: ("Dato Amir" to null)
    /**
     * Who is known by a badge, each person once, in the highest kind. They come here by themselves. Special guests are left out:
     * the streamer has put them on a list of their own.
     */
    fun badged(l: Lane): Map<AlertKind, List<Person>> { val on = guests.value.mapTo(HashSet()) { it.handle }; val ids = came.value.filterKeys { it in on }.values.mapNotNullTo(HashSet()) { it.userId }
        return l.store.badged().filter { it.userId !in ids && it.handle?.lowercase() !in on }.sortedWith(compareByDescending<Person> { if (GuestWatch.kindOf(it.badges) == AlertKind.FAN_HERE) it.badges.fanLevel ?: 0 else 0 }.thenByDescending { it.lastAt }).groupBy { GuestWatch.kindOf(it.badges) ?: AlertKind.GUEST } - AlertKind.GUEST }
    /** Test: on the paired phone when it is there, because that is the screen of the LIVE. */
    fun testGuest(kind: AlertKind = AlertKind.GUEST) = bg.launch { val (name, avatar) = arrivalExample(kind); val level = LEVELS[kind]
        val r = if (platform.isHost) peers.showGuest(GuestAsk(name, avatar, kind.name.takeIf { kind != AlertKind.GUEST }, level)) else emptyList(); val there = r.filter { it.second == null }.map { it.first }
        if (there.isNotEmpty()) notice.value = Notice("On the screen of ${there.joinToString(" and ")}") else { r.firstOrNull()?.let { (who, why) -> notice.value = Notice(when (why) { "NO_PERMISSION" -> "$who is not allowed to show pop-ups above TikTok. LiveRelay asks for it there under Sounds and pop-ups."; "UNSUPPORTED" -> "$who needs the newest LiveRelay first."; "OFF" -> "This pop-up is switched off on $who."; "BUSY" -> "$who is still showing a test."; else -> "$who did not answer." }, true); return@launch }; previewAlert(kind) } }
    private fun arrivalExample(kind: AlertKind): Pair<String, String?> = if (kind == AlertKind.GUEST) guestExample() else mapOf(AlertKind.SUPER_HERE to "Farah", AlertKind.MOD_HERE to "Mira").getOrDefault(kind, "Danish") to null
    private fun guestFrom(name: String, g: GuestAsk) { val s = settings.value; val kind = AlertKind.ARRIVALS.find { it.name == g.kind } ?: AlertKind.GUEST; if (!s.alertsOnThisDevice || !s.alerts.enabled || !s.alerts.popup.enabled || !s.alerts.rule(kind).enabled) throw PeerError("OFF"); if (!platform.popupsSeen) throw PeerError("NO_PERMISSION"); if (_testing.value) throw PeerError("BUSY")
        diag.info("alerts", "$name tests the pop-up: ${kind.label}"); showArrival(kind, g.name.take(80), g.avatar?.takeIf(::picture), g.level?.takeIf { it in 1..1_000 }) }
    private fun showArrival(kind: AlertKind, name: String, avatar: String?, level: Int?) = test(::trialBusy) { trial.configure(settings.value.alerts.let { it.with(kind, it.rule(kind).copy(enabled = true)) }); trial.arrival(kind, name, avatar, "example${samples++}", "0", null, true, level) }

    /** Moves the pop-ups and plays the sounds of one engine. Sleeps while nothing happens. */
    private fun CoroutineScope.perform(e: AlertEngine, l: Lane?) {
        launch { while (true) { e.active.first { it }; e.tick(); delay(100) } }
        launch {
            while (true) {
                e.active.first { it }
                val job = e.nextSound(); if (job == null) { delay(50); continue }
                // In a job of its own, so that a test can be ended without ending everything after it.
                var r = Result.success(Unit)
                val p = this@perform.launch { try { speaker.withLock { withTimeout(30_000) { if (muted.value && l === production) return@withTimeout
                    if (job.sound.isNotEmpty() && !library.exists(job.sound)) error("the sound file is missing"); platform.play(job) } } } catch (e: Exception) { if (e is CancellationException && e !is TimeoutCancellationException) throw e; r = Result.failure(e) } }
                if (l == null) trialSound = p; p.join(); currentCoroutineContext().ensureActive()
                r.exceptionOrNull()?.let { diag.warn("alerts", "Could not play ${job.kind}: ${it.message}"); if (l == null) notice.value = Notice("This sound could not be played: ${it.message}", true) }
                l?.log(job.eventKey, job.kind, if (r.isSuccess) AlertOutcome.PLAYED else AlertOutcome.FAILED, r.exceptionOrNull()?.message)
            }
        }
    }

    fun saveAlerts(f: (AlertConfig) -> AlertConfig) = saveSettings {
        val next = f(it.alerts)
        it.copy(alerts = if (it.overlays.alertsLocked) next.copy(popup = next.popup.copy(
            upright = it.alerts.popup.upright, sideways = it.alerts.popup.sideways)) else next)
    }

    /** Copies a sound file into the app, without the silence around it and as loud as the others. */
    suspend fun addSound(name: String, file: File): String = withContext(Dispatchers.IO) { require(file.length() in 1..20L * 1024 * 1024) { "The file is empty or larger than 20 MB" }; library.add(name, platform.decode(file)).also { sounds.value = library.list() } }
    fun deleteSound(sound: String) { library.delete(sound); sounds.value = library.list(); saveAlerts { it.withoutSound(sound) } }

    /** Each packed sound is offered once, to an alert that has none: what the streamer chose stays. */
    private fun addStarterSounds() {
        // The opening sound of a donation was made by the maker of this app, so every build has it.
        val chime = AppCore::class.java.getResourceAsStream("/liverelay/chime.wav")?.use { mapOf(AlertKind.DONATION to it.readBytes()) }.orEmpty()
        val done = production.store.setting(STARTER)?.split(',').orEmpty(); val new = (chime + platform.starterSounds()).filterKeys { it.name !in done }
        for ((k, wav) in new) try { val s = library.add(if (k == AlertKind.DONATION) "Chime" else k.label, Pcm.fromWav(wav)); sounds.value = library.list(); saveAlerts { if (it.rule(k).sound.isEmpty()) it.withSound(k, s) else it } } catch (e: Exception) { diag.warn("alerts", "Packed sound ${k.label}: ${e.message}") }
        if (new.isNotEmpty()) production.store.putSetting(STARTER, (done + new.keys.map { it.name }).joinToString(","))
    }

    private val sample = SimFactory(System.currentTimeMillis() and 0xffff); private val reader = Normalizer("trial"); private var samples = 0
    private fun trySettings(c: AlertConfig, raw: RawMessage) { trial.configure(c); (reader.normalize(raw, "0") as? Normalizer.Result.Event)?.let { trial.offer(it.event) } }

    private val _testing = MutableStateFlow(false)
    /** A test is still seen or heard. Until it is over no other one begins, so nobody can pile them up. Real alerts never wait for it. */
    val testing: StateFlow<Boolean> = _testing
    private var testJob: Job? = null; @Volatile private var trialSound: Job? = null
    private fun trialBusy() = trial.active.value || trialSound?.isActive == true
    private fun test(busy: () -> Boolean, longest: Long = 45_000, run: suspend () -> Unit) { if (!_testing.compareAndSet(false, true)) return
        testJob = bg.launch { run(); delay(1_000); withTimeoutOrNull(longest) { while (busy()) delay(100) } }.also { it.invokeOnCompletion { _testing.value = false } } }
    /** Ends the test at once: another sound was chosen. */
    private suspend fun endTest() { testJob?.cancelAndJoin(); trial.clear(); trialSound?.cancel(); if (announcing.value?.startsWith("example") == true) turn?.cancelAndJoin() }

    /** Shows and plays one alert exactly as a real one, also when it is switched off, without storing anything. [instead]: ends a test that is still running. */
    fun previewAlert(kind: AlertKind, rule: AlertRule = settings.value.alerts.rule(kind), giftName: String? = null, instead: Boolean = false) = bg.launch {
        if (instead) endTest(); if (kind == AlertKind.DONATION) { previewDonation(); return@launch }; if (kind.isArrival) { arrivalExample(kind).let { (n, a) -> showArrival(kind, n, a, LEVELS[kind]) }; return@launch }
        test(::trialBusy) {
            if (kind == AlertKind.PLAYER) { trial.configure(settings.value.alerts.let { it.copy(player = it.player.copy(enabled = true)) }); trial.queue(queues[turnsShown++ % queues.size], "0"); return@test }
            val on = settings.value.alerts.let { it.with(kind, rule.copy(enabled = true)) }; val room = "${samples++}"
            when (kind) {
                AlertKind.TOP -> { trial.configure(on); trial.play(fights[fight++ % fights.size], room); return@test }
                AlertKind.TAPPER -> { trial.configure(on); trial.play(leads[leading++ % leads.size], room); return@test }
                AlertKind.TAPS -> { trial.configure(on); trial.play(steps[step++ % steps.size], room); return@test }
                AlertKind.GOAL -> { trial.configure(on); val g = team.goal(null).first.takeIf { it > 0 } ?: LikeGoal.DEFAULT; val s = GoalShow(g * 91 / 100, g, g * 2, g, tapping, 27, 1); trial.play(s, room); for (n in 92..99) { delay(550); trial.likes(g * n / 100, room) }; delay(700); trial.play(s.copy(likes = g, id = 2), room); return@test }
                AlertKind.COMBO -> { val a = on.copy(minGiftCoins = 0, giftRules = emptyList()); val who = SimUser(6_800_000_000_000_000_001L, "ali", "Ali"); val id = sample.nextGroup(); for (n in 1..50) { trySettings(a, sample.gift(who, SimFactory.ROSE, n, n == 50, id)); delay(if (n < 8) 330 else 130) }; return@test }
                else -> {}
            }
            val u = sample.users[samples % 12].copy(id = 6_700_000_000_000_000_000L + samples++); val a = settings.value.alerts
            val c = a.copy(minGiftCoins = 0, giftRules = if (giftName == null) emptyList() else listOf(GiftRule(giftName, rule))).let { if (giftName == null) it.with(kind, rule.copy(enabled = true)) else it }
            trySettings(c.copy(bigGiftCoins = minOf(a.bigGiftCoins, SimFactory.LION.coins)), with(sample) { when (kind) { AlertKind.FOLLOW -> follow(u); AlertKind.GIFT -> gift(u, giftName?.let { SimFactory.ROSE.copy(name = it) } ?: SimFactory.ROSE, end = true); AlertKind.BIG_GIFT -> gift(u, SimFactory.LION); AlertKind.SUBSCRIBE -> subscribe(u); AlertKind.SUPER_FAN -> superFan(u); else -> chat(u, "") } })
        }
    }
    /** The screen has shown the whole fight: now it is the turn of the others. */
    fun over(s: Show) { production.alerts.over(s); simLane?.alerts?.over(s); trial.over(s) }
    private val tapping = listOf(Place("1", "Farah", 3_761), Place("2", "Danish", 3_540), Place("3", "Mira", 2_208))
    /** A race for the first place, and the first one of a LIVE. */
    private val leads = listOf(Lead(Place("1", "Farah", 2_916), Place("2", "Danish", 2_900), 2_540, needs = 17, id = 1), Lead(Place("3", "Mira", 503), null, 380, true, id = 2)); private var leading = 0
    /** The next 500 each time, from the first to the legend. */
    private val steps = run { val names = listOf("Farah", "Danish", "Mira", "Ali", "Siti"); (1L..40L).map { Step(Place("${it % 5}", names[(it % 5).toInt()], it * Step.EVERY), it * Step.EVERY, it) } }; private var step = 0
    /** Another one each time: Ali climbs to the first place, Farah takes it back, and how a LIVE begins. */
    private val fights = run { val p = { id: Int, name: String, coins: Long -> Place("$id", name, coins) }; val heart = SimFactory.picture(SimFactory.HAND_HEART); val rose = SimFactory.picture(SimFactory.ROSE)
        listOf(Duel(1, p(1, "Ali", 140), p(2, "Farah", 110), 40, heart, needs = 31, id = 1), Duel(1, p(2, "Farah", 210), p(1, "Ali", 140), 110, heart, true, needs = 71, id = 2), Duel(2, p(1, "Ali", 40), p(3, "Daniel", 30), 12, rose, needs = 11, id = 3), Duel(3, p(1, "Ali", 12), p(4, "Siti", 10), 0, rose, needs = 3, id = 4), Duel(1, p(2, "Farah", 5), null, 0, rose, first = true, needs = 0, id = 5)) }
    private var fight = 0
    /** Another one each time: somebody new, somebody has played, a viewer asks, a VIP, and more than there is room for. */
    private val queues = run { val all = listOf("Akim", "Mira", "Raj", "Danial", "Sofea", "Hakim", "Jun", "Farid").map { Waiting(it, it) }; val (akim, mira, raj) = all; val vip = Waiting("Aina", "Aina", true)
        listOf(PlayerQueue(listOf(akim, mira, raj), listOf(akim, mira)), PlayerQueue(listOf(mira, raj), listOf(akim, mira, raj), setOf("Akim")), PlayerQueue(listOf(mira, raj), asked = true), PlayerQueue(listOf(vip, mira, raj), listOf(mira, raj)), PlayerQueue(all.drop(1), listOf(vip) + all.drop(1), setOf("Aina"))) }
    private var turnsShown = 0
    private var animations = 0
    /** The picture of a gift that comes up large, another one each time: first those with an animation of their own, then from the smallest to the largest. */
    fun previewAnimation() = test(::trialBusy) { val g = listOf(SimFactory.ROSE, SimFactory.TWINKLE, SimFactory.VOTE, SimFactory.ROSA, SimFactory.FINGER_HEART, SimFactory.HAND_HEART, SimFactory.MONEY_GUN, SimFactory.GALAXY)[animations++ % 8]
        trySettings(settings.value.alerts.let { it.copy(minGiftCoins = 0, giftRules = emptyList(), gift = it.gift.copy(enabled = true, popup = true), bigGift = it.bigGift.copy(popup = true)) }, sample.gift(SimUser(6_700_000_000_000_000_000L + samples++, "ali", "Ali"), g)) }
    /** Two people send gifts at the same time while two others follow: how a busy moment looks and sounds. */
    fun previewRush() = test(::trialBusy) { trial.clear()
        val c = settings.value.alerts.let { it.copy(minGiftCoins = 0, giftRules = emptyList(), gift = it.gift.copy(enabled = true), follow = it.follow.copy(enabled = true)) }
        fun who(n: Int, name: String) = SimUser(6_800_000_000_000_000_000L + n, name.lowercase(), name)
        val ali = sample.nextGroup(); val siti = sample.nextGroup()
        for (t in 0..20) { if (t < 20) trySettings(c, sample.gift(who(1, "Ali"), SimFactory.ROSE, t + 1, t == 19, ali)); if (t in 2..16) trySettings(c, sample.gift(who(2, "Siti"), SimFactory.FINGER_HEART, t - 1, t == 16, siti))
            if (t == 8) trySettings(c, sample.follow(who(3, "Farah"))); if (t == 12) trySettings(c, sample.follow(who(4, "Daniel"))); delay(250) }
    }

    // ------------------------------------------------------------------ simulation

    private fun newSim(rate: Double, dropAfterSec: Int?): Lane {
        val c = SimConnector(rate, dropAfterSec); sim = c
        return Lane(Mode.SIMULATION, c, simStore, Diagnostics(null)).also { it.alerts.configure(settings.value.alerts.copy(enabled = settings.value.simulationAlerts)); simAlerts?.cancel(); simAlerts = attachAlerts(it); simLane = it }
    }
    fun startSimulation(rate: Double, dropAfterSec: Int? = null) { val old = simLane; bg.launch { old?.monitor?.stop() }; val l = newSim(rate, dropAfterSec); viewing.value = null; _mode.value = Mode.SIMULATION; laneFlow.value = l; l.monitor.start("simulated.live") }
    fun stopSimulation() { simLane?.let { l -> bg.launch { l.monitor.stop(); l.alerts.clear() } } }
    /** A single event in the running simulation. The next one waits until its sound and its pop-up are gone, but not for events that come by themselves. */
    fun tryEvent(build: SimFactory.() -> List<RawMessage>) = test({ simLane?.alerts?.active?.value == true || comments.card.value?.simulated == true }, (settings.value.alerts.popup.seconds + 6) * 1000L) { inject(build) }
    fun inject(build: SimFactory.() -> List<RawMessage>) { sim?.make(build) }

    val selfTests = SelfTests({ name -> platform.openStore(Mode.SIMULATION, name) }, platform.dataDir)

    // ------------------------------------------------------------------ recovery and updates

    suspend fun recover(room: String, peerId: String? = null): SyncReport = peers.syncNow(room, peerId)

    fun exportBundle(sessionId: String, peerId: String?, password: String?): ByteArray {
        val room = sessionId.substringAfter(':'); val p = peerId?.let { id -> production.store.read { it.peerById(id).executeAsOneOrNull() } }
        return Bundle.export(production.store, room, p?.peer_id, p?.let { Crypto.unb64(it.secret) }, if (p == null) password else null)
    }
    fun importBundle(file: ByteArray, password: String?): Pair<String, SyncReport> = Bundle.import(production.store, file, { id -> production.store.read { it.peerById(id).executeAsOneOrNull() }?.let { Crypto.unb64(it.secret) } }, password).also { peers.syncAllHistory() }

    sealed interface InstallAnswer { data object Started : InstallAnswer; data class NoBackup(val reason: String) : InstallAnswer; data class Failed(val reason: String) : InstallAnswer }

    /**
     * Installs a verified update. While a LIVE is being recorded the paired app is first asked to stand in; if there is
     * none, nothing happens until the user accepts the gap ([withoutBackup]).
     */
    suspend fun install(withoutBackup: Boolean = false): InstallAnswer = bg.async { installNow(withoutBackup) }.await()
    // In the background too: halfway through, with the recording already stopped, nobody may cancel it by opening another page.
    private suspend fun installNow(withoutBackup: Boolean): InstallAnswer {
        val ready = updater.state.value as? UpdateState.Ready ?: return InstallAnswer.Failed("No update has been downloaded")
        if (!updater.stillValid(ready.m, ready.file)) { updater.set(UpdateState.Failed("The downloaded file was changed. Download it again.", ready.m)); return InstallAnswer.Failed("The downloaded file was changed. Download it again.") }
        if (peers.leases.isGuarding) return InstallAnswer.Failed("The other app is updating and relies on this one. Try again when it is back.")
        val room = production.monitor.state.value.let { if (it.phase.active) it.roomId else null }
        var lease: LeaseMsg? = null
        if (room != null && !withoutBackup) {
            val old = peers.peers.value.firstOrNull { it.online && it.hello != null && Updater.compare(it.hello.appVersion, ready.m.minCompatiblePeer) < 0 }
            if (old != null) return InstallAnswer.NoBackup("Version ${ready.m.version} cannot exchange data with ${old.name} (${old.hello!!.appVersion}).")
            lease = peers.requestLease(room)
            if (!lease.granted) return InstallAnswer.NoBackup(explainLease(lease.reason))
        }
        updating = true
        updater.set(UpdateState.Installing(ready.m))
        if (!platform.installerAsksFirst) production.monitor.halt("UPDATE")
        Updater.checkpoint(production.store, ready.m, lease?.id)
        val problem = platform.install(ready.file, ready.m) ?: return InstallAnswer.Started
        installAborted(problem)
        return InstallAnswer.Failed(problem)
    }

    private val _installLater = MutableStateFlow(false)
    /** The downloaded update is installed as soon as the LIVE being recorded has ended. */
    val installLater: StateFlow<Boolean> = _installLater
    fun installLater(on: Boolean) { _installLater.value = on }
    /** What came last has to be stored first, and a LIVE that starts again at once is more important than the update. */
    internal var settleMs = 8_000L
    private suspend fun awaitEnd() { val s = production.monitor.state; do { s.first { !it.recording }; delay(settleMs) } while (s.value.recording) }
    private val due = Mutex()
    /** Installs the update that waited, unless a LIVE is being recorded again. Also called when the user comes back to the app. */
    suspend fun installDue() = due.withLock {
        if (!_installLater.value || production.monitor.state.value.recording) return@withLock
        val ready = updater.state.value as? UpdateState.Ready
        if (ready != null && platform.announceUpdate(ready.m)) return@withLock
        _installLater.value = false
        if (ready != null) (install(withoutBackup = true) as? InstallAnswer.Failed)?.let { notice.value = Notice("Version ${ready.m.version} was not installed: ${it.reason}", true) }
    }

    /** The user cancelled the installer or it failed: carry on as if nothing had happened. */
    suspend fun installAborted(reason: String) {
        val pending = Updater.afterRestart(production.store)
        updating = false
        (updater.state.value as? UpdateState.Installing)?.let { updater.set(UpdateState.Failed(reason, it.m)) }
        diag.warn("update", "Not installed: $reason")
        if (!production.monitor.state.value.phase.active) production.monitor.resumeIfWanted(settings.value.waitForLive)
        pending?.first?.leaseId?.let { peers.resumed(it) }
    }
    private fun explainLease(r: String?) = when (r) { "NOT_MONITORING_THIS_LIVE" -> "The paired app is not recording this LIVE."; "UPDATING_MYSELF" -> "The paired app is updating too."; "ALREADY_GRANTED" -> "The paired app already stands in for another device."; null -> "No paired app answered."; else -> "$r." }

    // ------------------------------------------------------------------ support

    fun debugReport(): String {
        val s = production.store; val st = production.monitor.state.value
        return diag.export(linkedMapOf(
            "app" to platform.version, "platform" to platform.name, "java" to (System.getProperty("java.vm.version") ?: ""), "os" to "${System.getProperty("os.name")} ${System.getProperty("os.version")}",
            "phase" to st.phase.name, "detail" to (st.detail ?: ""), "signs today" to production.monitor.signsToday().toString(), "sessions" to s.sessions().size.toString(), "events" to s.read { it.eventCount().executeAsOne() }.toString(),
            "raw messages" to s.read { it.rawCount().executeAsOne() }.toString(), "database check" to s.integrityCheck(), "quarantined" to s.read { it.quarantineCount().executeAsOne() }.toString(),
            "paired apps" to peers.peers.value.joinToString { "${it.hello?.platform ?: "?"} ${it.hello?.appVersion ?: "?"} online=${it.online} ${it.transport ?: ""} ${it.problem ?: ""}" }, "update" to updater.state.value.javaClass.simpleName,
        ))
    }
    fun databaseBytes() = File(platform.dataDir, Mode.PRODUCTION.file).length() + File(platform.dataDir, Mode.PRODUCTION.file + "-wal").length()

    companion object { const val UPDATES = "updates"; const val PAIRING = "pairing"; private const val DONATIONS_SEEN = "donations_seen"; private const val ENDED_SEEN = "ended_seen"; private const val LONGEST_VOICE = 60_000L; private const val LONGEST_VIDEO = 90_000L; private const val SETTINGS = "app_settings"; private const val GUESTS_TOLD = "guests_told"; private const val LED = "first_places"; private val LEVELS = mapOf(AlertKind.SUPER_HERE to 11, AlertKind.MOD_HERE to 7, AlertKind.FAN_HERE to 4); private const val GIVEN = "sociabuzz_given:"; const val CLOSED = "The streamer has closed the lists. They can only be changed on the phone."
        private val TOLD_AT = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), kotlinx.serialization.serializer<Long>())
        private const val STARTER = "starter_sounds"; private const val TOLD = "version_told"; private const val PUT_OFF = "update_later"
        /** Six o'clock in the morning after [now]: a LIVE often goes on after midnight. */
        fun nextMorning(now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long { val t = java.time.Instant.ofEpochMilli(now).atZone(zone); val six = t.toLocalDate().atTime(6, 0).atZone(zone); return (if (six.isAfter(t)) six else t.toLocalDate().plusDays(1).atTime(6, 0).atZone(zone)).toInstant().toEpochMilli() } }
}
