package app.liverelay.desktop

import app.liverelay.core.model.Badges
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.players.*
import app.liverelay.core.sim.*
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.math.max
import kotlin.math.min
import kotlin.test.*

/** The look since 1.17: ice behind the pages, glass on it, clear glass above a game. */
class GlassTest {
    private val dir = Files.createTempDirectory("lr-glass").toFile(); private val out = File(System.getProperty("renders") + "-glass").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val app = AppCore(object : Platform by DesktopPlatform(dir, {}) { override suspend fun play(job: SoundJob) {} }, scope)
    @AfterTest fun end() = scope.cancel()
    private suspend fun shot(name: String?, w: Int, h: Int, d: Float, frames: Int = 6, ice: Boolean = true, lens: Boolean = true, content: @Composable () -> Unit): Bitmap { val real = DesktopHost({ null }, dir); val host = object : UiHost by real { override val isPhone = w < 800; override fun lens(program: String) = if (lens) real.lens(program) else null }
        val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d), coroutineContext = currentCoroutineContext().minusKey(Job)) { LrTheme(app, host, ice) { content() } }
        try { var t = 0L; repeat(frames) { scene.render(t); t += 100_000_000; delay(40) }; val b = scene.render(t).encodeToData()!!.bytes; if (name != null) File(out, "$name.png").writeBytes(b); return Bitmap.makeFromImage(Image.makeFromEncoded(b)) } finally { scene.close() } }
    private fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return max(x, y) / min(x, y) }

    @Test fun `words can be read everywhere on the ice and on the glass, by day and by night`() = runBlocking<Unit> {
        for (look in listOf(Look.LIGHT, Look.DARK)) { app.saveSettings { it.copy(look = look) }; app.settings.first { it.look == look }
            for ((w, h) in listOf(411 to 890, 890 to 411, 1280 to 760)) for (lens in listOf(true, false)) for (card in listOf(false, true)) { val b = shot("$look-$w-${if (lens) "bent" else "painted"}-${if (card) "card" else "ice"}".takeIf { w != 890 }, w, h, 1f, 1, lens = lens) { if (card) Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(16.dp)) { repeat(3) { Panel(Modifier.weight(1f)) {} } } else Box(Modifier.fillMaxSize()) }
                assertNull(DesktopHost.problem)
                for ((what, ink) in listOf("text" to C.text, "muted" to C.muted, "link" to C.link, "warn" to C.warn, "error" to C.error, "info" to C.info)) { var worst = 99f; for (y in 30 until h - 30 step 7) for (x in 30 until w - 30 step 7) if (!card || (y - 16) % ((h - 64) / 3 + 16) in 14..(h - 64) / 3 - 14) worst = min(worst, contrast(ink, Color(b.getColor(x, y))))
                    assertTrue(worst >= 4.5f, "$what in $look at $w x $h lens=$lens card=$card: $worst") } } }
        println("GLASS contrast checked")
    }

    /** Something as bright and as busy as a game, or as dark. */
    @Composable private fun Game(dark: Boolean, content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize()) { Canvas(Modifier.fillMaxSize()) { val r = java.util.Random(5); drawRect(Brush.verticalGradient(if (dark) listOf(Color(0xFF101C2B), Color(0xFF16323A)) else listOf(Color(0xFFF4F8FF), Color(0xFFE9DDAE), Color(0xFF9CC46B))))
            val all = if (dark) listOf(0xFF1D3A3F, 0xFF33475C, 0xFF1B5A86, 0xFF28705A) else listOf(0xFFFFFFFF, 0xFFF0E2BD, 0xFF63BFE0, 0xFF7DB955, 0xFFFFD23F, 0xFFE85D4A); repeat(150) { drawOval(Color(all[r.nextInt(all.size)]), Offset(r.nextFloat() * size.width, r.nextFloat() * size.height), Size(20 + r.nextFloat() * 90, 16 + r.nextFloat() * 60)) } }
        content() }

    @Test fun `pop-ups and comments above a bright game and a dark one`() = runBlocking<Unit> {
        fun icon(id: String?) = id?.let { "https://p16-webcast.tiktokcdn.com/img/${if ("webcast-" in it) it else "maliva/webcast-va/$it"}~tplv-obj.webp" }
        fun gift(id: String, who: String, g: SimGift, n: Long, k: AlertKind = AlertKind.GIFT, scene: Boolean = true) = AlertCard(id, k, who, null, listOf(GiftLine("${g.id}", g.name, icon(g.icon), n, g.coins)), scene = if (scene) GiftScene(id.hashCode().toLong(), "${g.id}", icon(g.icon), g.coins, g.name, g.streakable) else null)
        val one = listOf(gift("1", "Aisyah", SimFactory.ROSE, 3), gift("2", "Danial 🎮 nama yang panjang sekali", SimFactory.GALAXY, 1, AlertKind.BIG_GIFT), AlertCard("3", AlertKind.FOLLOW, "Farah ✨", null, others = 12), AlertCard("4", AlertKind.SUPER_FAN, "Mei Ling", null), AlertCard("5", AlertKind.SUBSCRIBE, "Raj", null, simulated = true))
        val two = listOf(AlertCard("7", AlertKind.GUEST, "Haji Bakar", null), AlertCard("8", AlertKind.SUPER_HERE, "Farah ✨", null, level = 34), AlertCard("9", AlertKind.MOD_HERE, "Mira", null, level = 12), AlertCard("10", AlertKind.FAN_HERE, "Danish", null, level = 11, reached = true),
            AlertCard("c5", AlertKind.COMBO, "Ali", null, listOf(GiftLine("5655", "Rose", null, 12, 1)), count = 12, until = 0, lasts = 20_000), AlertCard("c9", AlertKind.COMBO, "Siti", null, listOf(GiftLine("5655", "Rose", null, 77, 1)), count = 77, until = 0, lasts = 20_000))
        val three = listOf(AlertCard("15", AlertKind.GOAL, "", null, show = GoalShow(9_200, 10_000, 20_000, 10_000)),
            AlertCard("p", AlertKind.PLAYER, "", null, queue = PlayerQueue(listOf(Waiting("1", "Akim"), Waiting("2", "Mira", true), Waiting("3", "Raj")))), AlertCard("t", AlertKind.TOP, "Ali", null, show = Duel(1, Place("1", "Ali", 1_240), Place("2", "Nama yang panjang", 990), 700, needs = 251)))
        val pages = listOf(one, two, three)
        for (dark in listOf(false, true)) for (wide in listOf(false, true)) { val n = "${if (wide) "sideways" else "upright"}-${if (dark) "dark" else "bright"}"
            shot("popups-$n", if (wide) 780 else 790, if (wide) 390 else 640, 1.5f, 32, false) { Game(dark) { Row(Modifier.graphicsLayer { alpha = 0.8f }.padding(8.dp), Arrangement.spacedBy(if (wide) 10.dp else 12.dp)) { pages.forEach { l -> PopupStack(l, PopupSize.MEDIUM, wide, false, Modifier.width(250.dp), still = if (l === three) 0.97f else null) } } } }
            val said = listOf("Akim" to "gg bang, mantap", "Farah ✨" to "lepas ni siapa main? aku nak join sekali boleh tak bang", "小雨" to "savage tadi lawa 🔥", "Mira" to "push tower dulu").mapIndexed { i, (a, b) -> ChatLine("$i", a, null, b, moderator = i == 3, special = i == 1 && dark, vip = i == 1 || i == 2, badges = Badges(subscriber = i == 3, superFan = i == 1 && !dark, fanLevel = if (i == 2) 12 else null)) }; val v = ChatView(said, likes = 7_914, viewers = 31)
            shot("giftchat-$n", if (wide) 780 else 390, if (wide) 360 else 700, 2f, 12, false) {
                Game(dark) {
                    val lines = listOf(said.first().copy(text = "Bang ni ID saya 123456", repetitions = 4),
                        said[1].copy(text = "GG", repetitions = 3), said[2]) + said.last().copy(text = "", gift = ChatGift("gift", "Rose", null, 12, 12, true))
                    val screen = v.copy(lines = lines)
                    AnnouncementBubble(Announcement("Next match · 9 PM", colour = 1), Modifier.padding(20.dp))
                    Box(Modifier.padding(start = 10.dp, top = 100.dp)) {
                        ChatLines(screen, ChatConfig(), wide, Modifier.offset(y = 37.dp), still = true)
                        ChatBar(screen, ChatConfig(), wide)
                    }
                }
            }
            shot("chat-$n", if (wide) 780 else 390, if (wide) 360 else 700, 2f, 12, false) { Game(dark) { val c = ChatConfig(); Box(Modifier.padding(start = 10.dp, top = 120.dp)) { ChatLines(v, c, wide, Modifier.offset(y = 37.dp).graphicsLayer { alpha = 0.8f }); ChatBar(v, c, wide) }; if (wide) Box(Modifier.padding(start = 380.dp, top = 40.dp)) { ChatBar(v.copy(folded = true, fresh = 3), c, true) }
                } } }
        println("GLASS RENDERS " + out.list()!!.size)
    }
}
