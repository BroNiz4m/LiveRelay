package app.liverelay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.diag.Level
import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.*
import app.liverelay.core.monitor.Phase
import app.liverelay.core.players.PlayerCommands
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.LiveStore
import app.liverelay.core.update.*
import kotlinx.coroutines.*
import kotlin.math.abs

private val chips = Arrangement.spacedBy(8.dp)
@Composable private fun Page(content: @Composable ColumnScope.() -> Unit) = Scrolling(gap = 18.dp, content = content)

/** A choice as a large picture with its name. */
@Composable private fun <T> Tiles(value: T, all: List<Pick<T>>, change: (T) -> Unit) = Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(9.dp)) { all.forEach { p -> val on = p.value == value; val shape = RoundedCornerShape(16.dp)
    Column(Modifier.weight(1f).clip(shape).background(if (on) C.selected else C.soft).border(2.dp, if (on) C.accent else Color.Transparent, shape).selectable(on, role = Role.RadioButton) { change(p.value) }.padding(horizontal = 4.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { HueTile(p.icon, p.hue, 44); Text(p.label, color = if (on) C.link else C.text, style = MaterialTheme.typography.labelLarge, maxLines = 1) } } }

@OptIn(ExperimentalLayoutApi::class) @Composable fun TestingScreen() {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val mode by app.mode.collectAsState(); val state by app.monitorState.collectAsState(); val snap by app.snapshot.collectAsState(); val settings by app.settings.collectAsState(); val phone = LocalHost.current.isPhone
    var rate by remember { mutableStateOf(5f) }; var drop by remember { mutableStateOf(false) }; val results = remember { mutableStateMapOf<String, TestResult>() }; var running by remember { mutableStateOf<String?>(null) }; var open by remember { mutableStateOf<String?>(null) }
    val sim = mode == Mode.SIMULATION && state.phase.active; val testing by app.testing.collectAsState()
    fun all() { scope.launch { for ((n, _) in app.selfTests.names) { running = n; results[n] = app.selfTests.run(n) }; running = null } }
    val run: @Composable () -> Unit = { Btn(if (running == null) "Run all checks" else "Running…", ::all, primary = !phone, enabled = running == null, icon = Icons.PlayArrow) }
    if (!phone) Top { run() }
    val left: @Composable ColumnScope.() -> Unit = {
        Panel(gap = 11.dp) { Head("What is recorded")
            Tiles(mode, listOf(Pick(Mode.PRODUCTION, "Your LIVE", Icons.Heart, Hue.RED), Pick(Mode.OBSERVER, "Observer", Icons.Visibility, Hue.SKY), Pick(Mode.SIMULATION, "Simulation", Icons.Science, Hue.VIOLET))) { app.switchMode(it) }
            Muted(when (mode) { Mode.PRODUCTION -> "Normal use."; Mode.OBSERVER -> "A real LIVE, only to test the connection. Kept in a separate file and never plays alerts. Use it only for a LIVE whose owner agreed."; Mode.SIMULATION -> "Invented events, created on this device. Nothing is sent to TikTok." }) }
        Panel(gap = 7.dp) { Head("Simulated LIVE", Icons.Science, Hue.VIOLET) { if (sim) Pill("Running", Hue.GREEN) }
            if (!sim) { Row { Text("Events per second", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Text("${rate.toInt()}", color = C.link, style = MaterialTheme.typography.titleSmall) }; Slide(rate, { rate = it }, 1f..100f, about = "Events per second"); Toggle("Lose the connection every 20 s", null, drop) { drop = it } }
            Toggle("Sounds and pop-ups", null, settings.simulationAlerts) { v -> app.saveSettings { it.copy(simulationAlerts = v) } }
            if (!sim) Btn("Start simulation", { app.startSimulation(rate.toDouble(), if (drop) 20 else null) }, Modifier.fillMaxWidth(), primary = true, icon = Icons.PlayArrow) else {
                fun main() = "${PlayerCommands.ADD} ${listOf("Akim", "Siti", "Raj", "Mei Ling", "Hafiz", "Farah").random()} ${(100_000_000..999_999_999).random()} (${(1000..9999).random()})"
                snap.stats?.let { x -> Row(horizontalArrangement = chips) { Stat("Gifts", Fmt.n(x.giftCount), Modifier.weight(1f), Icons.CardGiftcard, Hue.PINK); Stat("Gifters", Fmt.n(x.uniqueGifters), Modifier.weight(1f), Icons.Groups, Hue.BLUE); Stat("Coins", Fmt.n(x.giftCoins), Modifier.weight(1f), Icons.Coin, Hue.GOLD) } }
                // What can happen, each as its own picture.
                val now = !testing; val send = listOf<Triple<String, @Composable () -> Unit, () -> Unit>>(Triple("Rose × 10", { GiftPicture(SimFactory.picture(SimFactory.ROSE), 34) }) { app.tryEvent { streak(users[rnd.nextInt(50)], SimFactory.ROSE, 10, stepMs = 50) } }, Triple("Lion", { GiftPicture(SimFactory.picture(SimFactory.LION), 34) }) { app.tryEvent { listOf(gift(users[rnd.nextInt(50)], SimFactory.LION)) } },
                    Triple("Follow", { HueTile(Icons.PersonAdd, Hue.BLUE) }) { app.tryEvent { listOf(follow(users[rnd.nextInt(4000)])) } }, Triple("Subscribe", { HueTile(Icons.Bell, Hue.SKY) }) { app.tryEvent { listOf(subscribe(users[rnd.nextInt(4000)])) } }, Triple("Super Fan", { HueTile(Icons.StarFull, Hue.ORANGE) }) { app.tryEvent { listOf(superFan(users[rnd.nextInt(4000)])) } },
                    Triple("Highlight", { HueTile(Icons.Highlight, Hue.GOLD) }) { app.tryEvent { val u = users[rnd.nextInt(8, 4000)]; listOf(chat(u, "bang kalau mvp dapat main lagi kan bang"), chat(users[7], "@${u.nickname} ${Highlights.SHOW}")) } }, Triple("Moderator ${PlayerCommands.ADD}", { HueTile(Icons.SportsEsports, Hue.GREEN) }) { app.tryEvent { listOf(chat(users[7], main())) } }, Triple("Viewer ${PlayerCommands.ADD}", { HueTile(Icons.Chat, Hue.VIOLET) }) { app.tryEvent { listOf(chat(users[rnd.nextInt(8, 4000)], main())) } })
                BoxWithConstraints(Modifier.fillMaxWidth()) { val n = if (maxWidth >= 380.dp) 4 else if (largeText) 2 else 3; Column(verticalArrangement = chips) { send.chunked(n).forEach { l -> Row(horizontalArrangement = chips) { l.forEach { (t, sign, go) -> Column(Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).background(C.soft).actionable(now, role = Role.Button, onClick = go).padding(horizontal = 3.dp, vertical = 9.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) { sign(); Text(t, color = if (now) C.text else C.offText, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) } }; repeat(n - l.size) { Spacer(Modifier.weight(1f)) } } } } }
                FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Stop", { app.stopSimulation() }, danger = true, icon = Icons.Stop); Btn("Pause LIVE", { app.inject { listOf(control(ControlAction.PAUSED)) } }); Btn("Continue", { app.inject { listOf(control(ControlAction.UNPAUSED)) } }); Btn("End LIVE", { app.inject { listOf(control(ControlAction.ENDED)) } }) } } } }
    val checks: @Composable (Int) -> Unit = { n -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { app.selfTests.names.chunked(n).forEach { l -> Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) { l.forEach { (name, about) -> val r = results[name]; val busy = running == name
        Column(Modifier.weight(1f).fillMaxHeight().glass(cardRadius).clip(RoundedCornerShape(cardRadius)).actionable(enabled = running == null, onClickLabel = if (r == null) "Run" else "Details") { if (r == null) scope.launch { running = name; results[name] = app.selfTests.run(name); running = null } else open = if (open == name) null else name }.padding(12.dp), Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) { if (busy) Box(Modifier.size(40.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp) } else HueTile(if (r == null) Icons.PlayArrow else if (r.ok) Icons.Check else Icons.Error, if (r == null) Hue.BLUE else if (r.ok) Hue.GREEN else Hue.RED, 40)
                Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp)); if (r == null || busy) Muted(about) else Text(if (r.ok) "Passed in ${r.ms} ms" else "Failed", color = if (r.ok) C.good else C.error, style = MaterialTheme.typography.bodySmall) } }
            if (r != null && (open == name || !r.ok)) { r.error?.let { Text(it, color = C.error, style = MaterialTheme.typography.bodySmall) }; r.steps.forEach { s -> Muted((if (s.ok) "✓ " else "✗ ") + s.text + ": " + s.actual + if (s.ok) "" else " (expected ${s.expected})") } } } }
        repeat(n - l.size) { Spacer(Modifier.weight(1f)) } } } } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val w = maxWidth; val part = Arrangement.spacedBy(12.dp)
        if (w >= 780.dp) Scrolling(gap = 12.dp) { Row(horizontalArrangement = part) { Column(Modifier.weight(5f), part, content = left); Column(Modifier.weight(7f), part) { checks(if (w >= 980.dp) 2 else 1) } } }
        else Scrolling(gap = 12.dp) { left(); Head("Checks on this device", Icons.CheckCircle, Hue.GREEN) { if (phone) run() }; checks(1) } }
}

@OptIn(ExperimentalLayoutApi::class) @Composable fun RecoveryScreen() {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val peers by app.peers.peers.collectAsState(); val st by app.production.monitor.state.collectAsState(); val rev by app.production.store.revision.collectAsState(); val settings by app.settings.collectAsState()
    var pairing by remember { mutableStateOf(false) }; var unpair by remember { mutableStateOf<PeerStatus?>(null) }; var busy by remember { mutableStateOf(false) }; var export by remember { mutableStateOf(false) }; var locked by remember { mutableStateOf<ByteArray?>(null) }
    val runs by produceState(emptyList<app.liverelay.db.Recovery_run>(), rev / 20, peers.map { it.lastSyncAt }) { value = withContext(Dispatchers.IO) { app.production.store.read { it.recentRuns(50).executeAsList() } } }
    val sessions by produceState(emptyList<app.liverelay.db.Session>(), rev / 200, st.phase) { value = withContext(Dispatchers.IO) { app.production.store.sessions().take(30) } }
    fun say(r: Result<SyncReport>) { app.notice.value = r.fold({ Notice(if (it.merged == 0) "Nothing was missing" + (if (it.gapsLeft > 0) ". ${it.gapsLeft} gap${if (it.gapsLeft == 1) "" else "s"} remain that neither app recorded." else "") else "Recovered ${Fmt.n(it.merged)} events. ${if (it.gapsLeft > 0) "${it.gapsLeft} gap${if (it.gapsLeft == 1) "" else "s"} remain." else "No gaps remain."}") }, { Notice(it.message ?: "Recovery failed", true) }) }
    fun import(file: ByteArray, password: String?) { scope.launch { busy = true; val r = withContext(Dispatchers.IO) { runCatching { app.importBundle(file, password).second } }; busy = false; say(r) } }
    unpair?.let { p -> Ask("Remove ${p.name}?", if (p.online && p.hello?.supportsUnpair == true) "Remove this link from both devices. Other pairings stay connected." else "Remove this link here. If the other device still lists it, remove it there too.", "Remove", true, { unpair = null }) { app.peers.removePairing(p.peerId) } }
    if (pairing) PairDialog { pairing = false }
    if (export) ExportDialog(sessions, peers) { export = false }
    locked?.let { f -> var pw by remember { mutableStateOf("") }; Sheet("Password of this file", { locked = null }, { Btn("Import", { locked = null; import(f, pw) }, primary = true, enabled = pw.isNotEmpty()) }) { Field(pw, { pw = it }, Modifier.fillMaxWidth(), label = "Password", secret = true) } }
    val selected by app.screen.collectAsState()
    val chosenPhone = selected?.takeUnless { host.isPhone }
    val one = chosenPhone?.let { choice -> peers.firstOrNull { it.deviceId == choice.id } }
        ?: peers.firstOrNull { it.online } ?: peers.firstOrNull()
    if (!host.isPhone && one != null) Top { Lamp(if (one.online) C.good else C.offText, 9); Text(if (chosenPhone != null && one.deviceId == chosenPhone.id) { if (one.online) "Streaming phone online" else "Streaming phone offline" } else if (one.online) "Connected" else "Not connected", Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelLarge) }
    Page {
        Together(one, settings.relayUrl.isNotBlank() || host.isPhone, selected?.id, app.self.id)
        StreamingDevice()
        if (peers.isNotEmpty()) Panel(gap = 8.dp) {
            Head("History", Icons.History, Hue.BLUE)
            Muted("Paired devices share past LIVEs, comments and donations. Alerts stay silent.")
            for (p in peers.filter { it.online }) {
                Muted(p.name + " · " + (if (p.hello?.archive == true) p.history ?: "Ready" else "Update for full history"))
            }
            Btn("Sync All History", { app.peers.syncAllHistory() },
                enabled = peers.any { it.online && it.hello?.archive == true } && peers.none { it.checkingHistory }, icon = Icons.Sync)
        }
        Two({ Panel(gap = 8.dp) { Head(if (host.isPhone) "Your moderator" else "Pair a phone", Icons.Link, Hue.BLUE); if (host.isPhone) Waiting { pairing = true } else Inviting { pairing = true } }
        Column { if (peers.isNotEmpty()) Panel { peers.forEachIndexed { i, p -> if (i > 0) Line(Modifier.padding(vertical = 14.dp)); Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { HueTile(if (host.isPhone) Icons.Computer else Icons.Phone, if (p.online) Hue.GREEN else Hue.BLUE, 40); Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleSmall)
                    if (!host.isPhone && p.deviceId != null)
                        Muted(if (p.deviceId == selected?.id) "Streaming Device" else "Moderator")
                    Text(if (p.online) "Connected over ${if (p.transport == "LAN") "the local network" else "the relay"} · version ${p.hello?.appVersion}" else p.problem ?: "Not connected", color = if (p.online) C.link else C.muted, style = MaterialTheme.typography.bodySmall) }
                    if (p.syncing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); IconButton({ unpair = p }) { Icon(Icons.Delete, "Remove ${p.name}", Modifier.size(20.dp), tint = C.muted) } }
                if (!p.online && host.isPhone) Muted("If the computer removed this pairing, use the bin here to remove the saved link.")
                p.health?.beat?.let { b -> Muted("Reported by ${p.name}: ${runCatching { Phase.valueOf(b.phase).label }.getOrDefault(b.phase)}" + if (b.roomId != null && st.roomId != null && b.connected) (if (b.roomId == st.roomId) ", same LIVE" else ", a different LIVE") else "") }
                p.lastReport?.let { r -> Muted("Last exchange ${Fmt.ago(p.lastSyncAt!!)}: ${Fmt.n(r.merged)} recovered, ${Fmt.n(r.insideOverlap)} of them missed while connected" + if (r.divergentMinutes > 0) ". ${r.divergentMinutes} minutes may differ." else "") }
                val room = st.roomId ?: p.health?.beat?.roomId ?: sessions.firstOrNull()?.room_id
                if (p.online && room != null) Btn("Recover now", { scope.launch { busy = true; val r = runCatching { app.recover(room, p.peerId) }; busy = false; say(r) } }, enabled = !busy, icon = Icons.Sync)
            } }
            }
            if (!host.isPhone) app.peers.listenProblem?.let { Banner("Phones cannot connect to this computer: $it", Tone.ERROR, Modifier.padding(top = 10.dp), Icons.Error) }
        }
        if (peers.isNotEmpty()) Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { Head(if (host.isPhone) "What the computer may do" else "What the phone may see", Icons.Shield, Hue.GREEN, Modifier.padding(top = 6.dp, bottom = 2.dp)); if (host.isPhone) { Toggle("Let my moderator change lists", "Players, VIPs and special guests. Switched off, the paired computer can only look at them.", !settings.listsLocked) { on -> app.saveSettings { it.copy(listsLocked = !on) } }; Line() }
            Toggle("Share diagnostics with paired apps", "Shows this app's connection state and counters in the other app's Diagnostics. No names, addresses or keys.", settings.shareDiagnostics) { on -> app.saveSettings { it.copy(shareDiagnostics = on) } } }
        val history = runs.filter { it.merged > 0 || it.transport == "FILE" || it.divergent > 0 || it.quarantined > 0 }.take(15)
        if (history.isNotEmpty()) Panel(gap = 6.dp) {
            Head("Recovery history", Icons.History, Hue.BLUE)
            history.forEach { r -> KeyValue("${Fmt.date(r.started_at)} · ${mapOf("LAN" to "local network", "Relay" to "relay", "FILE" to "file")[r.transport] ?: r.transport}", "${Fmt.n(r.merged)} recovered" + (if (r.quarantined > 0) ", ${r.quarantined} rejected" else "") + (if (r.result == "GAPS_REMAIN") ", gaps remain" else if (r.divergent > 0) ", may differ" else "")) } }
        }, { Panel(gap = 4.dp) { Head("Without internet", Icons.File, Hue.GOLD)
            Muted("Save a LIVE to an encrypted file, send it to the other device any way you like, and import it there.")
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = chips, verticalArrangement = chips) { Btn("Export a LIVE", { export = true }, enabled = sessions.isNotEmpty() && !busy, icon = Icons.FileUpload); Btn("Import a file", { scope.launch { host.openFile("Choose a recovery file")?.let { (_, b) -> if (Bundle.needsPassword(b)) locked = b else import(b, null) } } }, enabled = !busy, icon = Icons.FileDownload) }
        }
        // The phone gets the address with the invitation.
        if (!host.isPhone) Panel(gap = 4.dp) { Head("Address of your relay", Icons.Cloud, Hue.SKY)
            Muted("Phone and computer meet there when they are on different networks. The invite link carries it, so nobody else has to know it."); var url by remember(settings.relayUrl) { mutableStateOf(settings.relayUrl) }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(url, { url = it }, Modifier.weight(1f), hint = "https://…", wrong = url.isNotBlank() && !url.startsWith("https://")); Btn("Save", { app.saveSettings { it.copy(relayUrl = url.trim()) }; peers.forEach { app.peers.setRelay(it.peerId, url.trim()) } }, enabled = url != settings.relayUrl && (url.isBlank() || url.startsWith("https://"))) }
        }
        })
    }
}

