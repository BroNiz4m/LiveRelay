package app.liverelay.core.team

import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.model.Badges
import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType

/** Somebody special. [joined]: TikTok reported the join. Otherwise we only noticed them by something they did. */
data class Sight(/** The highest of the four kinds they are. */ val kind: AlertKind, /** The username on the list, of special guests only. */ val handle: String?, val joined: Boolean,
    /** Announce it: the streamer has not just been told. */ val tell: Boolean, val level: Int? = null, /** The level is higher than the last one we knew. */ val reached: Boolean = false)

/**
 * Notices special people among everybody who joins, writes or gives something: guests by the streamer's own list, Super
 * Fans, moderators and fans by TikTok's badges. The list wins over the badge. TikTok does not report every join, so the
 * first thing somebody does in a LIVE counts too, but only once: it says that they are here, not that they came.
 */
class GuestWatch(told: Map<String, Long> = emptyMap(), private val save: (Map<String, Long>) -> Unit = {}) {
    /** "room@username", "room@#number" or "L11@#number" to when the streamer was told, by TikTok's clock. */
    private val told = LinkedHashMap(told)
    private val joins = HashMap<String, Long>()
    private var room: String? = null
    /** When they last did anything. */ private val signs = HashMap<String, Long>()
    private val levels = HashMap<String, Int>()

    /** [ids]: usernames by TikTok's number, for guests who came before and have renamed themselves since. [known]: fan levels from the earlier LIVEs, asked for once in each LIVE. */
    @Synchronized fun see(e: CanonicalEvent, guests: Set<String>, ids: Map<String, String>, owner: String? = null, known: () -> Map<String, Int> = { emptyMap() }): Sight? {
        val u = e.user ?: return null; if (owner != null && u.handle.equals(owner, true)) return null
        if (e.roomId != room) { room = e.roomId; joins.clear(); signs.clear(); levels.clear(); levels += known() }
        val level = u.fanLevel; val before = levels[u.id]; if (level != null && level > (before ?: 0)) levels[u.id] = level
        val joined = e.type == EventType.JOIN; if (!joined && e.type !in SIGNS) return null
        val h = u.handle?.lowercase()?.takeIf { it in guests } ?: ids[u.id]?.takeIf { it in guests }
        val kind = if (h != null) AlertKind.GUEST else kindOf(u.badges) ?: return null
        val who = h ?: "#${u.id}"; val here = "${e.roomId}@$who"; val risen = "L$level@$who"
        val last = told.filterKeys { it.substringAfter('@') == who }.values.maxOrNull() ?: 0; val lastJoin = if (joined) joins.put(who, e.serverTime) ?: 0 else 0
        val reached = level != null && before != null && level > before && risen !in told
        // A guest and a Super Fan are announced every time they come; a line that drops for a moment is no new visit. The others may come and go without disturbing.
        // TikTok does not report every join: when nothing was heard of them for a while they were gone.
        val always = h != null || kind == AlertKind.SUPER_HERE; val quiet = e.serverTime - (signs.put(who, e.serverTime) ?: if (here in told) e.serverTime else 0)
        // A comment an hour after the join is not news.
        val rested = if (always) e.serverTime - maxOf(last, lastJoin) >= REJOIN_MS else e.serverTime - last >= QUIET_MS
        val tell = reached || (joined || here !in told || always && quiet >= AWAY_MS) && rested
        if (tell) { told.values.removeAll { e.serverTime - it > 24 * 3_600_000L }; told[here] = e.serverTime; if (reached) told[risen] = e.serverTime; save(HashMap(told)) } else if (h == null || !joined) return null
        return Sight(kind, h, joined, tell, level, reached)
    }

    companion object {
        /** The highest of the three kinds that TikTok's badges make somebody. */
        fun kindOf(b: Badges): AlertKind? = when { b.superFan -> AlertKind.SUPER_HERE; b.moderator -> AlertKind.MOD_HERE; b.fanLevel != null -> AlertKind.FAN_HERE; else -> null }
        const val QUIET_MS = 30 * 60_000L; const val REJOIN_MS = 30_000L; const val AWAY_MS = 10 * 60_000L
        private val SIGNS = setOf(EventType.CHAT, EventType.LIKE, EventType.GIFT, EventType.FOLLOW, EventType.SHARE, EventType.SUBSCRIBE, EventType.SUPER_FAN) }
}
