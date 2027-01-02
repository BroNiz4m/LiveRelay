package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.liverelay.core.app.*
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.store.*
import app.liverelay.db.Gifter
import app.liverelay.db.Viewer
import kotlinx.coroutines.*
import app.liverelay.core.monitor.Phase
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester

enum class PeopleView(val label: String) { ALL("All"), GIFTS("Gifts"), TAPS("Taps") }

private fun lives(n: Int) = if (n == 1) "1 LIVE" else "${Fmt.n(n)} LIVEs"
private fun taps(n: Long) = if (n == 1L) "1 tap" else "${Fmt.n(n)} taps"
private fun coins(n: Long) = if (n == 1L) "1 coin" else "${Fmt.n(n)} coins"
private fun gifts(n: Long) = if (n == 1L) "1 gift" else "${Fmt.n(n)} gifts"

/** Everybody who was ever seen, and the first ten of this LIVE. [views] with more than one get tabs. [gifters]: opened from the number of gifters of this LIVE. */
@Composable fun ViewersScreen(view: PeopleView, views: List<PeopleView>, gifters: Boolean = false, change: (PeopleView) -> Unit) = Column(Modifier.fillMaxSize()) {
    if (views.size > 1) Top({ m -> Segments(view, views.map { it to it.label }, m.widthIn(max = if (LocalHead.current == null) 560.dp else 240.dp), change) })
    when (view) { PeopleView.ALL -> Everybody(gifters); else -> TopTen(view == PeopleView.TAPS) }
}

