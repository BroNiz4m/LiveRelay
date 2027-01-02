package app.liverelay.core.team

import app.liverelay.core.donations.*
import app.liverelay.core.alerts.LikeGoal
import app.liverelay.core.alerts.Announcement
import app.liverelay.core.alerts.AnnouncementDrag
import app.liverelay.core.model.LiveJson
import app.liverelay.core.players.PlayerState
import app.liverelay.core.players.Vip
import app.liverelay.core.players.Vips
import app.liverelay.core.store.LiveStore
import app.liverelay.db.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** One thing that paired apps keep in common. Without a [body] it was deleted. The later [stamp] counts. */
@Serializable data class Shared(val kind: String, val id: String, val stamp: Long, val body: String? = null) { val key get() = "$kind:$id" }
/** [locked]: the streamer does not let others change the lists. */
@Serializable data class TeamMsg(val records: List<Shared> = emptyList(), val locked: Boolean = false)

/** Somebody important, added by username: the streamer sees when they join. */
@Serializable data class Guest(val handle: String, val addedAt: Long = 0)
/** When a guest last came to a LIVE, and what TikTok says about them. */
@Serializable data class Came(val at: Long, val name: String? = null, val avatar: String? = null, val userId: String? = null)
/** A number of likes to reach. [from]: the likes there were when it was typed, for a goal of one LIVE. */
@Serializable data class GoalRecord(val likes: Long = 0, val from: Long = 0)
/** A switch that both apps have. */
@Serializable data class SwitchRecord(val on: Boolean = false)
/** A player as the paired app has them. */
@Serializable private data class Seat(val game: String, val name: String, val server: String? = null, val state: String, val pos: Long, val by: String? = null, val at: Long, val done: Long? = null, val command: Long = 0, val comment: String? = null)

internal fun sharedSeat(p: Player) = Shared(TeamBook.PLAYER,
    "${p.session_id.substringAfter(':')}:${p.game_id.lowercase()}", p.stamp,
    LiveJson.encodeToString(Seat.serializer(), Seat(p.game_id, p.name, p.server, p.state, p.pos, p.added_by,
        p.added_at, p.done_at, p.command_at, p.comment_key)))

/**
 * What the streamer and the moderator share: VIPs, special guests, the like goal, players and the switch for comments on the screen. Both may change everything at any time,
 * also while the other one is away. Each thing carries the time of its last change, and the later change counts on both
 * sides, so it does not matter in which order or how often the two hear of it. Players live in their own table.
 */
class TeamBook(private val store: LiveStore, private val scope: CoroutineScope) {
    private val all = LinkedHashMap<String, Shared>()
    private val _vips = MutableStateFlow<List<Vip>>(emptyList()); private val _guests = MutableStateFlow<List<Guest>>(emptyList()); private val _came = MutableStateFlow<Map<String, Came>>(emptyMap())
    private val _revision = MutableStateFlow(0L); private val _chat = MutableStateFlow(false)
    /** Whether the comments stand on the streamer's screen. Both may switch it, and the later one counts. */
    private val _screen = MutableStateFlow<ScreenTarget?>(null)
    val screen: StateFlow<ScreenTarget?> = _screen
    private val screenKey = "$SWITCH:screen"

    // Only an explicit choice can replace a target or resolve a removed target.
    @Synchronized fun select(value: ScreenTarget) {
        require(value.valid())
        change(screenKey to encode(ScreenTarget.serializer(), value))
    }
    @Synchronized fun releaseTarget(device: String?) {
        if (device != null && screen.value?.id == device) change(screenKey to null)
    }

    // A device leaving its last link must not broadcast a deletion to its next team.
    fun leaveTeam() = synchronized(writing) {
        synchronized(this) {
            if (all.remove(screenKey) != null) {
                store.update { it.putShared(SWITCH, "screen", null, 0L) }
                publish()
            }
        }
    }

