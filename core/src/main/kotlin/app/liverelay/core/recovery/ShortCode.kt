package app.liverelay.core.recovery

import java.math.BigInteger

/**
 * The code for pairing that can be read out and typed: "K7QM-4XRD". Nothing about the device is in it. The first half only
 * says which computer is meant and may be seen by anybody. The second half is a password that never leaves the two apps,
 * not even as a checksum: see [Exchange].
 */
object ShortCode {
    /** No 0, O, 1 and I, which look alike. */
    private const val LETTERS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    const val TRIES = 5

    fun create() = Crypto.random(8).map { LETTERS[it.toInt() and 31] }.joinToString("")
    fun pretty(c: String) = c.take(4) + "-" + c.drop(4)
    /** Null when this is not such a code. Capitals, spaces and dashes make no difference. */
    fun read(text: String): String? = text.uppercase().filter { it.isLetterOrDigit() }.takeIf { c -> c.length == 8 && c.all { it in LETTERS } && text.length <= 24 }
    fun place(c: String) = c.take(4)
    fun word(c: String) = c.drop(4)
    fun mailbox(c: String) = Crypto.hkdf(place(c).toByteArray(), ByteArray(0), "liverelay/2/mailbox").joinToString("") { "%02x".format(it) }

    /**
     * SPEKE (ISO/IEC 11770-4, IEEE P1363.2) in the 2048-bit group 14 of RFC 3526: Diffie-Hellman whose generator is made
     * from the password. Whoever listens learns nothing that helps with guessing, and whoever takes part can try one
     * password for each connection. The host stops after [TRIES].
     */
    class Exchange(code: String) {
        private val x = BigInteger(1, Crypto.random(32)).setBit(255)
        private val g = ByteArray(0).let { (0 until 9).fold(it) { all, i -> all + Crypto.hkdf(word(code).toByteArray(), place(code).toByteArray(), "liverelay/2/generator/$i") } }.let { BigInteger(1, it).mod(P).modPow(TWO, P) }
        val mine: ByteArray = bytes(g.modPow(x, P))

        /** The same on both sides only when both used the same code. [client], [host] and [id] are what went over the line. */
        fun key(theirs: ByteArray, client: ByteArray, host: ByteArray, id: ByteArray): ByteArray {
            val y = BigInteger(1, theirs); if (theirs.size != SIZE || y < TWO || y > P - TWO) throw UnauthorizedPeer("bad exchange")
            return Crypto.hkdf(bytes(y.modPow(x, P)), client + host + id, "liverelay/2/pair")
        }
    }
    const val SIZE = 256
    private val TWO = BigInteger.valueOf(2)
    private fun bytes(n: BigInteger): ByteArray = n.toByteArray().let { b -> if (b.size > SIZE) b.copyOfRange(b.size - SIZE, b.size) else ByteArray(SIZE - b.size) + b }
    internal val P = BigInteger("FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A8AACAA68FFFFFFFFFFFFFFFF", 16)
}
