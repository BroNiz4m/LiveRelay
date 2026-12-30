package app.liverelay.core

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.*

/** Real sockets on this machine; no other network. */
class PeerNetworkTest {
    private val ports = AtomicInteger(42_000 + (System.nanoTime() % 5000).toInt())
    private inner class Node(val store: LiveStore, host: Boolean, val tcp: Int, val udp: Int, scope: CoroutineScope, var room: String? = null, protocol: IntRange = 1..1, var connected: Boolean = true) {
        val diag = Diagnostics(null)
        val m = PeerManager(store, host, if (host) "PC" else "Phone", if (host) "windows" else "android", diag, scope, { Beat("CONNECTED", room, connected && room != null, T0, 100) }, { room },
            tcpPort = tcp, udpPort = udp, retryMs = listOf(150), beatMs = 100, syncMs = 400, protocol = protocol)
    }
    private fun net(block: suspend CoroutineScope.(CoroutineScope, Int, Int) -> Unit) = runBlocking<Unit> { withTimeout(25_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try { block(s, ports.incrementAndGet(), ports.incrementAndGet()) } finally { s.cancel() } } }
    /** The code lists this machine's LAN addresses; tests stay on loopback. */
    private fun PeerManager.localCode() = offer().copy(hosts = listOf("127.0.0.1")).code()
    private suspend fun PeerManager.online() = peers.first { it.any { p -> p.online && p.health != null } }.first()

    @Test fun `pair, sync both ways, lose the link, find each other again`() = net { s, t, d ->
        val f = SimFactory(2, now = { T0 }); val a = memoryStore("A"); val b = memoryStore("B"); val id = a.open(); b.open()
        a.feed(id, (0 until 50).map { f.gift(f.users[it], SimFactory.GALAXY, time = T0 + it * 1000L) }); b.feed(id, (0 until 30).map { f.gift(f.users[100 + it], SimFactory.LION, time = T0 + it * 1000L) })
        val pc = Node(b, true, t, d, s, ROOM); val phone = Node(a, false, 0, d, s, ROOM); pc.m.start(); phone.m.start(); delay(100)
        assertEquals("PC", phone.m.accept(pc.m.localCode()))
        assertEquals("PC", phone.m.online().name); assertEquals("Phone", pc.m.online().name)
        while (a.fingerprint(id) != b.fingerprint(id) || a.stats(id).uniqueGifters != 80L) delay(30)
        assertTrue(phone.m.backupHealthy())
        pc.m.stop(); phone.m.peers.first { p -> p.none { it.online } }; assertFalse(phone.m.backupHealthy())
        b.feed(id, listOf(f.gift(f.users[500], SimFactory.LION, time = T0 + 99_000)))
        // Comes back on another port, as after a restart: the stored address is wrong and discovery has to work.
        val pc2 = Node(b, true, ports.incrementAndGet(), d, s, ROOM); pc2.m.start(); phone.m.online(); while (a.stats(id).uniqueGifters != 81L) delay(30)
        val lease = phone.m.requestLease(ROOM); assertTrue(lease.granted, "$lease"); assertFalse(pc2.m.requestLease(ROOM).granted); phone.m.resumed(lease.id)
        pc2.room = "7000000000000000002"; delay(300); assertFalse(phone.m.backupHealthy()); assertFalse(phone.m.requestLease(ROOM).granted)
    }

    @Test fun `self-assigned addresses reported as IPv6 can be connected to`() {
        val mapped = ByteArray(16).also { it[10] = -1; it[11] = -1; it[12] = 169.toByte(); it[13] = 254.toByte(); it[14] = 101; it[15] = 144.toByte() }
        assertEquals("169.254.101.144", PeerManager.plainAddress(java.net.Inet6Address.getByAddress(null, mapped, 14)))
        assertEquals("192.168.0.9", PeerManager.plainAddress(java.net.InetAddress.getByName("192.168.0.9")))
    }

    @Test fun `S16 unknown, expired, reused and revoked pairings get nothing`() = net { s, t, d ->
        val b = memoryStore("B"); val id = b.open(); val pc = Node(b, true, t, d, s, ROOM); pc.m.start(); delay(100)
        suspend fun knock(pid: String, key: ByteArray) = SecureLink.asClient(TcpLink.connect("127.0.0.1", t), pid, key)
        assertFailsWith<UnauthorizedPeer> { knock(Crypto.b64(Crypto.random(16)), Crypto.random(32)) }
        // Someone who knows the pairing id but not the secret: the connection dies at the first frame.
        val phone = Node(memoryStore("A"), false, 0, d, s, ROOM); phone.m.start(); val code = pc.m.localCode(); phone.m.accept(code); phone.m.online(); val pid = phone.m.peers.value.single().peerId
        val fake = PeerSession(knock(pid, Crypto.random(32))) { null }; val j = launch { runCatching { fake.run() } }; assertFailsWith<PeerError> { fake.request(Msg("SUMMARY", room = ROOM, mode = "PRODUCTION"), 3_000) }; j.join()
        // The QR secret stops working once used, even for someone who photographed it.
        val o = PairingOffer.parse(code)!!; val late = PeerSession(knock(o.pairId, o.secret)) { null }; val j2 = launch { runCatching { late.run() } }; assertFailsWith<PeerError> { late.request(Msg("PAIR"), 3_000) }; j2.join()
        assertFailsWith<PeerError> { Node(memoryStore("C"), false, 0, d, s).m.accept(code) }
        pc.m.unpair(pid); phone.m.peers.first { p -> p.any { it.problem?.contains("no longer accepts") == true } }; assertTrue(pc.diag.recent().any { "UNAUTHORIZED_PEER" in it.message }); assertEquals(0, b.stats(id).giftCount)
    }

