package app.liverelay.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import app.liverelay.core.monitor.Phase
import app.liverelay.core.store.PeopleFilter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.app.*
import app.liverelay.core.store.Person
import app.liverelay.core.team.*
import kotlinx.coroutines.*

/** People whose arrival is announced to the streamer: special guests are added by hand, the others are known by their badge. [openAll]: the page of viewers, with one kind of them. */
@Composable fun GuestsScreen(openAll: (PeopleFilter) -> Unit = {}) { val app = LocalApp.current; val host = LocalHost.current; val all by app.guests.collectAsState(); val came by app.came.collectAsState(); val s by app.settings.collectAsState(); val side = edge; var drop by remember { mutableStateOf<Guest?>(null) }
    val lane by app.lane.collectAsState(); var known by remember(lane) { mutableStateOf<Map<AlertKind, List<Person>>?>(null) }; var open by rememberSaveable { mutableStateOf(AlertKind.GUEST.name) }; val alerts = s.alertsOnThisDevice && s.alerts.enabled
    // During a LIVE new ones come in by themselves. Read again only when something was recorded since.
    LaunchedEffect(lane, all, came) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; known = withContext(Dispatchers.IO) { app.badged(lane) } }; delay(4_000) } }
    drop?.let { g -> Ask("Remove @${g.handle}?", "Nobody is told any more when they join.", "Remove", true, { drop = null }) { app.removeGuest(g.handle) } }
    val now = app.monitorState.collectAsState().value.phase == Phase.CONNECTED
    fun people(k: AlertKind): List<Come> = if (k == AlertKind.GUEST) all.map { g -> val c = came[g.handle]; Come(g.handle, c?.name ?: "@${g.handle}", c?.avatar, c?.at, { app.showPersonCalled(g.handle) }, { drop = g }) } else known?.get(k).orEmpty().map { p -> Come(p.userId, p.displayName, p.avatar, p.lastAt, { app.showPerson(p.userId) }, null, p.badges.fanLevel.takeIf { k == AlertKind.FAN_HERE || k == AlertKind.SUPER_HERE }) }
    val note = if (!alerts && host.isPhone) "Alerts are switched off on this phone." else if (alerts && !s.alerts.popup.enabled) "Pop-ups are switched off." else if (host.isPhone) "A sound can be added in Settings, Sounds and pop-ups." else if (alerts) "The streamer's phone has switches of its own." else "They appear on the streamer's phone, which has a switch for each."
    BoxWithConstraints(Modifier.fillMaxSize()) { val width = maxWidth; val four = width >= 1100.dp && maxHeight >= 420.dp; val g = Arrangement.spacedBy(13.dp); /** Two rows and the note under them just fill the window. */ val tall = ((maxHeight - 100.dp) / 2).coerceIn(250.dp, 360.dp)
        if (width >= 640.dp && !largeText) { val cards: @Composable (Modifier, List<AlertKind>) -> Unit = { m, l -> Row(m, g) { l.forEach { k -> KindCard(k, people(k), known != null || k == AlertKind.GUEST, alerts, now, Modifier.weight(1f).fillMaxHeight(), openAll) } } }
            if (four) Column(Modifier.fillMaxSize().padding(start = side, end = side, bottom = 14.dp), Arrangement.spacedBy(10.dp)) { ListsClosed(); cards(Modifier.weight(1f), AlertKind.ARRIVALS); Row(verticalAlignment = Alignment.CenterVertically) { SharedState(Modifier.weight(1f)); Muted(note) } }
            else Scrolling(gap = 13.dp, padding = PaddingValues(start = side, end = side, top = 4.dp, bottom = 20.dp)) { ListsClosed(); AlertKind.ARRIVALS.chunked(2).forEach { cards(Modifier.height(tall), it) }; SharedState(); Muted(note) } }
        else { val k = AlertKind.valueOf(open); val list = people(k); Listing(Modifier.fillMaxSize()) {
            item { Column(Modifier.padding(start = side, end = side, top = 4.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp)) { ListsClosed(); AlertKind.ARRIVALS.chunked(if (largeText) 1 else 2).forEach { l -> Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) { l.forEach { x -> KindTile(x, people(x).size, x == k, Modifier.weight(1f)) { open = x.name } } } }
                Column(Modifier.fillMaxWidth().glass(cardRadius).padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) { KindHead(k, alerts, 40); if (k == AlertKind.GUEST) AddGuest(); if (list.isEmpty()) Muted(nobody(k)) }; Muted(note) } }
            items(list.take(MOST).size, key = { k.name + list[it].id }) { index ->
                val last = index == minOf(list.size, MOST) - 1
                Box(Modifier.listSurface(index == 0, last).padding(top = if (index == 0) 6.dp else 0.dp,
                    bottom = if (last) 6.dp else 0.dp)) { ComeRow(list[index], now, 13.dp) }
            }
            if (list.size > MOST) item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Btn("All ${Fmt.n(list.size)}", { openAll(FILTER.getValue(k)) }) } }
            item { SharedState(Modifier.padding(horizontal = side, vertical = 14.dp)) } } } }
}
private const val MOST = 30
private val FILTER = mapOf(AlertKind.GUEST to PeopleFilter.ALL, AlertKind.SUPER_HERE to PeopleFilter.SUPER_FAN, AlertKind.MOD_HERE to PeopleFilter.MODERATOR, AlertKind.FAN_HERE to PeopleFilter.FAN)
/** How each kind looks on the pages: its icon and colour. */
internal fun arrivalSign(k: AlertKind) = when (k) { AlertKind.SUPER_HERE -> Icons.StarFull to Hue.ORANGE; AlertKind.MOD_HERE -> Icons.Shield to Hue.SHIELD; AlertKind.FAN_HERE -> Icons.HeartFull to Hue.RED; else -> Icons.Confetti to Hue.GOLD }
private fun nobody(k: AlertKind) = if (k == AlertKind.GUEST) "Nobody yet. Add an agency boss, a big supporter or a friend." else "Nobody yet. They come here by themselves, by the badge TikTok gives them."
private fun often(k: AlertKind) = if (k == AlertKind.GUEST || k == AlertKind.SUPER_HERE) "Every time" else "Once in 30 min"
private class Come(val id: String, val name: String, val avatar: String?, val at: Long?, val open: () -> Unit, val remove: (() -> Unit)?, val level: Int? = null)
private fun since(at: Long) = if (Fmt.day(at) == Fmt.day(System.currentTimeMillis())) "Came at ${Fmt.clock(at)}" else "Last came ${Fmt.day(at)}"

