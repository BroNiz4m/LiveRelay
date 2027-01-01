package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.players.PlayerQueue
import app.liverelay.core.recovery.ChatState
import app.liverelay.core.recovery.RelayDialer
import app.liverelay.core.sim.*
import app.liverelay.core.update.*
import app.liverelay.jdbc.JdbcStores
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

class AppCoreTest {
    private class FakePlatform(override val version: String = "1.0.0", override val dataDir: File = Files.createTempDirectory("lr-app").toFile(), val live: LiveConnector = SimConnector(20.0), override val installerAsksFirst: Boolean = false, override val name: String = "android", override val isHost: Boolean = false, override val deviceName: String = "Test") : Platform {
        val played = CopyOnWriteArrayList<SoundJob>(); val open = CopyOnWriteArrayList<app.liverelay.core.store.LiveStore>()
        @Volatile override var popupsSeen = true; val told = CopyOnWriteArrayList<String>(); @Volatile var open2: (() -> Unit)? = null; override fun announceVersion(m: Manifest, open: () -> Unit) { told += m.version; open2 = open }
        val box = FakeSociabuzz(); override val donations: app.liverelay.core.donations.DonationSource get() = box
        override val relay: RelayDialer? = null; override val updateUrl = ""; override val updateKey = ""
        override val connector = { _: () -> String? -> live }
        override fun openStore(mode: Mode, fileName: String) = JdbcStores.open(File(dataDir, fileName), mode, "dev", version).also { open += it }
        override fun asset(m: Manifest) = m.android; var packed: Map<AlertKind, ByteArray> = emptyMap(); override fun starterSounds() = packed; @Volatile var slow = 20L; val stopped = java.util.concurrent.atomic.AtomicInteger(); val streamed = CopyOnWriteArrayList<String>(); override suspend fun play(job: SoundJob) { played += job; try { delay(slow) } catch (e: CancellationException) { stopped.incrementAndGet(); throw e } }; override suspend fun stream(url: String, volume: Int) { streamed += url; delay(slow) }; override var showsVideo = false; val installs = CopyOnWriteArrayList<String>(); val announced = CopyOnWriteArrayList<String>(); @Volatile var announces = false
        override fun announceUpdate(m: Manifest) = announces.also { if (it) announced += m.version }; override suspend fun install(file: File, m: Manifest): String? { installs += m.version; return null }
    }
    private fun app(p: FakePlatform = FakePlatform(), block: suspend CoroutineScope.(AppCore, FakePlatform) -> Unit) = runBlocking<Unit> { withTimeout(40_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try { block(AppCore(p, s).also { it.start() }, p) } finally { s.cancel() } } }

    @Test fun `an interrupted phone restores recent chat while lookup is pending and clears on offline`() = runBlocking<Unit> {
        withTimeout(20_000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val answer = CompletableDeferred<Lookup>()
            val slow = object : LiveConnector by SimConnector(0.0) {
                override suspend fun lookup(username: String) = answer.await()
            }
            try {
                val phone = AppCore(FakePlatform(live = slow), scope)
                val store = phone.production.store
                val id = store.openSession("12345", "streamer")
                val f = SimFactory(8)
                store.ingest(id, listOf(f.chat(f.users[2], "recent")), app.liverelay.core.proto.Normalizer("dev"))
                store.openSpan(id, System.currentTimeMillis())
                store.putSetting(Monitor.INTENT, "streamer")
                phone.setChat(true)
                phone.chatOn.first { it }
                phone.start()
                phone.monitorState.first { it.phase == Phase.CHECKING }
                phone.chat.first { it?.lines?.singleOrNull()?.text == "recent" }
                answer.complete(Lookup.NotLive)
                phone.chat.first { it == null }
            } finally { scope.cancel() }
        }
    }

