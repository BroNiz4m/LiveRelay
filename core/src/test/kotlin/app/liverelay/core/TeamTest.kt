package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.players.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.*
import app.liverelay.core.store.LiveStore
import app.liverelay.core.team.*
import app.liverelay.core.update.*
import app.liverelay.jdbc.JdbcStores
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.*

/** The relay on Cloudflare, without a network: two who ask for the same mailbox meet, one alone waits. */
class MemoryRelay(private val waitMs: Long = 5_000) : RelayDialer {
    private class Side : PeerLink { val frames = Channel<ByteArray>(Channel.UNLIMITED); val ready = CompletableDeferred<Side>(); override val name = "Relay"
        override suspend fun send(frame: ByteArray) { if (ready.await().frames.trySend(frame).isFailure) throw java.io.IOException("relay connection lost") }
        override suspend fun receive(): ByteArray? = frames.receiveCatching().getOrNull()
        override fun close() { frames.close(); if (ready.isCompleted) runCatching { @OptIn(ExperimentalCoroutinesApi::class) ready.getCompleted().frames.close() } } }
    private val waiting = HashMap<String, Side>(); val asked = CopyOnWriteArrayList<String>()
    fun present(box: String) = synchronized(waiting) { box in waiting }
    override suspend fun connect(relayUrl: String, mailbox: String): PeerLink { asked += mailbox; val me = Side(); val other = synchronized(waiting) { waiting.remove(mailbox).also { if (it == null) waiting[mailbox] = me } }
        if (other != null) { me.ready.complete(other); other.ready.complete(me) } else try { withTimeout(waitMs) { me.ready.await() } } catch (e: Throwable) { synchronized(waiting) { if (waiting[mailbox] === me) waiting.remove(mailbox) }; throw if (e is TimeoutCancellationException) java.io.IOException("the other app is not at the relay") else e }
        return me }
}

class TeamTest {
    private val f = SimFactory(3, now = { T0 }); private val mod = f.users[7]; private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private inner class Side(name: String, var now: Long = T0) { val store = memoryStore(name, clock = { now }); val id = store.open(); val book = TeamBook(store, io)
        fun tell(other: Side, locked: Boolean = false) = other.book.take(book.records(), locked)
        fun players() = store.players(id).map { listOf(it.name, it.game_id, it.state, it.pos, it.added_by, it.added_at, it.done_at, it.command_at, it.comment_key, it.stamp) }
        fun waiting() = store.players(id).filter { it.state == PlayerState.WAITING }.map { it.name }
        fun hear(vararg m: RawMessage) = store.feed(id, m.toList())
        fun lists() = Triple(players(), book.vips.value, book.guests.value) }
    private fun meet(a: Side, b: Side) = repeat(3) { a.tell(b); b.tell(a) }

    // ------------------------------------------------------------------ the lists

    @Test fun `history transfers players older than two days and honours locked lists`() = runBlocking {
        val pc = Side("PC")
        val phone = Side("Phone")
        pc.store.addPlayers(pc.id, listOf(PlayerCommand.Add("Akim", "77337733", null)))
        pc.store.setStatus(pc.id, LiveStore.ENDED, T0 + 5000)
        pc.now += 4 * 86_400_000L
        phone.now = pc.now
        assertTrue(pc.store.recentPlayers().isEmpty())
        val source = SyncEngine(pc.store)
        var locked = true
        val team = TeamSide(phone.book::records, { locked }, { _, records -> phone.book.take(records, locked) })
        suspend fun sync() = SyncEngine(phone.store).archive.pull("pc", pc.store.epoch, { null }, {}, team) { source.answer(it)!! }
        sync()
        assertTrue(phone.waiting().isEmpty())
        locked = false
        sync()
        assertEquals(listOf("Akim"), phone.waiting())
        sync()
        assertEquals(1, phone.players().size)
    }

