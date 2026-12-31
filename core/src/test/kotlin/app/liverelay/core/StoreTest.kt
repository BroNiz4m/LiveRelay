package app.liverelay.core

import app.liverelay.core.model.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.sim.SimFactory.Companion.GALAXY
import app.liverelay.core.sim.SimFactory.Companion.LION
import app.liverelay.core.sim.SimFactory.Companion.ROSE
import app.liverelay.core.store.*
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.*

class StoreTest {
    private val f = SimFactory(seed = 5, now = { T0 })
    private val u = f.users

    @Test fun `S01 streak counts once with its final quantity`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, f.streak(u[0], ROSE, 57, T0))
        val tx = s.allTransactions(id).single()
        assertEquals(57, tx.quantity); assertEquals("FINAL", tx.state)
        assertEquals(57, s.gifters(id).single().total_coins)
    }

    @Test fun `S02 lost end message still counts and is marked as timed out`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, f.streak(u[0], ROSE, 9, T0).dropLast(1))
        assertEquals("OPEN", s.allTransactions(id).single().state)
        assertEquals(9, s.gifters(id).single().gift_count)
        s.timeoutStreaks(id, T0 + 120_000)
        assertEquals("FINAL_TIMEOUT", s.allTransactions(id).single().state)
        assertEquals(9, s.gifters(id).single().gift_count)
    }

    @Test fun `S03 the same messages delivered three times count once`() {
        val s = memoryStore(); val id = s.open()
        val m = f.streak(u[0], ROSE, 5, T0) + f.gift(u[1], GALAXY, time = T0) + f.follow(u[2], T0)
        repeat(3) { s.feed(id, m) }
        assertEquals(5L + 1, s.stats(id).giftCount); assertEquals(1005, s.stats(id).giftCoins); assertEquals(1, s.stats(id).follows)
    }

    @Test fun `S04 any arrival order gives the same result`() {
        val m = (0 until 40).flatMap { f.streak(u[it % 7], ROSE, 1 + it % 9, T0 + it * 5_000L) } + (0 until 20).map { f.gift(u[it % 5], GALAXY, time = T0 + it * 777L) }
        val a = memoryStore().let { val id = it.open(); it.feed(id, m); it.fingerprint(id) }
        repeat(5) { seed ->
            val s = memoryStore(); val id = s.open(); s.feed(id, m.shuffled(Random(seed)), batch = 7)
            assertEquals(a, s.fingerprint(id))
        }
    }

    @Test fun `S05 interleaved streaks from many people stay separate`() {
        val s = memoryStore(); val id = s.open()
        val streaks = (0 until 30).map { f.streak(u[it], ROSE, 10 + it, T0) }
        s.feed(id, (0 until 45).flatMap { i -> streaks.mapNotNull { it.getOrNull(i) } })
        assertEquals((0 until 30).associate { u[it].id.toString() to 10L + it }, s.gifters(id).associate { it.user_id to it.gift_count })
    }

    @Test fun `S06 without a group id a restarted count is a new streak`() {
        val s = memoryStore(); val id = s.open()
        val one = (1..4).map { f.gift(u[0], ROSE, it, it == 4, null, T0 + it * 100) }
        val two = (1..3).map { f.gift(u[0], ROSE, it, it == 3, null, T0 + 60_000 + it * 100) }
        s.feed(id, one + two)
        assertEquals(listOf(4L, 3L), s.allTransactions(id).map { it.quantity }); assertEquals(7, s.gifters(id).single().gift_count)
    }

    @Test fun `S07 every gifter is kept, not only the top ten`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, u.take(3000).mapIndexed { i, x -> f.gift(x, ROSE, 1, true, time = T0 + i) }, 500)
        assertEquals(3000, s.gifters(id).size); assertEquals(3000, s.stats(id).uniqueGifters); assertEquals(10, s.top(id).size)
    }

    @Test fun `S08 ranking and tie break`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, listOf(f.gift(u[1], GALAXY, time = T0 + 50), f.gift(u[2], GALAXY, time = T0 + 10), f.gift(u[0], LION, time = T0 + 99)))
        assertEquals(listOf(u[0], u[2], u[1]).map { it.id.toString() }, s.top(id).map { it.user_id })
    }

    @Test fun `S09 unknown price is unknown, not zero`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, listOf(f.gift(u[0], SimGiftNoPrice, time = T0)))
        val g = s.gifters(id).single()
        assertEquals(1, g.gift_count); assertEquals(0, g.total_coins); assertEquals(1, g.unknown_value_tx); assertNull(s.allTransactions(id).single().unit_coins)
    }
    private val SimGiftNoPrice = app.liverelay.core.sim.SimGift(1234, "Mystery", 0, false)

    @Test fun `S21 renamed user stays one gifter with the latest name`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, listOf(f.gift(u[0], GALAXY, time = T0 + 1), f.gift(u[0].copy(nickname = "New name", handle = "new_handle"), GALAXY, time = T0 + 2)))
        val g = s.gifters(id).single()
        assertEquals("New name", g.nickname); assertEquals("new_handle", g.handle); assertEquals(2, g.gift_count)
    }

    @Test fun `S22 malformed messages are counted and never stop the rest`() {
        val s = memoryStore(); val id = s.open()
        val r = s.ingest(id, listOf(RawMessage("WebcastGiftMessage", byteArrayOf(0x0a, 0x7f, 1), T0), RawMessage("WebcastNewThing", byteArrayOf(1, 2), T0), f.follow(u[0], T0)), app.liverelay.core.proto.Normalizer("d"))
        assertEquals(1, r.failed.size); assertEquals(mapOf("WebcastNewThing" to 1), r.ignored); assertEquals(1, r.inserted.size)
        assertEquals(3, s.read { it.rawCount().executeAsOne() })
    }

    @Test fun `S23 simulation, observer and production ids never mix`() {
        assertEquals(listOf("tt:$ROOM", "obs:$ROOM", "sim:$ROOM"), Mode.entries.map { memoryStore(mode = it).open() })
        assertEquals(3, Mode.entries.map { it.file }.distinct().size)
    }

    @Test fun `S24 rebuild from events reproduces the same data`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, (0 until 300).flatMap { f.streak(u[it % 90], ROSE, 1 + it % 6, T0 + it * 900L) })
        val before = s.fingerprint(id); s.rebuild(id); assertEquals(before, s.fingerprint(id))
    }

    @Test fun `gifts to a guest are kept apart from the streamer's gifters`() {
        val s = memoryStore(); val id = s.open()
        val toGuest = CanonicalEvent(key = "m:1", roomId = ROOM, type = "GIFT", serverTime = T0, receivedAt = T0, receivedBy = "d", user = EventUser("5"), gift = GiftData("9", "Rose", 2, 1, toUserId = "777"))
        s.addLocal(id, listOf(toGuest, toGuest.copy(key = "m:2", gift = toGuest.gift!!.copy(toUserId = "999"))))
        assertEquals(1, s.stats(id).guestGifts); assertEquals(1, s.stats(id).giftCount)
    }

    @Test fun `same id with different content keeps both`() {
        val s = memoryStore(); val id = s.open()
        val e = CanonicalEvent(key = "m:1", roomId = ROOM, type = "FOLLOW", serverTime = T0, receivedAt = T0, receivedBy = "d", user = EventUser("5"))
        val r = s.addLocal(id, listOf(e, e.copy(user = EventUser("6")), e.copy(user = EventUser("6"))))
        assertEquals(2, r.inserted.size); assertEquals(1, r.collisions.coerceAtMost(1)); assertEquals(2, s.stats(id).follows)
    }

    @Test fun `crash before events were written is repaired from raw messages`() {
        val path = Files.createTempFile("lr", ".db").toString()
        val s = fileStore(path); val id = s.open()
        val m = f.streak(u[0], ROSE, 12, T0)
        s.feed(id, m); val want = s.fingerprint(id)
        s.update { it.deleteEventsFor(id); it.deleteTxFor(id); it.deleteGiftersFor(id) }
        s.close()
        val again = fileStore(path)
        assertEquals(m.size, again.reprocess(id, app.liverelay.core.proto.Normalizer("dev-a"))); assertEquals(want, again.fingerprint(id))
        assertEquals(0, again.reprocess(id, app.liverelay.core.proto.Normalizer("dev-a"))); assertEquals("ok", again.integrityCheck()); again.close()
    }

    @Test fun `coverage shows gaps and never claims a full session without a start time`() {
        val c = Coverage.compute(listOf(1000L..5000L, 6000L..90_000L), listOf(100_000L..120_000L), 0, 130_000)
        assertEquals(listOf(Coverage.Kind.LOCAL, Coverage.Kind.NONE, Coverage.Kind.PEER, Coverage.Kind.NONE), c.segments.drop(if (c.segments.first().kind == Coverage.Kind.NONE) 1 else 0).map { it.kind })
        assertFalse(c.complete)
        assertTrue(Coverage.compute(listOf(0L..100_000L), emptyList(), 0, 100_000).complete)
        assertFalse(Coverage.compute(listOf(0L..100_000L), emptyList(), null, 100_000).complete)
        assertFalse(Coverage.compute(emptyList(), emptyList(), 0, 100).complete)
    }

    @Test fun `a running recording has no gap between two signs of life, a dead one does`() {
        val s = memoryStore(); val id = s.open(); s.openSpan(id, T0); s.touchSpan(1, T0 + 50_000)
        assertTrue(s.coverage(id, T0 + 54_000).gaps.isEmpty()); assertEquals(listOf(T0 + 50_000), s.coverage(id, T0 + 90_000).gaps.map { it.from })
    }

    @Test fun `badges, gift pictures and new Super Fans`() {
        val s = memoryStore(); val id = s.open(); val plain = u[0]; val fan = u[2]; assertEquals(Badges(), plain.badges); assertTrue(fan.badges.superFan)
        s.feed(id, listOf(f.gift(plain, ROSE, 1, true, time = T0), f.gift(fan, LION, time = T0 + 1), f.gift(u[5], ROSE, 1, true, time = T0 + 2)))
        assertEquals(listOf(fan.id.toString()), s.people(id).apply(PersonFilter(who = PeopleFilter.SUPER_FAN)).map { it.userId }); assertEquals(fan.badges, s.gifters(id).first { it.user_id == fan.id.toString() }.badgeSet)
        assertTrue(s.transactions(id, fan.id.toString()).single().gift_icon!!.startsWith("https://p16-webcast.tiktokcdn.com/"))
        // Someone who joins after their gift is marked at once, and is not a gifter just for joining.
        s.feed(id, listOf(f.superFan(plain, T0 + 3), f.superFan(u[9], T0 + 4))); assertTrue(s.gifters(id).first { it.user_id == plain.id.toString() }.badgeSet.superFan); assertEquals(3, s.gifters(id).size)
        assertEquals(2L, s.stats(id).superFans); val before = s.gifters(id); s.rebuild(id); assertEquals(before, s.gifters(id)); assertTrue("SUPER_FAN FAN:3" in s.people(id).toCsv())
        val b = Badges(true, true, true, 12); assertEquals(b, Badges.decode(b.encode())); assertEquals(Badges(), Badges.decode(null)); assertNull(Badges().encode())
    }
    @Test fun `filters, search and csv`() {
        val s = memoryStore(); val id = s.open()
        s.feed(id, listOf(f.gift(u[0], LION, time = T0), f.gift(u[1], ROSE, 3, true, time = T0 + 5), f.gift(u[3].copy(nickname = "=HYPERLINK(\"x\")"), ROSE, 1, true, time = T0 + 9)))
        s.feed(id, listOf(f.like(u[4], 700, 700, T0 + 12))); val all = s.people()
        assertEquals(1, all.apply(PersonFilter(query = "小雨")).size)
        assertEquals(1, all.apply(PersonFilter(query = "@SIM_USER_0")).size)
        assertEquals(u[1].id.toString(), all.apply(PersonFilter(sort = PersonSort.GIFTS)).first().userId); assertEquals(u[0].id.toString(), all.apply(PersonFilter(sort = PersonSort.COINS)).first().userId); assertEquals(u[4].id.toString(), all.apply(PersonFilter(sort = PersonSort.TAPS)).first().userId)
        assertEquals(3, all.apply(PersonFilter(who = PeopleFilter.GIFTER)).size)
        val csv = all.toCsv(); assertTrue("\"'=HYPERLINK(\"\"x\"\")\"" in csv); assertEquals(5, csv.trim().lines().size)
    }
}
