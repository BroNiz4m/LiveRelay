package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.model.*
import app.liverelay.core.players.*
import app.liverelay.core.players.PlayerCommand.*
import app.liverelay.core.sim.*
import app.liverelay.core.store.LiveStore
import java.nio.file.Files
import kotlin.test.*

class PlayersTest {
    private val f = SimFactory(3, now = { T0 }); private val mod = f.users[7]; private val viewer = f.users[1]; private val owner = SimUser(999, "someone_else", "Tuan LIVE")
    private var t = T0
    private fun LiveStore.say(id: String, who: SimUser, text: String, time: Long = ++t) = feed(id, listOf(f.chat(who, text, time)))
    private fun LiveStore.waiting(id: String) = players(id).filter { it.state == PlayerState.WAITING }.map { it.name to it.game_id }

    @Test fun `the command is understood in all the ways people write it`() {
        val akim = listOf(Add("Akim", "737373737"))
        for (s in listOf("!main Akim 737373737", "!MAIN Akim 737373737", "!Mod Akim (737373737)", "! main  Akim  [737373737]", "\uFF01main Akim: 737373737", "!main 737373737 Akim", "!main Akim(737373737)", "!main Akim737373737", "!main Akim id 737373737", "!main nama: Akim ID: 737373737",
            "!main Akim, 737373737", "!main Akim - 737373737", "!main @Akim 737 373 737", "!main \u202AAkim\u202C 737373737", "@Akim !main 737373737", "ok next !main Akim 737373737", "!player Akim 737-373-737", "!main Akim \u0667\u0663\u0667\u0663\u0667\u0663\u0667\u0663\u0667", "!main Akim #737373737", "!main Akim 737373737!")) assertEquals<List<PlayerCommand>>(akim, PlayerCommands.parse(s), s)
        val withServer = listOf(Add("Akim", "737373737", "1234"))
        for (s in listOf("!main Akim 737373737 (1234)", "!main Akim 737373737(1234)", "!main Akim (737373737) (1234)", "!main Akim 737373737 1234", "!main Akim 737373737, 1234", "!main Akim 737373737 server 1234", "!main 737373737 (1234) Akim", "!main Akim 737373737/1234", "!main Akim id: 737373737 sv: 1234")) assertEquals<List<PlayerCommand>>(withServer, PlayerCommands.parse(s), s)
        assertEquals<List<PlayerCommand>>(listOf(Add("Akim", "737373737", "12345")), PlayerCommands.parse("!main Akim 737373737, 12345"))
        assertEquals<List<PlayerCommand>>(listOf(Add("Mei Ling 🎮", "0012345678")), PlayerCommands.parse("!main Mei Ling 🎮 0012345678"), "zeros in front are part of the ID")
        assertEquals<List<PlayerCommand>>(listOf(Add("Akim99", "737373737")), PlayerCommands.parse("!main Akim99 737373737"))
        assertEquals<List<PlayerCommand>>(listOf(Add("小雨", "737373737")), PlayerCommands.parse("!main 小雨 737373737"))
        assertEquals<List<PlayerCommand>>(listOf(Add("Akim", "akim.gaming")), PlayerCommands.parse("!main Akim (akim.gaming)")); assertEquals<List<PlayerCommand>>(listOf(Add("Akim", "#2PP0LVQ")), PlayerCommands.parse("!main Akim #2PP0LVQ"))
        assertEquals<List<PlayerCommand>>(listOf(Add("", "737373737")), PlayerCommands.parse("!main 737373737"))
    }
    @Test fun `several players in one comment, and removing`() {
        assertEquals<List<PlayerCommand>>(listOf(Add("Akim", "737373737"), Add("Siti", "848484848", "2001")), PlayerCommands.parse("!main Akim 737373737, Siti 848484848 (2001)"))
        assertEquals<List<PlayerCommand>>(listOf(Add("Akim", "737373737"), Add("Siti", "848484848")), PlayerCommands.parse("!main Akim 737373737 !main Siti 848484848"))
        assertEquals<List<PlayerCommand>>(listOf(Add("", "737373737"), Add("", "848484848")), PlayerCommands.parse("!main 737373737, 848484848"))
        assertEquals("737373737", (PlayerCommands.parse("!buang 737373737").single() as Remove).gameId); assertEquals(Remove(null, "Akim"), PlayerCommands.parse("!Buang Akim").single()); assertEquals(2, PlayerCommands.parse("!buang 737373737, 848484848").size)
        assertEquals(listOf(Add("Akim", "737373737", "1234"), Add("Siti", "848484848")), PlayerCommands.read("Akim 737373737 (1234)\nSiti 848484848\n"))
    }
    @Test fun `ordinary comments and commands without an ID add nobody`() {
        for (s in listOf("id saya 737373737", "main la cepat!", "!", "", "wow!! 737373737", "!mainkan lagu", "!modern 737373737", "hai!main 737373737", null)) assertEquals(emptyList(), PlayerCommands.parse(s), "$s")
        for (s in listOf("!main", "!main Akim", "!main  ", "!buang", "!main Akim 12")) assertEquals<List<PlayerCommand>>(listOf(Unclear), PlayerCommands.parse(s), s)
        val r = kotlin.random.Random(4); val bits = listOf("!main", "!buang", " ", ",", "(", ")", "737373737", "1234", "Akim", "🎮", "\n", "#", "-", "!", "@", "id", "٣", "\u200B", "x".repeat(60), "9".repeat(40))
        repeat(20_000) { val s = (0..r.nextInt(9)).joinToString("") { bits[r.nextInt(bits.size)] }; for (c in PlayerCommands.parse(s)) if (c is Add) { assertTrue(c.gameId.isNotBlank() && c.gameId.length <= 30, s); assertTrue(c.name.length <= 40, s) } }
    }

