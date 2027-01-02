package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.alerts.AlertRule
import app.liverelay.core.alerts.SoundLibrary
import app.liverelay.core.app.Notice
import app.liverelay.core.donations.*
import app.liverelay.core.players.ChatIds
import app.liverelay.core.players.Vips
import app.liverelay.db.Donation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Donation.money get() = Donations.money(cents, currency)
private val chips = Arrangement.spacedBy(9.dp)

/** Everything about donations: those of the LIVE on screen, who gave most, and how they appear. */
@Composable fun SociabuzzScreen() { val app = LocalApp.current; val state by app.sociabuzz.state.collectAsState(); val page by app.donations.collectAsState(); val side = edge
    var chosen by rememberSaveable { mutableIntStateOf(-1) }; var open by remember { mutableStateOf<Donation?>(null) }
    // Until something has arrived the steps are what is needed. Once the page is open it stays where it is.
    val arrived = page.live.isNotEmpty() || page.outside.isNotEmpty() || page.topEver.isNotEmpty() || state.last?.result in GOOD; val part = if (chosen >= 0) chosen else if (state.setup.ready && !arrived) 2 else 0
    LaunchedEffect(page.loaded, state.setup.ready) { if (!state.setup.ready) chosen = -1 else if (page.loaded && chosen < 0) chosen = part }
    LaunchedEffect(part, page) { if (part == 0) app.donationsSeen() }
    // Taken from the page, so that a change made in the window is seen in it.
    open?.let { o -> DonationDetails((page.live + page.outside).firstOrNull { it.key == o.key } ?: o) { open = null } }
    if (!state.setup.ready && page.live.isEmpty() && page.outside.isEmpty()) return Scrolling(gap = 18.dp) { Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { ConnectSociabuzz() } }
    val phone = LocalHost.current.isPhone; val big = LocalDensity.current.fontScale > 1.15f
    val parts = if (phone) listOf(0 to (if (big) "List" else "Donations"), 1 to (if (big) "Top" else "Top donors"), 2 to "Settings") else listOf(0 to "Donations", 2 to "Settings")
    // The desktop header is composed separately from the page. Observe its active tab there.
    val activeTab = rememberUpdatedState(if (part == 1) 0 else part)
    if (!phone) Top({ m -> Segments(activeTab.value, parts, m.widthIn(max = 300.dp)) { chosen = it } }) { if (state.setup.ready) { Lamp(if (state.online) C.good else if (state.problem != null) C.warn else C.offText, 9); Text(if (state.online) "Connected" else if (state.problem != null) "Not connected" else "Connecting…", Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelLarge) } }
    Column(Modifier.fillMaxSize()) {
        if (phone) Segments(part, parts, Modifier.padding(start = side, end = side, top = 2.dp, bottom = 8.dp).widthIn(max = 560.dp)) { chosen = it }
        if (part == 2) return@Column Scrolling(gap = 16.dp) { if (state.setup.ready) Two({ DonationLookSection() }, { Connected(state, arrived); StoredDonations(page) }) else Two({ DonationLookSection() }, { ConnectSociabuzz() }) }
        trouble(state)?.let { (text, error) -> Banner(text, if (error) Tone.WARN else Tone.INFO, Modifier.padding(start = side, end = side, bottom = 10.dp), if (error) Icons.Warning else Icons.Info, "Settings", true, { chosen = 2 }) }
        BoxWithConstraints(Modifier.weight(1f)) { val w = maxWidth; val totalHeight = maxHeight * .62f
            if (!phone && w >= 740.dp) Row(Modifier.fillMaxSize().padding(start = side)) { Column(Modifier.width(if (w >= 980.dp) 330.dp else 280.dp).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) { Box(Modifier.heightIn(max = totalHeight).verticalScroll(rememberScrollState())) { Total(page) }; Column(Modifier.weight(1f).glass(cardRadius).padding(start = 14.dp, top = 10.dp)) { Head("Top donors", Icons.Leaderboard, Hue.GOLD, Modifier.padding(end = 14.dp, bottom = 4.dp)); TopDonors(page, 0.dp, 14.dp) } }; Given(page, false, 12.dp) { open = it } }
            else if (part == 1) TopDonors(page, side, side, true) else Given(page, true, side) { open = it } }
    }
}