/** The two devices and what is between them. It can be seen whether they have found each other. */
@Composable private fun Together(p: PeerStatus?, relay: Boolean, target: String?, self: String) { val host = LocalHost.current; val on = p?.online == true; val line = if (on) C.good else C.offText; val lan = p?.transport == "LAN"
    val computer: @Composable (Modifier) -> Unit = { m -> val mine = !host.isPhone; Device(m, Icons.Computer, Hue.BLUE, if (mine) "This computer" else if (p != null) p.name else "Computer", if (mine) "Moderator" else if (on) "Connected" else p?.problem ?: "Not connected", mine || on) }
    val phoneRole = when {
        p == null -> "Standalone"
        target == self -> "Streaming Device"
        else -> "Moderator"
    }
    val phone: @Composable (Modifier) -> Unit = { m -> val mine = host.isPhone; Device(m, Icons.Phone, Hue.PINK, if (mine) "This phone" else if (p != null) p.name else "Phone", if (mine) phoneRole else if (target != null && p?.deviceId == target) { if (on) "Streaming Device · Online" else "Streaming Device · Offline" } else if (on) "Moderator · Online" else p?.problem ?: "Not connected", mine || on) }
    Row(Modifier.fillMaxWidth().glass(cardRadius).padding(horizontal = if (host.isPhone) 8.dp else 28.dp, vertical = 18.dp).semantics(true) {}, verticalAlignment = Alignment.Top) { (if (host.isPhone) phone else computer)(Modifier.weight(1.3f)); Wire(line, on, Modifier.weight(0.55f))
        Device(Modifier.weight(1f), if (lan) Icons.Wifi else Icons.Cloud, Hue.SKY, if (lan) "Same Wi-Fi" else "Relay", if (lan) "Directly" else if (relay) "On any network" else "Not set up yet", on, 0.72f); Wire(line, on, Modifier.weight(0.55f)); (if (host.isPhone) computer else phone)(Modifier.weight(1.3f)) } }