    @Test fun `a VIP lasts for the days or the matches that were typed in`() {
        val zone = java.time.ZoneId.of("Asia/Kuala_Lumpur"); fun at(d: String) = java.time.LocalDateTime.parse(d).atZone(zone).toInstant().toEpochMilli()
        val now = at("2026-12-30T22:15:00"); val end = Vips.endOf(7, now, zone)
        assertEquals(at("2027-01-07T00:00:00"), end, "until the end of 6 January"); assertEquals(7, Vips.daysLeft(end, now, zone)); assertEquals(end, Vips.endOf(Vips.daysLeft(end, now, zone), now, zone)); assertEquals(0, Vips.daysLeft(end, at("2027-01-06T23:59:59"), zone)); assertEquals(0, Vips.daysLeft(end, at("2027-02-01T00:00:00"), zone))
        val days = Vip("848484848", "Farah", until = end); assertTrue(days.active(end - 1)); assertFalse(days.active(end)); val m = Vip("737373737", "Akim", matches = 1); assertTrue(m.active(now)); assertFalse(m.copy(matches = 0).active(now)); assertFalse(Vip("1").active(now))
        assertEquals(m, Vips.find(listOf(days, m), "737373737", "")); assertNotNull(Vips.find(listOf(Vip("#2PP0LVQ")), "2pp0lvq", "")); assertEquals(listOf(2, 4, 1, 3, 5), Vips.first(listOf(1, 2, 3, 4, 5)) { it % 2 == 0 })
    }
    @Test fun `a VIP is recognised by the name after the command`() {
        val akim = Vip(name = "Akim", matches = 3, id = "1"); val old = Vip("848484848", "Farah", matches = 1, id = "2"); val all = listOf(akim, old)
        for (n in listOf("Akim", "akim", " AKIM ", "@akim", "Akim 🔥", "𝓐𝓴𝓲𝓶", "A k i m")) assertEquals(akim, Vips.find(all, "737373737", n), n)
        for (n in listOf("", "Akim2", "Akimi", "aki", "🔥")) assertNull(Vips.find(all, "737373737", n), n)
        assertEquals(old, Vips.find(all, "848484848", "Akim"), "the ID is surer than the name"); assertEquals(old, Vips.find(all, "1", "farah")); assertNotNull(Vips.find(listOf(Vip(name = "🔥🔥")), "1", "🔥🔥"))
        assertTrue(Vips.same(akim, Vip(name = "AKIM"))); assertFalse(Vips.same(Vip("1", "Akim"), Vip("2", "Akim"))); assertFalse(Vips.same(Vip(), Vip())); assertEquals(listOf("g:5", "x"), Vips.numbered(listOf(Vip("#5"), Vip(id = "x"))).map { it.id })
    }
    @Test fun `IDs that viewers write are collected, phone numbers and commands are not`() {
        fun of(text: String, name: String = "Akim 🔥") = ChatIds.of(CanonicalEvent(key = "m:1", roomId = "7", type = EventType.CHAT, serverTime = 5, receivedAt = 0, receivedBy = "x", user = EventUser("1", "akim_99", name), text = text))
        assertEquals("!main Akim 🔥 737373737 (1234)", of("bang nak main 737373737 (1234)")!!.command); assertEquals("!main akim_99 5123456789", of("id saya 5123456789", "")!!.command); assertEquals("737373737", of("737 373 737")?.gameId)
        for (s in listOf("hai", "main jam 9", "123456", "0123456789", "+60123456789", "60123456789", "6281234567890", "!main Akim 737373737", "!buang 737373737", "!show 48151623", "2026-12-31", "31.12.2026", "10.000.000 coin")) assertNull(of(s), s)
        // What is copied is read back as exactly this player.
        for (n in listOf("Akim (VIP)", "a,b;c", "!main !buang x", "12345678 Ali", "[TG] Mei", "")) { val c = of("737373737", n)!!; val back = PlayerCommands.parse(c.command).single() as PlayerCommand.Add; assertEquals("737373737", back.gameId, c.command); assertEquals(c.name, back.name, c.command) }
    }
    @Test fun `only moderators, the owner and allowed helpers are obeyed`() {
        val s = memoryStore(); val id = s.open(); var allowed = emptyList<String>(); s.helpers = { allowed }
        s.say(id, viewer, "!main Viewer 111111111"); s.say(id, viewer.copy(nickname = "MODERATOR"), "!main Fake 222222222"); s.say(id, viewer.copy(handle = viewer.handle, nickname = "streamer"), "!main Fake 333333333"); assertEquals(emptyList(), s.players(id))
        assertEquals(IgnoredCommand.Why.NOT_ALLOWED, s.ignoredCommands.value.single().why)
        s.say(id, mod, "!main Akim 737373737"); s.say(id, owner, "!main Siti 848484848"); s.say(id, SimUser(5, "Streamer", "x"), "!main Raj 939393939"); s.say(id, viewer, "!buang 737373737")
        assertEquals(listOf("Akim" to "737373737", "Siti" to "848484848", "Raj" to "939393939"), s.waiting(id)); assertEquals(mod.nickname, s.players(id).first().added_by)
        // Allowed later: what this person wrote before counts, everything else stays as it is.
        s.say(id, mod, "!buang 939393939"); s.setPlayer(id, "848484848", PlayerState.DONE); allowed = listOf(viewer.handle); s.replayCommands(id)
        assertEquals(listOf("111111111", "222222222", "333333333"), s.waiting(id).map { it.second }, "and the later !buang of the same person counts as well"); assertEquals(listOf("848484848"), s.players(id).filter { it.state == PlayerState.DONE }.map { it.game_id }); assertTrue(s.ignoredCommands.value.isEmpty())
        val before = s.players(id); s.replayCommands(id); assertEquals(before, s.players(id))
    }
    @Test fun `the same ID is one row, keeps its place and can play again`() {
        val s = memoryStore(); val id = s.open()
        s.say(id, mod, "!main Akim 737373737"); s.say(id, mod, "!main Siti 848484848"); s.say(id, mod, "!main Hakim 737373737 (1234)"); s.say(id, mod, "!main 737373737")
        assertEquals(listOf("Hakim" to "737373737", "Siti" to "848484848"), s.waiting(id)); assertEquals("1234", s.players(id).first().server)
        s.setPlayer(id, "737373737", PlayerState.DONE); assertEquals(listOf("Siti"), s.waiting(id).map { it.first }); assertNotNull(s.players(id).first().done_at)
        s.setPlayer(id, "737373737", PlayerState.WAITING); assertEquals(listOf("Hakim", "Siti"), s.waiting(id).map { it.first }, "undo gives the place back")
        s.setPlayer(id, "737373737", PlayerState.DONE); s.say(id, mod, "!main Hakim 737373737"); assertEquals(listOf("Siti", "Hakim"), s.waiting(id).map { it.first }, "chosen again: at the end")
        s.say(id, mod, "!buang siti"); assertEquals(listOf("Hakim"), s.waiting(id).map { it.first }); s.say(id, mod, "!buang 555555555"); assertEquals(IgnoredCommand.Why.NOT_ON_LIST, s.ignoredCommands.value.single().why)
        s.say(id, mod, "!main Akim"); assertEquals(IgnoredCommand.Why.NO_ID, s.ignoredCommands.value.single().why); s.say(id, mod, "!main Ali 626262626"); assertTrue(s.ignoredCommands.value.isEmpty())
        assertEquals(1, s.addPlayers(id, PlayerCommands.read("Ali 626262626\nMei 0515151515"))); assertEquals("0515151515", s.players(id).last().game_id); assertNull(s.players(id).last().added_by)
    }
    @Test fun `comments seen again or arriving late change nothing`() {
        val s = memoryStore(); val id = s.open(); val add = f.chat(mod, "!main Akim 737373737", T0 + 100); val late = f.chat(mod, "!main Akim 737373737", T0 + 50)
        s.feed(id, listOf(add)); s.setPlayer(id, "737373737", PlayerState.DONE); s.feed(id, listOf(add, late)); s.reprocess(id, app.liverelay.core.proto.Normalizer("dev-a")); assertEquals(PlayerState.DONE, s.players(id).single().state)
        s.feed(id, listOf(f.chat(mod, "!buang 737373737", T0 + 200))); s.feed(id, listOf(add, f.chat(mod, "!main Akim 737373737", T0 + 150))); assertTrue(s.players(id).isEmpty()); s.feed(id, listOf(f.chat(mod, "!main Akim 737373737", T0 + 300))); assertEquals(1, s.waiting(id).size)
        // A paired app sends no comments, and could not add anybody if it did.
        val e = CanonicalEvent(key = "m:777", roomId = ROOM, type = EventType.CHAT, serverTime = T0 + 400, receivedAt = T0, receivedBy = "x", user = EventUser("1", moderator = true), text = "!main Evil 123123123"); assertEquals(1, s.addForeign(id, listOf(LiveJson.encodeToString(CanonicalEvent.serializer(), e)), "peer", Provenance.PEER).rejected); assertEquals(1, s.players(id).size)
    }
    @Test fun `a list survives a restart, goes with its LIVE and can be taken over by the next one`() {
        val file = Files.createTempDirectory("lr-pl").toFile().resolve("a.db").path; var id = ""
        fileStore(file).run { id = open(); say(id, mod, "!main Akim 737373737 (1234)"); say(id, mod, "!main Siti 848484848"); setPlayer(id, "848484848", PlayerState.DONE); close() }
        var now = T0 + 7_200_000
        fileStore(file, clock = { now }).run {
            assertEquals(listOf("Akim" to "737373737"), waiting(id)); val next = openSession("7000000000000000002", "streamer"); val other = openSession("7000000000000000003", "another"); assertTrue(earlierWaiting(other).isEmpty()); assertEquals(1, bringPlayers(next)); assertEquals(listOf("Akim" to "737373737"), waiting(next)); assertEquals("1234", players(next).single().server)
            now += 30 * 3_600_000L; assertTrue(earlierWaiting(openSession("7000000000000000004", "streamer")).isEmpty(), "not from another day")
            deleteSession(id); assertTrue(players(id).isEmpty()); assertEquals(1, players(next).size); deleteAllSessions(); assertTrue(players(next).isEmpty()); close()
        }
    }

