package app.liverelay.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.AlertRule
import app.liverelay.core.alerts.SoundLibrary
import app.liverelay.core.app.Notice
import app.liverelay.core.donations.*
import app.liverelay.core.players.ChatIds
import app.liverelay.core.players.Vips
import app.liverelay.db.Donation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Donation.money get() = Donations.money(cents, currency)
private val chips = Arrangement.spacedBy(9.dp)

/** Everything about donations: those of the LIVE on screen, who gave most, and how they appear. */
@Composable fun SociabuzzScreen() { val app = LocalApp.current; val state by app.sociabuzz.state.collectAsState(); val page by app.donations.collectAsState(); val side = edge
    var part by rememberSaveable { mutableIntStateOf(0) }; var open by remember { mutableStateOf<Donation?>(null) }
    // Taken from the page, so that a change made in the window is seen in it.
    open?.let { o -> DonationDetails((page.live + page.outside).firstOrNull { it.key == o.key } ?: o) { open = null } }
    if (!state.setup.ready && page.live.isEmpty() && page.outside.isEmpty()) return Scrolling(gap = 18.dp) { Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { ConnectSociabuzz() } }
    Column(Modifier.fillMaxSize()) {
        Segments(part, (LocalHost.current.isPhone && LocalDensity.current.fontScale > 1.15f).let { big -> listOf(0 to (if (big) "List" else "Donations"), 1 to (if (big) "Top" else "Top donors"), 2 to "Settings") }, Modifier.padding(start = side, end = side, top = 2.dp, bottom = 8.dp).widthIn(max = 560.dp)) { part = it }
        if (part == 2) return@Column Scrolling(gap = 20.dp) { if (state.setup.ready) Two({ Connected(state) }, { DonationLookSection() }) else Two({ ConnectSociabuzz() }, { DonationLookSection() }); StoredDonations(page) }
        trouble(state)?.let { (text, error) -> Banner(text, if (error) Tone.WARN else Tone.INFO, Modifier.padding(start = side, end = side, bottom = 10.dp), if (error) Icons.Warning else Icons.Info, "Settings", true, { part = 2 }) }
        if (part == 1) TopDonors(page) else Given(page) { open = it }
    }
}

/** What stands in the way, in one sentence. True when something is wrong rather than not finished. */
private fun trouble(s: DonationState): Pair<String, Boolean>? = when { !s.setup.ready -> "Not connected to Sociabuzz." to false; s.problem != null -> s.problem!! to true; s.tokenSet == false -> "The token from Sociabuzz is still missing." to false
    s.last?.result == "token" -> "Sociabuzz sent something, but its token is a different one. Copy the token again." to true
    s.last?.result == "no-amount" -> "Sociabuzz sent something without an amount that LiveRelay understands." to true; else -> null }

// ------------------------------------------------------------------ this LIVE

