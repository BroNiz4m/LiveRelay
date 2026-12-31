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

enum class PeopleView(val label: String) { ALL("All"), GIFTS("Gifts"), TAPS("Taps") }

private fun lives(n: Int) = if (n == 1) "1 LIVE" else "${Fmt.n(n)} LIVEs"
private fun taps(n: Long) = if (n == 1L) "1 tap" else "${Fmt.n(n)} taps"
private fun coins(n: Long) = if (n == 1L) "1 coin" else "${Fmt.n(n)} coins"
private fun gifts(n: Long) = if (n == 1L) "1 gift" else "${Fmt.n(n)} gifts"

/** Everybody who was ever seen, and the first ten of this LIVE. [views] with more than one get tabs. [gifters]: opened from the number of gifters of this LIVE. */
@Composable fun ViewersScreen(view: PeopleView, views: List<PeopleView>, gifters: Boolean = false, change: (PeopleView) -> Unit) = Column(Modifier.fillMaxSize()) {
    if (views.size > 1) Segments(view, views.map { it to it.label }, Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 8.dp).widthIn(max = 560.dp), change)
    when (view) { PeopleView.ALL -> Everybody(gifters); else -> TopTen(view == PeopleView.TAPS) }
}

@Composable private fun Everybody(gifters: Boolean) {
    val app = LocalApp.current; val host = LocalHost.current; val snap by app.snapshot.collectAsState(); val lane by app.lane.collectAsState(); val scope = rememberCoroutineScope(); val side = edge
    var f by remember(gifters) { mutableStateOf(if (gifters) PersonFilter(sort = PersonSort.COINS, who = PeopleFilter.GIFTER) else PersonFilter()) }; var here by remember(gifters) { mutableStateOf(gifters) }; val id = if (here) snap.session?.id else null
    var all by remember(lane, here, id) { mutableStateOf<List<Person>?>(null) }
    // Read again only when something was recorded since, and not with every event: during a busy LIVE this list moves all the time.
    LaunchedEffect(lane, here, id) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; all = if (here && id == null) emptyList() else withContext(Dispatchers.IO) { lane.store.people(id) } }; delay(4_000) } }
    val list = remember(all, f) { all.orEmpty().apply(f) }
    fun export() { scope.launch { val r = runCatching { host.saveFile("viewers-${java.time.LocalDate.now()}.csv", ("\uFEFF" + list.toCsv()).toByteArray()) }; r.getOrNull()?.let { app.notice.value = Notice("Saved ${Fmt.n(list.size)} viewers to $it") }; r.exceptionOrNull()?.let { app.notice.value = Notice("Not saved: ${it.message}", true) } } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 840.dp; val g = Arrangement.spacedBy(9.dp)
        val search: @Composable (Modifier) -> Unit = { SearchField(f.query, "Search by name or @username", it) { q -> f = f.copy(query = q) } }
        val which: @Composable (Modifier) -> Unit = { Choice("LIVEs", here, listOf(false, true), { h -> if (h) "This LIVE" else "All LIVEs" }, it) { v -> here = v } }; val sort: @Composable (Modifier) -> Unit = { Choice("Sort", f.sort, PersonSort.entries.filter { s -> !here || s != PersonSort.LIVES || s == f.sort }, { s -> s.label }, it) { v -> f = f.copy(sort = v) } }
        val who: @Composable (Modifier) -> Unit = { Choice("Who", f.who, PeopleFilter.entries, { w -> w.label }, it) { v -> f = f.copy(who = v) } }; val csv: @Composable (Modifier) -> Unit = { Btn(if (largeText && !wide) "CSV" else "Export CSV", ::export, it.heightIn(min = 50.dp), enabled = list.isNotEmpty(), icon = Icons.FileDownload) }
        val head: @Composable () -> Unit = { Column(Modifier.padding(start = side, end = side, top = 4.dp, bottom = 6.dp), verticalArrangement = g) {
            if (wide) Row(horizontalArrangement = g, verticalAlignment = Alignment.CenterVertically) { search(Modifier.weight(1f)); which(Modifier.width(130.dp)); sort(Modifier.width(130.dp)); who(Modifier.width(140.dp)); csv(Modifier) }
            else if (this@BoxWithConstraints.maxWidth >= 560.dp) { search(Modifier.fillMaxWidth()); Row(horizontalArrangement = g) { which(Modifier.weight(1f)); sort(Modifier.weight(1f)); who(Modifier.weight(1f)); csv(Modifier) } }
            else if (LocalDensity.current.fontScale >= 1.6f) { val m = Modifier.fillMaxWidth(); search(m); which(m); sort(m); who(m); csv(m) }
            else { search(Modifier.fillMaxWidth()); Row(horizontalArrangement = g) { which(Modifier.weight(1f)); sort(Modifier.weight(1f)) }; Row(horizontalArrangement = g) { who(Modifier.weight(1f)); csv(Modifier.weight(1f)) } }
            CardHint(); if (list.isNotEmpty()) Muted("${Fmt.n(list.size)} ${if (list.size == 1) "person" else "people"}") } }
        val none: @Composable () -> Unit = { if (all != null) { val nobody = all!!.isEmpty(); Empty(if (here && id == null) "No LIVE right now" else if (nobody) "Nobody yet" else "Nobody matches", if (here && id == null) "Choose All LIVEs to see everybody who was ever here." else if (nobody) "Everybody who does something in a recorded LIVE is listed here: joins, taps, comments, gifts." else "Change the search or the filters.", icon = if (nobody) Icons.Groups else Icons.Search) } }
        // On a phone the filters scroll away with the list, otherwise little of it would be left to see.
        if (wide) Column { head(); if (list.isEmpty()) none() else Listing(Modifier.fillMaxSize()) { items(list, key = { it.userId }) { PersonRow(it, f.sort, here) } } }
        else Listing(Modifier.fillMaxSize()) { item { head() }; if (list.isEmpty()) item { none() } else items(list, key = { it.userId }) { PersonRow(it, f.sort, here) } }
    }
}

