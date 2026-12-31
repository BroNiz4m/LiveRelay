package app.liverelay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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

private val chips = Arrangement.spacedBy(8.dp)
@Composable private fun Page(content: @Composable ColumnScope.() -> Unit) = Scrolling(gap = 18.dp, content = content)

@OptIn(ExperimentalLayoutApi::class) @Composable fun TestingScreen() {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val mode by app.mode.collectAsState(); val state by app.monitorState.collectAsState(); val snap by app.snapshot.collectAsState(); val settings by app.settings.collectAsState()
    var rate by remember { mutableStateOf(5f) }; var drop by remember { mutableStateOf(false) }; val results = remember { mutableStateMapOf<String, TestResult>() }; var running by remember { mutableStateOf<String?>(null) }
    val sim = mode == Mode.SIMULATION && state.phase.active; val testing by app.testing.collectAsState()
    Page {
        Two({ Section("What LiveRelay is recording") {
            Segments(mode, listOf(Mode.PRODUCTION to "Your LIVE", Mode.OBSERVER to "Observer", Mode.SIMULATION to "Simulation")) { app.switchMode(it) }
            Spacer(Modifier.height(9.dp)); Muted(when (mode) { Mode.PRODUCTION -> "Normal use."; Mode.OBSERVER -> "Connects to a real LIVE to test the connection. Kept in a separate file, never plays alerts. Use it only for a LIVE whose owner agreed."; Mode.SIMULATION -> "Invented events, created on this device. Nothing is sent to TikTok." })
        }
        Panel { Text("Simulated LIVE", style = MaterialTheme.typography.titleMedium)
            Text("${rate.toInt()} events per second", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium); Slide(rate, { rate = it }, 1f..100f, enabled = !sim, about = "Events per second")
            Toggle("Lose the connection every 20 seconds", "Shows how reconnecting works", drop, !sim) { drop = it }; Line()
            Toggle("Sounds and pop-ups for simulated events", null, settings.simulationAlerts) { v -> app.saveSettings { it.copy(simulationAlerts = v) } }; Line()
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = chips, verticalArrangement = chips) {
                if (!sim) Btn("Start simulation", { app.startSimulation(rate.toDouble(), if (drop) 20 else null) }, primary = true, icon = Icons.PlayArrow) else {
                    Btn("Stop", { app.stopSimulation() }, icon = Icons.Stop)
                    Btn("Rose × 10", { app.tryEvent { streak(users[rnd.nextInt(50)], SimFactory.ROSE, 10, stepMs = 50) } }, enabled = !testing); Btn("Lion", { app.tryEvent { listOf(gift(users[rnd.nextInt(50)], SimFactory.LION)) } }, enabled = !testing)
                    Btn("Follow", { app.tryEvent { listOf(follow(users[rnd.nextInt(4000)])) } }, enabled = !testing); Btn("Subscribe", { app.tryEvent { listOf(subscribe(users[rnd.nextInt(4000)])) } }, enabled = !testing); Btn("Super Fan", { app.tryEvent { listOf(superFan(users[rnd.nextInt(4000)])) } }, enabled = !testing)
                    fun main() = "${PlayerCommands.ADD} ${listOf("Akim", "Siti", "Raj", "Mei Ling", "Hafiz", "Farah").random()} ${(100_000_000..999_999_999).random()} (${(1000..9999).random()})"
                    Btn("Moderator highlights a comment", { app.tryEvent { val u = users[rnd.nextInt(8, 4000)]; listOf(chat(u, "bang kalau mvp dapat main lagi kan bang"), chat(users[7], "@${u.nickname} ${Highlights.SHOW}")) } }, enabled = !testing); Btn("Moderator writes ${PlayerCommands.ADD}", { app.tryEvent { listOf(chat(users[7], main())) } }, enabled = !testing); Btn("Viewer writes ${PlayerCommands.ADD}", { app.tryEvent { listOf(chat(users[rnd.nextInt(8, 4000)], main())) } }, enabled = !testing)
                    Btn("Pause LIVE", { app.inject { listOf(control(ControlAction.PAUSED)) } }); Btn("Continue LIVE", { app.inject { listOf(control(ControlAction.UNPAUSED)) } }); Btn("End LIVE", { app.inject { listOf(control(ControlAction.ENDED)) } })
                }
            }
            if (mode == Mode.SIMULATION && snap.stats != null) Muted("Gifts ${Fmt.n(snap.stats?.giftCount)} · gifters ${Fmt.n(snap.stats?.uniqueGifters)} · coin value ${Fmt.n(snap.stats?.giftCoins)}", Modifier.padding(top = 10.dp))
        } }, { Section("Checks on this device", trailing = { TextBtn(if (running == null) "Run all" else "Running…", { scope.launch { for ((n, _) in app.selfTests.names) { running = n; results[n] = app.selfTests.run(n) }; running = null } }, enabled = running == null) }) {
            app.selfTests.names.forEach { (n, about) -> val r = results[n]
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(n, style = MaterialTheme.typography.titleSmall); Muted(about) }; Spacer(Modifier.width(8.dp))
                        when { running == n -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); r == null -> TextBtn("Run", { scope.launch { running = n; results[n] = app.selfTests.run(n); running = null } }, enabled = running == null); r.ok -> Badge(Icons.CheckCircle, "Passed · ${r.ms} ms", C.link); else -> Badge(Icons.Error, "Failed", C.error) } }
                    if (r != null) { r.error?.let { Text(it, color = C.error, style = MaterialTheme.typography.bodySmall) }; r.steps.forEach { s -> Muted((if (s.ok) "✓ " else "✗ ") + s.text + ": " + s.actual + if (s.ok) "" else " (expected ${s.expected})") } }
                }; Line() }
        } })
    }
}

