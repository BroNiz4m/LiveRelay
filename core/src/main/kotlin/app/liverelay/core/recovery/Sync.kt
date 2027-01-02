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

    internal val archive = Archive(store, this)
    fun answer(m: Msg): Msg? {
        if (m.t.startsWith("ARCHIVE_")) return archive.answer(m)
        if (m.t !in setOf("SUMMARY", "PULL", "BUCKET", "LIVES", "SEEN")) return null
        if (m.mode != store.mode.name) throw PeerError("MODE_MISMATCH")
        if (m.t == "LIVES") return Msg("LIVES", lives = store.sessions().filter(store::over).take(MAX_LIVES).map { Past(it.room_id, store.mark(it.id)) })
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
            "SEEN" -> { val rows = store.seenAfter(id, m.after, SEEN_PAGE + 1L); Msg("SEEN", seen = rows.take(SEEN_PAGE).map { SeenRow(it.user_id, it.first_at, it.last_at, it.handle, it.nickname, it.avatar_url, it.badges, it.level, it.stamp, it.yes_first, it.yes_last, it.no_last) }, more = rows.size > SEEN_PAGE) }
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
            store.openSession(roomId, sum.handle, sum.streamerId, sum.title, sum.startedAt, sum.spans.minOfOrNull { it.from }?.takeIf { it in 1..store.clock() })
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

    /** Who was there and when, as far as the peer knows more than we do. */
    suspend fun pullSeen(roomId: String, peerId: String, peerEpoch: String, ask: suspend (Msg) -> Msg) {
        val id = store.sessionId(roomId); val name = "$SEEN_AT$peerId:$roomId"; val (epoch, at) = store.setting(name)?.split('|')?.takeIf { it.size == 2 } ?: listOf(peerEpoch, "0"); var after = if (epoch == peerEpoch) at.toLongOrNull() ?: 0 else 0
        do { val r = ask(Msg("SEEN", room = roomId, mode = store.mode.name, after = after)); val rows = r.seen.orEmpty(); if (rows.isEmpty()) break
            store.mergeSeen(id, rows.map { app.liverelay.db.Viewer(id, it.id, it.handle, it.name, it.avatar, it.badges, it.level, it.from, it.to, 0, 0, null, null, it.yes, it.yesTo, it.no) })
            val last = rows.maxOf { it.stamp }; if (last <= after) break; after = last; store.putSetting(name, "$peerEpoch|$after")
        } while (r.more)
    }

    /**
     * LIVEs that are over and that the peer has more of than we do, so that both show the same about everybody. What
     * the user deleted here is not brought back. Returns how many were fetched.
     */
    suspend fun pullPast(peerId: String, peerEpoch: String, transport: String, skip: String?, ask: suspend (Msg) -> Msg): Int {
        val name = "$PAST$peerId"; val done = store.setting(name)?.split(',').orEmpty().mapNotNull { x -> x.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap(LinkedHashMap()); val gone = store.deletedRooms().toHashSet(); var n = 0
        for (p in ask(Msg("LIVES", mode = store.mode.name)).lives.orEmpty().take(MAX_LIVES)) { if (p.room == skip || p.room in gone || p.room.isEmpty() || !p.room.all(Char::isDigit) || p.mark.length > 60) continue
            val mark = "$peerEpoch:${p.mark}"; if (done[p.room] == mark) continue
            pull(p.room, peerId, peerEpoch, transport, ask); pullSeen(p.room, peerId, peerEpoch, ask); n++
            done[p.room] = mark; store.putSetting(name, done.entries.toList().takeLast(MAX_LIVES * 2).joinToString(",") { "${it.key}=${it.value}" })
        }
        return n
    }

    private fun seen(id: String, peerId: String) = store.read { q -> q.seenKeys(id, peerId).executeAsList().map { it.event_key to it.server_time } }

    private class MergeSum(val received: Int = 0, val merged: Int = 0, val duplicates: Int = 0, val rejected: Int = 0, val overlap: Int = 0, val events: List<CanonicalEvent> = emptyList(), val gifts: List<Pair<Long, String>> = emptyList()) {
        operator fun plus(r: app.liverelay.core.store.MergeResult) = MergeSum(received + r.inserted.size + r.duplicates + r.rejected, merged + r.inserted.size, duplicates + r.duplicates,
            rejected + r.rejected, overlap + r.insideOverlap, if (events.size > 200) events else events + r.inserted, r.inserted.mapNotNull { e -> e.streakKey?.takeIf { e.type == EventType.GIFT }?.let { e.serverTime to it } }.let { if (it.isEmpty()) gifts else gifts + it })
    }

    companion object {
        const val BUCKET_MS = 60_000L; private const val SEEN_PAGE = 500; private const val MAX_LIVES = 200; private const val SEEN_AT = "seen_at:"; private const val PAST = "past_lives:"

        /** Order-independent fingerprint of the event keys in each minute. */
        fun digests(keys: List<Pair<String, Long>>): List<Digest> = keys.groupBy { it.second - Math.floorMod(it.second, BUCKET_MS) }.map { (bucket, items) ->
            val x = ByteArray(16)
            items.forEach { (k, _) -> val h = sha256(k); for (i in x.indices) x[i] = (x[i].toInt() xor h[i].toInt()).toByte() }
            Digest(bucket, items.size, x.toHex())
        }.sortedBy { it.bucket }
    }
}
