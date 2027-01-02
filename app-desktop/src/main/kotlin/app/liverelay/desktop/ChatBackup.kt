package app.liverelay.desktop

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import app.liverelay.core.alerts.WebChatBackup
import app.liverelay.core.alerts.WebChatLine
import app.liverelay.core.app.AppCore
import app.liverelay.core.model.LiveJson
import app.liverelay.core.monitor.MonitorState
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.decodeFromString
import java.io.File
import java.util.concurrent.TimeUnit

/** Kept across tab changes, discarded when recording ends or the room changes. */
internal class ChatBackup {
    private var enabled by mutableStateOf(false)
    private var ask by mutableStateOf(false)
    private var error by mutableStateOf(false)
    private var reading by mutableStateOf(false)
    private var count by mutableStateOf(0)

    @Composable fun Button() {
        Btn(when {
            !enabled -> "Chat backup"
            !reading -> "Waiting for chat"
            else -> "Backup · $count"
        }, { ask = true }, icon = Icons.Chat)
    }

    @Composable fun Run(app: AppCore, state: MonitorState) {
        val room = state.roomId ?: return
        val handle = state.username?.removePrefix("@")?.lowercase() ?: return
        if (error) Sheet("Chat backup stopped", { error = false }, { Btn("OK", { error = false }) }, null) {
            Text("Check that Microsoft Edge WebView2 Runtime is available and try again. The regular recording continues.")
        }
        if (ask) Sheet(if (enabled) "Stop chat backup?" else "Open chat backup?", { ask = false }, {
            Btn(if (enabled) "Stop backup" else "Open TikTok", {
                ask = false
                if (!enabled) { reading = false; count = 0 }
                enabled = !enabled
            }, primary = true)
        }) {
            Text(if (enabled) "Added $count comments. Closing the private window ends this backup. Regular recording continues."
                else "Keep the private TikTok window open on @$handle at the latest messages. Sign in there if needed.\n\nLiveRelay compares visible names and text, saves missing comments including recent history, and shares them with paired chat screens. Web matches can miss or repeat messages. Times show when comments were read.")
        }
        LaunchedEffect(enabled, room, handle) {
            if (!enabled) return@LaunchedEffect
            val backup = WebChatBackup(app.production.store, room)
            try {
                snapshots(handle).collect { (time, rows) ->
                    reading = !rows.isNullOrEmpty()
                    if (rows.isNullOrEmpty()) {
                        backup.accept(emptyList(), time, time)
                    } else {
                        delay((time + 3500 - System.currentTimeMillis()).coerceAtLeast(0))
                        val added = withContext(Dispatchers.IO) { app.acceptWebChat(backup, room, rows, time) }
                        count += added
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            enabled = false
        }
    }

    private fun snapshots(handle: String) = flow {
        val root = checkNotNull(System.getProperty("compose.application.resources.dir"))
        val exe = File(root, "chat-window/ChatWindow.exe")
        val child = ProcessBuilder(exe.absolutePath, handle).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val reader = child.inputStream.bufferedReader(Charsets.UTF_8)
            while (currentCoroutineContext().isActive) {
                if (!reader.ready() && child.isAlive) { delay(150); continue }
                val line = reader.readLine() ?: break
                val rows = LiveJson.decodeFromString<List<WebChatLine>?>(line)
                emit(System.currentTimeMillis() to rows)
            }
            check(child.waitFor() == 0)
        } finally {
            runCatching { child.outputStream.close() }
            if (!child.waitFor(3, TimeUnit.SECONDS)) child.destroy()
            child.inputStream.close()
        }
    }.flowOn(Dispatchers.IO)
}