    @Test fun `both see the same lists, whoever changed them and whoever was away`() {
        val pc = Side("PC"); val phone = Side("Phone"); val akim = f.chat(mod, "!main Akim 737373737", T0 + 1_000); val siti = f.chat(mod, "!main Siti 848484848", T0 + 2_000)
        pc.hear(akim, siti); phone.hear(akim); meet(pc, phone); assertEquals(listOf("Akim", "Siti"), phone.waiting(), "written while the phone was away"); assertEquals(pc.players(), phone.players())
        // The phone receives the same comment afterwards: nobody appears twice.
        phone.hear(siti); assertEquals(pc.players(), phone.players()); pc.now = T0 + 5_000; phone.now = T0 + 5_000; pc.store.setPlayer(pc.id, "737373737", PlayerState.DONE); pc.tell(phone); assertEquals(listOf("Siti"), phone.waiting()); assertNotNull(phone.store.players(phone.id).first { it.name == "Akim" }.done_at)
        phone.now += 1_000; phone.store.setPlayer(phone.id, "737373737", PlayerState.WAITING); phone.tell(pc); assertEquals(listOf("Akim", "Siti"), pc.waiting(), "undone on the phone, the place is kept")
        // Both change the same thing while apart: the later one counts on both sides, in whatever order they hear of it.
        pc.now = T0 + 20_000; pc.store.setPlayer(pc.id, "848484848", PlayerState.DONE); phone.now = T0 + 21_000; phone.store.setPlayer(phone.id, "848484848", PlayerState.REMOVED); meet(phone, pc); assertEquals(listOf("Akim"), pc.waiting()); assertEquals(pc.players(), phone.players()); assertEquals(1, pc.players().size)
        // By hand, behind those who came before.
        pc.now = T0 + 30_000; val watch = QueueWatch(); fun look() = phone.store.players(phone.id).let { l -> watch.look(phone.id, l, l.filter { it.state == PlayerState.WAITING }.map { Waiting(it.game_id, it.displayName) }, T0 + 80_000) }
        look(); pc.store.addPlayers(pc.id, PlayerCommands.read("Mei 515151515\nRaj 616161616")); pc.tell(phone); assertEquals(null to "2 new players", look()!!.first.news, "these pop up on the phone"); assertEquals(listOf("Akim", "Mei", "Raj"), phone.waiting()); pc.tell(phone); assertNull(look(), "once")
    }
    @Test fun `VIPs and special guests are shared, also when they are deleted`() {
        val pc = Side("PC"); val phone = Side("Phone"); pc.book.saveVip(Vip(name = "Akim", matches = 3)); phone.book.addGuest("dato.amir"); meet(pc, phone); assertEquals("Akim" to 3, phone.book.vips.value.single().let { it.name to it.matches }); assertEquals("dato.amir", pc.book.guests.value.single().handle)
        phone.now += 10; phone.book.useVipMatch(phone.book.vips.value.single().id); phone.tell(pc); assertEquals(2, pc.book.vips.value.single().matches)
        pc.now += 20; pc.book.removeVip(pc.book.vips.value.single().id); pc.book.removeGuest("dato.amir"); meet(phone, pc); assertTrue(phone.book.vips.value.isEmpty()); assertTrue(phone.book.guests.value.isEmpty()); assertTrue(pc.book.vips.value.isEmpty(), "what is gone does not come back from the other side")
        phone.now += 100; phone.book.addGuest("dato.amir"); meet(pc, phone); assertEquals(1, pc.book.guests.value.size, "added again later")
        // The same person on both sides while they were apart: one is left, the same one everywhere.
        pc.now += 1_000; pc.book.saveVip(Vip(name = "Farah", matches = 1)); phone.now += 2_000; phone.book.saveVip(Vip(name = "FARAH 🔥", matches = 5)); meet(pc, phone); assertEquals(listOf(5), pc.book.vips.value.map { it.matches }); assertEquals(pc.book.vips.value, phone.book.vips.value)
        phone.book.came("dato.amir", Came(T0 + 500, "Dato Amir", null, "77")); phone.tell(pc); pc.tell(phone); assertEquals("Dato Amir", pc.book.came.value["dato.amir"]!!.name); phone.book.came("dato.amir", Came(T0 + 400)); assertEquals(T0 + 500, phone.book.came.value["dato.amir"]!!.at)
    }
    @Test fun `whatever happens in whatever order, both end up with the same lists`() {
        repeat(60) { round -> val r = Random(round); val pc = Side("PC"); val phone = Side("Phone"); val sides = listOf(pc, phone); val names = listOf("Akim", "Siti", "Mei", "Raj", "Ali"); var t = T0; val skew = longArrayOf(0, r.nextLong(-90_000, 90_000))
            fun game(i: Int) = "${737_373_000 + i}"
            repeat(80) { t += r.nextLong(1, 4_000); sides.forEachIndexed { i, s -> s.now = t + skew[i] }; val s = sides[r.nextInt(2)]; val i = r.nextInt(names.size)
                when (r.nextInt(10)) {
                    0, 1 -> { val m = f.chat(mod, if (r.nextInt(4) == 0) "!buang ${game(i)}" else "!main ${names[i]} ${game(i)}", t); val who = r.nextInt(4); if (who != 0) pc.hear(m); if (who != 1) phone.hear(m) }
                    2 -> s.store.addPlayers(s.id, listOf(PlayerCommand.Add(names[i], game(i))))
                    3, 4 -> s.store.setPlayer(s.id, game(i), listOf(PlayerState.DONE, PlayerState.WAITING, PlayerState.REMOVED)[r.nextInt(3)])
                    5 -> s.book.saveVip(Vip(name = names[i], matches = r.nextInt(1, 9)))
                    6 -> s.book.vips.value.randomOrNull(r)?.let { if (r.nextBoolean()) s.book.useVipMatch(it.id) else s.book.removeVip(it.id) }
                    7 -> if (r.nextBoolean()) s.book.addGuest(names[i].lowercase()) else s.book.removeGuest(names[i].lowercase())
                    else -> { val (from, to) = if (r.nextBoolean()) pc to phone else phone to pc; to.book.take(from.book.records().shuffled(r).take(r.nextInt(1, 40)), false) }
                } }
            meet(pc, phone); assertEquals(pc.lists(), phone.lists(), "round $round"); assertEquals(pc.book.records().toSet(), phone.book.records().toSet(), "round $round, all of it"); assertEquals(pc.book.vips.value.size, pc.book.vips.value.map { Vips.nameKey(it.name) }.toSet().size) }
    }
    @Test fun `closed lists stay as the streamer has them, and nothing is lost when they are opened again`() {
        val pc = Side("PC"); val phone = Side("Phone"); val akim = f.chat(mod, "!main Akim 737373737", T0 + 1_000); pc.hear(akim); phone.hear(akim); phone.book.saveVip(Vip(name = "Farah", matches = 3)); meet(pc, phone)
        // Changed on the computer while it could not know that the lists are closed.
        pc.now += 60_000; pc.store.setPlayer(pc.id, "737373737", PlayerState.DONE); pc.book.useVipMatch(pc.book.vips.value.single().id); pc.book.addGuest("dato.amir"); pc.hear(f.chat(mod, "!main Siti 848484848", T0 + 70_000))
        repeat(2) { pc.tell(phone, locked = true); phone.tell(pc) }
        assertEquals(listOf("Akim", "Siti"), phone.waiting(), "what moderators write in the chat still counts"); assertEquals(3, phone.book.vips.value.single().matches); assertTrue(phone.book.guests.value.isEmpty())
        assertEquals(listOf("Akim", "Siti"), pc.waiting(), "the computer goes back to what the phone has"); assertEquals(3, pc.book.vips.value.single().matches); assertEquals(1, pc.book.guests.value.size, "what the phone never had is kept for later")
        meet(pc, phone); assertEquals(pc.lists(), phone.lists()); assertEquals(1, phone.book.guests.value.size)
    }
    @Test fun `nonsense from the other side changes nothing`() {
        val a = Side("A"); a.book.addGuest("dato.amir"); val before = a.book.records(); val far = T0 + 500L * 86_400_000; fun seat(id: String, body: String, at: Long = T0 + 9) = Shared("PLAYER", id, at, body)
        val fine = """{"game":"1","name":"x","state":"WAITING","pos":1,"at":1}"""
        a.book.take(listOf(Shared("GUEST", "dato.amir", far), Shared("GUEST", "x", T0, "{"), Shared("GUEST", "x", T0, """{"handle":"y"}"""), Shared("VIP", "1", T0, """{"id":"2","name":"Evil"}"""), Shared("NEW", "1", T0, "x"), Shared("GUEST", "a".repeat(100), T0, "{}"), Shared("GUEST", "z", T0, "x".repeat(5_000)), Shared("CAME", "z", T0, """{"at":5}"""),
            seat("room:1", fine), seat(":1", fine), seat("$ROOM:1", "{}"), seat("$ROOM:1", fine.replace("WAITING", "KING")), seat("$ROOM:1", fine, far)), false)
        assertEquals(before, a.book.records())
    }
    @Test fun `VIPs of version 1_9 are taken over once, and stay after a restart`() = runBlocking<Unit> {
        val file = Files.createTempDirectory("lr-team").toFile().resolve("a.db").path; var s = fileStore(file); s.putSetting("vip_players", """[{"name":"Mei","matches":2,"addedAt":0,"id":"b"},{"gameId":"#5","name":"Old","until":99,"addedAt":7}]""")
        val b = TeamBook(s, io); assertEquals(listOf("Mei" to "b", "Old" to "g:5"), b.vips.value.map { it.name to it.id }); b.removeVip("b"); b.addGuest("dato.amir")
        val note = Announcement("Next match 🎮", enabled = false, colour = 4, smoke = 50, upright = PopupPlace(.8f, .2f))
        b.announce(note.copy(enabled = true, upright = PopupPlace(.3f, .2f)))
        val drag = AnnouncementDrag(false, b.announcement.value.upright, 100f, 100f, 8)
        drag.move(500f, 100f, 800, 1500)
        b.moveAnnouncement(drag)
        assertEquals(note.upright, b.announcement.value.upright)
        b.announce(b.announcement.value.copy(enabled = false))
        assertFailsWith<IllegalArgumentException> { b.announce(note.copy(text = "a".repeat(161))) }
        assertFailsWith<IllegalArgumentException> { b.announce(note.copy(colour = 5)) }
        assertFailsWith<IllegalArgumentException> { b.announce(note.copy(upright = PopupPlace(2f, -1f))) }
        delay(400); s.close(); s = fileStore(file)
        val again = TeamBook(s, io); assertEquals(note, again.announcement.value); assertEquals(listOf("Old"), again.vips.value.map { it.name }, "not taken over a second time"); assertEquals("dato.amir", again.guests.value.single().handle); assertNotNull(s.setting("vip_players")); s.close()
        val broken = memoryStore(); broken.putSetting("vip_players", "not json"); assertTrue(TeamBook(broken, io).vips.value.isEmpty()); assertEquals("not json", broken.setting("vip_players.unreadable"))
    }

    // ------------------------------------------------------------------ special guests

