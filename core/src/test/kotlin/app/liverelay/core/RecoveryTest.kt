package app.liverelay.core

import app.liverelay.core.model.*
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.sim.SimFactory.Companion.GALAXY
import app.liverelay.core.sim.SimFactory.Companion.LION
import app.liverelay.core.sim.SimFactory.Companion.ROSE
import app.liverelay.core.store.*
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.*

class RecoveryTest {
    private val f = SimFactory(21, now = { T0 }); private val u = f.users
    private fun LiveStore.span(id: String, from: Long, to: Long) = update { it.insertSpan(id, deviceId, "LOCAL", from, to, to, "x", "t") }
    private fun LiveStore.pull(from: LiveStore, room: String = ROOM, page: Long = 1000, epoch: String = from.epoch, ask: (Msg) -> Msg = { SyncEngine(from, page).answer(it)!! }) =
        runBlocking { SyncEngine(this@pull, page).pull(room, from.deviceId, epoch, "TEST") { ask(it) } }
    private fun live(n: Int) = (0 until n).flatMap { i -> when (i % 5) { 0 -> f.streak(u[i % 40], ROSE, 1 + i % 9, T0 + i * 1500L); 1 -> listOf(f.gift(u[i % 17], GALAXY, time = T0 + i * 1500L)); 2 -> listOf(f.follow(u[i], T0 + i * 1500L)); 3 -> listOf(f.like(u[i % 9], 3, i * 3L, T0 + i * 1500L)); else -> listOf(f.viewers(100L + i % 7, T0 + i * 1500L)) } }
    private fun pair(a: LiveStore = memoryStore("A"), b: LiveStore = memoryStore("B")) = Triple(a, b, a.open().also { b.open() })

    @Test fun `archive pages beyond 200 and resumes after an interrupted event page`() = runBlocking {
        val from = memoryStore("from")
        val to = memoryStore("to")
        repeat(205) { from.setStatus(from.openSession("1$it", "streamer"), LiveStore.ENDED, T0) }
        val id = from.open()
        from.feed(id, List(245) { f.chat(u[it], "old $it") } + f.gift(u[1], LION))
        from.setStatus(id, LiveStore.ENDED, T0 + 1000)
        val source = SyncEngine(from)
        val dest = SyncEngine(to)
        var interrupt = true
        var resumeAt = 0L
        suspend fun copy() = dest.archive.pull("from", from.epoch, { null }, {}) {
            if (it.t == "ARCHIVE_ROWS") {
                if (interrupt && it.after > 0) { interrupt = false; throw PeerError("offline") }
                if (!interrupt && resumeAt == 0L) resumeAt = it.after
            }
            source.answer(it)!!
        }
        assertFailsWith<PeerError> { copy() }
        copy()
        assertTrue(resumeAt > 0)
        assertEquals(206, to.sessions().size)
        assertEquals(245, to.chatAfter(id, 0).size)
        assertEquals(1, to.stats(id).giftCount)
        assertFalse(copy())
        to.deleteSession(id)
        copy()
        assertNull(to.session(id))
    }

    @Test fun `an archived command remains text even after rebuilding player commands`() = runBlocking {
        val a = memoryStore("A")
        val b = memoryStore("B")
        val id = a.open()
        a.feed(id, listOf(f.chat(u[7], "!main Akim 737373737")))
        a.setStatus(id, LiveStore.ENDED)
        assertEquals(1, a.players(id).size)
        val src = SyncEngine(a)
        SyncEngine(b).archive.pull("A", a.epoch, { null }, {}) { src.answer(it)!! }
        assertEquals(1, b.chatAfter(id, 0).size)
        b.replayCommands(id)
        assertTrue(b.players(id).isEmpty())
    }

    @Test fun `archived donations stay deleted and fresh alerts keep priority`() = runBlocking {
        val from = memoryStore("from")
        val to = memoryStore("to")
        repeat(275) { from.addDonation(app.liverelay.db.Donation("k$it", T0, "Ali", "hi", 500, "MYR", it % 2L, "")) }
        from.addDonation(app.liverelay.db.Donation("fresh", from.clock(), "Ali", "hi", 500, "MYR", 0, ""))
        val src = SyncEngine(from)
        suspend fun copy() = SyncEngine(to).archive.pull("from", from.epoch, { null }, {}) { src.answer(it)!! }
        copy()
        assertEquals(275, to.donations().size)
        to.clearDonationTests(to.donations().map { it.key }.toSet())
        to.deleteDonation(to.donations().first())
        copy()
        assertEquals(137, to.donations().size)
        to.deleteDonations()
        copy()
        assertTrue(to.donations().isEmpty())
    }

