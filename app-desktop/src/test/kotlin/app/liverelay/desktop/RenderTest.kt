package app.liverelay.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import app.liverelay.core.app.AppCore
import app.liverelay.core.app.Away
import app.liverelay.core.app.Look
import app.liverelay.core.app.Platform
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.players.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.*
import app.liverelay.core.store.Coverage
import app.liverelay.core.alerts.*
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import app.liverelay.core.update.Manifest
import app.liverelay.core.update.UpdateState
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** Draws every screen at real laptop sizes into build/renders. A crash or an empty picture fails the test; the pictures are for looking at. */
class RenderTest {
    /** Painted until the page stands still, real for the picture: here the processor has to work out every point of the glass. */
    private fun DesktopHost.glass(real: Boolean) = apply { painted = !real; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
    /** Ninety minutes of a busy LIVE that this app joined late, with one gap and one part recovered from a phone. */
    private fun history(app: AppCore, room: String, start: Long, now: Long) {
        val s = app.production.store; val id = s.openSession(room, "streamer.demo", "999", "Demo", start); val f = SimFactory(8, room.toLong()) { now }; val r = f.rnd; var likes = 0L
        val all = generateSequence(start) { it + 900 + r.nextInt(2600) }.takeWhile { it < now - 2000 }.flatMap { t -> val u = f.users[(r.nextDouble() * r.nextDouble() * 900).toInt()]
            when (r.nextInt(20)) { in 0..2 -> f.streak(u, if (r.nextInt(3) == 0) SimFactory.FINGER_HEART else SimFactory.ROSE, 1 + r.nextInt(30), t, 60); 3 -> listOf(f.gift(u, SimFactory.HAT, time = t)); 4 -> if (r.nextInt(6) == 0) listOf(f.gift(u, SimFactory.LION, time = t)) else listOf(f.gift(u, SimFactory.GALAXY, time = t)); in 5..7 -> listOf(f.follow(u, t)); 8 -> listOf(f.share(u, t)); 9 -> listOf(f.subscribe(u, 1, t)); in 10..12 -> listOf(f.viewers(900 + ((t - start) / 9000) + r.nextInt(120), t)); else -> { val n = r.nextInt(1, 30); likes += n; listOf(f.like(u, n, likes, t)) } } }.toList()
        val m = 60_000L; val n = Normalizer("x"); fun at(x: RawMessage) = (n.normalize(x, room) as Normalizer.Result.Event).event
        s.ingest(id, all.filter { at(it).serverTime.let { t -> t in start + 6 * m..start + 40 * m || t > start + 52 * m } }, n)
        s.addForeign(id, all.map(::at).filter { it.serverTime in start + 40 * m..start + 48 * m }.map { LiveJson.encodeToString(CanonicalEvent.serializer(), it) }, "phone", Provenance.PEER)
        s.update { q -> q.insertSpan(id, "x", "LOCAL", start + 6 * m, start + 40 * m, start + 40 * m, "DISCONNECT", "1"); q.insertSpan(id, "phone", "PEER", start + 38 * m, start + 48 * m, start + 48 * m, null, "1"); q.insertSpan(id, "x", "LOCAL", start + 52 * m, now, now, "DISCONNECT", "1") }
    }
    private class Quiet(val room: String) : LiveConnector { override suspend fun lookup(username: String) = Lookup.Live(Room(room, username)); override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) { sink.opened(null); awaitCancellation() } }

    @Test fun `every screen at laptop sizes`() = runBlocking {
        val dir = Files.createTempDirectory("lr-render").toFile(); val out = File(System.getProperty("renders")).apply { deleteRecursively(); mkdirs() }; val real = DesktopPlatform(dir) {}; val room = "7412345678901234567"
        val p = object : Platform by real { override val connector: (() -> String?) -> LiveConnector = { Quiet(room) }; override suspend fun play(job: SoundJob) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); val now = System.currentTimeMillis()
        suspend fun shot(name: String, w: Int, h: Int, d: Float, palette: Boolean = false, tab: Tab) {
            val base = DesktopHost({ null }, dir).glass(false); val scene = ImageComposeScene(w, h, Density(d)) { LrTheme(app, base) { DesktopUi(palette, tab) } }
            try { var t = 0L; repeat(12) { scene.render(t); t += 100_000_000; delay(70) }; base.glass(true); repeat(2) { scene.render(t); t += 16_000_000 }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 8_000, "$name looks empty") } finally { scene.close() }
        }
        shot("empty", 1280, 720, 1f, tab = Tab.Dashboard)
        history(app, "7400000000000000001", now - 26 * 3_600_000, now - 24 * 3_600_000); app.production.store.setStatus("tt:7400000000000000001", "ENDED", now - 24 * 3_600_000)
        history(app, room, now - 90 * 60_000, now); app.production.monitor.start("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }; val keep = scope.launch { app.snapshot.collect {} }; app.snapshot.first { it.gifters.size > 50 }
        app.diag.warn("monitor", "No connection to TikTok: example line"); app.diag.error("decode", "WebcastGiftMessage: example line")
        app.updater.set(UpdateState.Available(Manifest("9.9.9", notes = "Something new."))); shot("new-1280", 1280, 720, 1f, tab = Tab.Dashboard); shot("new-900", 900, 540, 1f, tab = Tab.Updates); app.updater.set(UpdateState.NotConfigured)
        for (t in Tab.entries) shot("1280-${t.name}", 1280, 720, 1f, tab = t)
        for (t in listOf(Tab.Dashboard, Tab.Viewers, Tab.Analytics, Tab.Diagnostics)) { shot("1366at125-${t.name}", 1366, 768, 1.25f, tab = t); shot("1024-${t.name}", 1024, 576, 1f, tab = t) }
        shot("4k-Dashboard", 3840, 2160, 2f, tab = Tab.Dashboard); shot("900-Dashboard", 900, 540, 1f, tab = Tab.Dashboard); shot("palette", 1280, 720, 1f, true, Tab.Dashboard); app.showPerson(app.snapshot.value.gifters[2].user_id); shot("card", 1280, 720, 1f, tab = Tab.Viewers); shot("card-900", 900, 540, 1f, tab = Tab.Top); app.personCard.value = null
        app.saveSettings { it.copy(look = Look.DARK) }; app.settings.first { it.look == Look.DARK }
        for (t in listOf(Tab.Dashboard, Tab.Players, Tab.Viewers, Tab.Analytics, Tab.Settings)) shot("dark-${t.name}", 1280, 720, 1f, tab = t)
        keep.cancel(); scope.cancel(); println("RENDERS " + out.list()!!.size)
    }

