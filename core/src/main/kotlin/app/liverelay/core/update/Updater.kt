package app.liverelay.core.update

import app.liverelay.core.model.LiveJson
import app.liverelay.core.model.toHex
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

@Serializable data class Asset(val url: String, val sha256: String, val size: Long)
@Serializable data class Manifest(
    val version: String, val android: Asset? = null, val desktop: Asset? = null, val severity: String = "normal", val minCompatiblePeer: String = "1.0.0",
    val notes: String = "", val publishedAt: String? = null,
) { val critical get() = severity == "critical" }

/** Written just before installing; tells the next start whether the update worked and which lease to give back. */
@Serializable data class PendingUpdate(val from: String, val to: String, val leaseId: String? = null, val at: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    /** This build does not know where to look for updates. */
    data object NotConfigured : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val at: Long) : UpdateState
    data class Available(val m: Manifest) : UpdateState
    data class Downloading(val m: Manifest, val percent: Int) : UpdateState
    data class Ready(val m: Manifest, val file: File) : UpdateState
    data class Installing(val m: Manifest) : UpdateState
    data class Failed(val reason: String, val m: Manifest? = null) : UpdateState
    /** The new version this is about, if there is one. */
    val manifest: Manifest? get() = when (this) { is Available -> m; is Downloading -> m; is Ready -> m; is Installing -> m; is Failed -> m; else -> null }
}

class UpdateException(message: String) : Exception(message)

/**
 * Finds, downloads and verifies updates. Nothing is installed unless the manifest's signature matches the key built
 * into this app and the file matches the manifest.
 */
class Updater(private val manifestUrl: String, private val publicKey: String, private val currentVersion: String, private val dir: File, private val pick: (Manifest) -> Asset?, private val allowHttp: Boolean = false) {
    private val _state = MutableStateFlow<UpdateState>(if (manifestUrl.isBlank() || publicKey.isBlank()) UpdateState.NotConfigured else UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    fun set(s: UpdateState) { _state.value = s }

    suspend fun check(): Manifest? {
        if (manifestUrl.isBlank() || publicKey.isBlank()) return null
        _state.value = UpdateState.Checking
        return guard(null) {
            val body = get(manifestUrl, 256 * 1024); val sig = get("$manifestUrl.sig", 1024)
            val m = verify(body, String(sig).trim(), publicKey)
            if (compare(m.version, currentVersion) > 0 && pick(m) != null) { _state.value = UpdateState.Available(m); m } else { _state.value = UpdateState.UpToDate(System.currentTimeMillis()); null }
        }
    }

    suspend fun download(m: Manifest): File? = guard(m) {
        val a = pick(m) ?: throw UpdateException("No file for this platform")
        if (!Regex("[0-9a-fA-F]{64}").matches(a.sha256) || a.size !in 1..1_000_000_000) throw UpdateException("The update description is invalid")
        dir.mkdirs()
        val name = "LiveRelay-${m.version.filter { it.isLetterOrDigit() || it == '.' }}." + a.url.substringAfterLast('.').filter { it.isLetterOrDigit() }.take(4)
        val out = File(dir, name); val part = File(dir, "$name.part")
        if (!(out.length() == a.size && hash(out) == a.sha256.lowercase())) {
            fetch(a, part) { _state.value = UpdateState.Downloading(m, it) }
            if (part.length() != a.size || hash(part) != a.sha256.lowercase()) { part.delete(); throw UpdateException("The downloaded file does not match its signature and was deleted") }
            out.delete(); if (!part.renameTo(out)) throw UpdateException("The file could not be saved")
        }
        _state.value = UpdateState.Ready(m, out); out
    }

    /** Last check immediately before the installer starts, in case the file was changed on disk. */
    fun stillValid(m: Manifest, f: File): Boolean = pick(m)?.let { f.length() == it.size && hash(f) == it.sha256.lowercase() } == true

    private suspend fun <T> guard(m: Manifest?, block: suspend () -> T): T? = try { withContext(Dispatchers.IO) { block() } } catch (e: CancellationException) { throw e } catch (e: Exception) {
        _state.value = UpdateState.Failed(if (e is UpdateException) e.message!! else "Could not reach the update server (${e.javaClass.simpleName})", m); null
    }

    private fun open(url: String, from: Long = 0): HttpURLConnection {
        if (!url.startsWith("https://") && !allowHttp) throw UpdateException("Updates are only downloaded over HTTPS")
        return (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "LiveRelay"); if (from > 0) setRequestProperty("Range", "bytes=$from-") }
    }

    private fun get(url: String, max: Int): ByteArray {
        val c = open(url)
        try {
            if (c.responseCode == 404) throw UpdateException("No release has been published yet")
            if (c.responseCode != 200) throw UpdateException("The update server answered ${c.responseCode}")
            return c.inputStream.use { i -> val b = ByteArray(max + 1); var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; if (n > max) throw UpdateException("The update description is too large"); b.copyOf(n) }
        } finally { c.disconnect() }
    }

    private suspend fun fetch(a: Asset, part: File, progress: (Int) -> Unit) {
        if (part.length() >= a.size) part.delete()
        val c = open(a.url, part.length())
        try {
            val resume = c.responseCode == 206
            if (c.responseCode != 200 && !resume) throw UpdateException("The download answered ${c.responseCode}")
            var done = if (resume) part.length() else 0L; var shown = -1
            java.io.FileOutputStream(part, resume).use { o -> c.inputStream.use { i ->
                val b = ByteArray(65_536)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = i.read(b); if (n < 0) break
                    o.write(b, 0, n); done += n; if (done > a.size) throw UpdateException("The download is larger than announced").also { part.delete() }
                    val p = (done * 100 / a.size).toInt(); if (p != shown) { shown = p; progress(p) }
                }
            } }
        } finally { c.disconnect() }
    }

    companion object {
        private const val PENDING = "update_pending"

        /** Signature first, content second: nothing is parsed before it is known to be ours. ECDSA P-256 with SHA-256. */
        fun verify(body: ByteArray, signature: String, publicKey: String): Manifest {
            val ok = try {
                val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)))
                Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(body); verify(Base64.getDecoder().decode(signature)) }
            } catch (_: Exception) { false }
            if (!ok) throw UpdateException("The update description is not signed by the LiveRelay developer")
            return try { LiveJson.decodeFromString(Manifest.serializer(), String(body)) } catch (_: Exception) { throw UpdateException("The update description is unreadable") }
        }

        fun compare(a: String, b: String): Int {
            fun p(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val x = p(a); val y = p(b)
            for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d }
            return 0
        }

        fun hash(f: File): String = f.inputStream().use { i -> val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(65_536); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) }; d.digest().toHex() }

        fun checkpoint(store: LiveStore, m: Manifest, leaseId: String?) = store.putSetting(PENDING, LiveJson.encodeToString(PendingUpdate.serializer(), PendingUpdate(store.appVersion, m.version, leaseId, store.clock())))

        /** On start: what became of the last update? Reported once. Second value: did it work? */
        fun afterRestart(store: LiveStore): Pair<PendingUpdate, Boolean>? {
            val p = store.setting(PENDING)?.let { runCatching { LiveJson.decodeFromString(PendingUpdate.serializer(), it) }.getOrNull() } ?: return null
            store.putSetting(PENDING, null)
            return p to (compare(store.appVersion, p.to) >= 0)
        }
    }
}