    private fun ev(m: RawMessage, room: String = ROOM) = (Normalizer("x").normalize(m, room) as Normalizer.Result.Event).event
    @Test fun `a guest is announced every time they join, or at the first thing they do`() {
        val who = f.users[3]; val on = setOf(who.handle); val w = GuestWatch(); fun see(m: RawMessage, room: String = ROOM) = w.see(ev(m, room), on, mapOf("${f.users[9].id}" to who.handle))
        fun guest(joined: Boolean, tell: Boolean) = Sight(AlertKind.GUEST, who.handle, joined, tell)
        val sec = 1_000L; val min = 60 * sec
        assertNull(see(f.join(f.users[4], T0))); assertEquals(guest(true, true), see(f.join(who, T0))); assertNull(see(f.chat(who, "hai", T0 + min))); assertNull(see(f.chat(who, "hai", T0 + 10 * min)), "still the same visit"); assertEquals(guest(false, true), see(f.chat(who, "hai", T0 + 50 * min)), "TikTok does not report every join: who was quiet for so long was gone")
        // Out and in again: the owner came back three times and was announced once until 1.10.
        assertEquals(true, see(f.join(who, T0 + 51 * min))?.tell); assertEquals(true, see(f.join(who, T0 + 53 * min))?.tell)
        for (n in 1..5) {
            val join = f.join(who, T0 + 53 * min + n * sec)
            assertEquals(true, see(join)?.tell)
            assertNull(see(join), "same event delivered twice")
        }; assertEquals(true, see(f.join(who, T0 + 56 * min))?.tell)
        // TikTok said nothing about the join.
        val other = "7000000000000000002"; assertNull(see(f.viewers(5, T0 + 80 * min), other)); assertEquals(guest(false, true), see(f.like(who, 5, 5, T0 + 90 * min), other)); assertNull(see(f.gift(who, SimFactory.ROSE, time = T0 + 91 * min), other))
        assertEquals(who.handle, see(f.join(f.users[9], T0 + 200 * min))?.handle, "renamed, but known by TikTok's number"); assertNull(GuestWatch().see(ev(f.join(who, T0)), emptySet(), emptyMap()))
        // After a restart in the middle of a LIVE nobody is announced a second time.
        var kept = emptyMap<String, Long>(); GuestWatch(save = { kept = it }).see(ev(f.join(who, T0)), on, emptyMap()); assertNull(GuestWatch(kept).see(ev(f.chat(who, "hai", T0 + 40 * min)), on, emptyMap()), "nobody knows how long they were quiet")
    }
    @Test fun `Super Fans, moderators and fans are known by their badge, and the list wins`() {
        val min = 60_000L; val w = GuestWatch(); fun who(n: Int, b: Badges) = f.users[n].copy(badges = b)
        fun see(u: SimUser, at: Long, guests: Set<String> = emptySet(), join: Boolean = true, room: String = ROOM, known: Map<String, Int> = emptyMap(), watch: GuestWatch = w) = watch.see(ev(if (join) f.join(u, T0 + at) else f.chat(u, "hai", T0 + at), room), guests, emptyMap(), "streamer") { known }
        val both = who(3, Badges(superFan = true, moderator = true, fanLevel = 11)); val mod = who(4, Badges(moderator = true, fanLevel = 7)); val fan = who(6, Badges(fanLevel = 4))
        assertEquals(Sight(AlertKind.SUPER_HERE, null, true, true, 11), see(both, 0)); assertEquals(Sight(AlertKind.MOD_HERE, null, true, true, 7), see(mod, 0)); assertEquals(Sight(AlertKind.FAN_HERE, null, true, true, 4), see(fan, 0)); assertNull(see(who(9, Badges(subscriber = true)), 0), "nobody special")
        assertEquals(AlertKind.GUEST, see(fan, 1 * min, setOf(fan.handle), watch = GuestWatch())?.kind); assertNull(see(SimUser(5, "Streamer", "S", Badges(moderator = true)), 0), "not in their own LIVE")
        // They may come and go: once in half an hour is enough. Without a join, once in a LIVE.
        assertNull(see(fan, 5 * min)); assertNull(see(fan, 29 * min)); assertNull(see(fan, 45 * min, join = false)); assertEquals(true, see(fan, 46 * min)?.tell); assertEquals(true, see(both, 1 * min)?.tell, "a Super Fan every time, like a guest"); assertEquals(true, see(both, 1 * min + 2_000)?.tell); assertEquals(true, see(both, 2 * min)?.tell); assertNull(see(both, 11 * min, join = false)); assertEquals(Sight(AlertKind.SUPER_HERE, null, false, true, 11), see(both, 21 * min, join = false)); assertNull(see(mod, 40 * min, join = false), "a moderator is not told so often"); assertEquals(false, see(both, 80 * min, join = false, room = "7000000000000000002")?.joined)
        // A level higher than the last one known, from this LIVE or an earlier one, is news at any time, once.
        val g = GuestWatch(); val id = "${fan.id}"; assertEquals(true, see(who(6, Badges(fanLevel = 5)), 0, known = mapOf(id to 4), watch = g)?.reached); assertNull(see(who(6, Badges(fanLevel = 5)), min, watch = g)); assertEquals(6 to true, see(who(6, Badges(fanLevel = 6)), 2 * min, join = false, watch = g)?.let { it.level to it.reached })
        assertEquals(false, see(who(7, Badges(fanLevel = 9)), 0, watch = g)?.reached, "the first level we see is no news"); assertNull(see(fan, 3 * min, watch = g), "an older badge")
        var kept = emptyMap<String, Long>(); GuestWatch(save = { kept = it }).see(ev(f.join(who(6, Badges(fanLevel = 5)), T0)), emptySet(), emptyMap()) { mapOf(id to 4) }; assertNull(see(who(6, Badges(fanLevel = 5)), min, known = mapOf(id to 4), watch = GuestWatch(kept)), "not again after a restart")
    }
    @Test fun `the like goal is the same on both devices`() {
        val (a, b) = Side("A") to Side("B"); fun goal(s: Side, likes: Long, room: String? = ROOM) = s.book.goal(room).at(likes).second
        assertEquals(listOf(10_000L, 20_000, 30_000), listOf(goal(a, 0), goal(a, 10_000), goal(a, 25_000)))
        // Before the first one is reached the number is the new first one.
        a.book.setGoal(5_000, ROOM, 800); meet(a, b); assertEquals(5_000, goal(b, 800)); assertEquals(5_000, goal(b, 0, "7000000000000000002"))
        // Later it is for this LIVE only, counts instead of the automatic ones, and the automatic ones go on after it.
        b.book.setGoal(18_000, ROOM, 5_200); meet(a, b); assertEquals(listOf(18_000L, 18_000, 20_000), listOf(5_200L, 17_999, 18_000).map { goal(a, it) }); assertEquals(5_000, goal(a, 0, "7000000000000000002"))
        a.book.setGoal(0, ROOM, 6_000); meet(a, b); assertFalse(b.book.goal(ROOM).on); b.book.setGoal(9_000, ROOM, 6_000); meet(a, b); assertEquals(9_000, goal(a, 6_000))
        // The streamer has closed the lists.
        b.book.setGoal(1_000_000, null, 0); b.tell(a, locked = true); a.tell(b); assertEquals(9_000, goal(a, 0)); assertEquals(9_000, goal(b, 0))
    }
    @Test fun `the switch for comments is one for both, and the last press counts`() {
        val (a, b) = Side("A") to Side("B"); assertFalse(a.book.chat.value || b.book.chat.value); a.book.setChat(true); meet(a, b); assertTrue(b.book.chat.value); b.book.setChat(false); meet(a, b); assertFalse(a.book.chat.value)
        // While they are apart both press, and also when the streamer has closed the lists.
        a.book.setChat(true); Thread.sleep(3); b.book.setChat(true); Thread.sleep(3); b.book.setChat(false); meet(a, b); assertFalse(a.book.chat.value || b.book.chat.value); b.book.setChat(true); b.tell(a, locked = true); assertTrue(a.book.chat.value)
        // An older version does not know it and says nothing about it; nonsense is ignored.
        a.book.take(listOf(Shared(TeamBook.SWITCH, "chat", System.currentTimeMillis() + 5_000, "nonsense"), Shared(TeamBook.SWITCH, "other", System.currentTimeMillis() + 5_000, """{"on":false}""")), false); assertTrue(a.book.chat.value); assertEquals(1, a.book.records().count { it.kind == TeamBook.SWITCH })
    }
    @Test fun `a guest stands above everything, one at a time, for eight seconds`() {
        var now = 1_000_000L; val out = ArrayList<AlertKind>(); val e = AlertEngine(AlertConfig(gift = AlertRule(sound = "file:g"), guest = AlertRule(sound = "file:x")), { now }) { k, _, o, _ -> if (o == AlertOutcome.MERGED) out += k }; fun kinds() = e.cards.value.map { it.kind }
        fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        repeat(6) { e.offer(ev(f.gift(f.users[it], if (it == 1) SimFactory.LION else SimFactory.ROSE, 1, true))) }; assertEquals(3, kinds().size); while (e.nextSound() != null) { }
        e.guest("Dato Amir", null, "1", ROOM, "m:1", true); e.guest("Kak Siti", null, "2", ROOM, "m:2", false); assertEquals("Dato Amir" to true, e.cards.value.first().let { it.name to it.joined }, "at once, although every place was taken"); assertEquals(3, kinds().size); assertEquals(1, kinds().count { it == AlertKind.GUEST }); assertTrue(AlertKind.BIG_GIFT in kinds(), "a big gift stays"); assertEquals(AlertKind.GUEST, e.nextSound()!!.kind)
        wait(7_800); assertEquals("Dato Amir", e.cards.value.first().name); wait(400); assertEquals("Kak Siti" to false, e.cards.value.first().let { it.name to it.joined }); wait(8_200); assertTrue(e.cards.value.isEmpty()); assertTrue(AlertKind.GUEST !in out, "never two in one pop-up")
        e.configure(AlertConfig(guest = AlertRule(enabled = false))); e.guest("Dato Amir", null, "1", ROOM, "m:3", true); assertTrue(e.cards.value.isEmpty())
        val one = AlertEngine(AlertConfig(), { now }, { 1 }); one.offer(ev(f.gift(f.users[1], SimFactory.LION))); one.guest("Dato Amir", null, "1", ROOM, null, true); assertEquals(listOf(AlertKind.GUEST), one.cards.value.map { it.kind }); repeat(85) { now += 100; one.tick() }; assertEquals(listOf(AlertKind.BIG_GIFT), one.cards.value.map { it.kind }, "the gift gets its turn afterwards")
    }