/** What stands in the way, in one sentence. True when something is wrong rather than not finished. */
private fun trouble(s: DonationState): Pair<String, Boolean>? = when { !s.setup.ready -> "Not connected to Sociabuzz." to false; s.problem != null -> s.problem!! to true; s.tokenSet == false -> "The token from Sociabuzz is still missing." to false
    s.last?.result == "token" -> "Sociabuzz sent something, but its token is a different one. Copy the token again." to true
    s.last?.result == "no-amount" -> "Sociabuzz sent something without an amount that LiveRelay understands." to true; else -> null }

// ------------------------------------------------------------------ this LIVE

/** How much this LIVE has brought. */
@Composable private fun Total(p: DonationPage, modifier: Modifier = Modifier) { val total = p.total; val soft = C.muted; val small = MaterialTheme.typography.bodySmall
    Column(modifier.fillMaxWidth().glass(cardRadius, Color(0xFFF45387).copy(alpha = if (C.dark) 0.21f else 0.13f)).padding(horizontal = 18.dp, vertical = 15.dp).semantics(true) {}, Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { Icon(Icons.HeartFull, null, Modifier.size(17.dp), tint = Hue.ink(Hue.PINK)); Text(if (p.sessionId == null) "No LIVE right now" else "This LIVE", color = C.text, style = MaterialTheme.typography.labelLarge) }
        if (total.foreign) Muted("Total in MYR", Modifier.padding(top = 6.dp))
        Number(total.label, 42, Modifier.fillMaxWidth(), C.text)
        if (total.foreign) total.breakdown.forEach { (currency, cents) ->
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(Donations.money(cents, currency), Modifier.weight(1f), color = C.text, style = small)
                if (currency != Donations.RM) Text(total.converted[currency]?.let { "≈ " + Donations.money(it, Donations.RM) } ?: "Pending",
                    Modifier.weight(1f), textAlign = TextAlign.End, color = soft, style = small)
            }
        }
        Row(Modifier.padding(top = 9.dp), Arrangement.spacedBy(26.dp)) { Column { Number(Fmt.n(p.count), 20, color = C.text); Text(if (p.count == 1) "donation" else "donations", color = soft, style = small) }; if (total.pending) Column(Modifier.weight(1f)) { Number("Pending", 20); Muted("largest") } else p.largest?.let { l -> Column(Modifier.weight(1f)) { Number(if (l.currency == Donations.RM) l.money else "≈ " + Donations.money(p.book.value(l)!!, Donations.RM), 20, Modifier.fillMaxWidth(), C.text); Text("largest, ${l.name}", color = soft, style = small, maxLines = 1, overflow = TextOverflow.Ellipsis) } } } } }

