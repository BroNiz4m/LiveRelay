package app.liverelay.core.app

import app.liverelay.core.alerts.*
import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.recovery.Msg
import app.liverelay.core.recovery.SyncEngine
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.sim.SimUser
import app.liverelay.core.store.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

data class TestStep(val text: String, val expected: String, val actual: String) { val ok get() = expected == actual }
data class TestResult(val name: String, val steps: List<TestStep>, val ms: Long, val error: String? = null) { val ok get() = error == null && steps.isNotEmpty() && steps.all { it.ok } }

/**
 * Checks a user can run on their own device. They use the same decoder, database, monitor and recovery code as a real
 * LIVE, on temporary databases that are deleted afterwards. A result is only "passed" when the numbers were compared.
 */
class SelfTests(private val open: (String) -> LiveStore, private val dir: File) {
    private inner class Ctx { val steps = ArrayList<TestStep>(); fun check(text: String, expected: Any?, actual: Any?) { steps += TestStep(text, "$expected", "$actual") } }
    private class Test(val name: String, val about: String, val run: suspend Ctx.() -> Unit)

    val names: List<Pair<String, String>> get() = tests.map { it.name to it.about }

    private val tests = listOf(
        Test("Gift streak", "A streak of 25 Roses is one gift of 25") { withStore { s, id ->
            val f = SimFactory(1); s.ingest(id, f.streak(f.users[0], SimFactory.ROSE, 25), Normalizer("test"))
            check("Transactions", 1, s.allTransactions(id).size); check("Gifts of this person", 25L, s.gifters(id).single().gift_count); check("Coin value", 25L, s.gifters(id).single().total_coins)
        } },
        Test("Repeated messages", "The same messages three times count once") { withStore { s, id ->
            val f = SimFactory(2); val m = listOf(f.gift(f.users[0], SimFactory.GALAXY), f.follow(f.users[1]), f.gift(f.users[2], SimFactory.LION))
            repeat(3) { s.ingest(id, m, Normalizer("test")) }
            check("Gifts", 2L, s.stats(id).giftCount); check("Coin value", 30_999L, s.stats(id).giftCoins); check("Follows", 1L, s.stats(id).follows)
        } },
        Test("Every gifter kept", "1,000 people send one gift each") { withStore { s, id ->
            val f = SimFactory(3); s.ingest(id, f.users.take(1000).map { f.gift(it, SimFactory.ROSE, 1, true) }, Normalizer("test"))
            check("Unique gifters", 1000L, s.stats(id).uniqueGifters); check("Rows in the list", 1000, s.gifters(id).size); check("Rows in the Top 10", 10, s.top(id).size)
        } },
        Test("Lost connection", "Drops twice, repeats old messages, then ends") {
            val s = open(tmp("a")); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val f = SimFactory(4); val all = (0 until 30).map { f.gift(f.users[it], SimFactory.GALAXY) }; var n = 0
                val c = object : LiveConnector {
                    override suspend fun lookup(username: String) = Lookup.Live(Room("7000000000000000001", username))
                    override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) { sink.opened(null); n++; sink.messages(all.take(n * 10), null); if (n == 3) { sink.messages(listOf(f.control(ControlAction.ENDED)), null); awaitCancellation() } }
                }
                val m = Monitor(s, c, scope, Diagnostics(null), MonitorConfig(backoffMs = listOf(100), batchMs = 10)); m.start("self.test")
                withTimeout(20_000) { m.state.first { it.phase == Phase.ENDED } }
                check("Connections", 3, n); check("Sessions", 1, s.sessions().size); check("Gifts", 30L, s.stats(s.sessions().single().id).giftCount); check("Session status", LiveStore.ENDED, s.sessions().single().status)
            } finally { scope.cancel(); drop(s) }
        },
        Test("Recovery between two apps", "Each side missed different gifts, and both missed 6 of 200") {
            val a = open(tmp("a")); val b = open(tmp("b"))
            try {
                val f = SimFactory(5); val id = a.openSession("7000000000000000001", "self.test"); b.openSession("7000000000000000001", "self.test")
                val all = (0 until 200).map { f.gift(f.users[it % 60], if (it % 3 == 0) SimFactory.GALAXY else SimFactory.HAT) }
                a.ingest(id, all.filterIndexed { i, _ -> i % 5 != 0 }, Normalizer("a")); b.ingest(id, all.filterIndexed { i, _ -> i % 7 != 0 }, Normalizer("b"))
                suspend fun pull(to: LiveStore, from: LiveStore, name: String) = SyncEngine(to).pull("7000000000000000001", name, from.epoch, "TEST") { m: Msg -> SyncEngine(from).answer(m)!! }
                pull(a, b, "b"); pull(b, a, "a")
                // What neither app received cannot come back: 200 sent, 6 missed by both.
                check("Gifts here", 194L, a.stats(id).giftCount); check("Gifts on the other side", 194L, b.stats(id).giftCount); check("Same gifter list", true, a.gifters(id).map { it.user_id to it.total_coins } == b.gifters(id).map { it.user_id to it.total_coins }); check("Gained when repeated", 0, pull(a, b, "b").merged)
            } finally { drop(a); drop(b) }
        },
        Test("Alerts in a rush", "Two people send gifts together while others follow") {
            val f = SimFactory(6); val n = Normalizer("test"); var now = 1_000_000L; val log = HashMap<AlertOutcome, Int>()
            val e = AlertEngine(AlertConfig(follow = AlertRule(sound = "file:follow"), gift = AlertRule(sound = "file:gift")), { now }) { _, _, o, _ -> log.merge(o, 1, Int::plus) }
            fun send(m: RawMessage) = e.offer((n.normalize(m, "7000000000000000001") as Normalizer.Result.Event).event)
            val a = f.streak(f.users[0], SimFactory.ROSE, 20); val b = f.streak(f.users[1], SimFactory.FINGER_HEART, 20); a.zip(b).forEach { (x, y) -> send(x); send(y); now += 100 }
            send(f.follow(f.users[2])); send(f.follow(f.users[2])); e.tick()
            check("Pop-ups, one for each person", 3, e.cards.value.size); check("Number on both gifts", listOf(20L, 20L), e.cards.value.filter { it.kind.isGift }.map { it.gifts.first().count })
            check("Sounds, one for each person", listOf("file:gift", "file:gift", "file:follow"), generateSequence { e.nextSound() }.map { it.sound }.toList())
            (10 until 40).forEach { send(f.follow(f.users[it])) }; var most = 0; repeat(300) { now += 100; e.tick(); most = maxOf(most, e.cards.value.size) }
            check("Never more than fit on the screen", 3, most); check("30 follows at once, all shown or counted", 30, log.entries.filter { it.key in listOf(AlertOutcome.SHOWN, AlertOutcome.MERGED) }.sumOf { it.value } + generateSequence { e.nextSound() }.count() + (log[AlertOutcome.SKIPPED_LATE] ?: 0)); check("Nothing left over", 0, e.cards.value.size)
        },
        Test("Player list", "Only moderators and the owner of the LIVE can choose players") { withStore { s, id ->
            val f = SimFactory(8); val mod = f.users[7]; val viewer = f.users[1]; val owner = SimUser(1, "self.test", "Owner"); val now = System.currentTimeMillis(); s.ingest(id, listOf(
                mod to "!main Akim 737373737 (1234)", viewer to "!main Viewer 111111111", viewer.copy(nickname = "Moderator") to "!main Fake 222222222", owner to "!Mod Siti (0848484848)", mod to "!main Akim 737373737", mod to "!main Raj 939393939", mod to "!buang 939393939", viewer to "!buang 737373737"
            ).mapIndexed { i, (who, text) -> f.chat(who, text, now + i) }, Normalizer("test"))
            check("On the list, in order", listOf("Akim 737373737", "Siti 0848484848"), s.players(id).map { "${it.name} ${it.game_id}" }); check("Server number", "1234", s.players(id).first().server); check("Ignored people", 1, s.ignoredCommands.value.size)
        } },
        Test("Speed on this device", "10,000 events are stored and nothing is lost") { withStore { s, id ->
            val f = SimFactory(7); val m = (0 until 10_000).map { if (it % 5 == 0) f.gift(f.users[it % 700], SimFactory.HAT) else f.like(f.users[it % 700], 3, it.toLong()) }
            val t = System.nanoTime(); m.chunked(200).forEach { s.ingest(id, it, Normalizer("test")) }; val ms = (System.nanoTime() - t) / 1_000_000
            check("Events stored", 10_000L, s.read { it.eventCount().executeAsOne() }); check("Gifts", 2_000L, s.stats(id).giftCount); check("Database check", "ok", s.integrityCheck()); check("Faster than 200 events per second (took $ms ms)", true, ms < 50_000)
        } },
    )

    suspend fun run(name: String): TestResult = withContext(Dispatchers.Default) {
        val t = tests.first { it.name == name }; val c = Ctx(); val began = System.nanoTime()
        val error = try { t.run(c); null } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); "Timed out" } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }
        TestResult(name, c.steps, (System.nanoTime() - began) / 1_000_000, error)
    }

    private var counter = 0
    private fun tmp(n: String) = "selftest-$n-${System.currentTimeMillis()}-${counter++}.db"
    private suspend fun withStore(block: suspend (LiveStore, String) -> Unit) { val s = open(tmp("x")); try { block(s, s.openSession("7000000000000000001", "self.test")) } finally { drop(s) } }
    private fun drop(s: LiveStore) { s.close(); dir.listFiles { f -> f.name.startsWith("selftest-") }?.forEach { it.delete() } }
}