    private val _announcement = MutableStateFlow(Announcement())
    val announcement: StateFlow<Announcement> = _announcement
    fun announce(value: Announcement) {
        require(value.valid())
        if (value != _announcement.value) change("$SWITCH:$NOTICE" to encode(Announcement.serializer(), value))
    }
    // A paired edit may have changed the message while the finger was moving.
    @Synchronized fun moveAnnouncement(drag: AnnouncementDrag) = announce(drag.released(_announcement.value))
    val chat: StateFlow<Boolean> = _chat
    /** Newest first, with those that have run out. */
    val vips: StateFlow<List<Vip>> = _vips
    val guests: StateFlow<List<Guest>> = _guests
    /** By username. */
    val came: StateFlow<Map<String, Came>> = _came
    private val _goals = MutableStateFlow<Map<String, GoalRecord>>(emptyMap())
    /** The like goal of [room]: 10,000 until somebody types another number. */
    fun goal(room: String?): LikeGoal = _goals.value.let { m -> val own = room?.let { m[it] }?.takeIf { it.likes > 0 }; LikeGoal((m[FIRST] ?: GoalRecord(LikeGoal.DEFAULT)).likes, own?.likes, own?.from ?: 0) }
    val goals: StateFlow<Map<String, GoalRecord>> = _goals
    /** Increases when there is something new to tell. */
    val revision: StateFlow<Long> = _revision
    private val _donationBook = MutableStateFlow(DonationBook())
    val donationBook: StateFlow<DonationBook> = _donationBook

    init {
        store.read { it.allShared().executeAsList() }.forEach { r -> Shared(r.kind, r.id, r.stamp, r.body).let { if (it.stamp > 0 && !legacyAuto(it)) all[it.key] = it } }
        if (store.setting(BEGUN) == null) {
            // VIPs were kept in one setting until 1.9. It stays where it is.
            val old = store.setting(OLD_VIPS)?.let { raw -> runCatching { LiveJson.decodeFromString(ListSerializer(Vip.serializer()), raw) }.getOrElse { store.putSetting("$OLD_VIPS.unreadable", raw); null } }?.let(Vips::numbered).orEmpty()
            // The list was in its own order, which from now on follows from the time.
            old.forEachIndexed { i, v -> val at = if (v.addedAt > 0) v.addedAt else store.clock(); Shared(VIP, v.id, at, encode(Vip.serializer(), v.copy(addedAt = if (v.addedAt > 0) at else at - i))).let { all[it.key] = it } }
            store.update { q -> all.values.forEach { q.putShared(it.kind, it.id, it.body, it.stamp) } }; store.putSetting(BEGUN, "1")
        }
        publish()
    }

    private fun <T> encode(s: kotlinx.serialization.KSerializer<T>, v: T) = LiveJson.encodeToString(s, v)
    private fun <T> decode(s: kotlinx.serialization.KSerializer<T>, body: String?): T? = body?.let { runCatching { LiveJson.decodeFromString(s, it) }.getOrNull() }
    private fun <T : Any> read(kind: String, s: kotlinx.serialization.KSerializer<T>): List<T> = all.values.filter { it.kind == kind }.mapNotNull { decode(s, it.body) }
    // Older builds used stamp 1 for a guess, never for an explicit choice.
    private fun legacyAuto(row: Shared) = row.key == screenKey && row.stamp == 1L

    @Synchronized fun saveRate(rate: RinggitRate) {
        if (rate.valid() && rate.id !in donationBook.value.rates)
            change("$RATE:${rate.id}" to encode(RinggitRate.serializer(), rate))
    }
    fun linkDonation(key: String, userId: String?) {
        require(key.length in 1..80 && (userId == null || userId.length in 1..80))
        change("$LINK:$key" to userId)
    }

    private fun financialKey(key: String) = key.startsWith("$RATE:") || key.startsWith("$LINK:")

    private fun publish(updateDonations: Boolean = true) {
        if (updateDonations) _donationBook.value = DonationBook(
            read(RATE, RinggitRate.serializer()).filter { it.valid() }.associateBy { it.id },
            all.values.filter { it.kind == LINK && it.body != null }.associate { it.id to it.body!! })
        _vips.value = read(VIP, Vip.serializer()).sortedWith(compareByDescending<Vip> { it.addedAt }.thenBy { it.id })
        _guests.value = read(GUEST, Guest.serializer()).sortedWith(compareByDescending<Guest> { it.addedAt }.thenBy { it.handle })
        _came.value = all.values.filter { it.kind == CAME }.mapNotNull { r -> decode(Came.serializer(), r.body)?.let { r.id to it } }.toMap()
        _goals.value = all.values.filter { it.kind == GOAL }.mapNotNull { r -> decode(GoalRecord.serializer(), r.body)?.let { r.id to it } }.toMap()
        _announcement.value = decode(Announcement.serializer(), all["$SWITCH:$NOTICE"]?.body)?.takeIf { it.valid() } ?: Announcement()
        _screen.value = decode(ScreenTarget.serializer(), all["$SWITCH:screen"]?.body)?.takeIf { it.valid() }
        _chat.value = decode(SwitchRecord.serializer(), all["$SWITCH:$CHAT"]?.body)?.on == true
        _revision.value++
    }

