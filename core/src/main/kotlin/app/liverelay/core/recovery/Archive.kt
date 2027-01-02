package app.liverelay.core.recovery

import app.liverelay.core.donations.DonationMedia
import app.liverelay.core.model.EventType
import app.liverelay.core.model.Provenance
import app.liverelay.core.store.LiveStore
import app.liverelay.core.team.TeamMsg
import app.liverelay.core.team.TeamBook
import app.liverelay.core.team.sharedSeat
import app.liverelay.db.Donation
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable

@Serializable data class ArchiveDonation(
    val key: String, val at: Long, val name: String, val message: String,
    val cents: Long, val currency: String, val test: Long, val media: String
)

/** Closed recordings can travel A -> PC -> B. Never advance a live recovery cursor
 * with forwarded rows, replay commands, or put historical records on the alert flow. */
internal class Archive(private val store: LiveStore, private val engine: SyncEngine) {
    private val types = EventType.RECOVERABLE + EventType.CHAT
    private val mode = store.mode.name
    private fun stamp(id: String) = store.read { it.lastStampIn(id).executeAsOne().MAX ?: 0 }
    private fun seats(id: String) = store.read { q ->
        q.archiveSeatMark(id).executeAsOne().let { "${it.MAX}.${it.seats}" }
    }

    private fun end(id: String) = store.read { it.archiveEnd(id).executeAsOne().MAX ?: 0 }

    fun answer(m: Msg): Msg? {
        if (m.mode != mode) throw PeerError("MODE_MISMATCH")
        val room = m.room.orEmpty()
        return when (m.t) {
            "ARCHIVE_LIST" -> {
                val list = store.read { it.archiveRooms(room, 51).executeAsList() }
                Msg(m.t, more = list.size > 50, lives = list.take(50).map {
                    Past(it.room_id, "${end(it.id)}.${stamp(it.id)}.${it.status}.${it.live_ended_at}.${seats(it.id)}")
                })
            }
            "ARCHIVE_INFO" -> {
                val s = store.session(store.sessionId(room)) ?: throw PeerError("NO_SESSION")
                val spans = store.spans(s.id).filter { it.ended_at != null }
                    .distinctBy { it.started_at to it.ended_at }.take(1000).map { Span(it.started_at, it.ended_at!!) }
                Msg(m.t, after = s.first_monitored, summary = Summary(room, s.streamer_handle, s.streamer_user_id,
                    s.title, s.live_started_at, s.status, s.live_ended_at, spans, end(s.id), emptyList()))
            }
            "ARCHIVE_ROWS" -> {
                val rows = store.read { it.archiveEvents(store.sessionId(room), m.after, m.upTo, types, 101).executeAsList() }
                var size = 0
                val page = rows.take(100).takeWhile { size += it.body.length; size <= 120_000 }
                if (page.isEmpty() && rows.isNotEmpty()) throw PeerError("History row too large")
                Msg(m.t, events = page.map { Wire(it.seq, it.body) }, more = page.size < rows.size)
            }
            "ARCHIVE_SEATS" -> {
                val list = store.read { it.archiveSeats(store.sessionId(room), m.after).executeAsList() }
                Msg(m.t, more = list.size > 100, team = TeamMsg(list.take(100).map(::sharedSeat)))
            }
            "ARCHIVE_KEYS" -> {
                val keys = store.read { it.archiveDonationKeys(room, store.clock() - 120_000).executeAsList() }
                Msg(m.t, more = keys.size > 250, donationKeys = keys.take(250))
            }
            "ARCHIVE_DONATIONS" -> {
                // Leave fresh donations to the live receiver so it still announces them.
                val keys = m.donationKeys.orEmpty()
                if (keys.size !in 1..25) throw PeerError("Invalid donation request")
                val list = store.read { it.archiveDonations(keys, store.clock() - 120_000).executeAsList() }
                Msg(m.t, donations = list.map {
                    ArchiveDonation(it.key, it.at, it.name, it.message, it.cents, it.currency, it.test, it.media)
                })
            }
            else -> null
        }
    }