    // ------------------------------------------------------------------ invitations

    @Test fun `an invitation is one text that says nothing by itself`() {
        val i = Invite(Crypto.b64(Crypto.random(16)), Crypto.random(32), "https://relay.example.dev", (T0 / 60_000 + 1_440) * 60_000); val link = i.link(); println("INVITE ${link.length} letters"); assertTrue(link.startsWith("https://relay.example.dev/i#LRI1"))
        for (t in listOf(link, i.code(), "  jom $link ok", "$link\n", link.replace("#", "/x#"))) { val b = Invite.parse(t); assertNotNull(b, t); assertEquals(listOf(i.pairId, i.relay, i.expiresAt), listOf(b.pairId, b.relay, b.expiresAt)); assertContentEquals(i.secret, b.secret) }
        for (t in listOf("", "LRI1", link.dropLast(1), link.dropLast(20), i.code().replaceRange(30, 31, if (i.code()[30] == 'A') "B" else "A"), "K7QM-4XRD")) assertNull(Invite.parse(t), t); assertTrue(Invite.looksLike(link.dropLast(5)))
        for (r in listOf("http://relay.example.dev", "https://a.b/path", "https://user@a.b", "ftp://a", "https://a b", "http://192.168.0.1:80")) { assertFalse(Invite.usable(r), r); assertNull(Invite.parse(i.copy(relay = r).code()), r) }; assertTrue(Invite.usable("http://127.0.0.1:8799"))
    }
    private inner class Node(val store: LiveStore, val host: Boolean, val relay: RelayDialer, scope: CoroutineScope, name: String = if (host) "PC" else "Phone", var phase: String = "IDLE", now: () -> Long = System::currentTimeMillis, udp: Int = 43_900) { val joined = CompletableDeferred<String>(); val book = TeamBook(store, io); var locked = false; var refuse = 0; val beats = java.util.concurrent.atomic.AtomicInteger()
        val m = PeerManager(store, host, name, if (host) "windows" else "android", Diagnostics(null), scope, { beats.incrementAndGet(); Beat(phase, ROOM.takeIf { phase == "CONNECTED" }, phase == "CONNECTED") }, { ROOM }, relay, tcpPort = 0, udpPort = udp + if (host) 0 else 1, clock = now, retryMs = listOf(50), beatMs = 100, syncMs = 200,
            team = TeamSide(book::records, { locked }, { _, r -> book.take(r, locked) }), joined = { _, n -> joined.complete(n) }, idleBeatMs = 2_000)
        suspend fun online() = m.peers.first { l -> l.any { it.online && it.told } }.first { it.online } }
    private fun net(block: suspend CoroutineScope.(CoroutineScope) -> Unit) = runBlocking<Unit> { withTimeout(25_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try { block(s) } finally { s.cancel() } } }