    @Test fun `a line is broken once at every gap`() {
        val gap = Coverage.Segment(1_000, 9_000, Coverage.Kind.NONE)
        // The last point lies before, exactly at and a little after the start of the gap; the first one after it likewise.
        for (points in listOf(listOf(0L, 900, 9_100, 9_900), listOf(0L, 1_000, 9_000, 9_900), listOf(0L, 900, 1_200, 9_100), listOf(900L, 8_800, 9_200, 9_900))) assertEquals(1, points.zipWithNext().count { (a, b) -> app.liverelay.ui.apart(gap, a, b) }, "$points")
        assertFalse(app.liverelay.ui.apart(gap, 0, 900)); assertFalse(app.liverelay.ui.apart(gap, 9_100, 9_900))
    }

    @Test fun `full chat follows the latest except while reading older comments`() = runBlocking {
        fun row(n: Int) = ChatLine("id$n", "Viewer", null, "Message $n")
        var rows by mutableStateOf((1..40).map(::row))
        lateinit var list: LazyListState
        val host = DesktopHost({ null }, Files.createTempDirectory("lr-scroll").toFile())
        val scene = ImageComposeScene(300, 400, Density(1f)) {
            list = androidx.compose.foundation.lazy.rememberLazyListState()
            androidx.compose.runtime.CompositionLocalProvider(LocalHost provides host) { HistoryRows(rows, 220f, list) }
        }
        try {
            var t = 0L
            suspend fun frames() = repeat(6) { t += 50_000_000; scene.render(t); delay(5) }
            fun append(n: Int) {
                rows = rows + (rows.size + 1..rows.size + n).map(::row)
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            frames(); append(20); frames()
            assertEquals(0, list.firstVisibleItemIndex)
            list.scrollToItem(9, 4); frames()
            val anchor = list.layoutInfo.visibleItemsInfo.first().key
            append(30); frames()
            assertEquals(anchor, list.layoutInfo.visibleItemsInfo.first().key)
            list.scrollToItem(0); frames(); append(10); frames()
            assertEquals(0, list.firstVisibleItemIndex)
        } finally { scene.close() }
    }

    @Test fun `the newest line stays in sight when many come at once`() = runBlocking {
        var rows by mutableStateOf((1L..50L).toList().reversed()); lateinit var list: LazyListState
        val scene = ImageComposeScene(300, 400, Density(1f)) { list = app.liverelay.ui.feedState(rows.first()); LazyColumn(Modifier.fillMaxSize(), list) { items(rows, key = { it }) { Box(Modifier.fillMaxWidth().height(40.dp)) } } }
        try { var t = 0L; suspend fun frames() = repeat(4) { t += 50_000_000; scene.render(t); delay(5) }
            fun more(n: Int) { rows = (rows.first() + n downTo rows.first() + 1).toList() + rows; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
            frames(); for (n in listOf(1, 3, 20, 200)) { more(n); frames(); assertTrue(list.firstVisibleItemIndex == 0, "$n new lines: the list stands at ${list.firstVisibleItemIndex}") }
            // Someone who reads older lines keeps their place.
            list.scrollToItem(10); frames(); val reading = rows[10]; more(25); frames(); assertTrue(rows[list.firstVisibleItemIndex] == reading, "the line that was read has moved")
        } finally { scene.close() }
    }

    /** Every page both apps share, as wide as the pictures the design was made with, in light and dark, and with large letters. */
    @Test fun `every shared page at phone size`() = phonePages(false)
    @Test fun viewerProfileSizes() = phonePages(true)

    private fun phonePages(profileOnly: Boolean) = runBlocking {
        val dir = Files.createTempDirectory("lr-pages").toFile(); val out = File(System.getProperty("renders") + (if (profileOnly) "-profile" else "-pages")).apply { deleteRecursively(); mkdirs() }; val real = DesktopPlatform(dir) {}; val room = "7412345678901234567"
        val p = object : Platform by real { override val connector: (() -> String?) -> LiveConnector = { Quiet(room) }; override suspend fun play(job: SoundJob) {} }; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); val now = System.currentTimeMillis()
        val base = DesktopHost({ null }, dir); val host = object : UiHost by base { override val isPhone = true; override val popups = object : PopupHost { override val allowed = true; override fun askPermission() {}; override val turns = true; override val maxOpacity = 80 } }
        suspend fun shot(name: String, h: Int, w: Int = 420, font: Float = 1f, d: Float = 1.5f, tapX: Float? = null, content: @androidx.compose.runtime.Composable () -> Unit) { val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, host) { content() } }
            try { var t = 0L; base.glass(false); repeat(9) { scene.render(t); t += 100_000_000; delay(45) }
                if (tapX != null) {
                    val at = Offset(tapX * d, 94f * d)
                    for (k in listOf(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventType.Release))
                        scene.sendPointerEvent(k, at)
                    repeat(7) { scene.render(t); t += 100_000_000; delay(45) }
                }
                base.glass(true); repeat(2) { scene.render(t); t += 16_000_000 }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { scene.close() } }
        shot("start", 640) { DashboardScreen({}, {}, {}, {}, {}) }
        history(app, "7400000000000000001", now - 26 * 3_600_000, now - 24 * 3_600_000); app.production.store.setStatus("tt:7400000000000000001", "ENDED", now - 24 * 3_600_000); history(app, room, now - 90 * 60_000, now)
        app.production.monitor.start("streamer.demo"); app.monitorState.first { it.phase == Phase.CONNECTED }; val keep = scope.launch { app.snapshot.collect {} }; val snap = app.snapshot.first { it.gifters.size > 50 }; val who = snap.gifters[1].user_id
        if (profileOnly) {
            try {
                shot("log", 1300, 420, 1f, 1f) { DiagnosticsScreen() }
                shot("profile-gifts", 720, 420, 1f, 1f, 210f) { ViewerCard(who, {}) }
                shot("profile-visits", 720, 420, 1f, 1f, 340f) { ViewerCard(who, {}) }
                shot("profile-large", 900, 360, 2f, 1f) { ViewerCard(who, {}) }
                shot("profile-narrow", 640, 320, 1.3f, 1f) { ViewerCard(who, {}) }
                shot("profile-side", 300, 660, 1f, 1f) { ViewerCard(who, {}) }
                app.saveSettings { it.copy(look = Look.DARK) }
                shot("profile-dark", 720, 420, 1f, 1f) { ViewerCard(who, {}) }
            } finally { keep.cancel(); scope.cancel() }
            return@runBlocking
        }
        val pages = listOf<Triple<String, Int, @androidx.compose.runtime.Composable () -> Unit>>(Triple("dashboard", 1620) { DashboardScreen({}, {}, {}, {}, {}) }, Triple("viewers", 1000) { ViewersScreen(PeopleView.ALL, PeopleView.entries) {} }, Triple("viewers-here", 700) { ViewersScreen(PeopleView.ALL, PeopleView.entries, true) {} }, Triple("gifts", 900) { ViewersScreen(PeopleView.GIFTS, PeopleView.entries) {} }, Triple("taps", 1000) { ViewersScreen(PeopleView.TAPS, PeopleView.entries) {} }, Triple("card", 900) { ViewerCard(who, null) }, Triple("activity", 760) { ActivityScreen() }, Triple("sessions", 560) { SessionsScreen {} }, Triple("analytics", 1000) { AnalyticsScreen() },
            Triple("alerts", 1500) { AlertsScreen() }, Triple("recovery", 860) { RecoveryScreen() }, Triple("testing", 1180) { TestingScreen() }, Triple("updates", 420) { UpdatesScreen() }, Triple("diagnostics", 1300) { DiagnosticsScreen() }, Triple("data", 900) { Scrolling { AboutSection(); DataSettings(); LookSection() } })
        for ((n, h, c) in pages) shot(n, h, content = c)
        for ((n, h, c) in pages.filter { it.first in setOf("dashboard", "viewers", "taps", "card", "alerts", "activity", "sessions") }) { shot("$n-320-large", h, 320, 1.3f, content = c); shot("$n-huge", h, 360, 2f, 1f, content = c); shot("$n-sideways", 296, 660, content = c) }
        app.saveSettings { it.copy(look = Look.DARK) }; app.settings.first { it.look == Look.DARK }; for ((n, h, c) in pages) shot("$n-dark", h, content = c)
        keep.cancel(); scope.cancel(); println("PAGE RENDERS " + out.list()!!.size)
    }

