package app.liverelay.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.sim.*
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** The short films of the pop-ups, moment by moment: pictures to look at, and that they are over when they should be. */
class FilmTest {
    private val out = File(System.getProperty("renders") + "-films").apply { mkdirs() }; private val dir = Files.createTempDirectory("lr-films").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); private val app = AppCore(object : Platform by DesktopPlatform(dir, {}) { override suspend fun play(job: SoundJob) {} }, scope)
    @AfterTest fun end() = scope.cancel()
    private val game = Brush.verticalGradient(listOf(Color(0xFFDDE8C8), Color(0xFF7DA657), Color(0xFF2B5560)))
    private fun place(id: String, name: String, n: Long) = Place(id, name, n)
    private fun card(s: Show, test: Boolean = false) = AlertCard(s.slot, s.kind, s.who?.name.orEmpty(), null, show = s, simulated = test)
    /** One film as a sheet: a small picture for each moment. */
    private suspend fun sheet(name: String, c: AlertCard, moments: List<Float>, high: Int, cols: Int = 4, wide: Boolean = false, up: Boolean = false, warm: Int = 3) { val w = if (wide) 247 else 330; val cell = w + 100; val rows = (moments.size + cols - 1) / cols
        val scene = ImageComposeScene(cell * cols, high * rows, Density(1f)) { LrTheme(app, DesktopHost({ null }, dir)) { Column { moments.chunked(cols).forEach { r -> Row { r.forEach { t -> Box(Modifier.size(cell.dp, high.dp).clipToBounds().background(game).padding(horizontal = 50.dp, vertical = 8.dp)) {
            PopupStack(listOf(c), PopupSize.MEDIUM, wide, up, Modifier.width(w.dp).align(if (up) Alignment.BottomCenter else Alignment.TopCenter), true, t) } } } } } } }
        try { var t = 0L; repeat(warm) { scene.render(t); t += 100_000_000; delay(60) }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 20_000, "$name looks empty") } finally { scene.close() } }
    private fun steps(n: Int) = List(n) { (it + 0.5f) / n }

    @Test fun `the race of the tappers`() = runBlocking<Unit> {
        sheet("lead-battle", card(Lead(place("1", "Farah", 2_916), place("2", "Danish", 2_900), 2_540, needs = 17, id = 1)), steps(16), 210)
        sheet("lead-first", card(Lead(place("3", "Mira", 503), null, 380, true, id = 2), true), steps(12), 210)
        sheet("lead-long", card(Lead(place("1", "Nama yang sangat panjang sekali 🎮", 112_916), place("2", "ياسمين", 112_900), 90_000, needs = 1, id = 3)), steps(8), 160, wide = true)
    }
    @Test fun `another five hundred taps`() = runBlocking<Unit> { coroutineScope {
        for (n in 1L..12) sheet("step-${n * 500}", card(Step(place("1", if (n % 3 == 0L) "Nama yang sangat panjang sekali" else "Danish", n * 500), n * 500, n)), steps(8), if (n % 10 == 0L) 215 else 200)
        for (n in listOf(10_000L, 15_000, 20_000, 20_500)) sheet("step-$n", card(Step(place("1", "Siti", n), n, n)), steps(12), 215) } }
    /** Draws each of these films at 240 moments, without colouring any dots. One that never comes to its end would hold up the whole app: here it holds up a thread of its own, and the test says which one it was. */
    private fun everyMoment(cards: List<Pair<String, Show>>) { var at = "nothing"; var wrong: Throwable? = null
        val work = Thread { runCatching { var pen: Easel? = null; val scene = ImageComposeScene(330, 240, Density(1f)) { LrTheme(app, DesktopHost({ null }, dir)) { pen = rememberEasel() } }
            try { scene.render(0); val scope = androidx.compose.ui.graphics.drawscope.CanvasDrawScope(); val easel = pen!!
                for ((name, s) in cards) { val film = film(s)!!; for (m in 0..240) { at = "$name at ${m * 100 / 240}%"; val note = org.jetbrains.skia.PictureRecorder()
                    scope.draw(Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, note.beginRecording(org.jetbrains.skia.Rect.makeWH(330f, 240f)).asComposeCanvas(), androidx.compose.ui.geometry.Size(330f, 240f)) { units(easel) { film.draw(this, film.len * m / 240) } }; note.finishRecordingAsPicture().close(); note.close() } } } finally { scene.close() } }.onFailure { wrong = it } }.apply { isDaemon = true; start() }
        var last = ""; while (work.isAlive) { last = at; work.join(8_000); assertFalse(work.isAlive && at == last, "hangs: $last") }; wrong?.let { throw AssertionError(at, it) } }
    @Test fun `every film can be drawn at every moment`() { val who = place("1", "Danish", 500); val faces = listOf(place("1", "Farah", 3_761), place("2", "Danish", 3_540), place("3", "Mira", 2_208))
        // Every step up to 30,000 taps: the scenes return in a circle, and from 5,000 taps on they have a richer form.
        everyMoment((1L..60).map { "${it * 500} taps" to Step(who, it * 500, it) } + (1L..6).map { "goal ${it}0,000" to GoalShow(it * 10_000 + 12, it * 10_000, (it + 1) * 10_000, 10_000, faces, 27, it) } +
            ("goal near" to GoalShow(9_120, 10_000, 20_000, 10_000, faces, 27, 9)) + (1L..12).map { "race $it" to Lead(faces[0], if (it % 3 == 0L) null else faces[1], 2_540, needs = it * 5, id = it) }) }
    @Test fun `a picture that comes late is drawn where nothing moves`() { val gift = mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null); val scene = ImageComposeScene(330, 240, Density(1f)) { LrTheme(app, DesktopHost({ null }, dir)) { val pen = rememberEasel(gift = gift.value); androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { units(pen) { pic(this, 380f, 100f, 80f) } } } }
        val picture = { t: Long -> scene.render(t).encodeToData()!!.bytes }; try { val before = picture(0); assertContentEquals(before, picture(16_000_000)); val red = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(8, 8); erase(0xFFFF0000.toInt()) }
            gift.value = red.asComposeImageBitmap(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); assertFalse(before.contentEquals(picture(32_000_000)), "the picture is missing") } finally { scene.close() } }
    @Test fun `the like goal`() = runBlocking<Unit> { val faces = listOf(place("1", "Farah", 3_761), place("2", "Danish", 3_540), place("3", "Mira", 2_208))
        sheet("goal-near", card(GoalShow(9_120, 10_000, 20_000, 10_000, faces, 27, 1)), steps(8), 130); sheet("goal-close", card(GoalShow(9_992, 10_000, 20_000, 10_000, faces, 27, 1), true), steps(4), 130)
        for (g in listOf(10_000L, 20_000, 30_000, 40_000, 50_000)) sheet("goal-$g", card(GoalShow(g + 12, g, g + 10_000, 10_000, if (g == 20_000L) faces.take(1) else faces, if (g == 20_000L) 0 else 27, g)), steps(12), 205)
    }
    @Test fun `a film ends by itself and makes room for the others`() = runBlocking<Unit> { withTimeout(30_000) { app.start(); app.inFront.value = true; val scene = ImageComposeScene(500, 400, Density(1f)) { LrTheme(app, DesktopHost({ null }, dir)) { Box(Modifier.fillMaxSize().background(game)) { InAppPopups() } } }
        try { app.previewAlert(AlertKind.TAPPER); val c = app.popups.first { it.isNotEmpty() }.single(); assertEquals(AlertKind.TAPPER, c.kind); val since = System.nanoTime(); while (app.popups.value.any { it.show != null }) { scene.render(System.nanoTime() - since); delay(10) }; val ms = (System.nanoTime() - since) / 1_000_000; assertTrue(ms in c.show!!.length - 1_500..c.show!!.length + 1_500, "$ms ms for ${c.show!!.length}") } finally { scene.close() } } }
    @Test fun `gifts and combos`() = runBlocking<Unit> { fun icon(id: String?) = id?.let { "https://p16-webcast.tiktokcdn.com/img/${if ("webcast-" in it) it else "maliva/webcast-va/$it"}~tplv-obj.webp" }
        val own = listOf(Triple("5655", "Rose", SimFactory.ROSE.icon), Triple("8913", "Rosa", SimFactory.ROSA.icon), Triple("13651", "Popular Vote", SimFactory.VOTE.icon), Triple("1499230", "Happy Twinkle", SimFactory.TWINKLE.icon))
        for ((id, name, pic) in own) sheet("gift-${name.replace(' ', '-').lowercase()}", AlertCard(id, AlertKind.GIFT, "Aisyah", null, listOf(GiftLine(id, name, icon(pic), 1, 1)), scene = GiftScene(id.hashCode().toLong(), id, icon(pic), 1, name, true)), steps(8), 215, warm = 25)
        for (n in listOf(5L, 12, 24, 77)) for (up in listOf(false, true)) sheet("combo-$n${if (up) "-up" else ""}", AlertCard("c$n", AlertKind.COMBO, if (n == 24L) "Nama yang sangat panjang" else "Ali", null, listOf(GiftLine("5655", "Rose", icon(SimFactory.ROSE.icon), n, 1)), count = n, until = 0, lasts = 20_000), listOf(0.9f, 0.5f), 200, 2, up = up, warm = 25)
        for ((i, g) in listOf(SimFactory.ROSA, SimFactory.VOTE, SimFactory.TWINKLE).withIndex()) for (n in listOf(5L, 24)) sheet("combo-own-$i-$n", AlertCard("d$n", AlertKind.COMBO, "Siti", null, listOf(GiftLine("${g.id}", g.name, icon(g.icon), n, g.coins)), count = n, until = 0, lasts = 20_000), listOf(0.9f, 0.5f), 200, 2, warm = 25)
        sheet("combo-other", AlertCard("cx", AlertKind.COMBO, "Siti", null, listOf(GiftLine("1", "Doughnut", icon(SimFactory.DONUT.icon), 60, 30), GiftLine("5655", "Rose", icon(SimFactory.ROSE.icon), 7, 1)), count = 12_457, until = 0, lasts = 20_000, simulated = true), listOf(0.9f, 0.5f), 200, 2, warm = 25)
    }
}