@Composable private fun Device(m: Modifier, icon: ImageVector, hue: Int, name: String, about: String, on: Boolean, size: Float = 1f) { val s = (if (LocalHost.current.isPhone) 62 else 84)
    Column(m, horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.height(s.dp), Alignment.Center) { Box(Modifier.graphicsLayer { alpha = if (on) 1f else 0.5f }) { HueTile(icon, hue, (s * size).toInt()) } }; Text(name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(about, color = C.muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis) } }
/** Dots that run along while the two are connected. */
@Composable private fun Wire(color: Color, on: Boolean, m: Modifier) = Box(m.height(if (LocalHost.current.isPhone) 62.dp else 84.dp), Alignment.Center) { Canvas(Modifier.fillMaxWidth().height(20.dp)) { val r = 2.6.dp.toPx(); val step = 11.dp.toPx(); var x = r; while (x < size.width) { drawCircle(color, r, Offset(x, size.height / 2)); x += step } }; Box(Modifier.size(24.dp).background(C.raised, CircleShape), Alignment.Center) { Icon(if (on) Icons.CheckCircle else Icons.Close, null, Modifier.size(if (on) 22.dp else 14.dp), tint = color) } }

/** On the computer: one link for the streamer, which carries everything. The short code for two people who sit beside each other stands below it. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun Inviting(short: () -> Unit) { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val i by app.peers.invite.collectAsState(); var copied by remember(i?.pairId) { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }; val ready = Invite.usable(s.relayUrl.trim().trimEnd('/'))
    fun copy(x: Invite) { host.copy(x.link()); copied = true }
    if (ask) Ask("Cancel the invitation?", "The link that you sent stops working.", "Cancel invite", true, { ask = false }) { app.peers.cancelInvite() }
    val open = i; if (open == null) { Btn("Share invite link", { copy(app.peers.createInvite(s.relayUrl)) }, primary = true, enabled = ready, icon = Icons.Link); Muted(if (ready) "Send it to the phone you want to pair. It works once, for 24 hours, also while this computer is off." else "Enter the address of your relay on this page first.", Modifier.padding(top = 7.dp)) }
    else Panel(gap = 10.dp) { Text(if (copied) "The link is copied" else "An invite link is open", style = MaterialTheme.typography.titleSmall); Text("Share it privately with the phone you want to pair. Whoever opens it first is paired.", style = MaterialTheme.typography.bodyMedium)
        Muted("Valid until ${Fmt.date(open.expiresAt)}, for one phone. You may close LiveRelay: pairing finishes when it is open again."); FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Copy the link", { copy(open) }, primary = true, icon = if (copied) Icons.Check else Icons.ContentCopy); Btn("Cancel invite", { ask = true }, danger = true) } }
    TextBtn("Pair with a short code instead", short) }

/** On the phone: where the link goes, and what happens to it. */
@Composable private fun Waiting(enter: () -> Unit) { val app = LocalApp.current; val i by app.peers.waiting.collectAsState(); val refused by app.peers.refused.collectAsState(); val w = i
    if (refused != null) Banner(refused!!, Tone.WARN, Modifier.padding(bottom = 10.dp), Icons.Warning, close = { app.peers.refusalSeen() })
    if (w == null) Btn("Pair with a computer", enter, primary = true, icon = Icons.Link)
    else Panel(gap = 8.dp) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Text("Waiting for the other device", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall) }; Muted("Pairing finishes by itself as soon as LiveRelay is open there. Valid until ${Fmt.date(w.expiresAt)}."); Btn("Cancel", { app.peers.forgetInvite() }) } }