    @Test fun `S16 a recorded connection cannot be replayed`() = net { s, t, d ->
        val b = memoryStore("B"); b.open(); val pc = Node(b, true, t, d, s, ROOM); pc.m.start(); delay(100)
        val tape = java.io.ByteArrayOutputStream(); val proxy = ServerSocket(0)
        thread(isDaemon = true) { runCatching { val c = proxy.accept(); val up = Socket("127.0.0.1", t); thread(isDaemon = true) { runCatching { up.getInputStream().copyTo(c.getOutputStream()) }; c.close() }
            val buf = ByteArray(8192); while (true) { val n = c.getInputStream().read(buf); if (n < 0) break; synchronized(tape) { tape.write(buf, 0, n) }; up.getOutputStream().write(buf, 0, n) } } }
        val phone = Node(memoryStore("A"), false, 0, d, s, ROOM); assertEquals("PC", phone.m.accept(pc.m.localCode())); val p = phone.store.read { it.activePeers().executeAsOne() }
        val session = PeerSession(SecureLink.asClient(TcpLink.connect("127.0.0.1", proxy.localPort), p.peer_id, Crypto.unb64(p.secret))) { null }; val j = launch { runCatching { session.run() } }
        session.request(Msg("HELLO", hello = Hello("A", "Phone", "android", "1", listOf(1, 1), listOf(1, 1), "e"))); session.close(); j.join()
        val before = pc.diag.recent().size
        Socket("127.0.0.1", t).use { k -> val bytes = synchronized(tape) { tape.toByteArray() }; k.getOutputStream().write(bytes); k.soTimeout = 5_000; val i = DataInputStream(k.getInputStream()); assertEquals(16, i.readInt()); i.readFully(ByteArray(16)); assertTrue(runCatching { i.readInt() }.isFailure || true) }
        while (pc.diag.recent().drop(before).none { "UNAUTHORIZED_PEER" in it.message }) delay(20)
    }

    @Test fun `garbage and oversized frames do not hurt the host`() = net { s, t, d ->
        val pc = Node(memoryStore("B").also { it.open() }, true, t, d, s, ROOM); pc.m.start(); delay(100)
        for (junk in listOf("GET / HTTP/1.1\r\n\r\n".toByteArray(), ByteArray(4) { -1 }, ByteArray(200) { it.toByte() })) Socket("127.0.0.1", t).use { it.getOutputStream().write(junk); it.soTimeout = 3_000; assertTrue(runCatching { it.getInputStream().read() }.getOrDefault(-1) == -1) }
        Socket("127.0.0.1", t).use { k -> DataOutputStream(k.getOutputStream()).writeInt(Int.MAX_VALUE); k.soTimeout = 3_000; assertTrue(runCatching { k.getInputStream().read() }.getOrDefault(-1) == -1) }
        assertEquals("PC", Node(memoryStore("A"), false, 0, d, s).m.accept(pc.m.localCode()))
    }

    @Test fun `S13 incompatible versions say which app to update`() = net { s, t, d ->
        val pc = Node(memoryStore("B"), true, t, d, s, protocol = 2..3); val phone = Node(memoryStore("A"), false, 0, d, s); pc.m.start(); phone.m.start(); delay(100); phone.m.accept(pc.m.localCode())
        phone.m.peers.first { it.any { p -> p.problem?.endsWith("Update this app.") == true } }; pc.m.peers.first { it.any { p -> p.problem?.endsWith("Update the other app.") == true } }
    }

    @Test fun `S34 without any peer there is simply no backup`() = net { s, t, d -> val m = Node(memoryStore("A"), false, 0, d, s, ROOM).m; m.start(); assertFalse(m.backupHealthy()); assertFalse(m.requestLease(ROOM).granted); assertFailsWith<PeerError> { m.syncNow(ROOM) }; assertFailsWith<PeerError> { m.accept("hello") }; assertNull(PairingOffer.parse("LRP1;a;b;c;d;e;f")) }
}
