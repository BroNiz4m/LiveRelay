package app.liverelay.core.recovery

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.Versions
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.net.*
import java.util.concurrent.ConcurrentHashMap

fun interface RelayDialer { suspend fun connect(relayUrl: String, mailbox: String): PeerLink }

data class PeerStatus(
    val peerId: String, val name: String, val online: Boolean = false, val transport: String? = null, val hello: Hello? = null, val health: PeerHealth? = null,
    val problem: String? = null, val syncing: Boolean = false, val lastSyncAt: Long? = null, val lastReport: SyncReport? = null, val relayUrl: String? = null,
)

/** The code shown as a QR. It works once and for five minutes; the lasting secret is created during pairing. */
data class PairingOffer(val pairId: String, val secret: ByteArray, val port: Int, val hosts: List<String>, val relay: String?, val expiresAt: Long,
    /** The same offer for somebody who types: see [ShortCode]. */
    val short: String = "") {
    /** For the QR. The last field was the computer's name until 1.8.0; older apps still expect the field. */
    fun code() = listOf("LRP1", pairId, Crypto.b64(secret), port, hosts.joinToString(","), Crypto.b64((relay ?: "").toByteArray()), "").joinToString(";")
    companion object {
        fun parse(code: String): PairingOffer? = try {
            val p = code.trim().split(';'); require(p.size == 7 && p[0] == "LRP1")
            val secret = Crypto.unb64(p[2]); require(secret.size == 32 && Crypto.unb64(p[1]).size == 16)
            val hosts = p[4].split(',').filter { Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(it) }.take(8)
            PairingOffer(p[1], secret, p[3].toInt().also { require(it in 1..65535) }, hosts, String(Crypto.unb64(p[5])).takeIf { it.isNotEmpty() }, 0)
        } catch (_: Exception) { null }
    }
}

/**
 * Connects this app with its paired apps. Windows is the host (it listens); Android dials: last known address, then a
 * broadcast on the local network, then the relay if one is configured. Monitoring never depends on any of this.
 */