@Composable private fun Given(p: DonationPage, total: Boolean, side: Dp, open: (Donation) -> Unit) { val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }; val s = rememberLazyGridState(); val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val live = p.live.filter { it.test == 0L }
    val outside = p.outside.filter { it.test == 0L }
    val tests = (p.live + p.outside).filter { it.test != 0L }.distinctBy { it.key }.sortedByDescending { it.at }
    var expanded by remember(p.sessionId) { mutableStateOf(false) }
    var pending by remember(p.sessionId) { mutableStateOf<Set<String>?>(null) }
    pending?.let { keys ->
        Ask("Clear test donations?", "Remove ${keys.size} marked tests from this list on this device? Real donations will stay. This cannot be undone.",
            "Clear tests", true, { pending = null }) {
            scope.launch {
                val removed = withContext(Dispatchers.IO) { app.production.store.clearDonationTests(keys) }
                app.notice.value = Notice("Test donations removed: $removed")
            }
        }
    }
    val newest = (live.firstOrNull() ?: outside.firstOrNull())?.key; LaunchedEffect(newest) { if (s.firstVisibleItemIndex <= 2) s.animateScrollToItem(0) }
    Box(Modifier.fillMaxSize()) { LazyVerticalGrid(GridCells.Adaptive(if (LocalHost.current.isPhone) 320.dp else 264.dp), Modifier.fillMaxSize(), s, PaddingValues(start = side, end = edge, top = 2.dp, bottom = 20.dp + LocalNavSpace.current), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (total) item(key = "total", span = whole) { Total(p) }
        if (live.isEmpty()) item(key = "none", span = whole) {
            Empty(if (p.sessionId == null) "No LIVE right now" else "No donations in this LIVE",
                if (p.sessionId == null) "Past LIVEs are in Sessions." else "Donations appear here during your LIVE.", icon = Icons.Heart)
        } else items(live.size, key = { "l" + live[it].key }) { DonationTile(live[it], !p.total.pending && live[it].key == p.largest?.key && p.count > 1, false, open) }
        if (tests.isNotEmpty()) {
            item(key = "tests", span = whole) {
                Panel(gap = 6.dp) {
                    Row(Modifier.fillMaxWidth().actionable { expanded = !expanded }.heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Test donations (${tests.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(if (expanded) "Hide" else "Show", color = C.link, style = MaterialTheme.typography.labelLarge)
                    }
                    if (expanded) {
                        Muted("Excluded from totals. Clearing tests only affects this device.")
                        Btn("Clear test donations", { pending = tests.map { it.key }.toSet() }, danger = true, icon = Icons.Delete)
                    }
                }
            }
            if (expanded) items(tests.size, key = { "t" + tests[it].key }) { DonationTile(tests[it], false, true, open) }
        }
        if (outside.isNotEmpty()) {
            item(key = "outside", span = whole) { Head("Not during a LIVE", Icons.History, Hue.BLUE, Modifier.padding(top = 8.dp)) { Muted(Fmt.n(outside.size)) } }
            items(outside.size, key = { "o" + outside[it].key }) { DonationTile(outside[it], false, true, open) }
        }
    }
        LocalBar.current(s, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
}

/** One donation: who, how much, and what they said. */
@Composable private fun DonationTile(d: Donation, largest: Boolean, day: Boolean, open: (Donation) -> Unit) { val shape = RoundedCornerShape(cardRadius); val test = d.test != 0L; val quiet = d.message.isEmpty()
    var menu by remember(d.key) { mutableStateOf(false) }
    var deleting by remember(d.key, d.test) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (deleting) ConfirmDonationRemoval(d, scope, { deleting = false }) {}
    Column(Modifier.fillMaxWidth().glass(cardRadius).clip(shape).then(if (largest) Modifier.border(1.5.dp, C.gold.copy(alpha = 0.7f), shape) else Modifier).actionable(onClickLabel = "Details") { open(d) }.padding(13.dp), Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { UiAvatar(d.name, null, 40)
            Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Text(d.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis); if (largest) Icon(Icons.Crown, "The largest", Modifier.size(16.dp), tint = C.gold) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { Muted(if (day) Fmt.date(d.at) else Fmt.clock(d.at)); Kind(d); if (test) Text("Test", color = C.info, style = MaterialTheme.typography.labelSmall) } }
            Box {
                IconBtn(Icons.MoreVert, "Donation options") { menu = true }
                Menu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("View details") }, onClick = { menu = false; open(d) })
                    DropdownMenuItem(text = { Text("Delete this donation", color = C.error) }, onClick = { menu = false; deleting = true })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Number(d.money, 21, Modifier.weight(1f), if (test) C.muted else C.link); if (quiet) { ToPlayers(d); Replay(d, d.sent.any { it.isVideo }, round = true) } }
        if (!quiet) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Bubble(Modifier.weight(1f)) { Text(d.message, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp), maxLines = 3, overflow = TextOverflow.Ellipsis) }; ToPlayers(d); Replay(d, d.sent.any { it.isVideo }, round = true) } } }

/** What came with a donation. */
@Composable private fun Kind(d: Donation) { val l = d.sent; val (icon, text) = when { l.any { it.isVideo } -> Icons.PlayArrow to "Video"; l.isNotEmpty() -> Icons.VolumeUp to "Voice"; else -> return }
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(14.dp), tint = C.link); Text(text, Modifier.padding(start = 2.dp), color = C.link, style = MaterialTheme.typography.labelSmall, maxLines = 1) } }

/** Shows a donation again, as often as wanted, but not while one is still on the screen: until then the button of that one ends it. */
@Composable private fun Replay(d: Donation, video: Boolean, primary: Boolean = false, /** Only the sign: the card is small. */ round: Boolean = false) { val app = LocalApp.current; val host = LocalHost.current; val busy by app.donationBusy.collectAsState()
    if (round && busy != d.key) Play(if (video) "Play video" else "Show again", busy == null, 38) { app.showDonation(d, video) { host.openLink(it) } }
    else if (busy == d.key) Btn("Stop", { app.stopDonation() }, danger = true, icon = Icons.Stop) else Btn(if (video) "Play video" else "Show again", { app.showDonation(d, video) { host.openLink(it) } }, enabled = busy == null, primary = primary) }

