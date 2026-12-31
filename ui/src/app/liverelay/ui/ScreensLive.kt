package app.liverelay.ui

import app.liverelay.core.update.Updater
import app.liverelay.core.recovery.ChatState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liverelay.core.app.*
import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.store.*
import kotlinx.coroutines.*

/** Which LIVE is recorded, or the field to start with one. [wide]: everything in one line, for a laptop. */
@Composable fun ConnectBar(modifier: Modifier = Modifier, wide: Boolean = false) {
    val app = LocalApp.current; val state by app.monitorState.collectAsState(); val mode by app.mode.collectAsState(); val settings by app.settings.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }; var recent by remember { mutableStateOf(emptyList<String>()) }; var open by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }
    LaunchedEffect(mode, state.phase.active) { recent = withContext(Dispatchers.IO) { app.lane.value.store.recentUsers() }; if (name.isEmpty() && mode != Mode.SIMULATION) name = state.username ?: recent.firstOrNull() ?: "" }
    if (ask) Ask("Stop recording?", "Events that happen while LiveRelay is not connected cannot be collected later, unless a paired app records them.", "Stop recording", true, { ask = false }) { app.disconnect() }
    // The short first check keeps this line as it is. Otherwise Cancel appears where the switch or Connect was, under a finger that is about to press again.
    val checking = state.phase == Phase.CHECKING && state.sessionId == null; var slow by remember { mutableStateOf(false) }; LaunchedEffect(checking) { slow = false; if (checking) { delay(4_000); slow = true } }
    if (state.phase.active && (!checking || slow)) return Row(modifier.fillMaxWidth().glass(cardRadius, C.heroTo.copy(alpha = 0.35f)).padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { Text("@${state.username}", style = MaterialTheme.typography.titleMedium.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize * 0.93f), maxLines = if (largeText) 2 else 1, overflow = TextOverflow.Ellipsis); StateBadge(state); state.detail?.let { Muted(it) } }
        val shown = remember { System.nanoTime() }
        val recording = state.sessionId != null && state.phase in setOf(Phase.CONNECTED, Phase.CONNECTING, Phase.RECONNECTING)
        Btn(if (recording) "Stop" else "Cancel", { if (recording && mode == Mode.PRODUCTION) ask = true else if (System.nanoTime() - shown > 800_000_000) app.disconnect() }, danger = true, icon = Icons.Stop)
    }
    if (mode == Mode.SIMULATION) return Panel(modifier) { Text("No simulation is running. Start one on the Testing screen.", color = C.muted, style = MaterialTheme.typography.bodyMedium) }
    val valid = Monitor.cleanUsername(name) != null; fun go() { if (valid) { open = false; app.connect(name) } }
    val wait: @Composable () -> Unit = { Toggle("Wait until the LIVE starts", "Checks every 45 seconds after Connect", settings.waitForLive) { app.waitForLive(it, name) } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(name, { name = it }, Modifier.weight(1f), label = "TikTok username", prefix = if (!name.startsWith("@") && "/" !in name) "@" else "", wrong = name.isNotBlank() && !valid,
                trailing = if (recent.isEmpty()) null else {{ IconButton({ open = !open }) { Icon(Icons.History, "Recent usernames", Modifier.size(20.dp), tint = if (open) C.link else C.muted) } }},
                keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go), actions = KeyboardActions(onGo = { go() }))
            Btn(if (checking) "Checking…" else "Connect", ::go, Modifier.heightIn(min = 54.dp), primary = true, enabled = valid && !checking)
            if (wide) Box(Modifier.padding(start = 20.dp).width(330.dp)) { wait() }
        }
        if (open && recent.isNotEmpty()) Panel(padding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) { recent.forEachIndexed { i, r -> if (i > 0) Line(Modifier.padding(end = 12.dp))
            Row(Modifier.fillMaxWidth().clickable { name = r; open = false }, verticalAlignment = Alignment.CenterVertically) { Text("@$r", Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); IconButton({ app.lane.value.store.removeRecentUser(r); recent = recent - r }) { Icon(Icons.Close, "Forget $r", Modifier.size(16.dp), tint = C.muted) } } } }
        when (state.phase) {
            Phase.NOT_LIVE -> Banner("@${state.username} is not live right now.", Tone.INFO, icon = Icons.Info)
            Phase.NO_USER -> Banner("TikTok has no user named @${state.username}.", Tone.ERROR, icon = Icons.Error)
            Phase.FAILED -> Banner(state.detail ?: "The connection failed.", Tone.ERROR, icon = Icons.Error)
            else -> {}
        }
        app.missedLive.collectAsState().value?.let { m -> Banner("The LIVE is still on, but not recorded here.", Tone.WARN, icon = Icons.Warning, action = "Continue recording", button = true, onAction = { app.connect(m.session.streamer_handle) }) }
        if (!wide) Column { wait(); Line() }
    }
}