    @Test fun `S12 both sides end up identical after random losses`() {
        val all = live(1200); val r = Random(4)
        val (a, b, id) = pair(); val truth = memoryStore("T").also { it.open(); it.feed(id, all) }.fingerprint(id)
        a.feed(id, all.filter { r.nextInt(100) >= 20 || false }.let { kept -> val lostByB = all.filterIndexed { i, _ -> i % 6 == 0 }.toSet(); b.feed(id, all.filter { it !in lostByB }.shuffled(r)); (kept + lostByB).distinct() })
        val r1 = a.pull(b, page = 97); val r2 = b.pull(a, page = 97)
        assertTrue(r1.merged > 0 && r2.merged > 0); assertEquals(0, r1.divergentMinutes + r2.divergentMinutes)
        assertEquals(truth, a.fingerprint(id)); assertEquals(truth, b.fingerprint(id))
    }

    @Test fun `S12b both connected the whole time but each missed a different gift`() {
        val g = listOf("A", "B", "C", "D").mapIndexed { i, _ -> f.gift(u[i], LION, time = T0 + i * 60_000L) }
        val (a, b, id) = pair(); a.span(id, T0, T0 + 600_000); b.span(id, T0, T0 + 600_000)
        a.feed(id, listOf(g[0], g[2], g[3])); b.feed(id, listOf(g[0], g[1], g[2]))
        assertEquals(1, a.pull(b).insideOverlap); assertEquals(1, b.pull(a).insideOverlap)
        assertEquals(4, a.stats(id).uniqueGifters); assertEquals(a.fingerprint(id), b.fingerprint(id))
    }

    @Test fun `S12c restored peer database is noticed and pulled again`() {
        val (a, b, id) = pair(); val m = live(300); b.feed(id, m); a.pull(b)
        // B's database is replaced by an older copy and then records something new under already-used numbers.
        val old = memoryStore("B"); old.open(); old.feed(id, m.take(100)); val fresh = f.gift(u[77], LION, time = T0 + 5_000); old.feed(id, listOf(fresh))
        val r = a.pull(old, epoch = b.epoch); assertEquals(1, r.merged); assertEquals(0, r.divergentMinutes)
        // Same number of events as before, but one of them is new: only the digest can tell.
        val c = memoryStore("C"); c.open(); val d = memoryStore("D"); d.open(); d.feed(id, m.take(50)); c.pull(d)
        val swapped = memoryStore("D"); swapped.open(); swapped.feed(id, m.take(49) + f.gift(u[78], LION, time = T0 + 9_000))
        val r2 = c.pull(swapped, epoch = d.epoch); assertEquals(1, r2.merged); assertEquals(0, r2.divergentMinutes); assertTrue(c.gifters(id).any { it.user_id == u[78].id.toString() })
    }

    @Test fun `S13 newer version with unknown fields and types`() {
        val (a, b, id) = pair()
        val known = """{"v":1,"key":"m:1","roomId":"$ROOM","type":"FOLLOW","serverTime":$T0,"receivedAt":1,"receivedBy":"B","user":{"id":"5"},"brandNew":{"x":1}}"""
        val bodies = listOf(known, known.replace("m:1", "m:2").replace("FOLLOW", "POLL"), known.replace("m:1", "m:3").replace("\"v\":1", "\"v\":2"))
        val r = a.pull(b) { m -> if (m.t == "SUMMARY") Msg("SUMMARY", summary = Summary(ROOM, "s", status = "ACTIVE", spans = emptyList(), maxSeq = 3, digests = SyncEngine.digests(listOf("m:1", "m:2", "m:3").map { it to T0 }))) else Msg("EVENTS", events = bodies.mapIndexed { i, s -> Wire(i + 1L, s) }) }
        assertEquals(1, r.merged); assertEquals(2, r.quarantined); assertEquals(0, r.divergentMinutes); assertEquals(2, a.read { it.quarantineCount().executeAsOne() })
        assertTrue("brandNew" in a.read { it.eventsForBody(id) })
        val h = Hello("d", "n", "p", "2.0.0", listOf(1, 3), listOf(1, 2), "e")
        assertEquals(1, Negotiation.choose(h)); assertNull(Negotiation.choose(h.copy(protocol = listOf(2, 3)))); assertEquals(2, Negotiation.choose(h, 1, 2)); assertNull(Negotiation.choose(h.copy(protocol = emptyList())))
    }
    private fun app.liverelay.db.StoreQueries.eventsForBody(id: String) = recentEvents(id, listOf("FOLLOW"), 10).executeAsList().joinToString { it.body }

