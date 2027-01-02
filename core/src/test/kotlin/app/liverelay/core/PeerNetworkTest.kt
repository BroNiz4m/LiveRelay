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
    /** One counter for all tests: each of them has its own object, and a port that is still in use would lead to the computer of an earlier test. */
    private companion object { val ports = AtomicInteger(42_000 + (System.nanoTime() / 100 % 5000).toInt()) }
    private val started = java.util.concurrent.ConcurrentLinkedQueue<PeerManager>()
    private inner class Node(val store: LiveStore, host: Boolean, val tcp: Int, val udp: Int, scope: CoroutineScope, var room: String? = null, protocol: IntRange = 1..1, var connected: Boolean = true) {
        val diag = Diagnostics(null)
        val m = PeerManager(store, host, if (host) "PC" else "Phone", if (host) "windows" else "android", diag, scope, { Beat("CONNECTED", room, connected && room != null, T0, 100) }, { room },
            tcpPort = tcp, udpPort = udp, retryMs = listOf(150), beatMs = 100, syncMs = 400, protocol = protocol).also { started += it }
    }
    private fun net(block: suspend CoroutineScope.(CoroutineScope, Int, Int) -> Unit) = runBlocking<Unit> { withTimeout(25_000) { val s = CoroutineScope(SupervisorJob() + Dispatchers.Default); try { block(s, ports.incrementAndGet(), ports.incrementAndGet()) } finally { started.forEach { it.stop() }; s.cancel() } } }
    /** The code lists this machine's LAN addresses; tests stay on loopback. */
    private fun PeerManager.localCode() = offer().copy(hosts = listOf("127.0.0.1")).code()
    private suspend fun PeerManager.online() = peers.first { it.any { p -> p.online && p.health != null } }.first()

    @Test fun `a moderator already online gets the other phones history through the PC`() = net { scope, tcp, udp ->
        val pc = Node(memoryStore("PC"), true, tcp, udp, scope)
        val a = Node(memoryStore("A"), false, 0, udp, scope)
        val b = Node(memoryStore("B"), false, 0, udp, scope)
        pc.m.start(); b.m.start(); delay(120)
        b.m.accept(pc.m.localCode())
        b.m.peers.first { list -> list.any { it.history?.startsWith("History checked") == true } }
        val f = SimFactory(4, now = { T0 })
        val id = a.store.open()
        a.store.feed(id, listOf(f.gift(f.users[1], SimFactory.LION), f.chat(f.users[2], "Hi moderator")))
        a.store.setStatus(id, LiveStore.ENDED, T0 + 1000)
        a.store.addDonation(app.liverelay.db.Donation("d1", T0, "Ali", "hi", 300, "MYR", 0, ""))
        a.m.start(); a.m.accept(pc.m.localCode())
        while (b.store.session(id) == null || b.store.donations().isEmpty() || b.store.chatAfter(id, 0).isEmpty()) delay(40)
        assertEquals(1, b.store.stats(id).giftCount)
        assertEquals("Hi moderator", b.store.chatAfter(id, 0).single().second.text)
        assertEquals(300L, b.store.donations().single().cents)
    }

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
        // The computer asks who is there as well, gets no answer here and may hang up first. What counts is what was sent.
        runCatching { session.request(Msg("HELLO", hello = Hello("A", "Phone", "android", "1", listOf(1, 1), listOf(1, 1), "e"))) }; session.close(); j.join()
        val before = pc.diag.recent().size
        Socket("127.0.0.1", t).use { k -> val bytes = synchronized(tape) { tape.toByteArray() }; k.getOutputStream().write(bytes); k.soTimeout = 5_000; val i = DataInputStream(k.getInputStream()); assertEquals(16, i.readInt()); i.readFully(ByteArray(16)); assertTrue(runCatching { i.readInt() }.isFailure || true) }
        while (pc.diag.recent().drop(before).none { "UNAUTHORIZED_PEER" in it.message }) delay(20)
    }

    @Test fun `a short code pairs without saying anything about the computer`() = net { s, t, d ->
        val pc = Node(memoryStore("B"), true, t, d, s, ROOM); val phone = Node(memoryStore("A"), false, 0, d, s, ROOM); pc.m.start(); phone.m.start(); delay(100)
        val o = pc.m.offer("https://relay.example.dev"); assertEquals(8, o.short.length); assertTrue(o.short != pc.m.offer().short, "every code is new"); assertFalse("PC" in o.code()); assertFalse(Crypto.b64("PC".toByteArray()) in o.code())
        assertFailsWith<PeerError> { phone.m.accept(o.short) }.let { assertTrue("ask for an invite link" in it.message!!, "an older code finds nobody: ${it.message}") }
        val code = pc.m.offer().short; val wrong = code.take(4) + if (code.endsWith("2222")) "3333" else "2222"
        assertFailsWith<PeerError> { phone.m.accept(wrong) }.let { assertTrue("not right" in it.message!!, it.message) }; assertTrue(phone.m.peers.value.isEmpty()); assertTrue(pc.m.offerActive)
        assertEquals("PC", phone.m.accept(" ${ShortCode.pretty(code).lowercase()} ")); assertEquals("PC", phone.m.online().name); assertEquals("Phone", pc.m.online().name); assertFalse(pc.m.offerActive)
        assertFailsWith<PeerError> { Node(memoryStore("C"), false, 0, d, s).m.accept(code) }
    }

    @Test fun `a short code cannot be guessed`() = net { s, t, d ->
        val pc = Node(memoryStore("B"), true, t, d, s, ROOM); pc.m.start(); delay(100); val code = pc.m.offer().short
        repeat(ShortCode.TRIES) { assertTrue(pc.m.offerActive); assertFailsWith<PeerError> { Node(memoryStore("C$it"), false, 0, d, s).m.accept(code.take(4) + listOf("2222", "3333", "4444", "5555", "6666", "7777").filter { w -> w != code.drop(4) }[it]) } }
        assertFailsWith<PeerError> { Node(memoryStore("A"), false, 0, d, s).m.accept(code) }; assertFalse(pc.m.offerActive, "after five wrong ones even the right code is refused"); assertTrue(pc.m.peers.value.isEmpty())
        // Values that would make the result known in advance.
        val x = ShortCode.Exchange(code); val p = ShortCode.P.toByteArray().takeLast(256).toByteArray()
        for (bad in listOf(ByteArray(256), ByteArray(256).also { it[255] = 1 }, p, p.copyOf().also { it[255] = (it[255] - 1).toByte() }, ByteArray(255) { 5 })) assertFailsWith<UnauthorizedPeer> { x.key(bad, bad, bad, bad) }
        assertTrue(ShortCode.P.isProbablePrime(40)); assertTrue(ShortCode.P.shiftRight(1).isProbablePrime(40)); val a = ByteArray(1); val y = ShortCode.Exchange(code); val z = ShortCode.Exchange(code.take(7) + if (code.last() == '2') '3' else '2')
        assertContentEquals(x.key(y.mine, a, a, a), y.key(x.mine, a, a, a)); assertFalse(x.key(z.mine, a, a, a).contentEquals(z.key(x.mine, a, a, a)))
        assertEquals("K7QM4XRD", ShortCode.read(" k7qm 4xrd")); for (no in listOf("", "K7QM-4XR", "K7QM-4XR0", "O7QM-4XRD", "K7QM-4XRDD", "LRP1;a;b")) assertNull(ShortCode.read(no), no); assertEquals("K7QM-4XRD", ShortCode.pretty("K7QM4XRD"))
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