@OptIn(ExperimentalLayoutApi::class) @Composable fun RecoveryScreen() {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val peers by app.peers.peers.collectAsState(); val st by app.production.monitor.state.collectAsState(); val rev by app.production.store.revision.collectAsState(); val settings by app.settings.collectAsState()
    var pairing by remember { mutableStateOf(false) }; var unpair by remember { mutableStateOf<PeerStatus?>(null) }; var busy by remember { mutableStateOf(false) }; var export by remember { mutableStateOf(false) }; var locked by remember { mutableStateOf<ByteArray?>(null) }
    val runs by produceState(emptyList<app.liverelay.db.Recovery_run>(), rev / 20, peers.map { it.lastSyncAt }) { value = withContext(Dispatchers.IO) { app.production.store.read { it.recentRuns(50).executeAsList() } } }
    val sessions by produceState(emptyList<app.liverelay.db.Session>(), rev / 200, st.phase) { value = withContext(Dispatchers.IO) { app.production.store.sessions().take(30) } }
    fun say(r: Result<SyncReport>) { app.notice.value = r.fold({ Notice(if (it.merged == 0) "Nothing was missing" + (if (it.gapsLeft > 0) ". ${it.gapsLeft} gap${if (it.gapsLeft == 1) "" else "s"} remain that neither app recorded." else "") else "Recovered ${Fmt.n(it.merged)} events. ${if (it.gapsLeft > 0) "${it.gapsLeft} gap${if (it.gapsLeft == 1) "" else "s"} remain." else "No gaps remain."}") }, { Notice(it.message ?: "Recovery failed", true) }) }
    fun import(file: ByteArray, password: String?) { scope.launch { busy = true; val r = withContext(Dispatchers.IO) { runCatching { app.importBundle(file, password).second } }; busy = false; say(r) } }
    unpair?.let { p -> Ask("Remove ${p.name}?", "The two apps stop exchanging events. Pair them again to reconnect.", "Remove", true, { unpair = null }) { app.peers.unpair(p.peerId) } }
    if (pairing) PairDialog { pairing = false }
    if (export) ExportDialog(sessions, peers) { export = false }
    locked?.let { f -> var pw by remember { mutableStateOf("") }; Sheet("Password of this file", { locked = null }, { Btn("Import", { locked = null; import(f, pw) }, primary = true, enabled = pw.isNotEmpty()) }) { Field(pw, { pw = it }, Modifier.fillMaxWidth(), label = "Password", secret = true) } }
    Page {
        Text("Two paired apps fill in what the other missed and keep the same lists.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
        Two({ Section("Paired apps") { if (host.isPhone) Waiting { pairing = true } else Inviting { pairing = true }; Spacer(Modifier.height(10.dp))
            if (peers.isEmpty()) Panel { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tile(Icons.Shield, color = C.raised); Muted("No app is paired. LiveRelay also works on its own.", Modifier.weight(1f)) } }
            else Panel { peers.forEachIndexed { i, p -> if (i > 0) Line(Modifier.padding(vertical = 14.dp)); Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tile(Icons.Shield, tint = if (p.online) C.link else C.muted, color = C.raised); Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleSmall); Text(if (p.online) "Connected over ${if (p.transport == "LAN") "the local network" else "the relay"} · version ${p.hello?.appVersion}" else p.problem ?: "Not connected", color = if (p.online) C.link else C.muted, style = MaterialTheme.typography.bodySmall) }
                    if (p.syncing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); IconButton({ unpair = p }) { Icon(Icons.Delete, "Remove ${p.name}", Modifier.size(20.dp), tint = C.muted) } }
                p.health?.beat?.let { b -> Muted("Reported by ${p.name}: ${runCatching { Phase.valueOf(b.phase).label }.getOrDefault(b.phase)}" + if (b.roomId != null && st.roomId != null && b.connected) (if (b.roomId == st.roomId) ", same LIVE" else ", a different LIVE") else "") }
                p.lastReport?.let { r -> Muted("Last exchange ${Fmt.ago(p.lastSyncAt!!)}: ${Fmt.n(r.merged)} recovered, ${Fmt.n(r.insideOverlap)} of them missed while connected" + if (r.divergentMinutes > 0) ". ${r.divergentMinutes} minutes may differ." else "") }
                val room = st.roomId ?: p.health?.beat?.roomId ?: sessions.firstOrNull()?.room_id
                if (p.online && room != null) Btn("Recover now", { scope.launch { busy = true; val r = runCatching { app.recover(room, p.peerId) }; busy = false; say(r) } }, enabled = !busy, icon = Icons.Sync)
            } }
            Line(Modifier.padding(top = 14.dp)); if (host.isPhone) { Toggle("Let my moderator change lists", "Players, VIPs and special guests. Switched off, the paired computer can only look at them.", !settings.listsLocked) { on -> app.saveSettings { it.copy(listsLocked = !on) } }; Line() }
            Toggle("Share diagnostics with paired apps", "Shows this app's connection state and counters in the other app's Diagnostics. No names, addresses or keys.", settings.shareDiagnostics) { on -> app.saveSettings { it.copy(shareDiagnostics = on) } } }
            if (!host.isPhone) app.peers.listenProblem?.let { Banner("Phones cannot connect to this computer: $it", Tone.ERROR, Modifier.padding(top = 10.dp), Icons.Error) }
        }
        if (runs.isNotEmpty()) Section("Recovery history") { runs.filter { it.merged > 0 || it.transport == "FILE" || it.divergent > 0 }.take(15).forEach { r -> KeyValue("${Fmt.date(r.started_at)} · ${mapOf("LAN" to "local network", "Relay" to "relay", "FILE" to "file")[r.transport] ?: r.transport}", "${Fmt.n(r.merged)} recovered" + (if (r.quarantined > 0) ", ${r.quarantined} rejected" else "") + (if (r.result == "GAPS_REMAIN") ", gaps remain" else if (r.divergent > 0) ", may differ" else "")) } }
        }, { Section("Without a connection") {
            Muted("Save a LIVE to an encrypted file, send it to the other device any way you like, and import it there.")
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = chips, verticalArrangement = chips) { Btn("Export a LIVE", { export = true }, enabled = sessions.isNotEmpty() && !busy, icon = Icons.FileUpload); Btn("Import a file", { scope.launch { host.openFile("Choose a recovery file")?.let { (_, b) -> if (Bundle.needsPassword(b)) locked = b else import(b, null) } } }, enabled = !busy, icon = Icons.FileDownload) }
        }
        // The phone gets the address with the invitation.
        if (!host.isPhone) Section("Address of your relay") {
            Muted("Phone and computer meet there when they are on different networks. The invite link carries it, so nobody else has to know it."); var url by remember(settings.relayUrl) { mutableStateOf(settings.relayUrl) }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(url, { url = it }, Modifier.weight(1f), hint = "https://…", wrong = url.isNotBlank() && !url.startsWith("https://")); Btn("Save", { app.saveSettings { it.copy(relayUrl = url.trim()) }; peers.forEach { app.peers.setRelay(it.peerId, url.trim()) } }, enabled = url != settings.relayUrl && (url.isBlank() || url.startsWith("https://"))) }
        }
        })
    }
}