@Composable private fun PairDialog(close: () -> Unit) {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val peers by app.peers.peers.collectAsState(); val before = remember { peers.map { it.peerId } }; var error by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var code by remember { mutableStateOf("") }; var copied by remember { mutableStateOf(false) }
    val offer = remember { if (host.isPhone) null else app.peers.offer(app.settings.value.relayUrl) }; val now by rememberTick(offer != null)
    LaunchedEffect(peers) { peers.firstOrNull { it.peerId !in before }?.let { app.notice.value = Notice("The two devices are paired"); close() } }
    fun use(c: String) { if (busy) return; if (app.openInvite(c)) { close(); return }; busy = true; error = null; scope.launch { runCatching { app.pair(c) }.onFailure { error = it.message }; busy = false } }
    fun leave() { if (offer != null) app.peers.cancelOffer(); close() }; val settings by app.settings.collectAsState(); val far = settings.relayUrl.isNotBlank()
    Sheet(if (host.isPhone) "Pair with a computer" else "Pair a phone", ::leave, { TextBtn("Cancel", ::leave) }, null) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (offer != null) { val left = (offer.expiresAt - now) / 1000; val pretty = ShortCode.pretty(offer.short)
                if (left > 0 && app.peers.offerActive) { Muted("On the phone open Settings, Pairing, Pair with a computer, and type this code." + if (far) " Phones that were never connected with this computer need the invite link." else " Without a relay both have to be in the same network.")
                    Row(Modifier.fillMaxWidth().background(C.surface2, MaterialTheme.shapes.medium).padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { SelectionContainer(Modifier.weight(1f)) { Text(pretty, color = C.link, style = MaterialTheme.typography.displaySmall.copy(letterSpacing = 1.5.sp), maxLines = 1, softWrap = false) }; Btn(if (copied) "Copied" else "Copy", { host.copy(pretty); copied = true }, icon = if (copied) Icons.Check else Icons.ContentCopy, color = C.raised) }
                    Muted("Works once, for ${left / 60}:${"%02d".format(left % 60)}. If Windows asks about the firewall, allow private networks."); Text("Or scan it", style = MaterialTheme.typography.titleSmall)
                    val m = remember { host.qr(offer.code()) }; Canvas(Modifier.size(210.dp).align(Alignment.CenterHorizontally).background(Color.White, MaterialTheme.shapes.large).padding(14.dp).semantics { contentDescription = "Pairing code" }) { val u = size.width / m.size; m.forEachIndexed { y, r -> r.forEachIndexed { x, on -> if (on) drawRect(Color.Black, Offset(x * u, y * u), Size(u + 0.5f, u + 0.5f)) } } }
                } else Banner("This code has expired. Close this window and start again.", Tone.WARN, icon = Icons.Warning)
            } else {
                Muted("Paste the link your moderator sent you, or type the code that the computer shows.")
                Field(code, { code = it }, Modifier.fillMaxWidth(), label = "Link or code", hint = "https://… or K7QM-4XRD", keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go), actions = KeyboardActions(onGo = { if (code.isNotBlank()) use(code) }))
                Btn("Pair", { use(code) }, Modifier.fillMaxWidth(), primary = true, enabled = !busy && code.isNotBlank()); if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Btn("Scan the code instead", { scope.launch { host.scanCode()?.let { use(it) } } }, Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.QrCode)
            }
            error?.let { Banner(it, Tone.ERROR, icon = Icons.Error) }
        }
    }
}

