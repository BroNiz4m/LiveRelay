package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
                Column(Modifier.weight(1f).fillMaxHeight().glass(cardRadius).padding(top = 8.dp)) { val w = Wide(room >= 1060.dp || !beside || chosen == null, room < 860.dp); PeopleHead(f.sort, w, here) { f = f.copy(sort = it) }; Line(Modifier.padding(horizontal = 16.dp)); if (list.isEmpty()) none() else Listing(Modifier.fillMaxSize(), state, PaddingValues(top = 4.dp, bottom = 10.dp)) { items(list, key = { it.userId }) { PersonLine(it, w, most, it.userId == chosen, here) } } }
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
private class Wide(val seen: Boolean, val slim: Boolean)

/** On a phone the order is chosen in a small menu. */
@Composable private fun SortButton(sort: PersonSort, here: Boolean, change: (PersonSort) -> Unit) { var open by remember { mutableStateOf(false) }
    Box { IconBtn(Icons.Sort, "Sort: ${sort.label}") { open = true }; Menu(open, { open = false }) { PersonSort.entries.filter { !here || it != PersonSort.LIVES || it == sort }.forEachIndexed { i, v -> if (i > 0) Line(Modifier.padding(horizontal = 14.dp)); DropdownMenuItem({ Text(v.label, fontWeight = if (v == sort) FontWeight.SemiBold else FontWeight.Normal) }, { open = false; change(v) }, trailingIcon = { if (v == sort) Icon(Icons.Check, "selected", Modifier.size(18.dp), tint = C.link) }) } } } }

private val W_LIVES = 66.dp; private val W_BAR = 106.dp; private val W_SEEN = 78.dp
@Composable private fun PeopleHead(sort: PersonSort, w: Wide, here: Boolean, change: (PersonSort) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(30.dp), Arrangement.spacedBy(if (w.slim) 10.dp else 16.dp), Alignment.CenterVertically) {
    @Composable fun name(s: PersonSort, l: String, m: Modifier) = Row(m.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Sort by $l") { change(s) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(l, color = if (sort == s) C.link else C.muted, style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (sort == s) FontWeight.Bold else FontWeight.Medium), maxLines = 1); if (sort == s) Text(" ↓", color = C.link, style = MaterialTheme.typography.labelMedium) }
    name(PersonSort.NAME, "Name", Modifier.weight(1f)); if (!here) name(PersonSort.LIVES, "LIVEs", Modifier.width(W_LIVES)); name(PersonSort.COINS, "Coins", Modifier.width(W_BAR)); name(PersonSort.TAPS, "Taps", Modifier.width(W_BAR)); if (w.seen) name(PersonSort.LATEST, "Last seen", Modifier.width(W_SEEN)) }
@Composable private fun Amount(n: Long, most: Long, hue: Int, m: Modifier) = Column(m, Arrangement.spacedBy(5.dp)) { Text(if (n == 0L) "–" else Fmt.n(n), color = if (n == 0L) C.muted else C.text, style = MaterialTheme.typography.labelLarge, maxLines = 1); Meter(if (most == 0L) 0f else n.toFloat() / most, Hue.mark(hue), high = 5.dp) }
/** How many of the LIVEs somebody came to. */
@Composable private fun Dots(n: Int, of: Int, m: Modifier) = Row(m.semantics { contentDescription = lives(n) }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { if (of <= 5) repeat(of) { Box(Modifier.size(9.dp).background(if (it < n) Hue.mark(Hue.BLUE) else C.track, CircleShape)) } else { Text(Fmt.n(n), style = MaterialTheme.typography.labelLarge); Meter(n.toFloat() / of, Hue.mark(Hue.BLUE), high = 5.dp) } }
private fun isHere(p: Person, now: Boolean) = now && System.currentTimeMillis() - p.lastAt < 5 * 60_000
@Composable private fun PersonLine(p: Person, w: Wide, most: Most, on: Boolean, here: Boolean) { val app = LocalApp.current; val shape = RoundedCornerShape(13.dp); val now = app.monitorState.collectAsState().value.phase == Phase.CONNECTED
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(shape).background(if (on) C.selected.copy(alpha = 0.75f) else Color.Transparent).clickable(onClickLabel = "Open the card") { app.showPerson(p.userId) }.padding(horizontal = 10.dp).heightIn(min = 52.dp), Arrangement.spacedBy(if (w.slim) 10.dp else 16.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(vertical = 6.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) { Avatar(p.displayName, p.avatar, 38); Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(p.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); PersonTags(p.badges) } }
        if (!here) Dots(p.lives, most.lives, Modifier.width(W_LIVES)); Amount(p.coins, most.coins, Hue.GOLD, Modifier.width(W_BAR)); Amount(p.taps, most.taps, Hue.PINK, Modifier.width(W_BAR))
        if (w.seen) Row(Modifier.width(W_SEEN), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { if (isHere(p, now)) { Lamp(C.good, 8); Text("Here", color = C.good, style = MaterialTheme.typography.labelLarge) } else Text(if (here) Fmt.clock(p.lastAt) else Fmt.day(p.lastAt), color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1) } } }
/** The same on a phone: the bar shows what the list is sorted by. */
@Composable private fun PersonCardRow(p: Person, sort: PersonSort, most: Most, here: Boolean) { val app = LocalApp.current; val now = app.monitorState.collectAsState().value.phase == Phase.CONNECTED; val byTaps = sort == PersonSort.TAPS || p.coins == 0L && sort != PersonSort.COINS; val n = if (byTaps) p.taps else p.coins; val top = if (byTaps) most.taps else most.coins
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open the card") { app.showPerson(p.userId) }.padding(horizontal = edge, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box { Avatar(p.displayName, p.avatar, 44); if (isHere(p, now)) Box(Modifier.align(Alignment.BottomEnd).size(14.dp).background(C.surface, CircleShape), Alignment.Center) { Box(Modifier.size(10.dp).background(Color(0xFF1FB57E), CircleShape).semantics { contentDescription = "Here now" }) } }
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(p.displayName, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Icon(if (byTaps) Icons.Touch else Icons.Coin, if (byTaps) "Taps" else "Coins", Modifier.size(14.dp), tint = Hue.ink(if (byTaps) Hue.PINK else Hue.GOLD)); Text(if (sort == PersonSort.GIFTS) gifts(p.gifts) else Fmt.n(n), color = if (byTaps) C.text else C.coins, style = MaterialTheme.typography.titleSmall) }
            Meter(if (top == 0L) 0f else n.toFloat() / top, Hue.mark(if (byTaps) Hue.PINK else Hue.GOLD), high = 5.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Muted(if (here) "since ${Fmt.clock(p.firstAt)}" else if (sort == PersonSort.LATEST) Fmt.day(p.lastAt) else lives(p.lives)); PersonTags(p.badges, Modifier.weight(1f)) } } } }