/** On the computer: one link for the streamer, which carries everything. The short code for two people who sit beside each other stands below it. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun Inviting(short: () -> Unit) { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val i by app.peers.invite.collectAsState(); var copied by remember(i?.pairId) { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }; val ready = Invite.usable(s.relayUrl.trim().trimEnd('/'))
    fun copy(x: Invite) { host.copy(x.link()); copied = true }
    if (ask) Ask("Cancel the invitation?", "The link that you sent stops working.", "Cancel invite", true, { ask = false }) { app.peers.cancelInvite() }
    val open = i; if (open == null) { Btn("Share invite link", { copy(app.peers.createInvite(s.relayUrl)) }, primary = true, enabled = ready, icon = Icons.Link); Muted(if (ready) "Send it to the streamer. It works once, for 24 hours, also while this computer is off." else "Enter the address of your relay on this page first.", Modifier.padding(top = 7.dp)) }
    else Panel(gap = 10.dp) { Text(if (copied) "The link is copied" else "An invite link is open", style = MaterialTheme.typography.titleSmall); Text("Paste it into a message to the streamer. Do not post it in a group: whoever opens it first is paired.", style = MaterialTheme.typography.bodyMedium)
        Muted("Valid until ${Fmt.date(open.expiresAt)}, for one phone. You may close LiveRelay: pairing finishes when it is open again."); FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Copy the link", { copy(open) }, primary = true, icon = if (copied) Icons.Check else Icons.ContentCopy); Btn("Cancel invite", { ask = true }, danger = true) } }
    TextBtn("Pair with a short code instead", short, Modifier.padding(top = 4.dp)) }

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

@Composable fun DiagnosticsScreen() {
    val app = LocalApp.current; val host = LocalHost.current; val scope = rememberCoroutineScope(); val d = app.diag; val others by app.peers.peers.collectAsState(); val st by app.production.monitor.state.collectAsState(); val now by rememberTick(); var check by remember { mutableStateOf<String?>(null) }; var level by remember { mutableStateOf(Level.INFO) }; var q by remember { mutableStateOf("") }; val rev by d.revision.collectAsState()
    val db by produceState<List<Long>>(emptyList(), now / 5000) { value = withContext(Dispatchers.IO) { app.production.store.read { listOf(it.eventCount().executeAsOne(), it.rawCount().executeAsOne(), it.quarantineCount().executeAsOne()) } + app.databaseBytes() } }
    val signs by produceState(0, now / 5000) { value = withContext(Dispatchers.IO) { app.production.monitor.signsToday() } }; val alerts by produceState(emptyList<app.liverelay.db.Alert_delivery>(), now / 5000) { value = withContext(Dispatchers.IO) { app.production.store.read { it.recentDeliveries(12).executeAsList() } } }
    val lines = remember(rev, level, q) { d.recent(1000).filter { it.level >= level && (q.isBlank() || q.lowercase() in it.toString().lowercase()) }.asReversed().take(300) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 840.dp
        val numbers: @Composable ColumnScope.() -> Unit = {
            Section("Connection") { Facts(listOf(Fact("State", st.phase.label + (st.detail?.let { ": $it" } ?: "")), st.connectedSince?.let { Fact("Connected for", Fmt.dur(now - it)) }, Fact("Connected / reconnected", "${d.connects} / ${d.reconnects}"), Fact("Signing requests today", "$signs of 1,000"),
                Fact("Events per second", "%.1f (1 min) · %.1f (5 min)".format(d.rate(60), d.rate(300))), Fact("Delay of the last event", d.lastDelayMs?.let { "${Fmt.n(it)} ms, includes any clock difference" } ?: "—"))) }
            Section("Messages since start") { Facts(listOf(Fact("Received", Fmt.n(d.received.get())), Fact("Stored", Fmt.n(d.stored.get())), Fact("Duplicates ignored", Fmt.n(d.duplicates.get())), Fact("Could not be read", Fmt.n(d.decodeErrors.get()), if (d.decodeErrors.get() > 0) C.warn else C.text), if (d.collisions.get() > 0) Fact("Same id, different content", Fmt.n(d.collisions.get()), C.warn) else null,
                if (d.ignoredTypes.isNotEmpty()) Fact("Types not used", d.ignoredTypes.entries.sortedByDescending { it.value }.take(6).joinToString { "${it.key.removePrefix("Webcast").removeSuffix("Message")} ${it.value}" }) else null)) }
            Section("Database", trailing = { TextBtn("Check", { scope.launch { check = "Checking…"; check = withContext(Dispatchers.IO) { app.production.store.integrityCheck() }.let { if (it == "ok") "No errors found" else it } } }) }) { Facts(listOf(Fact("Size", db.getOrNull(3)?.let { Fmt.bytes(it) } ?: "—"), Fact("Events", Fmt.n(db.getOrNull(0))), Fact("Raw messages kept", Fmt.n(db.getOrNull(1))), Fact("Rejected from other apps", Fmt.n(db.getOrNull(2))), check?.let { Fact("Check", it, if (it.startsWith("No")) C.link else C.text) })) }
            others.forEach { p -> p.health?.let { h -> h.beat.report?.let { r -> Section("Reported by ${p.name} at ${Fmt.time(h.receivedAt)}") { Facts(r.entries.take(12).map { (k, v) -> Fact(k.take(40), v.take(60)) }) } } } }
            if (alerts.isNotEmpty()) Section("Last alerts") { Facts(alerts.map { a -> Fact("${Fmt.time(a.at)} · ${runCatching { AlertKind.valueOf(a.kind).label }.getOrDefault(if (a.kind == "COMMENT") "Highlighted comment" else a.kind)}", mapOf("PLAYED" to "played", "SHOWN" to "shown, no sound", "SUPPRESSED_DISABLED" to "off", "SUPPRESSED_COOLDOWN" to "repeated, left out", "MERGED" to "shown with others", "SKIPPED_LATE" to "sound left out, too many at once", "DROPPED_OVERFLOW" to "left out, too many at once", "SKIPPED_RECOVERED" to "recovered, not played", "FAILED" to "failed")[a.outcome] ?: a.outcome) }) }
        }
        val logHead: @Composable () -> Unit = { Section("Log", trailing = { TextBtn("Export report", { scope.launch { val r = runCatching { host.saveFile("liverelay-report-${java.time.LocalDate.now()}.txt", withContext(Dispatchers.IO) { app.debugReport() }.toByteArray()) }; app.notice.value = r.fold({ it?.let { p -> Notice("Saved to $p. Keys, addresses and folder names are removed.") } }, { Notice("Not saved: ${it.message}", true) }) } }) }) {
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = chips, verticalAlignment = Alignment.CenterVertically) { Choice("", level, Level.entries, { mapOf(Level.INFO to "All", Level.WARN to "Warnings", Level.ERROR to "Errors")[it]!! }, Modifier.width(130.dp)) { level = it }; SearchField(q, "Search the log", Modifier.weight(1f)) { q = it } } } }
        val row: @Composable (app.liverelay.core.diag.LogLine) -> Unit = { l -> Row(Modifier.padding(vertical = 4.dp)) { Muted(Fmt.time(l.at), Modifier.padding(end = 12.dp)); Text(l.message, color = when (l.level) { Level.ERROR -> C.error; Level.WARN -> C.warn; else -> C.text }, style = MaterialTheme.typography.bodySmall) } }
        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(28.dp)) { Scrolling(Modifier.weight(1f), PaddingValues(end = 12.dp, bottom = 20.dp), 14.dp, numbers); Column(Modifier.weight(1f)) { logHead(); SelectionContainer { Listing(Modifier.fillMaxSize()) { items(lines) { row(it) } } } } }
        else Listing(Modifier.fillMaxSize(), padding = PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 20.dp)) { item { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { numbers(); logHead() } }; items(lines) { row(it) } }
    }
}

@OptIn(ExperimentalLayoutApi::class) @Composable fun UpdatesScreen() = Box(Modifier.widthIn(max = 720.dp)) {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val s by app.updater.state.collectAsState(); val st by app.production.monitor.state.collectAsState(); val settings by app.settings.collectAsState(); val peers by app.peers.peers.collectAsState(); var ask by remember { mutableStateOf<String?>(null) }; var msg by remember { mutableStateOf<String?>(null) }; var now by remember { mutableStateOf(false) }
    val front by app.inFront.collectAsState(); DisposableEffect(s is UpdateState.Available, front) { app.updatesOpen(front); onDispose { app.updatesOpen(false) } }
    fun install(alone: Boolean) { scope.launch { when (val a = app.install(alone)) { is AppCore.InstallAnswer.NoBackup -> ask = a.reason; is AppCore.InstallAnswer.Failed -> msg = a.reason; AppCore.InstallAnswer.Started -> msg = null } } }
    if (now) Ask("Install now?", "Recording stops for a moment and then goes on by itself. What happens meanwhile is missed.", "Install now", true, { now = false }) { app.installLater(false); install(peers.none { it.online }) }
    ask?.let { r -> Ask("Update without a backup?", "$r Everything that happens while LiveRelay restarts will be missing from this LIVE.", "Update anyway", true, { ask = null }) { install(true) } }
    Page {
        Panel(gap = 10.dp) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) { Image(rememberVectorPainter(Icons.Mark), null, Modifier.size(38.dp)); Text("LiveRelay ${app.platform.version}", style = MaterialTheme.typography.titleMedium) }; when (val x = s) {
            UpdateState.NotConfigured -> Text("This build has no update source. New versions have to be installed by hand.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
            UpdateState.Idle, UpdateState.Checking -> Text(if (x == UpdateState.Checking) "Checking…" else "Not checked yet", color = C.muted, style = MaterialTheme.typography.bodyMedium)
            is UpdateState.UpToDate -> Badge(Icons.CheckCircle, "This is the newest version. Checked ${Fmt.ago(x.at)}.", C.link)
            is UpdateState.Available -> { if (x.m.critical) Banner("Version ${x.m.version} is available and fixes a serious problem.", Tone.WARN, icon = Icons.Warning) else Text("Version ${x.m.version} is available.", style = MaterialTheme.typography.titleSmall); if (x.m.notes.isNotBlank()) Muted(x.m.notes.take(2000)); Btn("Download", { app.downloadUpdate(x.m) }, primary = true, icon = Icons.FileDownload) }
            is UpdateState.Downloading -> { Text("Downloading ${x.m.version}: ${x.percent}%", style = MaterialTheme.typography.titleSmall); LinearProgressIndicator({ x.percent / 100f }, Modifier.fillMaxWidth().height(8.dp), trackColor = C.selected, gapSize = 0.dp, drawStopIndicator = {}) }
            is UpdateState.Ready -> { val later by app.installLater.collectAsState(); Badge(Icons.CheckCircle, "Version ${x.m.version} is downloaded and verified.", C.link); if (x.m.critical) Muted("It fixes a serious problem.")
                if (!st.recording) Btn("Install and restart", { app.installLater(false); install(false) }, primary = true, icon = Icons.SystemUpdate)
                else { if (later) Banner("Version ${x.m.version} is installed when this LIVE has ended. Recording goes on until then." + if (app.platform.installerAsksFirst) " Your phone then asks you to confirm." else "", Tone.INFO, icon = Icons.CheckCircle) else Muted("A LIVE is being recorded.")
                    FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { if (later) Btn("Do not install yet", { app.installLater(false) }) else Btn("Install when the LIVE ends", { app.installLater(true) }, primary = true, icon = Icons.SystemUpdate); Btn("Install now", { now = true }) } } }
            is UpdateState.Installing -> Text(if (app.platform.installerAsksFirst) "Confirm the installation of ${x.m.version}. Recording continues until then and again after the restart." else "Installing ${x.m.version}. Recording continues after the restart.", style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Failed -> { Banner(x.reason, Tone.WARN, icon = Icons.Warning); x.m?.let { m -> Btn("Try again", { app.downloadUpdate(m) }) } }
        }; msg?.let { Banner(it, Tone.WARN, icon = Icons.Warning) } }
        if (s != UpdateState.NotConfigured) { Btn("Check now", { scope.launch { app.updater.check() } }, enabled = s !is UpdateState.Checking && s !is UpdateState.Downloading && s !is UpdateState.Installing, icon = Icons.Sync); Toggle("Look for updates automatically", "A notification tells you about a new version. Nothing is installed without asking.", settings.autoCheckUpdates) { v -> app.saveSettings { it.copy(autoCheckUpdates = v) } } }
    }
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

// -------------------------------------------------------------------- settings

private val SPECIAL = listOf(AlertKind.COMBO to "Five or more gifts of one person in a row", AlertKind.TOP to "Two knights fight when somebody takes Top 1, 2 or 3", AlertKind.TAPPER to "Somebody else has tapped the most, from 500 taps", AlertKind.GOAL to "Almost there, and reached. The number is in Viewers, Taps",
    AlertKind.GUEST to "From your own list, with confetti", AlertKind.SUPER_HERE to "With their level", AlertKind.MOD_HERE to "With a shield", AlertKind.FAN_HERE to "With their level", AlertKind.PLAYER to "Who plays next, after every change and when a viewer asks")
/** The sounds and pop-ups of every kind of alert, with large switches: it is mostly used on a phone. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun AlertsScreen() {
    val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val a = s.alerts; val sounds by app.sounds.collectAsState(); val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf<AlertKind?>(null) }; var gift by remember { mutableStateOf<Int?>(null) }; var busy by remember { mutableStateOf(false) }; val device = if (host.isPhone) "phone" else "computer"
    fun pick(set: (String) -> Unit) { scope.launch { try { host.pickSound()?.let { (name, file) -> busy = true; set(app.addSound(name, file)) } } catch (e: CancellationException) { throw e } catch (e: Exception) { app.notice.value = Notice("Sound not added: ${e.message}", true) } finally { busy = false } } }
    fun setSound(k: AlertKind, sound: String) { app.saveAlerts { it.withSound(k, sound) }; if (sound.isNotEmpty()) app.previewAlert(k, instead = true) }
    fun add(k: AlertKind) { if (sounds.isEmpty()) pick { setSound(k, it) } else edit = k }
    edit?.let { k -> val r = a.rule(k); fun set(n: AlertRule) { app.saveAlerts { it.with(k, n) } }
        AlertDialogBox(k.label, r, sounds, busy, { edit = null }, { app.previewAlert(k) }, { setSound(k, it) }, { pick { setSound(k, it) } }, ::set) {
            if (k == AlertKind.GIFT) Choice("Leave out gifts below", a.minGiftCoins, listOf(0, 5, 10, 50, 100, 500), { if (it == 0) "none" else "${Fmt.n(it)} coins" }, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> app.saveAlerts { it.copy(minGiftCoins = v) } }
            if (k == AlertKind.BIG_GIFT) { Choice("From", a.bigGiftCoins, listOf(100, 500, 1_000, 5_000, 10_000, a.bigGiftCoins).distinct().sorted(), { "${Fmt.n(it)} coins" }, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> app.saveAlerts { it.copy(bigGiftCoins = v) } }; Muted("Big gifts have the colour of the gift, or gold, and appear before the others.", Modifier.padding(top = 8.dp)) } } }
    gift?.let { i -> a.giftRules.getOrNull(i)?.let { g -> fun set(n: GiftRule) { app.saveAlerts { it.copy(giftRules = it.giftRules.mapIndexed { j, o -> if (j == i) n else o }) } }
        AlertDialogBox(g.giftName, g.rule, sounds, busy, { gift = null }, { app.previewAlert(AlertKind.GIFT, g.rule, g.giftName) }, { v -> set(g.copy(rule = g.rule.copy(sound = v))); if (v.isNotEmpty()) app.previewAlert(AlertKind.GIFT, g.rule.copy(sound = v), g.giftName, true) }, { pick { v -> set(g.copy(rule = g.rule.copy(sound = v))) } }, { set(g.copy(rule = it)) }, { app.saveAlerts { it.copy(giftRules = it.giftRules.filterIndexed { j, _ -> j != i }) }; gift = null }) {} } }
    val testing by app.testing.collectAsState()
    /** Trying it out and switching it: the same two things at the end of every row. */
    @Composable fun ends(k: AlertKind, play: Boolean, change: (Boolean) -> Unit) { if (play) IconButton({ app.previewAlert(k) }, enabled = !testing) { Icon(Icons.PlayArrow, "Try ${k.label}", Modifier.size(20.dp), tint = if (testing) C.offText else C.link) }; Sw(a.isOn(k), change, Modifier.padding(start = 4.dp), about = k.label) }
    Page {
        Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { Toggle("Alerts on this $device", if (host.isPhone) "Sounds and pop-ups while your LIVE is recorded." else "Sounds and pop-ups while a LIVE is recorded. Normally off, so that only the phone makes a sound.", s.alertsOnThisDevice) { v -> app.saveSettings { it.copy(alertsOnThisDevice = v) } } }
        Two({
            Section("Alerts") { AlertKind.entries.filter { !it.silent }.forEach { k -> val r = a.rule(k)
                Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(onClickLabel = "Change ${k.label}") { edit = k }.padding(vertical = 9.dp)) { Text(k.label, style = MaterialTheme.typography.titleSmall)
                        if (r.sound.isNotEmpty()) Muted("Sound: ${SoundLibrary.name(r.sound)}") else Row(Modifier.clickable(!busy) { add(k) }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Add, null, Modifier.size(15.dp), tint = C.link); Text(if (k.needsSound) "Add a sound to switch it on" else "Add a sound", Modifier.padding(start = 5.dp), color = C.link, style = MaterialTheme.typography.labelLarge) } }
                    ends(k, r.sound.isNotEmpty() || !k.needsSound) { v -> if (v && k.needsSound && r.sound.isEmpty()) add(k) else app.saveAlerts { it.with(k, r.copy(enabled = v)) } } }; Line() }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) }
            // These have a look of their own and are quiet until a sound is added.
            Section("When something special happens") { SPECIAL.forEach { (k, about) -> val r = a.rule(k); val sound = k != AlertKind.PLAYER
                Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).then(if (sound) Modifier.clickable(onClickLabel = "Change ${k.label}") { edit = k } else Modifier).padding(vertical = 9.dp)) { Text(k.label, style = MaterialTheme.typography.titleSmall); Muted(if (r.sound.isEmpty()) about else "Sound: ${SoundLibrary.name(r.sound)}") }; ends(k, true) { v -> app.saveAlerts { it.with(k, r.copy(enabled = v)) } } }; Line() } }
        }, { PopupSettings(); ChatSettings(); CommentSettings() }, {
            Section("One gift with its own sound") { val snap by app.snapshot.collectAsState(); var name by remember { mutableStateOf("") }; val known = remember(snap.giftTypes, a.giftRules) { snap.giftTypes.mapNotNull { it.gift_name }.filter { n -> a.giftRules.none { it.giftName.equals(n, true) } }.distinct().take(6) }
                fun new(n: String) { if (n.isBlank() || a.giftRules.any { it.giftName.equals(n.trim(), true) }) return; val at = a.giftRules.size; app.saveAlerts { it.copy(giftRules = it.giftRules + GiftRule(n.trim(), it.gift.copy(enabled = true))) }; name = ""; gift = at }
                a.giftRules.forEachIndexed { i, g -> Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { gift = i }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(g.giftName, style = MaterialTheme.typography.titleSmall); Muted(if (g.rule.sound.isEmpty()) "No sound" else "Sound: ${SoundLibrary.name(g.rule.sound)}") }; Icon(Icons.ChevronRight, null, Modifier.padding(end = 8.dp).size(18.dp), tint = C.link) }; Line() }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(name, { name = it.take(60) }, Modifier.weight(1f), hint = "Name of the gift"); Btn("Add", { new(name) }, enabled = name.isNotBlank()) }
                if (known.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = chips, verticalArrangement = chips) { known.forEach { n -> Text(n, Modifier.minimumInteractiveComponentSize().clip(CircleShape).background(C.tonal).clickable { new(n) }.padding(horizontal = 14.dp, vertical = 8.dp), color = C.link, style = MaterialTheme.typography.labelLarge) } } }
            Muted(if (host.isPhone) "Viewers hear the sounds only if your LIVE picks them up. If you share your screen, they may see the pop-ups too." else "The sounds come from this computer only.")
        })
    }
}