    /** The settings and the pop-ups at the sizes of small and ordinary phones, drawn with the shared code. */
    @Test fun `alerts on phone sizes`() = runBlocking {
        val dir = Files.createTempDirectory("lr-phone").toFile(); val out = File(System.getProperty("renders") + "-phone").apply { deleteRecursively(); mkdirs() }; val real = DesktopPlatform(dir) {}; val p = object : Platform by real { override suspend fun play(job: SoundJob) {} }; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); app.start()
        var may = true; val base = DesktopHost({ null }, dir); val host = object : UiHost by base { override val isPhone = true; override val popups = object : PopupHost { override val allowed get() = may; override fun askPermission() {}; override val opensList = true; override val mayRefuse = true; override val turns = true; override val maxOpacity = 80 } }
        suspend fun shot(name: String, w: Int, h: Int, d: Float, font: Float = 1f, wait: Int = 8, content: @androidx.compose.runtime.Composable () -> Unit) { val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, host) { content() } }
            try { var t = 0L; base.glass(false); repeat(wait) { scene.render(t); t += 100_000_000; delay(60) }; base.glass(true); repeat(2) { scene.render(t); t += 16_000_000 }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { scene.close() } }
        shot("alerts-new-360", 360, 1500, 1.5f) { AlertsScreen() }
        val wav = Pcm(ShortArray(9_600) { (Math.sin(it / 9.0) * 9_000).toInt().toShort() }, 48_000, 1).wav(); suspend fun add(n: String) = app.addSound(n, File(dir, "x.wav").apply { writeBytes(wav) })
        val follow = add("follow.wav"); val gift = add("loceng hadiah yang sangat panjang namanya.wav")
        app.saveAlerts { it.withSound(AlertKind.FOLLOW, follow).withSound(AlertKind.GIFT, gift).copy(giftRules = listOf(GiftRule("Galaxy", AlertRule(sound = follow)))) }; app.settings.first { it.alerts.follow.sound.isNotEmpty() }; may = false
        shot("alerts-320-large-text", 320, 1900, 1.5f, 1.3f) { AlertsScreen() }; may = true; shot("alerts-411", 411, 1500, 1.5f) { AlertsScreen() }; shot("alerts-sideways", 740, 360, 1.5f) { AlertsScreen() }
        fun icon(id: String) = "https://p16-webcast.tiktokcdn.com/img/maliva/webcast-va/$id~tplv-obj.webp"
        fun line(g: SimGift, n: Long) = GiftLine("${g.id}", g.name, g.icon?.let(::icon), n, g.coins)
        val busy = listOf(AlertCard("1", AlertKind.GIFT, "Ali", null, listOf(line(SimFactory.ROSE, 20))), AlertCard("2", AlertKind.GIFT, "Nama yang sangat panjang sekali 🎮 sampai tak muat", null, listOf(line(SimFactory.DONUT, 1_250), line(SimFactory.ROSE, 3))), AlertCard("3", AlertKind.FOLLOW, "Farah ✨", null, others = 12))
        val rich = listOf(AlertCard("4", AlertKind.BIG_GIFT, "ياسمين", null, listOf(line(SimFactory.LION, 1))), AlertCard("5", AlertKind.SUPER_FAN, "Mei Ling", null), AlertCard("6", AlertKind.SUBSCRIBE, "Raj", null, simulated = true))
        @androidx.compose.runtime.Composable fun sheet(screen: Float, wide: Boolean, size: PopupSize = PopupSize.MEDIUM) = Column(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { val w = PopupGeometry.width(screen, wide, size) / size.scale; for (c in listOf(busy, rich)) PopupStack(c, size, wide, false, Modifier.width(w.dp)); PlacingCard(size, wide, {}, Modifier.width(w.dp)) }
        val special = listOf(listOf(AlertCard("7", AlertKind.GUEST, "Haji Bakar", null), AlertCard("8", AlertKind.SUPER_HERE, "Farah ✨", null, level = 34), AlertCard("9", AlertKind.MOD_HERE, "Mira", null, level = 12)), listOf(AlertCard("10", AlertKind.FAN_HERE, "Danish", null, level = 11, reached = true), AlertCard("11", AlertKind.FAN_HERE, "Nama yang sangat panjang sekali 🎮", null, level = 4, joined = false, others = 2), AlertCard("12", AlertKind.SUPER_HERE, "Mei Ling", null, simulated = true)),
            listOf(5L, 12L, 24L).map { AlertCard("c$it", AlertKind.COMBO, "Ali", null, listOf(line(SimFactory.ROSE, it)), count = it, until = 0, lasts = 20_000) }, listOf(AlertCard("c", AlertKind.COMBO, "Nama yang sangat panjang sekali 🎮", null, listOf(line(SimFactory.ROSE, 50), line(SimFactory.DONUT, 7)), count = 12_457, until = 0, lasts = 20_000), AlertCard("15", AlertKind.GOAL, "", null, show = GoalShow(9_200, 10_000, 20_000, 10_000))))
        @androidx.compose.runtime.Composable fun rare(screen: Float, wide: Boolean, size: PopupSize = PopupSize.MEDIUM) = Column(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { val w = PopupGeometry.width(screen, wide, size) / size.scale; for (c in special) PopupStack(c, size, wide, false, Modifier.width(w.dp), still = 0.4f) }
        shot("special-upright-360", 360, 1010, 2f, wait = 12) { rare(360f, false) }; shot("special-sideways-740", 300, 760, 2f, wait = 12) { rare(740f, true) }; shot("special-320-large", 320, 1250, 1.5f, 1.3f, wait = 12) { rare(320f, false, PopupSize.LARGE) }
        shot("popups-upright-360", 360, 560, 2f, wait = 30) { sheet(360f, false) }; shot("popups-sideways-740", 360, 420, 2f, wait = 30) { sheet(740f, true) }; shot("popups-320-large", 320, 640, 2f, 1.3f, wait = 30) { sheet(320f, false, PopupSize.LARGE) }
        scope.cancel(); println("PHONE RENDERS " + out.list()!!.size)
    }
    /** The Players page and its windows at phone sizes, and on the PC with two columns. */
    @Test fun `players page on phone and laptop sizes`() = runBlocking {
        val dir = Files.createTempDirectory("lr-players").toFile(); val out = File(System.getProperty("renders") + "-players").apply { deleteRecursively(); mkdirs() }; val real = DesktopPlatform(dir) {}; val p = object : Platform by real { override suspend fun play(job: SoundJob) {} }; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); app.start()
        suspend fun shot(name: String, w: Int, h: Int, d: Float, font: Float = 1f, phone: Boolean = true, tap: Pair<Float, Float>? = null, taps: List<Pair<Float, Float>> = emptyList(), content: @androidx.compose.runtime.Composable () -> Unit = { PlayersScreen() }) { val base = DesktopHost({ null }, dir).glass(false); val host = object : UiHost by base { override val isPhone = phone; override fun copy(text: String) {} }; val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font)) { LrTheme(app, host) { content() } }
            try { var t = 0L; suspend fun run(n: Int) = repeat(n) { scene.render(t); t += 100_000_000; delay(50) }
                run(6); (listOfNotNull(tap) + taps).forEach { (x, y) -> val at = Offset((if (x < 0) w + x else x) * d, y * d); scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at); scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at); scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at); run(8) }
                base.glass(true); repeat(2) { scene.render(t); t += 16_000_000 }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { scene.close() } }
        shot("none-360", 360, 640, 1.5f); shot("setup-none-360", 360, 760, 1.5f, tap = -40f to 28f)
        val s = app.production.store; var t = System.currentTimeMillis() - 600_000; val f = SimFactory(2); val old = s.openSession("7400000000000000001", "streamer.demo"); s.addPlayers(old, listOf(PlayerCommand.Add("Akim", "737373737"), PlayerCommand.Add("Siti", "848484848"))); delay(20)
        val id = s.openSession("7400000000000000002", "streamer.demo", "999"); fun say(who: SimUser, text: String) { t += 4_000; s.ingest(id, listOf(f.chat(who, text, t)), Normalizer("x")) }; val mod = f.users[7]
        say(f.users[20], "!main Saya 111111111"); say(f.users[21], "!main Saya juga 222222222"); shot("first-360", 360, 640, 1.5f); shot("setup-refused-360", 360, 760, 1.5f, tap = -40f to 28f)
        for (x in listOf("Akim 737373737 (1234)", "Nama yang sangat panjang sekali 🎮 tak muat 9998887776 (20015)", "Siti 0848484848", "ياسمين 626262626", "515151515", "Mei Ling #2PP0LVQ", "Raj 939393939 (3003)", "Hafiz 414141414", "Farah ✨ 313131313")) say(mod, "!main $x"); say(mod, "!main Danial"); app.setPlayer("737373737", PlayerState.DONE); app.setPlayer("414141414", PlayerState.DONE); app.players.first { it.done.size == 2 }
        shot("busy-360", 360, 900, 1.5f); shot("busy-320-large-text", 320, 900, 1.5f, 1.3f); shot("busy-sideways", 740, 360, 1.5f); shot("add-360", 360, 640, 1.5f, tap = -103f to 28f); shot("details-360", 360, 900, 1.5f, tap = 80f to 320f); shot("copied-360", 360, 900, 1.5f, tap = 128f to 407f)
        shot("setup-320-large-text", 320, 1000, 1.5f, 1.3f, tap = 145f to 84f); shot("pc-1280", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Players) }; shot("pc-900", 900, 560, 1f, phone = false) { DesktopUi(start = Tab.Players) }
        val vip = 155f to 28f; val day = 86_400_000L; shot("vip-none-360", 360, 640, 1.5f, tap = vip); shot("vip-add-360", 360, 760, 1.5f, taps = listOf(vip, -77f to 33f))
        for ((i, v) in listOf(Vip("313131313", "Farah ✨", matches = 5, note = "dah bayar"), Vip(name = "hafiz", matches = 1), Vip("9998887776", "Nama yang sangat panjang sekali 🎮 tak muat", until = Vips.endOf(7, System.currentTimeMillis())), Vip("737373737", "Akim", until = Vips.endOf(0, System.currentTimeMillis())), Vip("0848484848", "Siti", matches = 0), Vip("#2PP0LVQ", "Mei Ling", until = System.currentTimeMillis() - 9 * day)).withIndex()) app.saveVip(v.copy(addedAt = i.toLong())); app.players.first { it.vips.size == 4 }
        shot("vip-360", 360, 900, 1.5f, tap = vip); shot("vip-320-large-text", 320, 1000, 1.5f, 1.3f, tap = 230f to 29f); shot("vip-edit-360", 360, 820, 1.5f, taps = listOf(vip, 228f to 175f)); shot("vip-players-360", 360, 1000, 1.5f); shot("vip-players-320-large-text", 320, 1000, 1.5f, 1.3f); shot("vip-details-360", 360, 900, 1.5f, tap = 80f to 170f)
        shot("vip-pc-players", 1280, 720, 1f, phone = false) { DesktopUi(start = Tab.Players) }; shot("vip-pc", 1280, 720, 1f, phone = false, tap = 540f to 36f) { DesktopUi(start = Tab.Players) }
        val cards = listOf(AlertCard("1", AlertKind.PLAYER, "Akim", null, queue = PlayerQueue(listOf(Waiting("1", "Akim"), Waiting("2", "Mira")))), AlertCard("2", AlertKind.PLAYER, "", null, queue = PlayerQueue(listOf(Waiting("1", "Nama yang sangat panjang sekali 🎮", true), Waiting("2", "Nama yang juga panjang"), Waiting("3", "Raj")), emptyList())), AlertCard("3", AlertKind.FOLLOW, "Farah ✨", null))
        shot("popup-player", 360, 420, 2f) { Column(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { for (wide in listOf(false, true)) PopupStack(cards, PopupSize.MEDIUM, wide, false, Modifier.width((PopupGeometry.width(if (wide) 740f else 360f, wide, PopupSize.MEDIUM)).dp)) } }
        scope.cancel(); println("PLAYER RENDERS " + out.list()!!.size)
    }
    /** Special guests, invitations and the card about what was missed, on the phone and on the computer. */
    @Test fun `team pages on phone and laptop sizes`() = runBlocking {
        // What a page reads arrives on the thread that draws, as in the app.
        val thread = coroutineContext.minusKey(Job)
        val dir = Files.createTempDirectory("lr-team").toFile(); val out = File(System.getProperty("renders") + "-team").apply { deleteRecursively(); mkdirs() }; val real = DesktopPlatform(dir) {}; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val home = AppCore(object : Platform by real { override suspend fun play(job: SoundJob) {} }, scope); val pocket = Files.createTempDirectory("lr-team2").toFile(); val there = DesktopPlatform(pocket) {}; val phone = AppCore(object : Platform by there { override val isHost = false; override val name = "android"; override val deviceName = "Redmi"; override suspend fun play(job: SoundJob) {} }, scope)
        suspend fun shot(app: AppCore, name: String, w: Int, h: Int, d: Float, font: Float = 1f, taps: List<Pair<Float, Float>> = emptyList(), content: @androidx.compose.runtime.Composable () -> Unit) { val base = DesktopHost({ null }, dir).glass(false); val host = object : UiHost by base { override val isPhone = app === phone; override fun copy(text: String) {}; override val popups = object : PopupHost { override val allowed = true; override fun askPermission() {}; override val turns = true; override val maxOpacity = 80 } }; val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font), coroutineContext = thread) { LrTheme(app, host) { content() } }
            try { var t = 0L; suspend fun run(n: Int) = repeat(n) { scene.render(t); t += 100_000_000; delay(40) }
                run(6); taps.forEach { (x, y) -> val at = Offset(x * d, y * d); for (k in listOf(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventType.Release)) scene.sendPointerEvent(k, at); run(7) }
                base.glass(true); repeat(2) { scene.render(t); t += 16_000_000 }; val b = scene.render(t).encodeToData()!!.bytes; File(out, "$name.png").writeBytes(b); assertTrue(b.size > 3_000, "$name looks empty") } finally { scene.close() } }
        val pickerPlatform = DesktopPlatform(Files.createTempDirectory("lr-picker").toFile()) {}
        val saved = pickerPlatform.openStore(Mode.PRODUCTION)
        for (name in listOf("Alpha", "Beta", "Gamma")) {
            saved.update { it.putPeer(name, "HOST", name, "unused", null, null, null, saved.clock()) }
            saved.putSetting("device_of:$name", name)
        }
        val picker = AppCore(pickerPlatform, scope)
        check(picker.screen.value == null)
        shot(picker, "choose-phone", 1280, 800, 1f) { DesktopUi(start = Tab.Recovery) }
        shot(picker, "confirm-phone", 1280, 800, 1f, taps = listOf(316f to 367f)) { DesktopUi(start = Tab.Recovery) }
        check(picker.screen.value == null)
        picker.selectScreen(picker.streamingPhones().first())
        check(picker.screen.value?.name == "Alpha")
        shot(picker, "chosen-phone", 1280, 800, 1f) { DesktopUi(start = Tab.Recovery) }
        shot(phone, "guests-none-360", 360, 640, 1.5f) { GuestsScreen() }; shot(phone, "pair-none-360", 360, 760, 1.5f) { RecoveryScreen() }; shot(home, "pair-none-pc", 1280, 720, 1f) { DesktopUi(start = Tab.Recovery) }
        val now = System.currentTimeMillis(); for (a in listOf(home, phone)) { for (h in listOf("bos.agency", "a_very_long_username.24", "dato.amir")) { delay(3); assertTrue(a.addGuest(h)) }; a.production.store.putSetting("x", "y") }
        val book = AppCore::class.java.getDeclaredField("team").apply { isAccessible = true }; for (a in listOf(home, phone)) (book.get(a) as app.liverelay.core.team.TeamBook).run { came("dato.amir", app.liverelay.core.team.Came(now, "Dato Amir")); came("bos.agency", app.liverelay.core.team.Came(now - 30 * 3_600_000L, "Bos Agency 👑")) }
        shot(phone, "guests-360", 360, 640, 1.5f) { GuestsScreen() }; shot(phone, "guests-320-large-text", 320, 900, 1.5f, 1.3f) { GuestsScreen() }; shot(phone, "guests-sideways", 740, 360, 1.5f) { GuestsScreen() }; shot(home, "guests-pc", 1280, 720, 1f) { DesktopUi(start = Tab.Guests) }; shot(home, "guests-pc-900", 900, 540, 1f) { DesktopUi(start = Tab.Guests) }; shot(phone, "guests-remove-360", 360, 900, 1.5f, taps = listOf(324f to 407f)) { GuestsScreen() }
        // The names that come by themselves: a Super Fan, two moderators and more fans than fit in the short list. A guest with a badge stays with the guests.
        val some = SimFactory(9, 7_400_000_000_000_000_009L) { now }; val list = List(17) { n -> SimUser(8_100L + n, if (n == 16) "dato.amir" else "viewer_$n", listOf("Farah ✨", "Mira", "Nama yang sangat panjang sekali 🎮 sampai tak muat", "Danish", "小雨", "Raj").getOrElse(n) { "Peminat $n" }, when (n) { 0 -> Badges(superFan = true, fanLevel = 31); 1 -> Badges(moderator = true, fanLevel = 23); 2 -> Badges(moderator = true, subscriber = true); else -> Badges(fanLevel = 2 + n * 2) }) }
        for (a in listOf(home, phone)) { val s = a.production.store; val id = s.openSession("7400000000000000009", "streamer.demo", "999", null, now - 40 * 3_600_000L); s.ingest(id, list.mapIndexed { n, u -> some.join(u, if (n % 4 == 3) now - 30 * 3_600_000L else now - 60_000L * n) }, Normalizer("x"))
            assertEquals(listOf(1, 2, 13), a.badged(a.production).let { b -> listOf(AlertKind.SUPER_HERE, AlertKind.MOD_HERE, AlertKind.FAN_HERE).map { b.getValue(it).size } }) }
        shot(phone, "guests-names-360", 360, 1900, 1.5f) { GuestsScreen() }; shot(phone, "guests-names-320-large-text", 320, 2400, 1.5f, 1.3f) { GuestsScreen() }; shot(phone, "guests-names-sideways", 740, 900, 1.5f) { GuestsScreen() }; shot(home, "guests-names-pc", 1280, 1700, 1f) { DesktopUi(start = Tab.Guests) }; shot(home, "guests-names-pc-900", 900, 1100, 1f) { DesktopUi(start = Tab.Guests) }
        home.saveSettings { it.copy(relayUrl = "https://relay.example.dev") }; shot(home, "pair-ready-pc", 1280, 720, 1f) { DesktopUi(start = Tab.Recovery) }; home.peers.start(); val i = home.peers.createInvite("https://relay.example.dev"); shot(home, "pair-open-pc", 1264, 681, 1f) { DesktopUi(start = Tab.Recovery) }; shot(home, "pair-open-pc-900", 900, 540, 1f) { DesktopUi(start = Tab.Recovery) }
        assertTrue(phone.openInvite(i.link())); shot(phone, "ask-360", 360, 640, 1.5f) { RecoveryScreen(); InviteAsk() }; shot(phone, "ask-320-large-text", 320, 640, 1.5f, 1.3f) { RecoveryScreen(); InviteAsk() }; phone.useInvite(); shot(phone, "pair-waiting-360", 360, 760, 1.5f) { RecoveryScreen() }; shot(phone, "pair-waiting-320-large-text", 320, 900, 1.5f, 1.3f) { RecoveryScreen() }; phone.peers.forgetInvite(); home.peers.cancelInvite(); home.peers.stop()
        AppCore::class.java.getDeclaredField("_away").apply { isAccessible = true }.get(phone).let { @Suppress("UNCHECKED_CAST") (it as kotlinx.coroutines.flow.MutableStateFlow<Away?>).value = Away("s", 12, listOf("Ali", "Farah", "Raj", "Mei", "Danial")) }; shot(phone, "away-360", 360, 640, 1.5f) { DashboardScreen({}, {}, {}, {}, {}) }; shot(phone, "away-320-large-text", 320, 640, 1.5f, 1.3f) { DashboardScreen({}, {}, {}, {}, {}) }
        // The bar at a few moments of the confetti, upright and sideways, alone and with gifts, at the top and at the bottom.
        val guest = AlertCard("v:1", AlertKind.GUEST, "Dato Amir", null); val gift = AlertCard("1", AlertKind.GIFT, "Ali", null, listOf(GiftLine("5655", "Rose", null, 20, 1))); val long = guest.copy(id = "v:2", name = "Nama yang sangat panjang sekali 🎮 sampai tak muat", joined = false, simulated = true)
        for (at in listOf(0.12f, 0.35f, 0.7f)) for ((w, h, wide) in listOf(Triple(360, 700, false), Triple(760, 360, true))) shot(phone, "bar-${if (wide) "sideways" else "upright"}-${(at * 100).toInt()}", w, h, 1.5f) { Box(Modifier.fillMaxSize().background(Color(0xFF5A6B52)).padding(8.dp)) { val pw = Modifier.width(PopupGeometry.width(w.toFloat(), wide, PopupSize.MEDIUM).dp)
            PopupStack(listOf(guest, gift), PopupSize.MEDIUM, wide, false, pw.align(androidx.compose.ui.Alignment.TopCenter), true, at); PopupStack(listOf(guest.copy(id = "v:3")), PopupSize.MEDIUM, wide, true, pw.align(androidx.compose.ui.Alignment.BottomCenter), true, at); PopupStack(listOf(long), PopupSize.MEDIUM, wide, false, pw.align(if (wide) androidx.compose.ui.Alignment.CenterStart else androidx.compose.ui.Alignment.Center), false, 0.999f) } }
        scope.cancel(); println("TEAM RENDERS " + out.list()!!.size)
    }
    @Test fun `pop-ups stay on the screen wherever they are put`() {
        for (wide in listOf(false, true)) for (size in PopupSize.entries) for ((w, h) in if (wide) listOf(640f to 320f, 900f to 380f) else listOf(320f to 540f, 411f to 860f)) { val pw = PopupGeometry.width(w, wide, size); val card = PopupGeometry.card(wide, size); val n = if (wide) 2 else 3; val stack = n * card + (n - 1) * PopupGeometry.GAP * size.scale
            for (x in 0..10) for (y in 0..10) { val p = PopupPlace(x / 10f, y / 10f); val (l, t) = PopupGeometry.offset(p, w, h, pw, card); val (more, right) = PopupGeometry.sides(l, pw, w); assertTrue(more >= 0 && right >= 0 && l - more >= 0 && l + pw + right <= w + 0.01f, "$more and $right beside $l"); assertTrue(l >= 0 && l + pw <= w + 0.01f && t >= 0 && t + stack <= h + 0.01f, "$w x $h $p $size: $l $t")
                val top = if (PopupGeometry.fromBottom(p)) h - t - card else t; val back = PopupGeometry.placeAt(l, top, w, h, pw, card); assertEquals(p.y, back.y, 0.03f); if (w - pw > 40) assertEquals(p.x, back.x, 0.04f) } }
        assertEquals(PopupPlace(0.5f, 0f), PopupGeometry.placeAt((411f - 330f) / 2 + 1, 9f, 411f, 860f, 330f, 62f))
        // Beside a donation there are only as many pop-ups as have room; none is ever drawn over it.
        for (wide in listOf(false, true)) for (size in PopupSize.entries) for ((w, h) in if (wide) listOf(640f to 320f, 830f to 387f) else listOf(320f to 540f, 411f to 860f, 1920f to 1040f)) for (y in 0..10) for (place in listOf(0f, 0.3f, 0.5f, 1f)) {
            val a = AlertConfig(popup = PopupConfig(size = size, upright = PopupPlace(0.5f, y / 10f), sideways = PopupPlace(0.5f, y / 10f)), donations = app.liverelay.core.donations.DonationLook(place = place)); val n = DonationGeometry.beside(a, wide, w, h); val card = PopupGeometry.card(wide, size)
            val (_, t) = PopupGeometry.offset(a.popup.place(wide), w, h, PopupGeometry.width(w, wide, size), card); val stack = n * card + (n - 1).coerceAtLeast(0) * PopupGeometry.GAP * size.scale; val top = DonationGeometry.top(a.donations, wide, h, size); val low = PopupGeometry.fromBottom(a.popup.place(wide)); assertTrue(n in 0..(if (wide) 2 else 3))
            if (n > 0) { val from = if (low) h - t - stack else t; val picture = 8f * size.scale; assertTrue(from + stack <= top + picture + 0.01f || from >= top + 60 * size.scale, "$w x $h $size y=$y place=$place: $n") } }
        fun room(wide: Boolean, w: Float, h: Float, place: Float = 0.3f) = DonationGeometry.beside(AlertConfig(donations = app.liverelay.core.donations.DonationLook(place = place)), wide, w, h)
        assertEquals(listOf(1, 2, 0), listOf(room(true, 830f, 387f), room(false, 411f, 860f), room(false, 411f, 860f, 0f)))
    }
    /** With LIVERELAY_TEST_SOUNDS=<folder> every file in it goes the way of a sound the streamer adds; the results are left in build/sounds. */
    @Test fun `sound files of any kind become usable alerts`() = runBlocking {
        val dir = Files.createTempDirectory("lr-snd").toFile(); val p = DesktopPlatform(dir) {}
        val f24 = File(dir, "a24.wav").apply { val n = 24_000; javax.sound.sampled.AudioSystem.write(javax.sound.sampled.AudioInputStream(ByteArray(n * 3) { i -> val v = (Math.sin(i / 3 / 10.0) * 4_000_000).toInt(); (v shr (8 * (i % 3))).toByte() }.inputStream(), javax.sound.sampled.AudioFormat(48_000f, 24, 1, true, false), n.toLong()), javax.sound.sampled.AudioFileFormat.Type.WAVE, this) }
        p.decode(f24).let { assertEquals(24_000, it.frames); assertTrue(it.samples.maxOf { s -> s.toInt() } in 14_000..17_000) }
        assertFailsWith<IllegalStateException> { p.decode(File(dir, "no.mp3").apply { writeText("this is not a sound at all, only text that pretends") }) }.let { println("SOUND refused: ${it.message}") }
        System.getenv("LIVERELAY_TEST_SOUNDS")?.let { from -> val out = File("build/sounds").apply { deleteRecursively() }; val lib = SoundLibrary(out); File(from).listFiles { x -> x.isFile && x.extension.lowercase() in listOf("mp3", "wav", "m4a", "mp4", "wma") }!!.forEach { x -> val t = System.nanoTime(); val raw = p.decode(x); val done = File(lib.add(x.name, raw).drop(5)); val r = Pcm.fromWav(done.readBytes()); println("SOUND ${x.name}: %.2f s -> %.2f s, ${r.rate} Hz, ${done.length() / 1024} KB, ${(System.nanoTime() - t) / 1_000_000} ms".format(raw.seconds, r.seconds))
                // Almost silent, but through the real sound card: it has to last as long as the clip does.
                val at = System.nanoTime(); p.play(SoundJob(AlertKind.GIFT, "file:${done.path}", 3, false, "")); val took = (System.nanoTime() - at) / 1e9; println("SOUND ${x.name} played in %.2f s".format(took)); assertTrue(took in r.seconds - 0.25..r.seconds + 2.0) } }
        if (System.getProperty("own.sounds") == null) assertTrue(p.starterSounds().isEmpty(), "a public build carries no sounds") else assertEquals(setOf(AlertKind.FOLLOW, AlertKind.GIFT), p.starterSounds().keys)
    }
    @Test fun `pairing code fits a QR code and can be read back`() {
        val code = app.liverelay.core.recovery.PairingOffer(app.liverelay.core.recovery.Crypto.b64(ByteArray(16) { it.toByte() }), ByteArray(32) { 7 }, 47655, listOf("192.168.1.20", "10.0.0.5"), "https://liverelay-relay.example.workers.dev", 0).code()
        val m = qrMatrix(code); val s = 6; val img = java.awt.image.BufferedImage(m.size * s, m.size * s, java.awt.image.BufferedImage.TYPE_INT_RGB); for (y in 0 until img.height) for (x in 0 until img.width) img.setRGB(x, y, if (m[y / s][x / s]) 0 else 0xFFFFFF)
        val px = IntArray(img.width * img.height).also { img.getRGB(0, 0, img.width, img.height, it, 0, img.width) }
        assertEquals(code, com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(img.width, img.height, px)))).text)
    }
}