private val WHO = mapOf(PeopleFilter.ALL to (Icons.Groups to Hue.BLUE), PeopleFilter.GIFTER to (Icons.CardGiftcard to Hue.PINK), PeopleFilter.SUPER_FAN to (Icons.StarFull to Hue.ORANGE), PeopleFilter.SUBSCRIBER to (Icons.Bell to Hue.SKY), PeopleFilter.FAN to (Icons.HeartFull to Hue.RED), PeopleFilter.MODERATOR to (Icons.Shield to Hue.SHIELD))
@Composable private fun Everybody(gifters: Boolean) {
    val app = LocalApp.current; val host = LocalHost.current; val snap by app.snapshot.collectAsState(); val lane by app.lane.collectAsState(); val scope = rememberCoroutineScope(); val side = edge
    var f by remember(gifters) { mutableStateOf(if (gifters) PersonFilter(sort = PersonSort.COINS, who = PeopleFilter.GIFTER) else PersonFilter()) }; var here by remember(gifters) { mutableStateOf(gifters) }; val id = if (here) snap.session?.id else null
    // Opened from the page of special guests, with the kind of people that was looked at there.
    val asked by peopleAsked.collectAsState(); LaunchedEffect(asked) { asked?.let { f = PersonFilter(who = it); here = false; peopleAsked.value = null } }
    var all by remember(lane, here, id) { mutableStateOf<List<Person>?>(null) }
    // Read again only when something was recorded since, and not with every event: during a busy LIVE this list moves all the time.
    LaunchedEffect(lane, here, id) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; all = if (here && id == null) emptyList() else withContext(Dispatchers.IO) { lane.store.people(id) } }; delay(4_000) } }
    val list = remember(all, f) { all.orEmpty().apply(f) }; val counts = remember(all) { PeopleFilter.entries.associateWith { w -> all.orEmpty().count(w.test).toLong() } }; val most = remember(all) { all.orEmpty().let { l -> Most(l.maxOfOrNull { it.coins } ?: 0, l.maxOfOrNull { it.taps } ?: 0, l.maxOfOrNull { it.lives } ?: 1) } }
    fun export() { scope.launch { val r = runCatching { host.saveFile("viewers-${java.time.LocalDate.now()}.csv", ("\uFEFF" + list.toCsv()).toByteArray()) }; r.getOrNull()?.let { app.notice.value = Notice("Saved ${Fmt.n(list.size)} viewers to $it") }; r.exceptionOrNull()?.let { app.notice.value = Notice("Not saved: ${it.message}", true) } } }
    val which: @Composable (Modifier) -> Unit = { m -> Segments(here, listOf(false to "All LIVEs", true to "This LIVE"), m.widthIn(max = 260.dp)) { here = it } }; val search: @Composable (Modifier) -> Unit = { SearchField(f.query, "Search a name", it) { q -> f = f.copy(query = q) } }; val csv: @Composable () -> Unit = { IconBtn(Icons.FileDownload, "Export CSV") { if (list.isNotEmpty()) export() } }
    val picks: @Composable (Modifier) -> Unit = { m -> Picks(f.who, PeopleFilter.entries.map { w -> val (i, h) = WHO.getValue(w); Pick(w, w.label, i, h, counts[w].takeIf { all != null }) }, m, side) { w -> f = f.copy(who = w) } }
    val none: @Composable () -> Unit = { if (all != null) { val nobody = all!!.isEmpty(); Empty(if (here && id == null) "No LIVE right now" else if (nobody) "Nobody yet" else "Nobody matches", if (here && id == null) "Choose All LIVEs to see everybody who was ever here." else if (nobody) "Everybody who does something in a recorded LIVE is listed here: joins, taps, comments, gifts." else "Change the search or the filter.", icon = if (nobody) Icons.Groups else Icons.Search) } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val room = maxWidth
        if (LocalHead.current != null) { Top({ which(it) }) { m -> search(m); csv() }; val chosen by app.personCard.collectAsState(); val beside = room >= 860.dp; val state = rememberLazyListState(); LaunchedEffect(f, here) { state.scrollToItem(0) }
            Column(Modifier.fillMaxSize()) { picks(Modifier.padding(top = 2.dp, bottom = 11.dp)); Row(Modifier.weight(1f).padding(start = side, end = side, bottom = 16.dp), Arrangement.spacedBy(13.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().glass(cardRadius).padding(top = 8.dp)) { val tableWidth = room - side * 2 - (if (!beside) 0.dp else if (room >= 1110.dp) 365.dp else 313.dp); val w = Wide(tableWidth < 710.dp); PeopleHead(f.sort, w, here) { f = f.copy(sort = it) }; Line(Modifier.padding(horizontal = 16.dp)); if (list.isEmpty()) none() else Listing(Modifier.fillMaxSize(), state, PaddingValues(top = 4.dp, bottom = 10.dp)) { items(list, key = { it.userId }) { PersonLine(it, w, most, it.userId == chosen, here) } } }
                if (beside) { DisposableEffect(Unit) { app.cardBeside.value = true; onDispose { app.cardBeside.value = false } }
                    // The first of the list, until somebody is chosen: so it is seen what a press on a name does.
                    val shown = chosen ?: list.firstOrNull()?.userId; Box(Modifier.width(if (room >= 1110.dp) 352.dp else 300.dp).fillMaxHeight().glass(cardRadius)) { if (shown != null) ViewerCard(shown, null, Modifier.fillMaxHeight(), true) } } } } }
        else { val tall = largeText; val sort: @Composable () -> Unit = { SortButton(f.sort, here) { f = f.copy(sort = it) } }
            // On a phone the filters scroll away with the list, otherwise little of it would be left to see.
            Listing(Modifier.fillMaxSize()) { item { Column(Modifier.padding(top = 4.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp)) { val row = Modifier.fillMaxWidth().padding(horizontal = side); if (tall) { search(row); Row(row, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { which(Modifier.weight(1f)) } ; Row(row, Arrangement.spacedBy(9.dp)) { sort(); csv() } } else { Row(row, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { search(Modifier.weight(1f)); sort(); csv() } }; picks(Modifier)
                        Row(row, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { if (!tall) which(Modifier.weight(1f)); Muted("${Fmt.n(list.size)} ${if (list.size == 1) "person" else "people"} · ${f.sort.label.lowercase()}", Modifier.weight(0.9f)) }; Box(Modifier.padding(horizontal = side)) { CardHint() } } }
                if (list.isEmpty()) item { none() } else items(list, key = { it.userId }) { PersonCardRow(it, f.sort, most, here) } } } }
}
/** Which people the page of viewers begins with, asked for on another page. */
internal val peopleAsked = kotlinx.coroutines.flow.MutableStateFlow<PeopleFilter?>(null)
private class Most(val coins: Long, val taps: Long, val lives: Int)
/** Which columns there is room for. */
private class Wide(val slim: Boolean) {
    val lives = if (slim) 64.dp else W_LIVES
    val bar = if (slim) 76.dp else W_BAR
    val seen = if (slim) 76.dp else W_SEEN
}

/** On a phone the order is chosen in a small menu. */
@Composable private fun SortButton(sort: PersonSort, here: Boolean, change: (PersonSort) -> Unit) { var open by remember { mutableStateOf(false) }
    Box { IconBtn(Icons.Sort, "Sort: ${sort.label}") { open = true }; Menu(open, { open = false }) { PersonSort.entries.filter { !here || it != PersonSort.LIVES || it == sort }.forEachIndexed { i, v -> if (i > 0) Line(Modifier.padding(horizontal = 14.dp)); DropdownMenuItem({ Text(v.label, fontWeight = if (v == sort) FontWeight.SemiBold else FontWeight.Normal) }, { open = false; change(v) }, trailingIcon = { if (v == sort) Icon(Icons.Check, "selected", Modifier.size(18.dp), tint = C.link) }) } } } }

private val W_LIVES = 112.dp
private val W_BAR = 96.dp
private val W_SEEN = 92.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Explanation(message: String, modifier: Modifier, body: @Composable () -> Unit) {
    val state = rememberTooltipState()
    val scope = rememberCoroutineScope()
    // Keep Row weight on the direct child, outside the tooltip's anchor.
    Box(modifier.semantics { contentDescription = message }) {
        TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(),
            { PlainTooltip { Text(message) } }, state) {
            if (LocalHost.current.isPhone) Box(Modifier.actionable(onClickLabel = "Show details") { scope.launch { state.show() } }) { body() } else body()
        }
    }
}

@Composable private fun PeopleHead(sort: PersonSort, w: Wide, here: Boolean, change: (PersonSort) -> Unit) =
    Row(Modifier.fillMaxWidth().background(C.soft).padding(horizontal = 16.dp).height(40.dp),
        Arrangement.spacedBy(if (w.slim) 7.dp else 16.dp), Alignment.CenterVertically) {
        @Composable fun name(s: PersonSort, label: String, m: Modifier) {
            val active = s == sort
            val amount = s == PersonSort.COINS || s == PersonSort.TAPS
            Row(m.clip(RoundedCornerShape(9.dp)).background(if (active) Hue.back(Hue.BLUE) else Color.Transparent)
                .actionable(onClickLabel = "Sort by $label") { change(s) }.padding(vertical = 6.dp),
                horizontalArrangement = if (amount) Arrangement.End else if (s == PersonSort.LIVES) Arrangement.Center else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically) {
                if (amount) {
                    Icon(if (s == PersonSort.COINS) Icons.Coin else Icons.Touch, null, Modifier.size(15.dp),
                        tint = if (s == PersonSort.COINS) C.coins else Hue.ink(Hue.PINK))
                    Spacer(Modifier.width(5.dp))
                }
                Text(label, color = if (active) C.link else C.muted,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                if (active) Text(if (s == PersonSort.NAME) " ↑" else " ↓", color = C.link, style = MaterialTheme.typography.labelMedium)
            }
        }
        name(PersonSort.NAME, "Name", Modifier.weight(1f))
        if (!here) name(PersonSort.LIVES, if (w.slim) "LIVEs" else "LIVEs attended", Modifier.width(w.lives))
        name(PersonSort.COINS, "Coins", Modifier.width(w.bar))
        name(PersonSort.TAPS, "Taps", Modifier.width(w.bar))
        name(PersonSort.LATEST, "Last seen", Modifier.width(w.seen))
        Spacer(Modifier.width(15.dp))
    }

private fun comparison(n: Long, top: Long, label: String): String {
    if (top <= 0L) return "No $label recorded in this view"
    val percent = 100.0 * n / top
    val share = when {
        n == 0L -> "0%"
        n == top -> "100%"
        percent < 0.001 -> "<0.001%"
        percent >= 99.995 -> ">99.99%"
        else -> String.format(java.util.Locale.ROOT, if (percent < 0.1) "%.3f%%" else "%.2f%%", percent)
    }
    return Fmt.n(n) + " " + label + " · " + share + " of the highest value (" + Fmt.n(top) + ")"
}

@Composable private fun Amount(n: Long, most: Long, hue: Int, m: Modifier) {
    val fraction = if (most <= 0L) 0f else (n.toDouble() / most).toFloat().coerceIn(0f, 1f)
    val progress by androidx.compose.animation.core.animateFloatAsState(fraction, androidx.compose.animation.core.tween(280))
    val bar = if (hue == Hue.GOLD) Color(0xFFE7A422) else Color(0xFFEA568A)
    val tip = remember(n, most, hue) { comparison(n, most, if (hue == Hue.GOLD) "coins" else "taps") }
    Explanation(tip, m) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.End) {
            val phone = LocalHost.current.isPhone
            val amount = Fmt.n(n)
            val label: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (hue == Hue.GOLD) Icons.Coin else Icons.Touch, null, Modifier.size(14.dp), tint = Hue.ink(hue))
                    Muted(if (hue == Hue.GOLD) "Coins" else "Taps")
                    Icon(Icons.Info, null, Modifier.size(12.dp), tint = C.muted)
                }
            }
            val value: @Composable () -> Unit = {
                Text(amount, color = if (n == 0L) C.muted else C.text, style = MaterialTheme.typography.labelLarge)
            }
            if (phone) BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                if (maxWidth >= ((86 + amount.length * 9) * scale.coerceAtLeast(1f)).dp)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { label(); value() }
                else Column { label(); value() }
            } else value()
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)) {
                drawRect(C.track)
                val width = size.width * progress
                if (width > 0f) drawRoundRect(bar, size = androidx.compose.ui.geometry.Size(width, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(minOf(size.height, width) / 2))
            }
        }
    }
}