    @Test fun `a new player is a pop-up without a sound and never pushes out a gift or a follow`() {
        var now = 1_000_000L; val c = AlertConfig(follow = AlertRule(sound = "file:f"), gift = AlertRule(sound = "file:g")); val e = AlertEngine(c, { now })
        e.player("Akim", "737373737", ROOM, "m:1"); assertEquals(AlertKind.PLAYER to "Akim", e.cards.value.single().let { it.kind to it.name }); assertNull(e.nextSound())
        now += 3_100; e.tick(); assertTrue(e.cards.value.isEmpty())
        val n = app.liverelay.core.proto.Normalizer("x"); fun offer(m: RawMessage) = e.offer((n.normalize(m, ROOM) as app.liverelay.core.proto.Normalizer.Result.Event).event)
        val one = AlertEngine(c, { now }, { 1 })
        fun kind() = one.cards.value.single().kind
        one.player("Akim", "737373737", ROOM, "m:1"); one.player("Siti", "848484848", ROOM, "m:2")
        one.offer((n.normalize(f.follow(f.users[30]), ROOM) as app.liverelay.core.proto.Normalizer.Result.Event).event); assertEquals(AlertKind.PLAYER, kind()); now += 3_100; one.tick(); assertEquals(AlertKind.FOLLOW, kind(), "the follow that came later is first"); now += 3_100; one.tick(); assertEquals("Siti", one.cards.value.single().name)
        repeat(3) { offer(f.follow(f.users[20 + it])) }; e.player("Siti", "848484848", ROOM, "m:2"); assertTrue(e.cards.value.none { it.kind == AlertKind.PLAYER }); assertEquals(3, e.cards.value.size)
        e.configure(c.copy(player = AlertRule(enabled = false))); e.clear(); e.player("Raj", "939393939", ROOM, "m:3"); assertTrue(e.cards.value.isEmpty())
    }
}
