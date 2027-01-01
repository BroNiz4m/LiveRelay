package app.liverelay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.app.*
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.recovery.ChatState
import app.liverelay.core.store.*
import app.liverelay.core.update.Updater
import kotlinx.coroutines.*

/** Which LIVE is recorded and for how [length] long, or the field to start with one. [wide]: everything in one line, for a laptop, with [middle] in it. [below]: under that line. */
@Composable fun ConnectBar(modifier: Modifier = Modifier, wide: Boolean = false, length: Long? = null, middle: (@Composable RowScope.() -> Unit)? = null, below: (@Composable () -> Unit)? = null) {
    val app = LocalApp.current; val state by app.monitorState.collectAsState(); val mode by app.mode.collectAsState(); val settings by app.settings.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }; var recent by remember { mutableStateOf(emptyList<String>()) }; var open by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }
    LaunchedEffect(mode, state.phase.active) { recent = withContext(Dispatchers.IO) { app.lane.value.store.recentUsers() }; if (name.isEmpty() && mode != Mode.SIMULATION) name = state.username ?: recent.firstOrNull() ?: "" }
    if (ask) Ask("Stop recording?", "Events that happen while LiveRelay is not connected cannot be collected later, unless a paired app records them.", "Stop recording", true, { ask = false }) { app.disconnect() }
    // The short first check keeps this line as it is. Otherwise Cancel appears where the switch or Connect was, under a finger that is about to press again.
    val checking = state.phase == Phase.CHECKING && state.sessionId == null; var slow by remember { mutableStateOf(false) }; LaunchedEffect(checking) { slow = false; if (checking) { delay(4_000); slow = true } }
    if (state.phase.active && (!checking || slow)) return Column(modifier.fillMaxWidth().glass(cardRadius, C.heroTo.copy(alpha = 0.35f)).padding(start = 15.dp, end = 14.dp, top = 13.dp, bottom = 13.dp), Arrangement.spacedBy(13.dp)) { val recording = state.sessionId != null && state.phase in setOf(Phase.CONNECTED, Phase.CONNECTING, Phase.RECONNECTING); val shown = remember { System.nanoTime() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { UiAvatar(state.username.orEmpty(), null, if (wide) 48 else 46)
            Column(if (wide) Modifier.widthIn(max = 270.dp) else Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { val phone = LocalHost.current.isPhone; val title = MaterialTheme.typography.titleMedium.copy(color = C.text)
                // A long name is written smaller before it is cut off, never broken in two.
                BasicText("@${state.username}", style = title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minOf(12f, title.fontSize.value).sp, title.fontSize, 0.5.sp))
                @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), itemVerticalAlignment = Alignment.CenterVertically) { StateBadge(state); if (recording && length != null) Text(Fmt.dur(length), style = if (phone) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium) }; state.detail?.let { Muted(it) } }
            if (middle != null) middle() else if (wide) Spacer(Modifier.weight(1f))
            Btn(if (recording) "Stop" else "Cancel", { if (recording && mode == Mode.PRODUCTION) ask = true else if (System.nanoTime() - shown > 800_000_000) app.disconnect() }, danger = true, icon = Icons.Stop.takeIf { wide || !LocalHost.current.isPhone }) }
        below?.invoke() }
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
            Row(Modifier.fillMaxWidth().actionable { name = r; open = false }, verticalAlignment = Alignment.CenterVertically) { Text("@$r", Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); IconButton({ app.lane.value.store.removeRecentUser(r); recent = recent - r }) { Icon(Icons.Close, "Forget $r", Modifier.size(16.dp), tint = C.muted) } } } }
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

