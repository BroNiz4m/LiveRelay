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

    private fun who(names: String) = names.split(' ').filter { it.isNotEmpty() }.map { Waiting(it.trimStart('*'), it.trimStart('*'), it.startsWith('*')) }
    private fun PlayerQueue.words() = news.let { (n, t) -> listOfNotNull(n, t).joinToString(" ") }
    @Test fun `the pop-up says in a few words what has changed`() {
        fun q(before: String, now: String, vararg done: String) = PlayerQueue(who(now), who(before), done.toSet())
        assertEquals("Raj is number 3", q("Akim Mira", "Akim Mira Raj").words()); assertEquals("Akim is next", q("", "Akim").words()); assertEquals("Mira is next", q("Akim Mira Raj", "Mira Raj", "Akim").words()); assertEquals("VIP goes first", q("Mira Raj", "*Aina Mira Raj").words())
        assertEquals("Aina is next", q("", "*Aina").words(), "nobody else is there"); assertEquals("Aina is number 2", q("*Farah Raj", "*Farah *Aina Raj").words()); assertEquals("2 new players", q("Akim", "Akim Mira Raj").words()); assertEquals("2 waiting", PlayerQueue(who("Akim Mira"), asked = true).words()); assertEquals("2 waiting", q("Akim Mira Raj", "Akim Raj").words(), "taken off the list")
        val both = q("Akim Mira", "Akim Mira Raj").then(q("Akim Mira Raj", "Mira Raj", "Akim")); assertEquals("Mira is next", both.words()); assertEquals(who("Akim Mira"), both.before); assertTrue(both.changed); assertFalse(q("Akim", "Akim Raj").then(q("Akim Raj", "Akim")).changed, "taken back before anybody saw it")
    }
    @Test fun `only what has just happened on the list is news, whoever did it`() {
        val s = memoryStore(); val id = s.open(); val w = QueueWatch(); var now = T0 + 10
        fun look(): Pair<PlayerQueue, Boolean>? { val all = s.players(id); return w.look(id, all, all.filter { it.state == PlayerState.WAITING }.map { Waiting(it.game_id, it.displayName) }, now) }
        s.say(id, mod, "!main Old 100000001"); now += 120_000; t = now; assertNull(look(), "there before the app was"); assertNull(look())
        s.say(id, mod, "!main Akim 737373737"); look()!!.let { (q, tell) -> assertTrue(tell); assertEquals("Akim is number 2", q.words()) }; assertNull(look(), "once")
        s.say(id, mod, "!main Hakim 737373737"); assertFalse(look()!!.second, "only a better name"); s.say(id, mod, "!buang 737373737"); look()!!.let { (q, tell) -> assertFalse(tell); assertEquals("1 waiting", q.words()) }
        // A paired app that was away tells of things from long ago.
        val then = now - 600_000; fun row(g: String, n: String, state: String, at: Long, done: Long? = null, pos: Long = at * 1_000) = app.liverelay.db.Player(id, g, n, null, state, pos, null, at, done, 0, null, at + 1)
        s.mergePlayers(listOf(row("200000002", "Siti", PlayerState.WAITING, then))); assertFalse(look()!!.second)
        s.mergePlayers(listOf(row("300000003", "Raj", PlayerState.WAITING, now), row("400000004", "Mei", PlayerState.WAITING, then + 5))); look()!!.let { (q, tell) -> assertTrue(tell); assertEquals("Raj is number 4", q.words(), "Mei is there already, the news is Raj") }
        fun done(g: String, at: Long) = s.players(id).first { it.game_id == g }.let { s.mergePlayers(listOf(it.copy(state = PlayerState.DONE, done_at = at, stamp = it.stamp + 1_000_000))) }
        done("200000002", now); look()!!.let { (q, tell) -> assertTrue(tell); assertEquals(setOf("200000002"), q.done); assertTrue(q.words().endsWith("is next"), q.words()) }; done("400000004", then); assertFalse(look()!!.second, "played long ago")
        assertNull(w.look(null, emptyList(), emptyList(), now)); assertNull(look(), "nothing new after a break")
    }
    @Test fun `viewers ask for the turn in many ways`() {
        for (q in listOf("lepas ni sape", "lps ni sapa", "pas ni siapa main", "next siapa", "siapa nextt", "sape next bang", "saya nombor berapa", "sy no brp", "aku number berapa bang", "Saya nombor apa", "saye nombor berapa", "bangggg saya bila", "bila turn saya", "bile giliran aku", "aku bila bang", "giliran?", "GILIRAN", "giliran siapa skrg", "turn sape ni", "berapa org lagi", "brp orang tunggu", "lama lagi ke",
            "bila saya boleh main", "my turn when", "who next", "siapa lepas dia", "no brape sy bang", "sape main lepas ni", "@Tuan LIVE lepas ni sape", "Saya dah no brp", "𝐥𝐞𝐩𝐚𝐬 𝐧𝐢 𝐬𝐚𝐩𝐞")) assertTrue(QueueQuestions.asks(q), q)
        for (q in listOf(null, "", "🔥🔥", "lepas ni tournament", "lepas ni nak makan bang", "lepas ni saya nak main", "nak main", "free ke bang", "siapa mvp", "bila live lagi", "turn on noti gais", "nombor whatsapp", "next kita custom", "apa khabar", "berapa coin", "main apa ni", "siapa nama abang", "sejak bila aku cakap", "sape X masuk gruop bang", "!main siapa next 737373737", "qq", "siapa ".repeat(40) + "next", "abang jom kita main sama sama malam ni siapa nak ikut next game")) assertFalse(QueueQuestions.asks(q), "$q")
        val r = kotlin.random.Random(4); val began = System.nanoTime(); repeat(20_000) { QueueQuestions.asks(buildString { repeat(r.nextInt(150)) { append(listOf('a', 'a', ' ', '!', '@', 'k', 'e', '\uD83D', '\u200B', '7').random(r)) } }) }; assertTrue(System.nanoTime() - began < 10_000_000_000, "a fast chat is read at once")
    }
    @Test fun `there is one pop-up for the whole queue, without a sound, and it never pushes out a gift or a follow`() {
        var now = 1_000_000L; val c = AlertConfig(follow = AlertRule(sound = "file:f"), gift = AlertRule(sound = "file:g")); val e = AlertEngine(c, { now })
        fun card() = e.cards.value.singleOrNull()?.queue
        fun q(before: String, after: String, vararg done: String) = PlayerQueue(who(after), who(before), done.toSet())
        fun wait(ms: Long) { now += ms; e.tick() }
        e.queue(q("Akim", "Akim Mira"), ROOM); assertEquals(AlertKind.PLAYER, e.cards.value.single().kind); assertNull(e.nextSound()); wait(3_000); e.queue(q("Akim Mira", "Mira", "Akim"), ROOM); assertEquals("Mira is next", card()!!.words()); wait(5_100); assertNotNull(card(), "counted from the last news"); wait(200); assertNull(card()); assertFalse(e.active.value)
        // Undo and taking somebody off: what is up follows, nothing comes up for it and it does not stay longer.
        e.queue(q("Mira", "Mira Raj"), ROOM); wait(4_000); e.queue(q("Mira Raj", "Mira"), ROOM, tell = false); assertEquals("1 waiting", card()!!.words()); wait(1_300); assertNull(card()); e.queue(q("Mira", "Mira Siti"), ROOM, tell = false); assertNull(card())
        e.queue(q("Mira", "Mira Raj"), ROOM); e.queue(q("Mira", "", "Mira"), ROOM); assertNull(card(), "nobody waits"); e.queue(q("Mira", "", "Mira"), ROOM); assertFalse(e.active.value)
        // Viewers may ask as often as they like.
        val l = PlayerQueue(who("Mira Raj")); e.queueAsked(PlayerQueue(emptyList()), ROOM, "m:0"); assertNull(card()); e.queueAsked(l, ROOM, "m:1"); assertTrue(card()!!.asked); wait(5_300); assertNull(card()); wait(20_000); e.queueAsked(l, ROOM, "m:2"); assertNull(card()); e.queue(q("Mira Raj", "Raj", "Mira"), ROOM); assertNotNull(card(), "a change is always shown"); e.queueAsked(l, ROOM, "m:3"); assertFalse(card()!!.asked); wait(40_000); e.queueAsked(l, ROOM, "m:4"); assertNotNull(card())
        e.clear()
        val n = app.liverelay.core.proto.Normalizer("x"); var calm = true
        fun event(m: RawMessage) = (n.normalize(m, ROOM) as app.liverelay.core.proto.Normalizer.Result.Event).event
        val one = AlertEngine(c, { now }, { 1 }, quiet = { calm })
        fun kind() = one.cards.value.singleOrNull()?.kind
        fun later(ms: Long) { now += ms; one.tick() }
        one.offer(event(f.follow(f.users[30]))); one.queue(q("Akim", "Akim Mira"), ROOM); one.offer(event(f.follow(f.users[31]))); assertEquals(AlertKind.FOLLOW, kind()); later(3_100); assertEquals(AlertKind.FOLLOW, kind(), "the follow that came later is first"); one.queue(q("Akim Mira", "Mira", "Akim"), ROOM); later(3_100)
        assertEquals("Mira is next", one.cards.value.single().queue!!.words()); assertEquals(who("Akim"), one.cards.value.single().queue!!.before, "both at once: nobody has seen the first yet")
        later(1_000); calm = false; later(100); assertNull(kind(), "a donation"); one.queueAsked(l, ROOM, "m:5"); later(20_000); assertNull(kind()); calm = true; later(100); assertEquals(AlertKind.PLAYER, kind()); later(5_300); assertNull(kind())
        one.queue(q("Mira", "Mira Raj"), ROOM); later(1_000); one.duel(Duel(3, Place("1", "Ali", 5), null, 0), ROOM); assertEquals(AlertKind.TOP, kind()); one.duelOver(one.cards.value.single().duel!!); assertEquals(AlertKind.PLAYER, kind(), "back after the fight")
        later(4_000); one.duel(Duel(3, Place("2", "Siti", 9), null, 0), ROOM); assertEquals(AlertKind.TOP, kind()); one.queueAsked(PlayerQueue(who("Mira Raj")), ROOM, "m:7"); one.duelOver(one.cards.value.single().duel!!); assertTrue(one.cards.value.single().queue!!.asked, "it was read already, but somebody asks")
        // So many follow that somebody always waits: the queue has its turn all the same, and keeps the time it has waited when more changes.
        one.clear(); later(10_000); var next = 32
        fun more() { one.offer(event(f.follow(f.users[next++]))) }
        repeat(3) { more() }; one.queue(q("Akim", "Akim Mira"), ROOM); var came = 0L; while (kind() != AlertKind.PLAYER && came < 30_000) { later(500); came += 500; if (came % 1_500 == 0L) more(); if (came == 4_000L) one.queue(q("Akim Mira", "Mira", "Akim"), ROOM) }; assertTrue(came in 6_000..9_500, "after $came ms"); assertEquals("Mira is next", one.cards.value.single().queue!!.words())
        repeat(3) { e.offer(event(f.follow(f.users[20 + it]))) }; e.queue(q("Mira", "Mira Raj"), ROOM); assertTrue(e.cards.value.none { it.kind == AlertKind.PLAYER }); assertEquals(3, e.cards.value.size)
        e.configure(c.copy(player = AlertRule(enabled = false))); e.clear(); e.queue(q("Mira", "Mira Raj"), ROOM); e.queueAsked(l, ROOM, "m:6"); assertTrue(e.cards.value.isEmpty())
    }
}
