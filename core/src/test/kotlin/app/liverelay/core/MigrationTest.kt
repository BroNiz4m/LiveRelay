package app.liverelay.core

import app.liverelay.core.model.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.*
import app.liverelay.db.LiveDb
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*

/** Opens databases written by older versions. schema-v1.sql is the schema of version 1.0.0 as it was released for testing. */
class MigrationTest {
    private fun columns(db: File) = DriverManager.getConnection("jdbc:sqlite:${db.path}").use { c ->
        val tables = c.createStatement().executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name").let { r -> buildList { while (r.next()) add(r.getString(1)) } }
        val rest = c.createStatement().executeQuery("SELECT name, sql FROM sqlite_master WHERE type='index' AND sql IS NOT NULL ORDER BY name").let { r -> buildList { while (r.next()) add(r.getString(1) + r.getString(2).replace(Regex("\\s+"), " ")) } }
        tables.associateWith { t -> c.createStatement().executeQuery("PRAGMA table_info($t)").let { r -> buildList { while (r.next()) add("${r.getString("name")} ${r.getString("type")} ${r.getInt("notnull")} ${r.getInt("pk")}") } }.sorted() } + ("indexes" to rest)
    }

    @Test fun `a version 1 database keeps everything and ends up like a new one`() {
        val dir = Files.createTempDirectory("lr-mig").toFile(); val f = SimFactory(5, now = { T0 }); val old = File(dir, "old.db"); val fresh = File(dir, "new.db")
        DriverManager.getConnection("jdbc:sqlite:${old.path}").use { c ->
            javaClass.getResource("/schema-v1.sql")!!.readText().split(Regex(";\\s*(\\r?\\n|$)")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { c.createStatement().execute(it) }
            // Written the way 1.0.0 wrote them: no picture, no badges.
            val e = (Normalizer("dev-a").normalize(f.gift(f.users[2], SimFactory.HAT, time = T0 + 5), ROOM) as Normalizer.Result.Event).event.let { it.copy(gift = it.gift!!.copy(icon = null), user = EventUser(it.user!!.id, it.user.handle, it.user.nickname)) }
            val s = c.prepareStatement("INSERT INTO gifter VALUES ('s1', ?, 'sim_user_2', 'Danial', NULL, 1, 99, 0, $T0, $T0, 0)"); s.setString(1, e.user!!.id); s.execute()
            c.prepareStatement("INSERT INTO gift_tx VALUES ('s1', ?, ?, ?, '6104', 'Hat and Mustache', 1, 99, $T0, $T0, 'FINAL', 'LOCAL', 0)").apply { setString(1, e.streakKey); setString(2, e.streakKey); setString(3, e.user!!.id) }.execute()
            c.createStatement().execute("PRAGMA user_version = 1")
        }
        fileStore(old.path).run {
            val g = gifters("s1").single(); assertEquals(99, g.total_coins); assertNull(g.badges); assertNull(transactions("s1", g.user_id).single().gift_icon)
            // And it can be used at once.
            val id = open(); feed(id, listOf(f.gift(f.users[2], SimFactory.ROSE, 1, true, time = T0 + 9))); assertTrue(gifters(id).single().badgeSet.superFan); assertNotNull(giftTypes(id).single().gift_icon); feed(id, listOf(f.chat(f.users[7], "!main Akim 737373737", T0 + 10))); assertEquals("Akim", players(id).single().name); close()
        }
        fileStore(fresh.path).close()
        assertEquals(columns(fresh), columns(old)); assertTrue(File(old.path + ".v1.bak").length() > 0); assertEquals(8, LiveDb.Schema.version)
    }
    @Test fun `everybody in the LIVEs of version 1_10 is found, each like counted once`() { val old = File(Files.createTempDirectory("lr-mig").toFile(), "old.db"); val f = SimFactory(6); val u = f.users
        val before = listOf(f.join(u[4], T0), f.like(u[4], 15, 15, T0 + 60_000), f.like(u[4], 10, 25, T0 + 120_000), f.chat(u[9], "hai", T0 + 5_000), f.gift(u[2], SimFactory.ROSE, 3, true, time = T0 + 9_000), f.viewers(9, T0 + 10_000))
        fileStore(old.path).run { feed(open(), before); close() }
        DriverManager.getConnection("jdbc:sqlite:${old.path}").use { c -> for (x in listOf("DROP TABLE viewer", "DELETE FROM setting WHERE name = 'viewers_filled'", "PRAGMA user_version = 6")) c.createStatement().execute(x) }
        fileStore(old.path).run { val id = sessions().single().id; assertTrue(people().isEmpty())
            // New ones may come before the old ones have been read, and the app may be closed in between.
            feed(id, listOf(f.like(u[4], 100, 125, T0 + 180_000))); assertTrue(fillViewers(2)); close() }
        fileStore(old.path).run { while (fillViewers(2)) Unit; assertFalse(fillViewers()); val all = people().associateBy { it.userId }; assertEquals(3, all.size)
            val tapper = all.getValue("${u[4].id}"); assertEquals(listOf(125L, T0, T0 + 180_000), listOf(tapper.taps, tapper.firstAt, tapper.lastAt)); assertEquals(3L to 3L, all.getValue("${u[2].id}").let { it.gifts to it.coins }); assertEquals(3, all.getValue("${u[2].id}").badges.fanLevel); close() }
    }
    @Test fun `new followers of the LIVEs of version 1_11 are counted again from what TikTok said`() { val old = File(Files.createTempDirectory("lr-mig").toFile(), "old.db"); val f = SimFactory(6); val u = f.users
        // One followed already, one is new, one follows, leaves and follows, and one has gone again.
        fun said(n: Int, s: Int, m: () -> RawMessage) = m.let { f.following[u[n].id] = s; it() }
        val live = listOf(said(1, 1) { f.join(u[1], T0) }, said(1, 0) { f.follow(u[1], T0 + 60_000) }, said(3, 0) { f.join(u[3], T0 + 1_000) }, said(3, 0) { f.follow(u[3], T0 + 61_000) }, said(3, 1) { f.like(u[3], 7, 7, T0 + 70_000) },
            said(4, 0) { f.follow(u[4], T0 + 62_000) }, said(4, 0) { f.chat(u[4], "hai", T0 + 80_000) }, said(4, 0) { f.follow(u[4], T0 + 90_000) }, said(6, 0) { f.follow(u[6], T0 + 63_000) }, said(6, 0) { f.join(u[6], T0 + 99_000) })
        val fresh = memoryStore(); fresh.open().let { fresh.feed(it, live); assertEquals(2, fresh.stats(it).follows) }
        fileStore(old.path).run { feed(open(), live); close() }
        DriverManager.getConnection("jdbc:sqlite:${old.path}").use { c -> for (x in listOf("DROP INDEX viewer_follow") + listOf("follow_first", "follow_last", "yes_first", "yes_last", "no_last").map { "ALTER TABLE viewer DROP COLUMN $it" } + listOf("DELETE FROM setting WHERE name = 'follows_filled'", "INSERT INTO setting VALUES ('past_lives:b', 'x')", "PRAGMA user_version = 7")) c.createStatement().execute(x) }
        fileStore(old.path).run { val id = sessions().single().id; val before = people(id); assertNull(setting("past_lives:b"), "a paired app is asked again"); assertTrue(fillFollows(3)); assertEquals(4, stats(id).follows, "each person once"); close() }
        fileStore(old.path).run { val id = sessions().single().id; while (fillFollows(3)) Unit; assertFalse(fillFollows()); assertEquals(2, stats(id).follows); assertEquals(7, people(id).sumOf { it.taps }); close() }
    }
    @Test fun `donations of version 1_8 stay and get room for voice and video`() { val old = File(Files.createTempDirectory("lr-mig").toFile(), "old.db"); fileStore(old.path).close()
        DriverManager.getConnection("jdbc:sqlite:${old.path}").use { c -> for (x in listOf("DROP TABLE viewer", "ALTER TABLE donation DROP COLUMN media", "ALTER TABLE player DROP COLUMN stamp", "DROP TABLE shared", "INSERT INTO donation VALUES ('k1', 5, 'Ali', 'hai', 1000, 'MYR', 0)", "PRAGMA user_version = 4")) c.createStatement().execute(x) }
        fileStore(old.path).run { val d = donations().single(); assertEquals("Ali 1000 hai", "${d.name} ${d.cents} ${d.message}"); assertEquals("", d.media); assertTrue(addDonation(d.copy(key = "k2", media = "[]"))); close() }
    }
    @Test fun `the player list of version 1_9 stays and can be shared`() { val old = File(Files.createTempDirectory("lr-mig").toFile(), "old.db"); val f = SimFactory(6); fileStore(old.path).run { feed(open(), listOf(f.chat(f.users[7], "!main Akim 737373737", T0 + 10), f.chat(f.users[7], "!main Siti 848484848", T0 + 20))); close() }
        DriverManager.getConnection("jdbc:sqlite:${old.path}").use { c -> for (x in listOf("DROP TABLE viewer", "ALTER TABLE player DROP COLUMN stamp", "DROP TABLE shared", "UPDATE player SET state = 'DONE', done_at = ${T0 + 500} WHERE name = 'Akim'", "PRAGMA user_version = 5")) c.createStatement().execute(x) }
        fileStore(old.path).run { val id = sessions().single().id; assertEquals(listOf("Akim" to T0 + 500, "Siti" to T0 + 20), players(id).map { it.name to it.stamp }); setPlayer(id, "737373737", app.liverelay.core.players.PlayerState.WAITING); assertEquals(2, players(id).count { it.state == "WAITING" }); assertTrue(File(old.path + ".v5.bak").length() > 0); close() }
    }
}