/** The first ten of this LIVE: three on their steps, the others behind them. */
@Composable private fun TopTen(tapping: Boolean) { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val side = edge
    class One(val id: String, val name: String, val avatar: String?, val n: Long, val badges: Badges, val more: String, val recovered: Boolean)
    val all = remember(snap.tappers, snap.gifters, tapping) { if (tapping) snap.tappers.map { One(it.user_id, it.displayName, it.avatar_url, it.taps, Badges.decode(it.badges), "", false) } else snap.gifters.take(10).map { One(it.user_id, it.displayName, it.avatar_url, it.total_coins, it.badgeSet, gifts(it.gift_count) + if (it.unknown_value_tx > 0) ", ${it.unknown_value_tx} without a known price" else "", it.has_peer_data != 0L) } }
    if (all.isEmpty()) return Listing(Modifier.fillMaxSize()) { if (tapping) item { Box(Modifier.padding(horizontal = side)) { LikeGoalCard() } }; if (snap.loaded) item { Empty(if (snap.session == null) "No LIVE right now" else if (tapping) "No taps yet" else "No gifts yet", if (snap.session == null) "The first ten of a LIVE appear here while it is on." else if (tapping) "Whoever taps the most is first here." else "Whoever gives the most is first here.", icon = if (tapping) Icons.Favorite else Icons.CardGiftcard) } }
    val unit = if (tapping) "taps" else "coins"; val hue = if (tapping) Hue.PINK else Hue.GOLD; val top = all.first().n.coerceAtLeast(1); val first = all.take(3).map { w -> Winner(w.id, w.name, w.avatar, w.n, unit) { if (w.more.isNotEmpty()) Muted(w.more) } }; val rest: LazyListScope.(androidx.compose.ui.unit.Dp) -> Unit = { s -> itemsIndexed(all.drop(3)) { i, w -> RankRow(i + 4, w.id, w.name, w.avatar, w.n, w.n.toFloat() / top, hue, s, w.badges, w.recovered) } }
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
    if (LocalHost.current.isPhone) ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true), containerColor = C.raised, contentColor = C.text, tonalElevation = 0.dp, dragHandle = { Box(Modifier.padding(top = 11.dp, bottom = 6.dp).size(38.dp, 4.dp).background(C.field, CircleShape)) }) { ViewerCard(id, null) }
    else Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.width(480.dp).heightIn(max = 640.dp).padding(vertical = 12.dp), color = C.raised, contentColor = C.text, shape = MaterialTheme.shapes.extraLarge) { ViewerCard(id, close) } }
}

