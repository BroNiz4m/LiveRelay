package app.liverelay.core.store

import app.cash.sqldelight.db.SqlDriver
import app.liverelay.core.model.*
import app.liverelay.core.players.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.db.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class SessionStats(
    val uniqueGifters: Long, val giftCount: Long, val giftCoins: Long, val unknownValueGifts: Long, val guestGifts: Long,
    /** New followers, each counted once. Null while nobody has pressed Follow. */
    val follows: Long?, val shares: Long?, val subscriptions: Long?, val superFans: Long?,
    val likesRoomTotal: Long?, val likesInEvents: Long?, val viewers: Long?, val viewersPeak: Long?, val probableMatches: Long,
)

data class MergeResult(
    val inserted: List<CanonicalEvent>, val duplicates: Int, val rejected: Int = 0, val insideOverlap: Int = 0, val collisions: Int = 0,
)

data class IngestResult(val inserted: List<CanonicalEvent>, val duplicates: Int, val ignored: Map<String, Int>, val failed: List<String>, val collisions: Int)

/**
 * One database file (one per [Mode]). The `event` table is the source of truth; gift_tx and gifter are derived from
 * it by re-reading the events of whatever was touched, which makes merging idempotent and independent of order.
 */
class LiveStore(
    private val driver: SqlDriver, val mode: Mode, val deviceId: String, val appVersion: String,
    val clock: () -> Long = System::currentTimeMillis,
) {
    private val db = LiveDb(driver)
    val q: StoreQueries = db.storeQueries
    private val lock = ReentrantLock()
    private val _revision = MutableStateFlow(0L)

    /** Increases after every change; UIs re-query when it moves. */
    val revision: StateFlow<Long> = _revision

    /** Changes if this database is recreated, so a peer knows to start over. */
    val epoch: String = lock.withLock {
        q.getSetting("db_epoch").executeAsOneOrNull() ?: java.util.UUID.randomUUID().toString().also { q.putSetting("db_epoch", it) }
    }

    // Everybody seen in the LIVEs recorded by version 1.10 and older is read from the events once, see [fillViewers].
    init { lock.withLock { if (q.getSetting(FILL).executeAsOneOrNull() == null) q.putSetting(FILL, "0/${q.lastEventSeq().executeAsOne().MAX ?: 0}")
        // Who follows is known since version 1.12, see [fillFollows]. A paired app may have told an older version, which could not remember it.
        if (q.getSetting(FOLLOWS).executeAsOneOrNull() == null) { q.forgetAsked(); q.putSetting(FOLLOWS, "-1/${q.lastRawId().executeAsOne().MAX ?: 0}") } } }
    private var viewerStamp: Long = lock.withLock { q.lastViewerStamp().executeAsOne().MAX ?: 0 }

    private fun <T> write(block: () -> T): T = lock.withLock { db.transactionWithResult { block() } }.also { _revision.value++ }

    // ---------------------------------------------------------------- sessions

    fun sessionId(roomId: String) = "${mode.prefix}:$roomId"

    /** Opens the session of a room, or resumes it if this room was seen before. */
    fun openSession(roomId: String, handle: String, streamerId: String? = null, title: String? = null, liveStartedAt: Long? = null,
        /** When a paired app began to record a LIVE that we have never seen. */ since: Long? = null): String = write {
        val id = sessionId(roomId)
        q.insertSession(id, roomId, streamerId, handle, title, liveStartedAt, since ?: clock(), Versions.RULES.toLong())
        q.updateSessionInfo(streamerId, title, liveStartedAt, id)
        // Without a time nobody saw the end: a lookup said so, and TikTok now says otherwise.
        q.sessionById(id).executeAsOne().let { if (it.status != ENDED || it.live_ended_at == null) q.setSessionStatus(ACTIVE, null, id) }
        id
    }.also { _playersRevision.value++ }

    fun session(id: String): Session? = lock.withLock { q.sessionById(id).executeAsOneOrNull() }
    fun sessions(): List<Session> = lock.withLock { q.allSessions().executeAsList() }
    /** When we last received anything from this LIVE. */
    fun lastSeen(s: Session): Long = s.live_ended_at ?: lock.withLock { q.lastAlive(s.id).executeAsOneOrNull()?.MAX } ?: s.first_monitored
    /** TikTok said that it has ended, or nobody has seen it for hours. */
    fun over(s: Session) = s.status == ENDED || clock() - lastSeen(s) > 6 * HOUR
    fun setStatus(id: String, status: String, endedAt: Long? = null) = write { q.setSessionStatus(status, endedAt, id) }
    /** TikTok was asked: this streamer is live in [room], or nowhere. Every other LIVE of theirs is over, though nobody saw when. */
    fun settle(handle: String, room: String?) {
        val over = sessions().filter { it.status != ENDED && it.room_id != room && it.streamer_handle.equals(handle, true) }; if (over.isEmpty()) return
        write { over.forEach { q.setSessionStatus(ENDED, it.live_ended_at, it.id) } }; _playersRevision.value++
    }

    fun deleteSession(id: String) = write {
        q.deleteViewersFor(id); q.sessionById(id).executeAsOneOrNull()?.let { s -> q.putSetting(DELETED, (deletedRooms() - s.room_id + s.room_id).joinToString(",")) }
        q.deleteRawFor(id); q.deleteEventsFor(id); q.deleteTxFor(id); q.deleteGiftersFor(id)
        q.deleteSpansFor(id); q.deleteSyncFor(id); q.deleteSeenFor(id); q.deletePlayersFor(id); q.deleteSessionRow(id)
    }.also { _playersRevision.value++ }

    /** LIVEs the user has deleted here. A paired app that still has them must not bring them back. */
    fun deletedRooms(): List<String> = lock.withLock { q.getSetting(DELETED).executeAsOneOrNull() }?.split(',').orEmpty().filter { it.isNotEmpty() }

    // ---------------------------------------------------------------- donations

    private val _donationsRevision = MutableStateFlow(0L)
    val donationsRevision: StateFlow<Long> = _donationsRevision
    /** False when it is here already. */
    fun addDonation(d: Donation): Boolean = write { q.insertDonation(d); q.donationChanges().executeAsOne() > 0 }.also { if (it) _donationsRevision.value++ }
    fun donations(limit: Int = 20_000): List<Donation> = lock.withLock { q.donations(limit.toLong()).executeAsList() }
    /** A test that was no test, or the other way round. */
    fun setDonationTest(key: String, test: Boolean) { write { q.setDonationTest(if (test) 1 else 0, key) }; _donationsRevision.value++ }
    fun deleteDonation(d: Donation): Boolean = write {
        q.deleteDonationByKey(d.key, d.test)
        (q.donationChanges().executeAsOne() > 0).also { if (it) q.putSetting("removed_donation:" + d.key, "1") }
    }.also { if (it) _donationsRevision.value++ }

    // Only remove the tests included in the confirmation, even if new records arrive.
    fun clearDonationTests(keys: Set<String>): Long = write {
        keys.sumOf { key ->
            q.deleteDonationByKey(key, 1L)
            q.donationChanges().executeAsOne().also { if (it > 0) q.putSetting("removed_donation:$key", "1") }
        }
    }.also { if (it > 0) _donationsRevision.value++ }

    internal fun restoreDonations(rows: List<Donation>): Int = write {
        rows.sumOf { d ->
            if (q.getSetting("removed_donation:" + d.key).executeAsOneOrNull() != null) 0L
            else { q.insertDonation(d); q.donationChanges().executeAsOne() }
        }.toInt()
    }.also { if (it > 0) _donationsRevision.update { n -> n + 1 } }

    fun deleteDonations() { write { q.rememberDonationDeletes(); q.deleteDonations() }; _donationsRevision.value++ }
    /**
     * From when to when donations belong to this LIVE. A LIVE that TikTok did not report as ended counts until ten
     * minutes after we last saw it, or until now while it is [recording].
     */
    fun donationTime(s: Session, recording: Boolean): LongRange = (minOf(s.live_started_at ?: s.first_monitored, s.first_monitored))..(if (recording) Long.MAX_VALUE else s.live_ended_at ?: ((lock.withLock { q.lastAlive(s.id).executeAsOneOrNull()?.MAX } ?: s.first_monitored) + 600_000))

    fun deleteAllSessions() = sessions().forEach { deleteSession(it.id) }

    // ---------------------------------------------------------------- monitoring spans

    fun openSpan(sessionId: String, at: Long): Long = write {
        q.insertSpan(sessionId, deviceId, "LOCAL", at, null, at, null, appVersion)
        q.lastId().executeAsOne()
    }

    fun touchSpan(id: Long, at: Long) = lock.withLock { q.touchSpan(at, id) }
    fun closeSpan(id: Long, at: Long, reason: String) = write { q.closeSpan(at, at, reason, id) }

    /** After a crash, spans are still open. They end at the last moment we know we were alive, not now. */
    fun closeInterruptedSpans(): List<String> = write {
        q.openLocalSpans().executeAsList().onEach { q.closeSpan(it.last_alive, it.last_alive, "INTERRUPTED", it.id) }.map { it.session_id }.distinct()
    }

    fun spans(sessionId: String): List<Monitor_span> = lock.withLock { q.spansFor(sessionId).executeAsList() }

    fun coverage(sessionId: String, now: Long): Coverage = lock.withLock {
        val s = q.sessionById(sessionId).executeAsOneOrNull() ?: return Coverage(emptyList(), false)
        val (mine, theirs) = q.spansFor(sessionId).executeAsList().partition { it.origin == "LOCAL" }
        // A running span is written every few seconds; between two writes it reaches up to now.
        fun end(it: Monitor_span) = it.ended_at ?: if (it.origin == "LOCAL" && now - it.last_alive in 0..15_000) now else it.last_alive
        fun ranges(l: List<Monitor_span>) = l.map { it.started_at..maxOf(it.started_at, end(it)) }
        val running = mine.any { it.ended_at == null }
        val end = s.live_ended_at ?: if (running) now else (mine + theirs).maxOfOrNull { it.ended_at ?: it.last_alive } ?: now
        Coverage.compute(ranges(mine), ranges(theirs), s.live_started_at, end).copy(endKnown = running || s.live_ended_at != null)
    }

    // ---------------------------------------------------------------- ingest

    /** Raw messages are committed first; the events derived from them follow in a second transaction. */
    fun ingest(sessionId: String, raws: List<RawMessage>, normalizer: Normalizer): IngestResult {
        val roomId = sessionId.substringAfter(':')
        val results = raws.map { it to normalizer.normalize(it, roomId) }
        lock.withLock {
            db.transaction {
                for ((raw, r) in results) q.insertRaw(sessionId, raw.method, raw.payload, raw.receivedAt, when (r) {
                    is Normalizer.Result.Event -> 1L; is Normalizer.Result.Failed -> 2L; Normalizer.Result.Ignored -> 3L
                })
            }
        }
        val events = results.mapNotNull { (it.second as? Normalizer.Result.Event)?.event }
        val merged = addLocal(sessionId, events)
        return IngestResult(merged.inserted, merged.duplicates,
            results.filter { it.second === Normalizer.Result.Ignored }.groupingBy { it.first.method }.eachCount(),
            results.mapNotNull { (it.second as? Normalizer.Result.Failed)?.error }, merged.collisions)
    }

    /** Re-decodes stored raw messages: after a crash between the two transactions, or after a decoder fix. */
    fun reprocess(sessionId: String, normalizer: Normalizer, lastFrames: Long = Long.MAX_VALUE): Int {
        val roomId = sessionId.substringAfter(':')
        val newest = lock.withLock { q.rawForSession(sessionId, 0, Long.MAX_VALUE).executeAsList().map { it.id } }.lastOrNull() ?: return 0
        var after = if (lastFrames == Long.MAX_VALUE) 0L else maxOf(0L, newest - lastFrames)
        var added = 0
        while (true) {
            val page = lock.withLock { q.rawForSession(sessionId, after, 500).executeAsList() }
            if (page.isEmpty()) return added
            after = page.last().id
            added += addLocal(sessionId, page.mapNotNull {
                (normalizer.normalize(RawMessage(it.method, it.payload, it.received_at), roomId) as? Normalizer.Result.Event)?.event
            }).inserted.size
        }
    }

    fun addLocal(sessionId: String, events: List<CanonicalEvent>): MergeResult =
        merge(sessionId, events.map { Incoming(it, LiveJson.encodeToString(CanonicalEvent.serializer(), it), Provenance.LOCAL) }, null)

    /**
     * Merges events received from a paired app or a file. The original JSON is stored, so fields added by a newer
     * version survive. Anything invalid goes to quarantine instead of the session.
     */
    fun addForeign(sessionId: String, bodies: List<String>, peerId: String, provenance: Provenance, archive: Boolean = false): MergeResult {
        require(provenance != Provenance.LOCAL)
        val s = session(sessionId) ?: error("unknown session $sessionId")
        val bad = ArrayList<Pair<String, String>>()
        val refused = ArrayList<CanonicalEvent>()
        val good = bodies.mapNotNull { body ->
            val reason: String
            val e = try { if (body.length > 16_384) null else LiveJson.decodeFromString(CanonicalEvent.serializer(), body) } catch (_: Exception) { null }
            reason = if (e == null) "MALFORMED" else reject(e, s, allowChat = archive && e.user != null && e.gift == null) ?: return@mapNotNull Incoming(e, body, provenance)
            bad += reason to body.take(2_000)
            if (e != null) refused += e
            null
        }
        val result = merge(sessionId, good, if (archive) null else peerId)
        if (bad.isNotEmpty()) write {
            bad.forEach { (r, b) -> q.insertQuarantine(sessionId, peerId, r, b, clock()) }
            if (!archive) refused.forEach { q.markSeen(sessionId, peerId, it.key.take(200), it.serverTime) }
        }
        return result.copy(rejected = bad.size)
    }

    /** Only ordinary text and stickers for the current paired LIVE. No commands or gift accounting. */
    internal fun restoreComments(id: String, events: List<CanonicalEvent>, provenance: Provenance = Provenance.PEER): List<CanonicalEvent> {
        require(provenance != Provenance.LOCAL)
        val s = session(id) ?: return emptyList()
        val missing = lock.withLock {
            events.filter { it.type == EventType.CHAT && it.gift == null && it.user != null &&
                reject(it, s, allowChat = true) == null && app.liverelay.core.alerts.ScreenChat.eligible(it) &&
                PlayerCommands.parse(it.text).isEmpty() && q.eventIdentity(id, it.key).executeAsOneOrNull() == null }
        }
        if (missing.isEmpty()) return emptyList()
        return merge(id, missing.map {
            Incoming(it, LiveJson.encodeToString(CanonicalEvent.serializer(), it), provenance)
        }, null).inserted
    }

    private fun reject(e: CanonicalEvent, s: Session, allowChat: Boolean = false): String? {
        val g = e.gift
        val earliest = (s.live_started_at ?: (s.first_monitored - 24 * HOUR)) - 5 * 60_000
        return when {
            e.v !in Versions.EVENT_SCHEMA_MIN_READ..Versions.EVENT_SCHEMA -> "VERSION"
            e.roomId != s.room_id -> "WRONG_ROOM"
            e.type !in EventType.RECOVERABLE && !(allowChat && e.type == EventType.CHAT) -> "TYPE"
            e.key.length !in 3..80 || !(e.key.startsWith("m:") || e.key.startsWith("f:")) -> "KEY"
            e.serverTime < earliest || e.serverTime > clock() + HOUR -> "TIME"
            e.type == EventType.GIFT && (g == null || e.user == null) -> "GIFT"
            g != null && (g.repeatCount !in 1..1_000_000 || g.groupCount !in 1..100_000 || (g.coins ?: 0) !in 0..1_000_000) -> "GIFT_RANGE"
            else -> null
        }
    }

    private class Incoming(val event: CanonicalEvent, val body: String, val provenance: Provenance)

    private fun merge(sessionId: String, items: List<Incoming>, peerId: String?): MergeResult = write {
        val session = q.sessionById(sessionId).executeAsOneOrNull()
        val inserted = ArrayList<CanonicalEvent>(); val seen = HashMap<String, Seen>()
        val streaks = LinkedHashSet<String>()
        val people = HashSet<String>()
        var duplicates = 0; var collisions = 0; var overlap = 0
        val mySpans = if (peerId == null) emptyList() else q.spansFor(sessionId).executeAsList()
            .filter { it.origin == "LOCAL" }.map { it.started_at..(it.ended_at ?: it.last_alive) }
        for (item in items) {
            var e = item.event
            if (peerId != null) q.markSeen(sessionId, peerId, e.key, e.serverTime)
            var body = item.body
            val existing = q.eventIdentity(sessionId, e.key).executeAsOneOrNull()
            if (existing != null) {
                if (e.sameContent(existing.type, existing.user_id, existing.gift_id, existing.repeat_count)) { duplicates++; continue }
                // Same id, different content: keep both under a key any device would derive the same way.
                val alt = e.key + "#" + sha256("${e.type}|${e.user?.id}|${e.gift?.id}|${e.gift?.repeatCount}").toHex().take(8)
                collisions++
                if (q.eventIdentity(sessionId, alt).executeAsOneOrNull() != null) { duplicates++; continue }
                e = e.copy(key = alt)
                body = LiveJson.encodeToString(CanonicalEvent.serializer(), e)
            }
            q.insertEvent(
                sessionId, e.key, e.keyKind, e.type, e.serverTime, e.receivedAt, e.receivedBy, item.provenance.name,
                if (item.provenance != Provenance.LOCAL && e.keyKind != CanonicalEvent.MSG_ID) "PROBABLE" else "EXACT",
                e.user?.id, e.gift?.id, e.streakKey, (e.gift?.repeatCount ?: e.likes)?.toLong(),
                e.likeTotal ?: e.viewers, body, e.v.toLong(),
            )
            inserted += e; see(seen, e)
            e.streakKey?.let { streaks += it }
            if (e.type == EventType.SUPER_FAN) e.user?.let { people += it.id }
            // In the same transaction as the comment itself: each comment changes the list exactly once.
            if (e.type == EventType.CHAT && item.provenance == Provenance.LOCAL && session != null) command(session, e)
            if (peerId != null && mySpans.any { e.serverTime in it }) overlap++
        }
        putSeen(sessionId, seen)
        streaks.flatMapTo(HashSet()) { rebuildStreak(sessionId, it, session?.streamer_user_id) }.plus(people).forEach { rebuildGifter(sessionId, it) }
        MergeResult(inserted, duplicates, insideOverlap = overlap, collisions = collisions)
    }

    // ---------------------------------------------------------------- derived data

    private fun rebuildStreak(sessionId: String, key: String, streamerId: String?): List<String> {
        val rows = q.eventsForStreak(sessionId, key).executeAsList()
        val events = rows.map { LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body) }
        val sources = rows.indices.associate { events[it].key to rows[it].provenance }
        q.deleteTxForStreak(sessionId, key)
        return Streaks.segment(events).mapIndexed { i, seg ->
            val first = seg.events.first()
            val from = seg.events.mapNotNullTo(HashSet()) { sources[it.key] }
            val user = first.user?.id ?: UNKNOWN_USER
            val to = first.gift!!.toUserId
            q.insertTx(
                sessionId, if (i == 0) key else "$key#$i", key, user, first.gift.id, seg.name, seg.quantity.toLong(), seg.coins?.toLong(),
                seg.first, seg.last, if (seg.ended) "FINAL" else "OPEN",
                if (from == setOf("LOCAL")) "LOCAL" else if ("LOCAL" in from) "MIXED" else from.first(),
                if (to != null && streamerId != null && to != streamerId) 1 else 0, seg.icon,
            )
            user
        }
    }

    private fun rebuildGifter(sessionId: String, userId: String) {
        val a = q.gifterAggregate(sessionId, userId).executeAsOne()
        if (a.gift_count == null) { q.deleteGifter(sessionId, userId); return }
        val u = q.latestUserBody(sessionId, userId).executeAsOneOrNull()?.let { LiveJson.decodeFromString(CanonicalEvent.serializer(), it).user }
        // A gift sent before joining does not carry the badge yet.
        val badges = (u?.badges ?: Badges()).let { if (q.becameSuperFan(sessionId, userId).executeAsOne() > 0) it.copy(superFan = true) else it }
        q.putGifter(sessionId, userId, u?.handle, u?.nickname, u?.avatar, a.gift_count.toLong(), a.coins?.toLong() ?: 0,
            a.unknown_tx?.toLong() ?: 0, a.first_at!!, a.last_at!!, if ((a.peer_tx?.toLong() ?: 0) > 0) 1 else 0, badges.encode())
    }

    // ---------------------------------------------------------------- everybody

    /** What some events say about one person. The newest name counts, whatever the order. */
    private class Seen(val first: Long, val last: Long, val handle: String?, val nickname: String?, val avatar: String?, val badges: Badges, val taps: Long, val signs: Signs = Signs()) {
        operator fun plus(o: Seen): Seen {
            // Two that end at the same moment are decided the same way on both devices, or they would swap for ever.
            fun newest(a: String?, b: String?) = if (a == null || b == null) a ?: b else if (o.last > last) b else if (o.last < last) a else maxOf(a, b)
            return Seen(minOf(first, o.first), maxOf(last, o.last), newest(handle, o.handle), newest(nickname, o.nickname), newest(avatar, o.avatar),
                Badges(badges.superFan || o.badges.superFan, badges.subscriber || o.badges.subscriber, badges.moderator || o.badges.moderator, listOfNotNull(badges.fanLevel, o.badges.fanLevel).maxOrNull()), taps + o.taps, signs + o.signs) }
    }
    /** First and last time they pressed Follow, first and last time they were seen following, last time they were seen not following. */
    private class Signs(val follow: Long? = null, val followTo: Long? = null, val yes: Long? = null, val yesTo: Long? = null, val no: Long? = null) {
        operator fun plus(o: Signs): Signs = Signs(listOfNotNull(follow, o.follow).minOrNull(), listOfNotNull(followTo, o.followTo).maxOrNull(), listOfNotNull(yes, o.yes).minOrNull(), listOfNotNull(yesTo, o.yesTo).maxOrNull(), listOfNotNull(no, o.no).maxOrNull())
        companion object { fun of(e: CanonicalEvent): Signs { val t = e.serverTime; val yes = e.user?.follows; return if (e.type == EventType.FOLLOW) Signs(t, t) else if (yes == null) Signs() else if (yes) Signs(yes = t, yesTo = t) else Signs(no = t) } }
    }
    private fun see(into: MutableMap<String, Seen>, e: CanonicalEvent, countTaps: Boolean = true) { val u = e.user ?: return; if (u.id.isEmpty() || u.id == "0" || u.id == UNKNOWN_USER) return
        val s = Seen(e.serverTime, e.serverTime, u.handle, u.nickname, u.avatar, u.badges, if (countTaps && e.type == EventType.LIKE) (e.likes ?: 0).toLong() else 0L, Signs.of(e)); into[u.id] = into[u.id]?.plus(s) ?: s }
    private fun putSeen(sessionId: String, seen: Map<String, Seen>) { for ((id, new) in seen) { val old = q.viewer(sessionId, id).executeAsOneOrNull()
        val s = if (old == null) new else Seen(old.first_at, old.last_at, old.handle, old.nickname, old.avatar_url, Badges.decode(old.badges), old.taps, Signs(old.follow_first, old.follow_last, old.yes_first, old.yes_last, old.no_last)) + new
        val row = Viewer(sessionId, id, s.handle, s.nickname, s.avatar, s.badges.encode(), (s.badges.fanLevel ?: 0).toLong(), s.first, s.last, s.taps, old?.stamp ?: 0, s.signs.follow, s.signs.followTo, s.signs.yes, s.signs.yesTo, s.signs.no)
        if (row != old) q.putViewer(row.copy(stamp = ++viewerStamp)) } }

    /** Reads the next [page] events recorded before this version. False when everything has been read; each event counts exactly once. */
    fun fillViewers(page: Long = 1_000): Boolean {
        val (done, end) = (setting(FILL) ?: return false).split('/').map { it.toLongOrNull() ?: 0 }; if (done >= end) return false
        val rows = lock.withLock { q.eventsWithUser(done, end, page).executeAsList() }; val by = rows.groupBy({ it.session_id }) { LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body) }
            .mapValues { (_, l) -> HashMap<String, Seen>().also { m -> l.forEach { see(m, it) } } }
        // Whatever was deleted in between stays deleted.
        write { by.forEach { (id, m) -> if (q.sessionById(id).executeAsOneOrNull() != null) putSeen(id, m) }; q.putSetting(FILL, "${if (rows.size < page) end else rows.last().seq}/$end") }
        return rows.size.toLong() == page
    }

    /**
     * Reads who followed the streamer in the LIVEs recorded before version 1.12: first from the follows, then page by page from
     * TikTok's own messages, as far as they have not been deleted yet. False when everything has been read. Doing it twice changes nothing.
     */
    fun fillFollows(page: Long = 500): Boolean {
        val (done, end) = (setting(FOLLOWS) ?: return false).split('/').map { it.toLongOrNull() ?: 0 }; if (done >= end) return false; val n = Normalizer(deviceId); var last = 0L
        val events = if (done < 0) lock.withLock { q.followEvents().executeAsList() }.map { it.session_id to LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body) }
            else lock.withLock { q.rawWithFollows(done, end, page).executeAsList() }.also { last = if (it.size < page) end else it.last().id }.mapNotNull { r -> (n.normalize(RawMessage(r.method, r.payload, r.received_at), r.session_id.substringAfter(':')) as? Normalizer.Result.Event)?.let { r.session_id to it.event } }
        val by = events.groupBy({ it.first }) { it.second }.mapValues { (_, l) -> HashMap<String, Seen>().also { m -> l.forEach { see(m, it, countTaps = false) } } }
        write { by.forEach { (id, m) -> if (q.sessionById(id).executeAsOneOrNull() != null) putSeen(id, m) }; q.putSetting(FOLLOWS, "$last/$end") }
        return last < end
    }

    /** True when this app has already seen them follow in this LIVE, before [e]. */
    fun followedBefore(e: CanonicalEvent): Boolean = e.user != null && lock.withLock { q.followedBefore(sessionId(e.roomId), e.user.id, e.serverTime).executeAsOne() > 0 }

    /**
     * Everybody with a badge in the LIVEs of the streamer recorded last. The badges are those of the newest LIVE they were
     * seen in: whoever is no moderator any more is not shown as one for ever.
     */
    fun badged(): List<Person> { val (own, rows) = lock.withLock { q.streamers().executeAsList().toHashSet() to q.badged().executeAsList() }; return rows.groupBy { it.user_id }.values.map { l -> val by = l.sortedByDescending { it.last_at }
        fun <T : Any> newest(f: (Viewer) -> T?) = by.firstNotNullOfOrNull(f)
        Person(by[0].user_id, newest { it.handle }, newest { it.nickname }, newest { it.avatar_url }, Badges.decode(by[0].badges), by.size, by.sumOf { it.taps }, 0, 0, by.minOf { it.first_at }, by[0].last_at) }.filter { it.badges != Badges() && it.userId !in own } }

    fun topTappers(sessionId: String, n: Long = 10): List<Viewer> = lock.withLock { q.topTappers(sessionId, n).executeAsList() }
    /** One of them, unless it is the streamer. */
    fun tapper(sessionId: String, userId: String): Viewer? = lock.withLock { q.tapper(sessionId, userId).executeAsOneOrNull() }
    fun countTappers(sessionId: String): Int = lock.withLock { q.countTappers(sessionId).executeAsOne().toInt() }
    /** The highest fan level of everybody in this streamer's fan club, as known before the LIVE [except]. */
    fun levels(streamer: String, except: String): Map<String, Int> = lock.withLock { q.levels(streamer, except).executeAsList() }.associate { it.user_id to (it.level ?: 0).toInt() }

    /** Everybody, over all recorded LIVEs or in one of them. The streamers themselves are not their own viewers. */
    fun people(sessionId: String? = null): List<Person> = lock.withLock { val own = q.streamers().executeAsList().toHashSet()
        if (sessionId != null) { val gifts = q.gifters(sessionId).executeAsList().associateBy { it.user_id }
            q.viewersIn(sessionId).executeAsList().filter { it.user_id !in own }.map { v -> val g = gifts[v.user_id]; Person(v.user_id, v.handle, v.nickname, v.avatar_url, badges(g?.badges, v.badges), 1, v.taps, g?.gift_count ?: 0, g?.total_coins ?: 0, v.first_at, v.last_at) }
        } else { val names = q.newestNames().executeAsList().associateBy { it.user_id }; val gifts = q.allGifts().executeAsList().associateBy { it.user_id }
            q.everybody().executeAsList().filter { it.user_id !in own }.map { v -> val n = names[v.user_id]; val g = gifts[v.user_id]
                Person(v.user_id, n?.handle, n?.nickname, n?.avatar_url, Badges((v.super_fan ?: 0) > 0, (v.subscriber ?: 0) > 0, (v.moderator ?: 0) > 0, v.level?.toInt()?.takeIf { it > 0 }), v.lives.toInt(), v.taps?.toLong() ?: 0, g?.gifts?.toLong() ?: 0, g?.coins?.toLong() ?: 0, v.first_at ?: 0, v.last_at ?: 0) } } }
    private fun badges(a: String?, b: String?): Badges { val x = Badges.decode(a); val y = Badges.decode(b); return Badges(x.superFan || y.superFan, x.subscriber || y.subscriber, x.moderator || y.moderator, listOfNotNull(x.fanLevel, y.fanLevel).maxOrNull()) }

    /** Everything known about one person. Null when nobody has ever seen them. */
    fun userCalled(handle: String): String? = lock.withLock { q.userCalled(handle.lowercase()).executeAsOneOrNull() }
    fun person(userId: String): PersonCard? = lock.withLock {
        val seen = q.visits(userId).executeAsList(); val gave = q.gifterRows(userId).executeAsList().associateBy { it.session_id }; if (seen.isEmpty()) return null
        val visits = seen.mapNotNull { v -> q.sessionById(v.session_id).executeAsOneOrNull()?.let { s -> val g = gave[v.session_id]; Visit(s, v.first_at, v.last_at, v.taps, g?.gift_count ?: 0, g?.total_coins ?: 0) } }
        fun <T : Any> newest(f: (Viewer) -> T?) = seen.firstNotNullOfOrNull(f)
        val who = Person(userId, newest { it.handle }, newest { it.nickname }, newest { it.avatar_url }, seen.map { Badges.decode(it.badges) }.plus(gave.values.map { it.badgeSet }).let { b -> Badges(b.any { it.superFan }, b.any { it.subscriber }, b.any { it.moderator }, b.mapNotNull { it.fanLevel }.maxOrNull()) },
            visits.size, visits.sumOf { it.taps }, visits.sumOf { it.gifts }, visits.sumOf { it.coins }, seen.minOf { it.first_at }, seen.maxOf { it.last_at })
        PersonCard(who, q.giftsFrom(userId).executeAsList().map { app.liverelay.core.alerts.GiftLine(it.gift_id, it.gift_name ?: "Gift ${it.gift_id}", it.gift_icon, it.quantity?.toLong() ?: 0, it.unit_coins?.toInt()) }.sortedWith(compareByDescending<app.liverelay.core.alerts.GiftLine> { it.count }.thenByDescending { it.coins ?: 0 }), visits)
    }

    /** What a paired app is told about everybody in one LIVE: joins and comments are not exchanged as events. */
    fun seenAfter(sessionId: String, stamp: Long, limit: Long = 500): List<Viewer> = lock.withLock { q.viewersAfter(sessionId, stamp, limit).executeAsList() }
    /** Rises with everything a paired app could still fetch from this LIVE. */
    fun mark(sessionId: String): String = lock.withLock { "${q.recoverableCount(sessionId, EventType.RECOVERABLE).executeAsOne()}.${q.lastStampIn(sessionId).executeAsOne().MAX ?: 0}" }
    /** Takes over who was there and when. Taps are left out: each side adds them up from the likes themselves. */
    fun mergeSeen(sessionId: String, rows: List<Viewer>) { val s = session(sessionId) ?: return; val earliest = (s.live_started_at ?: (s.first_monitored - 24 * HOUR)) - 5 * 60_000
        val time = { t: Long -> t in earliest..(clock() + HOUR) }
        val good = rows.filter { it.user_id.length in 1..40 && it.user_id.all(Char::isDigit) && it.user_id != "0" && it.first_at in earliest..it.last_at && it.last_at <= clock() + HOUR && it.level in 0..1_000 }
        if (good.isNotEmpty()) write { putSeen(sessionId, good.associate { it.user_id to Seen(it.first_at, it.last_at, it.handle?.take(80), it.nickname?.take(80), it.avatar_url?.takeIf { a -> a.startsWith("https://") && a.length < 1_000 }, Badges.decode(it.badges?.take(80)).copy(fanLevel = it.level.toInt().takeIf { l -> l > 0 }), 0,
            Signs(yes = it.yes_first?.takeIf(time), yesTo = it.yes_last?.takeIf(time), no = it.no_last?.takeIf(time))) }) } }

    /** Throws away everything derived and computes it again from the events. */
    fun rebuild(sessionId: String) = write {
        q.deleteTxFor(sessionId); q.deleteGiftersFor(sessionId)
        val streamer = q.sessionById(sessionId).executeAsOneOrNull()?.streamer_user_id
        q.streakKeys(sessionId).executeAsList()
            .flatMapTo(HashSet()) { rebuildStreak(sessionId, it, streamer) }.forEach { rebuildGifter(sessionId, it) }
    }

    /** Marks streaks whose end message never came. The quantity already counts; only the state changes. */
    fun timeoutStreaks(sessionId: String, serverNow: Long, idleMs: Long = 60_000) = lock.withLock { q.timeoutStreaks(sessionId, serverNow - idleMs) }

    // ---------------------------------------------------------------- players

    private val _playersRevision = MutableStateFlow(0L)
    /** Increases when a player list may have changed; much rarer than [revision]. */
    val playersRevision: StateFlow<Long> = _playersRevision
    private val _ignoredCommands = MutableStateFlow<List<IgnoredCommand>>(emptyList())
    /** Newest first, one for each person. */
    val ignoredCommands: StateFlow<List<IgnoredCommand>> = _ignoredCommands

    fun forgetIgnored(userId: String) = _ignoredCommands.update { l -> l.filter { it.user.id != userId } }

    /** Moderators by TikTok's own mark, the LIVE's own account, exclusively. Never by a display name, which anyone can choose. */
    private fun mayCommand(u: EventUser, s: Session): Boolean {
        val handle = u.handle?.lowercase()
        return u.moderator || u.id == s.streamer_user_id || handle != null && handle == s.streamer_handle.lowercase()
    }

    /** [again]: an old comment read once more, which must not bring back old complaints. */
    private fun command(s: Session, e: CanonicalEvent, again: Boolean = false) {
        // Whatever somebody writes in the chat, recording must go on.
        val commands = runCatching { PlayerCommands.parse(e.text) }.getOrDefault(emptyList()); val u = e.user
        if (commands.isEmpty() || u == null) return
        fun ignored(why: IgnoredCommand.Why?) = _ignoredCommands.update { l -> l.filter { it.user.id != u.id }.let { rest -> if (why == null || again) rest else (listOf(IgnoredCommand(s.id, u, e.text.orEmpty().take(200), e.serverTime, why)) + rest).take(50) } }
        if (!mayCommand(u, s)) return ignored(IgnoredCommand.Why.NOT_ALLOWED)
        var problem: IgnoredCommand.Why? = null
        for ((i, c) in commands.withIndex()) when (c) {
            // The place follows from TikTok's time, so that a paired app that read the same comment comes to the same order.
            is PlayerCommand.Add -> { val old = q.playerById(s.id, c.gameId).executeAsOneOrNull(); if (old == null || e.serverTime > old.command_at) choose(s.id, c, old, u.nickname?.takeIf { it.isNotBlank() } ?: u.handle, e.serverTime, e.serverTime, e.key, e.serverTime * PLACES + i) }
            is PlayerCommand.Remove -> {
                val p = c.gameId?.let { q.playerById(s.id, it).executeAsOneOrNull() }?.takeIf { it.state != PlayerState.REMOVED } ?: q.players(s.id).executeAsList().filter { it.state == PlayerState.WAITING && it.name.equals(c.name, ignoreCase = true) }.singleOrNull()
                if (p == null) problem = IgnoredCommand.Why.NOT_ON_LIST else if (e.serverTime > p.command_at) q.putPlayer(s.id, p.game_id, p.name, p.server, PlayerState.REMOVED, p.pos, p.added_by, p.added_at, null, e.serverTime, null, maxOf(e.serverTime, p.stamp + 1))
            }
            PlayerCommand.Unclear -> problem = IgnoredCommand.Why.NO_ID
        }
        ignored(problem); _playersRevision.value++
    }

    /** Somebody who waits already keeps the place and only gets a better name; somebody who played goes to the end again. */
    private fun choose(sessionId: String, c: PlayerCommand.Add, old: Player?, by: String?, at: Long, commandAt: Long, comment: String?, pos: Long) {
        val name = c.name.ifEmpty { old?.name.orEmpty() }; val server = c.server ?: old?.server; val stamp = maxOf(at, (old?.stamp ?: 0) + 1)
        if (old?.state == PlayerState.WAITING) q.putPlayer(sessionId, old.game_id, name, server, old.state, old.pos, old.added_by, old.added_at, null, maxOf(commandAt, old.command_at), old.comment_key, stamp)
        else q.putPlayer(sessionId, old?.game_id ?: c.gameId, name, server, PlayerState.WAITING, pos, by, at, null, maxOf(commandAt, old?.command_at ?: 0), comment, stamp)
    }
    /** TikTok's clock minus ours. What is done by hand is placed among comments, which carry TikTok's time. */
    @Volatile var serverOffset: () -> Long = { 0 }
    private fun serverNow() = clock() + serverOffset()

    /** Written by a TikTok moderator. The streamer's own comments do not count. */
    fun byModerator(e: CanonicalEvent) = e.user?.let { it.moderator } == true
    /** May the writer of this comment use the commands? */
    fun mayCommand(e: CanonicalEvent): Boolean = lock.withLock { q.sessionById(sessionId(e.roomId)).executeAsOneOrNull() }?.let { s -> e.user?.let { mayCommand(it, s) } } == true
    /** What people wrote in this LIVE until [until], newest first. Read in parts, so that new comments never wait for a long look back. */
    fun comments(roomId: String, limit: Long, until: Long = Long.MAX_VALUE, skip: Long = 0): List<CanonicalEvent> = buildList {
        while (size < limit) {
            val want = minOf(2_000L, limit - size); val page = lock.withLock { q.commentBodies(sessionId(roomId), until, want, skip + size).executeAsList() }
            page.mapTo(this) { LiveJson.decodeFromString(CanonicalEvent.serializer(), it) }; if (page.size < want) break
        }
    }
    internal fun chatHead() = lock.withLock { q.lastEventSeq().executeAsOne().MAX ?: 0L }

    internal fun fullChatBefore(sessionId: String, seq: Long, limit: Long): List<Pair<Long, CanonicalEvent>> {
        val floor = (seq - 4096).coerceAtLeast(1)
        val rows = lock.withLock {
            val recent = q.fullChatBefore(seq, floor, sessionId, limit) { n, body -> n to body }.executeAsList()
            if (floor == 1L || recent.size.toLong() == limit) recent else
                recent + q.earlierChat(sessionId, floor, limit - recent.size) { n, body -> n to body }.executeAsList()
        }
        return rows.map { (n, body) -> n to LiveJson.decodeFromString(CanonicalEvent.serializer(), body) }
    }

    /** Comments stored after [seq], oldest first, for whoever follows the chat. */
    fun fullChatAfter(sessionId: String, seq: Long, limit: Long = 256): List<Pair<Long, CanonicalEvent>> =
        lock.withLock { q.fullChatAfter(seq, sessionId, limit).executeAsList() }
            .map { it.seq to LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body) }

    fun chatAfter(sessionId: String, seq: Long, limit: Long = 2_000): List<Pair<Long, CanonicalEvent>> = lock.withLock { q.chatAfter(seq, sessionId, limit).executeAsList() }.map { it.seq to LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body) }
    fun event(roomId: String, key: String): CanonicalEvent? = lock.withLock { q.eventByKey(sessionId(roomId), key).executeAsOneOrNull() }?.let { LiveJson.decodeFromString(CanonicalEvent.serializer(), it) }

    fun players(sessionId: String): List<Player> = lock.withLock { q.players(sessionId).executeAsList() }
    /** Adds players by hand. Returns how many are new on the list. */
    fun addPlayers(sessionId: String, new: List<PlayerCommand.Add>): Int = write { val now = serverNow()
        new.count { c -> val old = q.playerById(sessionId, c.gameId).executeAsOneOrNull(); choose(sessionId, c, old, null, now, 0, null, maxOf(now * PLACES, (q.lastPlayerPos(sessionId).executeAsOne().MAX ?: 0) + 1)); old?.state != PlayerState.WAITING }
    }.also { _playersRevision.value++ }
    fun setPlayer(sessionId: String, gameId: String, state: String) { write { val now = serverNow(); val old = q.playerById(sessionId, gameId).executeAsOneOrNull(); if (old != null && old.state != state) q.setPlayerState(state, if (state == PlayerState.DONE) now else null, maxOf(now, old.stamp + 1), sessionId, gameId) }; _playersRevision.value++ }

    /** Everybody whose row changed in the last two days, for the paired apps. Older lists do not matter to anyone. */
    fun recentPlayers(): List<Player> = lock.withLock { q.playersSince(clock() - 48 * HOUR).executeAsList() }
    /**
     * Rows of a paired app. The later change counts; two at the same moment are decided the same way on both sides. The time
     * of the last command only ever rises, so a comment that one of the two reads later adds nobody a second time.
     * Without [byHand] only what came from the chat counts, and anything else is answered with our own row, made newer.
     */
    fun mergePlayers(theirs: List<Player>, byHand: Boolean = true) { if (theirs.isEmpty()) return
        write { for (p in theirs) { val old = q.playerById(p.session_id, p.game_id).executeAsOneOrNull()
            fun put(x: Player) = q.putPlayer(x.session_id, x.game_id, x.name, x.server, x.state, x.pos, x.added_by, x.added_at, x.done_at, maxOf(p.command_at, old?.command_at ?: 0), x.comment_key, x.stamp)
            when {
                old != null && (p.stamp < old.stamp || p.stamp == old.stamp && order(p) <= order(old)) -> if (p.command_at > old.command_at) put(old)
                !byHand && p.stamp != p.command_at -> if (old != null) put(old.copy(stamp = p.stamp + 1))
                else -> put(if (old == null) p else p.copy(game_id = old.game_id))
            } } }
        _playersRevision.value++
    }
    private fun order(p: Player) = listOf(p.state, p.pos.toString().padStart(20, '0'), p.name, p.server.orEmpty(), p.added_by.orEmpty(), "${p.added_at}", "${p.done_at}", p.comment_key.orEmpty()).joinToString("|")
    fun forgetLostPlayers() = write { q.deleteLostPlayers(clock() - 48 * HOUR) }

    /** People still waiting from a LIVE of the same account that stopped not long ago: TikTok gives a restarted LIVE a new number. */
    fun earlierWaiting(sessionId: String): List<Player> = lock.withLock {
        val s = q.sessionById(sessionId).executeAsOneOrNull() ?: return emptyList()
        q.earlierWaiting(s.streamer_handle, s.id, s.first_monitored - 24 * HOUR, s.first_monitored).executeAsList()
    }
    /** The same while no LIVE is running: who still waits from the last one. */
    fun lastWaiting(): List<Player> = sessions().firstOrNull()?.takeIf { clock() - lastSeen(it) < 24 * HOUR }?.let { s -> players(s.id).filter { it.state == PlayerState.WAITING } }.orEmpty()
    fun bringPlayers(sessionId: String): Int = addPlayers(sessionId, earlierWaiting(sessionId).map { PlayerCommand.Add(it.name, it.game_id, it.server) })

    fun replayCommands(sessionId: String) {
        write {
            val s = q.sessionById(sessionId).executeAsOneOrNull() ?: return@write
            q.commandComments(sessionId).executeAsList().map { LiveJson.decodeFromString(CanonicalEvent.serializer(), it) }.forEach { e -> if (e.user?.let { mayCommand(it, s) } == true) command(s, e, again = true) }
        }
        _playersRevision.value++
    }

    // ---------------------------------------------------------------- queries

    fun stats(sessionId: String): SessionStats = lock.withLock {
        val t = q.gifterTotals(sessionId).executeAsOne()
        val n = q.countByType(sessionId).executeAsList().associate { it.type to it.n }
        SessionStats(
            t.gifters, t.gifts?.toLong() ?: 0, t.coins?.toLong() ?: 0, t.unknown_tx?.toLong() ?: 0,
            q.guestGiftCount(sessionId).executeAsOne().SUM?.toLong() ?: 0,
            n[EventType.FOLLOW]?.let { q.newFollowers(sessionId).executeAsOne() }, n[EventType.SHARE], n[EventType.SUBSCRIBE], n[EventType.SUPER_FAN],
            q.maxCounter(sessionId, EventType.LIKE).executeAsOne().MAX, q.sumLocalLikes(sessionId).executeAsOne().SUM?.toLong(),
            q.latestCounter(sessionId, EventType.VIEWERS).executeAsOneOrNull(), q.maxCounter(sessionId, EventType.VIEWERS).executeAsOne().MAX,
            q.probableCount(sessionId).executeAsOne(),
        )
    }

    fun gifters(sessionId: String): List<Gifter> = lock.withLock { q.gifters(sessionId).executeAsList() }
    fun top(sessionId: String, n: Long = 10): List<Gifter> = lock.withLock { q.topGifters(sessionId, n).executeAsList() }
    fun transactions(sessionId: String, userId: String): List<Gift_tx> = lock.withLock { q.txForUser(sessionId, userId).executeAsList() }
    fun allTransactions(sessionId: String): List<Gift_tx> = lock.withLock { q.allTx(sessionId).executeAsList() }
    fun giftTypes(sessionId: String) = lock.withLock { q.giftTypeTotals(sessionId).executeAsList() }
    fun viewerSeries(sessionId: String): List<Pair<Long, Long>> = lock.withLock { q.viewerSeries(sessionId).executeAsList().map { it.server_time to it.counter } }
    fun giftTimes(sessionId: String): List<Pair<Long, Long>> = lock.withLock { q.giftTimes(sessionId).executeAsList().map { it.first_time to it.quantity } }

    class Activity(val seq: Long, val event: CanonicalEvent, val provenance: String)
    fun activity(sessionId: String, limit: Long = 100, types: List<String> = EventType.ACTIVITY): List<Activity> = lock.withLock {
        q.recentEvents(sessionId, types, limit).executeAsList().map { Activity(it.seq, LiveJson.decodeFromString(CanonicalEvent.serializer(), it.body), it.provenance) }
    }

    // ---------------------------------------------------------------- settings and maintenance

    fun setting(name: String): String? = lock.withLock { q.getSetting(name).executeAsOneOrNull() }
    fun putSetting(name: String, value: String?) = write { if (value == null) q.deleteSetting(name) else q.putSetting(name, value) }
    fun recentUsers(): List<String> = lock.withLock { q.recentUsers().executeAsList() }
    fun addRecentUser(handle: String) = write { q.putRecent(handle, clock()) }
    fun removeRecentUser(handle: String) = write { q.deleteRecent(handle) }
    fun pruneRaw(olderThanDays: Int = 7) = write { q.pruneRaw(clock() - olderThanDays * 24 * HOUR) }

    fun <T> read(block: (StoreQueries) -> T): T = lock.withLock { block(q) }
    fun <T> update(block: (StoreQueries) -> T): T = write { block(q) }

    /** Runs SQLite's own consistency check. */
    fun integrityCheck(): String = lock.withLock {
        driver.executeQuery(null, "PRAGMA integrity_check", { c -> c.next(); app.cash.sqldelight.db.QueryResult.Value(c.getString(0) ?: "no result") }, 0).value
    }

    /** SQLite query plan, for tests that check an index is really used. */
    fun explain(sql: String): String = lock.withLock {
        driver.executeQuery(null, "EXPLAIN QUERY PLAN $sql", { c -> val out = StringBuilder(); while (c.next().value) out.append(c.getString(3)).append("; "); app.cash.sqldelight.db.QueryResult.Value(out.toString()) }, 0).value
    }

    fun close() = lock.withLock { driver.close() }

    companion object {
        const val ACTIVE = "ACTIVE"; const val SUSPENDED = "SUSPENDED"; const val ENDED = "ENDED"; const val INTERRUPTED = "INTERRUPTED"
        const val UNKNOWN_USER = "?"; private const val FILL = "viewers_filled"; private const val FOLLOWS = "follows_filled"; private const val DELETED = "deleted_lives"
        const val HOUR = 3_600_000L
        /** Several people in one comment, or added in one go, keep their order. */
        private const val PLACES = 1_000L
    }
}
