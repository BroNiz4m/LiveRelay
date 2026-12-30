package app.liverelay.core

import app.liverelay.core.model.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimFactory
import java.nio.file.Files
import kotlin.system.measureNanoTime
import kotlin.test.*

class ProfileTest {
    @Test fun `hot queries use their index`() {
        val s = fileStore(Files.createTempFile("lr-prof", ".db").toString()); val id = s.open(); val f = SimFactory(9, now = { T0 })
        fun ms(n: Long) = "%.1f".format(n / 1e6)
        for (round in 0 until 3) {
            var k = round * 2000
            fun t() = T0 + (k++) * 36L
            val norm = Normalizer("d")
            val likes = List(1000) { f.like(f.users[(k * 7919) % 5000], 5, 1, t()) }
            val gifts = List(200) { f.gift(f.users[(k * 7919) % 500], SimFactory.GALAXY, time = t()) }
            val decode = measureNanoTime { likes.forEach { norm.normalize(it, ROOM) } }
            println("PROF round=$round decode1000=${ms(decode)} likes1000=${ms(measureNanoTime { s.feed(id, likes) })} gifts200=${ms(measureNanoTime { s.feed(id, gifts) })}")
        }
        val u = f.users[0].id.toString()
        fun q(name: String, b: () -> Any?) = println("PROF $name=${ms(measureNanoTime { repeat(50) { b() } } / 50)}ms each")
        for ((sql, index) in listOf(
            "SELECT body FROM event WHERE session_id = 'a' AND user_id = 'b' AND type = 'GIFT' ORDER BY server_time DESC, event_key DESC LIMIT 1" to "event_gift_user",
            "SELECT body, provenance FROM event WHERE session_id = 'a' AND streak_key = 'b'" to "event_streak",
            "SELECT type FROM event WHERE session_id = 'a' AND event_key = 'b'" to "event_identity",
            "DELETE FROM gift_tx WHERE session_id = 'a' AND streak_key = 'b'" to "gift_tx_streak",
            "SELECT SUM(quantity) FROM gift_tx WHERE session_id = 'a' AND user_id = 'b' AND to_guest = 0" to "gift_tx_user",
        )) s.explain(sql).let { assertTrue(index in it, "expected $index, SQLite chose: $it") }
        q("identity") { s.read { it.eventIdentity(id, "m:1").executeAsOneOrNull() } }
        q("latestUserBody") { s.read { it.latestUserBody(id, u).executeAsOneOrNull() } }
        q("aggregate") { s.read { it.gifterAggregate(id, u).executeAsOne() } }
        q("streak") { s.read { it.eventsForStreak(id, "x").executeAsList() } }
        q("emptyTransaction") { s.update { } }
        q("smallWrite") { s.putSetting("a", "b") }
    }
}