/** Everything recorded about one person, over all LIVEs. [slim]: it stands beside the list. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun ViewerCard(id: String, close: (() -> Unit)?, modifier: Modifier = Modifier, slim: Boolean = false) { val app = LocalApp.current; val lane by app.lane.collectAsState(); val snap by app.snapshot.collectAsState(); val side = if (slim) 15.dp else if (close == null) 18.dp else 22.dp
    val card by produceState<Pair<Boolean, PersonCard?>>(false to null, id, lane) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; value = true to withContext(Dispatchers.IO) { lane.store.person(id) } }; delay(2_000) } }
    val c = card.second?.takeIf { it.person.userId == id } ?: return Box(modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { if (card.first && card.second == null) Empty("Nothing recorded", "This person is in no recorded LIVE any more.", icon = Icons.Groups) }
    val p = c.person; val several = c.visits.map { it.session.streamer_handle }.distinct().size > 1; val now = snap.session?.id.takeIf { snap.recording }
    Box(modifier.fillMaxWidth()) { LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = side, end = side, top = if (close == null && !slim) 6.dp else 20.dp, bottom = 24.dp)) {
        item { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) { Avatar(p.displayName, p.avatar, 84); Text(p.displayName, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center); p.handle?.takeIf { p.nickname != null }?.let { Muted("@$it") }; PersonTags(p.badges, Modifier.padding(top = 2.dp)) }
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("LIVEs", Fmt.n(p.lives), Modifier.weight(1f), Icons.History, Hue.BLUE, 22); Stat("Coins", Fmt.n(p.coins), Modifier.weight(1f), Icons.Coin, Hue.GOLD, 22) }; Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("Taps", Fmt.n(p.taps), Modifier.weight(1f), Icons.Touch, Hue.PINK, 22); Stat("Gifts", Fmt.n(p.gifts), Modifier.weight(1f), Icons.CardGiftcard, Hue.PINK, 22) } }
            p.handle?.let { h -> val guests by app.guests.collectAsState(); if (guests.any { it.handle == h.lowercase() }) Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { ArrivalMark(AlertKind.GUEST, 28); Text("Special guest", style = MaterialTheme.typography.titleSmall) } else if (!app.listsClosed.collectAsState().value && snap.mode == Mode.PRODUCTION) Btn("Make a special guest", { app.addGuest(h) }, Modifier.padding(top = 12.dp).fillMaxWidth(), icon = Icons.Confetti) } }
        if (c.gifts.isNotEmpty()) item { Text("All gifts", Modifier.padding(top = 16.dp, bottom = 9.dp), style = MaterialTheme.typography.titleSmall); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { c.gifts.forEach { g -> val shape = RoundedCornerShape(12.dp); Row(Modifier.background(C.soft, shape).padding(start = 8.dp, end = 11.dp, top = 5.dp, bottom = 5.dp).semantics(true) { contentDescription = "${g.count} times ${g.name}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { GiftPicture(g.icon, 28, plain = Hue.ink(Hue.PINK))
                    if (g.icon == null) Text(g.name, style = MaterialTheme.typography.bodySmall); Text("×${Fmt.n(g.count)}", color = C.coins, style = MaterialTheme.typography.labelLarge) } } }; if (c.gifts.any { it.coins == null }) Muted("Some of these have no known price, so they are not in the coins.", Modifier.padding(top = 8.dp)) }
        item { Text("LIVEs", Modifier.padding(top = 16.dp, bottom = 5.dp), style = MaterialTheme.typography.titleSmall) }
        items(c.visits, key = { it.session.id }) { v -> val on = v.session.id == now && System.currentTimeMillis() - v.to < 60_000; Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(C.soft, RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(Fmt.day(v.from), style = MaterialTheme.typography.labelLarge); Text("${Fmt.clock(v.from)} – ${if (on) "now" else Fmt.clock(v.to)}", color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); if (several) Muted("@${v.session.streamer_handle}") }
            if (v.coins > 0) Small(Icons.Coin, Hue.GOLD, v.coins); if (v.taps > 0) Small(Icons.Touch, Hue.PINK, v.taps) } }
    }; if (close != null) IconButton(close, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Icons.Close, "Close", Modifier.size(20.dp), tint = C.muted) } }
}
@Composable private fun Small(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Int, n: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Icon(icon, null, Modifier.size(13.dp), tint = Hue.ink(hue)); Text(Fmt.n(n), style = MaterialTheme.typography.labelMedium) }
