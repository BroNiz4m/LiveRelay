package app.liverelay.core.recovery

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** Carries opaque frames between the two apps: TCP on the same network, or a WebSocket relay. */
interface PeerLink {
    val name: String
    suspend fun send(frame: ByteArray)
    /** Null when the other side closed. */
    suspend fun receive(): ByteArray?
    fun close()
}

const val MAX_FRAME = 8 * 1024 * 1024

class TcpLink(private val socket: Socket) : PeerLink {
    override val name = "LAN"
    val remote: String? get() = socket.inetAddress?.hostAddress
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = DataOutputStream(socket.getOutputStream().buffered())
    init { socket.tcpNoDelay = true; socket.soTimeout = 30_000 }

    override suspend fun send(frame: ByteArray) = withContext(Dispatchers.IO) { output.writeInt(frame.size); output.write(frame); output.flush() }
    override suspend fun receive(): ByteArray? = runInterruptible(Dispatchers.IO) {
        val n = try { input.readInt() } catch (_: java.io.EOFException) { return@runInterruptible null }
        require(n in 1..MAX_FRAME) { "frame of $n bytes" }
        ByteArray(n).also { input.readFully(it) }
    }
    override fun close() { runCatching { socket.close() } }

    companion object {
        suspend fun connect(host: String, port: Int, timeoutMs: Int = 3_000): TcpLink = withContext(Dispatchers.IO) {
            val s = Socket()
            try { s.connect(InetSocketAddress(host, port), timeoutMs); TcpLink(s) } catch (e: Exception) { runCatching { s.close() }; throw e }
        }
    }
}

class UnauthorizedPeer(message: String) : Exception(message)

/**
 * Encrypts frames with keys that exist only for this connection. Both sides add randomness to the key, so frames
 * recorded from an earlier connection cannot be replayed, and a counter as nonce makes any reordering fail.
 */
class SecureLink private constructor(private val link: PeerLink, val pairId: String, private val sendKey: ByteArray, private val receiveKey: ByteArray) {
    val transport get() = link.name
    val remote get() = (link as? TcpLink)?.remote
    private val sendLock = Mutex()
    private var sent = 0L; private var received = 0L

    private fun iv(n: Long) = ByteArray(12).also { for (i in 0..7) it[11 - i] = (n ushr (8 * i)).toByte() }
    suspend fun send(plain: ByteArray) = sendLock.withLock { link.send(Crypto.seal(sendKey, iv(sent++), plain)) }
    suspend fun receive(): ByteArray? {
        val frame = link.receive() ?: return null
        return try { Crypto.open(receiveKey, iv(received++), frame) } catch (e: java.security.GeneralSecurityException) { throw UnauthorizedPeer("frame could not be authenticated") }
    }
    fun close() = link.close()

    companion object {
        private const val VERSION: Byte = 1
        private const val ID = 16

        suspend fun asClient(link: PeerLink, pairId: String, secret: ByteArray): SecureLink {
            val mine = Crypto.random(16)
            link.send(byteArrayOf(VERSION) + Crypto.unb64(pairId) + mine)
            val theirs = link.receive() ?: throw UnauthorizedPeer("the other app does not know this pairing")
            require(theirs.size == 16) { "bad handshake" }
            return SecureLink(link, pairId, key(secret, mine, theirs, "client"), key(secret, mine, theirs, "host"))
        }

        /** [secretFor] returns null for unknown or revoked pairings; nothing is answered in that case. */
        suspend fun asHost(link: PeerLink, first: ByteArray? = null, secretFor: (String) -> ByteArray?): SecureLink {
            val hello = first ?: link.receive() ?: throw UnauthorizedPeer("closed before the handshake")
            if (hello.size != 1 + ID + 16 || hello[0] != VERSION) throw UnauthorizedPeer("not a LiveRelay handshake")
            val pairId = Crypto.b64(hello.copyOfRange(1, 1 + ID)); val theirs = hello.copyOfRange(1 + ID, hello.size)
            val secret = secretFor(pairId) ?: throw UnauthorizedPeer("unknown or revoked pairing")
            val mine = Crypto.random(16)
            link.send(mine)
            return SecureLink(link, pairId, key(secret, theirs, mine, "host"), key(secret, theirs, mine, "client"))
        }

        private fun key(secret: ByteArray, client: ByteArray, host: ByteArray, who: String) = Crypto.hkdf(secret, client + host, "liverelay/1/$who")
    }
}