    @Test fun `built-in checks pass and leave no files`() = app { a, p ->
        for ((name, _) in a.selfTests.names) { val r = a.selfTests.run(name); println("SELFTEST ${r.name} ${r.ms}ms ${r.steps.joinToString { it.text + "=" + it.actual }}"); assertTrue(r.ok, "$r") }
        assertTrue(p.dataDir.list()!!.none { it.startsWith("selftest") })
    }
    private val wav = Pcm(ShortArray(9_600) { if (it < 2_000) 0 else (Math.sin(it / 9.0) * 9_000).toInt().toShort() }, 48_000, 1).wav()
    @Test fun `packed sounds are used once, and what the streamer chose stays`() {
        val dir = Files.createTempDirectory("lr-app").toFile(); val p = FakePlatform(dataDir = dir).apply { packed = mapOf(AlertKind.FOLLOW to wav, AlertKind.GIFT to wav) }
        app(p) { a, _ -> a.settings.first { it.alerts.follow.sound.isNotEmpty() && it.alerts.gift.sound.isNotEmpty() }; while (a.sounds.value.size < 3) delay(20); assertTrue(a.settings.value.alerts.donation.sound.isNotEmpty(), "every build has the chime"); a.deleteSound(a.settings.value.alerts.gift.sound); assertEquals("", a.settings.value.alerts.gift.sound)
            val f = File(dir, "horn.wav").apply { writeBytes(wav) }; val s = a.addSound("horn.wav", f); a.saveAlerts { it.withSound(AlertKind.SUBSCRIBE, s) }; delay(300) }
        p.open.forEach { it.close() }
        app(FakePlatform(dataDir = dir).apply { packed = mapOf(AlertKind.FOLLOW to wav, AlertKind.GIFT to wav, AlertKind.BIG_GIFT to wav) }) { a, _ -> a.settings.first { it.alerts.bigGift.sound.isNotEmpty() }; assertEquals("", a.settings.value.alerts.gift.sound); assertTrue(a.settings.value.alerts.isOn(AlertKind.SUBSCRIBE)); assertEquals(4, a.sounds.value.size) }
    }
    @Test fun `trying an alert shows and plays it and stores nothing`() = app { a, p ->
        val s = a.addSound("bell.wav", File(p.dataDir, "bell.wav").apply { writeBytes(wav) }); a.previewAlert(AlertKind.SUPER_FAN, AlertRule(enabled = false, sound = s)); val c = a.popups.first { it.isNotEmpty() }.single(); assertEquals(AlertKind.SUPER_FAN, c.kind); while (p.played.isEmpty()) delay(20)
        a.testing.first { !it }; a.saveAlerts { it.withSound(AlertKind.GIFT, s).withSound(AlertKind.FOLLOW, s) }; p.played.clear(); a.previewRush(); val names = HashSet<String>(); withTimeoutOrNull(9_500) { a.popups.collect { l -> names += l.map { it.name } } }
        assertEquals(setOf("Ali", "Siti", "Farah", "Daniel"), names); assertEquals(4, p.played.size); assertEquals(0, a.production.store.read { it.eventCount().executeAsOne() }); assertEquals(0, a.production.store.read { it.recentDeliveries(10).executeAsList() }.size)
    }
    @Test fun `S23 simulation never reaches the production database`() = app { a, p ->
        val s = a.addSound("bell.wav", File(p.dataDir, "bell.wav").apply { writeBytes(wav) }); a.saveAlerts { it.withSound(AlertKind.GIFT, s).withSound(AlertKind.BIG_GIFT, s) }; a.startSimulation(60.0); val snap = a.snapshot.first { (it.stats?.giftCount ?: 0) > 5 }; assertEquals(Mode.SIMULATION, snap.mode); assertTrue(snap.session!!.id.startsWith("sim:"))
        while (p.played.isEmpty()) delay(20); assertTrue(a.popups.first { it.isNotEmpty() }.all { it.simulated })
        a.inject { listOf(gift(users[0], SimFactory.LION)) }; a.snapshot.first { s -> s.gifters.any { it.total_coins >= 29_999 } }
        assertEquals(0, a.production.store.sessions().size); assertEquals(0, a.production.store.read { it.eventCount().executeAsOne() })
        a.switchMode(Mode.PRODUCTION); assertNull(a.snapshot.first { it.mode == Mode.PRODUCTION }.session); a.monitorState.first { it.phase == Phase.IDLE }
    }
    @Test fun `VIPs go first, are counted by hand and survive a restart`() {
        val dir = Files.createTempDirectory("lr-app").toFile(); val p = FakePlatform(dataDir = dir); val hour = 3_600_000L
        app(p) { a, _ -> val s = a.production.store; val id = s.openSession("7400000000000000009", "streamer"); fun add(n: String, g: String) = s.addPlayers(id, listOf(app.liverelay.core.players.PlayerCommand.Add(n, g)))
            fun order(l: app.liverelay.core.players.PlayerList) = l.waiting.map { it.name }
            fun who(n: String) = a.vips.value.first { it.name == n }
            add("Ali", "111111111"); add("Siti", "222222222"); add("Farah", "333333333"); a.players.first { it.waiting.size == 3 }; assertEquals(listOf("Ali", "Siti", "Farah"), order(a.players.value))
            a.saveVip(app.liverelay.core.players.Vip(name = "farah", matches = 2)); assertEquals(listOf("Farah", "Ali", "Siti"), order(a.players.first { it.vips.size == 1 }))
            add("Mei", "444444444"); a.saveVip(app.liverelay.core.players.Vip("444444444", "Mei", until = System.currentTimeMillis() + hour)); assertEquals(listOf("Farah", "Mei", "Ali", "Siti"), order(a.players.first { it.vips.size == 2 && it.waiting.size == 4 }), "VIPs among themselves in the order they came")
            a.saveVip(app.liverelay.core.players.Vip("222222222", "Siti", until = s.session(id)!!.first_monitored - 1)); delay(200); assertNull(a.players.value.vips["222222222"], "ended before this LIVE")
            a.saveVip(app.liverelay.core.players.Vip(name = "SITI", until = s.session(id)!!.first_monitored + 1)); assertEquals(3, a.vips.value.size, "the same person is replaced"); a.players.first { it.vips.size == 3 }   // the last day ended during this LIVE
            a.useVipMatch(who("farah").id); assertEquals(1, who("farah").matches); repeat(3) { a.useVipMatch(who("farah").id) }; assertEquals(0, who("farah").matches); assertEquals(listOf("Siti", "Mei", "Ali", "Farah"), order(a.players.first { "333333333" !in it.vips }))
            a.saveVip(who("Mei").copy(name = "Mei baru", until = null, matches = 5)); assertEquals(3, a.vips.value.size); assertEquals("Mei baru", a.players.first { l -> l.vips["444444444"]?.name == "Mei baru" }.vips["444444444"]!!.name, "an ID that was stored still counts"); a.removeVip(who("SITI").id); s.deleteAllSessions(); delay(300) }
        p.open.forEach { it.close() }
        app(FakePlatform(dataDir = dir)) { a, _ -> assertEquals(listOf("Mei baru" to 5, "farah" to 0), a.vips.value.map { it.name to it.matches }) }
    }
    @Test fun `a moderator's comment fills the player list and shows a silent pop-up, for that LIVE only`() = app { a, p ->
        a.startSimulation(2.0); a.monitorState.first { it.phase == Phase.CONNECTED }; a.players.first { it.sessionId != null }; assertTrue(a.players.value.waiting.isEmpty())
        a.inject { listOf(chat(users[1], "!main Viewer 111111111"), chat(users[7], "!main Akim 737373737")) }
        fun queue(l: List<AlertCard>) = l.firstOrNull { it.kind == AlertKind.PLAYER }?.queue
        suspend fun shown(f: (PlayerQueue) -> Boolean) = queue(a.popups.first { l -> queue(l)?.let(f) == true })!!
        // A fight may have pushed the queue aside before it could be read. It comes back by itself then, and a question in between is not answered twice.
        suspend fun ask(): PlayerQueue { while (true) { a.inject { listOf(chat(users[20], "lepas ni sape bang")) }; withTimeoutOrNull(2_000) { shown { it.asked } }?.let { return it } } }
        assertEquals("Akim" to "is next", shown { true }.news); assertEquals(listOf("737373737"), a.players.first { it.waiting.isNotEmpty() }.waiting.map { it.game_id })
        a.inject { listOf(chat(users[7], "!main Raj 939393939")) }; assertEquals("Raj" to "is number 2", shown { it.now.size == 2 }.news); a.popups.first { queue(it) == null }; assertEquals(listOf("Akim", "Raj"), ask().now.map { it.name })
        a.setPlayer("737373737", app.liverelay.core.players.PlayerState.DONE); assertEquals("Raj" to "is next", shown { it.now.size == 1 }.news); a.setPlayer("939393939", app.liverelay.core.players.PlayerState.DONE); a.popups.first { queue(it) == null }; a.players.first { it.done.size == 2 && it.waiting.isEmpty() }
        assertTrue(a.allowHelper("@Sim_User_1")); assertEquals(listOf("111111111"), a.players.first { it.waiting.isNotEmpty() }.waiting.map { it.game_id }); assertFalse(a.allowHelper("not a name")); a.addPlayers(app.liverelay.core.players.PlayerCommands.read("Mei 515151515")); a.players.first { it.waiting.size == 2 }
        a.switchMode(Mode.PRODUCTION); assertNull(a.players.first { it.sessionId == null }.sessionId); assertEquals(0, a.production.store.sessions().size); assertTrue(p.played.isEmpty())
        a.saveAlerts { it.copy(player = AlertRule(enabled = false)) }; a.previewAlert(AlertKind.PLAYER); assertEquals(AlertKind.PLAYER, a.popups.first { l -> l.any { it.kind == AlertKind.PLAYER && !it.simulated } }.first { !it.simulated }.kind)
        a.popupsInTheWay.value = true; assertTrue(a.popups.first { it.isEmpty() }.isEmpty()); a.popupsInTheWay.value = false; a.popups.first { it.isNotEmpty() }
    }
    @Test fun `diagnostics reach a paired app only when switched on, and hold no names`() = app { a, _ ->
        a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; assertNull(a.beat().report)
        a.saveSettings { it.copy(shareDiagnostics = true) }; val r = a.beat().report!!; assertTrue("Events per second" in r); assertTrue(r.values.none { "streamer" in it }, "$r")
    }
    @Test fun `settings and monitoring survive a restart`() {
        val dir = Files.createTempDirectory("lr-app").toFile(); val p = FakePlatform(dataDir = dir)
        app(p) { a, _ -> a.saveSettings { it.copy(apiKey = "k", rawDays = 3) }; a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; delay(300); assertTrue("k=" !in a.debugReport()) }
        p.open.forEach { it.close() }
        app(FakePlatform("1.0.1", dir)) { a, _ -> assertEquals(3, a.settings.value.rawDays); assertEquals("streamer", a.monitorState.first { it.phase == Phase.CONNECTED }.username); assertEquals("INTERRUPTED", a.production.store.sessions().last().let { s -> a.production.store.spans(s.id).first().end_reason }); a.disconnect(); a.monitorState.first { it.phase == Phase.IDLE } }
    }
    @Test fun `a moderator brings a comment onto the screen, a viewer does not`() = app { a, _ ->
        a.startSimulation(0.5); a.monitorState.first { it.phase == Phase.CONNECTED }; fun name(n: Int) = app.liverelay.core.sim.SimFactory(1).users[n].nickname
        val card = a.comments.card
        a.inject { listOf(chat(users[20], "bang kalau mvp dapat main lagi kan bang"), chat(users[20], "haha"), chat(users[21], "@${name(20)} !show")) }; delay(900); assertNull(card.value); assertNull(a.highlighted.value)
        a.inject { listOf(chat(users[7], "@${name(20)} !show")) }; val c = card.first { it != null }!!; assertEquals("haha", c.text); assertEquals(name(20), c.name); assertTrue(c.simulated)
        a.inject { listOf(chat(users[7], "!hide")) }; card.first { it == null }; a.inject { listOf(chat(users[7], "@${name(20)} !show mvp")) }; val e = a.highlighted.first { it?.comment != null }!!.comment!!; assertEquals("bang kalau mvp dapat main lagi kan bang", card.first { it != null }!!.text)
        a.comments.close(); a.inject { listOf(chat(users[7], "@${name(20)} !show piano")) }; a.highlighted.first { it != null && it.comment == null }; assertNull(card.value)
        val code = a.highlightCode(e); assertTrue(Regex("!show \\d{4,8}").matches(code), code); a.inject { listOf(chat(users[7], code)) }; assertEquals(e.text, card.first { it != null }!!.text); a.comments.clear()
        a.saveAlerts { it.copy(comment = it.comment.copy(enabled = false)) }; a.inject { listOf(chat(users[7], "@${name(20)} !show")) }; assertEquals("haha", a.highlighted.first { it?.comment?.text == "haha" }!!.comment!!.text); assertNull(card.value)
        assertEquals(0, a.production.store.read { it.eventCount().executeAsOne() })
    }
    @Test fun `the Highlight button reaches the paired phone without the chat, as often as wanted`() = runBlocking<Unit> { withTimeout(40_000) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try {
            val lp = SimConnector(0.0, seed = 5); val lc = SimConnector(0.0, seed = 5); val pp = FakePlatform(live = lp, deviceName = "Redmi"); val pc0 = FakePlatform(live = lc, name = "windows", isHost = true, deviceName = "MY-PC")
            val phone = AppCore(pp, s).also { it.start() }; val pc = AppCore(pc0, s).also { it.start() }; phone.connect("@streamer"); pc.connect("@streamer"); phone.monitorState.first { it.phase == Phase.CONNECTED }; pc.monitorState.first { it.phase == Phase.CONNECTED }
            val f = SimFactory(5, 7_000_000_000_000_000_005L); val one = f.chat(f.users[20], "bang nak main boleh"); lp.inject(listOf(one)); lc.inject(listOf(one, f.chat(f.users[21], "phone tak dapat komen ni")))
            pc.snapshot.first { (it.activity.count { a -> a.event.type == EventType.CHAT }) == 2 }; val said = pc.production.store.comments(pc.monitorState.value.roomId!!, 10); val e = said.first { it.text!!.startsWith("bang") }; val missed = said.first { it.text!!.startsWith("phone") }; val card = phone.comments.card
            // Nobody is paired yet: the code for the chat.
            pc.highlight(e); val code = pc.highlighting.first { it != null }!!; assertEquals(e.key, code.comment.key); assertNull(code.note); assertNull(card.value); pc.highlighting.value = null
            assertEquals("MY-PC", phone.peers.accept(listening(pc).offer().copy(hosts = listOf("127.0.0.1")).code())); pc.peers.peers.first { l -> l.any { it.online } }
            val began = System.nanoTime(); pc.highlight(e); assertEquals("bang nak main boleh", card.first { it != null }!!.text); println("DIRECT highlight on the phone after ${(System.nanoTime() - began) / 1_000_000} ms"); assertTrue(pc.notice.first { it?.text?.contains("Redmi") == true } != null); assertNull(pc.highlighting.value); assertNull(pc.comments.card.value, "not on the computer"); assertEquals(e.key, pc.highlighted.value!!.comment!!.key); assertEquals(e.key, phone.highlighted.value!!.comment!!.key)
            repeat(3) { phone.comments.close(); assertNull(card.value); pc.highlight(e); assertEquals(e.key, card.first { it != null }!!.id) }
            phone.comments.close(); pc.highlight(missed); val c = card.first { it != null }!!; assertEquals("phone tak dapat komen ni", c.text); assertEquals(f.users[21].nickname, c.name); assertEquals(1, phone.production.store.comments(phone.monitorState.value.roomId!!, 10).size, "shown, but not stored as if this phone had received it"); phone.comments.clear()
            // Whatever keeps it away from the phone is said, and the code is there at once.
            suspend fun refused(part: String) { pc.highlight(e); val n = pc.highlighting.first { it != null }!!.note; assertTrue(n?.contains(part) == true, "$n"); assertNull(card.value); pc.highlighting.value = null }
            pp.popupsSeen = false; refused("not allowed"); pp.popupsSeen = true; phone.saveAlerts { it.copy(comment = it.comment.copy(enabled = false)) }; refused("switched off on Redmi"); phone.saveAlerts { it.copy(comment = it.comment.copy(enabled = true)) }
            phone.disconnect(); phone.monitorState.first { !it.recording }; refused("not recording this LIVE"); phone.peers.stop(); pc.peers.peers.first { l -> l.none { it.online } }; refused("not connected")
            assertEquals(0, pc.production.store.read { it.recentDeliveries(50).executeAsList() }.count { d -> AlertKind.ARRIVALS.none { it.name == d.kind } }, "a highlight is no alert")
        } finally { s.cancel() } } }
    @Test fun `paired announcements and missing chat on an otherwise connected phone`() = runBlocking<Unit> { withTimeout(40_000) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val mobile = SimConnector(0.0, seed = 5)
            val desktop = SimConnector(0.0, seed = 5)
            val phone = AppCore(FakePlatform(live = mobile), s).also { it.start() }
            val pc = AppCore(FakePlatform(live = desktop, name = "windows", isHost = true), s).also { it.start() }
            phone.peers.accept(listening(pc).offer().copy(hosts = listOf("127.0.0.1")).code())
            val text = Announcement("Next game at 9 🎮", colour = 2).moved(true, PopupPlace(.3f, .8f))
            assertFalse(phone.announcement.value.visible)
            pc.announce(text)
            phone.announcement.first { it == text }
            val drag = AnnouncementDrag(false, text.upright, 30f, 20f, 8)
            drag.move(430f, 2000f, 800, 1300)
            val edited = text.copy(text = "W 1\nL 2")
            pc.announce(edited)
            phone.announcement.first { it == edited }
            phone.moveAnnouncement(drag)
            val moved = pc.announcement.first { it.upright == PopupPlace(1f, 1f) }
            assertEquals(edited.copy(upright = PopupPlace(1f, 1f)), moved)
            val landscape = AnnouncementDrag(true, moved.sideways, 900f, 120f, 8)
            landscape.move(50f, 120f, 1200, 500)
            phone.moveAnnouncement(landscape)
            pc.announcement.first { it == moved.copy(sideways = PopupPlace(0f, .8f)) }
            phone.announce(phone.announcement.value.copy(enabled = false))
            val hidden = pc.announcement.first { !it.enabled }
            assertFalse(hidden.visible)
            assertEquals(edited.text, hidden.text)
            assertNotEquals(hidden.upright, hidden.sideways)
            pc.announce(Announcement())
            phone.announcement.first { it.text.isEmpty() }
            pc.setChat(true)
            phone.chatOn.first { it }
            for (a in listOf(pc, phone)) {
                a.connect("@streamer")
                a.monitorState.first { it.phase == Phase.CONNECTED }
            }
            pc.peers.peers.first { list -> list.any { it.health?.beat?.chat == ChatState.SHOWN.name } }
            val f = SimFactory(5, 7_000_000_000_000_000_005L)
            val plain = f.chat(f.users[187], "hello 🎮")
            desktop.inject(listOf(plain, f.chat(f.users[187], "hello 🎮"), f.chat(f.users[2], "!show"),
                f.gift(f.users[23], SimFactory.ROSE, 1, false, 901), f.gift(f.users[23], SimFactory.ROSE, 3, true, 901)))
            val view = phone.chat.first { v -> v?.lines?.any { it.gift?.count == 3L } == true }!!
            assertEquals(listOf("hello 🎮", ""), view.lines.map { it.text })
            assertEquals(2, view.lines.first().repetitions)
            mobile.inject(listOf(plain))
            val room = phone.monitorState.value.roomId!!
            while (phone.production.store.comments(room, 10).size < 2) delay(100)
            assertEquals(listOf("hello 🎮", "hello 🎮"), phone.production.store.comments(room, 10).map { it.text })
            assertEquals(2, phone.chat.value!!.lines.size)
            assertEquals(2, phone.chat.value!!.lines.first().repetitions)
            assertNull(phone.comments.card.value)
            phone.peers.stop()
            pc.peers.peers.first { peers -> peers.none { it.online } }
            desktop.inject(listOf(f.chat(f.users[80], "during gap"), f.gift(f.users[23], SimFactory.ROSE, 4, true, 902)))
            while (pc.production.store.comments(room, 10).none { it.text == "during gap" }) delay(100)
            phone.peers.start() // App restarted. Use the stored pairing, without a new invitation.
            val caughtUp = phone.chat.first { v -> v?.lines?.any { it.gift?.count == 4L } == true }!!
            assertEquals(1, caughtUp.lines.count { it.text == "during gap" })
            assertEquals(4, caughtUp.lines.size)
            assertEquals(1, caughtUp.lines.count { it.gift?.count == 3L })
        } finally { s.cancel() }
    } }

    @Test fun `the switch on the computer puts comments on the phone, and the computer sees what became of it`() = runBlocking<Unit> { withTimeout(40_000) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try {
            val lp = SimConnector(0.0, seed = 5); val pp = FakePlatform(live = lp, deviceName = "Redmi"); val phone = AppCore(pp, s).also { it.start() }; val pc = AppCore(FakePlatform(live = SimConnector(0.0, seed = 5), name = "windows", isHost = true, deviceName = "MY-PC"), s).also { it.start() }
            phone.peers.accept(listening(pc).offer().copy(hosts = listOf("127.0.0.1")).code()); suspend fun there(c: ChatState) { pc.peers.peers.first { l -> l.any { it.online && it.health?.beat?.chat == c.name } } }
            phone.reportProcessExit("Low memory", 1_000, 31_000)
            assertFalse(phone.chatOn.value); there(ChatState.OFF); assertNull(phone.chat.value); pc.setChat(true); phone.chatOn.first { it }; there(ChatState.WAITING); assertNull(phone.chat.value, "no LIVE yet")
            assertNull(pc.peers.peers.value.first().health?.beat?.report)
            phone.saveSettings { it.copy(shareDiagnostics = true) }
            phone.peers.beatNow()
            pc.peers.peers.first { peers -> peers.any { it.health?.beat?.report?.get("Android exit")?.contains("Low memory · restart after 30s") == true } }
            // A LIVE begins: what was just said is there, and only on the phone.
            phone.connect("@streamer"); phone.monitorState.first { it.phase == Phase.CONNECTED }; there(ChatState.SHOWN); val f = SimFactory(5, 7_000_000_000_000_000_005L); lp.inject(f.users.drop(20).take(6).mapIndexed { i, u -> f.chat(u, "komen $i") })
            assertEquals(listOf("komen 2", "komen 3", "komen 4", "komen 5"), phone.chat.first { it?.lines?.lastOrNull()?.text == "komen 5" }!!.lines.map { it.text }); assertNull(pc.chat.value)
            // The streamer folds them; off and on again brings them back in full.
            phone.foldChat(true); there(ChatState.FOLDED); assertTrue(pc.chatOn.value); val began = System.nanoTime(); pc.setChat(false); phone.chat.first { it == null }; println("COMMENTS off on the phone after ${(System.nanoTime() - began) / 1_000_000} ms"); there(ChatState.OFF); pc.setChat(true); assertEquals("komen 5", phone.chat.first { it != null && !it.folded }!!.lines.last().text); there(ChatState.SHOWN)
            // The streamer has the same switch, and what the phone does not allow is said.
            phone.setChat(false); pc.chatOn.first { !it }; pp.popupsSeen = false; phone.setChat(true); pc.chatOn.first { it }; there(ChatState.FORBIDDEN); pp.popupsSeen = true; phone.peers.stop(); pc.peers.peers.first { l -> l.none { it.online } }; pc.setChat(false); assertNotNull(phone.chat.value, "without a connection the phone keeps what it has")
            phone.disconnect(); phone.chat.first { it == null }; assertTrue(phone.chatOn.value, "remembered for the next LIVE")
        } finally { s.cancel() } } }
    @Test fun `commands are found while a thousand people write at once`() = app(FakePlatform(live = SimConnector(0.0))) { a, p ->
        a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; val live = p.live as SimConnector; var n = 0; val waits = ArrayList<Long>()
        // 1,000 comments a second for eight seconds; a moderator writes in the middle of them.
        fun crowd(f: SimFactory, extra: List<RawMessage> = emptyList()): List<RawMessage> { val l = List(200) { f.chat(f.users[100 + (n * 7919) % 1_000], "komen ${n++} mvp bang"); }; return l.take(120) + extra + l.drop(120) }
        live.make { listOf(chat(users[60], "soalan paling awal")) }; delay(400)
        for (i in 0 until 40) { live.make { crowd(this, when (i % 8) { 2 -> listOf(chat(users[61], "sasaran $i")); 4 -> listOf(chat(users[7], "@${users[61].nickname} !show sasaran")); 6 -> listOf(chat(users[7], "!main Pemain$i ${737_000_000 + i}")); else -> emptyList() }) }
            if (i % 8 == 4) { val t = System.nanoTime(); a.highlighted.first { it?.comment?.text == "sasaran ${i - 2}" }; waits += (System.nanoTime() - t) / 1_000_000 } else delay(190) }
        a.players.first { it.waiting.size == 5 }; val early = System.nanoTime(); live.make { listOf(chat(users[7], "@${users[60].nickname} !show")) }; a.highlighted.first { it?.comment?.text == "soalan paling awal" }; val far = (System.nanoTime() - early) / 1_000_000
        val stored = a.production.store.stats(a.production.store.sessions().single().id); val all = a.production.store.read { it.eventCount().executeAsOne() }; println("CROWD stored=$all of ${n + 17} !show after $waits ms, $n comments back after $far ms"); assertEquals(n + 17L, all, "$stored"); assertTrue(waits.max() < 3_000, "$waits"); assertTrue(far < 6_000)
    }
    @Test fun `the card Moderators holds what moderators write, and nothing else`() = app(FakePlatform(live = SimConnector(0.0))) { a, p ->
        a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; val live = p.live as SimConnector
        live.make { listOf(chat(users[7], "jom semua"), chat(users[30], "hai mod"), chat(users[7], "!main Akim 737373737"), chat(users[7], "!hide"), chat(users[7], "", stickers = listOf(1, 2)), chat(users[31], "", stickers = listOf(3))) }
        fun said(l: List<app.liverelay.core.store.LiveStore.Activity>) = l.map { it.event.text ?: it.event.stickers!!.joinToString { s -> s.id.takeLast(1) } }
        assertEquals(listOf("1, 2", "jom semua"), said(a.moderators.first { it.size == 2 })); assertEquals("https://p16-webcast.tiktokcdn.com/sticker-1.webp", a.moderators.value[0].event.stickers!![0].url)
        // Somebody the streamer lets act as a moderator counts too, also for what was written before; another LIVE has its own.
        val name = SimFactory(1).users[30].handle; assertTrue(a.allowHelper(name)); assertEquals(listOf("1, 2", "hai mod", "jom semua"), said(a.moderators.first { it.size == 3 })); live.make { listOf(chat(users[7], "lagi satu")) }; assertEquals("lagi satu", a.moderators.first { it.size == 4 }[0].event.text)
        val old = a.production.store.openSession("7400000000000000009", "earlier"); a.viewing.value = old; assertTrue(a.moderators.first { it.isEmpty() }.isEmpty())
    }
    @Test fun `a comment made of stickers can be highlighted, and a button replaces what is shown at once`() = app { a, _ ->
        a.startSimulation(0.5); a.monitorState.first { it.phase == Phase.CONNECTED }; val card = a.comments.card; fun name(n: Int) = SimFactory(1).users[n].nickname
        a.inject { listOf(chat(users[20], "", stickers = listOf(4, 5)), chat(users[21], "hai")) }; delay(400); a.inject { listOf(chat(users[7], "@${name(20)} !show")) }; val c = card.first { it != null }!!; assertEquals("", c.text); assertEquals(2, c.stickers.size)
        val e = a.highlighted.value!!.comment!!; val code = a.highlightCode(e); a.comments.clear(); a.inject { listOf(chat(users[7], code)) }; assertEquals(c.id, card.first { it != null }!!.id)
        // On the streamer's phone the button shows it here. Pressing another comment does not wait, and one can come again as often as wanted.
        val hai = a.lane.value.store.comments(e.roomId, 20).first { it.text == "hai" }; repeat(3) { a.highlight(hai).join(); assertEquals("hai", card.value!!.text); a.highlight(e).join(); assertEquals(c.id, card.value!!.id) }; assertNull(a.highlighting.value); assertEquals("Shown on this phone", a.notice.value!!.text)
    }
    @Test fun `after a LIVE the pages are empty, and it is found in Sessions`() = app(FakePlatform(live = SimConnector(0.0))) { a, p ->
        a.saveSettings { it.copy(waitForLive = false) }; a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; val live = p.live as SimConnector; assertNull(a.endedLive.value); live.make { listOf(gift(users[1], SimFactory.LION), chat(users[7], "!main Akim 737373737")) }; a.snapshot.first { it.gifters.isNotEmpty() }; a.players.first { it.waiting.size == 1 }
        // Stopping by hand while the LIVE goes on changes nothing on the pages.
        a.disconnect(); a.monitorState.first { it.phase == Phase.IDLE }; delay(1_500); assertNotNull(a.snapshot.first { it.loaded }.session); assertNull(a.endedLive.first()); a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }
        p.end(); a.monitorState.first { it.phase == Phase.ENDED }; assertNull(a.snapshot.first { it.loaded && it.session == null }.session); val l = a.players.first { it.sessionId == null }; assertTrue(l.waiting.isEmpty()); assertEquals("Akim", l.earlier.single().name); val told = a.endedLive.first { it != null }!!; assertEquals("streamer", told.session.streamer_handle); assertTrue(told.gaps >= 1, "it was stopped for a moment")
        a.viewing.value = told.session.id; assertEquals(1, a.snapshot.first { it.session != null }.gifters.size); a.players.first { it.waiting.size == 1 }; a.endedLive.first { it == null }; a.viewing.value = null; a.snapshot.first { it.loaded && it.session == null }; a.endedSeen(told.session.id); assertNull(a.endedLive.first { it == null }); assertEquals(1, a.production.store.sessions().size)
    }
    private class Asked(val sim: SimConnector = SimConnector(0.0)) : LiveConnector by sim { @Volatile var answer: Lookup? = null; val times = java.util.concurrent.atomic.AtomicInteger(); override suspend fun lookup(username: String): Lookup { times.incrementAndGet(); return answer ?: sim.lookup(username) } }
    @Test fun `after Stop the clock stands still, and the pages become empty once TikTok says that the LIVE is over`() { val live = Asked(); app(FakePlatform(live = live)) { a, _ ->
        a.saveSettings { it.copy(waitForLive = false) }; a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; live.sim.make { listOf(gift(users[1], SimFactory.LION)) }; val on = a.snapshot.first { it.recording && it.gifters.isNotEmpty() }; assertNull(on.until); assertNull(a.missedLive.first())
        launch { a.missedLive.collect { } }.let { looking ->
            a.disconnect(); val s = a.snapshot.first { it.loaded && !it.recording }; val stopped = s.until!!; assertTrue(System.currentTimeMillis() - stopped in 0..5_000); assertNull(a.endedLive.first())
            val m = a.missedLive.first { it != null }!!; assertEquals("streamer", m.session.streamer_handle); assertEquals(stopped, m.until); val asked = live.times.get()
            delay(2_200); val later = a.snapshot.value; assertEquals(s.durationMs, later.durationMs, "it does not count on"); assertEquals(stopped, later.until); assertEquals(1, later.gifters.size)
            a.addPlayers(listOf(app.liverelay.core.players.PlayerCommand.Add("Akim", "737373737", null))); a.players.first { it.waiting.size == 1 }; delay(300); assertEquals(asked, live.times.get(), "TikTok is not asked again for every change")
            live.answer = Lookup.NotLive; a.look(); assertNull(a.snapshot.first { it.loaded && it.session == null }.session); a.missedLive.first { it == null }; val e = a.endedLive.first { it != null }!!; assertEquals(stopped, e.until); assertEquals(1, a.production.store.sessions().size)
            a.viewing.value = e.session.id; val past = a.snapshot.first { it.session != null }; assertEquals(s.durationMs, past.durationMs); assertFalse(past.coverage.complete, "nobody knows how much came after it"); a.viewing.value = null
            // The answer was wrong: the same LIVE goes on.
            live.answer = null; a.connect("@streamer"); assertEquals(e.session.id, a.snapshot.first { it.recording }.session!!.id); assertEquals(app.liverelay.core.store.LiveStore.ACTIVE, a.production.store.session(e.session.id)!!.status); assertNull(a.endedLive.first { it == null }); looking.cancel()
        } } }
    @Test fun `a test button waits for the test before it, real alerts do not`() = app { a, p ->
        val s = a.addSound("bell.wav", File(p.dataDir, "bell.wav").apply { writeBytes(wav) }); a.saveAlerts { it.withSound(AlertKind.FOLLOW, s).copy(popup = it.popup.copy(seconds = 2)) }; p.played.clear()
        repeat(10) { a.previewAlert(AlertKind.FOLLOW) }; a.testing.first { it }; delay(400); assertEquals(1, a.popups.value.size); assertEquals(1, p.played.size); a.previewComment(); a.previewDonation(); a.previewRush(); delay(300); assertNull(a.comments.card.value); assertNull(a.donation.value); assertEquals(1, p.played.size)
        // Another sound was chosen: it does not wait.
        p.slow = 5_000; a.testing.first { !it }; a.previewAlert(AlertKind.FOLLOW); while (p.played.size < 2) delay(20); a.previewAlert(AlertKind.FOLLOW, instead = true); while (p.played.size < 3) delay(20); assertTrue(p.stopped.get() >= 1); p.slow = 20; a.previewAlert(AlertKind.FOLLOW, instead = true).join()
        // With everything off it is free again after a moment.
        a.testing.first { !it }; a.saveAlerts { it.copy(popup = it.popup.copy(enabled = false)) }; val t = System.nanoTime(); a.previewAlert(AlertKind.SUBSCRIBE); a.testing.first { it }; a.testing.first { !it }; assertTrue((System.nanoTime() - t) / 1_000_000 in 900..3_000)
    }
    @Test fun `a new version is announced once, and never during a LIVE`() {
        val dir = Files.createTempDirectory("lr-app").toFile(); val m = Manifest("9.0.0"); val p = FakePlatform(dataDir = dir)
        app(p) { a, _ -> a.settleMs = 300; a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; a.updater.set(UpdateState.Available(m)); assertEquals("9.0.0", a.newVersion.first { it != null }); delay(600); assertTrue(p.told.isEmpty(), "a LIVE is being recorded"); p.end(); while (p.told.isEmpty()) delay(20)
            a.updater.set(UpdateState.Checking); delay(50); assertEquals("9.0.0", a.newVersion.value, "no blinking"); a.updater.set(UpdateState.Available(m)); delay(300); assertEquals(listOf("9.0.0"), p.told.toList()); p.open2!!(); assertEquals(AppCore.UPDATES, a.goTo.value); delay(200) }
        p.open.forEach { it.close() }
        val q = FakePlatform(dataDir = dir); app(q) { a, _ -> a.updater.set(UpdateState.Available(m)); delay(400); assertTrue(q.told.isEmpty(), "told before the restart"); a.updater.set(UpdateState.Available(Manifest("9.0.1"))); while (q.told.isEmpty()) delay(20); assertEquals(listOf("9.0.1"), q.told.toList()); a.updatesOpen(true); a.updater.set(UpdateState.Available(Manifest("9.0.2"))); delay(400); assertEquals(1, q.told.size, "the page is open"); a.updater.set(UpdateState.UpToDate(1)); assertNull(a.newVersion.first { it == null }) }
    }
    @Test fun `the card about a new version stays until it is put off, and never disturbs a LIVE`() {
        val dir = Files.createTempDirectory("lr-app").toFile(); val m = Manifest("9.0.0"); val p = FakePlatform(dataDir = dir); suspend fun AppCore.card(v: String?) = updateCard.first { it?.manifest?.version == v }
        app(p) { a, _ -> assertNull(a.updateCard.value); a.updater.set(UpdateState.Available(m)); a.card("9.0.0"); a.updater.set(UpdateState.Checking); delay(80); assertTrue(a.updateCard.value is UpdateState.Available, "no blinking"); a.updater.set(UpdateState.Failed("offline")); delay(80); assertTrue(a.updateCard.value is UpdateState.Available, "looking again failed")
            a.updater.set(UpdateState.Failed("The download answered 500", m)); a.updateCard.first { it is UpdateState.Failed }; a.updater.set(UpdateState.Available(m)); a.updateCard.first { it is UpdateState.Available }
            a.connect("@streamer"); a.monitorState.first { it.recording }; a.card(null); a.updater.set(UpdateState.Available(m)); delay(100); assertNull(a.updateCard.value, "a LIVE is being recorded"); p.end(); a.card("9.0.0")
            a.updateLater(); a.card(null); a.updater.set(UpdateState.Checking); a.updater.set(UpdateState.Available(m)); delay(100); assertNull(a.updateCard.value); assertEquals("9.0.0", a.newVersion.value, "the page Updates goes on showing it"); delay(200) }
        p.open.forEach { it.close() }
        // Still put off after a restart, but a newer version is news.
        val q = FakePlatform(dataDir = dir); app(q) { a, _ -> a.updater.set(UpdateState.Available(m)); delay(200); assertNull(a.updateCard.value); a.updater.set(UpdateState.Available(Manifest("9.0.1"))); a.card("9.0.1"); a.updater.set(UpdateState.UpToDate(1)); a.card(null)
            a.production.store.putSetting("update_later", "9.0.2|${System.currentTimeMillis() + 1_500}"); delay(100) }
        q.open.forEach { it.close() }
        val r = FakePlatform(dataDir = dir); app(r) { a, _ -> a.updater.set(UpdateState.Available(Manifest("9.0.2"))); delay(150); assertNull(a.updateCard.value); a.card("9.0.2") }
        val kl = java.time.ZoneId.of("Asia/Kuala_Lumpur"); fun next(t: String) = java.time.Instant.ofEpochMilli(AppCore.nextMorning(java.time.LocalDateTime.parse(t).atZone(kl).toInstant().toEpochMilli(), kl)).atZone(kl).toLocalDateTime().toString()
        assertEquals(listOf("2027-01-01T06:00", "2027-01-01T06:00", "2027-01-02T06:00"), listOf("2026-12-31T14:00", "2027-01-01T00:46", "2027-01-01T06:00").map(::next))
    }
    /** Stands in for the receiver at Cloudflare; the real one is tested in the connector module. */
    class FakeSociabuzz : app.liverelay.core.donations.DonationSource { @Volatile var take: ((String) -> Unit)? = null; @Volatile var refuse: Exception? = null; val opened = CopyOnWriteArrayList<String>(); @Volatile var end = kotlinx.coroutines.CompletableDeferred<Unit>(); var token: String? = null; var forgotten = false; var seq = 0
        override suspend fun listen(address: String, key: String, take: (String) -> Unit) { refuse?.let { throw it }; opened += address; end = kotlinx.coroutines.CompletableDeferred(); this.take = take; take("""{"t":"hello","now":5,"box":"b1","token":${token != null},"last":null}"""); try { end.await() } finally { this.take = null } }
        override suspend fun setToken(address: String, key: String, token: String) { this.token = token }; override suspend fun forget(address: String, key: String) { forgotten = true }
        fun send(name: String, amount: String, message: String = "", ago: Long = 0, test: Boolean = false, currency: String = "MYR", key: String = "k${seq + 1}") { val now = System.currentTimeMillis(); seq++; take!!("""{"t":"donations","now":$now,"extra":1,"list":[{"seq":$seq,"key":"$key","at":${now - ago},"name":"$name","message":"$message","amount":"$amount","currency":"$currency","test":$test,"id":"x"}]}""") }
    }
    private fun text(c: app.liverelay.core.donations.DonationCard) = "${c.name} ${c.amount} ${c.message}".trim()
    private fun donated(a: AppCore) = listOfNotNull(a.donation.value?.let(::text))
    private suspend fun next(a: AppCore) = a.donation.first { it != null }!!
    private suspend fun stop(a: AppCore) { a.stopDonation(); a.donation.first { it == null } }
    @Test fun `a donation is counted and appears on the screen of the LIVE`() { val dir = Files.createTempDirectory("lr-app").toFile(); val p = FakePlatform(dataDir = dir, live = SimConnector(0.0, seed = 5))
        app(p) { a, _ -> assertFalse(a.sociabuzz.state.value.setup.ready); assertTrue(p.box.opened.isEmpty(), "nothing is contacted before it is connected"); a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }
            a.connectSociabuzz(" https://relay.example.dev/ ", "@Streamer"); a.sociabuzz.state.first { it.online }; assertEquals("streamer", a.sociabuzz.state.value.setup.streamer.lowercase()); assertEquals("https://relay.example.dev/", a.settings.value.relayUrl); assertEquals(false, a.sociabuzz.state.value.tokenSet); assertNull(a.sociabuzz.setToken(" abc ")); assertEquals("abc", p.box.token); assertEquals(true, a.sociabuzz.state.value.tokenSet)
            p.box.send("Ali", "10.00", "terbaik babi www.scam.com ID 737373737"); assertEquals("Ali RM10 terbaik ••• ••• ID 737373737", text(next(a))); while (p.played.none { it.kind == AlertKind.DONATION }) delay(20); assertEquals("k1", a.donationBusy.value); val page = a.donations.first { it.live.size == 1 }; assertEquals(listOf("MYR" to 1_000L), page.sums); assertEquals("terbaik babi www.scam.com ID 737373737", page.live.single().message, "the page shows all of it")
            // Twice is once; tests are shown but not counted; what was missed for long is only counted; other currencies stay apart.
            p.box.send("Ali", "10.00", key = "k1"); p.box.send("Jessica", "50000", "Ini hanya test notifikasi", test = true, currency = "IDR"); p.box.send("Lama", "3", ago = 600_000); p.box.send("Budi", "25.000", currency = "IDR"); a.donations.first { it.live.size + it.outside.size == 4 }; delay(300)
            // One after the other, however many come.
            assertEquals("Ali", next(a).name); stop(a); assertEquals("Jessica Rp50,000 Ini hanya test notifikasi", text(next(a).also { assertTrue(it.test) })); stop(a); assertEquals("Budi Rp25,000", text(next(a))); stop(a); delay(600); assertNull(a.donation.value); assertNull(a.donationBusy.value); assertTrue(a.popups.value.isEmpty()); a.donations.value.let { assertEquals(listOf("Lama"), it.outside.map { d -> d.name }, "ten minutes ago nothing was recorded"); assertEquals(2, it.count); assertEquals(listOf("MYR" to 1_000L, "IDR" to 2_500_000L), it.sums); assertEquals("Ali", it.largest!!.name) }
            // Below the smallest amount it is only counted.
            a.saveAlerts { it.copy(donations = it.donations.copy(minCents = 500, message = false)) }; delay(200); p.box.send("Kecil", "4.99"); p.box.send("Besar", "5.00", "hai"); a.donations.first { it.live.any { d -> d.name == "Besar" } }; assertEquals("Besar RM5", text(next(a))); stop(a)
            // Its button works even when donations are switched off.
            a.saveAlerts { it.copy(donation = it.donation.copy(enabled = false)) }; delay(200); p.box.send("Diam", "9"); delay(300); assertTrue(donated(a).isEmpty()); a.showDonation(a.donations.first { it.live.any { d -> d.name == "Diam" } }.live.first { it.name == "Diam" }); assertEquals("Diam RM9", text(next(a)))
            // Not again while it is on the screen, and as often as wanted afterwards. It is never counted twice.
            val diam = a.donations.value.live.first { it.name == "Diam" }; val count = a.donations.value.count; val id = a.donation.value!!.id; repeat(5) { a.showDonation(diam).join() }; stop(a); delay(500); assertNull(a.donation.value); repeat(3) { a.showDonation(diam).join(); assertTrue(next(a).id != id); stop(a); a.donationBusy.first { it == null } }; assertEquals(count, a.donations.value.count)
            // Rubbish from outside changes nothing.
            for (x in listOf("", "{", "[]", """{"t":"donations","list":[{"seq":1}]}""", """{"t":"donations","list":[{"seq":99,"key":"z","at":1,"amount":"x"}]}""", """{"t":"new thing"}""")) p.box.take!!(x); assertEquals(true, a.sociabuzz.state.value.online)
            // The connection breaks and comes back by itself, from where it was.
            p.box.refuse = java.io.IOException("no network"); p.box.end.complete(Unit); a.sociabuzz.state.first { it.problem != null }; p.box.refuse = null; a.networkBack(); a.sociabuzz.state.first { it.online && it.problem == null }; assertTrue(p.box.opened.last().contains("?box=b1&after="), p.box.opened.last()) }
        p.open.forEach { it.close() }
        // After a restart everything is still there, and nothing pops up again.
        val q = FakePlatform(dataDir = dir); app(q) { a, _ -> a.sociabuzz.state.first { it.online }; assertTrue(q.box.opened.single().contains("after=")); q.box.send("Ali", "10.00", key = "k1"); assertEquals(5, a.donations.first { it.topEver.isNotEmpty() }.topEver.sumOf { it.count } - 1, "Ali, Budi, Kecil, Besar, Diam and Lama"); assertTrue(donated(a).isEmpty())
            assertNull(a.sociabuzz.disconnect(true)); assertTrue(q.box.forgotten); assertFalse(a.sociabuzz.state.value.setup.ready); assertTrue(a.donations.value.topEver.isNotEmpty()) }
    }
    @Test fun `the computer passes its Sociabuzz connection and a donation on to the paired phone`() = runBlocking<Unit> { withTimeout(40_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try {
        val pp = FakePlatform(deviceName = "Redmi"); val pc0 = FakePlatform(name = "windows", isHost = true, deviceName = "MY-PC"); val phone = AppCore(pp, s).also { it.start() }; val pc = AppCore(pc0, s).also { it.start() }
        pc.connectSociabuzz("https://relay.example.dev", "streamer"); pc.shareSociabuzz().join(); assertTrue(pc.notice.value!!.error, "nobody is connected"); phone.peers.accept(listening(pc).offer().copy(hosts = listOf("127.0.0.1")).code()); pc.peers.peers.first { l -> l.any { it.online } }; delay(200)
        pc.shareSociabuzz().join(); assertEquals("Redmi is connected to Sociabuzz too", pc.notice.value!!.text); assertEquals(pc.sociabuzz.state.value.setup, phone.sociabuzz.state.value.setup); phone.sociabuzz.state.first { it.online }; assertEquals("https://relay.example.dev", phone.settings.value.relayUrl); pc.shareSociabuzz().join(); assertFalse(pc.notice.value!!.error, "twice does no harm")
        pc0.box.send("Ali", "10", "hai"); pp.box.send("Ali", "10", "hai"); assertEquals("Ali RM10 hai", text(next(phone))); assertTrue(donated(pc).isEmpty(), "alerts are off on a computer")
        val d = pc.donations.first { it.outside.isNotEmpty() }.outside.single(); pc.peers.peers.first { l -> l.any { it.online } }; delay(2_500); pc.peers.peers.first { l -> l.any { it.online } }; delay(300)
        // The computer knows what is on the phone: its button is locked, and Stop takes it away there.
        if (phone.donation.value == null) pc.showDonation(d).join(); next(phone); pc.donationBusy.first { it == d.key }; val before = phone.donation.value!!.id; pc.showDonation(d).join(); assertEquals(before, phone.donation.value!!.id); pc.stopDonation(); phone.donation.first { it == null }; pc.donationBusy.first { it == null }; pc.showDonation(d).join(); assertEquals("Ali RM10 hai", text(next(phone))); assertTrue(donated(pc).isEmpty()); pc.donationBusy.first { it != null }; pc.stopDonation(); pc.donationBusy.first { it == null }; phone.donation.first { it == null }
        // A video plays on the phone when it can be shown there; the address of any other goes to the browser of this device.
        val opened = CopyOnWriteArrayList<String>(); pp.showsVideo = true; val tube = d.copy(key = "v1", media = """[{"kind":"video","url":"https://youtu.be/dQw4w9WgXcQ"}]"""); pc.showDonation(tube, true) { opened += it }.join(); assertEquals("dQw4w9WgXcQ", next(phone).video!!.youTube); phone.videoEnded(); phone.donation.first { it == null }; pc.donationBusy.first { it == null }; pc.showDonation(d.copy(key = "v2", media = """[{"kind":"video","url":"https://www.tiktok.com/@a/video/1"}]"""), true) { opened += it }.join(); assertEquals(listOf("https://www.tiktok.com/@a/video/1"), opened.toList())
        // A voice message is heard after the opening sound.
        pc.showDonation(d.copy(key = "v3", media = """[{"kind":"voice","url":"https://cdn.example/a.mp3"}]""")).join(); next(phone); while (pp.streamed.isEmpty()) delay(20); assertEquals("https://cdn.example/a.mp3", pp.streamed.single()); assertTrue(pc0.streamed.isEmpty()); phone.stopDonation(); pc.donationBusy.first { it == null }
        // The phone keeps its own connection when it has another one.
        phone.connectSociabuzz("https://other.example.dev", "me"); val own = phone.sociabuzz.state.value.setup; pc.shareSociabuzz().join(); assertTrue(pc.notice.value!!.text.contains("already uses another"), pc.notice.value!!.text); assertEquals(own, phone.sociabuzz.state.value.setup)
        // Switched off on the phone: then it appears here, where it was asked for.
        phone.saveAlerts { it.copy(donation = it.donation.copy(enabled = false)) }; pc.showDonation(d).join(); assertEquals("Ali RM10 hai", text(next(pc)))
    } finally { s.cancel() } } }
    /** The computer can be reached a moment after its start. */
    private suspend fun listening(pc: AppCore) = pc.peers.also { while (it.port == null) delay(10) }
    private fun ready(a: AppCore, p: FakePlatform) { val f = File(p.dataDir, "u.apk").apply { writeText("app") }; a.settleMs = 300; a.updater.set(UpdateState.Ready(Manifest("9.0.0", android = Asset("https://x/u.apk", java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }, 3)), f)) }
    private fun FakePlatform.end() = (live as SimConnector).make { listOf(control(app.liverelay.core.model.ControlAction.ENDED)) }
    @Test fun `an update waits for the end of the LIVE`() {
        app { a, p -> a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; ready(a, p); a.installLater(true); delay(1_000); assertTrue(p.installs.isEmpty()); assertTrue(a.monitorState.value.recording); p.end(); while (p.installs.isEmpty()) delay(20); assertFalse(a.monitorState.value.recording); assertEquals(1, p.installs.size); assertFalse(a.installLater.value); assertEquals("ENDED", a.production.store.sessions().single().status) }
        // Changed their mind.
        app { a, p -> a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; ready(a, p); a.installLater(true); delay(300); a.installLater(false); p.end(); a.monitorState.first { !it.recording }; delay(900); assertTrue(p.installs.isEmpty()) }
        // A lost connection is not the end.
        app(FakePlatform(live = SimConnector(20.0, dropAfterSec = 1))) { a, p -> a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; ready(a, p); a.installLater(true); a.monitorState.first { it.phase == Phase.RECONNECTING }; assertTrue(a.monitorState.value.recording); delay(1_200); assertTrue(p.installs.isEmpty()) }
        // The LIVE is back at once: recording it comes first.
        app { a, p -> a.saveSettings { it.copy(waitForLive = true) }; a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; ready(a, p); a.installLater(true); delay(100); p.end(); delay(1_500); assertTrue(p.installs.isEmpty()); assertTrue(a.installLater.value); assertTrue(a.monitorState.value.recording) }
    }
    @Test fun `waiting for the next LIVE does not hold up an update, and the phone asks first`() {
        val none = object : LiveConnector { override suspend fun lookup(username: String): Lookup = Lookup.NotLive; override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) = Unit }
        app(FakePlatform(live = none)) { a, p -> a.saveSettings { it.copy(waitForLive = true) }; a.connect("@streamer"); val s = a.monitorState.first { it.phase == Phase.WAITING }; assertTrue(s.phase.active); assertFalse(s.recording); ready(a, p); a.installLater(true); while (p.installs.isEmpty()) delay(20) }
        app(FakePlatform(installerAsksFirst = true).apply { announces = true }) { a, p -> a.connect("@streamer"); a.monitorState.first { it.phase == Phase.CONNECTED }; ready(a, p); a.installLater(true); a.installDue(); assertTrue(p.announced.isEmpty()); p.end(); while (p.announced.isEmpty()) delay(20); assertTrue(p.installs.isEmpty()); assertTrue(a.installLater.value); p.announces = false; a.installDue(); a.installDue(); assertEquals(listOf("9.0.0"), p.installs.toList()) }
    }
    @Test fun `recording goes on while the system asks about the update, and is stopped first where the app has to close itself`() {
        for (asks in listOf(true, false)) app(FakePlatform(installerAsksFirst = asks)) { a, p ->
            a.connect("@streamer"); val since = a.monitorState.first { it.phase == Phase.CONNECTED }.connectedSince
            val f = File(p.dataDir, "u.apk").apply { writeText("app") }; val m = Manifest("9.0.0", android = Asset("https://x/u.apk", java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }, 3))
            a.updater.set(UpdateState.Ready(m, f)); assertTrue(a.install() is AppCore.InstallAnswer.NoBackup); assertEquals(AppCore.InstallAnswer.Started, a.install(withoutBackup = true))
            assertEquals(asks, a.production.monitor.state.value.phase == Phase.CONNECTED); a.installAborted("cancelled"); val now = a.monitorState.first { it.phase == Phase.CONNECTED }.connectedSince
            assertEquals(asks, since == now); assertEquals(1, a.production.store.sessions().size)
        }
    }
    @Test fun `a full disk is reported and monitoring keeps trying`() = runBlocking<Unit> { withTimeout(20_000) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); val store = memoryStore(clock = System::currentTimeMillis); val d = app.liverelay.core.diag.Diagnostics(null)
        val m = Monitor(store, SimConnector(50.0), s, d, MonitorConfig(batchMs = 5)); m.start("streamer"); m.state.first { it.phase == Phase.CONNECTED }; store.close()
        val st = m.state.first { it.phase == Phase.RECONNECTING }; assertTrue(st.detail!!.startsWith("Events could not be saved"), st.detail); assertTrue(d.recent().any { "Internal error" in it.message }); s.cancel()
    } }
}