    /** In memory at once, in the database a moment later. Whichever write comes last stores the newest state. */
    private fun change(vararg to: Pair<String, String?>, at: Long = 0) { synchronized(this) {
        for ((key, body) in to) { val old = all[key]; if (old?.body == body) continue; val now = if (at > 0) at else store.clock(); all[key] = Shared(key.substringBefore(':'), key.substringAfter(':'), maxOf(now, (old?.stamp ?: 0) + 1), body) }; publish(to.any { financialKey(it.first) }) }
        save(to.map { it.first }) }
    private val writing = Any()
    private fun save(keys: Collection<String>) {
        // Persist a manual selection before returning, even during an immediate restart.
        if (screenKey in keys) synchronized(this) {
            all[screenKey]?.let { row -> store.update { it.putShared(row.kind, row.id, row.body, row.stamp) } }
        }
        val rest = keys.filterNot { it == screenKey }
        if (rest.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            synchronized(writing) {
                val rows = synchronized(this@TeamBook) { rest.mapNotNull { all[it] } }
                store.update { q -> rows.forEach { q.putShared(it.kind, it.id, it.body, it.stamp) } }
            }
        }
    }

    // ------------------------------------------------------------------ what this app changes

    /** Adds a VIP, or puts it in the place of the one that is changed or is the same person. */
    fun saveVip(vip: Vip) = synchronized(this) {
        val gone = _vips.value.filter { it.id == vip.id || Vips.same(it, vip) }; val id = vip.id.ifEmpty { gone.firstOrNull()?.id ?: Vips.newId() }
        val v = vip.copy(id = id, addedAt = gone.firstOrNull()?.addedAt ?: vip.addedAt.takeIf { it > 0 } ?: store.clock())
        change(*(gone.filter { it.id != id }.map { "$VIP:${it.id}" to null } + ("$VIP:$id" to encode(Vip.serializer(), v))).toTypedArray())
    }
    fun removeVip(id: String) = change("$VIP:$id" to null)
    /** One match was played. */
    fun useVipMatch(id: String) = synchronized(this) { val v = _vips.value.find { it.id == id }; if (v?.matches != null) change("$VIP:$id" to encode(Vip.serializer(), v.copy(matches = (v.matches - 1).coerceAtLeast(0)))) }

    /** [handle] is a username as TikTok writes it, without the @. */
    fun addGuest(handle: String) = synchronized(this) { if (_guests.value.none { it.handle == handle }) change("$GUEST:$handle" to encode(Guest.serializer(), Guest(handle, store.clock()))) }
    fun setChat(on: Boolean) = change("$SWITCH:$CHAT" to encode(SwitchRecord.serializer(), SwitchRecord(on)))
    fun removeGuest(handle: String) = change("$GUEST:$handle" to null)
    fun came(handle: String, c: Came) = synchronized(this) { if (c.at > (_came.value[handle]?.at ?: 0)) change("$CAME:$handle" to encode(Came.serializer(), c), at = c.at) }

    /**
     * Somebody typed a goal; 0 is none. Before the first goal is reached the number is the new first one, for the LIVEs
     * to come as well. Later it belongs to this LIVE only: the next one begins with the first goal again.
     */
    fun setGoal(goal: Long, room: String?, likes: Long) = synchronized(this) { val first = goal(room).first; val own = room != null && goal > 0 && first in 1..likes
        val new = encode(GoalRecord.serializer(), GoalRecord(goal, if (own) likes else 0)); if (own) change("$GOAL:$room" to new) else change(*listOfNotNull("$GOAL:$FIRST" to new, room?.takeIf { it in _goals.value }?.let { "$GOAL:$it" to null }).toTypedArray()) }

    // ------------------------------------------------------------------ what paired apps hear and say

    /** Everything worth telling. The connection knows what the other side has heard already. */
    fun records(): List<Shared> = synchronized(this) { all.values.toList() } + store.recentPlayers().map(::sharedSeat)

