package app.liverelay.desktop

import app.liverelay.connector.*
import app.liverelay.core.app.AppCore
import app.liverelay.core.app.Platform
import app.liverelay.core.monitor.LiveConnector
import kotlinx.coroutines.runBlocking
import java.awt.Frame
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.net.InetAddress
import java.net.ServerSocket
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * The real Windows app, connected to connector's FakeLive instead of TikTok. Needs its own LIVERELAY_HOME.
 * Arguments: address of FakeLive, then a local port that takes one command per connection, for scripted tests.
 */
fun main(args: Array<String>) {
    require(!System.getenv("LIVERELAY_HOME").isNullOrBlank()) { "Set LIVERELAY_HOME, so that test data stays out of the real database" }
    launchApp({ app -> args.getOrNull(1)?.let { p -> thread(isDaemon = true) { listen(app, p.toInt()) } } }) { dir, exit -> val p = DesktopPlatform(dir, exit); object : Platform by p { override val plainHttpUpdates = true; override val connector: (() -> String?) -> LiveConnector = { key -> TikTokConnector(Endpoints(args[0], args[0]), key) } } }
}

private fun listen(app: AppCore, port: Int) = ServerSocket(port, 5, InetAddress.getLoopbackAddress()).use { server -> while (true) server.accept().use { s ->
    val c = s.getInputStream().bufferedReader().readLine()?.trim()?.split(' ') ?: return@use; val m = app.production.monitor
    val answer = try { when (c[0]) {
        "connect" -> { app.connect(c[1]); "ok" }; "wait" -> { app.saveSettings { it.copy(waitForLive = c[1] == "on") }; "ok" }; "stop" -> { runBlocking { m.stop() }; "ok" }
        "pair" -> app.peers.offer(null).code(); "peers" -> app.peers.peers.value.joinToString("\n"); "state" -> m.state.value.toString()
        "stats" -> app.production.store.sessions().first().let { x -> "${x.id} ${app.production.store.stats(x.id)}" }
        "sync" -> runBlocking { app.recover(m.state.value.roomId ?: app.production.store.sessions().first().room_id) }.toString()
        "download" -> runBlocking { app.updater.check()?.let { app.updater.download(it) } }.let { app.updater.state.value.toString() }; "install" -> runBlocking { app.install(c.getOrNull(1) == "alone") }.toString(); "version" -> app.platform.version
        "click" -> click(c[1].toInt(), c[2].toInt()); "players" -> app.production.store.let { x -> x.players(x.sessions().first().id) }.toString()
        "log" -> app.debugReport().takeLast(4000); else -> "?"
    } } catch (e: Throwable) { "error ${e.message}" }
    s.getOutputStream().write((answer + "\n").toByteArray()) } }

/** A mouse click inside the window, given to it directly, so that the real mouse stays where it is. The button is down for 60 ms, as with a hand. */
private fun click(x: Int, y: Int): String {
    var hit = "no window"
    fun send(id: Int, mask: Int, button: Int) = SwingUtilities.invokeAndWait {
        val w = Frame.getFrames().firstOrNull { it.isVisible && it.title.startsWith("LiveRelay") } ?: return@invokeAndWait
        val t = SwingUtilities.getDeepestComponentAt(w, x, y) ?: return@invokeAndWait; val at = SwingUtilities.convertPoint(w, x, y, t); hit = t.javaClass.simpleName
        t.dispatchEvent(MouseEvent(t, id, System.currentTimeMillis(), mask, at.x, at.y, if (button == 0) 0 else 1, false, button))
    }
    send(MouseEvent.MOUSE_MOVED, 0, 0); Thread.sleep(60); send(MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1); Thread.sleep(60); send(MouseEvent.MOUSE_RELEASED, 0, MouseEvent.BUTTON1)
    return hit
}
