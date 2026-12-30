package app.liverelay.connector

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.Mode
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.jdbc.JdbcStores
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files
import kotlin.test.*

/** Runs against the real relay code in Cloudflare's local runtime: `npx wrangler dev --port 8799` in relay-worker/. */
@EnabledIfEnvironmentVariable(named = "LIVERELAY_RELAY", matches = ".+")
class RelayTest {
    @Test fun `pair and recover through the relay only`() = runBlocking<Unit> { withTimeout(40_000) {
        val url = System.getenv("LIVERELAY_RELAY"); val room = "7000000000000000001"; val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun store(n: String) = JdbcStores.open(Files.createTempDirectory("lr-relay").resolve("$n.db").toFile(), Mode.PRODUCTION, n, "1.0.0")
        val a = store("phone"); val b = store("pc"); val id = a.openSession(room, "s"); b.openSession(room, "s")
        val f = SimFactory(3); b.ingest(id, (0 until 400).map { f.gift(f.users[it], SimFactory.GALAXY) }, Normalizer("pc")); a.ingest(id, listOf(f.gift(f.users[900], SimFactory.LION)), Normalizer("phone"))
        fun node(s: app.liverelay.core.store.LiveStore, host: Boolean, tcp: Int) = PeerManager(s, host, if (host) "PC" else "Phone", "t", Diagnostics(null), scope, { Beat("CONNECTED", room, true, 1, 1) }, { room }, WebSocketRelay(waitMs = 10_000), tcpPort = tcp, udpPort = tcp + 1, retryMs = listOf(200), beatMs = 200, syncMs = 500)
        val pc = node(b, true, 43_811); val phone = node(a, false, 43_821); pc.start(); phone.start()
        val code = pc.offer(url).copy(hosts = emptyList()).code(); delay(500); assertEquals("PC", phone.accept(code))
        assertEquals("Relay", phone.peers.first { it.any { p -> p.online } }.first().transport)
        while (a.stats(id).uniqueGifters != 401L || b.stats(id).uniqueGifters != 401L) delay(50)
        println("RELAY ok: 401 gifters on both sides")
        // A short code, where the phone is on another network and only knows the relay. First mistyped, then right.
        val other = node(store("phone2"), false, 43_831); val c = pc.offer(url).short; delay(500)
        assertFailsWith<PeerError> { other.accept(c.take(4) + if (c.endsWith("2222")) "3333" else "2222", url) }.let { assertTrue("not right" in it.message!!, it.message) }; delay(1_500)
        assertEquals("PC", other.accept(ShortCode.pretty(c), url)); assertEquals("Relay", other.also { it.start() }.peers.first { it.any { p -> p.online } }.first().transport); println("RELAY ok: short code"); scope.cancel()
    } }
}