class PeerManager(
    private val store: LiveStore, private val host: Boolean, private val deviceName: String, private val platform: String, private val diag: Diagnostics,
    private val scope: CoroutineScope, private val beat: () -> Beat, private val currentRoom: () -> String?, private val relay: RelayDialer? = null,
    val leases: LeaseBook = LeaseBook(), private val tcpPort: Int = TCP_PORT, private val udpPort: Int = UDP_PORT, private val clock: () -> Long = System::currentTimeMillis,
    private val retryMs: List<Long> = listOf(3_000, 5_000, 10_000, 30_000), private val beatMs: Long = 5_000, private val syncMs: Long = 60_000,
    private val protocol: IntRange = Versions.RECOVERY_PROTOCOL_MIN..Versions.RECOVERY_PROTOCOL,
    /** Shows a comment here for the paired app with this name, or throws a [PeerError] that says why not. */
    private val showComment: (String, CommentAsk) -> Unit = { _, _ -> throw PeerError("OFF") },
    /** The same for a donation. */
    private val showDonation: (String, DonationAsk) -> Unit = { _, _ -> throw PeerError("OFF") },
    /** The paired app shares its connection to Sociabuzz. */
    private val takeSociabuzz: (String, app.liverelay.core.donations.DonationSetup) -> Unit = { _, _ -> throw PeerError("OFF") },
) {
    private val engine = SyncEngine(store)
    private val _peers = MutableStateFlow<List<PeerStatus>>(emptyList())
    val peers: StateFlow<List<PeerStatus>> = _peers
    private val live = ConcurrentHashMap<String, Active>()
    private val dialers = ConcurrentHashMap<String, Job>()
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var job: Job? = null
    @Volatile private var offer: PairingOffer? = null
    @Volatile var listenProblem: String? = null; private set
    val port: Int? get() = server?.localPort

    private class Active(val session: PeerSession, val wake: Channel<Unit> = Channel(Channel.CONFLATED), val lock: kotlinx.coroutines.sync.Mutex = kotlinx.coroutines.sync.Mutex()) { @Volatile var hello: Hello? = null }

    @Synchronized fun start() {
        if (job != null) return
        val j = SupervisorJob(scope.coroutineContext[Job]); job = j
        reload()
        if (host) startHost(CoroutineScope(scope.coroutineContext + j))
        store.read { it.activePeers().executeAsList() }.forEach { p -> if (p.role == CLIENT || p.relay_url != null) dial(p.peer_id) }
    }

    @Synchronized fun stop() {
        job?.cancel(); job = null; dialers.clear()
        runCatching { server?.close() }; runCatching { udp?.close() }; server = null; udp = null
        live.values.forEach { it.session.close() }
    }

    private fun reload() { val old = _peers.value.associateBy { it.peerId }; _peers.value = store.read { it.activePeers().executeAsList() }.map { (old[it.peer_id] ?: PeerStatus(it.peer_id, it.name)).copy(name = it.name, relayUrl = it.relay_url) } }
    private fun update(id: String, f: (PeerStatus) -> PeerStatus) = _peers.update { l -> l.map { if (it.peerId == id) f(it) else it } }

    /** Wakes the sync loop, for example right after monitoring reconnected. */
    fun nudge() = live.values.forEach { it.wake.trySend(Unit) }

    private val networkBack = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Tries paired apps again at once instead of after the usual pause. */
    fun networkBack() { networkBack.tryEmit(Unit) }

    /** True when some paired app has just proved that it is recording this LIVE. */
    fun backupHealthy(): Boolean = _peers.value.any { it.online && it.health?.backupFor(currentRoom(), clock()) == true }

    // ------------------------------------------------------------------ pairing

    fun offer(relayUrl: String? = null): PairingOffer {
        val o = PairingOffer(Crypto.b64(Crypto.random(16)), Crypto.random(32), port ?: tcpPort, localAddresses(), relayUrl?.takeIf { it.isNotBlank() }, clock() + OFFER_MS, ShortCode.create())
        offer = o; tries = 0
        // Waits again after a mistyped code, and as long as the code is shown.
        if (o.relay != null && relay != null) for (box in listOf(mailbox(o.secret), ShortCode.mailbox(o.short))) scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(OFFER_MS) { while (offer === o) { try { serveHost(relay.connect(o.relay, box)) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (offer === o) diag.info("recovery", "Relay pairing: ${e.message}") }; delay(1_000) } }
        }
        return o
    }
    fun cancelOffer() { offer = null }
    val offerActive: Boolean get() = offer?.let { clock() < it.expiresAt } == true
    @Volatile private var tries = 0

    /** Android side: uses a scanned or typed code. [relayUrl] finds a computer on another network. Returns the name of the paired computer. */
    suspend fun accept(code: String, relayUrl: String? = null): String {
        ShortCode.read(code)?.let { return acceptShort(it, relayUrl?.takeIf { u -> u.isNotBlank() }) }
        val o = PairingOffer.parse(code) ?: throw PeerError("This is not a LiveRelay code. It looks like K7QM-4XRD.")
        var last: Exception? = null
        val dials = o.hosts.map { h -> suspend { TcpLink.connect(h, o.port, 2_500) as PeerLink } to h } + listOfNotNull(if (o.relay != null && relay != null) suspend { relay.connect(o.relay, mailbox(o.secret)) } to null else null)
        for ((dial, h) in dials) try {
            return withTimeout(15_000) {
                pairAsClient(SecureLink.asClient(dial(), o.pairId, o.secret), h, o.port, o.relay)
            }
        } catch (e: Exception) { last = e; currentCoroutineContext().ensureActive() }
        throw PeerError(when (last) { is UnauthorizedPeer -> "The code has expired. Create a new one."; null -> "The code contains no usable address"
            else -> "The computer could not be reached. Check that both are on the same Wi-Fi and that Windows Firewall allows LiveRelay." })
    }

    private suspend fun pairAsClient(secure: SecureLink, h: String?, port: Int?, relayUrl: String?): String = coroutineScope {
        val s = PeerSession(secure) { null }
        val run = launch { runCatching { s.run() } }
        val r = try { s.request(Msg("PAIR", hello = hello()), 10_000) } finally { s.close() }
        run.join()
        val name = r.hello?.name?.take(60) ?: "Computer"
        store.update { it.putPeer(secure.pairId, CLIENT, name, r.secret ?: throw PeerError("The other app sent no key"), h, port?.toLong(), relayUrl, clock()) }
        diag.info("recovery", "Paired with $name")
        reload(); if (job != null) dial(secure.pairId)
        name
    }

    /** Looks for the computer that shows this code: on this network first, then at the relay. */
    private suspend fun acceptShort(code: String, relayUrl: String?): String {
        var wrong = false
        suspend fun pair(link: PeerLink, h: String?, port: Int?): String? = try {
            withTimeout(15_000) {
                val x = ShortCode.Exchange(code); link.send(byteArrayOf(SHORT) + x.mine)
                val a = link.receive(); if (a?.size != ShortCode.SIZE + 16) throw UnauthorizedPeer("no answer to a short code")
                val id = a.copyOfRange(ShortCode.SIZE, a.size); val theirs = a.copyOf(ShortCode.SIZE)
                wrong = true; pairAsClient(SecureLink.asClient(link, Crypto.b64(id), x.key(theirs, x.mine, theirs, id)), h, port, relayUrl)
            }
        } catch (e: Exception) { currentCoroutineContext().ensureActive(); diag.info("recovery", "Short code: ${e.message}"); null } finally { link.close() }
        var at: Pair<String, Int>? = null
        repeat(2) { if (at == null) discover("LRQ2".toByteArray() + ShortCode.place(code).toByteArray()) { h, port -> at = h to port }?.let { l -> pair(l, at?.first, at?.second)?.let { return it } } }
        if (!wrong && relayUrl != null && relay != null) try { withTimeout(20_000) { relay.connect(relayUrl, ShortCode.mailbox(code)) }.let { l -> pair(l, null, null)?.let { return it } } } catch (e: Exception) { currentCoroutineContext().ensureActive(); diag.info("recovery", "Short code: ${e.message}") }
        throw PeerError(when { wrong -> "This code is not right. Compare it with the one on the computer, or make a new one there."
            relayUrl == null -> "No computer with this code was found on this Wi-Fi. On different networks, connect Sociabuzz on both first."
            else -> "No computer with this code was found. Keep the code open on the computer and try again." })
    }

    fun unpair(peerId: String) {
        store.update { it.revokePeer(clock(), peerId) }
        dialers.remove(peerId)?.cancel(); live.remove(peerId)?.session?.close(); reload()
        diag.info("recovery", "Pairing removed")
    }
    fun setRelay(peerId: String, url: String?) { store.update { it.setPeerRelay(url?.takeIf { u -> u.isNotBlank() }, peerId) }; reload(); if (job != null) dial(peerId) }

    // ------------------------------------------------------------------ connections

    private fun startHost(s: CoroutineScope) {
        val sock = try { ServerSocket(tcpPort) } catch (_: Exception) { try { ServerSocket(0) } catch (e: Exception) { listenProblem = e.message; diag.error("recovery", "Cannot listen: ${e.message}"); return } }
        server = sock
        s.launch(Dispatchers.IO) {
            val slots = kotlinx.coroutines.sync.Semaphore(12)
            while (isActive) {
                val c = try { runInterruptible { sock.accept() } } catch (_: Exception) { break }
                if (!slots.tryAcquire()) { c.close(); continue }
                launch { try { serveHost(TcpLink(c)) } catch (e: CancellationException) { throw e } catch (e: Exception) { report(e) } finally { slots.release(); runCatching { c.close() } } }
            }
        }
        s.launch(Dispatchers.IO) {
            val u = try { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(udpPort)) } } catch (e: Exception) { diag.warn("recovery", "Discovery is unavailable: ${e.message}"); return@launch }
            udp = u; val buf = ByteArray(64)
            while (isActive) try {
                val p = DatagramPacket(buf, buf.size); runInterruptible { u.receive(p) }
                val mine = when { p.length == 20 && String(buf, 0, 4) == "LRQ1" -> store.read { it.peerById(Crypto.b64(buf.copyOfRange(4, 20))).executeAsOneOrNull() } != null
                    p.length == 8 && String(buf, 0, 4) == "LRQ2" -> offer?.takeIf { clock() < it.expiresAt }?.let { ShortCode.place(it.short) } == String(buf, 4, 4); else -> false }
                if (mine) { val a = "LRA1${sock.localPort}".toByteArray(); u.send(DatagramPacket(a, a.size, p.socketAddress)) }
            } catch (_: Exception) { if (u.isClosed) break }
        }
    }

    private suspend fun serveHost(link: PeerLink) {
        val o = offer
        val secure = try {
            withTimeout(if (link is TcpLink) 10_000 else OFFER_MS) {
                val first = link.receive() ?: throw UnauthorizedPeer("closed before the handshake")
                if (first.size == 1 + ShortCode.SIZE && first[0] == SHORT) return@withTimeout shortAsHost(link, first.copyOfRange(1, first.size), o)
                SecureLink.asHost(link, first) { id -> if (o != null && id == o.pairId && clock() < o.expiresAt) o.secret else store.read { it.peerById(id).executeAsOneOrNull() }?.let { Crypto.unb64(it.secret) } }
            }
        } catch (e: Exception) { link.close(); throw e }
        if (o != null && secure.pairId == o.pairId) pairAsHost(secure, o) else serve(secure)
    }

    /** Every answer is one chance to guess the second half of the code, so there are only a few. */
    private suspend fun shortAsHost(link: PeerLink, theirs: ByteArray, o: PairingOffer?): SecureLink {
        if (o == null || clock() >= o.expiresAt || offer !== o) throw UnauthorizedPeer("no code is shown here")
        if (++tries > ShortCode.TRIES) { offer = null; diag.warn("recovery", "The pairing code was entered wrongly too often and is no longer valid"); throw UnauthorizedPeer("too many tries") }
        val x = ShortCode.Exchange(o.short); val id = Crypto.unb64(o.pairId); link.send(x.mine + id); val key = x.key(theirs, theirs, x.mine, id)
        return SecureLink.asHost(link) { if (it == o.pairId) key else null }
    }

    private suspend fun pairAsHost(secure: SecureLink, o: PairingOffer) {
        lateinit var s: PeerSession
        s = PeerSession(secure) { m ->
            if (m.t != "PAIR" || offer !== o) throw PeerError("NOT_PAIRED")
            offer = null
            val secret = Crypto.b64(Crypto.random(32)); val name = m.hello?.name?.take(60) ?: "Android"
            store.update { it.putPeer(o.pairId, HOST, name, secret, null, null, o.relay, clock()) }
            diag.info("recovery", "Paired with $name"); reload(); if (o.relay != null && job != null) dial(o.pairId)
            Msg("PAIR", hello = hello(), secret = secret)
        }
        withTimeoutOrNull(30_000) { s.run() }
        s.close()
    }

    @Synchronized private fun dial(peerId: String) {
        val parent = job ?: return
        dialers.remove(peerId)?.cancel()
        dialers[peerId] = CoroutineScope(scope.coroutineContext + parent).launch(Dispatchers.IO) {
            var n = 0
            while (isActive) {
                val p = store.read { it.peerById(peerId).executeAsOneOrNull() } ?: break
                try {
                    val link = if (p.role == CLIENT) reach(p.peer_id, p.host, p.port?.toInt(), p.relay_url, p.secret) else relay?.connect(p.relay_url!!, mailbox(Crypto.unb64(p.secret)))
                    if (link != null) {
                        if (p.role == CLIENT) serve(withTimeout(10_000) { SecureLink.asClient(link, peerId, Crypto.unb64(p.secret)) }) else serveHost(link)
                        n = 0
                    } else update(peerId) { if (it.online) it else it.copy(problem = "Not found on this network") }
                } catch (e: CancellationException) { if (!isActive) throw e } catch (e: Exception) { report(e); update(peerId) { if (it.online) it else it.copy(problem = if (e is UnauthorizedPeer) "The other app no longer accepts this pairing" else "Could not connect") } }
                if (withTimeoutOrNull(retryMs[n.coerceAtMost(retryMs.lastIndex)]) { networkBack.first() } != null) { n = 0; delay(400) } else n++
            }
        }
    }

    private suspend fun reach(id: String, host: String?, port: Int?, relayUrl: String?, secret: String): PeerLink? {
        if (host != null && port != null) try { return TcpLink.connect(host, port) } catch (_: java.io.IOException) {}
        discover("LRQ1".toByteArray() + Crypto.unb64(id)) { h, port -> store.update { u -> u.setPeerAddress(h, port.toLong(), id) } }?.let { return it }
        return if (relayUrl != null && relay != null) relay.connect(relayUrl, mailbox(Crypto.unb64(secret))) else null
    }

    /** Asks every local network who has this pairing, or shows this code, and connects to the first answer that works: a computer with virtual adapters answers from several addresses. */
    private suspend fun discover(q: ByteArray, found: (String, Int) -> Unit): PeerLink? = withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; val end = System.nanoTime() + 1_200_000_000L; val tried = HashSet<Pair<String, Int>>()
                (listOf("255.255.255.255") + broadcasts()).distinct().forEach { runCatching { s.send(DatagramPacket(q, q.size, InetAddress.getByName(it), udpPort)) } }
                while (true) {
                    ensureActive(); s.soTimeout = ((end - System.nanoTime()) / 1_000_000).toInt().coerceAtLeast(1)
                    val p = DatagramPacket(ByteArray(32), 32); s.receive(p)
                    val a = String(p.data, 0, p.length); val port = a.removePrefix("LRA1").toIntOrNull(); if (!a.startsWith("LRA1") || port == null) continue
                    val h = plainAddress(p.address); if (!tried.add(h to port)) continue
                    try { return@withContext TcpLink.connect(h, port).also { found(h, port) } } catch (_: java.io.IOException) {}
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    private suspend fun serve(link: SecureLink) = coroutineScope {
        val id = link.pairId; val peerHello = CompletableDeferred<Hello>()
        val session = PeerSession(link) { m ->
            when (m.t) {
                "HELLO" -> { m.hello?.let { peerHello.complete(it) }; Msg("HELLO", hello = hello()) }
                "BEAT" -> { m.beat?.let { b -> val first = _peers.value.find { it.peerId == id }?.health == null; update(id) { it.copy(health = PeerHealth(b, clock())) }; if (first) live[id]?.wake?.trySend(Unit) }; null }
                "LEASE" -> { val b = beat(); Msg("LEASE", lease = m.lease?.let { leases.answer(it, if (b.connected && !b.updating) b.roomId else null) }) }
                else -> { if (!peerHello.isCompleted) throw PeerError("HELLO_FIRST")
                    val from = _peers.value.find { it.peerId == id }?.name ?: "a paired app"
                    when (m.t) { "COMMENT" -> { showComment(from, m.comment ?: throw PeerError("NO_COMMENT")); Msg("COMMENT") }; "DONATION" -> { showDonation(from, m.donation ?: throw PeerError("NO_DONATION")); Msg("DONATION") }
                        "SOCIABUZZ" -> { takeSociabuzz(from, m.sociabuzz ?: throw PeerError("NO_SETUP")); Msg("SOCIABUZZ") }; else -> engine.answer(m) } }
            }
        }
        val active = Active(session)
        live.put(id, active)?.session?.close()
        val run = launch { session.run() }
        try {
            val h = session.request(Msg("HELLO", hello = hello()), 10_000).hello ?: throw PeerError("No greeting")
            peerHello.complete(h); active.hello = h
            if (Negotiation.choose(h, protocol.first, protocol.last) == null) {
                update(id) { it.copy(online = false, hello = h, problem = "Versions are not compatible. Update ${if ((h.protocol.lastOrNull() ?: 0) < protocol.first) "the other app" else "this app"}.") }
                diag.warn("recovery", "Incompatible recovery protocol ${h.protocol}"); delay(10_000); return@coroutineScope
            }
            store.update { it.setPeerName(h.name.take(60), id) }
            update(id) { it.copy(online = true, name = h.name.take(60), transport = session.transport, hello = h, problem = null, health = null) }
            diag.info("recovery", "Connected to ${h.name} ${h.appVersion} over ${session.transport}")
            val beats = launch { while (true) { session.send(Msg("BEAT", beat = beat())); delay(beatMs) } }
            val syncs = launch { while (true) { currentRoom()?.let { room -> runCatching { sync(id, active, room) }.onFailure { e -> if (e is CancellationException) throw e } }; withTimeoutOrNull(syncMs) { active.wake.receive() } } }
            run.join(); beats.cancel(); syncs.cancel()
        } finally {
            session.close()
            if (live.remove(id, active)) update(id) { it.copy(online = false, transport = null, health = null, syncing = false) }
            run.cancel()
        }
    }

    /** Pulls [room] from one peer (or every connected one) now and reports what happened. */
    suspend fun syncNow(room: String, peerId: String? = null): SyncReport {
        val targets = live.filter { (peerId == null || it.key == peerId) && it.value.hello != null }
        if (targets.isEmpty()) throw PeerError("No paired app is connected")
        return targets.map { sync(it.key, it.value, room) }.last()
    }

    private suspend fun sync(id: String, a: Active, room: String): SyncReport = a.lock.run {
        lock()
        try {
            update(id) { it.copy(syncing = true) }
            val r = engine.pull(room, id, a.hello!!.dbEpoch, a.session.transport) { a.session.request(it) }
            if (r.merged > 0) diag.info("recovery", "Recovered ${r.merged} events (${r.duplicates} already here, ${r.insideOverlap} missed while connected)")
            if (r.divergentMinutes > 0) diag.warn("recovery", "${r.divergentMinutes} minutes still differ from the other app")
            update(id) { it.copy(lastSyncAt = clock(), lastReport = r, problem = null) }
            r
        } catch (e: PeerError) { if (e.message !in setOf("NO_SESSION")) diag.warn("recovery", "Sync: ${e.message}"); throw PeerError(EXPLAIN[e.message] ?: e.message!!) } finally { update(id) { it.copy(syncing = false) }; unlock() }
    }

    /** Asks every connected app to show a comment now. With each name comes null when it did, or the reason why not. */
    suspend fun show(c: CommentAsk) = ask(Msg("COMMENT", comment = c))
    suspend fun show(d: DonationAsk) = ask(Msg("DONATION", donation = d))
    suspend fun share(s: app.liverelay.core.donations.DonationSetup) = ask(Msg("SOCIABUZZ", sociabuzz = s))
    private suspend fun ask(m: Msg): List<Pair<String, String?>> = coroutineScope {
        live.filter { it.value.hello != null }.map { (id, a) -> async { (_peers.value.find { it.peerId == id }?.name ?: "the paired app") to try { a.session.request(m, 3_000); null } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "LOST" } } }.awaitAll()
    }

    /** Something in our state that the other app shows has just changed; the next beat would come too late. */
    fun beatNow() = live.values.filter { it.hello != null }.forEach { a -> scope.launch(Dispatchers.IO) { runCatching { a.session.send(Msg("BEAT", beat = beat())) } } }

    // ------------------------------------------------------------------ update lease

    /** Asks the backup app to keep recording while this one installs an update. */
    suspend fun requestLease(room: String): LeaseMsg {
        val ask = leases.begin() ?: return LeaseMsg("REQUEST", reason = "The other app is updating right now")
        var answer: LeaseMsg? = null
        try {
            for ((id, a) in live) {
                if (_peers.value.find { it.peerId == id }?.health?.backupFor(room, clock()) != true) continue
                answer = try { a.session.request(Msg("LEASE", lease = ask.copy(roomId = room)), 5_000).lease } catch (_: PeerError) { null }
                if (answer?.granted == true) break
            }
        } finally { leases.finish(answer) }
        return answer ?: LeaseMsg("REQUEST", reason = "No paired app is recording this LIVE")
    }
    suspend fun resumed(leaseId: String) { leases.endMine(); live.values.forEach { runCatching { it.session.request(Msg("LEASE", lease = LeaseMsg("RESUMED", leaseId)), 5_000) } } }

    private fun report(e: Exception) { if (e is UnauthorizedPeer) diag.warn("recovery", "UNAUTHORIZED_PEER: ${e.message}") else diag.info("recovery", "Peer connection: ${e.message}") }
    private fun hello() = Hello(store.deviceId, deviceName, platform, store.appVersion, listOf(protocol.first, protocol.last), listOf(Versions.EVENT_SCHEMA_MIN_READ, Versions.EVENT_SCHEMA), store.epoch)

    companion object {
        const val TCP_PORT = 47655; const val UDP_PORT = 47654; const val OFFER_MS = 300_000L; private const val SHORT: Byte = 2
        /** Role stored for the other app's pairing: did we dial it, or does it dial us? */
        const val CLIENT = "CLIENT"; const val HOST = "HOST"
        private val EXPLAIN = mapOf("NO_SESSION" to "The other app has not recorded this LIVE", "MODE_MISMATCH" to "The other app is in a different mode")

        /** Unguessable address on the relay; the relay itself cannot read anything. */
        fun mailbox(secret: ByteArray) = Crypto.hkdf(secret, ByteArray(0), "liverelay/1/mailbox").let { b -> b.joinToString("") { "%02x".format(it) } }

        private fun interfaces() = runCatching { NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback } }.getOrDefault(emptyList())
            .sortedBy { n -> if (listOf("virtual", "hyper-v", "vethernet", "vmware", "docker", "wsl", "tap", "tun").any { it in "${n.name} ${n.displayName}".lowercase() }) 1 else 0 }
        fun localAddresses(): List<String> = interfaces().flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.mapNotNull { it.hostAddress }.distinct().take(4)
        /** Windows reports self-assigned IPv4 addresses (169.254…) as IPv6 with a scope, which cannot be connected to. */
        internal fun plainAddress(a: InetAddress): String { val b = a.address; return if (b.size == 16 && (0..9).all { b[it] == 0.toByte() } && b[10] == (-1).toByte() && b[11] == (-1).toByte()) InetAddress.getByAddress(b.copyOfRange(12, 16)).hostAddress!! else a.hostAddress!! }
        private fun broadcasts() = interfaces().flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast?.hostAddress }
    }
}