/** What the kind is, how it looks on the screen, and whether it is shown. */
@Composable private fun KindHead(k: AlertKind, alerts: Boolean, size: Int) { val app = LocalApp.current; val s by app.settings.collectAsState(); val testing by app.testing.collectAsState(); val (icon, hue) = arrivalSign(k)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) { HueTile(icon, hue, size); Column(Modifier.weight(1f)) { Text(arrivalLabel(k), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis); Muted(often(k)) }
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides if (LocalHost.current.isPhone) 44.dp else 34.dp) { Play("Try ${arrivalLabel(k)}", !testing) { app.testGuest(k) } }; if (alerts || LocalHost.current.isPhone) Sw(s.alerts.rule(k).enabled, { v -> app.saveAlerts { it.with(k, it.rule(k).copy(enabled = v)) } }, enabled = alerts, about = arrivalLabel(k)) } }
@Composable private fun KindCard(k: AlertKind, list: List<Come>, known: Boolean, alerts: Boolean, now: Boolean, modifier: Modifier, openAll: (PeopleFilter) -> Unit) { val hue = Hue.mark(arrivalSign(k).second)
    Column(modifier.tinted(hue).padding(top = 14.dp), Arrangement.spacedBy(9.dp)) { val inner = Modifier.padding(horizontal = 14.dp); Box(inner) { KindHead(k, alerts, 46) }
        Row(inner, Arrangement.spacedBy(7.dp), Alignment.Bottom) { Text(Fmt.n(list.size), style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, lineHeight = 34.sp)); Muted(if (list.size == 1) "person" else "people", Modifier.padding(bottom = 4.dp).weight(1f)); if (list.size > MOST) TextBtn("All ${Fmt.n(list.size)}", { openAll(FILTER.getValue(k)) }, more = true) }
        if (k == AlertKind.GUEST) Box(inner) { AddGuest() }
        if (list.isEmpty()) { if (known) Muted(nobody(k), inner) } else Listing(Modifier.weight(1f), padding = PaddingValues(bottom = 10.dp)) { items(list.take(MOST).size, key = { list[it].id }) { ComeRow(list[it], now, 14.dp) } } } }
/** The same on a phone: only how many there are, until it is pressed. */
@Composable private fun KindTile(k: AlertKind, n: Int, on: Boolean, modifier: Modifier, click: () -> Unit) { val (icon, hue) = arrivalSign(k); val c = Hue.mark(hue)
    Column(modifier.tinted(c).then(if (on) Modifier.border(2.dp, c, RoundedCornerShape(cardRadius)) else Modifier).clip(RoundedCornerShape(cardRadius)).hand().selectable(on, role = Role.Tab, onClick = click).padding(13.dp), Arrangement.spacedBy(8.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { HueTile(icon, hue, 40); Text(Fmt.n(n), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), textAlign = TextAlign.End) }; Text(if (k == AlertKind.FAN_HERE) arrivalLabel(k) else arrivalLabel(k) + "s", style = MaterialTheme.typography.titleSmall, maxLines = 1) } }