    @Test fun `S15 S17 what nobody recorded stays reported as a gap`() {
        val (a, b, id) = pair(); a.span(id, T0, T0 + 100_000); b.span(id, T0 + 50_000, T0 + 150_000); a.span(id, T0 + 200_000, T0 + 300_000); b.span(id, T0 + 200_000, T0 + 300_000)
        assertEquals(1, a.pull(b).gapsLeft)
        val c = a.coverage(id, T0 + 300_000); assertEquals(listOf(T0 + 150_000 to T0 + 200_000), c.gaps.map { it.from to it.to }); assertFalse(c.complete)
    }

    @Test fun `S25 clocks ten minutes apart do not matter`() {
        val a = memoryStore("A", clock = { T0 + 600_000 }); val b = memoryStore("B", clock = { T0 - 600_000 + 60_000 }); val id = a.open(); b.open()
        val m = live(30); b.feed(id, m); a.feed(id, m.take(10)); val r = a.pull(b); assertEquals(0, r.quarantined); assertEquals(b.fingerprint(id), a.fingerprint(id)); assertEquals(0, b.pull(a).merged)
    }

    @Test fun `S33 repeating recovery changes nothing`() {
        val (a, b, id) = pair(); b.feed(id, live(400)); a.feed(id, live(3)); assertTrue(a.pull(b).merged > 0); val before = a.fingerprint(id)
        repeat(2) { val r = a.pull(b); assertEquals(0, r.merged); assertEquals(0, r.received); assertEquals(before, a.fingerprint(id)) }
    }

    @Test fun `recovered events are not passed on, and recovery is not an echo`() { val (a, b, id) = pair(); b.feed(id, live(100)); a.pull(b); val r = b.pull(a); assertEquals(0, r.received) }

    @Test fun `interrupted transfer continues without skipping older events`() {
        val (a, b, id) = pair(); b.feed(id, live(300)); var n = 0
        assertFails { a.pull(b, page = 50) { m -> if (m.t == "PULL" && ++n == 3) throw PeerError("lost") else SyncEngine(b, 50).answer(m)!! } }
        val part = a.read { it.eventCount().executeAsOne() }; assertEquals(100, part)
        a.pull(b, page = 50); assertEquals(b.fingerprint(id), a.fingerprint(id))
    }

    @Test fun `streak whose end only the other app saw is completed, not added twice`() {
        val (a, b, id) = pair(); val s = f.streak(u[0], ROSE, 20, T0); a.feed(id, s.take(12)); b.feed(id, s.drop(5)); a.pull(b)
        assertEquals(20, a.gifters(id).single().gift_count); assertEquals("MIXED", a.allTransactions(id).single().provenance); assertEquals(1L, a.gifters(id).single().has_peer_data)
    }

    @Test fun `S35 different LIVE, unknown LIVE and simulated data are refused and change nothing`() {
        val (a, b, id) = pair(); b.feed(id, live(20)); val before = a.fingerprint(id)
        assertFailsWith<PeerError> { a.pull(b, room = "7000000000000000002") }
        assertFailsWith<PeerError> { a.pull(memoryStore("S", Mode.SIMULATION).also { it.open() }) }
        val wrong = LiveJson.encodeToString(CanonicalEvent.serializer(), CanonicalEvent(key = "m:9", roomId = "7000000000000000002", type = "FOLLOW", serverTime = T0, receivedAt = 1, receivedBy = "B", user = EventUser("5")))
        assertEquals(1, a.addForeign(id, listOf(wrong), "B", Provenance.PEER).rejected); assertEquals(before, a.fingerprint(id)); assertEquals(1, a.sessions().size)
    }

    @Test fun `file recovery works with a pairing and with a password`() {
        val (a, b, id) = pair(); b.feed(id, live(250)); b.span(id, T0, T0 + 9_000); val key = Crypto.random(32); val pid = Crypto.b64(Crypto.random(16))
        val file = Bundle.export(b, ROOM, pid, key); assertFalse(Bundle.needsPassword(file))
        val (sid, r) = Bundle.import(a, file, { if (it == pid) key else null }); assertEquals(id, sid); assertTrue(r.merged > 0); assertEquals(b.fingerprint(id), a.fingerprint(id)); assertEquals(0, Bundle.import(a, file, { key }).second.merged)
        val locked = Bundle.export(b, ROOM, password = "correct horse"); assertTrue(Bundle.needsPassword(locked)); val c = memoryStore("C")
        assertFailsWith<Bundle.Rejected> { Bundle.import(c, locked, { null }, "wrong password") }; assertTrue(c.sessions().isEmpty())
        Bundle.import(c, locked, { null }, "correct horse"); assertEquals(b.fingerprint(id), c.fingerprint(id)); assertEquals("IMPORT", c.allTransactions(id).first().provenance)
    }

