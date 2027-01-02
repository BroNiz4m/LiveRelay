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
import app.liverelay.core.sim.SimFactory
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
    private class Desk(val sim: SimConnector, val app: AppCore, val box: Box, val dir: File, val out: File) {
        suspend fun shot(name: String, w: Int, h: Int, d: Float = 1.5f, font: Float = 1f, phone: Boolean = true, taps: List<Pair<Float, Float>> = emptyList(), content: @Composable () -> Unit = { SociabuzzScreen() }) {
            val host = object : UiHost by DesktopHost({ null }, dir) { override val isPhone = phone; override fun copy(text: String) {}; /* painted: quicker without a graphics chip */ override fun lens(program: String): Lens? = null }; val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, host) { content() } }
            try { var t = 0L; suspend fun run(n: Int) = repeat(n) { s.render(t); t += 100_000_000; delay(45) }
                run(7); for ((x, y) in taps) { val at = Offset((if (x < 0) w + x else x) * d, y * d); for (e in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) s.sendPointerEvent(e, at); run(7) }
                val b = s.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { s.close() } }
    }
    private fun desk(block: suspend Desk.() -> Unit) = runBlocking { val dir = Files.createTempDirectory("lr-sociabuzz").toFile(); val real = DesktopPlatform(dir) {}; val box = Box(); val sim = SimConnector(0.0, seed = 5)
        val p = object : Platform by real { override val donations = box
            override val exchangeRates = RateSource { c, day ->
                val price = when (c) { "USD" -> "4.30"; "SGD" -> "3.35"; "IDR" -> "0.00027"; else -> null }
                price?.let { RinggitRate(c, day, it, day, System.currentTimeMillis()) }
            }
            override val connector: (() -> String?) -> LiveConnector = { sim }; override suspend fun play(job: SoundJob) {} }; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { withTimeout(180_000) { Desk(sim, AppCore(p, scope).also { it.start() }, box, dir, out).block() } } finally { scope.cancel() } }

    @Test fun mixedCurrencyAndTabs() = desk {
        box.token = true
        app.connect("streamer.demo")
        app.monitorState.first { it.phase == Phase.CONNECTED }
        app.connectSociabuzz("https://relay.example.workers.dev", "streamer.demo")
        app.sociabuzz.state.first { it.online }
        val now = System.currentTimeMillis()
        val db = app.production.store
        val rows = listOf(
            Donation("one", now + 1, "Siti", "", 5000, "MYR", 0, ""),
            Donation("two", now + 2, "Siti", "", 2000, "USD", 0, ""),
            Donation("three", now + 3, "Farah", "", 15000, "MYR", 0, ""),
            Donation("four", now + 4, "John", "", 3000, "SGD", 0, ""),
            Donation("five", now + 5, "Budi", "", 10000000, "IDR", 0, ""))
        rows.forEach { assertTrue(db.addDonation(it)) }
        assertFalse(db.addDonation(rows.first()))
        val page = app.donations.first { it.count == 5 && !it.total.pending }
        assertEquals(41350L, page.total.myr)
        assertEquals("Farah", page.largest?.name)
        assertEquals(listOf("Farah", "Siti", "John", "Budi"), page.top.map { it.name })
        sim.make { listOf(chat(users[19], "Hello"), gift(users[19], SimFactory.ROSE, 3, true)) }
        val viewer = withTimeout(5000) {
            while (db.people().isEmpty()) delay(50)
            db.people().first().userId
        }
        shot("mixed-total", 360, 810)
        shot("mixed-top", 360, 920, taps = listOf(180f to 27f))
        shot("mixed-profile", 360, 900) { ViewerCard(viewer, null) }
        shot("mixed-narrow", 320, 860, font = 1.3f, taps = listOf(160f to 27f))
        shot("mixed-pc", 1100, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }
        val desktop: @Composable () -> Unit = { DesktopUi(start = Tab.Sociabuzz) }
        val settings = 444f to 35f
        val donations = 286f to 35f
        shot("settings-switch", 1100, 720, 1f, phone = false, taps = listOf(settings), content = desktop)
        shot("donations-return", 1100, 720, 1f, phone = false, taps = listOf(settings, donations), content = desktop)
        // Compare the unhovered left edge of the Donations selector across both transitions.
        fun edge(name: String): List<Int> {
            val image = javax.imageio.ImageIO.read(File(out, name + ".png"))
            return (225..247).map { x -> image.getRGB(x, 35) }
        }
        assertNotEquals(edge("mixed-pc"), edge("settings-switch"))
        assertNotEquals(edge("settings-switch"), edge("donations-return"))
        shot("settings-phone", 360, 800, taps = listOf(295f to 26f))
        shot("donations-phone", 360, 800, taps = listOf(295f to 26f, 60f to 26f))
        db.deleteDonation(rows[1])
        val reduced = app.donations.first { it.count == 4 }
        assertEquals(32750L, reduced.total.myr)
        assertEquals(1, reduced.top.first { it.name == "Siti" }.count)
    }

    @Test fun `the page from the first visit to a LIVE with donations`() = desk { shot("connect-360", 360, 900); shot("connect-here-360", 360, 900, taps = listOf(100f to 330f)); shot("connect-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }
        app.connect("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }; app.connectSociabuzz("https://relay.example.workers.dev", "streamer.demo"); app.sociabuzz.state.first { it.online }; shot("steps-first-360", 360, 2500); shot("steps-320-large-text", 320, 2900, font = 1.3f); shot("steps-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }; shot("none-360", 360, 640, taps = listOf(60f to 27f))
        val now = System.currentTimeMillis(); val s = app.production.store
        fun add(n: Int, name: String, cents: Long, msg: String = "", cur: String = "MYR", test: Boolean = false, ago: Long = 0) = s.addDonation(Donation("k$n", now + n * 1_000 - ago, name, msg, cents, cur, if (test) 1 else 0, ""))
        add(1, "Ali", 1_000, "Terbaik bang, main elok-elok!"); add(2, "Nama yang sangat panjang sekali 🎮 tak muat", 2_550, "ID saya 737373737 (2001) nak main dengan abang boleh tak kalau lepas ni saya dah lama tunggu giliran 😭"); add(3, "Jessica", 5_000_000, "Ini hanya test notifikasi", "IDR", true); add(4, "Budi", 2_500_000, "Semangat!", "IDR"); add(5, "Farah ✨", 125_000); add(6, "Ali", 500, "lagi sekali"); add(7, "Hafiz", 300, "semalam punya", ago = 86_400_000L)
        app.donations.first { it.live.size == 6 }; shot("page-360", 360, 980); shot("page-320-large-text", 320, 1100, font = 1.3f); shot("page-sideways", 740, 360); shot("page-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }; shot("page-900", 900, 560, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }
        shot("details-360", 360, 760, taps = listOf(80f to 405f)); shot("top-360", 360, 760, taps = listOf(180f to 27f)); assertNull(app.sociabuzz.setToken("x")); shot("settings-360", 360, 2300, taps = listOf(-60f to 27f)); shot("settings-320-large-text", 320, 2700, font = 1.3f, taps = listOf(-50f to 27f)); shot("settings-pc", 1280, 720, 1f, phone = false, taps = listOf(594f to 45f)) { DesktopUi(start = Tab.Sociabuzz) }
        box.take!!("""{"t":"last","last":{"at":${System.currentTimeMillis()},"result":"token","fields":[]}}"""); shot("wrong-token-360", 360, 640); app.saveSettings { it.copy(look = Look.DARK) }; app.settings.first { it.look == Look.DARK }; shot("page-dark-360", 360, 980)
        println("SOCIABUZZ RENDERS " + out.list()!!.size) }
    @Test fun `a donation without a box, upright and sideways`() = desk { fun c(n: Int, name: String, amount: String, msg: String, test: Boolean = false) = DonationCard("$n", name, amount, msg, test)
        val long = c(2, "Nama yang sangat panjang sekali 🎮 tak muat", "RM1,250", "Assalamualaikum abang, saya dari Kelantan, boleh tak kalau lepas ni saya nak main satu game dengan abang sebab dah lama tunggu giliran saya ni 😭🙏 semoga abang terus maju"); val short = c(1, "Ali", "RM600", "Terbaik bang, main elok-elok!")
        @Composable fun draw(c: DonationCard, look: DonationLook, wide: Boolean, size: PopupSize = PopupSize.MEDIUM, screen: Float) = Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF5A6B52), Color(0xFFE8E4D8), Color(0xFF24303F)))), androidx.compose.ui.Alignment.TopCenter) { DonationOverlay(c, look, 80, size, wide, {}, Modifier.padding(top = 20.dp).width((DonationGeometry.width(screen, wide, size) / size.scale).dp)) }
        shot("overlay-360", 360, 420, 2f) { draw(short, DonationLook(), false, screen = 360f) }; shot("overlay-long-320", 320, 460, 2f, 1.3f) { draw(long, DonationLook(), false, screen = 320f) }; shot("overlay-sideways", 740, 240, 2f) { draw(short, DonationLook(), true, screen = 740f) }; shot("overlay-sideways-long", 740, 240, 2f) { draw(long, DonationLook(color = DonationColor.BLUE), true, screen = 740f) }
        shot("overlay-words", 360, 420, 2f) { draw(c(3, "Farah ✨", "RM5", "", true), DonationLook(picture = DonationPicture.WORDS), false, screen = 360f) }; shot("overlay-large", 412, 520, 2f) { draw(short, DonationLook(), false, size = PopupSize.LARGE, screen = 412f) }
        // The GIF really moves, and the words are in both colours: yellow and white with a dark edge.
        suspend fun picture(n: Int): java.awt.image.BufferedImage { shot("overlay-frame-$n", 360, 420, 1f) { draw(short, DonationLook(), false, screen = 360f) }; return javax.imageio.ImageIO.read(File(out, "overlay-frame-$n.png")) }
        val a = picture(1)
        fun near(rgb: Int): Int = (0 until a.width).sumOf { x -> (0 until a.height).count { y -> val p = a.getRGB(x, y); (0..2).all { k -> Math.abs((p shr 8 * k and 255) - (rgb shr 8 * k and 255)) < 14 } } }
        assertTrue(near(0xFFE23D) > 150, "yellow: ${near(0xFFE23D)}"); assertTrue(near(0x0A1220) > 300, "edge: ${near(0x0A1220)}") }
    @Test fun `Show again waits until the donation is off the screen`() = desk { app.saveSettings { it.copy(alertsOnThisDevice = true) }; app.connect("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }; app.connectSociabuzz("https://relay.example.workers.dev", "streamer.demo"); val now = System.currentTimeMillis() + 1_000
        app.production.store.addDonation(Donation("t1", now, "Ali", "Terbaik bang", 1_000, "MYR", 0, "")); app.production.store.addDonation(Donation("v1", now + 1, "Siti", "tengok ni", 2_000, "MYR", 0, """[{"kind":"video","url":"https://youtu.be/dQw4w9WgXcQ"}]""")); app.production.store.addDonation(Donation("a1", now + 2, "Raj", "", 500, "MYR", 0, """[{"kind":"voice","url":"https://cdn.example/a.mp3"}]"""))
        app.donations.first { it.live.size == 3 }; shot("kinds-360", 360, 640); app.showDonation(app.donations.value.live.first { it.key == "t1" }); assertEquals("t1", app.donationBusy.first { it != null }); shot("kinds-busy-360", 360, 640); shot("kinds-busy-pc", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Sociabuzz) }; app.stopDonation(); app.donationBusy.first { it == null } }
}