/** Only when the donor wrote a game ID: otherwise there is nobody to put on the list. */
@Composable private fun ToPlayers(d: Donation) { val app = LocalApp.current; val id = remember(d.key) { ChatIds.of(d.name, d.message, d.at) } ?: return; val list by app.players.collectAsState(); if (list.sessionId == null) return
    if (list.waiting.any { Vips.key(it.game_id) == Vips.key(id.gameId) }) Icon(Icons.CheckCircle, "On the player list", Modifier.padding(horizontal = 12.dp).size(22.dp), tint = C.link)
    else IconBtn(Icons.SportsEsports, "Put ${d.name} on the player list, ID ${id.gameId}") { app.addPlayers(listOf(id.asPlayer)); app.notice.value = Notice("${id.name.ifEmpty { "ID ${id.gameId}" }} is on the player list") } }

@Composable private fun ConfirmDonationRemoval(d: Donation, scope: CoroutineScope, dismiss: () -> Unit, close: () -> Unit) {
    val app = LocalApp.current
    Ask(if (d.test != 0L) "Delete this test?" else "Delete this real donation?",
        "${d.name} · ${d.money} · ${Fmt.date(d.at)}\n\nDelete on this device only? This cannot be undone.",
        "Delete", true, dismiss) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { app.production.store.deleteDonation(d) }
            app.notice.value = Notice(if (ok) "Donation deleted on this device" else "Donation changed. Check it again.", !ok)
            close()
        }
    }
}

@Composable internal fun DonationDetails(d: Donation, close: () -> Unit) { val app = LocalApp.current; val scope = rememberCoroutineScope()
    val host = LocalHost.current; val clip = d.sent.firstOrNull { it.isVideo }; val voice = d.sent.firstOrNull { !it.isVideo }
    var deleting by remember(d.key, d.test) { mutableStateOf(false) }
    if (deleting) {
        ConfirmDonationRemoval(d, scope, { deleting = false }, close)
        return
    }
    Sheet(d.name, close, { Replay(d, clip != null, true) }, { Btn("Close", close) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(d.money, color = C.link, style = MaterialTheme.typography.headlineSmall); if (d.message.isNotEmpty()) SelectionContainer { Text(d.message, style = MaterialTheme.typography.bodyLarge) }; Muted(Fmt.date(d.at)); if (clip != null) TextBtn("Open the video on this " + if (host.isPhone) "phone" else "computer", { host.openLink(clip.url) }, more = true) else if (voice != null) TextBtn("Listen in the browser", { host.openLink(voice.url) }, more = true); Line()
        if (d.test == 0L) DonationConversion(d)
        Toggle("This was a test", "Tests are never counted.", d.test != 0L) { on -> scope.launch(Dispatchers.IO) { app.production.store.setDonationTest(d.key, on) } }
        Btn("Delete this donation", { deleting = true }, danger = true, icon = Icons.Delete)
    } }
}