/** Shown on every screen that displays something other than the current production LIVE. */
@Composable fun ModeBanner() {
    val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val mode by app.mode.collectAsState(); val viewing by app.viewing.collectAsState(); val prod by app.production.monitor.state.collectAsState()
    val text = when { mode == Mode.SIMULATION -> "SIMULATION: none of this is real" + if (prod.phase.active) ". @${prod.username} is still being recorded." else ""; mode == Mode.OBSERVER -> "OBSERVER: test recording, kept apart from your own LIVEs"; viewing != null -> "Past LIVE from ${snap.session?.let { Fmt.date(it.live_started_at ?: it.first_monitored) } ?: ""}"; else -> return }
    val past = viewing != null && mode == Mode.PRODUCTION
    Banner(text, if (mode == Mode.SIMULATION) Tone.WARN else Tone.INFO, Modifier.padding(start = edge, end = edge, bottom = 8.dp), if (past) Icons.History else Icons.Science, if (viewing != null) "Back" else "Leave", onAction = { if (viewing != null) app.viewing.value = null else app.switchMode(Mode.PRODUCTION) })
}

/** Once, when a LIVE is over and the pages are empty again: where it went, and whether all of it is there. */
@Composable fun EndedBar(open: () -> Unit) { val app = LocalApp.current; app.missedLive.collectAsState(); val e = app.endedLive.collectAsState().value ?: return   // the first keeps asking on every page
    val missing = if (e.gaps == 0 || e.missingMs < 1_000) "" else " ${Fmt.n(e.gaps)} ${if (e.gaps == 1) "gap" else "gaps"}, ${Fmt.dur(e.missingMs)} not recorded."
    Banner("The LIVE of @${e.session.streamer_handle} has ended. It is saved in Sessions.${e.until?.let { " Recording stopped at ${Fmt.clock(it)}." } ?: ""}$missing", Tone.INFO, Modifier.padding(start = edge, end = edge, bottom = 8.dp), Icons.CheckCircle, "Open", true, { app.viewing.value = e.session.id; app.endedSeen(e.session.id); open() }) { app.endedSeen(e.session.id) } }

@Composable fun NoticeBar() { val app = LocalApp.current; val n by app.notice.collectAsState(); n?.let { x ->
    Banner(x.text, if (x.error) Tone.ERROR else Tone.INFO, Modifier.padding(start = edge, end = edge, bottom = 8.dp), if (x.error) Icons.Warning else Icons.CheckCircle, close = { app.notice.value = null })
    LaunchedEffect(x) { if (!x.error) { delay(6000); if (app.notice.value === x) app.notice.value = null } } } }

private fun figures(s: Snapshot, more: Boolean): List<Figure> { val x = s.stats
    return listOf(
        Figure("Gift coin value", Fmt.n(x?.giftCoins), Icons.Coin, "Not revenue" + (x?.unknownValueGifts?.takeIf { it > 0 }?.let { " · $it without a known price" } ?: "")),
        Figure("Unique gifters", Fmt.n(x?.uniqueGifters), Icons.Groups)) + (if (more) listOf(Figure("New followers", Fmt.n(x?.follows), Icons.PersonAdd), Figure("Gifts", Fmt.n(x?.giftCount), Icons.CardGiftcard)) else emptyList()) + listOf(
        Figure("Viewers", if (s.recording) Fmt.n(x?.viewers) else "—", Icons.Visibility, x?.viewersPeak?.let { "Peak ${Fmt.n(it)}" }),
        Figure("Duration", Fmt.dur(s.durationMs), Icons.History, s.until?.let { "Stopped at ${Fmt.clock(it)}" } ?: if (s.session != null && s.session!!.live_started_at == null) "since recording began" else null)) }
