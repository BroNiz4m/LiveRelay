package app.liverelay.ui

import app.liverelay.core.update.Updater
import app.liverelay.core.recovery.ChatState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.semantics
import app.liverelay.core.app.*
import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.store.*
import kotlinx.coroutines.*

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
private const val NOTHING_SAID = "What moderators write appears here."
/** [moderators]: opened from the card that holds what they write. */
@Composable fun ActivityScreen(moderators: Boolean = false) {
    val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val lane by app.lane.collectAsState(); val id = snap.session?.id; val side = edge; val all = listOf(EventType.GIFT, EventType.FOLLOW, EventType.SHARE, EventType.SUBSCRIBE, EventType.SUPER_FAN, EventType.CHAT, EventType.CONTROL)
    var type by remember(moderators) { mutableStateOf(if (moderators) MODERATORS else null) }; val mods by app.moderators.collectAsState(); var q by remember { mutableStateOf("") }; var paused by remember { mutableStateOf(false) }; var list by remember { mutableStateOf(emptyList<LiveStore.Activity>()) }
    LaunchedEffect(snap.takenAt, type, paused, id, if (type == MODERATORS) mods else null) { if (!paused && id != null) list = if (type == MODERATORS) mods else withContext(Dispatchers.IO) { lane.store.activity(id, 2000, type?.let { listOf(it) } ?: all).withoutStreakSteps() } else if (id == null) list = emptyList() }
    val last by app.highlighted.collectAsState(); val highlight: ((CanonicalEvent) -> Unit)? = if (snap.session?.status == LiveStore.ACTIVE) { e -> app.highlight(e) } else null; HighlightSheet()
    val shown = remember(list, q) { val n = q.trim().removePrefix("@").lowercase(); if (n.isEmpty()) list else list.filter { n in it.event.sentence().lowercase() || it.event.user?.handle?.lowercase()?.contains(n) == true } }
    val x = snap.stats; val kinds = listOf<Pick<String?>>(Pick(null, "Everything", Icons.ListAlt, Hue.BLUE), Pick(EventType.GIFT, "Gifts", Icons.CardGiftcard, Hue.PINK, x?.giftCount), Pick(EventType.CHAT, "Chat", Icons.Chat, Hue.VIOLET), Pick(MODERATORS, "Moderators", Icons.Shield, Hue.SHIELD, mods.size.takeIf { it > 0 }?.toLong()), Pick(EventType.FOLLOW, "Follows", Icons.PersonAdd, Hue.BLUE, x?.follows), Pick(EventType.SHARE, "Shares", Icons.Share, Hue.GREEN, x?.shares),
        Pick(EventType.SUBSCRIBE, "Subscribers", Icons.Bell, Hue.SKY, x?.subscriptions), Pick(EventType.SUPER_FAN, "Super Fans", Icons.StarFull, Hue.ORANGE, x?.superFans), Pick(EventType.CONTROL, "LIVE status", Icons.MonitorHeart, Hue.RED))
    Column(Modifier.fillMaxSize()) { Top { m -> SearchField(q, "Search", m) { q = it }; Btn(if (paused) "Continue" else "Pause", { paused = !paused }, icon = if (paused) Icons.PlayArrow else Icons.Pause) }
        Picks(type, kinds, Modifier.padding(top = 2.dp, bottom = 11.dp), side) { type = it }
        last?.takeIf { it.comment == null && it.roomId == snap.session?.room_id && snap.takenAt > 0 && System.currentTimeMillis() - it.at < 30_000 }?.let { Banner("“${it.said.trim().take(80)}” from ${it.by.nickname ?: it.by.handle ?: "a moderator"}: no comment like this was found, so nothing is shown.", Tone.WARN, Modifier.padding(start = side, end = side, bottom = 10.dp), Icons.Warning) }
        BoxWithConstraints(Modifier.weight(1f)) { val both = maxWidth >= 860.dp && type != MODERATORS && mods.isNotEmpty(); val card = maxWidth >= 560.dp && !LocalHost.current.isPhone
            val log: @Composable (Modifier, androidx.compose.ui.unit.Dp) -> Unit = { m, s -> Box(m) { if (shown.isEmpty()) Empty(if (id == null) "No LIVE right now" else "Nothing to show", if (id == null) "Past LIVEs are in Sessions." else if (type == MODERATORS && q.isBlank()) NOTHING_SAID else "No event matches.", icon = Icons.ListAlt) else Listing(Modifier.fillMaxSize(), feedState(shown.firstOrNull()?.seq), PaddingValues(top = 6.dp, bottom = 16.dp)) { items(shown, key = { it.seq }) { ActivityRow(it, s, it.event.key == last?.comment?.key, highlight = highlight) } } } }
            if (!card) log(Modifier.fillMaxSize().padding(horizontal = side).glass(cardRadius), 12.dp) else Row(Modifier.fillMaxSize().padding(start = side, end = side, bottom = 16.dp), Arrangement.spacedBy(13.dp)) { log(Modifier.weight(1f).fillMaxHeight().glass(cardRadius), 18.dp)
                if (both) Column(Modifier.width(if (this@BoxWithConstraints.maxWidth >= 1110.dp) 380.dp else 310.dp).fillMaxHeight().glass(cardRadius)) { Head("Moderators", Icons.Chat, Hue.VIOLET, Modifier.padding(start = 13.dp, end = 13.dp, top = 9.dp, bottom = 4.dp)); Listing(Modifier.fillMaxSize(), feedState(mods.firstOrNull()?.seq), PaddingValues(bottom = 10.dp)) { items(mods.take(200), key = { it.seq }) { SayRow(it, 14.dp, it.event.key == last?.comment?.key, false, highlight) } } } } } }
}