@Composable private fun Given(p: DonationPage, open: (Donation) -> Unit) { val side = edge; val phone = LocalHost.current.isPhone
    Listing(Modifier.fillMaxSize(), feedState((p.live.firstOrNull() ?: p.outside.firstOrNull())?.at)) {
        item { val rm = p.sums.firstOrNull { it.first == Donations.RM }?.second ?: 0L; val rest = p.sums.filter { it.first != Donations.RM }; Column(Modifier.padding(start = side, end = side, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Figures(listOf(Figure("This LIVE", Donations.money(rm, Donations.RM), Icons.Heart), Figure("Donations", Fmt.n(p.count), Icons.CardGiftcard), Figure("Largest", p.largest?.money ?: "—", Icons.Leaderboard, p.largest?.name)), if (!phone) 3 else if (LocalDensity.current.fontScale > 1.15f) 1 else 2)
            if (rest.isNotEmpty()) Muted("Also ${rest.joinToString(" and ") { (c, n) -> Donations.money(n, c) }}. Other currencies are never added to RM.") } }
        if (p.live.isEmpty()) item { Empty(if (p.sessionId == null) "No LIVE yet" else "No donations in this LIVE", "A donation through Sociabuzz appears here and on the screen of the LIVE.", icon = Icons.Heart) } else rows(p.live, "l", open)
        if (p.outside.isNotEmpty()) { item { Section("Not during a LIVE · ${Fmt.n(p.outside.size)}", Modifier.padding(start = side, end = side, top = 22.dp)) {} }; rows(p.outside.take(200), "o", open, true) }
    }
}

private fun LazyListScope.rows(l: List<Donation>, id: String, open: (Donation) -> Unit, day: Boolean = false) = items(l.size, key = { id + l[it].key }) { i -> val d = l[i]; val app = LocalApp.current
    Column(Modifier.padding(horizontal = edge)) { Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Details") { open(d) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(d.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); if (d.test != 0L) Text("Test", color = C.info, style = MaterialTheme.typography.labelSmall) }
            Text(d.money, color = if (d.test != 0L) C.muted else C.link, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text((if (day) Fmt.date(d.at) else Fmt.time(d.at)) + if (d.message.isEmpty()) "" else " · ${d.message}", color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        ToPlayers(d); Btn("Show again", { app.showDonation(d) }) }
        Line() } }

/** Only when the donor wrote a game ID: otherwise there is nobody to put on the list. */
@Composable private fun ToPlayers(d: Donation) { val app = LocalApp.current; val id = remember(d.key) { ChatIds.of(d.name, d.message, d.at) } ?: return; val list by app.players.collectAsState(); if (list.sessionId == null) return
    if (list.waiting.any { Vips.key(it.game_id) == Vips.key(id.gameId) }) Icon(Icons.CheckCircle, "On the player list", Modifier.padding(horizontal = 12.dp).size(22.dp), tint = C.link)
    else IconBtn(Icons.SportsEsports, "Put ${d.name} on the player list, ID ${id.gameId}") { app.addPlayers(listOf(id.asPlayer)); app.notice.value = Notice("${id.name.ifEmpty { "ID ${id.gameId}" }} is on the player list") } }

@Composable private fun DonationDetails(d: Donation, close: () -> Unit) { val app = LocalApp.current; val scope = rememberCoroutineScope()
    Sheet(d.name, close, { Btn("Show again", { app.showDonation(d) }, primary = true) }, { Btn("Close", close) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(d.money, color = C.link, style = MaterialTheme.typography.headlineSmall); if (d.message.isNotEmpty()) SelectionContainer { Text(d.message, style = MaterialTheme.typography.bodyLarge) }; Muted(Fmt.date(d.at)); Line()
        Toggle("This was a test", "Tests are never counted.", d.test != 0L) { on -> scope.launch(Dispatchers.IO) { app.production.store.setDonationTest(d.key, on) } } } } }

@Composable private fun TopDonors(p: DonationPage) { val side = edge
    Listing(Modifier.fillMaxSize()) {
        fun part(title: String, l: List<Donor>, id: String) { if (l.isEmpty()) return; item { Section(title, Modifier.padding(start = side, end = side, top = if (id == "e") 22.dp else 4.dp)) {} }
        items(minOf(l.size, 20), key = { "$id${l[it].name}" }) { i -> val d = l[i]; Column(Modifier.padding(horizontal = side)) { Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.width(30.dp), color = if (i == 0) C.gold else C.muted, style = MaterialTheme.typography.titleSmall)
            Column(Modifier.weight(1f)) { Text(d.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Muted(if (d.count == 1) "1 donation" else "${Fmt.n(d.count)} donations") }
            Text(d.sums.joinToString("\n") { (c, n) -> Donations.money(n, c) }, color = C.link, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End) }; Line() } } }
        part("This LIVE", p.top, "t"); part("Since the beginning", p.topEver, "e"); if (p.top.isEmpty() && p.topEver.isEmpty()) item { Empty("Nobody yet", "Who gave most, in this LIVE and altogether, stands here.", icon = Icons.Leaderboard) }
        if (p.topEver.isNotEmpty()) item { Muted("People are told apart by the name they wrote in Sociabuzz.", Modifier.padding(start = side, end = side, top = 12.dp)) } } }

// ------------------------------------------------------------------ connection

@Composable private fun Step(n: Int, text: String, content: @Composable ColumnScope.() -> Unit = {}) = Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tiled(28) { Text("$n", color = C.link, style = MaterialTheme.typography.titleSmall) }
    Column(Modifier.weight(1f).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { Text(text, style = MaterialTheme.typography.bodyMedium); content() } }

@Composable private fun ConnectSociabuzz() { val app = LocalApp.current; val s by app.settings.collectAsState(); val live by app.production.monitor.state.collectAsState(); var url by remember(s.relayUrl) { mutableStateOf(s.relayUrl) }; var name by remember(live.username) { mutableStateOf(live.username.orEmpty()) }; var code by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf(false) }
    Section("Connect Sociabuzz") { Panel(gap = 10.dp) {
        Text("Donations appear on the screen of the LIVE and are counted here.", style = MaterialTheme.typography.bodyMedium)
        Muted("Sociabuzz reports a donation to an address on the internet, not to a phone. LiveRelay uses a small relay for that, on your own free Cloudflare account. The notes of version 1.8.0 on the download page of LiveRelay explain how to put it there.")
        Field(url, { url = it.trim() }, Modifier.fillMaxWidth(), label = "Address of your relay", hint = "https://…workers.dev", wrong = url.isNotEmpty() && !url.startsWith("https://"))
        Field(name, { name = it.trim() }, Modifier.fillMaxWidth(), label = "TikTok username of the streamer", hint = "Who gets the donations", prefix = "@"); Muted("Donations are counted for the LIVEs of this person only.")
        Btn("Connect", { app.connectSociabuzz(url, name) }, primary = true, enabled = url.startsWith("https://") && url.length > 12 && name.isNotBlank(), icon = Icons.Link) } }
    Section("Already connected on another device?") { Panel(gap = 10.dp) { Muted("There, open Sociabuzz, Settings, and copy the code for another device. If the two are paired, one press there is enough and nothing has to be copied.")
        Field(code, { code = it.trim(); wrong = false }, Modifier.fillMaxWidth(), label = "Code", hint = "LRSB1.…", wrong = wrong); if (wrong) Banner("This is not a code from LiveRelay.", Tone.WARN, icon = Icons.Warning)
        Btn("Use this code", { wrong = !app.joinSociabuzz(code) }, enabled = code.isNotEmpty()) } } }