    @Test fun `the phone accepts while the laptop is closed, and they pair when it is opened again`() = net { s ->
        val relay = MemoryRelay(400); val a = memoryStore("PC"); val pc = Node(a, true, relay, s); pc.m.start(); val i = pc.m.createInvite("https://relay.example.dev/"); assertEquals("https://relay.example.dev", i.relay); assertNotNull(pc.m.invite.value); pc.book.addGuest("dato.amir"); delay(200); pc.m.stop()
        val phone = Node(memoryStore("Phone"), false, relay, s); phone.m.start(); phone.m.accept(Invite.parse(i.link())!!); delay(900); assertNotNull(phone.m.waiting.value); assertFalse(phone.joined.isCompleted)
        // The phone app is closed and opened as well meanwhile: it still waits.
        phone.m.stop(); val phone2 = Node(phone.store, false, relay, s); phone2.m.start(); assertNotNull(phone2.m.waiting.value)
        val later = Node(a, true, relay, s); later.m.start(); assertNotNull(later.m.invite.value, "kept over the restart"); assertEquals("PC", phone2.joined.await()); assertNull(phone2.m.waiting.value)
        assertEquals("Relay", phone2.online().transport); later.online(); assertNull(later.m.invite.value); assertEquals("dato.amir", phone2.book.guests.first { it.isNotEmpty() }.single().handle, "the lists came along"); assertNull(a.setting("open_invite")); assertNull(phone2.store.setting("waiting_invite"))
        // Used once: somebody else with the same link gets nothing.
        val other = Node(memoryStore("Other"), false, relay, s, udp = 43_910); other.m.start(); other.m.accept(i); delay(900); assertFalse(other.joined.isCompleted); assertEquals(1, later.m.peers.value.size)
        // Invited once more: one entry for the same phone, not two.
        val again = later.m.createInvite("https://relay.example.dev"); other.m.forgetInvite(); phone2.m.accept(again); while (later.m.peers.value.singleOrNull()?.peerId != again.pairId || phone2.m.peers.value.singleOrNull()?.peerId != again.pairId) delay(20); phone2.online()
    }
    @Test fun `an answer that got lost does not use up the invitation, but another phone cannot take it`() = net { s ->
        val relay = MemoryRelay(300); val pc = Node(memoryStore("PC"), true, relay, s); pc.m.start(); val i = pc.m.createInvite("https://relay.example.dev"); val hello = Hello("Phone", "Phone", "android", "1", listOf(1, 1), listOf(1, 1), "e")
        suspend fun ask(h: Hello): Msg { while (true) { val link = try { relay.connect(i.relay, PeerManager.mailbox(i.secret)) } catch (_: java.io.IOException) { continue }; val p = PeerSession(SecureLink.asClient(link, i.pairId, i.secret)) { null }; val run = launch { runCatching { p.run() } }; try { return p.request(Msg("PAIR", hello = h), 3_000) } finally { p.close(); run.join() } } }
        val first = ask(hello).secret; assertNotNull(first); assertNull(pc.m.invite.value, "not offered any more"); delay(200); assertEquals(first, ask(hello).secret, "the same phone may ask again"); delay(200); assertEquals("USED", assertFailsWith<PeerError> { ask(hello.copy(deviceId = "Thief")) }.message)
    }
    @Test fun `invitations end by themselves, or when they are cancelled`() = net { s ->
        var now = System.currentTimeMillis(); val relay = MemoryRelay(200); val pc = Node(memoryStore("PC"), true, relay, s, now = { now }); pc.m.start(); val i = pc.m.createInvite("https://relay.example.dev"); val box = PeerManager.mailbox(i.secret); while (!relay.present(box)) delay(10)
        pc.m.cancelInvite(); delay(100); assertFalse(relay.present(box)); assertNull(pc.m.invite.value); val j = pc.m.createInvite("https://relay.example.dev"); assertNotEquals(i.pairId, j.pairId); now += 23 * 3_600_000L; delay(500); assertNotNull(pc.m.invite.value)
        val phone = Node(memoryStore("Phone"), false, MemoryRelay(100), s, now = { now }); phone.m.start(); phone.m.accept(j); delay(200); now += 3_700_000L; pc.m.invite.first { it == null }; assertTrue(phone.m.refused.first { it != null }!!.contains("expired")); assertNull(phone.m.waiting.value); assertFailsWith<IllegalArgumentException> { pc.m.createInvite("http://plain.example") }
    }

    // ------------------------------------------------------------------ over the connection

    @Test fun `changes arrive at once, and signals are rare while nothing is recorded`() = net { s ->
        val relay = MemoryRelay(); val pc = Node(memoryStore("PC"), true, relay, s); val phone = Node(memoryStore("Phone"), false, relay, s); pc.m.start(); phone.m.start(); phone.m.accept(pc.m.createInvite("https://relay.example.dev")); pc.online(); phone.online(); assertTrue(pc.m.peers.value.single().team)
        val quiet = pc.beats.get(); delay(1_000); assertTrue(pc.beats.get() - quiet <= 6, "idle: ${pc.beats.get() - quiet}")
        val t = System.nanoTime(); pc.book.addGuest("dato.amir"); pc.m.tell(); phone.book.guests.first { it.size == 1 }; println("LIST on the phone after ${(System.nanoTime() - t) / 1_000_000} ms")
        // One of them records: both speak up often again, at once.
        phone.phase = "CONNECTED"; phone.m.beatNow(); pc.m.peers.first { it.single().health?.beat?.recording == true }; val busy = phone.beats.get(); delay(1_000); assertTrue(phone.beats.get() - busy >= 8, "recording: ${phone.beats.get() - busy}")
        // Closed on the phone, and opened again: what the computer had changed meanwhile arrives then.
        phone.locked = true; phone.m.tell(); pc.m.peers.first { it.single().locked }; pc.book.addGuest("bos.agency"); pc.m.tell(); delay(500); assertEquals(1, phone.book.guests.value.size); phone.locked = false; phone.m.tell(); phone.book.guests.first { it.size == 2 }; assertFalse(pc.m.peers.value.single().locked)
        phone.m.stop(); pc.m.peers.first { !it.single().online }; pc.book.removeGuest("bos.agency"); val back = Node(phone.store, false, relay, s); back.m.start(); back.book.guests.first { it.size == 1 }
    }
    @Test fun `an app without lists of its own is left in peace`() = net { s ->
        val relay = MemoryRelay(); val pc = Node(memoryStore("PC"), true, relay, s); pc.m.start(); val old = PeerManager(memoryStore("Phone"), false, "Old phone", "android", Diagnostics(null), s, { Beat("IDLE") }, { null }, relay, tcpPort = 0, udpPort = 43_920, retryMs = listOf(50), beatMs = 100); old.start(); pc.book.addGuest("dato.amir"); old.accept(pc.m.createInvite("https://relay.example.dev"))
        pc.m.peers.first { l -> l.any { it.online && it.health != null } }; delay(400); assertFalse(pc.m.peers.value.single().team); assertTrue(pc.m.peers.value.single().online)
    }

    // ------------------------------------------------------------------ two whole apps