/** One LIVE that was recorded, with everything its card says. */
class PastLive(val s: app.liverelay.db.Session, store: LiveStore) { val stats = store.stats(s.id); val c = store.coverage(s.id, System.currentTimeMillis()); val viewers = thin(store.viewerSeries(s.id), 160); val at = s.live_started_at ?: s.first_monitored
    val recorded = c.segments.filter { it.kind != Coverage.Kind.NONE }.sumOf { it.length }; val length = c.segments.sumOf { it.length } }
@Composable fun PastCard(x: PastLive, current: Boolean, open: () -> Unit, modifier: Modifier = Modifier, remove: (() -> Unit)? = null) = BoxWithConstraints(modifier.fillMaxWidth().glass(cardRadius).clip(RoundedCornerShape(cardRadius)).actionable(onClickLabel = "Open", onClick = open)) { val narrow = maxWidth < 420.dp; val tight = narrow || largeText
    val stacked = maxWidth < 320.dp || (largeText && maxWidth < 520.dp)
    val numbers: @Composable (Modifier) -> Unit = { m -> val all = listOf<@Composable (Modifier) -> Unit>({ Stat("Coins", Fmt.n(x.stats.giftCoins), it, Icons.Coin, Hue.GOLD, 16) }, { Stat("Gifters", Fmt.n(x.stats.uniqueGifters), it, Icons.CardGiftcard, Hue.PINK, 16) }, { Stat("Likes", Fmt.n(x.stats.likesRoomTotal), it, Icons.Favorite, Hue.RED, 16) }, { Stat("Peak", Fmt.n(x.stats.viewersPeak), it, Icons.Visibility, Hue.SKY, 16) })
        Column(m, Arrangement.spacedBy(8.dp)) { all.chunked(if (tight) 2 else 4).forEach { l -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { l.forEach { it(Modifier.weight(1f)) } } } } }
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(11.dp)) {
        val summary: @Composable (Modifier) -> Unit = { m ->
            Column(m, Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(weekday(x.at), Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (current) Pill("Now", Hue.RED, icon = null, solid = C.accent)
                }
                Text(long(x.length), style = MaterialTheme.typography.titleMedium)
                Text("@${x.s.streamer_handle}" + if (x.s.status == LiveStore.SUSPENDED) " · suspended by TikTok" else "", color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (narrow) 8.dp else 13.dp)) {
            Calendar(x.at, 58)
            if (!stacked) summary(Modifier.weight(1f))
            val chart = if (stacked) Modifier.weight(1f) else Modifier.width(if (narrow) 54.dp else 112.dp)
            Spark(x.viewers, Hue.SKY, chart.height(42.dp), about = "Viewers over time")
            DetailsArrow()
            if (remove != null && !current) IconButton(remove, Modifier.size(if (narrow) 44.dp else 36.dp)) { Icon(Icons.Delete, "Delete this LIVE", Modifier.size(18.dp), tint = C.muted) }
        }
        if (stacked) summary(Modifier.fillMaxWidth())
        numbers(Modifier.fillMaxWidth())
        Column { CoverageBar(x.c, legend = false); Muted(if (x.c.complete) "Fully recorded" else "Recorded ${Fmt.pct(1 - x.c.none)}" + (if (!x.c.startKnown) " since recording began" else "") + if (!x.c.endKnown && !current) ", until ${Fmt.clock(x.c.segments.lastOrNull()?.to ?: x.s.first_monitored)}" else "", Modifier.padding(top = 6.dp)) } } }