@Composable private fun TopDonors(p: DonationPage, start: Dp, end: Dp, faces: Boolean = false) {
    var selected by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    selected?.let { (key, live) ->
        val rows = (if (live) p.live else p.history).filter { it.test == 0L && Donations.donorId(it) == key }
        DonationHistory(rows) { selected = null }
    }
    Listing(Modifier.fillMaxSize()) {
        fun part(title: String, donors: List<Donor>, live: Boolean) {
            if (donors.isEmpty()) return
            item {
                Column(Modifier.padding(start = start, end = end, top = if (live) 2.dp else 16.dp, bottom = 3.dp)) {
                    Text(title, color = C.muted, style = MaterialTheme.typography.labelLarge)
                    if (donors.any { it.total.pending }) Muted("Provisional ranking · conversion pending")
                }
            }
            items(minOf(donors.size, 20), key = { "$live:" + donors[it].id }) { i ->
                val donor = donors[i]
                Row(Modifier.fillMaxWidth().padding(start = start, end = end, top = 6.dp, bottom = 6.dp)
                    .then(if (faces) Modifier.glass(cardRadius) else Modifier)
                    .clip(RoundedCornerShape(cardRadius)).actionable(onClickLabel = "View donations") { selected = donor.id to live }
                    .padding(if (faces) 12.dp else 2.dp).semantics(true) {},
                    Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                    Fixed {
                        Text(if (donor.total.pending) "–" else (i + 1).toString(), Modifier.width(18.dp),
                            color = if (donor.total.pending) C.muted else MEDALS.getOrNull(i) ?: C.muted,
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    }
                    UiAvatar(donor.name, null, if (faces) 44 else 34)
                    DonorSummary(donor, Modifier.weight(1f))
                }
            }
        }
        part("This LIVE", p.top, true)
        part("Since the beginning", p.topEver, false)
        if (p.top.isEmpty() && p.topEver.isEmpty()) item { Empty("Nobody yet", "Who gave most stands here.", icon = Icons.Leaderboard) }
    }
}

// ------------------------------------------------------------------ connection

/** One thing to do. [done]: it is known to have worked. */
@Composable private fun Step(n: Int, text: String, done: Boolean, content: @Composable ColumnScope.() -> Unit = {}) = Row(Modifier.padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tiled(28, if (done) C.accent else C.surface2) { if (done) Icon(Icons.Check, "Done", Modifier.size(17.dp), tint = C.onAccent) else Text("$n", color = C.link, style = MaterialTheme.typography.titleSmall) }
    Column(Modifier.weight(1f).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { Text(text, style = MaterialTheme.typography.bodyMedium); content() } }

/** The streamer only needs the code. Making the connection is for whoever has the relay, so it stands behind a button. */
@Composable private fun ConnectSociabuzz() { val app = LocalApp.current; val s by app.settings.collectAsState(); val live by app.production.monitor.state.collectAsState(); var url by remember(s.relayUrl) { mutableStateOf(s.relayUrl) }; var name by remember(live.username) { mutableStateOf(live.username.orEmpty()) }; var code by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf(false) }; var here by rememberSaveable { mutableStateOf(false) }
    Panel(gap = 10.dp) { Head("Connect Sociabuzz", Icons.HeartFull, Hue.PINK)
        Text("Donations appear on the screen of the LIVE and are counted here.", style = MaterialTheme.typography.bodyMedium)
        Muted("With an invite link this connects by itself. Otherwise open Sociabuzz, Settings on the other device and copy its code.")
        Field(code, { code = it.trim(); wrong = false }, Modifier.fillMaxWidth(), label = "Code", hint = "LRSB1.…", wrong = wrong); if (wrong) Banner("This is not a code from LiveRelay.", Tone.WARN, icon = Icons.Warning)
        Btn("Connect", { if (app.openInvite(code)) code = "" else wrong = !app.joinSociabuzz(code) }, primary = true, enabled = code.isNotEmpty(), icon = Icons.Link) }
    if (!here) Btn("Set up on this device", { here = true }) else Panel(gap = 10.dp) { Head("Set up on this device", Icons.Settings, Hue.VIOLET)
        Field(url, { url = it.trim() }, Modifier.fillMaxWidth(), label = "Address of your relay", hint = "https://…", wrong = url.isNotEmpty() && !url.startsWith("https://"))
        Field(name, { name = it.trim() }, Modifier.fillMaxWidth(), label = "TikTok username of the streamer", hint = "Who gets the donations", prefix = "@"); Muted("Donations are counted for the LIVEs of this person only.")
        Btn("Connect", { app.connectSociabuzz(url, name) }, primary = true, enabled = url.startsWith("https://") && url.length > 12 && name.isNotBlank(), icon = Icons.Link) } }

@Composable private fun Connected(s: DonationState, arrived: Boolean) { val app = LocalApp.current; val scope = rememberCoroutineScope(); val peers by app.peers.peers.collectAsState(); var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }; var leave by remember { mutableStateOf(false) }
    fun run(f: suspend () -> String?) { busy = true; problem = null; scope.launch { try { problem = f() } catch (e: CancellationException) { throw e } finally { busy = false } } }
    // Everything has worked once: from then on the steps are only in the way.
    val works = arrived && s.tokenSet == true && (s.last == null || s.last!!.result in GOOD); var steps by rememberSaveable(works) { mutableStateOf(!works) }
    if (leave) Leave({ leave = false }) { everywhere -> run { app.sociabuzz.disconnect(everywhere) } }
    Panel(gap = 6.dp) { Head("Connection", Icons.Link, Hue.GREEN)
        Badge(if (s.online) Icons.CheckCircle else if (s.problem != null) Icons.Warning else Icons.Sync, if (s.online) "Connected" else s.problem ?: "Connecting…", if (s.online) C.link else if (s.problem != null) C.warn else C.muted)
        if (s.setup.streamer.isNotEmpty()) Muted("Counted for the LIVEs of @${s.setup.streamer}"); s.last?.let { l -> Badge(if (l.result in GOOD) Icons.CheckCircle else Icons.Warning, "${Fmt.ago(l.at)}: ${told(l)}", if (l.result in GOOD) C.link else C.warn, Modifier.padding(top = 4.dp)) }
        if (!steps) TextBtn("Show the steps in Sociabuzz", { steps = true }, more = true) }
    if (steps) Panel(gap = 4.dp) { Head("Do this once in Sociabuzz", Icons.ListAlt, Hue.GOLD); SociabuzzSteps(s, busy) { f -> run(f) }; problem?.let { Banner(it, Tone.ERROR, icon = Icons.Error) } }
    Panel(gap = 10.dp) { Head("Other devices", Icons.Phone, Hue.BLUE); val on = peers.filter { it.online }; if (on.isNotEmpty()) Btn("Use it on ${on.joinToString(" and ") { it.name }} too", { app.shareSociabuzz() }, primary = true, icon = Icons.Link)
        CopyWide("Copy the code for another device", Donations.code(s.setup)); Muted("Whoever has this code can read the donations. Send it only to your own devices or to a moderator you trust.") }
    Btn("Disconnect Sociabuzz", { leave = true }, danger = true, enabled = !busy) }