@Composable private fun PersonRow(p: Person, sort: PersonSort, here: Boolean) = NameRow(p.displayName, p.avatar, listOfNotNull(if (here) null else lives(p.lives), when (sort) { PersonSort.TAPS -> taps(p.taps); PersonSort.GIFTS -> gifts(p.gifts); PersonSort.LATEST -> "last seen ${Fmt.day(p.lastAt)}" + if (here) ", ${Fmt.clock(p.lastAt)}" else ""
    else -> if (p.coins > 0 || sort == PersonSort.COINS) coins(p.coins) else if (p.taps > 0) taps(p.taps) else if (here) "since ${Fmt.clock(p.firstAt)}" else null }).joinToString(" · "), p.badges, p.userId)

/** One person in a list. All of it can be pressed, and the arrow says so. */
@Composable internal fun NameRow(name: String, avatar: String?, about: String, badges: Badges, id: String, side: Dp = edge, rank: Int? = null, recovered: Boolean = false, end: @Composable (() -> Unit)? = null) { val app = LocalApp.current
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open the card") { app.showPerson(id) }.padding(horizontal = side, vertical = if (LocalHost.current.isPhone) 11.dp else 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        if (rank != null) Text("$rank", Modifier.widthIn(min = 22.dp), color = C.muted, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium), textAlign = TextAlign.Center)
        Avatar(name, avatar)
        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(name, Modifier.weight(1f, false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall); if (recovered) RecoveredDot(Modifier.padding(start = 7.dp)) }
            if (about.isNotEmpty()) Text(about, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = if (largeText) 2 else 1, overflow = TextOverflow.Ellipsis); PersonTags(badges, Modifier.padding(top = 5.dp)) }
        end?.invoke(); Icon(Icons.ChevronRight, null, Modifier.size(16.dp), tint = C.muted) }
    Line(Modifier.padding(horizontal = side)) }
@Composable private fun Amount(n: Long, unit: String) = Column(horizontalAlignment = Alignment.End) { Text(Fmt.n(n), style = MaterialTheme.typography.titleSmall); Muted(unit) }

@Composable fun GifterRow(rank: Int, g: Gifter, side: Dp = edge) = NameRow(g.displayName, g.avatar_url, (g.handle?.takeIf { side >= 18.dp }?.let { "@$it · " } ?: "") + gifts(g.gift_count), g.badgeSet, g.user_id, side, rank, g.has_peer_data != 0L) { Amount(g.total_coins, if (g.unknown_value_tx > 0) "coins + ${g.unknown_value_tx} unknown" else "coins") }
@Composable fun TapperRow(rank: Int, v: Viewer, side: Dp = edge) = NameRow(v.displayName, v.avatar_url, v.handle?.let { "@$it" } ?: "", Badges.decode(v.badges), v.user_id, side, rank) { Amount(v.taps, "taps") }