    @Test fun `S26 hostile files are refused and change nothing`() {
        val (a, b, id) = pair(); b.feed(id, live(20)); val key = Crypto.random(32); val pid = Crypto.b64(Crypto.random(16)); val good = Bundle.export(b, ROOM, pid, key)
        fun refused(x: ByteArray, k: ByteArray? = key) = assertFailsWith<Bundle.Rejected> { Bundle.import(a, x, { k }) }
        refused(ByteArray(10)); refused(ByteArray(5000)); refused(good.copyOf(good.size - 3)); refused(good.clone().also { it[60] = (it[60] + 1).toByte() }); refused(good.clone().also { it[10] = 1 }); refused(good, null); refused(good, Crypto.random(32))
        fun forged(plain: ByteArray): ByteArray { val iv = Crypto.random(12); val head = "LRB1".toByteArray() + 1.toByte() + Crypto.unb64(pid) + iv; return head + Crypto.seal(Crypto.hkdf(key, ByteArray(0), "liverelay/1/file"), iv, Crypto.gzip(plain), head) }
        refused(forged(ByteArray(300 * 1024 * 1024 / 4))); refused(forged("not json\n".toByteArray()))
        assertEquals(0, a.stats(id).giftCount); assertEquals(1, a.sessions().size)
    }

    @Test fun `key derivation matches RFC 5869 test cases 1 and 3`() {
        fun h(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf", Crypto.hkdf(h("0b".repeat(22)), h("000102030405060708090a0b0c"), h("f0f1f2f3f4f5f6f7f8f9")).toHex())
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d", Crypto.hkdf(h("0b".repeat(22)), ByteArray(0), ByteArray(0)).toHex())
    }

    @Test fun `S27 update lease`() {
        var now = T0; val a = LeaseBook { now }; val b = LeaseBook { now }
        val ask = a.begin()!!.copy(roomId = ROOM)
        assertEquals("NOT_MONITORING_THIS_LIVE", b.answer(ask, null).reason); assertEquals("NOT_MONITORING_THIS_LIVE", b.answer(ask, "other").reason)
        val yes = b.answer(ask, ROOM); assertTrue(yes.granted); a.finish(yes)
        assertNull(b.begin(), "the backup must not update"); assertEquals("UPDATING_MYSELF", a.answer(LeaseMsg("REQUEST", "x", ROOM, 1), ROOM).reason)
        assertEquals("ALREADY_GRANTED", b.answer(LeaseMsg("REQUEST", "third", ROOM, 1), ROOM).reason)
        b.answer(LeaseMsg("RESUMED", ask.id), ROOM); a.endMine(); assertNotNull(b.begin()); b.finish(null)
        val again = a.begin()!!.copy(roomId = ROOM); a.finish(b.answer(again, ROOM)); now += LeaseBook.MAX_TTL + 1
        assertFalse(b.isGuarding); assertTrue(b.expiredUnreturned); assertNotNull(b.begin()); b.finish(null)
        b.answer(LeaseMsg("RESUMED", again.id), ROOM); assertFalse(b.expiredUnreturned)
        // Both ask at the same moment: neither is granted, so neither installs as "coordinated".
        val x = LeaseBook { now }; val y = LeaseBook { now }; val ax = x.begin()!!.copy(roomId = ROOM); val ay = y.begin()!!.copy(roomId = ROOM); assertFalse(y.answer(ax, ROOM).granted); assertFalse(x.answer(ay, ROOM).granted)
    }

    @Test fun `healthy backup needs fresh proof`() {
        val good = PeerHealth(Beat("CONNECTED", ROOM, true, T0, 1_000), T0)
        assertTrue(good.backupFor(ROOM, T0 + 5_000)); assertFalse(good.backupFor(ROOM, T0 + 16_000)); assertFalse(good.backupFor("other", T0)); assertFalse(good.backupFor(null, T0))
        assertFalse(good.copy(beat = good.beat.copy(connected = false)).backupFor(ROOM, T0)); assertFalse(good.copy(beat = good.beat.copy(quietFor = 61_000)).backupFor(ROOM, T0)); assertFalse(good.copy(beat = good.beat.copy(updating = true)).backupFor(ROOM, T0)); assertFalse(good.copy(beat = good.beat.copy(quietFor = null)).backupFor(ROOM, T0))
    }
}
