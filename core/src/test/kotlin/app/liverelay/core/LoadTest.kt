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
        lateinit var hits: List<app.liverelay.db.Gifter>; val search = List(5) { measureTimeMillis { hits = all.apply(GifterFilter(query = "second_9999", sort = GifterSort.NAME)) } }.sorted()[2]; assertEquals(1, hits.size)
        println("GIFTERS 10000 read=${read}ms search=${search}ms"); assertTrue(read + search < 2_000); s.close()
    }
}