@Composable internal fun AlertDialogBox(title: String, r: AlertRule, sounds: List<String>, busy: Boolean, close: () -> Unit, test: () -> Unit, choose: (String) -> Unit, add: () -> Unit, set: (AlertRule) -> Unit, delete: (() -> Unit)? = null, more: @Composable () -> Unit) {
    val app = LocalApp.current; val host = LocalHost.current; val notice by app.notice.collectAsState(); val opened = remember { System.currentTimeMillis() }; var drop by remember { mutableStateOf<String?>(null) }; val testing by app.testing.collectAsState()
    drop?.let { d -> Ask("Delete the sound “${SoundLibrary.name(d)}”?", "It is removed from LiveRelay and from every alert that uses it. Your original file is not touched.", "Delete", true, { drop = null }) { app.deleteSound(d) } }
    Sheet(title, close, { Btn("Done", close, primary = true) }, { Row(horizontalArrangement = chips) { if (delete != null) Btn("Delete", delete, danger = true); Btn("Test", test, enabled = !testing, icon = Icons.PlayArrow) } }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            (listOf("") + (sounds + r.sound).filter { it.isNotEmpty() }.distinct()).forEach { x -> val on = x == r.sound
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { choose(x) }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).border(if (on) 6.dp else 1.5.dp, if (on) C.accent else C.muted, CircleShape)); Text(SoundLibrary.name(x), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); if (x.isNotEmpty()) IconButton({ drop = x }) { Icon(Icons.Delete, "Delete ${SoundLibrary.name(x)}", Modifier.size(20.dp), tint = C.muted) } }; Line() }
            Btn(if (busy) "Preparing the sound…" else "Add a sound", add, Modifier.padding(top = 10.dp), enabled = !busy, icon = Icons.Add)
            notice?.takeIf { it.error && it.at > opened }?.let { Banner(it.text, Tone.ERROR, Modifier.padding(top = 8.dp), Icons.Error) }
            if (r.sound.isNotEmpty()) { Text("Volume ${r.volume}%", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall); Slide(r.volume.toFloat(), { set(r.copy(volume = it.toInt())) }, 0f..100f, about = "Volume") }
            Toggle("Show a pop-up", null, r.popup) { set(r.copy(popup = it)) }; Line()
            if (host.isPhone) { Toggle("Vibrate", null, r.vibrate) { set(r.copy(vibrate = it)) }; Line() }
            more()
        } }
}