@Composable private fun Attendance(n: Int, w: Wide) {
    Explanation("Seen in " + lives(n) + " across recorded sessions", Modifier.width(w.lives)) {
        Box(Modifier.fillMaxWidth(), Alignment.Center) {
            Text(Fmt.n(n), Modifier.clip(CircleShape).background(Hue.back(Hue.BLUE))
                .padding(horizontal = 12.dp, vertical = 4.dp), color = C.link, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable private fun SeenAt(p: Person, now: Boolean, width: androidx.compose.ui.unit.Dp = W_SEEN) {
    val dt = java.time.Instant.ofEpochMilli(p.lastAt).atZone(java.time.ZoneId.systemDefault())
    val days = java.time.temporal.ChronoUnit.DAYS.between(dt.toLocalDate(), java.time.LocalDate.now())
    val recent = isHere(p, now)
    val whenSeen = when (days) {
        0L -> "Today"
        1L -> "Yesterday"
        in 2L..6L -> "$days days ago"
        else -> Fmt.day(p.lastAt)
    }
    val time = dt.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", java.util.Locale.ENGLISH))
    val phone = LocalHost.current.isPhone
    Explanation(time + if (recent) " · Activity in the last 5 minutes" else "",
        if (phone) Modifier.widthIn(max = 116.dp) else Modifier.width(width)) {
        if (recent) Row(verticalAlignment = Alignment.CenterVertically) {
            Lamp(C.good, 8)
            Text("Active", color = C.good, style = MaterialTheme.typography.labelMedium)
        } else Column(horizontalAlignment = if (phone) Alignment.End else Alignment.Start) {
            Muted(whenSeen)
            if (days in 0L..1L) Text(Fmt.clock(p.lastAt), color = C.text, style = MaterialTheme.typography.labelMedium)
        }
    }
}
private fun isHere(p: Person, now: Boolean) = now && System.currentTimeMillis() - p.lastAt < 5 * 60_000
@Composable private fun PersonLine(p: Person, w: Wide, most: Most, on: Boolean, here: Boolean) { val app = LocalApp.current; val shape = RoundedCornerShape(13.dp); val now = app.monitorState.collectAsState().value.phase == Phase.CONNECTED
    val interaction = remember { MutableInteractionSource() }
    val over by interaction.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).hoverable(interaction).clip(shape)
        .background(if (on) C.selected.copy(alpha = 0.75f) else if (over) Hue.back(Hue.BLUE) else Color.Transparent)
        .drawBehind { drawLine(C.line.copy(alpha = 0.52f), androidx.compose.ui.geometry.Offset(10.dp.toPx(), size.height), androidx.compose.ui.geometry.Offset(size.width - 10.dp.toPx(), size.height), 1.dp.toPx()) }.actionable(onClickLabel = "Open the card") { app.showPerson(p.userId) }.padding(horizontal = 10.dp).heightIn(min = 52.dp), Arrangement.spacedBy(if (w.slim) 7.dp else 16.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(vertical = 6.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) { UiAvatar(p.displayName, p.avatar, 38); Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(p.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); PersonTags(p.badges) } }
        if (!here) Attendance(p.lives, w); Amount(p.coins, most.coins, Hue.GOLD, Modifier.width(w.bar)); Amount(p.taps, most.taps, Hue.PINK, Modifier.width(w.bar))
        SeenAt(p, now, w.seen)
        DetailsArrow(true)
    }
}
@Composable private fun PersonCardRow(p: Person, sort: PersonSort, most: Most, here: Boolean) {
    val app = LocalApp.current
    val connected = app.monitorState.collectAsState().value.phase == Phase.CONNECTED
    Column(Modifier.padding(vertical = 5.dp).listSurface()
        .actionable(onClickLabel = "Open viewer details") { app.showPerson(p.userId) }
        .padding(horizontal = 13.dp, vertical = 13.dp), Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UiAvatar(p.displayName, p.avatar, 42)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Text(p.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(if (here) "Since " + Fmt.clock(p.firstAt) else lives(p.lives))
            }
            SeenAt(p, connected)
            DetailsArrow(true)
        }
        if (p.badges != Badges()) PersonTags(p.badges)
        if (sort == PersonSort.GIFTS) Muted(gifts(p.gifts))
        if (largeText) {
            Amount(p.coins, most.coins, Hue.GOLD, Modifier.fillMaxWidth())
            Amount(p.taps, most.taps, Hue.PINK, Modifier.fillMaxWidth())
        } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Amount(p.coins, most.coins, Hue.GOLD, Modifier.weight(1f))
            Amount(p.taps, most.taps, Hue.PINK, Modifier.weight(1f))
        }
    }
}