/** What the switch for comments does at this moment, in words. On the PC the phone says how it is there. */
@Composable internal fun chatNote(): String { val app = LocalApp.current; val on by app.chatOn.collectAsState(); val peers by app.peers.peers.collectAsState(); val phone = LocalHost.current.isPhone; val view by app.chat.collectAsState()
    val target = app.screen.collectAsState().value
    if (target != null && !app.isScreen()) {
        val route = app.peers.screens.collectAsState().value.firstOrNull { it.target.id == target.id }
        return "${target.name} · " + (if (!on) "Off" else route?.chat?.lowercase() ?: "Waiting for phone")
    }
    if (phone) return if (!on) "The newest two, above your game" else if (view == null) "They come by themselves when the LIVE is recorded" else if (view?.folded == true) "Folded. Tap the LIVE bar to see them" else "On your screen. Tap the LIVE bar to fold them"
    val there = peers.firstOrNull { it.online } ?: return if (peers.isEmpty()) "Pair the streamer's phone first" else if (on) "On, as soon as the phone is connected" else "The newest two, above the streamer's game"
    val state = there.health?.beat?.chat ?: return if (there.hello?.let { Updater.compare(it.appVersion, "1.17.0") < 0 } == true) "The phone needs LiveRelay 1.17" else "The newest two, above the streamer's game"
    return when (state) { ChatState.SHOWN.name -> "On the streamer's screen now"; ChatState.FOLDED.name -> "Folded by the streamer"; ChatState.FORBIDDEN.name -> "The phone does not allow pop-ups yet"; ChatState.WAITING.name -> if (on) "They come when the phone records the LIVE" else "The newest two, above the streamer's game"; else -> if (on) "Switching on…" else "The newest two, above the streamer's game" } }
