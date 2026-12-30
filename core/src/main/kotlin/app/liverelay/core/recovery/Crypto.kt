package app.liverelay.core.recovery

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Only algorithms built into Java and Android 8+. No cryptography is invented here. */
object Crypto {
    private val random = SecureRandom()
    fun random(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    /** HKDF-SHA256 (RFC 5869) for 32 bytes of output. An empty salt means 32 zero bytes, as the RFC says. */
    fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray): ByteArray = hmac(hmac(if (salt.isEmpty()) ByteArray(32) else salt, secret), info + 1)
    fun hkdf(secret: ByteArray, salt: ByteArray, info: String): ByteArray = hkdf(secret, salt, info.toByteArray())

    fun seal(key: ByteArray, iv: ByteArray, plain: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray = gcm(Cipher.ENCRYPT_MODE, key, iv, plain, aad)
    fun open(key: ByteArray, iv: ByteArray, sealed: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray = gcm(Cipher.DECRYPT_MODE, key, iv, sealed, aad)
    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray, aad: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(data) }

    fun passwordKey(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, 310_000, 256)).encoded

    fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** Refuses to produce more than [max] bytes, so a tiny hostile file cannot fill the memory. */
    fun gunzip(b: ByteArray, max: Int): ByteArray = GZIPInputStream(ByteArrayInputStream(b)).use { input ->
        val out = ByteArrayOutputStream(); val buf = ByteArray(16_384)
        while (true) { val n = input.read(buf); if (n < 0) break; require(out.size() + n <= max) { "decompressed data exceeds $max bytes" }; out.write(buf, 0, n) }
        out.toByteArray()
    }
}