private val PLACES = listOf("Top left" to PopupPlace(0f, 0f), "Top middle" to PopupPlace(0.5f, 0f), "Top right" to PopupPlace(1f, 0f), "Middle" to PopupPlace(0.5f, 0.5f), "Bottom left" to PopupPlace(0f, 1f), "Bottom middle" to PopupPlace(0.5f, 1f), "Bottom right" to PopupPlace(1f, 1f))

@OptIn(ExperimentalLayoutApi::class) @Composable private fun PopupSettings() {
    val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val p = s.alerts.popup; val now by rememberTick(); val allowed = remember(now) { host.popups.allowed }; val placing by app.placing.collectAsState(); val testing by app.testing.collectAsState()
    fun set(f: (PopupConfig) -> PopupConfig) = app.saveAlerts { it.copy(popup = f(it.popup)) }
    @Composable fun place(label: String, wide: Boolean, m: Modifier) { val at = p.place(wide); val all = PLACES.map { it.second }; Choice(label, at, if (at in all) all else all + at, { x -> PLACES.firstOrNull { it.second == x }?.first ?: "where you dragged it" }, m) { v -> set { it.with(wide, v) } } }
    @Composable fun size(m: Modifier) = Choice("Size", p.size, PopupSize.entries, { it.label }, m) { v -> set { it.copy(size = v) } }
    Section("Pop-ups") { Panel(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (p.enabled) 16.dp else 8.dp)) {
        Toggle("Show pop-ups", if (host.isPhone) "The name and the gift, above the TikTok app." else "The name and the gift, above your other windows.", p.enabled) { v -> set { it.copy(enabled = v) } }
        if (p.enabled) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Line()
            var guide by remember { mutableStateOf(false) }; if (guide && !allowed) PopupGuide { guide = false }
            if (!allowed) Column(Modifier.fillMaxWidth().background(C.warnBg, MaterialTheme.shapes.medium).padding(14.dp), verticalArrangement = chips) { Badge(Icons.Warning, "Not allowed above TikTok yet", C.warn); Muted("Until you allow it, pop-ups appear only inside LiveRelay."); Btn("Show me how", { guide = true }, primary = true) }
            FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Show an example", { app.previewRush() }, enabled = !testing, icon = Icons.PlayArrow); if (allowed) Btn(if (placing) "Stop moving" else "Move it", { app.placing.value = !placing }, icon = Icons.OpenWith) }
            if (placing) Banner(if (host.isPhone) "Open TikTok now if you like, drag the pop-up to its place and tap Done. Turn the phone to set the other way of holding it." else "Drag the pop-up to its place and click Done.", Tone.INFO)
            if (host.popups.turns) { Row(horizontalArrangement = chips) { place("Upright", false, Modifier.weight(1f)); place("Sideways", true, Modifier.weight(1f)) }; size(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = chips) { place("Place", false, Modifier.weight(1f)); size(Modifier.weight(1f)) }
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Toggle("Gift animation", "Every gift comes up large before its name. The dearer, the larger.", p.animate) { v -> set { it.copy(animate = v) } } }; if (p.animate) IconButton({ app.previewAnimation() }, enabled = !testing) { Icon(Icons.PlayArrow, "Try the gift animation", Modifier.size(20.dp), tint = if (testing) C.offText else C.link) } }
            val clear = 100 - p.opacity.coerceAtMost(host.popups.maxOpacity)
            Column { Text("Stays for ${p.seconds} seconds", style = MaterialTheme.typography.bodyMedium); Slide(p.seconds.toFloat(), { v -> set { it.copy(seconds = Math.round(v)) } }, 2f..10f, steps = 7, about = "Seconds") }
            Column { Text("See-through $clear%", style = MaterialTheme.typography.bodyMedium); Slide(clear.toFloat(), { v -> set { it.copy(opacity = 100 - Math.round(v / 5) * 5) } }, (100 - host.popups.maxOpacity).toFloat()..60f, about = "See-through") }
            Btn("Back to default", { set { PopupConfig() } }, enabled = p != PopupConfig())
        } } }
}