/** The names in quotation marks are those Sociabuzz itself uses (its help, "Webhook", read on 31 December 2026). */
@Composable private fun SociabuzzSteps(s: DonationState, busy: Boolean, run: (suspend () -> String?) -> Unit) { val app = LocalApp.current; val host = LocalHost.current; var token by remember { mutableStateOf("") }; var help by remember { mutableStateOf(false) }; val called = s.last != null; val good = s.last?.result in GOOD
    Step(1, "Log in to Sociabuzz.", called) { Btn("Open Sociabuzz", { host.openLink("https://sociabuzz.com") }) }
    Step(2, "On TRIBE press “Edit & Settings”, then “Integrations”, then “Webhook”.", called)
    Step(3, "Set the webhook integration to ON.", called)
    Step(4, "In Sociabuzz, paste this address into “Webhook URL”:", called) { Text(s.setup.webhook, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis); CopyWide("Copy the address", s.setup.webhook) }
    Step(5, if (s.tokenSet == true) "“Webhook Token” is saved here." else "In Sociabuzz, copy “Webhook Token”. Then save it here.", s.tokenSet == true && s.last?.result != "token") { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(token, { token = it.trim().take(300) }, Modifier.weight(1f), hint = if (s.tokenSet == true) "Another token" else "Token", secret = true); Btn("Save", { val t = token; run { app.sociabuzz.setToken(t).also { if (it == null) token = "" } } }, enabled = token.isNotEmpty() && !busy, primary = s.tokenSet != true) } }
    Step(6, "Press “Test Notification”. A test appears here and is never counted.", good) { Muted("If Sociabuzz asks for a “Webhook HTTP Test Response”: LiveRelay answers with 200.")
        val l = s.last; if (l == null) Badge(Icons.Sync, "Nothing has arrived from Sociabuzz yet.", C.muted) else if (!good) Badge(Icons.Warning, "${Fmt.ago(l.at)}: ${told(l)}", C.warn)
        if (!good) { if (!help) TextBtn("The test does not arrive?", { help = true }, more = true) else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { listOf("“Connected” has to stand at the top of this page.", "The integration in Sociabuzz has to be ON, and the whole address has to stand in “Webhook URL”.", "If the page in Sociabuzz has a button to save, press it before the test.", "Copy the token once more and save it here.").forEach { Muted("•  $it") } } } } }
private val GOOD = setOf("ok", "test", "twice")
private fun told(l: LastCall) = when (l.result) { "ok" -> "a donation arrived"; "test" -> "a test arrived"; "twice" -> "a donation arrived that was here already"; "no-token" -> "Sociabuzz called, but no token was saved here"; "token" -> "Sociabuzz called with a different token"; "no-amount" -> "Sociabuzz sent no amount. It sent: ${l.fields.joinToString().ifEmpty { "nothing" }}"; else -> l.result }

@Composable private fun Leave(close: () -> Unit, go: (Boolean) -> Unit) { var all by remember { mutableStateOf(false) }
    Sheet("Disconnect Sociabuzz?", close, { Btn("Disconnect", { close(); go(all) }, danger = true) }) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text("Donations that were stored here stay.", color = C.muted, style = MaterialTheme.typography.bodyMedium); Toggle("For every device", "Deletes the address and what waits there. Sociabuzz then needs a new address.", all) { all = it } } } }