    suspend fun pull(peer: String, epoch: String, active: () -> String?, progress: (String) -> Unit,
                     team: TeamSide? = null, ask: suspend (Msg) -> Msg): Boolean {
        var changed = false
        var cursor = ""
        var checked = 0
        var rejected = 0
        val gone = store.deletedRooms().toHashSet()
        do {
            val page = ask(Msg("ARCHIVE_LIST", mode = mode, room = cursor))
            val rooms = page.lives.orEmpty()
            if (page.more && rooms.isEmpty()) throw PeerError("Empty history page")
            for (p in rooms) {
                if (p.room <= cursor || p.room.length > 64 || p.mark.length > 100) throw PeerError("Invalid history page")
                cursor = p.room
                if (!cursor.all(Char::isDigit) || cursor in gone || cursor == active()) continue
                checked++
                val id = store.sessionId(cursor)
                val name = "archive:$peer:$cursor"
                val marker = "$epoch:${p.mark}:${team?.locked?.invoke()}"
                if (store.setting(name) == marker && store.session(id) != null) continue
                progress("Checking LIVE $checked")
                val info = ask(Msg("ARCHIVE_INFO", mode = mode, room = cursor))
                val sum = info.summary ?: throw PeerError("Missing history summary")
                if (sum.roomId != cursor || sum.maxSeq < 0) throw PeerError("Invalid history summary")
                if (cursor == active() || cursor in store.deletedRooms()) continue
                val before = store.session(id)
                if (before == null) {
                    store.openSession(cursor, sum.handle, sum.streamerId, sum.title, sum.startedAt,
                        info.after.takeIf { it in 1..store.clock() })
                    store.setStatus(id, LiveStore.INTERRUPTED)
                    changed = true
                }
                if (sum.status == LiveStore.ENDED && before?.status != LiveStore.ENDED && cursor != active()) {
                    store.setStatus(id, LiveStore.ENDED, sum.endedAt)
                    changed = true
                }
                val saved = store.setting("$name:seq")?.split('|')
                var at = if (before != null && saved?.firstOrNull() == epoch)
                    saved.last().toLongOrNull()?.takeIf { it in 0..sum.maxSeq } ?: 0L else 0L
                while (at < sum.maxSeq) {
                    val batch = ask(Msg("ARCHIVE_ROWS", mode = mode, room = cursor, after = at, upTo = sum.maxSeq))
                    val rows = batch.events.orEmpty()
                    if (batch.more && rows.isEmpty()) throw PeerError("Empty event page")
                    for (row in rows) {
                        if (row.seq <= at || row.seq > sum.maxSeq) throw PeerError("History out of order")
                        at = row.seq
                    }
                    if (cursor == active() || store.session(id) == null) break
                    val result = store.addForeign(id, rows.map { it.body }, peer, Provenance.PEER, archive = true)
                    if (result.inserted.isNotEmpty()) changed = true
                    rejected += result.rejected // Already quarantined. Keep processing the other sessions.
                    if (!batch.more) at = sum.maxSeq
                    store.putSetting("$name:seq", "$epoch|$at")
                    yield()
                }
                if (cursor == active() || store.session(id) == null) continue
                if (team != null) {
                    val oldSeats = seats(id)
                    var offset = 0L
                    do {
                        val batch = ask(Msg("ARCHIVE_SEATS", mode = mode, room = cursor, after = offset))
                        val records = batch.team?.records ?: throw PeerError("Missing player list")
                        if (records.size > 100 || batch.more && records.isEmpty() ||
                            records.any { it.kind != TeamBook.PLAYER || it.id.substringBefore(':') != cursor })
                            throw PeerError("Invalid player page")
                        if (store.session(id) == null || cursor == active()) break
                        if (records.isNotEmpty()) team.take(peer, records)
                        offset += records.size
                    } while (batch.more)
                    if (seats(id) != oldSeats) changed = true
                }
                val oldStamp = stamp(id)
                engine.pullSeen(cursor, peer, epoch, ask)
                if (stamp(id) != oldStamp) changed = true
                store.update { q ->
                    q.deletePeerSpans(id, peer)
                    sum.spans.take(1000).filter { it.from in 1..it.to }.forEach {
                        q.insertSpan(id, peer, "PEER", it.from, it.to, it.to, null, "")
                    }
                    q.putSetting(name, marker)
                }
            }
        } while (page.more)

        cursor = ""
        progress("Checking donations")
        do {
            val page = ask(Msg("ARCHIVE_KEYS", mode = mode, room = cursor))
            val keys = page.donationKeys.orEmpty()
            if (keys.size > 250 || page.more && keys.isEmpty()) throw PeerError("Invalid donation page")
            for (key in keys) {
                if (key <= cursor || key.length > 80) throw PeerError("Donation history out of order")
                cursor = key
            }
            if (keys.isEmpty()) break
            val known = store.read { it.archiveKnownKeys(keys).executeAsList().toHashSet() }
            val missing = keys.filter { it !in known && store.setting("removed_donation:$it") == null }
            for (part in missing.chunked(25)) {
                val batch = ask(Msg("ARCHIVE_DONATIONS", mode = mode, donationKeys = part))
                val donations = batch.donations.orEmpty().map { d ->
                    if (d.key !in part || d.test !in 0L..1L || d.cents !in 1..1_000_000_000_000L ||
                        d.at <= 0 || d.currency.length !in 1..5) throw PeerError("Invalid historical donation")
                    Donation(d.key, d.at, d.name.take(80), d.message.take(500), d.cents, d.currency, d.test,
                        DonationMedia.encode(DonationMedia.decode(d.media)))
                }
                if (donations.isNotEmpty() && store.restoreDonations(donations) > 0) changed = true
            }
        } while (page.more)
        progress("History checked · $checked LIVEs" + if (rejected > 0) " · $rejected rejected" else "")
        return changed
    }
}
