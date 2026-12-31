package app.liverelay.ui

import androidx.compose.foundation.clickable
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

/** People whose arrival is announced to the streamer: special guests are added by hand, the others are known by their badge. */
@Composable fun GuestsScreen() { val app = LocalApp.current; val host = LocalHost.current; val all by app.guests.collectAsState(); val came by app.came.collectAsState(); val s by app.settings.collectAsState(); val testing by app.testing.collectAsState(); val closed by app.listsClosed.collectAsState(); val side = edge
    var name by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf<Guest?>(null) }
    val lane by app.lane.collectAsState(); var known by remember(lane) { mutableStateOf<Map<AlertKind, List<Person>>?>(null) }; var open by remember { mutableStateOf(emptySet<AlertKind>()) }
    // During a LIVE new ones come in by themselves. Read again only when something was recorded since.
    LaunchedEffect(lane, all, came) { var seen = -1L; while (true) { val at = app.snapshot.value.takenAt; if (at != seen) { seen = at; known = withContext(Dispatchers.IO) { app.badged(lane) } }; delay(4_000) } }
    fun add() { if (name.isBlank()) return; if (app.addGuest(name)) name = "" else wrong = true }
    drop?.let { g -> Ask("Remove @${g.handle}?", "Nobody is told any more when they join.", "Remove", true, { drop = null }) { app.removeGuest(g.handle) } }
    Listing(Modifier.fillMaxSize()) {
        item { Column(Modifier.padding(start = side, end = side, top = 4.dp).widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ListsClosed()
            Text("Add special guests yourself. Super Fans, moderators and fans come into their list by the badge TikTok gives them.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
            Panel(padding = PaddingValues(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 10.dp)) { val alerts = s.alertsOnThisDevice && s.alerts.enabled
                Text("Show when they join", Modifier.padding(top = 6.dp, bottom = 2.dp), style = MaterialTheme.typography.titleSmall)
                AlertKind.ARRIVALS.forEach { k -> Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (largeText) 6.dp else 11.dp)) { ArrivalMark(k, if (largeText) 30 else 36); Column(Modifier.weight(1f)) { Text(arrivalLabel(k), style = MaterialTheme.typography.titleSmall); Muted(if (k == AlertKind.GUEST) "Every time" else "Once in 30 minutes") }
                    IconButton({ app.testGuest(k) }, Modifier.size(44.dp), enabled = !testing) { Icon(Icons.PlayArrow, "Try ${arrivalLabel(k)}", Modifier.size(20.dp), tint = if (testing) C.offText else C.link) }
                    if (alerts || host.isPhone) Sw(s.alerts.rule(k).enabled, { v -> app.saveAlerts { it.with(k, it.rule(k).copy(enabled = v)) } }, enabled = alerts, about = arrivalLabel(k)) }; Line() }
                Muted((if (!alerts && host.isPhone) "Alerts are switched off on this phone." else if (alerts && !s.alerts.popup.enabled) "Pop-ups are switched off." else if (host.isPhone) "A sound can be added in Settings, Sounds and pop-ups." else if (alerts) "The streamer's phone has switches of its own." else "Appears on the streamer's phone, which has a switch for each."), Modifier.padding(top = 9.dp)) }
            KindTitle(AlertKind.GUEST, all.size)
            if (!closed) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it.take(200); wrong = false }, Modifier.weight(1f), hint = "TikTok username", prefix = "@", wrong = wrong, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { add() })); Btn("Add", ::add, primary = true, enabled = name.isNotBlank(), icon = Icons.Add) }
            if (wrong) Text("This is not a TikTok username. Use the @username, not the display name.", color = C.error, style = MaterialTheme.typography.bodySmall)
            if (all.isEmpty()) Muted("Nobody yet. Add an agency boss, a big supporter or a friend.", Modifier.padding(bottom = 6.dp)) } }
        items(all.size, key = { all[it].handle }) { i -> val g = all[i]; val c = came[g.handle]; Column(Modifier.padding(horizontal = side).widthIn(max = 760.dp)) { Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open the card") { app.showPersonCalled(g.handle) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(c?.name ?: g.handle, c?.avatar, 42); Column(Modifier.weight(1f)) { Text(c?.name ?: "@${g.handle}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Muted((if (c?.name != null) "@${g.handle} · " else "") + if (c == null) "Not seen yet" else since(c.at, "Came", "Last came")) }
            if (!closed) IconButton({ drop = g }) { Icon(Icons.Delete, "Remove @${g.handle}", Modifier.size(20.dp), tint = C.muted) } }; Line() } }
        if (all.isNotEmpty()) item { SharedState(Modifier.padding(horizontal = side, vertical = 14.dp)) }
        for (k in BADGED) { val list = known?.get(k).orEmpty(); val shown = if (k in open) list else list.take(FIRST)
            item(key = k.name) { Column(Modifier.padding(start = side, end = side, top = 8.dp).widthIn(max = 760.dp)) { KindTitle(k, list.size); if (known != null && list.isEmpty()) Muted("Nobody yet. They come here by themselves when they are in a LIVE.", Modifier.padding(bottom = 6.dp)) } }
            // What the title says already is not said again beside every name.
            items(shown.size, key = { k.name + shown[it].userId }) { i -> val p = shown[i]; Box(Modifier.widthIn(max = 760.dp + side * 2)) { NameRow(p.displayName, p.avatar, since(p.lastAt, "Seen", "Last seen"), if (k == AlertKind.SUPER_HERE) p.badges.copy(superFan = false) else if (k == AlertKind.MOD_HERE) p.badges.copy(moderator = false) else p.badges, p.userId) } }
            if (shown.size < list.size) item(key = "all" + k.name) { TextBtn("Show all ${Fmt.n(list.size)}", { open = open + k }, Modifier.padding(horizontal = side)) } }
    }
}
private val BADGED = AlertKind.ARRIVALS - AlertKind.GUEST; private const val FIRST = 10
private fun since(at: Long, today: String, before: String) = if (Fmt.day(at) == Fmt.day(System.currentTimeMillis())) "$today at ${Fmt.time(at).take(5)}" else "$before ${Fmt.date(at)}"
@Composable private fun KindTitle(k: AlertKind, n: Int) = Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    ArrivalMark(k, 28); Text(arrivalLabel(k) + "s", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium); if (n > 0) Muted(Fmt.n(n)) }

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