@Composable private fun CopyWide(text: String, what: String) { val host = LocalHost.current; var done by remember { mutableIntStateOf(0) }; LaunchedEffect(done) { if (done > 0) { kotlinx.coroutines.delay(1_800); done = 0 } }; Btn(if (done > 0) "Copied" else text, { host.copy(what); done++ }, icon = if (done > 0) Icons.Check else Icons.ContentCopy) }

// ------------------------------------------------------------------ how it looks

@Composable private fun DonationLookSection() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val a = s.alerts; val r = a.donation; val l = a.donations; val sounds by app.sounds.collectAsState(); val scope = rememberCoroutineScope(); var pick by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var word by remember { mutableStateOf("") }
    fun rule(f: (AlertRule) -> AlertRule) = app.saveAlerts { it.copy(donation = f(it.donation)) }
    fun look(f: (DonationLook) -> DonationLook) = app.saveAlerts { it.copy(donations = f(it.donations)) }
    fun add() { scope.launch { try { host.pickSound()?.let { (name, file) -> busy = true; val x = app.addSound(name, file); rule { it.copy(sound = x) }; app.previewDonation() } } catch (e: CancellationException) { throw e } catch (e: Exception) { app.notice.value = Notice("Sound not added: ${e.message}", true) } finally { busy = false } } }
    if (pick) AlertDialogBox("Donations", r, sounds, busy, { pick = false }, { app.previewDonation() }, { x -> rule { it.copy(sound = x) }; if (x.isNotEmpty()) app.previewAlert(AlertKind.DONATION, instead = true) }, ::add, { n -> rule { n } }) {}
    val testing by app.testing.collectAsState(); val shown by app.donationBusy.collectAsState(); var loading by remember { mutableStateOf(false) }
    fun picture() { scope.launch { try { host.pickPicture()?.let { (name, file) -> loading = true; app.addDonationPicture(name, file) } } catch (e: CancellationException) { throw e } catch (e: Exception) { app.notice.value = Notice("Picture not added: ${e.message}", true) } finally { loading = false } } }
    Panel(gap = 10.dp) { Head("On the screen of the LIVE", Icons.Visibility, Hue.SKY)
        val device = if (host.isPhone) "phone" else "computer"
        Toggle("Show donations on this $device", "Name, amount and message. Viewers see it when you share this screen.", r.enabled) { on -> rule { it.copy(enabled = on) } }
        if (r.enabled && (!s.alertsOnThisDevice || !a.enabled)) Banner("Alerts are switched off on this $device, so donations are only counted here. Switch them on under Sounds and pop-ups.", Tone.INFO, Modifier.padding(bottom = 10.dp), Icons.Info)
        if (r.enabled) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { DonationScreen(l, a.popup.size) { v -> look { it.copy(place = v) } }
            Btn("Show an example", { app.previewDonation() }, enabled = !testing && shown == null, primary = true, icon = Icons.PlayArrow); Line()
            Row(Modifier.fillMaxWidth().actionable(onClickLabel = "Choose opening sound") { pick = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Opening sound", style = MaterialTheme.typography.titleSmall); Muted(if (r.sound.isEmpty()) "None. Add your own." else SoundLibrary.name(r.sound)) }; Icon(Icons.ChevronRight, null, Modifier.size(20.dp), tint = C.link) }
            Choice("Pop-up from", l.minCents, (AMOUNTS + l.minCents).distinct().sorted(), { if (it == 0L) "Every donation" else Donations.money(it, Donations.RM) }, Modifier.fillMaxWidth()) { v -> look { it.copy(minCents = v) } }
            Row(horizontalArrangement = chips) { Choice("Picture", l.picture, DonationPicture.entries, { it.label }, Modifier.weight(1f)) { v -> if (v == DonationPicture.OWN && l.own.isEmpty()) picture() else look { it.copy(picture = v) } }; Choice("Colour", l.color, DonationColor.entries, { it.label }, Modifier.weight(1f)) { v -> look { it.copy(color = v) } } }
            if (l.picture == DonationPicture.OWN || loading) Btn(if (loading) "Adding the picture…" else "Choose another picture or GIF", ::picture, enabled = !loading, icon = Icons.Add)
            if (host.popups.turns) Muted("Held sideways it is always small at the top, and touches go through to the game.")
            Column { Text("Stays for ${l.seconds} seconds", style = MaterialTheme.typography.bodyMedium); Slide(l.seconds.toFloat(), { v -> look { it.copy(seconds = Math.round(v)) } }, 4f..20f, steps = 15, about = "Seconds for a donation") }; Line()
            Toggle("Show the message", null, l.message) { on -> look { it.copy(message = on) } }; Line()
            Toggle("Play voice messages", "After the opening sound. Sociabuzz switches them on under “Edit & Settings”, “Supporter Related Settings”.", l.voice) { on -> look { it.copy(voice = on) } }; Line()
            Toggle("Hide bad words and links", "Phone numbers too. They become •••. On this page you always see the whole message.", l.hide) { on -> look { it.copy(hide = on) } }
            if (l.hide) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(word, { word = it.take(40) }, Modifier.weight(1f), hint = "Another word to hide"); Btn("Add", { val w = word.trim(); look { it.copy(words = (it.words + w).distinctBy(String::lowercase).takeLast(200)) }; word = "" }, enabled = word.isNotBlank()) }
                l.words.forEach { w -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(w, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); IconButton({ look { it.copy(words = it.words - w) } }) { Icon(Icons.Close, "Remove $w", Modifier.size(18.dp), tint = C.muted) } } } }
            Muted("The size is that of the other pop-ups.") } } }
