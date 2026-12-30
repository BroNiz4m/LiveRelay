package app.liverelay.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.liverelay.core.app.*
import app.liverelay.core.monitor.*
import app.liverelay.ui.*
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** Presses the real buttons of the Dashboard's first line, for somebody who is not live yet. */
class ConnectTest {
    private class NotYet(val asked: AtomicInteger) : LiveConnector {
        override suspend fun lookup(username: String): Lookup { asked.incrementAndGet(); delay(300); return Lookup.NotLive }
        override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) = Unit
    }
    private class Desk(val app: AppCore, val scene: ImageComposeScene, val asked: AtomicInteger, val dir: File) {
        private var t = 0L; val phase get() = app.monitorState.value.phase
        suspend fun run(ms: Int) { repeat(ms / 25) { scene.render(t); t += 25_000_000; delay(25) } }
        suspend fun click(at: Offset, hold: Int = 50) { scene.sendPointerEvent(PointerEventType.Move, at); run(25); scene.sendPointerEvent(PointerEventType.Press, at, button = PointerButton.Primary); run(hold); scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary); run(25) }
        fun picture(name: String) = File(File(System.getProperty("renders")).parentFile, "connect-$name.png").writeBytes(scene.render(t).encodeToData()!!.bytes)
    }
    private val connect = Offset(890f, 27f); private val switch = Offset(1260f, 27f)

    private fun desk(block: suspend Desk.() -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("lr-connect").toFile(); val asked = AtomicInteger(); val real = DesktopPlatform(dir) {}
        val p = object : Platform by real { override val connector: (() -> String?) -> LiveConnector = { NotYet(asked) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); app.production.store.addRecentUser("somebody")
        val scene = ImageComposeScene(1290, 200, Density(1f)) { LrTheme(app, DesktopHost({ null }, dir)) { Box(Modifier.fillMaxSize()) { ConnectBar(wide = true) } } }
        try { Desk(app, scene, asked, dir).apply { run(500) }.block() } finally { scene.close(); scope.cancel() }
    }

    @Test fun `switch first, then Connect once`() = desk { picture("start"); click(switch); assertTrue(app.settings.value.waitForLive); click(connect); run(700); picture("waiting"); assertEquals(Phase.WAITING, phase); assertEquals(1, asked.get()) }
    @Test fun `Connect first, then the switch`() = desk { click(connect); run(700); picture("notlive"); assertEquals(Phase.NOT_LIVE, phase); click(switch); run(700); picture("switched"); assertEquals(Phase.WAITING, phase) }
    @Test fun `the switch right after Connect, while TikTok is still being asked`() = desk { click(connect); click(switch); run(900); picture("quick"); assertEquals(Phase.WAITING, phase) }
    @Test fun `pressing Connect again and again does not cancel`() = desk { click(switch); repeat(12) { click(connect) }; run(500); assertEquals(Phase.WAITING, phase); assertEquals(1, asked.get()) }
    @Test fun `Cancel does cancel`() = desk { click(switch); click(connect); run(1700); assertEquals(Phase.WAITING, phase); click(Offset(1225f, 38f)); run(500); assertEquals(Phase.IDLE, phase) }
    @Test fun `the switch does not call back an old name while another one is typed`() = desk { click(connect); run(700); assertEquals(Phase.NOT_LIVE, phase); app.waitForLive(true, "somebody.else"); run(500); assertEquals(Phase.NOT_LIVE, phase); assertEquals(1, asked.get()) }
}