/** The first ten of this LIVE: three on their steps, the others behind them. */
@Composable private fun TopTen(tapping: Boolean) { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val side = edge
    class One(val id: String, val name: String, val avatar: String?, val n: Long, val badges: Badges, val more: String, val recovered: Boolean)
    val all = remember(snap.tappers, snap.gifters, tapping) { if (tapping) snap.tappers.map { One(it.user_id, it.displayName, it.avatar_url, it.taps, Badges.decode(it.badges), "", false) } else snap.gifters.take(10).map { One(it.user_id, it.displayName, it.avatar_url, it.total_coins, it.badgeSet, gifts(it.gift_count) + if (it.unknown_value_tx > 0) ", ${it.unknown_value_tx} without a known price" else "", it.has_peer_data != 0L) } }
    if (all.isEmpty()) return Listing(Modifier.fillMaxSize()) { if (tapping) item { Box(Modifier.padding(horizontal = side)) { LikeGoalCard() } }; if (snap.loaded) item { Empty(if (snap.session == null) "No LIVE right now" else if (tapping) "No taps yet" else "No gifts yet", if (snap.session == null) "The first ten of a LIVE appear here while it is on." else if (tapping) "Whoever taps the most is first here." else "Whoever gives the most is first here.", icon = if (tapping) Icons.Favorite else Icons.CardGiftcard) } }
    val unit = if (tapping) "taps" else "coins"; val hue = if (tapping) Hue.PINK else Hue.GOLD; val top = all.first().n.coerceAtLeast(1); val first = all.take(3).map { w -> Winner(w.id, w.name, w.avatar, w.n, unit) { if (w.more.isNotEmpty()) Muted(w.more) } }; val rest: LazyListScope.(androidx.compose.ui.unit.Dp) -> Unit = { s -> itemsIndexed(all.drop(3)) { i, w ->
        val mobile = LocalHost.current.isPhone
        Box(if (mobile) Modifier.listSurface(i == 0, i == all.size - 4) else Modifier) {
            RankRow(i + 4, w.id, w.name, w.avatar, w.n, w.n.toFloat() / top, hue, if (mobile) 12.dp else s, w.badges, w.recovered)
        }
    } }
    BoxWithConstraints(Modifier.fillMaxSize()) { if (maxWidth >= 720.dp && maxHeight >= 330.dp) Column(Modifier.fillMaxSize().padding(start = side, end = side, bottom = 16.dp), Arrangement.spacedBy(13.dp)) { if (tapping) LikeGoalCard()
            Row(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { BoxWithConstraints(Modifier.weight(1.25f).fillMaxHeight()) { Podium(first, (maxHeight - 56.dp).coerceIn(210.dp, 520.dp), Modifier.align(Alignment.BottomCenter)) }
                Box(Modifier.weight(1f).fillMaxHeight().glass(cardRadius)) { if (all.size > 3) Listing(Modifier.fillMaxSize(), padding = PaddingValues(vertical = 10.dp)) { rest(16.dp) } else Muted("Places 4 to 10 are still free.", Modifier.align(Alignment.Center)) } } }
        else Listing(Modifier.fillMaxSize()) { item { Column(Modifier.padding(start = side, end = side, bottom = 10.dp).widthIn(max = 620.dp), Arrangement.spacedBy(11.dp)) { if (tapping) LikeGoalCard(); CardHint(); Podium(first, 158.dp, small = true) } }; rest(side) } } }

/** One number that both devices share. The bar on the streamer's screen comes by itself. */
@Composable private fun LikeGoalCard() { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val goals by app.likeGoals.collectAsState(); val closed by app.listsClosed.collectAsState(); val peers by app.peers.peers.collectAsState()
    val own = snap.mode == Mode.PRODUCTION; val room = snap.session?.room_id?.takeIf { snap.recording && own }; val likes = if (snap.recording) snap.stats?.likesRoomTotal ?: 0 else 0; val goal = remember(goals, room, likes) { app.likeGoal(room, likes) }
    var text by remember { mutableStateOf<String?>(null) }; var wrong by remember { mutableStateOf<String?>(null) }; val typed = text?.let { it.toLongOrNull() ?: 0 }
    fun set() { if (typed == null) return; wrong = app.setLikeGoal(typed, room, if (own) likes else 0); if (wrong == null) text = null }
    if (text != null) Sheet("Like goal", { text = null; wrong = null }, { Btn("Set", ::set, primary = true, enabled = typed != goal) }) { Column(verticalArrangement = Arrangement.spacedBy(11.dp)) { val focus = remember { androidx.compose.ui.focus.FocusRequester() }; CursorAt(focus)
        Field(text.orEmpty(), { t -> text = t.filter { it in '0'..'9' }.take(10); wrong = null }, Modifier.fillMaxWidth().focusRequester(focus), label = "Likes", hint = "Off", wrong = wrong != null, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { set() }))
        wrong?.let { Text(it, color = C.error, style = MaterialTheme.typography.bodySmall) }; Muted("When it is reached the next one begins by itself. Empty: off." + if (peers.isNotEmpty()) " The same on both devices." else "") } }
    Row(Modifier.fillMaxWidth().glass(cardRadius).padding(start = 13.dp, end = 11.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) { HueTile(Icons.Target, Hue.RED, 42)
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("Like goal", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleSmall); Text(if (goal <= 0) "Off" else if (snap.recording) "${Fmt.n(likes)} / ${Fmt.n(goal)}" else Fmt.n(goal), color = if (goal > 0) C.text else C.muted, style = MaterialTheme.typography.titleSmall) }; Meter(if (goal > 0) likes.toFloat() / goal else 0f, Hue.mark(Hue.RED), high = 9.dp) }
        if (!closed) Btn(if (goal > 0) "Change" else "Set", { text = if (goal > 0) "$goal" else "" }) } }