@Composable private fun ExportDialog(sessions: List<app.liverelay.db.Session>, peers: List<PeerStatus>, close: () -> Unit) {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); var s by remember { mutableStateOf(sessions.first()) }; var to by remember { mutableStateOf(peers.firstOrNull()) }; var pw by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    Sheet("Export a LIVE", close, { Btn("Save file", { busy = true; scope.launch { val r = runCatching { val b = withContext(Dispatchers.IO) { app.exportBundle(s.id, to?.peerId, pw) }; host.saveFile("${s.streamer_handle}-${s.room_id}.lrbundle", b) }; busy = false; app.notice.value = r.fold({ it?.let { p -> Notice("Saved to $p") } }, { Notice("Not saved: ${it.message}", true) }); close() } }, primary = true, enabled = !busy && (to != null || pw.length >= 8)) }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Choice("LIVE", s, sessions, { "@${it.streamer_handle}, ${Fmt.date(it.live_started_at ?: it.first_monitored)}" }, Modifier.fillMaxWidth()) { s = it }; Choice("For", to, peers + listOf(null), { it?.name ?: "an app that is not paired" }, Modifier.fillMaxWidth()) { to = it }
            if (to == null) { Field(pw, { pw = it }, Modifier.fillMaxWidth(), label = "Password, at least 8 characters", secret = true); Muted("Send it separately from the file.") } }
    }
}

/** One stop on the way of a message. */
private class Stop(val icon: ImageVector, val hue: Int, val name: String, val about: String, val lamp: Color, val open: (() -> Unit)? = null)