@Composable private fun Connected(s: DonationState) { val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val peers by app.peers.peers.collectAsState(); var token by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }; var leave by remember { mutableStateOf(false) }
    fun run(f: suspend () -> String?) { busy = true; problem = null; scope.launch { try { problem = f() } catch (e: CancellationException) { throw e } finally { busy = false } } }
    if (leave) Leave({ leave = false }) { everywhere -> run { app.sociabuzz.disconnect(everywhere) } }
    Section("Connection") { Panel(gap = 4.dp) {
        Badge(if (s.online) Icons.CheckCircle else if (s.problem != null) Icons.Warning else Icons.Sync, if (s.online) "Connected to your relay" else s.problem ?: "Connecting…", if (s.online) C.link else if (s.problem != null) C.warn else C.muted)
        if (s.setup.streamer.isNotEmpty()) Muted("Counted for the LIVEs of @${s.setup.streamer}"); Line(Modifier.padding(top = 8.dp))
        Step(1, "In Sociabuzz open Edit & Settings, Integrations, Webhook, and enter this address:") { Text(s.setup.webhook, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis); CopyWide("Copy the address", s.setup.webhook) }
        Step(2, if (s.tokenSet == true) "The token is saved." else "Copy the token that Sociabuzz shows there, and save it here:") { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(token, { token = it.trim().take(300) }, Modifier.weight(1f), hint = if (s.tokenSet == true) "Another token" else "Token", secret = true); Btn("Save", { val t = token; run { app.sociabuzz.setToken(t).also { if (it == null) token = "" } } }, enabled = token.isNotEmpty() && !busy, primary = s.tokenSet != true) } }
        Step(3, "Press Test Notification in Sociabuzz. A test appears here and is not counted.") { val l = s.last; if (l != null) Badge(if (l.result in GOOD) Icons.CheckCircle else Icons.Warning, "${Fmt.ago(l.at)}: ${told(l)}", if (l.result in GOOD) C.link else C.warn) else Muted("Nothing has arrived from Sociabuzz yet.") }
        problem?.let { Banner(it, Tone.ERROR, icon = Icons.Error) } }
    }
    Section("Other devices") { Panel(gap = 10.dp) { Muted("The phone of the streamer needs this connection to show donations, the computer of a moderator to count them.")
        val on = peers.filter { it.online }; if (on.isNotEmpty()) Btn("Use it on ${on.joinToString(" and ") { it.name }} too", { app.shareSociabuzz() }, primary = true, icon = Icons.Link)
        CopyWide("Copy the code for another device", Donations.code(s.setup)); Muted("Whoever has this code can read the donations. Send it only to your own devices or to a moderator you trust.") } }
    Btn("Disconnect Sociabuzz", { leave = true }, danger = true, enabled = !busy) }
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
    if (pick) AlertDialogBox("Donations", r, sounds, busy, { pick = false }, { app.previewDonation() }, { x -> rule { it.copy(sound = x) }; if (x.isNotEmpty()) app.previewDonation() }, ::add, { n -> rule { n } }) {}
    Section("On the screen of the LIVE") { Panel(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        val device = if (host.isPhone) "phone" else "computer"
        Toggle("Show donations on this $device", "Name, amount and message. Viewers see it when you share this screen.", r.enabled) { on -> rule { it.copy(enabled = on) } }
        if (r.enabled && (!s.alertsOnThisDevice || !a.enabled)) Banner("Alerts are switched off on this $device, so donations are only counted here. Switch them on under Sounds and pop-ups.", Tone.INFO, Modifier.padding(bottom = 10.dp), Icons.Info)
        if (r.enabled) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Line()
            Row(Modifier.fillMaxWidth().clickable { pick = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Sound", style = MaterialTheme.typography.titleSmall); Muted(if (r.sound.isEmpty()) "None. Add your own." else SoundLibrary.name(r.sound)) }; Icon(Icons.ChevronRight, null, Modifier.size(20.dp), tint = C.link) }
            Choice("Pop-up from", l.minCents, (AMOUNTS + l.minCents).distinct().sorted(), { if (it == 0L) "Every donation" else Donations.money(it, Donations.RM) }, Modifier.fillMaxWidth()) { v -> look { it.copy(minCents = v) } }
            Column { Text("Stays for ${l.seconds} seconds", style = MaterialTheme.typography.bodyMedium); Slide(l.seconds.toFloat(), { v -> look { it.copy(seconds = Math.round(v)) } }, 4f..20f, steps = 15, about = "Seconds for a donation") }; Line()
            Toggle("Show the message", null, l.message) { on -> look { it.copy(message = on) } }; Line()
            Toggle("Hide bad words and links", "Phone numbers too. They become •••. On this page you always see the whole message.", l.hide) { on -> look { it.copy(hide = on) } }
            if (l.hide) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(word, { word = it.take(40) }, Modifier.weight(1f), hint = "Another word to hide"); Btn("Add", { val w = word.trim(); look { it.copy(words = (it.words + w).distinctBy(String::lowercase).takeLast(200)) }; word = "" }, enabled = word.isNotBlank()) }
                l.words.forEach { w -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(w, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); IconButton({ look { it.copy(words = it.words - w) } }) { Icon(Icons.Close, "Remove $w", Modifier.size(18.dp), tint = C.muted) } } } }
            Btn("Show an example", { app.previewDonation() }, icon = Icons.PlayArrow); Muted("Place and size are those of the other pop-ups, under Sounds and pop-ups.") } } } }
private val AMOUNTS = listOf(0L, 100L, 200L, 500L, 1_000L, 2_000L, 5_000L, 10_000L)

@Composable private fun StoredDonations(p: DonationPage) { val app = LocalApp.current; val scope = rememberCoroutineScope(); var wipe by remember { mutableStateOf(false) }; if (p.live.isEmpty() && p.outside.isEmpty() && p.topEver.isEmpty()) return
    if (wipe) Ask("Delete every donation?", "All donations stored on this device are removed. This cannot be undone. Nothing changes in Sociabuzz.", "Delete everything", true, { wipe = false }) { scope.launch { withContext(Dispatchers.IO) { app.production.store.deleteDonations() }; app.notice.value = Notice("All donations were deleted") } }
    Section("Stored on this device") { Muted("Deleting a LIVE does not delete its donations."); Btn("Delete all donations", { wipe = true }, Modifier.padding(top = 10.dp), danger = true, icon = Icons.Delete) } }
