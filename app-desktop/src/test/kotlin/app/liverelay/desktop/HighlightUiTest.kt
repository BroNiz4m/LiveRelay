package app.liverelay.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.highlight.CommentCard
import app.liverelay.core.monitor.*
import app.liverelay.core.players.PlayerQueue
import app.liverelay.core.players.Waiting
import app.liverelay.core.sim.SimConnector
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.sim.SimGift
import app.liverelay.core.update.*
import app.liverelay.core.model.ControlAction
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** The comment in the middle of the screen, its button, and the update page during a LIVE: pictures and real presses. */
class HighlightUiTest {
    private val out = File(System.getProperty("renders") + "-highlight").apply { mkdirs() }
    private class Desk(val app: AppCore, val live: SimConnector, val dir: File, val installs: List<String>, val out: File) {
        fun open(w: Int, h: Int, phone: Boolean = true, d: Float = 1.5f, font: Float = 1f, content: @Composable () -> Unit) = Screen(this, w, d, ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, object : UiHost by DesktopHost({ null }, dir) { override val isPhone = phone; override fun copy(text: String) {}; /* painted: quicker without a graphics chip */ override fun lens(program: String): Lens? = null }) { content() } })
    }
    private class Screen(val desk: Desk, val w: Int, val d: Float, val scene: ImageComposeScene) {
        private var t = 0L
        suspend fun run(ms: Int) { repeat(ms / 25) { scene.render(t); t += 25_000_000; delay(25) } }
        private fun at(x: Float, y: Float) = Offset((if (x < 0) w + x else x) * d, y * d)
        suspend fun tap(x: Float, y: Float) { val p = at(x, y); scene.sendPointerEvent(PointerEventType.Move, p); scene.sendPointerEvent(PointerEventType.Press, p, button = PointerButton.Primary); run(50); scene.sendPointerEvent(PointerEventType.Release, p, button = PointerButton.Primary); run(400) }
        suspend fun push(x: Float, y: Float, by: Float, steps: Int = 12, picture: String? = null) { scene.sendPointerEvent(PointerEventType.Move, at(x, y)); scene.sendPointerEvent(PointerEventType.Press, at(x, y), button = PointerButton.Primary); run(25); for (i in 1..steps) { scene.sendPointerEvent(PointerEventType.Move, at(x + by * i / steps, y)); run(25) }; picture?.let { shot(it) }; run(150); scene.sendPointerEvent(PointerEventType.Move, at(x + by, y)); scene.sendPointerEvent(PointerEventType.Release, at(x + by, y), button = PointerButton.Primary); run(400) }
        /** A flick so quick that nothing is drawn between the first touch and the last. */
        suspend fun flick(x: Float, y: Float, by: Float) { scene.sendPointerEvent(PointerEventType.Move, at(x, y), timeMillis = 1_000_000); scene.sendPointerEvent(PointerEventType.Press, at(x, y), timeMillis = 1_000_000, button = PointerButton.Primary); for (i in 1..4) scene.sendPointerEvent(PointerEventType.Move, at(x + by * i / 4, y), timeMillis = 1_000_000L + i * 20); scene.sendPointerEvent(PointerEventType.Release, at(x + by, y), timeMillis = 1_000_085, button = PointerButton.Primary); run(500) }
        fun shot(name: String) = File(desk.out, "$name.png").writeBytes(scene.render(t).encodeToData()!!.bytes)
        /** How many dark points there are in a part of the picture: letters. */
        fun ink(x: IntRange, y: IntRange): Int { val p = scene.render(t).let { i -> org.jetbrains.skia.Bitmap.makeFromImage(i) }; return y.sumOf { b -> x.count { a -> val c = p.getColor(a, b); (c shr 16 and 255) + (c shr 8 and 255) + (c and 255) < 200 } } }
        fun close() = scene.close()
    }
    private fun desk(limit: Long = 60_000, phoneMode: Boolean = false, block: suspend Desk.() -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("lr-highlight").toFile(); val live = SimConnector(0.0, seed = 5); val installs = CopyOnWriteArrayList<String>(); val real = DesktopPlatform(dir) {}
        val p = object : Platform by real { override val isHost = !phoneMode; override val connector: (() -> String?) -> LiveConnector = { live }; override suspend fun play(job: SoundJob) {}; override suspend fun install(file: File, m: Manifest): String? { installs += m.version; return null }; override fun asset(m: Manifest) = m.android; override val plainHttpUpdates = true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope).also { it.start() }
        try { withTimeout(limit) { Desk(app, live, dir, installs, out).block() } } finally { scope.cancel() }
    }
    private suspend fun Desk.record() { app.connect("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }
        live.make { listOf(chat(users[31], "nak join boleh"), chat(users[30], "bang kalau mvp dapat main lagi kan bang"), chat(users[32], "Assalamualaikum abang, saya dari Kelantan, boleh tak kalau lepas ni saya nak main satu game dengan abang sebab dah lama tunggu giliran saya ni 😭🙏"), chat(users[7], "@${users[30].nickname} !show piano")) }
        app.snapshot.first { s -> s.activity.any { it.event.user?.nickname == "x" } || s.activity.count { it.event.type == "CHAT" } >= 4 } }

    @Test fun `a comment stands at the left for its time, and a finger goes through it`() = desk { app.inFront.value = true; var taps = 0
        val s = open(360, 640) { Box(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).clickable { taps++ }) { InAppPopups() } }; fun up() = app.comments.card.value?.id
        try { app.comments.seconds = 8; app.comments.show(CommentCard("1", "razlan putra jaya", null, "bang kalau mvp dapat main lagi kan bang")); val since = System.nanoTime(); s.run(700); s.shot("comment-360"); s.tap(120f, 420f); assertEquals(1, taps, "the game gets the touch"); assertEquals("1", up()); app.comments.card.first { it == null }; val stayed = (System.nanoTime() - since) / 1_000_000; assertTrue(stayed in 7_500..9_000, "$stayed ms"); s.run(200); s.shot("comment-gone") } finally { s.close() } }
    @Test fun `the others make room for a comment, whatever its length`() = desk { val long = "Assalamualaikum abang, saya dari Kelantan, boleh tak kalau lepas ni saya nak main satu game dengan abang sebab dah lama tunggu giliran saya ni 😭🙏"
        val said = listOf("Akim" to "gg bang, mantap", "Farah ✨" to "lepas ni siapa main? aku nak join", "小雨" to "savage tadi lawa", "Mira" to "push tower dulu").mapIndexed { i, (a, b) -> ChatLine("$i", a, null, b, moderator = i == 3) }; val v = ChatView(said, likes = 7_914, viewers = 31)
        val all = listOf(null, CommentCard("1", "K I R A✓", null, "ok", true), CommentCard("2", "Akim", null, "Bang lepas ni main hero apa? Aku nak tengok Ling pulak"), CommentCard("3", "𝕾𝖎𝖗 Nama yang memang panjang sekali", null, long))
        for ((name, w, h) in listOf(Triple("all-upright", 640, 520), Triple("all-sideways", 580, 420))) { val wide = name.endsWith("sideways"); val s = open(w, h, d = 2f, font = if (wide) 1f else 1.15f) { Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF1E9C4), Color(0xFF7DA657), Color(0xFF24303F))))) { all.forEachIndexed { i, c -> for (on in listOf(true, false)) if (on || i == 2) Box(Modifier.padding(start = (if (i % 2 == 0) 4 else w / 2).dp, top = (if (!on) h * 5 / 8 else i / 2 * h / 3).dp)) { ChatLines(v.takeIf { on }, ChatConfig(), wide, Modifier.offset(y = 37.dp), c); if (on) ChatBar(v, ChatConfig(), wide) } } } }; try { s.run(1_400); s.shot(name) } finally { s.close() } } }
    @Test fun `the Highlight button gives a code`() = desk { record()
        val pc = open(1280, 720, phone = false, d = 1f) { DesktopUi(start = Tab.Activity) }; try { pc.run(900); pc.shot("activity-pc") } finally { pc.close() }; val home = open(1280, 720, phone = false, d = 1f) { DesktopUi() }; try { home.run(900); home.shot("dashboard-pc") } finally { home.close() }
        val s = open(360, 760) { ActivityScreen() }; try { s.run(900); s.shot("activity-360"); val e = app.snapshot.first { it.activity.isNotEmpty() }.activity.first { it.event.text?.startsWith("bang kalau") == true }.event; app.highlighting.value = AppCore.ByCode(e); s.run(700); s.shot("sheet-360") } finally { s.close() }
        val big = open(320, 760, font = 1.3f) { ActivityScreen() }; try { big.run(900); big.shot("sheet-320-large-text"); app.highlighting.value = app.highlighting.value!!.copy(note = "Redmi Note 13 is not connected, so the comment has to go through the chat."); big.run(500); big.shot("sheet-note-320") } finally { big.close() } }
    @Test fun `a highlighted comment keeps its button`() = desk { record(); app.saveSettings { it.copy(alertsOnThisDevice = true) }
        live.make { listOf(chat(users[7], "@${users[30].nickname} !show")) }; val marked = app.highlighted.first { it?.comment != null }!!.comment!!
        for (phone in listOf(true, false)) { val s = if (phone) open(360, 760) { ActivityScreen() } else open(1280, 720, phone = false, d = 1f) { DesktopUi(start = Tab.Activity) }; try { s.run(900); s.shot(if (phone) "again-360" else "again-pc"); if (phone) s.tap(-51f, 405f) else s.tap(1_188f, 401f); assertEquals(marked.key, app.highlighting.first { it != null }!!.comment.key); app.highlighting.value = null } finally { s.close() } } }
    @Test fun `the card Moderators on phone and PC`() = desk { record(); live.make { listOf(chat(users[7], "Jom semua, lepas ni giliran Akim"), chat(users[7], "", stickers = listOf(1, 2, 3)), chat(users[31], "", stickers = listOf(4)), chat(users[7], "Jangan lupa follow abang, share LIVE ni dan tekan tekan skrin sampai penuh ya kawan-kawan semua")) }; val said = app.moderators.first { it.size == 3 }
        for ((n, w) in listOf("mods-pc" to 1280, "mods-1024" to 1024, "mods-900" to 900)) { val s = open(w, 720, phone = false, d = 1f) { DesktopUi() }; try { s.run(900); s.shot(n); if (w == 1024) { s.tap(414f, 348f); s.run(300); s.shot("mods-1024-tab") } } finally { s.close() } }
        app.highlight(said[2].event).join(); app.highlighting.value = null; val s = open(360, 1000) { DashboardScreen({}, {}, {}, {}, {}) }; try { s.run(900); s.shot("mods-360") } finally { s.close() }; val l = open(360, 760) { ActivityScreen(true) }; try { l.run(900); l.shot("mods-all-360") } finally { l.close() } }
    @Test fun `after the LIVE and before pairing`() = desk { record(); live.make { listOf(control(ControlAction.ENDED)) }; app.endedLive.first { it != null }
        for ((n, w, c) in listOf<Triple<String, Int, @Composable () -> Unit>>(Triple("ended-360", 360) { Column { EndedBar {}; DashboardScreen({}, {}, {}, {}, {}) } }, Triple("pair-phone", 361) { RecoveryScreen() })) { val s = open(w, 700, content = c); try { s.run(700); if (w == 361) s.tap(129f, 275f); s.run(300); s.shot(n) } finally { s.close() } }
        val e = open(1280, 720, phone = false, d = 1f) { DesktopUi() }; try { e.run(900); e.shot("ended-pc") } finally { e.close() }; val r = open(1280, 720, phone = false, d = 1f) { DesktopUi(start = Tab.Recovery) }; try { r.run(700); r.shot("pairing-pc"); r.tap(362f, 468f); r.run(400); r.shot("pair-pc"); assertTrue(app.peers.offerActive) } finally { r.close() } }
    @Test fun `a LIVE that is not recorded any more`() = desk { record(); app.disconnect(); app.monitorState.first { it.phase == Phase.IDLE }
        for ((n, w) in listOf("stopped-360" to 360, "stopped-320" to 320)) { val s = open(w, 760, font = if (w == 320) 1.3f else 1f) { Column { EndedBar {}; DashboardScreen({}, {}, {}, {}, {}) } }; try { app.missedLive.first { it != null }; s.run(700); s.shot(n) } finally { s.close() } }
        val e = open(1280, 720, phone = false, d = 1f) { DesktopUi() }; try { app.missedLive.first { it != null }; e.run(900); e.shot("stopped-pc") } finally { e.close() }
        app.production.store.settle("streamer.demo", null); app.endedLive.first { it != null }; val p = open(360, 760) { Column { EndedBar {}; DashboardScreen({}, {}, {}, {}, {}) } }; try { p.run(900); p.shot("stopped-over-360") } finally { p.close() }
        val l = open(360, 500) { SessionsScreen {} }; try { l.run(700); l.shot("stopped-sessions-360") } finally { l.close() } }
    @Test fun `overlay controls keep history and folding separate`() = desk {
        val view = ChatView((1..18).map { ChatLine("$it", "Player $it", null, "Message $it", vip = it == 1) },
            folded = true, fresh = 125, likes = 999999, viewers = 19234)
        val open = androidx.compose.runtime.mutableStateOf(false)
        var folds = 0
        val bar = open(335, 375, d = 1f) {
            Box(Modifier.fillMaxSize()) {
                ChatBar(view, ChatConfig(), true, { folds++ }, panel = if (open.value) 264f else 0f,
                    toggle = { open.value = !open.value })
            }
        }
        try {
            bar.run(250)
            bar.shot("full-bar")
            bar.tap(29f, 18f)
            assertTrue(open.value)
            assertEquals(0, folds)
            bar.shot("full-chat")
            bar.tap(26f, 18f)
            assertFalse(open.value)
            bar.tap(108f, 18f)
            assertEquals(1, folds)
            assertTrue(ChatGeometry.depth(360f, 190f, 1f) < 0)
        } finally { bar.close() }
        val rows = androidx.compose.runtime.mutableStateOf(view.lines)
        val state = androidx.compose.foundation.lazy.LazyListState()
        val page = open(280, 200, d = 1f) { HistoryRows(rows.value, 195f, state) }
        try {
            page.run(150)
            state.scrollToItem(17)
            page.run(150)
            // New rows enter at reverse index 0. The same comment stays at the same pixel.
            fun anchor() = state.layoutInfo.visibleItemsInfo.first().let { it.key to it.offset }
            val before = anchor()
            rows.value += (19..100).map { ChatLine("$it", "Name", null, "New message $it") }
            page.run(200)
            assertEquals(before, anchor())
            assertTrue(state.firstVisibleItemIndex >= 82, "New rows must remain below the reader")
            page.shot("full-chat-unread")
            page.tap(140f, 172f)
            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals("100", state.layoutInfo.visibleItemsInfo.first().key)
        } finally { page.close() }
    }

    @Test fun pagedChatKeepsReaderAndJumpsToLive() = desk(phoneMode = true) {
        app.setChat(true)
        record()
        live.make { (1..750).map { chat(users[1], "history $it") } }
        app.chat.first { it?.lines?.lastOrNull()?.text == "history 750" }
        val reader = ChatReader()
        val state = androidx.compose.foundation.lazy.LazyListState()
        val feed = app.history(reader)
        val current = androidx.compose.runtime.mutableStateOf(ChatPage(emptyList()))
        val surface = open(280, 200, d = 1f) {
            val page = feed.collectAsState(initial = ChatPage(emptyList())).value
            androidx.compose.runtime.SideEffect { current.value = page }
            HistoryRows(page.rows, 195f, state, reader, page)
        }
        try {
            suspend fun until(ready: () -> Boolean) = withTimeout(10_000) {
                while (!ready()) surface.run(75)
                surface.run(100)
            }
            until { current.value.rows.lastOrNull()?.text == "history 750" }
            repeat(6) {
                val oldest = current.value.rows.first().id
                val index = current.value.rows.size - 10
                state.scrollToItem(index)
                // Padding may expose a sliver of the previous item. Track the requested row itself.
                val anchor = current.value.rows.asReversed()[index].id
                fun anchorOffset() = state.layoutInfo.visibleItemsInfo.single { it.key == anchor }.offset
                val before = anchorOffset()
                println("page $it requested index $index, first laid out " +
                    state.layoutInfo.visibleItemsInfo.first().index + ", offset $before")
                until { current.value.rows.first().id != oldest }
                assertEquals(before, anchorOffset(), "same comment at the same pixel after paging")
            }
            assertNotNull(current.value.after)
            val anchor = state.layoutInfo.visibleItemsInfo.first().key
            live.make { (751..775).map { chat(users[1], "history $it") } }
            until { current.value.arrivals >= 25 }
            assertEquals(anchor, state.layoutInfo.visibleItemsInfo.first().key)
            surface.tap(140f, 172f)
            until { current.value.rows.lastOrNull()?.text == "history 775" }
            assertEquals(current.value.rows.last().id, state.layoutInfo.visibleItemsInfo.first().key)
            assertNull(current.value.after)
        } finally { surface.close() }
    }

    @Test fun `overlay layout reports overlap and renders both orientations`() = desk {
        val targets = Layer.entries.associateWith { LayerConfig() } + mapOf(
            Layer.CHAT to LayerConfig(PopupPlace(.02f, .56f), PopupPlace(.03f, .52f)),
            Layer.QUEUE to LayerConfig(PopupPlace(.95f, .27f), PopupPlace(.98f, .14f)),
            Layer.DONATION to LayerConfig(PopupPlace(.5f, .15f), PopupPlace(.5f, .15f), shown = false)
        )
        for (wide in listOf(false, true)) {
            val layout = OverlayLayout(if (wide) 780 else 360, if (wide) 360 else 780,
                targets + (Layer.NOTICE to LayerConfig(PopupPlace(.5f, .8f), PopupPlace(.5f, .7f))), count = 5)
            assertTrue(layout.copy(layers = Layer.entries.associateWith { LayerConfig() }).conflicts().isNotEmpty())
            assertTrue(layout.frame(Layer.CHAT).right <= layout.width)
            val page = open(930, 740, phone = false, d = 1f) {
                Column(Modifier.fillMaxSize().padding(15.dp)) { OverlayEditor(layout, false) {} }
            }
            try { page.run(300); page.shot("overlay-layout-$wide") } finally { page.close() }
        }
        val phone = open(320, 1280, d = 1f) {
            Column(Modifier.fillMaxSize().padding(12.dp)) { OverlayEditor(OverlayLayout(360, 780, targets), false) {} }
        }
        try { phone.run(250); phone.shot("overlay-phone") } finally { phone.close() }
        val q = open(260, 200, d = 1f) {
            Box { LiveQueueCard((1..8).map { Waiting("id$it", "Player $it", it == 1) }, PopupSize.MEDIUM) }
        }
        try { q.run(200); q.shot("overlay-queue") } finally { q.close() }
    }

    @Test fun `announcement bounds account for the measured bubble at each edge`() {
        val b = PreviewBounds(IntSize(780, 360), IntSize(80, 60))
        assertEquals(PopupPlace(.5f, .5f), b.centre(Offset(390f, 180f)))
        assertEquals(PopupPlace(1f, 0f), b.centre(Offset(779f, 1f)))
        assertEquals(700, b.offset(PopupPlace(1f, 1f)).x)
        assertEquals(300, b.offset(PopupPlace(1f, 1f)).y)
        val full = PreviewBounds(IntSize(80, 40), IntSize(80, 60))
        val start = PopupPlace(.2f, .9f)
        assertEquals(start, full.move(start, Offset(300f, -200f)))
    }

    @Test fun `announcement preview accepts tap and drag and keeps positions independent`() = desk {
        val initial = Announcement("W 1\nL 2", colour = 1, smoke = 55, size = PopupSize.LARGE)
        app.announce(initial)
        for (wide in listOf(false, true)) {
            val before = app.announcement.value
            val w = if (wide) 520 else 196
            val h = if (wide) 240 else 426
            val screen = open(w, h, phone = !wide, d = 2f) {
                Box(Modifier.fillMaxSize()) {
                    AnnouncementPreview(app.announcement.collectAsState().value, wide) { at ->
                        app.announce(app.announcement.value.moved(wide, at))
                    }
                }
            }
            try {
                screen.run(400)
                screen.tap(w / 2f, h / 2f)
                val centre = app.announcement.value.place(wide)
                assertTrue(centre.x in .48f.. .52f && centre.y in .48f.. .52f, centre.toString())
                screen.push(w / 2f, h / 2f, w / 2f)
                val after = app.announcement.value
                assertTrue(after.place(wide).x > .9f)
                assertEquals(before.moved(wide, after.place(wide)), after)
                screen.shot(if (wide) "announcement-landscape" else "announcement-portrait")
            } finally { screen.close() }
        }
        val full = open(1100, 1050, phone = false, d = 1f) { SettingsScreen(SetPart.COMMENTS) }
        try {
            full.run(500)
            full.shot("announcement-settings")
            full.tap(852f, 474f)
            full.shot("announcement-second")
            full.tap(631f, 548f)
            assertTrue(app.secondAnnouncement.value.enabled)
            assertEquals(initial.text, app.announcement.value.text)
        } finally { full.close() }
    }

    @Test fun `settings of the comment`() = desk { val s = open(360, 1500) { AlertsScreen(SetPart.COMMENTS) }; try { s.run(600); s.shot("settings-360") } finally { s.close() } }
    @Test fun `a new version on the Dashboard`() = desk { val m = Manifest("9.0.0", notes = "Something new.", android = Asset("https://x/u.msi", "0".repeat(64), 3)); val board: @Composable () -> Unit = { DashboardScreen({}, {}, {}, {}, {}) }
        app.updater.set(UpdateState.Available(m)); app.updateCard.first { it != null }
        for ((name, state) in listOf("new" to UpdateState.Available(m), "loading" to UpdateState.Downloading(m, 43), "ready" to UpdateState.Ready(m, File(dir, "u.msi")), "installing" to UpdateState.Installing(m), "failed" to UpdateState.Failed("Could not reach the update server (UnknownHostException)", m))) { app.updater.set(state); app.updateCard.first { it == state }
            for ((size, w, h) in listOf(Triple("pc", 1000, 520), Triple("360", 360, 640))) { val s = open(w, h, phone = w < 500, d = if (w < 500) 1.5f else 1f, content = board); try { s.run(400); s.shot("card-$name-$size") } finally { s.close() } } }
        app.updater.set(UpdateState.Available(m)); val l = open(320, 640, font = 1.3f, content = board); try { l.run(400); l.shot("card-new-320-large-text") } finally { l.close() } }
    /** Five kinds of news at five moments, upright and sideways, and what happens when more news comes in the middle of it. */
    @Test fun `the player queue moves up`() = desk(100_000) {
        fun w(names: String) = names.split(' ').filter { it.isNotEmpty() }.map { Waiting(it.trimStart('*'), it.trimStart('*'), it.startsWith('*')) }
        fun q(before: String, now: String, vararg done: String, asked: Boolean = false) = PlayerQueue(w(now), w(before), done.toSet(), asked)
        fun card(q: PlayerQueue, id: Int = 0) = AlertCard("queue$id", AlertKind.PLAYER, "", null, queue = q)
        val all = listOf(q("Akim Mira", "Akim Mira Raj"), q("Akim Mira Raj", "Mira Raj", "Akim"), q("Mira Raj", "Mira Raj", asked = true), q("Mira Raj", "*Aina Mira Raj"), q("*Aina Mira Raj Danial Sofea Hakim Jun", "Mira Raj Danial Sofea Hakim Jun", "Aina"), q("", "Seseorang_dengan_nama_yang_panjang"), q("*Farah Raj", "*Farah *Kakak_yang_VIP Raj Mei"))
        for (wide in listOf(false, true)) for (dark in listOf(false, true)) { app.saveSettings { it.copy(look = if (dark) Look.DARK else Look.LIGHT) }; val pw = if (wide) 286 else 330; val high = PopupGeometry.height(AlertKind.PLAYER, wide).toInt() + 12
            val s = open(pw + 20, high * all.size + 12, d = 1.5f) { Column(Modifier.fillMaxSize().background(Color(0xFF2C5A4C)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { all.forEachIndexed { i, c -> PopupStack(listOf(card(c, i)), PopupSize.MEDIUM, wide, false, Modifier.width(pw.dp), true) } } }
            try { var at = 0; for (ms in if (dark) listOf(4_000) else listOf(600, 1_150, 1_450, 1_700, 4_000)) { s.run(ms - at); at = ms; s.shot("queue-${if (wide) "sideways" else "upright"}${if (dark) "-dark" else ""}-$ms") }; assertFalse(s.scene.hasInvalidations(), "it goes on drawing") } finally { s.close() } }
        app.saveSettings { it.copy(look = Look.LIGHT) }
        val now = androidx.compose.runtime.mutableStateOf(q("Akim Mira Raj Siti", "Mira Raj Siti", "Akim")); val s = open(350, 220, d = 1.5f) { Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { PopupStack(listOf(card(now.value)), PopupSize.MEDIUM, false, false, Modifier.width(330.dp), true) } }
        val still = open(350, 220, d = 1.5f) { Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { PopupStack(listOf(card(q("Raj Siti Mei", "Raj Siti Mei").copy(done = setOf("x")))), PopupSize.MEDIUM, false, false, Modifier.width(330.dp), true) } }
        try { s.run(1_450); now.value = q("Mira Raj Siti", "Raj Siti", "Mira"); s.run(200); now.value = q("Raj Siti", "Akim Raj Siti Mei"); s.run(150); now.value = q("Akim Raj Siti Mei", "Raj Siti Mei", "Akim"); s.run(250); s.shot("queue-quick"); s.run(3_000); s.shot("queue-quick-over"); still.run(3_000); still.shot("queue-still")
            val a = org.jetbrains.skia.Bitmap.makeFromImage(s.scene.render(9_000_000_000)); val b = org.jetbrains.skia.Bitmap.makeFromImage(still.scene.render(9_000_000_000)); var differ = 0; for (y in 0 until a.height) for (x in 0 until a.width) if (a.getColor(x, y) != b.getColor(x, y)) differ++; assertTrue(differ < 40, "after a rush everybody stands where they belong: $differ") } finally { s.close(); still.close() }
        val small = open(320, 330, d = 1.5f, font = 1.3f) { Column(Modifier.fillMaxSize().background(Color(0xFF2C5A4C)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { PopupStack(listOf(card(all[3], 1)), PopupSize.LARGE, false, false, Modifier.width((304 / PopupSize.LARGE.scale).dp), true); PopupStack(listOf(card(all[4], 2)), PopupSize.MEDIUM, true, false, Modifier.width(230.dp), true); PopupStack(listOf(card(all[5], 3)), PopupSize.SMALL, true, false, Modifier.width(230.dp), true) } }
        try { small.run(4_000); small.shot("queue-small-large-text") } finally { small.close() }
        // What the button in the settings does.
        app.inFront.value = true; app.previewAlert(AlertKind.PLAYER); assertEquals("is number 3", app.popups.first { it.isNotEmpty() }.single().queue?.news?.second)
    }
    /** With the pictures from TikTok's server; without internet a plain gift stands for them. */
    @Test fun `a gift with an animation comes up large and then takes its place`() = desk {
        val sample = SimFactory(4); val norm = Normalizer("t"); fun gift(g: SimGift) = (norm.normalize(sample.gift(sample.users[1], g), "1") as Normalizer.Result.Event).event.gift!!
        val gifts = listOf(SimFactory.HAND_HEART, SimFactory.MONEY_GUN, SimFactory.GALAXY); val names = listOf("Mira", "Nama yang sangat panjang sekali", "Danial")
        fun card(i: Int, id: Long = i.toLong(), kind: AlertKind = if (i == 2) AlertKind.BIG_GIFT else AlertKind.GIFT) = gift(gifts[i]).let { g -> AlertCard("$id", kind, names[i], null, listOf(GiftLine(g.id, g.name!!, g.icon, 1, g.coins)), scene = GiftScene(id, g.id, g.icon, g.coins), count = 12, lasts = 20_000, until = System.currentTimeMillis() + 15_000) }
        val rose = AlertCard("9", AlertKind.GIFT, "Ali", null, listOf(GiftLine("5655", "Rose", null, 20, 1)))
        for (wide in listOf(false, true)) for (dark in listOf(false, true)) for (at in if (dark) listOf(0.3f) else listOf(0.12f, 0.3f, 0.6f, 0.78f, 1f)) { val w = if (wide) 740 else 360; app.saveSettings { it.copy(look = if (dark) Look.DARK else Look.LIGHT) }; val pw = PopupGeometry.width(w.toFloat(), wide, PopupSize.MEDIUM)
            val s = open(if (wide) 990 else 1_080, if (wide) 330 else 620, d = 1.5f) { Row(Modifier.fillMaxSize().background(Color(0xFF2C5A4C))) { for (i in 0..2) Box(Modifier.width(if (wide) 330.dp else 360.dp).fillMaxHeight().padding(8.dp)) { PopupStack(listOf(card(i), rose), PopupSize.MEDIUM, wide, false, Modifier.width(pw.dp).align(androidx.compose.ui.Alignment.TopCenter), true, at)
                PopupStack(listOf(if (i == 0) card(0, 20, AlertKind.COMBO) else card(i, 20L + i)), PopupSize.MEDIUM, wide, true, Modifier.width(pw.dp).align(androidx.compose.ui.Alignment.BottomCenter), true, at) } } }
            try { s.run(if (at == 0.12f) 1_500 else 500); s.shot("gift-${if (wide) "sideways" else "upright"}${if (dark) "-dark" else ""}-${(at * 100).toInt()}") } finally { s.close() } }
        app.saveSettings { it.copy(look = Look.LIGHT) }
        // As it runs: nothing to read while it is large, everything when it is over, and then nothing moves any more.
        val c = card(1, 77).copy(name = "Mira"); val s = open(360, 220, d = 1f) { Box(Modifier.fillMaxSize().background(Color.White).padding(8.dp)) { PopupStack(listOf(c), PopupSize.MEDIUM, false, false, Modifier.width(330.dp)) } }
        fun ink() = s.ink(70..120, 14..40)
        try { s.run(300 + 700); val during = ink(); s.run(2_600); val after = ink(); assertTrue(during < after / 4, "the name shows too early: $during of $after"); assertFalse(s.scene.hasInvalidations(), "it goes on drawing"); s.shot("gift-over") } finally { s.close() }
        // What the button in the settings does: first the gifts with an animation of their own.
        app.inFront.value = true; for (act in listOf(GiftAct.ROSE, GiftAct.TWINKLE)) { app.testing.first { !it }; app.previewAnimation(); assertNotNull(app.popups.first { l -> l.any { it.scene?.act == act } }) }
    }
    @Test fun `knights fight for a place`() = desk(150_000) { val heart = "https://p16-webcast.tiktokcdn.com/img/maliva/webcast-va/6cd022271dc4669d182cad856384870f~tplv-obj.webp"; val gift = SimFactory(4).let { s -> (Normalizer("t").normalize(s.gift(s.users[1], SimFactory.HAND_HEART), "1") as Normalizer.Result.Event).event.gift!!.icon } ?: heart
        val mira = Place("1", "Mira", 140); val hafiz = Place("2", "Hafiz", 110, gift); val long = Place("3", "Nama yang sangat panjang sekali 🎮", 12_457)
        val fights = listOf(Duel(1, mira, hafiz, 40, gift, needs = 31), Duel(1, hafiz.copy(value = 210), mira, 110, gift, true, needs = 71), Duel(2, mira, long.copy(value = 90), 12, gift, needs = 51), Duel(3, long, mira, 0, gift, needs = 12_318), Duel(1, hafiz.copy(value = 5), null, 0, gift, first = true), Duel(2, long, null, 0, gift, needs = 1_204))
        fun card(d: Duel, test: Boolean = false) = AlertCard("duel", AlertKind.TOP, d.winner.name, null, simulated = test, show = d)
        val moments = listOf(listOf(0.1f, 0.18f, 0.29f, 0.43f, 0.48f, 0.55f, 0.95f), listOf(0.1f, 0.2f, 0.3f, 0.36f, 0.45f, 0.6f, 0.92f), listOf(0.1f, 0.2f, 0.25f, 0.4f, 0.47f, 0.55f, 0.95f), listOf(0.1f, 0.2f, 0.3f, 0.36f, 0.45f, 0.6f, 0.92f), listOf(0.1f, 0.2f, 0.33f, 0.4f, 0.5f, 0.6f, 0.92f), listOf(0.1f, 0.2f, 0.33f, 0.4f, 0.5f, 0.6f, 0.92f))
        for (wide in listOf(false, true)) for (dark in listOf(false, true)) { app.saveSettings { it.copy(look = if (dark) Look.DARK else Look.LIGHT) }; val pw = if (wide) 280 else 330; val high = PopupGeometry.height(AlertKind.TOP, wide).toInt() + 10
            for ((n, rows) in fights.zip(moments).chunked(2).withIndex()) { if (dark && n > 0) continue; val s = open((pw + 10) * 7, high * 2, d = if (wide) 1.6f else 1.3f) { Column(Modifier.fillMaxSize().background(Color(0xFF2C5A4C))) { for ((d, at) in rows) Row { for (m in at) Box(Modifier.padding(5.dp).width(pw.dp)) { PopupStack(listOf(card(d)), PopupSize.MEDIUM, wide, false, Modifier.fillMaxWidth(), true, m) } } } }
                try { s.run(900); s.shot("knights-${if (wide) "sideways" else "upright"}${if (dark) "-dark" else ""}-$n") } finally { s.close() } } }
        app.saveSettings { it.copy(look = Look.LIGHT) }
        // On a small phone with large text, on a narrow one held sideways, and at the lower edge.
        val small = open(320, 720, d = 1.5f, font = 1.3f) { Box(Modifier.fillMaxSize().background(Color(0xFF2C5A4C))) { PopupStack(listOf(card(fights[2], true)), PopupSize.LARGE, false, false, Modifier.width((304 / PopupSize.LARGE.scale).dp).align(androidx.compose.ui.Alignment.TopCenter), true, 0.95f)
            PopupStack(listOf(card(fights[1], true)), PopupSize.MEDIUM, true, false, Modifier.width(230.dp).align(androidx.compose.ui.Alignment.Center).padding(top = 90.dp), true, 0.95f); PopupStack(listOf(card(fights[0], true)), PopupSize.SMALL, false, true, Modifier.width(330.dp).align(androidx.compose.ui.Alignment.BottomCenter), true, 0.05f) } }
        try { small.run(900); small.shot("knights-small") } finally { small.close() }
        // As it runs: who has won can be read only when it is decided, and when it is over nothing is left and nothing moves.
        val up = androidx.compose.runtime.mutableStateOf(false); val s = open(346, 240, d = 1f) { Box(Modifier.fillMaxSize().background(Color.White).padding(8.dp)) { if (up.value) PopupStack(listOf(card(fights[3])), PopupSize.MEDIUM, false, false, Modifier.width(330.dp)) } }; fun ink() = s.ink(80..260, 172..226)
        try { s.run(100); assertEquals(0, ink()); up.value = true; s.run(3_600); s.shot("knights-over"); assertEquals(0, ink()); assertFalse(s.scene.hasInvalidations(), "it goes on drawing") } finally { s.close() }
        // What the button in the settings does: another fight every time.
        app.inFront.value = true; app.previewAlert(AlertKind.TOP); assertEquals("Ali", app.popups.first { it.isNotEmpty() }.single().show?.who?.name)
    }
    @Test fun `the buttons of the card, and a download goes on when the page is left`() = desk { val file = ByteArray(600_000) { (it % 251).toByte() }; val sum = java.security.MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }; val board: @Composable () -> Unit = { DashboardScreen({}, {}, {}, {}, {}) }
        val web = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply { executor = java.util.concurrent.Executors.newCachedThreadPool(); createContext("/") { x -> x.sendResponseHeaders(200, file.size.toLong()); x.responseBody.use { o -> file.toList().chunked(60_000).forEach { o.write(it.toByteArray()); o.flush(); Thread.sleep(150) } } }; start() }
        try { val m = Manifest("9.0.0", android = Asset("http://127.0.0.1:${web.address.port}/u.msi", sum, file.size.toLong())); app.updater.set(UpdateState.Available(m)); app.updateCard.first { it != null }
            val s = open(1000, 520, phone = false, d = 1f, content = board); try { s.run(400); s.tap(844f, 30f); assertTrue(app.updater.state.value is UpdateState.Downloading, "Update") } finally { s.close() }
            withTimeout(20_000) { app.updater.state.first { it is UpdateState.Ready } }; app.updateCard.first { it is UpdateState.Ready }; assertTrue(installs.isEmpty(), "nothing is installed without asking")
            val t = open(360, 640, content = board); try { t.run(400); t.tap(282f, 69f); app.updateCard.first { it == null }; t.run(300); t.shot("card-later-360"); app.updater.set(UpdateState.Ready(m.copy(version = "9.0.1"), File(dir, "updates/LiveRelay-9.0.0.msi"))); app.updateCard.first { it != null }; t.run(400); t.tap(160f, 69f); t.run(600); assertEquals(listOf("9.0.1"), installs) } finally { t.close() }
        } finally { web.stop(0) } }
    @Test fun `updating during a LIVE`() = desk { record(); val f = File(dir, "u.msi").apply { writeText("app") }; app.updater.set(UpdateState.Ready(Manifest("9.0.0", notes = "x", android = Asset("https://x/u.msi", Updater.hash(f), 3)), f))
        val s = open(1000, 520, phone = false, d = 1f) { UpdatesScreen() }; try { s.run(500); s.shot("update-live"); s.tap(205f, 269f); s.shot("update-later"); assertTrue(app.installLater.value); assertTrue(installs.isEmpty()) } finally { s.close() }
        val t = open(360, 640) { UpdatesScreen() }; try { t.run(500); t.shot("update-later-360"); app.installLater(false); t.run(300); t.shot("update-live-360"); assertTrue(installs.isEmpty()) } finally { t.close() } }
}
