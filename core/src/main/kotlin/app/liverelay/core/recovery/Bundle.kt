package app.liverelay.core.recovery

import app.liverelay.core.model.*
import app.liverelay.core.store.LiveStore
import kotlinx.serialization.Serializable

/**
 * Recovery by file, for when the two apps cannot reach each other. Encrypted with the pairing secret, or with a
 * password for an app that is not paired. Layout: "LRB1", kind, key id or salt (16), iv (12), AES-GCM(gzip(lines)).
 */
object Bundle {
    @Serializable private data class Header(val from: String, val mode: String, val summary: Summary, val v: Int)
    private val MAGIC = "LRB1".toByteArray()
    const val MAX_FILE = 100 * 1024 * 1024
    private const val MAX_PLAIN = 400 * 1024 * 1024

    class Rejected(message: String) : Exception(message)

    fun export(store: LiveStore, roomId: String, pairId: String? = null, secret: ByteArray? = null, password: String? = null): ByteArray {
        val engine = SyncEngine(store)
        val base = Msg("SUMMARY", room = roomId, mode = store.mode.name)
        val summary = engine.answer(base)!!.summary!!
        val text = StringBuilder(LiveJson.encodeToString(Header.serializer(), Header(store.deviceId, store.mode.name, summary, Versions.RECOVERY_PROTOCOL))).append('\n')
        var at = 0L
        while (at < summary.maxSeq) {
            val r = engine.answer(base.copy(t = "PULL", after = at, upTo = summary.maxSeq))!!
            r.events!!.forEach { text.append(it.body).append('\n') }
            at = if (r.more) r.events.last().seq else summary.maxSeq
        }
        val iv = Crypto.random(12)
        val (kind, id, key) = if (secret != null) Triple(1.toByte(), Crypto.unb64(pairId!!), Crypto.hkdf(secret, ByteArray(0), "liverelay/1/file"))
        else { require((password?.length ?: 0) >= 8) { "Use a password of at least 8 characters" }; val salt = Crypto.random(16); Triple(2.toByte(), salt, Crypto.passwordKey(password!!, salt)) }
        val head = MAGIC + kind + id + iv
        return head + Crypto.seal(key, iv, Crypto.gzip(text.toString().toByteArray()), head)
    }

    fun needsPassword(file: ByteArray) = file.size > 33 && file[4] == 2.toByte()

    /** Events are checked one by one exactly like events from a live connection; nothing in the file is trusted. */
    fun import(store: LiveStore, file: ByteArray, secretFor: (String) -> ByteArray?, password: String? = null): Pair<String, SyncReport> {
        if (file.size < 49 || file.size > MAX_FILE || !file.copyOf(4).contentEquals(MAGIC)) throw Rejected("This is not a LiveRelay recovery file")
        val head = file.copyOf(33); val id = file.copyOfRange(5, 21); val iv = file.copyOfRange(21, 33)
        val paired = file[4] == 1.toByte()
        val key = if (paired) Crypto.hkdf(secretFor(Crypto.b64(id)) ?: throw Rejected("This file was made for a different pairing"), ByteArray(0), "liverelay/1/file")
        else Crypto.passwordKey(password ?: throw Rejected("This file needs a password"), id)
        val zipped = try { Crypto.open(key, iv, file.copyOfRange(33, file.size), head) } catch (_: java.security.GeneralSecurityException) {
            throw Rejected(if (paired) "The file is damaged or was changed" else "Wrong password, or the file is damaged")
        }
        val plain = try { Crypto.gunzip(zipped, minOf(MAX_PLAIN.toLong(), zipped.size * 100L + 65_536).toInt()) } catch (e: Exception) { throw Rejected("The file content is not acceptable: ${e.message}") }
        val lines = plain.toString(Charsets.UTF_8).lineSequence().filter { it.isNotEmpty() }.iterator()
        val header = try { LiveJson.decodeFromString(Header.serializer(), lines.next()) } catch (_: Exception) { throw Rejected("The file has no readable header") }
        if (header.mode != store.mode.name) throw Rejected("The file holds ${header.mode.lowercase()} data and cannot be mixed with ${store.mode.name.lowercase()} data")
        val s = header.summary
        if (!Regex("""\d{5,20}""").matches(s.roomId)) throw Rejected("The file has no valid LIVE id")
        val began = store.clock()
        val session = store.sessionId(s.roomId)
        if (store.session(session) == null) { store.openSession(s.roomId, s.handle.take(64), s.streamerId, s.title?.take(300), s.startedAt); store.setStatus(session, if (s.status == LiveStore.ENDED) LiveStore.ENDED else LiveStore.INTERRUPTED, s.endedAt) }
        val peer = if (paired) Crypto.b64(id) else "file:" + header.from.take(64)
        var merged = 0; var dup = 0; var bad = 0; var overlap = 0
        while (lines.hasNext()) {
            val page = ArrayList<String>(); while (lines.hasNext() && page.size < 1000) page += lines.next()
            val r = store.addForeign(session, page, peer, if (paired) Provenance.PEER else Provenance.IMPORT)
            merged += r.inserted.size; dup += r.duplicates; bad += r.rejected; overlap += r.insideOverlap
        }
        store.update { q ->
            q.deletePeerSpans(session, peer)
            s.spans.take(5000).filter { it.from in 1..it.to }.forEach { q.insertSpan(session, peer, "PEER", it.from, it.to, it.to, null, "") }
        }
        val gaps = store.coverage(session, store.clock()).gaps.size
        store.update { it.insertRun(session, peer, "FILE", began, store.clock(), (merged + dup + bad).toLong(), merged.toLong(), dup.toLong(), bad.toLong(), overlap.toLong(), 0, if (gaps > 0) "GAPS_REMAIN" else "COMPLETE") }
        return session to SyncReport(merged + dup + bad, merged, dup, bad, overlap, 0, gaps)
    }
}