private fun counts(s: Snapshot, all: Boolean): List<Pair<String, String>> { val x = s.stats
    return (if (all) listOf("Gifts" to Fmt.n(x?.giftCount), "New followers" to Fmt.n(x?.follows)) else emptyList()) + listOf("Shares" to Fmt.n(x?.shares), "Likes" to Fmt.n(x?.likesRoomTotal), "Subscribers" to Fmt.n(x?.subscriptions), "New Super Fans" to Fmt.n(x?.superFans)) + listOfNotNull(x?.guestGifts?.takeIf { it > 0 }?.let { "Gifts to guests" to Fmt.n(it) }) }

/** What the switch for comments does at this moment, in words. On the PC the phone says how it is there. */
@Composable internal fun chatNote(): String { val app = LocalApp.current; val on by app.chatOn.collectAsState(); val peers by app.peers.peers.collectAsState(); val phone = LocalHost.current.isPhone; val view by app.chat.collectAsState()
    if (phone) return if (!on) "The newest four, above your game" else if (view == null) "They come by themselves when the LIVE is recorded" else if (view?.folded == true) "Folded. Tap the LIVE bar to see them" else "On your screen. Tap the LIVE bar to fold them"
    val there = peers.firstOrNull { it.online } ?: return if (peers.isEmpty()) "Pair the streamer's phone first" else if (on) "On, as soon as the phone is connected" else "The newest four, above the streamer's game"
    val state = there.health?.beat?.chat ?: return if (there.hello?.let { Updater.compare(it.appVersion, "1.17.0") < 0 } == true) "The phone needs LiveRelay 1.17" else "The newest four, above the streamer's game"
    return when (state) { ChatState.SHOWN.name -> "On the streamer's screen now"; ChatState.FOLDED.name -> "Folded by the streamer"; ChatState.FORBIDDEN.name -> "The phone does not allow pop-ups yet"; ChatState.WAITING.name -> if (on) "They come when the phone records the LIVE" else "The newest four, above the streamer's game"; else -> if (on) "Switching on…" else "The newest four, above the streamer's game" } }
