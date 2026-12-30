package app.liverelay.core.recovery

import app.liverelay.core.model.*
import app.liverelay.core.store.LiveStore

data class SyncReport(val received: Int, val merged: Int, val duplicates: Int, val quarantined: Int, val insideOverlap: Int, val divergentMinutes: Int, val gapsLeft: Int, val events: List<CanonicalEvent> = emptyList(),
    /** Every gift that was new: when it was given, and its streak. */
    val gifts: List<Pair<Long, String>> = emptyList())

/**
 * Event-complete recovery (docs/RECOVERY_PROTOCOL.md §7). Every recoverable event the other app received itself is
 * pulled, whether or not we were connected at that moment, because two connections to one LIVE can each miss events.
 * Only events are exchanged, never totals; each side computes its own.
 */
class SyncEngine(private val store: LiveStore, private val pageEvents: Long = 1000, private val pageBytes: Int = 400_000) {

    // ------------------------------------------------------------------ answering

    fun answer(m: Msg): Msg? {
        if (m.t !in setOf("SUMMARY", "PULL", "BUCKET")) return null
        if (m.mode != store.mode.name) throw PeerError("MODE_MISMATCH")
        val id = store.sessionId(m.room ?: throw PeerError("NO_ROOM"))
        val s = store.session(id) ?: throw PeerError("NO_SESSION")
        return when (m.t) {
            "SUMMARY" -> {
                val max = store.read { it.maxLocalSeq(id).executeAsOne().MAX } ?: 0
                Msg("SUMMARY", summary = Summary(
                    s.room_id, s.streamer_handle, s.streamer_user_id, s.title, s.live_started_at, s.status, s.live_ended_at,
                    store.spans(id).filter { it.origin == "LOCAL" }.map { Span(it.started_at, it.ended_at ?: it.last_alive, it.ended_at == null) },
                    max, digests(store.read { q -> q.syncKeys(id, max, EventType.RECOVERABLE).executeAsList().map { it.event_key to it.server_time } }),
                ))
            }
            "PULL" -> page(store.read { it.syncEvents(id, m.after, m.upTo, EventType.RECOVERABLE, pageEvents + 1).executeAsList().map { r -> Wire(r.seq, r.body) } })
            else -> page(store.read { it.syncBucket(id, m.bucket, m.bucket + BUCKET_MS, m.after, m.upTo, EventType.RECOVERABLE, pageEvents + 1).executeAsList().map { r -> Wire(r.seq, r.body) } })
        }
    }

    private fun page(rows: List<Wire>): Msg {
        var bytes = 0; var n = 0
        while (n < rows.size && n < pageEvents && (n == 0 || bytes + rows[n].body.length <= pageBytes)) bytes += rows[n++].body.length
        return Msg("EVENTS", events = rows.take(n), more = n < rows.size)
    }

    // ------------------------------------------------------------------ asking