/** Glass that has a colour at its upper edge. */
@Composable private fun Modifier.tinted(c: Color) = glass(cardRadius).clip(RoundedCornerShape(cardRadius)).drawBehind { drawRect(Brush.verticalGradient(listOf(c.copy(alpha = 0.025f), Color.Transparent), 0f, 190.dp.toPx())); drawRect(Color.White.copy(alpha = if (C.dark) 0.23f else 0.88f), size = Size(size.width, 1.dp.toPx())) }
@Composable private fun ComeRow(p: Come, now: Boolean, side: androidx.compose.ui.unit.Dp) { val here = now && p.at != null && System.currentTimeMillis() - p.at < 5 * 60_000
    Row(Modifier.fillMaxWidth().actionable(onClickLabel = "Open the card", onClick = p.open).padding(start = side, end = if (p.remove != null) 3.dp else side, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) { UiAvatar(p.name, p.avatar, 38)
        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(p.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); p.level?.let { Pill("$it", Hue.RED, icon = Icons.HeartFull) }; DetailsArrow(true) }; if (here) Text("Here now", color = C.good, style = MaterialTheme.typography.labelMedium) else Muted(p.at?.let(::since) ?: "Not seen yet") }
        if (p.remove != null && !LocalApp.current.listsClosed.collectAsState().value) IconButton(p.remove, Modifier.size(44.dp)) { Icon(Icons.Delete, "Remove ${p.name}", Modifier.size(18.dp), tint = C.muted) } else if (here) Lamp(C.good, 9) } }
@Composable private fun AddGuest() { val app = LocalApp.current; if (app.listsClosed.collectAsState().value) return; var name by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf(false) }; fun add() { if (name.isBlank()) return; if (app.addGuest(name)) name = "" else wrong = true }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(name, { name = it.take(200); wrong = false }, Modifier.weight(1f), hint = "username", prefix = "@", wrong = wrong, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { add() })); Btn("Add", ::add, primary = true, enabled = name.isNotBlank()) }
        if (wrong) Text("This is not a TikTok username. Use the @username, not the display name.", color = C.error, style = MaterialTheme.typography.bodySmall) } }

// -------------------------------------------------------------------- lists that two devices keep together

/** Where the other copy of a list is and whether it is the same. */
@Composable fun SharedState(modifier: Modifier = Modifier) { val app = LocalApp.current; val host = LocalHost.current; val peers by app.peers.peers.collectAsState(); val s by app.settings.collectAsState(); val p = peers.firstOrNull { it.online && it.team } ?: peers.firstOrNull { it.online } ?: peers.firstOrNull()
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { val same = p != null && p.online && p.team && p.told
        Icon(if (same) Icons.CheckCircle else if (p == null) Icons.Info else Icons.Sync, null, Modifier.size(16.dp), tint = if (same) C.link else C.muted)
        Muted(when { p == null -> "Kept on this ${if (host.isPhone) "phone" else "computer"} only."; p.online && !p.team -> "The other device needs the newest LiveRelay to have this list too."; same -> (if (peers.size > 1) "The same on all paired devices." else "The same on both devices.") + if (host.isPhone && s.listsLocked) " Only you can change it." else ""; p.online -> "Sending to the other device…"; else -> "The other device is not connected. It gets the changes when it is." }) } }

/** On the computer, while the streamer lets nobody else change the lists. */
@Composable fun ListsClosed(modifier: Modifier = Modifier) { val closed by LocalApp.current.listsClosed.collectAsState(); if (closed) Banner(AppCore.CLOSED, Tone.INFO, modifier, Icons.Shield) }

/** What a paired app recorded while this one was away. One line, without a sound, until it is opened or closed. */
@Composable fun AwayCard(modifier: Modifier = Modifier, open: () -> Unit) { val app = LocalApp.current; val phone = LocalHost.current.isPhone; val a = app.away.collectAsState().value ?: return
    Panel(modifier, C.infoBg.copy(alpha = 0.7f), padding = PaddingValues(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tile(Icons.CardGiftcard, 38, color = C.raised)
        Column(Modifier.weight(1f)) { Text("While you were away", style = MaterialTheme.typography.titleSmall); Text(awayText(a), color = C.muted, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            // On a narrow screen the names need the whole line.
            if (phone) TextBtn("Open", { app.awaySeen(); open() }, Modifier.offset(x = (-12).dp)) }
        if (!phone) TextBtn("Open", { app.awaySeen(); open() }); IconButton({ app.awaySeen() }) { Icon(Icons.Close, "Close", Modifier.size(18.dp), tint = C.muted) } } } }
internal fun awayText(a: Away) = "${Fmt.n(a.gifts)} ${if (a.gifts == 1L) "gift" else "gifts"} from ${if (a.people.size == 1) a.people[0] else "${Fmt.n(a.people.size)} people: ${a.people.take(3).joinToString(", ")}" + if (a.people.size > 3) " +${Fmt.n(a.people.size - 3)} more" else ""}"

/** Nothing happens because of a link alone: whoever holds the phone is asked. */
@Composable fun InviteAsk() { val app = LocalApp.current; val i = app.invited.collectAsState().value ?: return
    Sheet("Pair this phone?", { app.invited.value = null }, { Btn("Pair", { app.useInvite() }, primary = true, icon = Icons.Link) }) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("The two devices fill in what the other missed, and keep players, VIPs and special guests the same.", style = MaterialTheme.typography.bodyMedium); Muted("Only accept a link from your own moderator. The devices meet through ${i.relay.substringAfter("://")}.") } } }
