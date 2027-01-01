package app.liverelay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.app.*
import app.liverelay.core.recovery.Control
import app.liverelay.core.team.ScreenTarget
import kotlinx.coroutines.*

private fun String.statusLabel() = lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable internal fun StreamingDevice() {
    val app = LocalApp.current
    val selected by app.screen.collectAsState()
    val phones by app.peers.screens.collectAsState()
    val peers by app.peers.peers.collectAsState()
    if (peers.isEmpty()) return
    val saved = if (app.platform.isHost) peers.mapNotNull { peer ->
        peer.deviceId?.let { ScreenTarget(it, peer.name) }?.takeIf { it.valid() }
    } else emptyList()
    val choices = (listOfNotNull(app.self.takeUnless { app.platform.isHost }) + phones.map { it.target } + saved)
        .distinctBy { it.id }
    val target = selected
    var choose by remember { mutableStateOf<ScreenTarget?>(null) }
    choose?.let { next ->
        Ask("Use ${next.name} for LIVE?", "Shared overlays and remote controls will move to this phone.", "Use phone",
            onNo = { choose = null }, onYes = { app.selectScreen(next) })
    }
    Panel(gap = 8.dp) {
        Head("Streaming device", Icons.Phone, Hue.BLUE)
        if (target == null) Muted(if (choices.isEmpty()) "Connect the streaming phone to choose it." else
            "Choose the phone used for LIVE. Other phones act as moderators.")
        if (target != null) key(target.id) {
            val here = app.isScreen()
            val info = phones.find { it.target.id == target.id }
            val online = here || info != null
            val label = if (here) "This phone" else if (online) "Connected" else "Offline"
            Text("${target.name} · $label", style = MaterialTheme.typography.titleMedium)
            if (online) {
                val state by app.monitorState.collectAsState()
                val issue by app.overlayIssue.collectAsState()
                val status = if (here) app.chatState() else info?.chat
                KeyValue("TikTok", (if (here) state.phase.name else info?.phase.orEmpty()).statusLabel())
                KeyValue("Comments", status?.statusLabel() ?: "Waiting")
                val problem = if (here) issue else info?.problem
                KeyValue("Overlays", problem ?: "No fault reported")
                val sync = if (here) peers.mapNotNull { it.lastSyncAt }.maxOrNull() else info?.syncedAt
                KeyValue("Last sync", sync?.let { Fmt.ago(it) } ?: "Waiting", line = false)
                var manage by remember { mutableStateOf(false) }
                Btn(if (manage) "Close controls" else "Manage", { manage = !manage })
                if (manage) RecoveryActions(target)
            } else Muted("Check the connection or reopen LiveRelay on this phone. Overlays stay assigned to it.")
        }
        choices.filter { it.id != target?.id }.forEach { p ->
            val suffix = if (p == app.self) "this phone" else p.id.takeLast(4) +
            if (phones.any { it.target.id == p.id }) "" else " · Offline"
        TextBtn("Use ${p.name} · $suffix", { choose = p })
        }
    }
}

@Composable private fun RecoveryActions(target: ScreenTarget) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val actions = listOf("refresh" to "Refresh comments", "restart" to "Restart overlay",
        "reconnect" to "Reconnect TikTok monitoring", "sync" to "Sync missing events", "reset" to "Reset chat position")
    for ((action, label) in actions) {
        Btn(label, {
            busy = true
            scope.launch {
                try {
                    app.remote(Control(target.id, action))
                    note = "$label · request accepted"
                } catch (e: Exception) { note = e.message ?: "Check the phone connection" }
                finally { busy = false }
            }
        }, enabled = !busy)
    }
    if (note.isNotEmpty()) Muted(note)
}

@Composable internal fun RecoveryWarning() {
    val app = LocalApp.current
    val target = app.screen.collectAsState().value ?: return
    if (app.isScreen() || app.peers.peers.collectAsState().value.isEmpty()) return
    val route = app.peers.screens.collectAsState().value.find { it.target.id == target.id }
    val failure = route?.problem ?: if (route == null && app.monitorState.collectAsState().value.recording)
        "Offline. Check the connection or reopen LiveRelay on the streaming phone." else return
    val scope = rememberCoroutineScope()
    Panel(gap = 6.dp) {
        Text("${target.name} · $failure", style = MaterialTheme.typography.bodyMedium)
        Row {
            TextBtn("Try again", {
                if (route == null) app.networkBack() else scope.launch {
                    runCatching { app.remote(Control(target.id, "restart")) }
                        .onFailure { app.notice.value = Notice(it.message ?: failure, true) }
                }
            })
            TextBtn("Details", { app.goTo.value = AppCore.PAIRING }, more = true)
        }
    }
}

@Composable internal fun RemoteSoundPanel() {
    val app = LocalApp.current
    val target = app.screen.collectAsState().value ?: return
    if (app.isScreen()) return
    val connected = app.peers.screens.collectAsState().value.any { it.target.id == target.id }
    key(target.id, connected) {
        var open by remember { mutableStateOf(false) }
        Btn("Manage sounds on ${target.name}" + if (connected) "" else " · Offline", { open = true }, enabled = connected)
        if (open) RemoteSoundSheet(target) { open = false }
    }
}

@Composable private fun RemoteSoundSheet(phone: ScreenTarget, close: () -> Unit) {
    val app = LocalApp.current
    val host = LocalHost.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf<Control?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun run(action: String, k: AlertKind? = null, value: Int = 0) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                current = if (action == "upload" && k != null) {
                    val (name, file) = host.pickSound() ?: return@launch
                    app.sendSound(phone.id, k, name, file)
                } else app.remote(Control(phone.id, action, kind = k, value = value))
            } catch (e: Exception) { error = e.message ?: "Change not confirmed. Check the phone." }
            finally { busy = false }
        }
    }
    LaunchedEffect(phone.id) { run("sounds") }
    Sheet("Sounds · ${phone.name}", close, { Btn("Close", close) }, null) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Muted("Edits and tests play on the streaming phone. Uploads use the first 10 seconds.")
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = C.error)
            TextBtn("Refresh", { run("sounds") }, enabled = !busy)
            current?.let { state ->
                Btn(if (state.muted) "Unmute alerts" else "Mute alerts temporarily",
                    { run("mute", value = if (state.muted) 0 else 1) }, enabled = !busy)
                state.sounds.forEach { (k, sound) ->
                    Line()
                    Text(k.label, style = MaterialTheme.typography.titleSmall)
                    Muted(sound.name + if (sound.enabled) "" else " · Off")
                    var volume by remember(sound.volume, error) { mutableFloatStateOf(sound.volume.toFloat()) }
                    Text("Volume ${volume.toInt()}%")
                    Slider(volume, { volume = it }, enabled = !busy, valueRange = 0f..100f,
                        onValueChangeFinished = { run("volume", k, volume.toInt()) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Upload", { run("upload", k) }, enabled = !busy)
                        Btn("Test", { run("test", k) }, enabled = !busy && !state.muted && sound.name != "No sound")
                    }
                }
            }
        }
    }
}