    /** Pulls everything the peer has for [roomId] that it has not sent before, then proves nothing is missing. */
    suspend fun pull(roomId: String, peerId: String, peerEpoch: String, transport: String, ask: suspend (Msg) -> Msg): SyncReport {
        val began = store.clock()
        val base = Msg("", room = roomId, mode = store.mode.name)
        val sum = ask(base.copy(t = "SUMMARY")).summary ?: throw PeerError("The other app sent no summary")
        if (sum.roomId != roomId) throw PeerError("The other app is on a different LIVE")
        val id = store.sessionId(roomId)
        if (store.session(id) == null) {
            store.openSession(roomId, sum.handle, sum.streamerId, sum.title, sum.startedAt)
            if (sum.status == LiveStore.ENDED) store.setStatus(id, LiveStore.ENDED, sum.endedAt) else store.setStatus(id, LiveStore.INTERRUPTED)
        } else if (store.session(id)!!.live_started_at == null && sum.startedAt != null) store.update { it.updateSessionInfo(null, null, sum.startedAt, id) }

        val known = store.read { it.syncState(id, peerId).executeAsOneOrNull() }
        // A recreated or restored database starts counting again, so our position in it is meaningless.
        val reset = known != null && (known.peer_epoch != peerEpoch || sum.maxSeq < known.acked_seq)
        if (reset) store.update { it.clearSeen(id, peerId) }
        var at = if (known == null || reset) 0L else known.acked_seq
        var total = MergeSum()

        while (at < sum.maxSeq) {
            val r = ask(base.copy(t = "PULL", after = at, upTo = sum.maxSeq))
            val events = r.events.orEmpty()
            if (events.isEmpty()) { at = sum.maxSeq } else {
                val seqs = events.map { it.seq }
                if (seqs.first() <= at || seqs.zipWithNext().any { (a, b) -> b <= a }) throw PeerError("Events arrived out of order")
                total += store.addForeign(id, events.map { it.body }, peerId, Provenance.PEER)
                at = if (r.more) seqs.last() else sum.maxSeq
            }
            // Saved after every page: an interrupted transfer continues here.
            store.update { it.putSyncState(id, peerId, peerEpoch, at, store.clock()) }
        }

        var divergent = 0
        val mine = digests(seen(id, peerId)).associateBy { it.bucket }
        val theirs = sum.digests.associateBy { it.bucket }
        for (b in (mine.keys + theirs.keys).filter { mine[it] != theirs[it] }.sorted()) {
            store.update { it.clearSeenBucket(id, peerId, b, b + BUCKET_MS) }
            var after = 0L; var count = 0
            do {
                val r = ask(base.copy(t = "BUCKET", bucket = b, after = after, upTo = sum.maxSeq))
                val events = r.events.orEmpty()
                total += store.addForeign(id, events.map { it.body }, peerId, Provenance.PEER)
                count += events.size
                after = events.lastOrNull()?.seq ?: break
            } while (r.more)
            val now = digests(seen(id, peerId).filter { it.second in b until b + BUCKET_MS }).singleOrNull()
            if (now != theirs[b] || count != (theirs[b]?.count ?: 0)) divergent++
        }

        store.update { q ->
            q.deletePeerSpans(id, peerId)
            sum.spans.take(5000).filter { it.from in 1..it.to }.forEach { q.insertSpan(id, peerId, "PEER", it.from, it.to, it.to, null, "") }
        }
        val gaps = store.coverage(id, store.clock()).gaps.size
        store.update { q ->
            q.insertRun(id, peerId, transport, began, store.clock(), total.received.toLong(), total.merged.toLong(), total.duplicates.toLong(), total.rejected.toLong(),
                total.overlap.toLong(), divergent.toLong(), if (divergent > 0) "DIVERGENT" else if (gaps > 0) "GAPS_REMAIN" else "COMPLETE")
        }
        return SyncReport(total.received, total.merged, total.duplicates, total.rejected, total.overlap, divergent, gaps, total.events, total.gifts)
    }

    private fun seen(id: String, peerId: String) = store.read { q -> q.seenKeys(id, peerId).executeAsList().map { it.event_key to it.server_time } }

    private class MergeSum(val received: Int = 0, val merged: Int = 0, val duplicates: Int = 0, val rejected: Int = 0, val overlap: Int = 0, val events: List<CanonicalEvent> = emptyList(), val gifts: List<Pair<Long, String>> = emptyList()) {
        operator fun plus(r: app.liverelay.core.store.MergeResult) = MergeSum(received + r.inserted.size + r.duplicates + r.rejected, merged + r.inserted.size, duplicates + r.duplicates,
            rejected + r.rejected, overlap + r.insideOverlap, if (events.size > 200) events else events + r.inserted, r.inserted.mapNotNull { e -> e.streakKey?.takeIf { e.type == EventType.GIFT }?.let { e.serverTime to it } }.let { if (it.isEmpty()) gifts else gifts + it })
    }

    companion object {
        const val BUCKET_MS = 60_000L

        /** Order-independent fingerprint of the event keys in each minute. */
        fun digests(keys: List<Pair<String, Long>>): List<Digest> = keys.groupBy { it.second - Math.floorMod(it.second, BUCKET_MS) }.map { (bucket, items) ->
            val x = ByteArray(16)
            items.forEach { (k, _) -> val h = sha256(k); for (i in x.indices) x[i] = (x[i].toInt() xor h[i].toInt()).toByte() }
            Digest(bucket, items.size, x.toHex())
        }.sortedBy { it.bucket }
    }
}