/** A donation as it will stand on the screen, which is where its place is chosen too. */
@Composable private fun DonationScreen(l: DonationLook, size: app.liverelay.core.alerts.PopupSize, set: (Float) -> Unit) { val upright = LocalHost.current.isPhone; val aw = if (upright) 380f else 900f; val ah = if (upright) 640f else 470f; val card = remember { DonationCard("example", "Ali", "RM10", "Terbaik bang, main elok-elok!") }
    Box(Modifier.fillMaxWidth(), Alignment.Center) { GameScreen(Modifier.then(if (upright) Modifier.width(230.dp) else Modifier.fillMaxWidth()).aspectRatio(aw / ah)) { val k = maxWidth.value / aw; val high = DonationGeometry.height(size); val w = DonationGeometry.width(aw, false, size); fun top(v: Float) = PopupGeometry.MARGIN + v * (ah - high - 2 * PopupGeometry.MARGIN)
        HEIGHTS.forEach { (n, v) -> if (kotlin.math.abs(v - l.place) > 0.02f) { val tall = 24f; val y = (top(v) + v * high) * k - v * tall; Box(Modifier.fillMaxSize(), Alignment.TopEnd) { Box(Modifier.offset(y = y.coerceIn(0f, ah * k - tall).dp).padding(end = 6.dp).size(if (upright) 34.dp else 54.dp, tall.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x33000000)).border(1.4.dp, Color.White.copy(alpha = 0.75f), RoundedCornerShape(8.dp)).actionable(onClickLabel = n) { set(v) }.semantics { contentDescription = n }) } } }
        Box(Modifier.fillMaxSize(), Alignment.TopCenter) { Shrunk(k) { Box(Modifier.padding(top = top(l.place).dp).width((w / size.scale).dp)) { DonationOverlay(if (l.message) card else card.copy(message = ""), l, 0, size, false, {}, Modifier.fillMaxWidth()) } } } } } }
private val HEIGHTS = listOf("Top" to 0f, "Above the middle" to 0.3f, "Middle" to 0.5f, "Below the middle" to 0.75f, "Bottom" to 1f)
private val AMOUNTS = listOf(0L, 100L, 200L, 500L, 1_000L, 2_000L, 5_000L, 10_000L)

@Composable private fun StoredDonations(p: DonationPage) { val app = LocalApp.current; val scope = rememberCoroutineScope(); var wipe by remember { mutableStateOf(false) }; if (p.live.isEmpty() && p.outside.isEmpty() && p.topEver.isEmpty()) return
    if (wipe) Ask("Delete every donation?", "All donations stored on this device are removed. This cannot be undone. Nothing changes in Sociabuzz.", "Delete everything", true, { wipe = false }) { scope.launch { withContext(Dispatchers.IO) { app.production.store.deleteDonations() }; app.notice.value = Notice("All donations were deleted") } }
    Panel(gap = 10.dp) { Head("Stored on this device", Icons.Data, Hue.SKY); Muted("Deleting a LIVE does not delete its donations."); Btn("Delete all donations", { wipe = true }, danger = true, icon = Icons.Delete) } }