@Composable fun SessionsScreen(open: () -> Unit) {
    val app = LocalApp.current; val lane by app.lane.collectAsState(); val rev by lane.store.revision.collectAsState(); val state by app.monitorState.collectAsState(); var remove by remember { mutableStateOf<app.liverelay.db.Session?>(null) }
    val list by produceState<List<PastLive>?>(null, lane, rev / 200, state.phase, remove) { value = withContext(Dispatchers.IO) { lane.store.sessions().take(200).map { PastLive(it, lane.store) } } }
    remove?.let { s -> Ask("Delete this LIVE?", "Everything recorded for @${s.streamer_handle} on ${Fmt.date(s.live_started_at ?: s.first_monitored)} is removed from this device. This cannot be undone.", "Delete", true, { remove = null }) { if (app.viewing.value == s.id) app.viewing.value = null; lane.store.deleteSession(s.id) } }
    val items = list ?: return; val grid = rememberLazyGridState(); val phone = LocalHost.current.isPhone
    if (items.isEmpty()) return Empty("No LIVE recorded yet", "Every LIVE you monitor is kept here, on this device only.", icon = Icons.History)
    BoxWithConstraints(Modifier.fillMaxSize()) { val four = maxWidth >= 640.dp && !largeText
        val totalColumns = if (four) 4 else if (maxWidth < 340.dp || (largeText && maxWidth < 520.dp)) 1 else 2
        LazyVerticalGrid(GridCells.Adaptive(if (phone) 320.dp else 440.dp), Modifier.fillMaxSize(), grid, PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 20.dp + LocalNavSpace.current), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { val sum = listOf(Total(Icons.History, Hue.GREEN, "LIVEs", Fmt.n(items.size)), Total(Icons.PlayArrow, Hue.BLUE, "Recorded", long(items.sumOf { it.recorded })), Total(Icons.Coin, Hue.GOLD, "Coins", Fmt.n(items.sumOf { it.stats.giftCoins })), Total(Icons.Favorite, Hue.RED, "Likes", Fmt.n(items.sumOf { it.stats.likesRoomTotal ?: 0 })))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { sum.chunked(totalColumns).forEach { l -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { l.forEach { t -> Row(Modifier.weight(1f).glass(cardRadius).padding(if (four) 14.dp else 11.dp).semantics(true) {}, Arrangement.spacedBy(if (four) 13.dp else 10.dp), Alignment.CenterVertically) { HueTile(t.icon, t.hue, if (four) 46 else 36); Column(Modifier.weight(1f)) { Muted(t.label); Number(t.value, if (four) 25 else 19, Modifier.fillMaxWidth()) } } } } } } }
            items(items, key = { it.s.id }) { x -> val current = x.s.id == state.sessionId && state.phase.active; PastCard(x, current, { app.viewing.value = if (current) null else x.s.id; open() }) { remove = x.s } } }
        LocalBar.current(grid, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
}
private class Total(val icon: androidx.compose.ui.graphics.vector.ImageVector, val hue: Int, val label: String, val value: String)

@Composable fun AnalyticsScreen() {
    val app = LocalApp.current; val s by app.snapshot.collectAsState(); if (s.session == null) return if (!s.loaded) Unit else Empty("No LIVE right now", "Past LIVEs are in Sessions.", icon = Icons.ShowChart)
    val (step, gifts) = remember(s.giftTimes) { perMinute(s.giftTimes) }; val viewers = remember(s.viewers) { thin(s.viewers) }
    val a: @Composable (Modifier) -> Unit = { TimeChart("Viewers", viewers, s.coverage.gaps, false, "viewers", it, icon = Icons.Visibility, hue = Hue.SKY) }; val b: @Composable (Modifier) -> Unit = { TimeChart(if (step == 60_000L) "Gifts per minute" else "Gifts per ${step / 60_000} minutes", gifts, emptyList(), true, "gifts", it, step, Icons.CardGiftcard, Hue.PINK) }
    val most = s.giftTypes.maxOfOrNull { it.quantity?.toDouble() ?: 0.0 }?.coerceAtLeast(1.0) ?: 1.0; val covered: @Composable () -> Unit = { Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) { CoverageBar(s.coverage) } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 760.dp; val columns = ((maxWidth - edge * 2) / if (LocalHost.current.isPhone) 148.dp else 190.dp).toInt().coerceIn(if (largeText) 1 else 2, 6); val high = maxHeight
        Scrolling(gap = 13.dp, padding = PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 20.dp)) { covered()
            // What is left of the window under the charts shows one row of gifts, so that it is seen that there are more.
            if (wide) Row(Modifier.height((high - 270.dp).coerceIn(210.dp, 420.dp)), Arrangement.spacedBy(13.dp)) { a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.weight(1f).fillMaxHeight()) } else { a(Modifier.height(232.dp)); b(Modifier.height(232.dp)) }
            Head("Which gifts", Icons.CardGiftcard, Hue.PINK); if (s.giftTypes.isEmpty()) Muted("No gifts yet")
            s.giftTypes.take(columns * 8).chunked(columns).forEach { l -> Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) { l.forEach { t -> Column(Modifier.weight(1f).fillMaxHeight().glass(cardRadius).padding(14.dp).semantics(true) {}, Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { GiftPicture(t.gift_icon, 42, plain = Hue.ink(Hue.PINK)); Column(Modifier.weight(1f)) { Text(t.gift_name ?: "Gift ${t.gift_id}", style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); Muted("${Fmt.n(t.senders)} ${if (t.senders == 1L) "person" else "people"}") } }
                    Spacer(Modifier.weight(1f)); Text(Fmt.n(t.quantity?.toLong()), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), maxLines = 1); Meter(((t.quantity?.toDouble() ?: 0.0) / most).toFloat(), Hue.mark(Hue.PINK)) } }; repeat(columns - l.size) { Spacer(Modifier.weight(1f)) } } } } }
}

/** Newest first: someone at the top keeps seeing the newest line, someone who scrolled down keeps their place. Rankings use no keys, so rank 1 stays on top. */
@Composable internal fun feedState(newest: Long?): LazyListState { val s = rememberLazyListState(); val seen = remember { arrayOf(newest) }
    // Asked before the new lines are laid out: afterwards the list has already moved with the old line, by as many lines as came at once.
    SideEffect { if (seen[0] != newest) { seen[0] = newest; if (s.firstVisibleItemIndex == 0 && !s.isScrollInProgress) s.requestScrollToItem(0) } }
    return s }