    @Test fun legacyPairingKeepsOfflinePhoneAndRequiresChoiceIfAmbiguous() = runBlocking<Unit> {
        withTimeout(40_000) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val relay = MemoryRelay()
                val host = Fake("windows", "Original", relay)
                val db = host.openStore(Mode.PRODUCTION)
                fun saved(id: String) {
                    db.update { it.putPeer(id, PeerManager.HOST, id, "unused", null, null, null, db.clock()) }
                    db.putSetting("device_of:$id", id)
                }
                saved("Alpha")
                val pc = AppCore(host, s)
                val original = ScreenTarget("Alpha", "Alpha")
                assertNull(pc.screen.value)
                assertEquals(listOf(original), pc.streamingPhones())
                pc.start()
                val phone = AppCore(Fake("android", "Beta", relay), s).also { it.start() }
                phone.peers.accept(pc.peers.createInvite("https://relay.example.dev"))
                phone.peers.peers.first { links -> links.any { original in it.health?.beat?.phones.orEmpty() } }
                assertNull(pc.screen.value)
                assertNull(phone.screen.value)
                assertFalse(phone.isScreen())
                assertTrue(original in phone.streamingPhones())
                assertTrue(pc.self !in phone.streamingPhones())
                pc.selectScreen(original)
                phone.screen.first { it == original }
                assertFalse(phone.isScreen())
                pc.peers.peers.first { it.any { p -> p.online } }
                val link = phone.peers.peers.first { it.any { p -> p.online } }.single()
                phone.peers.stop()
                pc.peers.peers.first { it.none { p -> p.online } }
                assertEquals(original, phone.screen.value)
                pc.peers.removePairing(link.peerId)
                assertEquals(original, pc.screen.value)
                // An offline client cannot infer revocation from silence. Remove its saved link locally.
                phone.peers.removePairing(link.peerId)
                phone.peers.peers.first { it.isEmpty() }
                assertNull(phone.screen.value)
                assertTrue(phone.isScreen())
                assertNull(AppCore(phone.platform, s).screen.value)
                pc.peers.stop()
                assertEquals(original, AppCore(host, s).screen.value)

                val ambiguous = Fake("windows", "Old", relay)
                val old = ambiguous.openStore(Mode.PRODUCTION)
                for (name in listOf("A", "B")) {
                    old.update { it.putPeer(name, PeerManager.HOST, name, "unused", null, null, null, old.clock()) }
                    old.putSetting("device_of:$name", name)
                }
                val upgraded = AppCore(ambiguous, s)
                assertNull(upgraded.screen.value)
                upgraded.selectScreen(ScreenTarget("A", "A"))
                assertEquals("A", upgraded.screen.value?.id)
            } finally { s.cancel() }
        }
    }

    @Test fun removalIsScopedToOneLinkAndDoesNotCarryTheOldRole() = runBlocking<Unit> {
        withTimeout(50_000) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val relay = MemoryRelay()
                fun device(name: String, os: String = "android") =
                    AppCore(Fake(os, name, relay), s).also { it.start() }
                suspend fun pair(host: AppCore, phone: AppCore): String {
                    phone.peers.accept(host.peers.createInvite("https://relay.example.dev"))
                    val p = host.peers.peers.first { it.any { p -> p.online && p.deviceId == phone.self.id } }
                        .first { it.deviceId == phone.self.id }
                    phone.peers.peers.first { it.any { r -> r.online && r.peerId == p.peerId } }
                    return p.peerId
                }
                val host = device("Laptop", "windows")
                val pc = device("Other", "windows")
                val a = device("Alpha")
                val b = device("Beta")
                val alphaLink = pair(host, a)
                assertNull(a.screen.value)
                assertFalse(a.isScreen())
                host.selectScreen(a.self)
                a.screen.first { it == a.self }
                val betaLink = pair(host, b)
                b.screen.first { it == a.self }
                val more = pair(pc, b)
                pc.screen.first { it == a.self }
                b.peers.removePairing(more)
                pc.peers.peers.first { it.isEmpty() }
                b.peers.peers.first { it.size == 1 }
                assertEquals(a.self, b.screen.value)
                host.peers.removePairing(betaLink)
                b.peers.peers.first { it.isEmpty() }
                b.screen.first { it == null }
                host.peers.peers.first { it.size == 1 }
                assertTrue(b.isScreen())
                assertEquals(a.self, host.screen.value)
                assertEquals(alphaLink, host.peers.peers.value.single().peerId)
                pair(pc, b)
                assertNull(pc.screen.value)
                assertNull(b.screen.value)
                pc.selectScreen(b.self)
                b.screen.first { it == b.self }
                assertEquals(b.self, pc.screen.value)
                assertEquals(a.self, host.screen.value)
                val c = device("Gamma")
                pair(host, c)
                c.screen.first { it == a.self }
                host.peers.removePairing(alphaLink)
                c.screen.first { it == null }
                assertFalse(c.isScreen())
                host.selectScreen(c.self)
                c.screen.first { it == c.self }
            } finally { s.cancel() }
        }
    }

    @Test fun manualChoiceSurvivesOfflineAndRejectsOldAutoAssignments() = runBlocking<Unit> {
        withTimeout(40000) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val relay = MemoryRelay()
                val pc = AppCore(Fake("windows", "PC", relay), s).also { it.start() }
                val a = AppCore(Fake("android", "A", relay), s).also { it.start() }
                val b = AppCore(Fake("android", "B", relay), s).also { it.start() }
                val auto = LiveJson.encodeToString(ScreenTarget.serializer(), b.self)
                val book = TeamBook(pc.production.store, s)
                book.take(listOf(Shared("SWITCH", "screen", 1, auto)), false)
                assertNull(book.screen.value)
                a.peers.accept(pc.peers.createInvite("https://relay.example.dev"))
                pc.peers.screens.first { it.any { p -> p.target == a.self } }
                assertNull(pc.screen.value)
                pc.selectScreen(a.self)
                a.screen.first { it == a.self }
                a.peers.stop()
                pc.peers.peers.first { it.none { p -> p.online } }
                b.peers.accept(pc.peers.createInvite("https://relay.example.dev"))
                b.screen.first { it == a.self }
                assertFalse(b.isScreen())
                assertEquals(a.self, pc.screen.value)
                b.peers.peers.first { links -> links.any { a.self in it.health?.beat?.phones.orEmpty() } }
                b.selectScreen(b.self)
                pc.screen.first { it == b.self }
                b.selectScreen(a.self)
                pc.screen.first { it == a.self }
                b.peers.removePairing(b.peers.peers.value.single().peerId)
                pc.peers.peers.first { it.size == 1 }
                assertEquals(a.self, pc.screen.value)
                a.peers.start()
                pc.peers.screens.first { it.any { p -> p.target == a.self } }
                assertTrue(a.isScreen())
                assertEquals(a.self, TeamBook(pc.production.store, s).screen.value)
            } finally { s.cancel() }
        }
    }

    @Test fun multiDeviceControlAndSound() = runBlocking<Unit> {
        withTimeout(50_000) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val relay = MemoryRelay()
                fun device(os: String, name: String) = AppCore(Fake(os, name, relay), s).apply {
                    phoneSize.value = 740 to 360
                    start()
                }
                val pc = device("windows", "PC")
                val stream = device("android", "Alpha")
                val mod = device("android", "Beta")
                val other = device("windows", "PC2")
                suspend fun pair(host: AppCore, phone: AppCore) {
                    phone.peers.accept(host.peers.createInvite("https://relay.example.dev"))
                    host.peers.screens.first { list -> list.any { it.target == phone.self } }
                }
                pair(pc, stream)
                pc.selectScreen(stream.self)
                stream.screen.first { it == stream.self }
                pair(pc, mod)
                mod.screen.first { it == stream.self }
                mod.peers.screens.first { it.any { r -> r.target == stream.self } }
                pair(other, mod)
                other.screen.first { it == stream.self }
                other.peers.screens.first { it.any { r -> r.target == stream.self } }
                assertFalse(mod.isScreen())
                mod.setChat(true)
                stream.chatOn.first { it }
                val id = stream.self.id
                val first = Announcement(text = "First")
                val second = Announcement.second().copy(enabled = true, text = "Second", colour = 3)
                pc.announce(first)
                mod.announce(second, true)
                stream.secondAnnouncement.first { it == second }
                stream.announcement.first { it == first }
                val preview = OverlayEdit(Layer.HIGHLIGHT, true, position = PopupPlace(.8f, .2f))
                val before = stream.settings.value
                repeat(240) { other.moving(preview.copy(position = PopupPlace(it / 240f, .5f))) }
                other.moving(preview)
                stream.motion.first { it?.edit == preview }
                assertEquals(before, stream.settings.value)
                val end = preview.copy(position = PopupPlace(.4f, .5f))
                other.remote(Control(id, "layout", edit = end))
                assertNull(stream.motion.value)
                assertTrue(stream.settings.value.overlays.detachedLandscape)
                assertFalse(stream.settings.value.overlays.detachedPortrait)
                assertEquals(end.position, stream.phoneLayout()!!.expanded().layers.getValue(Layer.HIGHLIGHT).landscape)
                assertEquals(before.chat, stream.settings.value.chat)
                stream.moving(end)
                pc.motion.first { it?.edit == end }
                stream.editOverlay(OverlayEdit(Layer.HIGHLIGHT, true, reset = true))
                assertFalse(stream.settings.value.overlays.detachedLandscape)
                stream.editOverlay(OverlayEdit(Layer.NOTICE2, locked = true))
                assertFailsWith<PeerError> { stream.editOverlay(preview.copy(layer = Layer.NOTICE2)) }
                assertEquals(first, stream.announcement.value)
                assertTrue(stream.secondAnnouncement.value.stay)
                pc.remote(Control(id, "drag", edit = preview.copy(layer = Layer.QUEUE)))
                stream.motion.first { it == null }
                assertEquals(before.overlays.queue, stream.settings.value.overlays.queue)
                assertFalse(stream.settings.value.overlays.detachedLandscape)
                assertFailsWith<PeerError> { stream.editOverlay(OverlayEdit(Layer.CHAT, false, reset = true)) }
                val k = AlertKind.GUEST
                other.remote(Control(id, "layout", edit = OverlayEdit(Layer.CHAT, true, opacity = 49)))
                assertEquals(49, stream.settings.value.overlays.chatOpacity)
                assertEquals(80, mod.settings.value.overlays.chatOpacity)
                mod.remote(Control(id, "restart"))
                assertEquals(1, stream.refreshOverlay.value)
                val audio = File(mod.platform.dataDir, "test.wav")
                audio.writeBytes(Pcm(ShortArray(130000) { if (it % 2 == 1) 1200 else -1200 }, 22050, 1).wav())
                val reply = mod.sendSound(id, k, audio.name, audio)
                assertEquals("test", reply.sounds[k]?.name)
                assertEquals("", mod.settings.value.alerts.guest.sound)
                val sound = Control(id, "volume", kind = k, value = 31)
                pc.remote(sound)
                assertEquals(31, stream.settings.value.alerts.guest.volume)
                mod.remote(sound.copy(action = "test"))
                mod.remote(sound.copy(action = "mute", value = 1))
                assertTrue(stream.muted.value)
                assertFalse(mod.muted.value)
                assertFails { pc.remote(sound.copy(action = "test")) }
                pc.remote(sound.copy(action = "mute", value = 0))
                assertEquals(31, stream.settings.value.alerts.guest.volume)
                val broken = sound.copy(action = "begin", upload = java.util.UUID.randomUUID().toString(), value = 100)
                pc.remote(broken)
                assertFails { pc.remote(broken.copy(action = "install")) }
                assertEquals("test", SoundLibrary.name(stream.settings.value.alerts.guest.sound))
                other.selectScreen(mod.self)
                stream.screen.first { it == mod.self }
                pc.screen.first { it == mod.self }
                assertFalse(stream.isScreen())
                assertFails { pc.remote(sound) }
                mod.peers.stop()
                pc.peers.screens.first { it.none { r -> r.target == mod.self } }
                assertFails { pc.remote(sound.copy(target = mod.self.id)) }
                assertFalse(stream.isScreen())
                mod.peers.start()
                pc.peers.screens.first { it.any { r -> r.target == mod.self } }
                assertTrue(mod.isScreen())
            } finally { s.cancel() }
        }
    }

    private class Fake(override val name: String, override val deviceName: String, override val relay: RelayDialer?, val live: LiveConnector = SimConnector(0.0, seed = 5), val seed: Boolean = false) : Platform {
        override val isHost = name == "windows"; override val version = "1.10.0"; override val dataDir: File = Files.createTempDirectory("lr-two").toFile(); override val updateUrl = ""; override val updateKey = ""; override val connector = { _: () -> String? -> live }; override var popupsSeen = true
        override fun openStore(mode: Mode, fileName: String) = JdbcStores.open(File(dataDir, fileName), mode, deviceName, version); override fun asset(m: Manifest) = m.android; override suspend fun play(job: SoundJob) = delay(10); override suspend fun install(file: File, m: Manifest): String? = null
        override val donations = object : app.liverelay.core.donations.DonationSource { override suspend fun listen(address: String, key: String, take: (String) -> Unit) = awaitCancellation(); override suspend fun setToken(address: String, key: String, token: String) {}; override suspend fun forget(address: String, key: String) {} }
    }
    @Test fun `paired layout commands and queue are scoped to the recording phone`() = runBlocking<Unit> {
        withTimeout(40_000) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val relay = MemoryRelay()
                val source = SimConnector(0.0, seed = 5)
                val phone = AppCore(Fake("android", "Phone", relay, source), s).also { it.start() }
                val pc = AppCore(Fake("windows", "PC", relay), s).also { it.start() }
                phone.phoneSize.value = 360 to 780
                phone.announce(Announcement("W 1\nL 2", stay = true))
                val invitation = pc.peers.createInvite("https://relay.example.dev")
                phone.peers.accept(invitation)
                pc.peers.peers.first { it.any { p -> p.online } }
                pc.selectScreen(phone.self)
                phone.screen.first { it == phone.self }
                val peer = pc.peers.peers.first { p -> p.any { it.health?.beat?.layout != null } }.first()
                val at = PopupPlace(.6f, .2f)
                assertFalse(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.NOTICE, position = at)))
                assertTrue(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.NOTICE, locked = false)))
                assertTrue(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.NOTICE, position = at)))
                assertEquals(at, phone.announcement.value.upright)
                phone.phoneSize.value = 780 to 360
                pc.peers.peers.first { it.first().health?.beat?.layout?.wide == true }
                assertFalse(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.NOTICE, position = at)))
                assertTrue(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.CHAT, true, position = at)))
                assertEquals(at, phone.settings.value.chat.sideways)
                assertTrue(pc.peers.adjustOverlay(peer.peerId, OverlayEdit(Layer.CHAT, locked = true)))
                phone.saveChat { it.with(true, PopupPlace()) }
                assertEquals(at, phone.settings.value.chat.sideways)
                assertFalse(OverlayEdit(Layer.ALERTS, opacity = 120).valid())
                assertFalse(OverlayEdit(Layer.CHAT, position = PopupPlace(-1f, .2f)).valid())
                phone.setChat(true)
                phone.connect("@streamer")
                phone.monitorState.first { it.phase == Phase.CONNECTED }
                val f = SimFactory(5, 7_000_000_000_000_000_005L)
                val fan = SimUser(133, "fan", "Fan")
                val mod = SimUser(134, "mod", "Mod", Badges(moderator = true))
                source.inject(listOf(f.chat(fan, "!showqueue")) + (1..12).map { f.chat(fan, "hello $it") })
                val rows = phone.fullHistory().first { it.size >= 12 }
                assertEquals((1..12).map { "hello $it" }, rows.map { it.text })
                assertFalse(phone.queueVisible.value)
                source.inject(listOf(f.chat(mod, "!queue")))
                phone.queueVisible.first { it }
                phone.addPlayers(PlayerCommands.read("Akim 123456789"))
                assertEquals("Akim", phone.queuePlayers.first { it.isNotEmpty() }.first().name)
                phone.queueVisible.first { !it }
                source.inject(listOf(f.chat(fan, "bang saya bila nak main")))
                phone.queueVisible.first { it }
                source.inject(listOf(f.chat(mod, "!showqueue")))
                phone.queueVisible.first { it }
                source.inject(listOf(f.chat(fan, "siapa next")))
                delay(500)
                assertTrue(phone.queueVisible.value)
                assertTrue(phone.popups.value.none { it.queue != null })
                source.inject(listOf(f.chat(mod, "!hidequeue")))
                phone.queueVisible.first { !it }
                source.inject(listOf(f.chat(fan, "giliran saya bila")))
                delay(500)
                assertFalse(phone.queueVisible.value)
            } finally { s.cancel() }
        }
    }

    @Test fun `two apps are one team after one link`() = runBlocking<Unit> { withTimeout(50_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try {
        val relay = MemoryRelay(); val lp = SimConnector(0.0, seed = 5); val lc = SimConnector(0.0, seed = 5); val phone = AppCore(Fake("android", "Redmi", relay, lp), s).also { it.start() }; val pc = AppCore(Fake("windows", "PC", relay, lc), s).also { it.start() }
        pc.connectSociabuzz("https://relay.example.dev", "streamer"); pc.saveVip(Vip(name = "Akim", matches = 2)); assertTrue(pc.addGuest("https://www.tiktok.com/@Dato.Amir")); assertFalse(pc.addGuest("not a name"))
        val link = pc.peers.createInvite(pc.settings.value.relayUrl).link(); assertFalse(phone.openInvite("K7QM-4XRD")); assertTrue(phone.openInvite(link.dropLast(3))); assertTrue(phone.notice.value!!.error); assertNull(phone.invited.value); assertTrue(phone.openInvite("jom $link")); assertNotNull(phone.invited.value); phone.peers.accept(phone.invited.value!!)
        pc.peers.peers.first { it.any { p -> p.online } }
        pc.selectScreen(phone.self)
        phone.screen.first { it == phone.self }
        // Everything comes along: the address of the relay, the lists and Sociabuzz.
        phone.sociabuzz.state.first { it.setup.ready }; assertEquals(pc.sociabuzz.state.value.setup, phone.sociabuzz.state.value.setup); assertEquals("https://relay.example.dev", phone.settings.value.relayUrl); assertEquals("Akim", phone.vips.first { it.isNotEmpty() }.single().name); assertEquals("dato.amir", phone.guests.first { it.isNotEmpty() }.single().handle)
        phone.connect("@streamer"); pc.connect("@streamer"); phone.monitorState.first { it.phase == Phase.CONNECTED }; pc.monitorState.first { it.phase == Phase.CONNECTED }; pc.players.first { it.sessionId != null }; phone.players.first { it.sessionId != null }
        // Put on the list by hand on the computer: it pops up on the phone.
        pc.addPlayers(PlayerCommands.read("Akim 737373737\nSiti 848484848")); assertEquals(listOf("Akim", "Siti"), phone.popups.first { l -> l.any { it.queue?.now?.size == 2 } }.first { it.queue != null }.queue!!.now.map { it.name }); assertEquals(listOf("Akim", "Siti"), phone.players.first { it.waiting.size == 2 }.waiting.map { it.name }); assertTrue(pc.popups.value.isEmpty())
        phone.setPlayer("737373737", PlayerState.DONE); assertEquals("Siti" to "is next", phone.popups.first { l -> l.any { it.queue?.now?.size == 1 } }.first { it.queue != null }.queue!!.news); pc.players.first { it.done.size == 1 && it.waiting.size == 1 }
        // The guest joins; both hear of it, only the phone shows it.
        val f = SimFactory(5, 7_000_000_000_000_000_005L); val dato = SimUser(77, "dato.amir", "Dato Amir"); val joined = f.join(dato, System.currentTimeMillis()); lp.inject(listOf(joined)); lc.inject(listOf(joined)); assertEquals("Dato Amir", phone.popups.first { l -> l.any { it.kind == AlertKind.GUEST } }.first().name); assertTrue(pc.popups.value.isEmpty()); assertEquals("Dato Amir", pc.came.first { it.isNotEmpty() }["dato.amir"]!!.name)
        // The streamer closes the lists.
        phone.saveSettings { it.copy(listsLocked = true) }; pc.listsClosed.first { it }; pc.notice.value = null; pc.addGuest("bos.agency"); pc.setPlayer("848484848", PlayerState.DONE); delay(400); assertEquals(AppCore.CLOSED, pc.notice.value!!.text); assertEquals(1, pc.guests.value.size); assertEquals(1, phone.players.value.waiting.size); phone.addGuest("bos.agency"); pc.guests.first { it.size == 2 }
        // The test appears on the phone, and the computer says so.
        phone.popups.first { it.isEmpty() }; pc.testGuest(); phone.popups.first { l -> l.any { it.kind == AlertKind.GUEST } }; pc.notice.first { it?.text == "On the screen of Redmi" }
        // Disconnected on the phone: it is not connected again against the streamer's will.
        phone.sociabuzz.disconnect(false); phone.peers.stop(); pc.peers.peers.first { l -> l.none { it.online } }; phone.peers.start(); pc.peers.peers.first { l -> l.any { it.online && it.told } }; delay(400); assertFalse(phone.sociabuzz.state.value.setup.ready)
    } finally { s.cancel() } } }
    @Test fun `gifts that came while the phone was away are named once`() = runBlocking<Unit> { withTimeout(50_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try {
        val relay = MemoryRelay(); val lp = SimConnector(0.0, seed = 5); val lc = SimConnector(0.0, seed = 5); val phone = AppCore(Fake("android", "Redmi", relay, lp), s).also { it.start() }; val pc = AppCore(Fake("windows", "PC", relay, lc), s).also { it.start() }; val f = SimFactory(5, 7_000_000_000_000_000_005L); fun who(n: Int, name: String) = SimUser(900L + n, "u$n", name)
        fun now() = System.currentTimeMillis()
        // The phone starts late: what was before is no absence.
        pc.connect("@streamer"); pc.monitorState.first { it.phase == Phase.CONNECTED }; lc.inject(listOf(f.gift(who(0, "Awal"), SimFactory.LION, time = now()))); pc.snapshot.first { it.stats?.uniqueGifters == 1L }; delay(300)
        phone.peers.accept(pc.peers.createInvite("https://relay.example.dev")); phone.connect("@streamer"); phone.monitorState.first { it.phase == Phase.CONNECTED }; phone.snapshot.first { it.stats?.uniqueGifters == 1L }; delay(300); assertNull(phone.away.value)
        lc.inject(listOf(f.gift(who(9, "Kecil"), SimFactory.ROSE, time = now()))); delay(700); phone.peers.nudge(); phone.snapshot.first { it.stats?.uniqueGifters == 2L }; assertNull(phone.away.value, "one that was missed while connected is not worth a card")
        // It updates; the computer goes on.
        phone.production.monitor.halt("UPDATE"); delay(300); lc.inject(listOf(f.gift(who(1, "Ali"), SimFactory.LION, time = now()), f.gift(who(2, "Farah"), SimFactory.GALAXY, time = now()), f.gift(who(3, "Raj"), SimFactory.HAT, time = now())) + f.streak(who(4, "Mei"), SimFactory.ROSE, 8, time = now()) + listOf(f.gift(who(5, "Danial"), SimFactory.ROSE, 1, true, time = now()))); pc.snapshot.first { it.stats?.uniqueGifters == 7L }; delay(1_000)
        phone.production.monitor.resumeIfWanted(); phone.monitorState.first { it.phase == Phase.CONNECTED }; val a = phone.away.first { it != null }!!; assertEquals(12, a.gifts); assertEquals(listOf("Ali", "Farah", "Raj", "Mei", "Danial"), a.people); assertTrue(phone.popups.value.isEmpty()); assertNull(pc.away.value)
        phone.awaySeen(); phone.peers.nudge(); delay(600); assertNull(phone.away.value)
    } finally { s.cancel() } } }
}
