package app.liverelay.core

import app.liverelay.core.model.EventType
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.*
import java.io.File
import java.nio.file.Files
import kotlin.system.measureTimeMillis
import kotlin.test.*

/** S36: 100,000 events through the full path into a real file. Timings are printed, not asserted tightly. */
class LoadTest {
    @Test fun `S36 one hundred thousand events`() {
        val path = Files.createTempFile("lr-load", ".db").toString()
        val s = fileStore(path); val id = s.open()
        val f = SimFactory(9, now = { T0 })
        val m = ArrayList<app.liverelay.core.model.RawMessage>()
        var expected = 0L; var i = 0
        while (m.size < 100_000) {
            val t = T0 + i * 36L; val u = f.users[(i * 7919) % 5000]
            when (i % 10) { 0 -> { val n = 1 + i % 8; m += f.streak(u, SimFactory.ROSE, n, t); expected += n }; 1 -> m += f.follow(u, t); in 2..7 -> m += f.like(u, 5, i * 5L, t); else -> m += f.viewers(100L + i % 50, t) }
            i++
        }
        val batches = m.chunked(200).map { b -> measureTimeMillis { s.feed(id, b) } }.sorted()
        assertEquals(expected, s.stats(id).giftCount)
        assertEquals(m.size.toLong(), s.read { q -> q.eventCount().executeAsOne() })
        val query = measureTimeMillis { s.gifters(id); s.stats(id); s.activity(id) }
        println("LOAD events=${m.size} total=${batches.sum()}ms batch200 p50=${batches[batches.size / 2]}ms p95=${batches[batches.size * 95 / 100]}ms max=${batches.last()}ms uiQuery=${query}ms db=${File(path).length() / 1024 / 1024}MB gifters=${s.gifters(id).size}")
        assertTrue(batches[batches.size * 95 / 100] < 2_000); s.close()
        assertTrue(EventType.GIFT in EventType.RECOVERABLE)
    }

    @Test fun `ten thousand gifters are all kept and quick to search`() {
        val s = memoryStore(); val id = s.open(); val f = SimFactory(4, now = { T0 })
        val people = List(10_000) { i -> val u = f.users[i % 5000]; if (i < 5000) u else u.copy(id = u.id + 5_000_000, handle = "second_$i") }
        people.chunked(500).forEachIndexed { n, c -> s.feed(id, c.map { f.gift(it, SimFactory.HAT, time = T0 + n * 1000L) }) }
        lateinit var all: List<app.liverelay.db.Gifter>; val read = List(5) { measureTimeMillis { all = s.gifters(id) } }.sorted()[2]; assertEquals(10_000, all.size)
        // The same people in ten more LIVEs, as they are on the page Viewers.
        for (n in 1..10) { val room = "700000000000000010$n"; val other = s.openSession(room, "streamer"); s.mergeSeen(other, s.seenAfter(id, 0, 20_000).map { it.copy(session_id = other) }) }
        lateinit var everybody: List<Person>; val viewers = List(3) { measureTimeMillis { everybody = s.people() } }.sorted()[1]; assertEquals(10_000, everybody.size); assertTrue(everybody.all { it.lives == 11 && it.coins == 99L })
        lateinit var hits: List<Person>; val search = List(5) { measureTimeMillis { hits = everybody.apply(PersonFilter(query = "second_9999", sort = PersonSort.NAME)) } }.sorted()[2]; assertEquals(1, hits.size)
        val card = List(5) { measureTimeMillis { assertEquals(11, s.person(hits.single().userId)!!.visits.size) } }.sorted()[2]
        println("GIFTERS 10000 read=${read}ms viewers in 11 LIVEs=${viewers}ms search=${search}ms card=${card}ms"); assertTrue(read + viewers + search + card < 3_000); s.close()
    }
}
