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
import app.liverelay.core.team.*
import app.liverelay.core.recovery.*
import app.liverelay.db.Donation
import app.liverelay.core.donations.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** Draws the pages that LOOK names, for looking at while the layouts are made. */
class LookTest {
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


    private class Box : DonationSource { override suspend fun listen(address: String, key: String, take: (String) -> Unit) { take("""{"t":"hello","now":5,"box":"b1","token":true,"last":null}"""); awaitCancellation() }
        override suspend fun setToken(address: String, key: String, token: String) {}; override suspend fun forget(address: String, key: String) {} }
    private suspend fun <T> step(name: String, f: suspend () -> T): T? = withTimeoutOrNull(8_000) { f() } ?: null.also { println("LOOK FAILED waiting for $name") }
    @Test fun look() = runBlocking { val want = System.getenv("LOOK") ?: return@runBlocking; val out = File(System.getProperty("renders") + "-look").apply { mkdirs() }; val thread = coroutineContext.minusKey(Job)
        val dir = Files.createTempDirectory("lr-look").toFile(); val real = DesktopPlatform(dir) {}; val room = "7412345678901234567"; val p = object : Platform by real { override val donations = Box(); override val connector: (() -> String?) -> LiveConnector = { Quiet(room) }; override suspend fun play(job: SoundJob) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val app = AppCore(p, scope); val now = System.currentTimeMillis(); val s = app.production.store
        if ("empty" !in want) { history(app, "7400000000000000001", now - 26 * 3_600_000, now - 24 * 3_600_000); s.setStatus("tt:7400000000000000001", "ENDED", now - 24 * 3_600_000); history(app, "7400000000000000002", now - 51 * 3_600_000, now - 50 * 3_600_000); s.setStatus("tt:7400000000000000002", "ENDED", now - 50 * 3_600_000); history(app, room, now - 90 * 60_000, now); app.start(); app.connect("streamer.demo"); step("connect") { app.monitorState.first { it.phase == Phase.CONNECTED } }
            val f = SimFactory(2); val mod = f.users[7].copy(badges = Badges(moderator = true, fanLevel = 23)); val mod2 = f.users[8].copy(badges = Badges(moderator = true)); val id = "tt:$room"; var t = now - 300_000
            fun say(who: SimUser, text: String) { t += 9_000; s.ingest(id, listOf(f.chat(who, text, t)), Normalizer("x")) }
            for (x in listOf("Danial 737373737 (2001)", "Siti 812345678 (2002)", "Hafiz 900112233 (2003)", "Mei Ling 655443322 (2004)", "Nama yang sangat panjang sekali 🎮 70809010 (2005)", "Sofea 556677889 (2006)", "Jun 432198767 (2007)", "Akim 111222333 (2008)")) say(mod, "!main $x"); app.setPlayer("111222333", PlayerState.DONE)
            say(mod2, "jangan spam ID ya"); say(mod, "next Hafiz, ready ye"); say(f.users[3], "abang main best harini"); say(f.users[4], "nak join boleh?"); say(mod2, "link donate ada dekat bio, sebelum hantar pastikan nama dan ID betul ya semua")
            val day = 86_400_000L; for ((n, v) in listOf(Vip("737373737", "Danial", until = Vips.endOf(21, now), addedAt = now - 8 * day), Vip("812345678", "Siti", matches = 3), Vip(name = "Farah ✨", until = Vips.endOf(9, now), addedAt = now - 20 * day, note = "dah bayar"), Vip(name = "Hafiz", matches = 1), Vip(name = "Kumar", until = Vips.endOf(0, now), addedAt = now - 29 * day), Vip(name = "Mira", matches = 0)).withIndex()) app.saveVip(v.copy(addedAt = if (v.addedAt > 0) v.addedAt else now - n))
            for (h in listOf("bos.agency", "a_very_long_username.24", "dato.amir")) { delay(3); app.addGuest(h) }; val book = AppCore::class.java.getDeclaredField("team").apply { isAccessible = true }; (book.get(app) as TeamBook).run { came("dato.amir", Came(now, "Dato Amir")); came("bos.agency", Came(now - 30 * 3_600_000L, "Bos Agency 👑")) }
            app.connectSociabuzz("https://relay.example.workers.dev", "streamer.demo"); fun add(n: Int, name: String, cents: Long, msg: String = "", cur: String = "MYR", media: String = "") = s.addDonation(Donation("k$n", now - n * 300_000, name, msg, cents, cur, 0, media))
            add(1, "Ali", 1_000, "Terbaik bang, main elok-elok!"); add(2, "Nama yang sangat panjang sekali 🎮", 2_550, "Semangat bang! Lepas ni main dengan saya pulak ye"); add(3, "Budi", 2_500_000, "Salam dari Jakarta", "IDR"); add(4, "Hafiz", 500, "lagi sekali", media = """[{"kind":"voice","url":"https://cdn.example/a.mp3"}]"""); add(5, "Mira", 500, "tengok video ni", media = """[{"kind":"video","url":"https://youtu.be/dQw4w9WgXcQ"}]"""); add(6, "Jun", 300, "gg"); add(7, "Sofea", 200); add(8, "Raj", 200, "")
            app.setLikeGoal(20_000, room, 0); scope.launch { app.snapshot.collect {} }; scope.launch { app.moderators.collect {} }; step("snapshot") { app.snapshot.first { it.gifters.size > 50 } }; step("moderators") { app.moderators.first { it.size > 3 } }?.let { app.highlight(it[3].event) } }
        println("LOOK ready after ${System.currentTimeMillis() - now} ms"); for (one in want.split(';')) { val (kind, pages, look) = one.split(':').let { Triple(it[0], it[1], it.getOrElse(2) { "light" }) }; app.saveSettings { it.copy(look = if ("dark" in look) Look.DARK else Look.LIGHT) }; delay(150)
            val m = Regex("""(\d+)x(\d+)(?:@([\d.]+))?(?:f([\d.]+))?""").find(kind)!!; val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt(); val d = m.groupValues[3].toFloatOrNull() ?: 1f; val font = m.groupValues[4].toFloatOrNull() ?: 1f; val small = "phone" in look
            for (page in pages.split(',')) { val (name, taps) = page.split('+').let { it[0] to it.drop(1).map { x -> x.split('/').map(String::toFloat) } }; val base = DesktopHost({ null }, dir).apply { painted = true }
                val host = object : UiHost by base { override val isPhone = small; override val popups = object : PopupHost { override val allowed = true; override fun askPermission() {}; override val turns = small; override val maxOpacity = 80 } }; app.goTo.value = null
                val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, font), coroutineContext = thread) { LrTheme(app, host) { if (!small) DesktopUi(start = Tab.valueOf(name)) else Box(Modifier.fillMaxSize()) { when (name) { "Dashboard" -> DashboardScreen({}, {}, {}, {}, {}); "Players" -> PlayersScreen(); "Viewers" -> ViewersScreen(PeopleView.ALL, PeopleView.entries) {}; "Gifts" -> ViewersScreen(PeopleView.GIFTS, PeopleView.entries) {}; "Taps" -> ViewersScreen(PeopleView.TAPS, PeopleView.entries) {}; "Guests" -> GuestsScreen(); "Sociabuzz" -> SociabuzzScreen(); "Activity" -> ActivityScreen(); "Sessions" -> SessionsScreen {}; "Analytics" -> AnalyticsScreen(); "Recovery" -> RecoveryScreen(); "Alerts" -> AlertsScreen(); "Updates" -> UpdatesScreen(); "Testing" -> TestingScreen(); "Diagnostics" -> DiagnosticsScreen(); "Data" -> Scrolling { AboutSection(); LookSection(); DataSettings() }; "Card" -> ViewerCard(app.snapshot.value.gifters[1].user_id, null) } } } }
                try { var t = 0L; suspend fun run(n: Int) = repeat(n) { scene.render(t); t += 100_000_000; delay(45) }
                    run(10); for (x in taps) { val at = Offset((if (x[0] < 0) w + x[0] else x[0]) * d, x[1] * d); for (e in listOf(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventType.Release)) scene.sendPointerEvent(e, at, button = androidx.compose.ui.input.pointer.PointerButton.Primary); run(8) }
                    if ("glass" in look) { base.painted = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(2) }; File(out, "${if (small) "p" else "d"}$w-$name${taps.joinToString("") { "-" + it.joinToString("x") { v -> v.toInt().toString() } }}${if ("dark" in look) "-dark" else ""}${if (font != 1f) "-f$font" else ""}.png").writeBytes(scene.render(t).encodeToData()!!.bytes) } catch (e: Throwable) { println("LOOK FAILED $page $kind: $e"); e.printStackTrace() } finally { scene.close(); app.personCard.value = null } } }
        println("LOOK done after ${System.currentTimeMillis() - now} ms"); scope.cancel() }
}