/** The newest comments above the game. Whether they are there is the same on both devices; how they look is for the phone alone. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun ChatSettings() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val c = s.chat; val on by app.chatOn.collectAsState(); val testing by app.testing.collectAsState(); val now by rememberTick(); val allowed = remember(now) { host.popups.allowed }
    Section("Comments on screen") { Panel(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (host.isPhone) 16.dp else 8.dp)) { Toggle("Show comments", chatNote() + ".", on) { app.setChat(it) }
        if (host.isPhone) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Line(); var guide by remember { mutableStateOf(false) }; if (guide && !allowed) PopupGuide { guide = false }
            if (!allowed) Btn("Allow above other apps", { guide = true }, primary = true)
            FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Show an example", { app.previewChat() }, enabled = !testing, icon = Icons.PlayArrow); if (host.popups.mayAddTile) Btn("Add to quick settings", { host.popups.addTile() }, icon = Icons.Add) }
            Choice("Size", c.size, PopupSize.entries, { it.label }, Modifier.fillMaxWidth()) { v -> app.saveChat { it.copy(size = v) } }
            Column { Text(if (c.smoke <= 25) "Clear glass" else "Darker glass", style = MaterialTheme.typography.bodyMedium); Slide(c.smoke.toFloat(), { v -> app.saveChat { it.copy(smoke = Math.round(v)) } }, 0f..60f, about = "How dark the glass is") }
            Muted("Drag the LIVE bar to move the comments, upright and sideways each to its own place. The game keeps your fingers everywhere else.") }
    } }
}

/** Where and how long a highlighted comment is shown. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun CommentSettings() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val c = s.alerts.comment; val testing by app.testing.collectAsState()
    fun set(f: (CommentConfig) -> CommentConfig) = app.saveAlerts { it.copy(comment = f(it.comment)) }
    @Composable fun place(label: String, v: Float, m: Modifier, change: (Float) -> Unit) = Choice(label, v, HEIGHTS.map { it.second }, { x -> HEIGHTS.firstOrNull { it.second == x }?.first ?: "Middle" }, m, change)
    Section("Highlighted comments") { Panel(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (c.enabled) 16.dp else 8.dp)) {
        Toggle("Show highlighted comments", "A moderator answers a comment with !\u2060show" + (if (host.isPhone) ", or presses Highlight on the paired computer" else "") + ", and it appears large on this ${if (host.isPhone) "phone" else "computer"}. No sound.", c.enabled, enabled = s.alerts.popup.enabled) { v -> set { it.copy(enabled = v) }; if (!v) app.comments.clear() }
        if (c.enabled && s.alerts.popup.enabled) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Line()
            Btn("Show an example", { app.previewComment() }, enabled = !testing, icon = Icons.PlayArrow)
            if (host.popups.turns) Row(horizontalArrangement = chips) { place("Upright", c.upright, Modifier.weight(1f)) { v -> set { it.copy(upright = v) } }; place("Sideways", c.sideways, Modifier.weight(1f)) { v -> set { it.copy(sideways = v) } } } else place("Place", c.upright, Modifier.fillMaxWidth()) { v -> set { it.copy(upright = v) } }
            Column { Text("Stays for ${c.seconds} seconds", style = MaterialTheme.typography.bodyMedium); Slide(c.seconds.toFloat(), { v -> set { it.copy(seconds = Math.round(v)) } }, 4f..20f, steps = 15, about = "Seconds for a comment") }
            Muted("Push it aside or press its cross to remove it.") }
    } }
}
private val HEIGHTS = listOf("Top" to 0f, "Above the middle" to 0.25f, "Middle" to 0.5f, "Below the middle" to 0.75f, "Bottom" to 1f)

/** Light is the design LiveRelay was made for; dark is easier on the eyes in a dark room. */
@Composable fun LookSection() { val app = LocalApp.current; val s by app.settings.collectAsState(); val phone = LocalHost.current.isPhone
    Section("Appearance") { Segments(s.look, Look.entries.map { it to it.label }, Modifier.widthIn(max = 460.dp)) { v -> app.saveSettings { it.copy(look = v) } }; Muted(when (s.look) { Look.LIGHT -> "White and blue."; Look.DARK -> "Easier on the eyes in a dark room."; Look.AUTO -> if (phone) "Follows the setting of this phone." else "Follows the setting of Windows." }, Modifier.padding(top = 9.dp)) } }

