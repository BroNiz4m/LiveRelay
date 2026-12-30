package app.liverelay.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.donations.*
import app.liverelay.core.monitor.*
import app.liverelay.core.sim.SimConnector
import app.liverelay.db.Donation
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** The page Sociabuzz and its pop-up: pictures and real presses. */
class SociabuzzUiTest {
    private val out = File(System.getProperty("renders") + "-sociabuzz").apply { mkdirs() }
    private class Box : DonationSource { @Volatile var take: ((String) -> Unit)? = null; @Volatile var token = false
        override suspend fun listen(address: String, key: String, take: (String) -> Unit) { take("""{"t":"hello","now":5,"box":"b1","token":$token,"last":null}"""); this.take = take; awaitCancellation() }
        override suspend fun setToken(address: String, key: String, token: String) { this.token = true }; override suspend fun forget(address: String, key: String) {} }
    private class Desk(val app: AppCore, val box: Box, val dir: File, val out: File) {
        suspend fun shot(name: String, w: Int, h: Int, d: Float = 1.5f, font: Float = 1f, phone: Boolean = true, taps: List<Pair<Float, Float>> = emptyList(), content: @Composable () -> Unit = { SociabuzzScreen() }) {
            val host = object : UiHost by DesktopHost({ null }, dir) { override val isPhone = phone; override fun copy(text: String) {} }; val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, host) { content() } }
            try { var t = 0L; suspend fun run(n: Int) = repeat(n) { s.render(t); t += 100_000_000; delay(45) }
                run(7); for ((x, y) in taps) { val at = Offset((if (x < 0) w + x else x) * d, y * d); for (e in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) s.sendPointerEvent(e, at); run(7) }
                val b = s.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { s.close() } }
    }
    private fun desk(block: suspend Desk.() -> Unit) = runBlocking { val dir = Files.createTempDirectory("lr-sociabuzz").toFile(); val real = DesktopPlatform(dir) {}; val box = Box()
        val p = object : Platform by real { override val donations = box; override val connector: (() -> String?) -> LiveConnector = { SimConnector(0.0, seed = 5) }; override suspend fun play(job: SoundJob) {} }; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { withTimeout(90_000) { Desk(AppCore(p, scope).also { it.start() }, box, dir, out).block() } } finally { scope.cancel() } }

    @Test fun `the page from the first visit to a LIVE with donations`() = desk { shot("connect-360", 360, 900); shot("connect-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }
        app.connect("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }; app.connectSociabuzz("https://relay.example.workers.dev", "streamer.demo"); app.sociabuzz.state.first { it.online }; shot("none-360", 360, 640); shot("settings-new-360", 360, 1900, taps = listOf(-60f to 27f))
        val now = System.currentTimeMillis(); val s = app.production.store
        fun add(n: Int, name: String, cents: Long, msg: String = "", cur: String = "MYR", test: Boolean = false, ago: Long = 0) = s.addDonation(Donation("k$n", now + n * 1_000 - ago, name, msg, cents, cur, if (test) 1 else 0))
        add(1, "Ali", 1_000, "Terbaik bang, main elok-elok!"); add(2, "Nama yang sangat panjang sekali 🎮 tak muat", 2_550, "ID saya 737373737 (2001) nak main dengan abang boleh tak kalau lepas ni saya dah lama tunggu giliran 😭"); add(3, "Jessica", 5_000_000, "Ini hanya test notifikasi", "IDR", true); add(4, "Budi", 2_500_000, "Semangat!", "IDR"); add(5, "Farah ✨", 125_000); add(6, "Ali", 500, "lagi sekali"); add(7, "Hafiz", 300, "semalam punya", ago = 86_400_000L)
        app.donations.first { it.live.size == 6 }; shot("page-360", 360, 980); shot("page-320-large-text", 320, 1100, font = 1.3f); shot("page-sideways", 740, 360); shot("page-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }; shot("page-900", 900, 560, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }
        shot("details-360", 360, 760, taps = listOf(80f to 405f)); shot("top-360", 360, 760, taps = listOf(180f to 27f)); assertNull(app.sociabuzz.setToken("x")); shot("settings-360", 360, 1900, taps = listOf(-60f to 27f)); shot("settings-320-large-text", 320, 2300, font = 1.3f, taps = listOf(-50f to 27f)); shot("settings-pc", 1280, 720, 1f, phone = false, taps = listOf(699f to 82f)) { DesktopUi(start = Tab.Sociabuzz) }
        box.take!!("""{"t":"last","last":{"at":${System.currentTimeMillis()},"result":"token","fields":[]}}"""); shot("wrong-token-360", 360, 640); app.saveSettings { it.copy(look = Look.DARK) }; app.settings.first { it.look == Look.DARK }; shot("page-dark-360", 360, 980)
        println("SOCIABUZZ RENDERS " + out.list()!!.size) }
    @Test fun `the pop-up upright and sideways`() = desk { fun c(n: Int, name: String, amount: String, msg: String, test: Boolean = false) = AlertCard("$n", AlertKind.DONATION, name, null, simulated = test, amount = amount, message = msg)
        val cards = listOf(c(1, "Ali", "RM 10.00", "Terbaik bang, main elok-elok!"), c(2, "Nama yang sangat panjang sekali 🎮 tak muat", "RM 1,250.00", "Assalamualaikum abang, saya dari Kelantan, boleh tak kalau lepas ni saya nak main satu game dengan abang sebab dah lama tunggu giliran saya ni 😭🙏 semoga abang terus maju"), c(3, "Farah ✨", "RM 5.00", "", true), AlertCard("4", AlertKind.FOLLOW, "Daniel", null))
        for ((n, w, wide) in listOf(Triple("popup-360", 360, false), Triple("popup-320", 320, false), Triple("popup-sideways", 740, true))) shot(n, w, 460, 2f, if (w == 320) 1.3f else 1f) { Box(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).padding(8.dp)) { PopupStack(cards, PopupSize.MEDIUM, wide, false, Modifier.width(PopupGeometry.width(w.toFloat(), wide, PopupSize.MEDIUM).dp)) } } }
}