@Composable fun DiagnosticsScreen() {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val d = app.diag; val others by app.peers.peers.collectAsState(); val st by app.production.monitor.state.collectAsState(); val now by rememberTick(); var check by remember { mutableStateOf<String?>(null) }; var level by remember { mutableStateOf(Level.INFO) }; var q by remember { mutableStateOf("") }; val rev by d.revision.collectAsState()
    val db by produceState<List<Long>>(emptyList(), now / 5000) { value = withContext(Dispatchers.IO) { app.production.store.read { listOf(it.eventCount().executeAsOne(), it.rawCount().executeAsOne(), it.quarantineCount().executeAsOne()) } + app.databaseBytes() } }
    val signs by produceState(0, now / 5000) { value = withContext(Dispatchers.IO) { app.production.monitor.signsToday() } }; val alerts by produceState(emptyList<app.liverelay.db.Alert_delivery>(), now / 5000) { value = withContext(Dispatchers.IO) { app.production.store.read { it.recentDeliveries(12).executeAsList() } } }
    val lines = remember(rev, level, q) { d.recent(1000).filter { it.level >= level && (q.isBlank() || q.lowercase() in it.toString().lowercase()) }.asReversed().take(300) }
    fun export() { scope.launch { val r = runCatching { host.saveFile("liverelay-report-${java.time.LocalDate.now()}.txt", withContext(Dispatchers.IO) { app.debugReport() }.toByteArray()) }; app.notice.value = r.fold({ it?.let { p -> Notice("Saved to $p. Keys, addresses and folder names are removed.") } }, { Notice("Not saved: ${it.message}", true) }) } }
    if (!host.isPhone) Top { Btn("Export report", ::export, icon = Icons.FileUpload) }
    fun checkIt() { scope.launch { check = "Checking…"; check = withContext(Dispatchers.IO) { app.production.store.integrityCheck() }.let { if (it == "ok") "No errors found" else it } } }
    val peer = others.firstOrNull { it.online } ?: others.firstOrNull(); val bytes = db.getOrNull(3)?.let { Fmt.bytes(it) } ?: "—"
    val way = listOf(Stop(Icons.Wifi, Hue.SKY, "TikTok", st.connectedSince?.let { "Connected ${Fmt.dur(now - it)}" } ?: st.phase.label, when (st.phase) { Phase.CONNECTED -> C.good; Phase.RECONNECTING -> C.warn; Phase.FAILED -> C.error; else -> C.offText }),
        Stop(Icons.Data, Hue.GREEN, "Database", check ?: "$bytes · check it", if (check == null || check!!.startsWith("No")) C.good else if (check == "Checking…") C.warn else C.error, ::checkIt),
        Stop(if (host.isPhone) Icons.Computer else Icons.Phone, Hue.VIOLET, if (host.isPhone) "Computer" else "Phone", if (peer == null) "Not paired" else if (peer.online) "Connected" else "Not connected", if (peer?.online == true) C.good else C.offText),
        Stop(Icons.Key, Hue.GOLD, "Signing", "$signs of 1,000 today", if (signs >= 900) C.warn else C.good))
    val stop: @Composable (Stop, Modifier) -> Unit = { x, m -> if (host.isPhone) Column(m.glass(cardRadius).clip(RoundedCornerShape(cardRadius)).then(if (x.open != null) Modifier.actionable(onClickLabel = "Check", onClick = x.open) else Modifier).padding(12.dp).semantics(true) {}, Arrangement.spacedBy(2.dp)) { Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { HueTile(x.icon, x.hue, 40); if (x.open != null) DetailsArrow(true); Lamp(x.lamp, 10) }; Text(x.name, style = MaterialTheme.typography.titleSmall); Text(x.about, color = C.muted, style = MaterialTheme.typography.bodySmall) } else Row(m.glass(cardRadius).clip(RoundedCornerShape(cardRadius)).then(if (x.open != null) Modifier.actionable(onClickLabel = "Check", onClick = x.open) else Modifier).padding(horizontal = 12.dp, vertical = 13.dp).semantics(true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { HueTile(x.icon, x.hue, 40); Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleSmall, maxLines = 1); Text(x.about, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }; Lamp(x.lamp, 9); if (x.open != null) DetailsArrow(true) } }
    @Composable fun facts(l: List<Fact?>) = Column { val f = l.filterNotNull(); f.forEachIndexed { i, x -> KeyValue(x.name, x.value, x.color ?: C.text, i < f.lastIndex) } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val w = maxWidth; val wide = w >= 840.dp && !largeText; val bad = d.decodeErrors.get()
        val numbers: @Composable ColumnScope.() -> Unit = {
            Panel(gap = 9.dp) { Head("Messages since start"); val s = listOf("Received" to d.received.get(), "Stored" to d.stored.get(), "Repeated" to d.duplicates.get(), "Unreadable" to bad); (if (w >= 1000.dp) listOf(s) else s.chunked(2)).forEach { l -> Row(horizontalArrangement = chips) { l.forEach { (n, v) -> Stat(n, Fmt.n(v), Modifier.weight(1f), size = 18) } } }
                facts(listOf(Fact("Connected / reconnected", "${d.connects} / ${d.reconnects}"), Fact("Events per second", "%.1f (1 min) · %.1f (5 min)".format(d.rate(60), d.rate(300))), Fact("Delay of the last event", d.lastDelayMs?.let { "${Fmt.n(it)} ms, with any clock difference" } ?: "—"), Fact("Chat and gifts", app.chatStats()), Fact("Screen filters", app.chatSkipped()), Fact("Events stored", Fmt.n(db.getOrNull(0))), Fact("Raw messages kept", Fmt.n(db.getOrNull(1))), Fact("Rejected from other apps", Fmt.n(db.getOrNull(2))),
                    if (d.collisions.get() > 0) Fact("Same id, different content", Fmt.n(d.collisions.get()), C.warn) else null, if (d.ignoredTypes.isNotEmpty()) Fact("Types not used", d.ignoredTypes.entries.sortedByDescending { it.value }.take(6).joinToString { "${it.key.removePrefix("Webcast").removeSuffix("Message")} ${it.value}" }) else null)) }
            others.forEach { p -> p.health?.let { h -> h.beat.report?.let { r -> Panel(gap = 4.dp) { Head("Reported by ${p.name}", Icons.Phone, Hue.VIOLET) { Muted(Fmt.time(h.receivedAt)) }; facts(r.entries.take(12).map { (k, v) -> Fact(k.take(40), v.take(60)) }) } } } }
            if (alerts.isNotEmpty()) Panel(gap = 4.dp) { Head("Last alerts", Icons.VolumeUp, Hue.PINK); facts(alerts.map { a -> Fact("${Fmt.time(a.at)} · ${runCatching { AlertKind.valueOf(a.kind).label }.getOrDefault(if (a.kind == "COMMENT") "Highlighted comment" else a.kind)}", mapOf("PLAYED" to "played", "SHOWN" to "shown, no sound", "SUPPRESSED_DISABLED" to "off", "SUPPRESSED_COOLDOWN" to "repeated, left out", "MERGED" to "shown with others", "SKIPPED_LATE" to "sound left out, too many at once", "DROPPED_OVERFLOW" to "left out, too many at once", "SKIPPED_RECOVERED" to "recovered, not played", "FAILED" to "failed")[a.outcome] ?: a.outcome) }) }
        }
        val logHead: @Composable () -> Unit = { Column(Modifier.padding(bottom = 6.dp), chips) { Head("Log") { if (host.isPhone) Btn("Export", ::export, icon = Icons.FileUpload) else SearchField(q, "Search the log", Modifier.width(if (w >= 1000.dp) 190.dp else 140.dp)) { q = it } }; Segments(level, listOf(Level.INFO to "All", Level.WARN to "Warnings", Level.ERROR to "Errors")) { level = it }; if (host.isPhone) SearchField(q, "Search the log", Modifier.fillMaxWidth()) { q = it } } }
        val row: @Composable (app.liverelay.core.diag.LogLine) -> Unit = { l -> Row(Modifier.padding(vertical = 5.dp), Arrangement.spacedBy(9.dp)) { val c = when (l.level) { Level.ERROR -> C.error; Level.WARN -> C.warn; else -> C.good }; Box(Modifier.padding(top = 5.dp).size(8.dp).background(c, CircleShape)); Muted(Fmt.time(l.at)); Text(l.message, color = if (l.level >= Level.WARN) c else C.text, style = MaterialTheme.typography.bodySmall) } }
        if (wide) Column(Modifier.fillMaxSize().padding(start = edge, end = edge, bottom = 16.dp), Arrangement.spacedBy(12.dp)) { Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) { way.forEach { stop(it, Modifier.weight(1f).fillMaxHeight()) } }
            Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { Scrolling(Modifier.weight(6f), PaddingValues(end = 10.dp), 12.dp, numbers); Column(Modifier.weight(7f).fillMaxHeight().glass(cardRadius).padding(start = 15.dp, end = 6.dp, top = 11.dp)) { Box(Modifier.padding(end = 9.dp)) { logHead() }; SelectionContainer { Listing(Modifier.fillMaxSize(), padding = PaddingValues(end = 10.dp, bottom = 12.dp)) { items(lines) { row(it) } } } } } }
        else Listing(Modifier.fillMaxSize(), padding = PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 20.dp)) { item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { way.chunked(if (w >= 640.dp) 4 else if (largeText) 1 else 2).forEach { l -> Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(11.dp)) { l.forEach { stop(it, Modifier.weight(1f).fillMaxHeight()) } } }; numbers()
                Column(Modifier.listSurface(last = lines.isEmpty(), inset = false).padding(14.dp)) {
                    logHead()
                    if (lines.isEmpty()) Muted("No matching log entries")
                }
            } }
            items(lines.size) { index ->
                Box(Modifier.listSurface(first = false, last = index == lines.lastIndex, inset = false)
                    .padding(horizontal = 14.dp, vertical = 3.dp)) { row(lines[index]) }
            }
        }
    }
}