@Composable fun DataSettings() {
    val app = LocalApp.current; val s by app.settings.collectAsState(); var key by remember(s.apiKey) { mutableStateOf(s.apiKey) }; var show by remember { mutableStateOf(false) }; var wipe by remember { mutableStateOf(false) }; val st by app.production.monitor.state.collectAsState()
    if (wipe) Ask("Delete every recorded LIVE?", "All sessions, gifters and events on this device are removed. This cannot be undone.", "Delete everything", true, { wipe = false }) { app.viewing.value = null; app.production.store.deleteAllSessions(); app.notice.value = Notice("All recorded LIVEs were deleted") }
    Section("Connection key (optional)") { Muted("Connections use the free service Euler Stream, which has a daily limit. With your own free key from eulerstream.com the limit is yours alone.")
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(key, { key = it.trim() }, Modifier.weight(1f), label = "Key", secret = !show, trailing = { IconButton({ show = !show }) { Icon(Icons.Visibility, if (show) "Hide" else "Show", Modifier.size(20.dp), tint = if (show) C.link else C.muted) } }); Btn("Save", { app.saveSettings { it.copy(apiKey = key) }; app.notice.value = Notice("Key saved") }, Modifier.heightIn(min = 54.dp), enabled = key != s.apiKey) } }
    Section("Stored data") { Muted("Everything stays on this device."); Choice("Keep raw messages", s.rawDays, listOf(1, 3, 7, 14, 30), { "$it days" }, Modifier.padding(top = 10.dp).then(if (LocalHost.current.isPhone) Modifier.fillMaxWidth() else Modifier.width(240.dp))) { v -> app.saveSettings { it.copy(rawDays = v) } }
        Btn("Delete all recorded LIVEs", { wipe = true }, Modifier.padding(top = 10.dp), danger = true, enabled = !st.phase.active, icon = Icons.Delete) }
}
/** The first thing in Settings, and all there is to say about LiveRelay itself. */
@Composable fun AboutSection(modifier: Modifier = Modifier) { val app = LocalApp.current
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Image(rememberVectorPainter(Icons.Mark), null, Modifier.size(if (LocalHost.current.isPhone) 58.dp else 46.dp)); Column { Text("Made by Nizam", style = MaterialTheme.typography.displaySmall.copy(fontSize = if (LocalHost.current.isPhone) 27.sp else 25.sp, lineHeight = 32.sp)); Muted("LiveRelay ${app.platform.version}") } } }