/** One switch for both apps: comments above the game on the streamer's phone. The last press counts, wherever it was. [bare]: it stands on another card, with little room. */
@Composable internal fun ChatSwitch(modifier: Modifier = Modifier, bare: Boolean = false) { val app = LocalApp.current; val on by app.chatOn.collectAsState(); val note = chatNote()
    if (bare) return Row(modifier.clip(MaterialTheme.shapes.medium).toggleable(on, role = Role.Switch) { app.setChat(it) }.semantics { stateDescription = note }.padding(6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { HueTile(Icons.Chat, Hue.SKY, 34); Text("Comments\non screen", style = MaterialTheme.typography.labelLarge.copy(lineHeight = 17.sp)); Sw(on, null) }
    Row(modifier.glass(cardRadius).toggleable(on, role = Role.Switch) { app.setChat(it) }.padding(start = 13.dp, end = 14.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { HueTile(Icons.Chat, Hue.SKY, if (LocalHost.current.isPhone) 40 else 36)
        Column(Modifier.weight(1f)) { Text("Comments on screen", style = MaterialTheme.typography.titleSmall); Muted(note) }; Sw(on, null) } }

// -------------------------------------------------------------------- the numbers

/** One of the large numbers. [chart] stands beside it where the card is wide, and under it elsewhere. */
@Composable private fun Big(icon: ImageVector, hue: Int, label: String, value: String, note: String, modifier: Modifier, broad: Boolean, size: Int = 32, full: Float = 0f, chart: (@Composable (Modifier) -> Unit)? = null) { val ink = Hue.mark(hue)
    Column(modifier.glass(cardRadius).clip(RoundedCornerShape(cardRadius)).drawBehind { if (full > 0f) { val top = this.size.height * (1 - full.coerceIn(0.03f, 1f)); drawRect(Brush.verticalGradient(listOf(ink.copy(alpha = 0.30f), ink.copy(alpha = 0.12f)), top, this.size.height), Offset(0f, top)); if (full < 1f) drawLine(ink.copy(alpha = 0.55f), Offset(0f, top), Offset(this.size.width, top), 1.5.dp.toPx()) } }.padding(14.dp).semantics(true) {}, Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) { HueTile(icon, hue, 30); Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (broad && chart != null) Row(Modifier.weight(1f).padding(vertical = 3.dp), Arrangement.spacedBy(14.dp), Alignment.Bottom) { Box(Modifier.weight(1.1f).fillMaxHeight(), Alignment.CenterStart) { Number(value, size, Modifier.fillMaxWidth()) }; chart(Modifier.weight(1f).fillMaxHeight()) }
        else { Number(value, size, Modifier.fillMaxWidth()); if (chart != null) chart(Modifier.fillMaxWidth().height(24.dp)) }
        Text(note, color = C.muted, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp), maxLines = if (broad) 1 else 2, overflow = TextOverflow.Ellipsis) } }
@Composable private fun Little(icon: ImageVector, hue: Int, label: String, value: String, modifier: Modifier) = Row(modifier.semantics(true) {}, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { HueTile(icon, hue, 28); Column(Modifier.weight(1f)) { Number(value, 17, Modifier.fillMaxWidth()); BasicText(label, Modifier.fillMaxWidth(), MaterialTheme.typography.labelMedium.copy(color = C.muted, lineHeight = 14.sp), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(9.5.sp, 12.sp, 0.5.sp)) } }

/** All numbers of a LIVE. [rows]: how many rows they need. */
@Composable private fun Numbers(s: Snapshot, rows: Int) { val app = LocalApp.current; val x = s.stats; val goals by app.likeGoals.collectAsState(); val room = s.session?.room_id?.takeIf { s.recording && s.mode == Mode.PRODUCTION }; val likes = x?.likesRoomTotal ?: 0; val goal = remember(goals, room, likes) { if (s.recording) app.likeGoal(room, likes) else 0 }
    val high = (if (rows == 1) 126 else 134) * LocalDensity.current.fontScale.coerceIn(1f, 1.7f); val g = Arrangement.spacedBy(if (rows == 3) 11.dp else 13.dp)
    val given = "${Fmt.n(x?.giftCount)} ${if (x?.giftCount == 1L) "gift" else "gifts"}, not revenue" + (x?.unknownValueGifts?.takeIf { it > 0 }?.let { ", $it without a known price" } ?: "")
    val coins: @Composable (Modifier) -> Unit = { m -> Big(Icons.Coin, Hue.GOLD, "Coin value", Fmt.n(x?.giftCoins), given, m, true, 34) { Spark(s.giftTimes, Hue.GOLD, it, true, "Gifts over time") } }
    val viewers: @Composable (Modifier) -> Unit = { m -> Big(Icons.Visibility, Hue.SKY, "Viewers", if (s.recording) Fmt.n(x?.viewers) else Fmt.n(x?.viewersPeak), if (!s.recording) "The most at one time" else x?.viewersPeak?.let { "Peak ${Fmt.n(it)}" } ?: "Now", m, rows < 3, if (rows == 3) 27 else 34) { Spark(s.viewers, Hue.SKY, it, about = "Viewers over time") } }
    val hearts: @Composable (Modifier) -> Unit = { m -> Big(Icons.Favorite, Hue.RED, "Likes", Fmt.n(x?.likesRoomTotal), if (goal > 0) "Goal ${Fmt.n(goal)}" else "In the whole LIVE", m, false, if (rows == 3) 27 else 32, if (goal > 0) likes.toFloat() / goal else 0f) }
    val small = listOf(L(Icons.PersonAdd, Hue.BLUE, "Followers", Fmt.n(x?.follows)), L(Icons.Bell, Hue.SKY, "Subscribers", Fmt.n(x?.subscriptions)), L(Icons.Share, Hue.GREEN, "Shares", Fmt.n(x?.shares)), L(Icons.StarFull, Hue.ORANGE, "Super Fans", Fmt.n(x?.superFans))) + listOfNotNull(x?.guestGifts?.takeIf { it > 0 }?.let { L(Icons.CardGiftcard, Hue.PINK, "To guests", Fmt.n(it)) })
    val rest: @Composable (Modifier, Int) -> Unit = { m, n -> Column(m.glass(cardRadius).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(11.dp, Alignment.CenterVertically)) { small.chunked(n).forEach { l -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { l.forEach { Little(it.icon, it.hue, it.label, it.value, Modifier.weight(1f)) }; repeat(n - l.size) { Spacer(Modifier.weight(1f)) } } } } }
    Column(verticalArrangement = g) { when (rows) {
        1 -> Row(Modifier.height(high.dp), g) { val m = Modifier.fillMaxHeight(); coins(m.weight(1.5f)); viewers(m.weight(1.35f)); hearts(m.weight(0.95f)); rest(m.weight(if (small.size > 4) 1.75f else 1.35f), if (small.size > 4) 3 else 2) }
        2 -> { Row(Modifier.height(high.dp), g) { val m = Modifier.fillMaxHeight(); coins(m.weight(1.35f)); viewers(m.weight(1.25f)); hearts(m.weight(0.8f)) }; rest(Modifier.fillMaxWidth(), small.size) }
        else -> { coins(Modifier.fillMaxWidth().height(high.dp)); Row(Modifier.height(high.dp), g) { val m = Modifier.fillMaxHeight(); viewers(m.weight(1f)); hearts(m.weight(1f)) }; rest(Modifier.fillMaxWidth(), if (largeText) 1 else 2) } } } }
private class L(val icon: ImageVector, val hue: Int, val label: String, val value: String)

private const val NO_MODS = "What moderators write appears here."
@Composable fun DashboardScreen(openGifters: () -> Unit, openTop: () -> Unit, openActivity: () -> Unit, openModerators: () -> Unit, openSessions: () -> Unit) {
    val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val peers by app.peers.peers.collectAsState(); val state by app.monitorState.collectAsState(); val viewing by app.viewing.collectAsState()
    val font = LocalDensity.current.fontScale; val side = edge; val session = snap.session
    val marked = app.highlighted.collectAsState().value?.comment?.key; val highlight: ((CanonicalEvent) -> Unit)? = if (session?.status == LiveStore.ACTIVE) { e -> app.highlight(e) } else null; HighlightSheet(); val mods by app.moderators.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) { val width = maxWidth; val three = width >= 1000.dp; val wide = width >= 840.dp; val short = maxHeight < 600.dp
        val backup: (@Composable () -> Unit)? = if (snap.mode == Mode.PRODUCTION && viewing == null) {{ BackupBadge(peers, state.roomId) }} else null
        // Which LIVE this is, how long it has been on, how much of it was recorded, and what can be done about it.
        val now: @Composable (Modifier) -> Unit = { m -> if (viewing != null && session != null) Panel(m, padding = PaddingValues(14.dp), gap = 13.dp) { val about: @Composable (Modifier) -> Unit = { Column(it) { Text("@${session.streamer_handle}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Muted(weekday(session.live_started_at ?: session.first_monitored) + (snap.durationMs?.let { " · ${long(it)}" } ?: "")) } }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) { Calendar(session.live_started_at ?: session.first_monitored, 54); about(if (wide) Modifier.widthIn(max = 260.dp) else Modifier.weight(1f)); if (wide) CoverageBar(snap.coverage, Modifier.weight(1f)) }; if (!wide) CoverageBar(snap.coverage) }
            else { val live = session != null && state.phase.active; ConnectBar(m, wide, snap.durationMs.takeIf { live }, if (live && wide) {{ CoverageBar(snap.coverage, Modifier.weight(1f).padding(start = 8.dp, end = 4.dp), more = backup); VerticalDivider(Modifier.height(44.dp), color = C.line); ChatSwitch(bare = true) }} else null, if (live && !wide) {{ CoverageBar(snap.coverage, more = backup) }} else null) } }
        val list = remember(snap.activity) { snap.activity.filter { it.event.type != EventType.CHAT }.withoutStreakSteps() }
        val quiet: @Composable () -> Unit = { if (snap.loaded) Empty("Nothing has happened yet", "Gifts, follows and shares appear here as they happen.") }
        val top = snap.gifters.take(10); val most = top.maxOfOrNull { it.total_coins }?.coerceAtLeast(1) ?: 1
        if (session == null) return@BoxWithConstraints Scrolling(gap = 14.dp) { if (viewing == null) UpdateCard(width >= 560.dp && font < 1.3f); AwayCard(open = openGifters); if (viewing == null) RecoveryWarning(); now(Modifier); if (snap.loaded) LastLive(openSessions, width) }
        if (wide) { val s = rememberScrollState()
            // On a low screen the page scrolls, so that the lists keep a useful height.
            Column((if (short) Modifier.verticalScroll(s) else Modifier.fillMaxHeight()).fillMaxWidth().padding(start = side, end = side, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                if (viewing == null) UpdateCard(true); AwayCard(open = openGifters); if (viewing == null) RecoveryWarning(); now(Modifier); Numbers(snap, 1)
                Row(if (short) Modifier.height(340.dp) else Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    var said by rememberSaveable { mutableStateOf(false) }; val frame: @Composable RowScope.(Float, @Composable ColumnScope.() -> Unit) -> Unit = { w, c -> Column(Modifier.weight(w).fillMaxHeight().glass(cardRadius), content = c) }; val inside = Modifier.padding(start = 13.dp, end = 5.dp, top = 8.dp, bottom = 3.dp)
                    val moderators: @Composable ColumnScope.() -> Unit = { if (mods.isEmpty()) Muted(NO_MODS, Modifier.padding(16.dp)) else Listing(Modifier.fillMaxSize(), feedState(mods.firstOrNull()?.seq), PaddingValues(bottom = 8.dp)) { items(mods.take(100), key = { it.seq }) { SayRow(it, 14.dp, it.event.key == marked, false, highlight) } } }
                    frame(1.15f) { if (three) Head("Recent activity", Icons.ListAlt, Hue.BLUE, inside) { TextBtn("Full log", openActivity, more = true) } else Row(inside, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Segments(said, listOf(false to "Recent activity", true to "Moderators"), Modifier.weight(1f)) { said = it }; TextBtn(if (said) "See all" else "Full log", if (said) openModerators else openActivity, more = true) }
                        if (said && !three) moderators() else if (list.isEmpty()) quiet() else Listing(Modifier.fillMaxSize(), feedState(list.firstOrNull()?.seq), PaddingValues(bottom = 8.dp)) { items(list.take(100), key = { it.seq }) { ActivityRow(it, 16.dp, it.event.key == marked, false, highlight) } } }
                    if (three) frame(1f) { Head("Moderators", Icons.Chat, Hue.VIOLET, inside) { TextBtn("See all", openModerators, more = true) }; moderators() }
                    frame(if (three) 1f else 0.85f) { Head("Top 10", Icons.Leaderboard, Hue.GOLD, inside) { TextBtn("All ${Fmt.n(snap.gifters.size)}", openGifters, more = true) }; if (top.isEmpty()) Muted("No gifts yet", Modifier.padding(16.dp)) else Listing(Modifier.fillMaxSize(), padding = PaddingValues(bottom = 8.dp)) { itemsIndexed(top) { i, g -> RankRow(i + 1, g.user_id, g.displayName, g.avatar_url, g.total_coins, g.total_coins.toFloat() / most, Hue.GOLD, 12.dp, g.badgeSet, g.has_peer_data != 0L, true) } } }
                } }
        } else Listing(Modifier.fillMaxSize(), padding = PaddingValues(bottom = 20.dp)) {
            item { Column(Modifier.padding(start = side, end = side, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (viewing == null) UpdateCard(width >= 560.dp && font < 1.3f); AwayCard(open = openGifters); if (viewing == null) RecoveryWarning(); now(Modifier); if (viewing == null && state.phase.active) ChatSwitch(Modifier.fillMaxWidth()); Numbers(snap, if (width >= 560.dp && font < 1.5f) 2 else 3) } }
            val title = Modifier.padding(start = side, end = side - 10.dp, top = 20.dp, bottom = 6.dp)
            if (top.isNotEmpty()) item { Head("Top gifters", Icons.Leaderboard, Hue.GOLD, title) { TextBtn("See Top 10", openTop, more = true) }; Podium(top.take(3).map { Winner(it.user_id, it.displayName, it.avatar_url, it.total_coins, "coins") }, 124.dp, Modifier.padding(horizontal = side).widthIn(max = 520.dp), true) }
            item("moderator-panel") {
                Column(Modifier.padding(top = 16.dp).listSurface().padding(vertical = 8.dp)) {
                    Head("Moderators", Icons.Chat, Hue.VIOLET, Modifier.padding(start = 14.dp, end = 4.dp)) {
                        if (mods.isNotEmpty()) TextBtn("See all", openModerators, more = true)
                    }
                    if (mods.isEmpty()) Muted(NO_MODS, Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                    mods.take(3).forEach { SayRow(it, 12.dp, it.event.key == marked, highlight = highlight) }
                }
            }
            val recent = list.take(50)
            item("activity-title") {
                Column(Modifier.padding(top = 14.dp).listSurface(last = recent.isEmpty())) {
                    Head("Recent activity", Icons.ListAlt, Hue.BLUE, Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 4.dp)) {
                        TextBtn("Full log", openActivity, more = true)
                    }
                    if (recent.isEmpty()) quiet()
                }
            }
            items(recent, key = { it.seq }) { entry ->
                val last = entry.seq == recent.last().seq
                Box(Modifier.listSurface(first = false, last = last).padding(bottom = if (last) 6.dp else 0.dp)) {
                    ActivityRow(entry, 12.dp, entry.event.key == marked, highlight = highlight)
                }
            }
        }
    }
}

/** Nothing is on right now: the LIVE before is one press away. */
@Composable private fun LastLive(all: () -> Unit, width: Dp) { val app = LocalApp.current; val lane by app.lane.collectAsState(); val rev by lane.store.revision.collectAsState()
    val last by produceState<Pair<Boolean, PastLive?>>(false to null, lane, rev / 200) { value = true to withContext(Dispatchers.IO) { lane.store.sessions().firstOrNull()?.let { PastLive(it, lane.store) } } }; if (!last.first) return
    val x = last.second ?: return Empty("No LIVE recorded yet", "Type the name of a TikTok account and press Connect while it is live.")
    Column(Modifier.widthIn(max = 720.dp)) { Head("The last LIVE", Icons.History, Hue.GREEN, Modifier.padding(top = 6.dp, bottom = 8.dp)) { TextBtn("All sessions", all, more = true) }; PastCard(x, false, { app.viewing.value = x.s.id }) } }