/** What is new, each with its own picture. Shown as long as this is the version that brought it. */
private const val NEWS_OF = "1.18"
private val NEWS = listOf(AlertKind.TAPS to "Every 500 taps has its own animation, each one bigger", AlertKind.GOAL to "The like goal fills a chest and opens it", AlertKind.TAPPER to "Two tappers fight over one heart", AlertKind.COMBO to "Gift Combo grows at 5, 10, 20 and 50", AlertKind.GIFT to "Rose, Rosa, Happy Twinkle and Popular Vote have their own animation", AlertKind.SUPER_HERE to "Super Fans are welcomed every time")

@OptIn(ExperimentalLayoutApi::class) @Composable fun UpdatesScreen() {
    val app = LocalApp.current; val phone = LocalHost.current.isPhone; val testing by app.testing.collectAsState(); val scope = rememberCoroutineScope(); val s by app.updater.state.collectAsState(); val st by app.production.monitor.state.collectAsState(); val settings by app.settings.collectAsState(); val peers by app.peers.peers.collectAsState(); var ask by remember { mutableStateOf<String?>(null) }; var msg by remember { mutableStateOf<String?>(null) }; var now by remember { mutableStateOf(false) }
    val front by app.inFront.collectAsState(); DisposableEffect(s is UpdateState.Available, front) { app.updatesOpen(front); onDispose { app.updatesOpen(false) } }
    fun install(alone: Boolean) { scope.launch { when (val a = app.install(alone)) { is AppCore.InstallAnswer.NoBackup -> ask = a.reason; is AppCore.InstallAnswer.Failed -> msg = a.reason; AppCore.InstallAnswer.Started -> msg = null } } }
    if (now) Ask("Install now?", "Recording stops for a moment and then goes on by itself. What happens meanwhile is missed.", "Install now", true, { now = false }) { app.installLater(false); install(peers.none { it.online }) }
    ask?.let { r -> Ask("Update without a backup?", "$r Everything that happens while LiveRelay restarts will be missing from this LIVE.", "Update anyway", true, { ask = null }) { install(true) } }
    val may = s != UpdateState.NotConfigured; val check: @Composable () -> Unit = { Btn("Check now", { scope.launch { app.updater.check() } }, enabled = s !is UpdateState.Checking && s !is UpdateState.Downloading && s !is UpdateState.Installing, icon = Icons.Sync) }
    if (!phone && may) Top { check() }
    val version: @Composable ColumnScope.(Modifier) -> Unit = { m ->
        Column(m.fillMaxWidth().glass(cardRadius, C.accent.copy(alpha = if (C.dark) 0.20f else 0.12f)).padding(horizontal = 20.dp, vertical = 22.dp), Arrangement.spacedBy(11.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Image(rememberVectorPainter(Icons.Mark), null, Modifier.size(if (phone) 76.dp else 92.dp)); Text(app.platform.version, style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold))
            when (val x = s) {
            UpdateState.NotConfigured -> Text("This build has no update source. New versions have to be installed by hand.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
            UpdateState.Idle, UpdateState.Checking -> Text(if (x == UpdateState.Checking) "Checking…" else "Not checked yet", color = C.muted, style = MaterialTheme.typography.bodyMedium)
            is UpdateState.UpToDate -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Lamp(C.good); Text("Newest version", style = MaterialTheme.typography.titleSmall) }; Muted("Checked ${Fmt.ago(x.at)}") }
            is UpdateState.Available -> { if (x.m.critical) Banner("Version ${x.m.version} is available and fixes a serious problem.", Tone.WARN, icon = Icons.Warning) else Text("Version ${x.m.version} is available.", style = MaterialTheme.typography.titleSmall); if (x.m.notes.isNotBlank()) Muted(x.m.notes.take(2000)); Btn("Download", { app.downloadUpdate(x.m) }, primary = true, icon = Icons.FileDownload) }
            is UpdateState.Downloading -> { Text("Downloading ${x.m.version}: ${x.percent}%", style = MaterialTheme.typography.titleSmall); LinearProgressIndicator({ x.percent / 100f }, Modifier.fillMaxWidth().height(8.dp), trackColor = C.selected, gapSize = 0.dp, drawStopIndicator = {}) }
            is UpdateState.Ready -> { val later by app.installLater.collectAsState(); Badge(Icons.CheckCircle, "Version ${x.m.version} is downloaded and verified.", C.link); if (x.m.critical) Muted("It fixes a serious problem.")
                if (!st.recording) Btn("Install and restart", { app.installLater(false); install(false) }, primary = true, icon = Icons.SystemUpdate)
                else { if (later) Banner("Version ${x.m.version} is installed when this LIVE has ended. Recording goes on until then." + if (app.platform.installerAsksFirst) " Your phone then asks you to confirm." else "", Tone.INFO, icon = Icons.CheckCircle) else Muted("A LIVE is being recorded.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = chips) { if (later) Btn("Do not install yet", { app.installLater(false) }) else Btn("Install when the LIVE ends", { app.installLater(true) }, primary = true, icon = Icons.SystemUpdate); Btn("Install now", { now = true }) } } }
            is UpdateState.Installing -> Text(if (app.platform.installerAsksFirst) "Confirm the installation of ${x.m.version}. Recording continues until then and again after the restart." else "Installing ${x.m.version}. Recording continues after the restart.", style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Failed -> { Banner(x.reason, Tone.WARN, icon = Icons.Warning); x.m?.let { m -> Btn("Try again", { app.downloadUpdate(m) }) } }
        }
            msg?.let { Banner(it, Tone.WARN, icon = Icons.Warning) }; if (phone && may) check() }
        if (may) Panel(padding = PaddingValues(horizontal = 15.dp, vertical = 6.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { HueTile(Icons.Bell, Hue.BLUE, 36); Box(Modifier.weight(1f)) { Toggle("Look for updates automatically", "Nothing is installed without asking", settings.autoCheckUpdates) { v -> app.saveSettings { it.copy(autoCheckUpdates = v) } } } } } }
    val fresh = app.platform.version.startsWith(NEWS_OF)
    val news: @Composable (Modifier, Int) -> Unit = { m, n -> Panel(m, gap = 10.dp) { Head("New in $NEWS_OF", Icons.StarFull, Hue.GOLD); NEWS.chunked(n).forEach { l -> Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(11.dp)) { l.forEach { (k, about) -> Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(17.dp)).background(C.soft).padding(8.dp), Arrangement.spacedBy(8.dp)) { PlayPicture(k, "Show it: $about", !testing, Modifier.fillMaxWidth().height(if (phone) 104.dp else 92.dp)) { if (k == AlertKind.GIFT) app.previewAnimation() else app.previewAlert(k) }; Text(about, Modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp, lineHeight = 18.sp)) } }; repeat(n - l.size) { Spacer(Modifier.weight(1f)) } } } } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val w = maxWidth; val part = Arrangement.spacedBy(12.dp)
        if (w >= 780.dp) Scrolling(gap = 12.dp) { Row(horizontalArrangement = part) { Column(Modifier.weight(5f), part) { version(Modifier.heightIn(min = 270.dp)) }; if (fresh) news(Modifier.weight(8f), if (w >= 960.dp) 3 else 2) else Spacer(Modifier.weight(4f)) } }
        else Scrolling(gap = 12.dp) { version(Modifier); if (fresh) news(Modifier, if (w >= 520.dp) 2 else 1) } }
}