/** How to let pop-ups appear above TikTok, with both system pages one press away. It stays open behind them, and the caller closes it once the permission is there. */
@Composable fun PopupGuide(close: () -> Unit) { val popups = LocalHost.current.popups
    Sheet("Show pop-ups above TikTok", close, { Btn("Open the setting", { popups.askPermission() }, primary = true) }, { TextBtn("Close", close) }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Step(1, if (popups.opensList) "Tap Open the setting. In the list, choose LiveRelay." else "Tap Open the setting.")
            Step(2, "Turn the switch on, then come back here.")
            if (popups.mayRefuse) Column(Modifier.fillMaxWidth().background(C.warnBg, MaterialTheme.shapes.medium).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("“App was denied access”, or the switch is grey?", color = C.warn, style = MaterialTheme.typography.titleSmall)
                Text("Android does this to apps that were not installed from a store. Nothing is broken.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
                Step(1, "Tap Open app info.")
                Step(2, "Tap ⋮ at the top right, then Allow restricted settings. Confirm with your PIN or fingerprint.")
                Step(3, "Come back and tap Open the setting again.")
                Btn("Open app info", { popups.openAppInfo() }, color = C.raised)
                Muted("Nothing under ⋮? Try to turn the switch on once first. The choice appears after Android has refused it.")
            }
        }
    }
}
@Composable private fun Step(n: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.size(24.dp).background(C.selected, CircleShape), contentAlignment = Alignment.Center) { Text("$n", color = C.link, style = MaterialTheme.typography.labelMedium) }
    Text(text, Modifier.weight(1f).padding(top = 2.dp), color = C.text, style = MaterialTheme.typography.bodyMedium)
}