/** One switch for both apps: comments above the game on the streamer's phone. The last press counts, wherever it was. */
@Composable internal fun ChatSwitch(modifier: Modifier = Modifier) { val app = LocalApp.current; val on by app.chatOn.collectAsState()
    Row(modifier.glass(cardRadius).toggleable(on, role = Role.Switch) { app.setChat(it) }.padding(start = 12.dp, end = 14.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Tile(Icons.Chat, if (LocalHost.current.isPhone) 40 else 34)
        Column(Modifier.weight(1f)) { Text("Comments on screen", style = MaterialTheme.typography.titleSmall); Muted(chatNote()) }; Sw(on, null) } }

private const val NO_MODS = "What moderators write appears here."
@OptIn(ExperimentalLayoutApi::class) @Composable fun DashboardScreen(openGifters: () -> Unit, openTop: () -> Unit, openActivity: () -> Unit, openModerators: () -> Unit, openSessions: () -> Unit) {
    val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val peers by app.peers.peers.collectAsState(); val state by app.monitorState.collectAsState(); val viewing by app.viewing.collectAsState()
    val font = LocalDensity.current.fontScale; val side = edge; val session = snap.session; val card = MaterialTheme.shapes.large
    val marked = app.highlighted.collectAsState().value?.comment?.key; val highlight: ((CanonicalEvent) -> Unit)? = if (session?.status == LiveStore.ACTIVE) { e -> app.highlight(e) } else null; HighlightSheet(); val mods by app.moderators.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val three = maxWidth >= 1000.dp; val wide = maxWidth >= 840.dp; val six = maxWidth >= 980.dp; val width = maxWidth; val short = maxHeight < 600.dp
        val account: @Composable (Modifier) -> Unit = { m -> if (viewing == null) ConnectBar(m, wide) else Panel(m) { Text("@${session?.streamer_handle ?: ""}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Muted(session?.let { Fmt.date(it.live_started_at ?: it.first_monitored) } ?: "") } }
        val coverage: @Composable (Modifier) -> Unit = { m -> Panel(m) { CoverageBar(snap.coverage); if (snap.mode == Mode.PRODUCTION && viewing == null) { Line(Modifier.padding(top = 11.dp, bottom = 10.dp)); BackupBadge(peers, state.roomId) } } }
        val list = remember(snap.activity) { snap.activity.filter { it.event.type != EventType.CHAT }.withoutStreakSteps() }
        val none: @Composable () -> Unit = { if (snap.loaded) { if (session != null) Empty("Nothing has happened yet", "Gifts, follows and shares appear here as they happen.") else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Empty("No LIVE right now", "Past LIVEs are in Sessions."); Btn("Open Sessions", openSessions, icon = Icons.History) } } }
        if (wide) { val s = rememberScrollState()
            // On a low screen the page scrolls, so that the lists keep a useful height.
            Column((if (short) Modifier.verticalScroll(s) else Modifier.fillMaxHeight()).fillMaxWidth().padding(start = side, end = side, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (viewing == null) UpdateCard(true); AwayCard(open = openGifters); if (session == null) { account(Modifier); none(); return@Column }
                if (viewing != null || state.phase.active) Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(14.dp)) { account(Modifier.weight(0.42f).fillMaxHeight()); coverage(Modifier.weight(0.58f).fillMaxHeight()) } else { account(Modifier); coverage(Modifier) }
                Figures(figures(snap, six), if (six) 6 else 4)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) { FlowRow(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(if (three) 40.dp else 26.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { counts(snap, !six).forEach { (l, v) -> Count(l, v) } }
                    if (viewing == null && state.phase.active) ChatSwitch(Modifier.width(if (three) 370.dp else 330.dp)) }
                Row(if (short) Modifier.height(340.dp) else Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    var said by rememberSaveable { mutableStateOf(false) }; val frame: @Composable RowScope.(Float, @Composable ColumnScope.() -> Unit) -> Unit = { w, c -> Column(Modifier.weight(w).fillMaxHeight().glass(cardRadius), content = c) }; val inside = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp)
                    val moderators: @Composable ColumnScope.() -> Unit = { if (mods.isEmpty()) Muted(NO_MODS, Modifier.padding(16.dp)) else Listing(Modifier.fillMaxSize(), feedState(mods.firstOrNull()?.seq), PaddingValues(bottom = 8.dp)) { items(mods.take(100), key = { it.seq }) { ModeratorRow(it, 16.dp, it.event.key == marked, highlight) } } }
                    frame(if (three) 0.38f else 0.58f) { if (three) Section("Recent activity", inside, trailing = { TextBtn("Full log", openActivity, more = true) }) {} else Row(inside, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Segments(said, listOf(false to "Recent activity", true to "Moderators"), Modifier.weight(1f)) { said = it }; TextBtn(if (said) "See all" else "Full log", if (said) openModerators else openActivity, more = true) }
                        if (said && !three) moderators() else if (list.isEmpty()) none() else Listing(Modifier.fillMaxSize(), feedState(list.firstOrNull()?.seq), PaddingValues(bottom = 8.dp)) { items(list.take(100), key = { it.seq }) { ActivityRow(it, 16.dp, it.event.key == marked, highlight) } } }
                    if (three) frame(0.34f) { Section("Moderators", inside, trailing = { TextBtn("See all", openModerators, more = true) }) {}; moderators() }
                    frame(if (three) 0.28f else 0.42f) { Section(if (three) "Top 10" else "Top 10 gifters", inside, trailing = { TextBtn("All ${Fmt.n(snap.gifters.size)}", openGifters, more = true) }) {}; if (snap.gifters.isEmpty()) Muted("No gifts yet", Modifier.padding(16.dp)) else Listing(Modifier.fillMaxSize(), padding = PaddingValues(bottom = 8.dp)) { itemsIndexed(snap.gifters.take(10)) { i, g -> GifterRow(i + 1, g, 16.dp) } } }
                }
            }
        } else Listing(Modifier.fillMaxSize(), padding = PaddingValues(bottom = 20.dp)) {
            item { Column(Modifier.padding(start = side, end = side, top = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (viewing == null) UpdateCard(width >= 560.dp && font < 1.3f); AwayCard(open = openGifters); account(Modifier); if (viewing == null && session != null && state.phase.active) ChatSwitch(Modifier.fillMaxWidth()); if (session != null) {
                    Figures(figures(snap, false), if (width >= 560.dp && font < 1.3f) 4 else if (font >= 1.3f && width < 420.dp) 1 else 2)
                    val all = counts(snap, true); val room = (width - side * 2 - 12.dp * 3) / 4
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = if (width >= 560.dp) 7 else 4) { all.forEach { (l, v) -> Count(l, v, Modifier.widthIn(min = if (width >= 560.dp) 70.dp else room - 1.dp)) } }
                    coverage(Modifier) } } }
            if (session == null) item { none() } else {
                if (snap.gifters.isNotEmpty()) { item { Section("Top gifters", Modifier.padding(start = side, end = side - 10.dp, top = 14.dp), trailing = { TextBtn("See Top 10", openTop, more = true) }) {} }; itemsIndexed(snap.gifters.take(3), key = { _, g -> "g" + g.user_id }) { i, g -> GifterRow(i + 1, g) } }
                item { Section("Moderators", Modifier.padding(start = side, end = side - 10.dp, top = 14.dp), trailing = { if (mods.isNotEmpty()) TextBtn("See all", openModerators, more = true) }) { if (mods.isEmpty()) Muted(NO_MODS, Modifier.padding(bottom = 6.dp)) } }; items(mods.take(3), key = { "m" + it.seq }) { ModeratorRow(it, marked = it.event.key == marked, highlight = highlight) }
                item { Section("Recent activity", Modifier.padding(start = side, end = side - 10.dp, top = 14.dp), trailing = { TextBtn("Full log", openActivity, more = true) }) {} }
                if (list.isEmpty()) item { none() } else items(list.take(50), key = { it.seq }) { ActivityRow(it, marked = it.event.key == marked, highlight = highlight) }
            }
        }
    }
}

/** How to bring one comment onto the streamer's screen. LiveRelay cannot write in the chat, so the moderator does. */
@Composable fun HighlightSheet() { val app = LocalApp.current; val host = LocalHost.current; val (e, note) = app.highlighting.collectAsState().value ?: return; fun close() { app.highlighting.value = null }
    val code by produceState<String?>(null, e.key) { value = withContext(Dispatchers.IO) { app.highlightCode(e) } }; var copied by remember(e.key) { mutableStateOf(false) }; val peers by app.peers.peers.collectAsState()
    Sheet("Highlight this comment", ::close, { Btn("Close", ::close) }, { Btn("Show it here", { close(); app.showComment(e) }, icon = Icons.Visibility) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel { Text(e.user?.nickname ?: e.user?.handle ?: "", color = C.muted, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); val pictures = e.stickers.orEmpty().mapNotNull { it.url }; if (!e.text.isNullOrBlank() || pictures.isEmpty()) Text(e.text.orEmpty().ifBlank { "Sticker" }, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis); if (pictures.isNotEmpty()) Stickers(pictures, 44, 8, Modifier.padding(top = 5.dp)) }
        if (!host.isPhone && peers.isEmpty()) Banner("With a paired phone one press is enough.", Tone.INFO, icon = Icons.Link, action = "Pair a phone", button = true, onAction = { close(); app.goTo.value = AppCore.PAIRING })
        note?.let { Banner(it, Tone.INFO, icon = Icons.Info) }
        Text("Write this in the chat of the LIVE:", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(code ?: "…", Modifier.weight(1f), color = C.link, style = MaterialTheme.typography.headlineSmall, maxLines = 1); Btn(if (copied) "Copied" else "Copy", { code?.let { host.copy(it); copied = true } }, primary = true, enabled = code != null, icon = if (copied) Icons.Check else Icons.ContentCopy) }
        Muted("It appears on the streamer's screen. Only moderators and the owner of the LIVE can do this.")
        Line(); Text("Without a code", style = MaterialTheme.typography.titleSmall)
        Muted("Answer the person in TikTok and add ${Highlights.SHOW}: their newest comment appears. For an older one add a word from it, like “${Highlights.SHOW} mvp”. ${Highlights.HIDE} takes the comment away.")
    } } }

private const val MODERATORS = "MODERATORS"
/** [moderators]: opened from the card that holds what they write. */
@Composable fun ActivityScreen(moderators: Boolean = false) {
    val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val lane by app.lane.collectAsState(); val id = snap.session?.id; val side = edge; val all = listOf(EventType.GIFT, EventType.FOLLOW, EventType.SHARE, EventType.SUBSCRIBE, EventType.SUPER_FAN, EventType.CHAT, EventType.CONTROL)
    var type by remember(moderators) { mutableStateOf(if (moderators) MODERATORS else null) }; val mods by app.moderators.collectAsState(); var q by remember { mutableStateOf("") }; var paused by remember { mutableStateOf(false) }; var list by remember { mutableStateOf(emptyList<LiveStore.Activity>()) }
    LaunchedEffect(snap.takenAt, type, paused, id, if (type == MODERATORS) mods else null) { if (!paused && id != null) list = if (type == MODERATORS) mods else withContext(Dispatchers.IO) { lane.store.activity(id, 2000, type?.let { listOf(it) } ?: all) } else if (id == null) list = emptyList() }
    val last by app.highlighted.collectAsState(); val highlight: ((CanonicalEvent) -> Unit)? = if (snap.session?.status == LiveStore.ACTIVE) { e -> app.highlight(e) } else null; HighlightSheet()
    val shown = remember(list, q) { val n = q.trim().removePrefix("@").lowercase(); if (n.isEmpty()) list else list.filter { n in it.event.sentence().lowercase() || it.event.user?.handle?.lowercase()?.contains(n) == true } }
    val kind: @Composable (Modifier) -> Unit = { m -> Choice("Show", type, listOf<String?>(null, MODERATORS) + all, { t -> t?.let { mapOf(MODERATORS to "Moderators", "GIFT" to "Gifts", "FOLLOW" to "Follows", "SHARE" to "Shares", "SUBSCRIBE" to "Subscribers", "SUPER_FAN" to "New Super Fans", "CHAT" to "Chat", "CONTROL" to "LIVE status")[it] } ?: "Everything" }, m) { type = it } }
    val hold: @Composable () -> Unit = { Btn(if (paused) "Continue" else "Pause", { paused = !paused }, Modifier.heightIn(min = 50.dp), icon = if (paused) Icons.PlayArrow else Icons.Pause) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 560.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = side, end = side, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { val g = Arrangement.spacedBy(9.dp)
                if (wide) Row(horizontalArrangement = g, verticalAlignment = Alignment.CenterVertically) { kind(Modifier.width(190.dp)); SearchField(q, "Search", Modifier.weight(1f)) { q = it }; hold() } else { Row(horizontalArrangement = g) { kind(Modifier.weight(1f)); hold() }; SearchField(q, "Search", Modifier.fillMaxWidth()) { q = it } }
                Muted("Newest first.")
                last?.takeIf { it.comment == null && it.roomId == snap.session?.room_id && snap.takenAt > 0 && System.currentTimeMillis() - it.at < 30_000 }?.let { Banner("“${it.said.trim().take(80)}” from ${it.by.nickname ?: it.by.handle ?: "a moderator"}: no comment like this was found, so nothing is shown.", Tone.WARN, icon = Icons.Warning) } }
            if (shown.isEmpty()) Empty(if (id == null) "No LIVE right now" else "Nothing to show", if (id == null) "Past LIVEs are in Sessions." else if (type == MODERATORS && q.isBlank()) NO_MODS else "No event matches.", icon = Icons.ListAlt) else Listing(Modifier.fillMaxSize(), feedState(shown.firstOrNull()?.seq)) { items(shown, key = { it.seq }) { ActivityRow(it, marked = it.event.key == last?.comment?.key, highlight = highlight) } }
        } }
}

@Composable fun SessionsScreen(open: () -> Unit) {
    val app = LocalApp.current; val lane by app.lane.collectAsState(); val rev by lane.store.revision.collectAsState(); val state by app.monitorState.collectAsState(); var remove by remember { mutableStateOf<app.liverelay.db.Session?>(null) }
    class Item(val s: app.liverelay.db.Session, val stats: SessionStats, val c: Coverage)
    val list by produceState<List<Item>?>(null, lane, rev / 200, state.phase, remove) { value = withContext(Dispatchers.IO) { lane.store.sessions().take(200).map { Item(it, lane.store.stats(it.id), lane.store.coverage(it.id, System.currentTimeMillis())) } } }
    remove?.let { s -> Ask("Delete this LIVE?", "Everything recorded for @${s.streamer_handle} on ${Fmt.date(s.live_started_at ?: s.first_monitored)} is removed from this device. This cannot be undone.", "Delete", true, { remove = null }) { if (app.viewing.value == s.id) app.viewing.value = null; lane.store.deleteSession(s.id) } }
    val items = list ?: return; val grid = rememberLazyGridState()
    if (items.isEmpty()) return Empty("No LIVE recorded yet", "Every LIVE you monitor is kept here, on this device only.", icon = Icons.History)
    Box(Modifier.fillMaxSize()) { LazyVerticalGrid(GridCells.Adaptive(330.dp), Modifier.fillMaxSize(), grid, PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(items, key = { it.s.id }) { x ->
        val current = x.s.id == state.sessionId && state.phase.active
        Column(Modifier.fillMaxWidth().glass(cardRadius).clickable { app.viewing.value = if (current) null else x.s.id; open() }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("@${x.s.streamer_handle} · ${Fmt.date(x.s.live_started_at ?: x.s.first_monitored)}", style = MaterialTheme.typography.titleSmall)
                    Muted("${Fmt.n(x.stats.giftCoins)} coins · ${Fmt.n(x.stats.uniqueGifters)} gifters · " + when { current -> "recording now"; x.s.status == LiveStore.ENDED -> "ended"; x.s.status == LiveStore.SUSPENDED -> "suspended by TikTok"; else -> "recording stopped before the end" }) }
                if (!current) IconButton({ remove = x.s }) { Icon(Icons.Delete, "Delete this LIVE", Modifier.size(20.dp), tint = C.muted) } }
            CoverageBar(x.c, legend = false); Muted(if (x.c.complete) "Fully recorded" else "Recorded ${Fmt.pct(1 - x.c.none)}" + (if (!x.c.startKnown) " since recording began" else "") + if (!x.c.endKnown && !current) " until ${Fmt.clock(x.c.segments.lastOrNull()?.to ?: x.s.first_monitored)}" else "")
        } } }
        LocalBar.current(grid, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
}

@Composable fun AnalyticsScreen() {
    val app = LocalApp.current; val s by app.snapshot.collectAsState(); if (s.session == null) return if (!s.loaded) Unit else Empty("No LIVE right now", "Past LIVEs are in Sessions.", icon = Icons.ShowChart)
    val (step, gifts) = remember(s.giftTimes) { perMinute(s.giftTimes) }; val viewers = remember(s.viewers) { thin(s.viewers) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 760.dp
        Scrolling(gap = 12.dp) {
            Panel { CoverageBar(s.coverage) }; if (!s.coverage.complete) Banner("These charts show only what was recorded.", Tone.INFO, icon = Icons.Info)
            val a: @Composable (Modifier) -> Unit = { TimeChart("Viewers", viewers, s.coverage.gaps, false, "viewers", it) }; val b: @Composable (Modifier) -> Unit = { TimeChart(if (step == 60_000L) "Gifts per minute" else "Gifts per ${step / 60_000} minutes", gifts, emptyList(), true, "gifts", it, step) }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) } else { a(Modifier); b(Modifier) }
            Section("Gift types", Modifier.padding(top = 6.dp)) { if (s.giftTypes.isEmpty()) Muted("No gifts yet", Modifier.padding(vertical = 8.dp)); val most = s.giftTypes.maxOfOrNull { it.quantity?.toDouble() ?: 0.0 } ?: 1.0
                s.giftTypes.take(30).forEach { t -> Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tiled(38) { GiftPicture(t.gift_icon, 28) }; Text(t.gift_name ?: "Gift ${t.gift_id}", Modifier.weight(0.33f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis); Box(Modifier.weight(0.24f)) { Box(Modifier.fillMaxWidth(((t.quantity?.toDouble() ?: 0.0) / most).toFloat().coerceIn(0.03f, 1f)).height(8.dp).background(C.local, androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))) }
                    Text("${Fmt.n(t.quantity?.toLong())} from ${Fmt.n(t.senders)} ${if (t.senders == 1L) "person" else "people"}", Modifier.weight(0.43f), color = C.muted, style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.End) }; Line() } }
        }
    }
}

/** Newest first: someone at the top keeps seeing the newest line, someone who scrolled down keeps their place. Rankings use no keys, so rank 1 stays on top. */
@Composable internal fun feedState(newest: Long?): LazyListState { val s = rememberLazyListState(); val seen = remember { arrayOf(newest) }
    // Asked before the new lines are laid out: afterwards the list has already moved with the old line, by as many lines as came at once.
    SideEffect { if (seen[0] != newest) { seen[0] = newest; if (s.firstVisibleItemIndex == 0 && !s.isScrollInProgress) s.requestScrollToItem(0) } }
    return s }