    /**
     * Takes over what is newer. When the streamer has [locked] the lists, only what comes from the LIVE itself and the switch for comments count;
     * a change of something we have is answered with ours, made newer, so the other app goes back to it.
     */
    fun take(records: List<Shared>, locked: Boolean) {
        val until = store.clock() + 400L * 86_400_000; val good = records.filter { !legacyAuto(it) && it.stamp in 1..until && it.id.length in 1..80 && (it.body?.length ?: 0) <= 4_000 }
        val changed = ArrayList<String>()
        synchronized(this) {
            for (r in good) { if (r.kind !in setOf(VIP, GUEST, CAME, GOAL, SWITCH, RATE, LINK)) continue; val old = all[r.key]
                if (old != null && (r.stamp < old.stamp || r.stamp == old.stamp && r.body.orEmpty() <= old.body.orEmpty()) || r.body != null && !readable(r)) continue
                if (locked && r.kind != RATE && r.kind != LINK && r.kind != CAME && r.kind != SWITCH && old?.body != r.body) { if (old == null) continue; all[r.key] = old.copy(stamp = r.stamp + 1) } else all[r.key] = r
                changed += r.key }
            if (changed.isNotEmpty()) { changed += tidy(); publish(changed.any(::financialKey)) }
        }
        save(changed)
        store.mergePlayers(good.filter { it.kind == PLAYER }.mapNotNull(::player), !locked)
    }
    private fun readable(r: Shared) = when (r.kind) {
        RATE -> decode(RinggitRate.serializer(), r.body)?.let { it.id == r.id && it.valid() } == true
        LINK -> r.body != null && r.body.length in 1..80
        VIP -> decode(Vip.serializer(), r.body)?.id == r.id; GUEST -> decode(Guest.serializer(), r.body)?.handle == r.id; GOAL -> decode(GoalRecord.serializer(), r.body)?.let { it.likes in 0..LikeGoal.MOST && it.from >= 0 } == true && (r.id == FIRST || r.id.all(Char::isDigit)); SWITCH -> when (r.id) {
        "screen" -> decode(ScreenTarget.serializer(), r.body)?.valid() == true
        NOTICE -> decode(Announcement.serializer(), r.body)?.valid() == true
        CHAT -> decode(SwitchRecord.serializer(), r.body) != null
        else -> false
    }; else -> decode(Came.serializer(), r.body)?.at == r.stamp }
    private fun player(r: Shared): Player? { val s = decode(Seat.serializer(), r.body) ?: return null; val room = r.id.substringBefore(':')
        if (room.isEmpty() || !room.all(Char::isDigit) || s.game.isBlank() || s.game.length > 40 || s.state !in setOf(PlayerState.WAITING, PlayerState.DONE, PlayerState.REMOVED)) return null
        return Player(store.sessionId(room), s.game, s.name.take(80), s.server?.take(20), s.state, s.pos, s.by?.take(80), s.at, s.done, s.command, s.comment?.take(80), r.stamp) }
    /** The same person was made a VIP on both sides while they were apart: the later one stays, on both sides the same. */
    private fun tidy(): List<String> { val rows = all.values.filter { it.kind == VIP && it.body != null }.mapNotNull { r -> decode(Vip.serializer(), r.body)?.let { r to it } }.sortedWith(compareByDescending<Pair<Shared, Vip>> { it.first.stamp }.thenByDescending { it.first.id })
        val kept = ArrayList<Vip>(); return rows.mapNotNull { (r, v) -> if (kept.none { Vips.same(it, v) }) { kept += v; null } else r.key.also { all[it] = r.copy(stamp = r.stamp + 1, body = null) } } }

    companion object { private const val RATE = "MYR_RATE"; private const val LINK = "DONOR_LINK"; const val VIP = "VIP"; const val GUEST = "GUEST"; const val CAME = "CAME"; const val PLAYER = "PLAYER"; const val GOAL = "GOAL"; const val SWITCH = "SWITCH"; const val NOTICE = "announcement"; private const val CHAT = "chat"; private const val FIRST = "first"; private const val OLD_VIPS = "vip_players"; private const val BEGUN = "team_book" }
}

@kotlinx.serialization.Serializable
data class ScreenTarget(val id: String, val name: String) {
    fun valid() = id.length in 1..100 && name.length in 1..60
}
