package app.liverelay.core.recovery

import app.liverelay.core.model.sha256
import java.nio.ByteBuffer

/**
 * One invitation for the streamer's phone, sent as a link. It works once and for 24 hours, and the two apps need not be
 * there at the same moment: the phone keeps it and meets the computer at the [relay] as soon as both are.
 *
 * Everything stands behind the # of the link, which browsers do not send anywhere. The connection to Sociabuzz is not in
 * it, because that would still work after the 24 hours: the computer hands it over once the two are paired.
 */
data class Invite(val pairId: String, val secret: ByteArray, val relay: String, val expiresAt: Long) {
    fun code(): String { val r = relay.toByteArray()
        val b = Crypto.unb64(pairId) + secret + ByteBuffer.allocate(5).putInt((expiresAt / 60_000).toInt()).put(r.size.toByte()).array() + r; return MARK + Crypto.b64(b + check(b)) }
    fun link() = "$relay/i#${code()}"
    fun expired(now: Long) = now >= expiresAt

    companion object {
        const val VALID_MS = 24 * 3_600_000L; private const val MARK = "LRI1"
        private fun check(b: ByteArray) = sha256(b).copyOf(4)
        /** Letters that make up such a code, wherever they stand: in the link, alone, or in the middle of a message. */
        private val CODE = Regex("$MARK[A-Za-z0-9_-]{60,700}")
        /** Does this look like an invitation, whole or not? */
        fun looksLike(text: String) = MARK in text
        /** Null when there is none in it, or when a part of it is missing. */
        fun parse(text: String): Invite? = runCatching {
            val all = Crypto.unb64(CODE.find(text)!!.value.removePrefix(MARK)); val b = all.copyOf(all.size - 4); require(check(b).contentEquals(all.copyOfRange(b.size, all.size)))
            val n = b[52].toInt() and 255; require(b.size == 53 + n); val relay = String(b, 53, n); require(usable(relay))
            Invite(Crypto.b64(b.copyOf(16)), b.copyOfRange(16, 48), relay, ByteBuffer.wrap(b, 48, 4).int * 60_000L)
        }.getOrNull()
        /** An encrypted address without anything behind the name. Plain http only on this very machine, for tests. */
        fun usable(relay: String) = relay.length <= 200 && Regex("""https://[A-Za-z0-9.-]+(:\d+)?|http://(127\.0\.0\.1|10\.0\.2\.2|localhost):\d+""").matches(relay)
    }
}