/** The first ten of this LIVE. */
@Composable private fun TopTen(tapping: Boolean) { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val none = if (tapping) snap.tappers.isEmpty() else snap.gifters.isEmpty()
    Listing(Modifier.fillMaxSize()) {
        item { Column(Modifier.padding(start = edge, end = edge, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { if (tapping) LikeGoalCard(); if (!none) CardHint() } }
        if (none) { if (snap.loaded) item { Empty(if (snap.session == null) "No LIVE right now" else if (tapping) "No taps yet" else "No gifts yet", if (snap.session == null) "The first ten of a LIVE appear here while it is on." else if (tapping) "Whoever taps the most is first here." else "Whoever gives the most is first here.", icon = if (tapping) Icons.Favorite else Icons.CardGiftcard) } }
        else if (tapping) itemsIndexed(snap.tappers, key = { _, v -> v.user_id }) { i, v -> TapperRow(i + 1, v) } else itemsIndexed(snap.gifters.take(10), key = { _, g -> g.user_id }) { i, g -> GifterRow(i + 1, g) }
    } }

/** One number that both devices share. The bar on the streamer's screen comes by itself. */
@Composable private fun LikeGoalCard() { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); val goals by app.likeGoals.collectAsState(); val closed by app.listsClosed.collectAsState(); val peers by app.peers.peers.collectAsState()
    val own = snap.mode == Mode.PRODUCTION; val room = snap.session?.room_id?.takeIf { snap.recording && own }; val likes = if (snap.recording) snap.stats?.likesRoomTotal ?: 0 else 0; val goal = remember(goals, room, likes) { app.likeGoal(room, likes) }
    var text by remember { mutableStateOf<String?>(null) }; var wrong by remember { mutableStateOf<String?>(null) }; val typed = text?.let { it.toLongOrNull() ?: 0 }
    fun set() { if (typed == null) return; wrong = app.setLikeGoal(typed, room, if (own) likes else 0); if (wrong == null) text = null }
    Panel(Modifier.widthIn(max = 760.dp), padding = PaddingValues(14.dp), gap = 9.dp) {
        if (closed) KeyValue("Like goal", if (goal > 0) Fmt.n(goal) else "Off", line = false)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Field(text ?: if (goal > 0) Fmt.n(goal) else "", { t -> text = t.filter { it in '0'..'9' }.take(10); wrong = null }, Modifier.weight(1f), label = "Like goal", hint = "Off", wrong = wrong != null, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { set() }))
            Btn("Set", ::set, Modifier.heightIn(min = 54.dp), primary = true, enabled = typed != null && typed != goal) }
        wrong?.let { Text(it, color = C.error, style = MaterialTheme.typography.bodySmall) }
        if (goal > 0 && snap.recording) { Row(verticalAlignment = Alignment.CenterVertically) { Text("${Fmt.n(likes)} / ${Fmt.n(goal)}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Muted("likes") }; Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(C.selected)) { Box(Modifier.fillMaxWidth((likes.toFloat() / goal).coerceIn(0f, 1f)).fillMaxHeight().background(C.accent, CircleShape)) } }
        Muted((if (goal > 0) "When it is reached the next one begins by itself." else "Type a number to begin.") + (if (peers.isNotEmpty()) " The same on both devices." else "") + if (goal > 0 && !closed) " Empty: off." else "") } }

/** Said once, until the first card is open or the cross is pressed. */
@Composable private fun CardHint() { val app = LocalApp.current; val s by app.settings.collectAsState(); if (s.cardHintOff) return
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(C.infoBg).padding(start = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Icon(Icons.Touch, null, Modifier.size(20.dp), tint = C.link); Text("${if (LocalHost.current.isPhone) "Tap" else "Click"} a name to see their card", Modifier.weight(1f).padding(vertical = 10.dp), color = C.link, style = MaterialTheme.typography.labelLarge)
        IconButton({ app.saveSettings { it.copy(cardHintOff = true) } }) { Icon(Icons.Close, "Close", Modifier.size(16.dp), tint = C.link) } } }

// -------------------------------------------------------------------- the card

/** The card of one person, above any page: from below on a phone, in the middle on a computer. Drawn once, at the end of the app. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun ViewerCardHost() { val app = LocalApp.current; val id = app.personCard.collectAsState().value ?: return; val close = { app.personCard.value = null }
    if (LocalHost.current.isPhone) ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true), containerColor = C.raised, contentColor = C.text, tonalElevation = 0.dp, dragHandle = { Box(Modifier.padding(top = 11.dp, bottom = 6.dp).size(38.dp, 4.dp).background(C.field, CircleShape)) }) { ViewerCard(id, null) }
    else Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.width(480.dp).heightIn(max = 640.dp).padding(vertical = 12.dp), color = C.raised, contentColor = C.text, shape = MaterialTheme.shapes.extraLarge) { ViewerCard(id, close) } }
}

/** Everything recorded about one person, over all LIVEs. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun ViewerCard(id: String, close: (() -> Unit)?, modifier: Modifier = Modifier) { val app = LocalApp.current; val lane by app.lane.collectAsState(); val snap by app.snapshot.collectAsState(); val side = if (close == null) 18.dp else 22.dp
    val card by produceState<Pair<Boolean, PersonCard?>>(false to null, id, lane) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; value = true to withContext(Dispatchers.IO) { lane.store.person(id) } }; delay(2_000) } }
    val c = card.second ?: return Box(modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { if (card.first) Empty("Nothing recorded", "This person is in no recorded LIVE any more.", icon = Icons.Groups) }
    val p = c.person; val several = c.visits.map { it.session.streamer_handle }.distinct().size > 1; val now = snap.session?.id.takeIf { snap.recording }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(start = side, end = side, top = if (close == null) 6.dp else 20.dp, bottom = 24.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) { Avatar(p.displayName, p.avatar, 56)
                Column(Modifier.weight(1f)) { Text(p.displayName, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); Muted(listOfNotNull(p.handle?.takeIf { p.nickname != null }?.let { "@$it" }, "First seen ${Fmt.day(p.firstAt)}").joinToString(" · ")); PersonTags(p.badges, Modifier.padding(top = 6.dp)) }
                if (close != null) IconButton(close, Modifier.align(Alignment.Top)) { Icon(Icons.Close, "Close", Modifier.size(20.dp), tint = C.muted) } }
            Column(Modifier.padding(top = 15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { listOf("Joined LIVEs" to p.lives.toLong(), "Taps" to p.taps, "Gifts" to p.gifts, "Coins" to p.coins).chunked(2).forEach { two -> Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(9.dp)) { two.forEach { (l, v) -> Column(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.medium).background(C.surface2.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 10.dp)) { Muted(l); Text(Fmt.n(v), style = MaterialTheme.typography.headlineSmall, maxLines = 1) } } } } }
            p.handle?.let { h -> val guests by app.guests.collectAsState(); if (guests.any { it.handle == h.lowercase() }) Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { ArrivalMark(AlertKind.GUEST, 28); Text("Special guest", style = MaterialTheme.typography.titleSmall) } else if (!app.listsClosed.collectAsState().value && snap.mode == Mode.PRODUCTION) Btn("Make a special guest", { app.addGuest(h) }, Modifier.padding(top = 12.dp), icon = Icons.Confetti) } }
        if (c.gifts.isNotEmpty()) item { Section("All gifts", Modifier.padding(top = 10.dp)) { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { c.gifts.forEach { g -> val shape = RoundedCornerShape(12.dp); Row(Modifier.clip(shape).background(C.surface2.copy(alpha = 0.45f)).border(1.dp, C.line, shape).padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp).semantics(true) { contentDescription = "${g.count} times ${g.name}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { GiftPicture(g.icon, 30)
                    if (g.icon == null) Text(g.name, style = MaterialTheme.typography.bodyMedium); Text("×${Fmt.n(g.count)}", color = C.warn, style = MaterialTheme.typography.titleSmall) } } }; if (c.gifts.any { it.coins == null }) Muted("Some of these have no known price, so they are not in the coins.", Modifier.padding(top = 8.dp)) } }
        item { Section("LIVEs", Modifier.padding(top = 10.dp)) {} }
        items(c.visits, key = { it.session.id }) { v -> Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) { Text(Fmt.day(v.from), Modifier.width(if (largeText) 84.dp else 66.dp), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.weight(1f)) { Text("${Fmt.clock(v.from)} to ${if (v.session.id == now && System.currentTimeMillis() - v.to < 60_000) "now" else Fmt.clock(v.to)}" + (if (v.taps > 0) " · ${taps(v.taps)}" else "") + if (v.coins > 0) " · ${coins(v.coins)}" else if (v.gifts > 0) " · ${gifts(v.gifts)}" else "", style = MaterialTheme.typography.bodyMedium); if (several) Muted("LIVE of @${v.session.streamer_handle}") } }; Line() }
    }
}