/** A new version, at the top of the Dashboard. What is new in it stands on the page Updates. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun UpdateCard(wide: Boolean, modifier: Modifier = Modifier) { val app = LocalApp.current; val s = app.updateCard.collectAsState().value ?: return; val v = s.manifest?.version ?: return; val scope = rememberCoroutineScope(); var ask by remember { mutableStateOf<String?>(null) }
    fun install(alone: Boolean) { scope.launch { when (val a = app.install(alone)) { is AppCore.InstallAnswer.NoBackup -> ask = a.reason; is AppCore.InstallAnswer.Failed -> if (app.updater.state.value !is UpdateState.Failed) app.notice.value = Notice(a.reason, true); AppCore.InstallAnswer.Started -> {} } } }
    ask?.let { r -> Ask("Update without a backup?", "$r Everything that happens while LiveRelay restarts will be missing from this LIVE.", "Update anyway", true, { ask = null }) { install(true) } }
    val buttons: @Composable () -> Unit = { if (s !is UpdateState.Downloading && s !is UpdateState.Installing) FlowRow(horizontalArrangement = chips, verticalArrangement = chips, itemVerticalAlignment = Alignment.CenterVertically) {
        if (s is UpdateState.Ready) Btn("Install and restart", { install(false) }, primary = true, icon = Icons.SystemUpdate) else Btn(if (s is UpdateState.Failed) "Try again" else "Update", { s.manifest?.let { m -> app.downloadUpdate(m) } }, primary = true, icon = Icons.FileDownload); TextBtn("Later", app::updateLater) } }
    Panel(modifier, C.infoBg.copy(alpha = 0.7f), padding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tile(Icons.SystemUpdate, 38, color = C.raised)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(when (s) { is UpdateState.Downloading -> "Downloading version $v: ${s.percent}%"; is UpdateState.Ready -> "Version $v is ready"; is UpdateState.Installing -> "Installing version $v…"; else -> "Version $v is available" }, style = MaterialTheme.typography.titleSmall)
            if (s is UpdateState.Downloading) LinearProgressIndicator({ s.percent / 100f }, Modifier.fillMaxWidth().height(8.dp), trackColor = C.selected, gapSize = 0.dp, drawStopIndicator = {})
            if (s is UpdateState.Failed) Text(s.reason, color = C.error, style = MaterialTheme.typography.bodySmall); if (!wide) buttons() }
        if (wide) buttons() } } }