/** Said once, until the first card is open or the cross is pressed. */
@Composable private fun CardHint() { val app = LocalApp.current; val s by app.settings.collectAsState(); if (s.cardHintOff) return
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(C.infoBg).padding(start = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Icon(Icons.Touch, null, Modifier.size(20.dp), tint = C.link); Text("${if (LocalHost.current.isPhone) "Tap" else "Click"} a name to see their card", Modifier.weight(1f).padding(vertical = 10.dp), color = C.link, style = MaterialTheme.typography.labelLarge)
        IconButton({ app.saveSettings { it.copy(cardHintOff = true) } }) { Icon(Icons.Close, "Close", Modifier.size(16.dp), tint = C.link) } } }

// -------------------------------------------------------------------- the card

/** The card of one person, above any page: from below on a phone, in the middle on a computer. Drawn once, at the end of the app. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun ViewerCardHost() { val app = LocalApp.current; val beside by app.cardBeside.collectAsState(); val id = app.personCard.collectAsState().value ?: return; val close = { app.personCard.value = null }; if (beside) return
    if (LocalHost.current.isPhone) BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight * (if (maxHeight < 560.dp || LocalDensity.current.fontScale > 1.2f) .86f else .72f)
        ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true), containerColor = C.raised.copy(alpha = .96f), contentColor = C.text, tonalElevation = 0.dp, dragHandle = { Box(Modifier.padding(top = 11.dp, bottom = 6.dp).size(38.dp, 4.dp).background(C.field, CircleShape)) }) { ViewerCard(id, close, Modifier.height(height).glass(cardRadius)) } }
    else Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.width(480.dp).heightIn(max = 640.dp).padding(vertical = 12.dp), color = C.raised.copy(alpha = .96f), contentColor = C.text, shape = MaterialTheme.shapes.extraLarge) { ViewerCard(id, close, Modifier.glass(cardRadius)) } }
}

/** Everything recorded about one person, over all LIVEs. [slim]: it stands beside the list. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun ViewerCard(id: String, close: (() -> Unit)?, modifier: Modifier = Modifier, slim: Boolean = false) { val app = LocalApp.current; val lane by app.lane.collectAsState(); val snap by app.snapshot.collectAsState(); val side = if (slim || LocalHost.current.isPhone) 14.dp else 22.dp
    val card by produceState<Pair<Boolean, PersonCard?>>(false to null, id, lane) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; value = true to withContext(Dispatchers.IO) { lane.store.person(id) } }; delay(2_000) } }
    val c = card.second?.takeIf { it.person.userId == id } ?: return Box(modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { if (card.first && card.second == null) Empty("Nothing recorded", "This person is in no recorded LIVE any more.", icon = Icons.Groups) }
    val p = c.person; val several = c.visits.map { it.session.streamer_handle }.distinct().size > 1; val now = snap.session?.id.takeIf { snap.recording }
    var tab by remember(id) { mutableStateOf(0) }
    var byValue by remember(id) { mutableStateOf(false) }
    val sortedGifts = remember(c.gifts, byValue) { if (byValue) c.gifts.sortedByDescending { it.value ?: -1L } else c.gifts }
    Column(modifier.fillMaxWidth().padding(horizontal = side)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxHeight < 360.dp
            val narrow = largeText || maxWidth < 300.dp
            Column(Modifier.fillMaxWidth().padding(vertical = if (compact) 4.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UiAvatar(p.displayName, p.avatar, if (compact) 36 else 50)
                    Column(Modifier.weight(1f)) {
                        Text(p.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!compact) p.handle?.takeIf { p.nickname != null }?.let {
                            Text("@$it", color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (close != null) IconButton(close) { Icon(Icons.Close, "Close", Modifier.size(20.dp)) }
                }
                Segments(tab, listOf(0 to if (narrow) "Info" else "Overview", 1 to "Gifts", 2 to "LIVEs")) { tab = it }
            }
        }
        key(id, tab) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { PersonTags(p.badges) }
        if (tab == 0) item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("LIVEs", Fmt.n(p.lives), Modifier.weight(1f), Icons.History, Hue.BLUE, 22); Stat("Coins", Fmt.n(p.coins), Modifier.weight(1f), Icons.Coin, Hue.GOLD, 22) }; Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("Taps", Fmt.n(p.taps), Modifier.weight(1f), Icons.Touch, Hue.PINK, 22); Stat("Gifts", Fmt.n(p.gifts), Modifier.weight(1f), Icons.CardGiftcard, Hue.PINK, 22) } }
            p.handle?.let { h -> val guests by app.guests.collectAsState(); if (guests.any { it.handle == h.lowercase() }) Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { ArrivalMark(AlertKind.GUEST, 28); Text("Special guest", style = MaterialTheme.typography.titleSmall) } else if (!app.listsClosed.collectAsState().value && snap.mode == Mode.PRODUCTION) Btn("Make a special guest", { app.addGuest(h) }, Modifier.padding(top = 12.dp).fillMaxWidth(), icon = Icons.Confetti) } }
        if (tab == 0 && sortedGifts.isNotEmpty()) item {
            Head("Gifts") { TextBtn("View all", { tab = 1 }, more = true) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sortedGifts.take(4).forEach { g ->
                    Column(Modifier.weight(1f).background(C.soft, RoundedCornerShape(12.dp)).padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        GiftPicture(g.icon, 28, plain = Hue.ink(Hue.PINK))
                        Text("×" + Fmt.n(g.count), style = MaterialTheme.typography.labelMedium, color = C.coins)
                    }
                }
            }
        }
        if (tab == 0 && lane === app.production) item { ViewerDonations(id) }
        if (tab == 1) {
            item {
                Muted(gifts(p.gifts) + " · " + sortedGifts.size + " types · " + Fmt.n(p.coins) + " coins", Modifier.padding(vertical = 10.dp))
                if (sortedGifts.isNotEmpty()) Segments(byValue, listOf(false to if (largeText) "Count" else "Most sent", true to if (largeText) "Value" else "Highest value")) { byValue = it }
                if (sortedGifts.any { it.coins == null }) Muted("Unknown prices are excluded from the coin total.", Modifier.padding(top = 8.dp))
            }
            items(sortedGifts) { g ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(C.soft, RoundedCornerShape(14.dp)).padding(10.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    GiftPicture(g.icon, 36, plain = Hue.ink(Hue.PINK))
                    Column(Modifier.weight(1f)) {
                        Text(g.name, style = MaterialTheme.typography.titleSmall)
                        Muted("×" + Fmt.n(g.count))
                    }
                    g.value?.let { Small(Icons.Coin, Hue.GOLD, it) } ?: Muted("—")
                }
            }
        } else {
        item {
            Head(if (tab == 0) "Recent LIVEs" else lives(p.lives)) {
                if (tab == 0 && c.visits.size > 2) TextBtn("View all", { tab = 2 }, more = true)
            }
        }
        items(if (tab == 0) c.visits.take(2) else c.visits, key = { it.session.id }) { v ->
            val on = v.session.id == now && System.currentTimeMillis() - v.to < 60_000
            val until = if (on) "now" else Fmt.clock(v.to)
            FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .background(C.soft, RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                maxItemsInEachRow = if (largeText) 1 else 2) {
                Column {
                    Text(Fmt.day(v.from), style = MaterialTheme.typography.labelLarge)
                    Text(Fmt.clock(v.from) + " – " + until, color = C.muted, style = MaterialTheme.typography.bodySmall)
                    if (several) Muted("@" + v.session.streamer_handle)
                }
                if (v.coins > 0 || v.taps > 0) {
                    FlowRow(Modifier.padding(start = if (largeText) 0.dp else 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (v.coins > 0) Small(Icons.Coin, Hue.GOLD, v.coins)
                        if (v.taps > 0) Small(Icons.Touch, Hue.PINK, v.taps)
                    }
                }
            }
        }
        }
        }
        }
    }
}
@Composable private fun Small(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Int, n: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Icon(icon, null, Modifier.size(13.dp), tint = Hue.ink(hue)); Text(Fmt.n(n), style = MaterialTheme.typography.labelMedium) }
