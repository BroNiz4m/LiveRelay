package app.liverelay.core.team

import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType

/** [joined]: TikTok reported the join. Otherwise we only noticed them by something they did. */
data class Sight(val handle: String, val joined: Boolean, /** Announce it: the streamer has not just been told. */ val tell: Boolean)

/**
 * Notices the special guests among everybody who joins, writes or gives something. TikTok does not report every join, so
 * the first thing somebody does in a LIVE counts too, but only once: it says that they are here, not that they came.
 */
class GuestWatch(told: Map<String, Long> = emptyMap(), private val save: (Map<String, Long>) -> Unit = {}) {
    /** "room@username" to when the streamer was told, by TikTok's clock. */
    private val told = LinkedHashMap(told)

    /** [ids]: usernames by TikTok's number, for guests who came before and have renamed themselves since. */
    @Synchronized fun see(e: CanonicalEvent, guests: Set<String>, ids: Map<String, String>): Sight? {
        val joined = e.type == EventType.JOIN; if (guests.isEmpty() || !joined && e.type !in SIGNS) return null
        val u = e.user ?: return null; val h = u.handle?.lowercase()?.takeIf { it in guests } ?: ids[u.id]?.takeIf { it in guests } ?: return null
        val last = told.filterKeys { it.substringAfter('@') == h }.values.maxOrNull() ?: 0; val here = "${e.roomId}@$h"
        // Somebody who left and comes back later is announced again; a comment an hour after the join is not news.
        val tell = e.serverTime - last >= QUIET_MS && (joined || here !in told)
        if (tell) { told.values.removeAll { e.serverTime - it > 24 * 3_600_000L }; told[here] = e.serverTime; save(HashMap(told)) } else if (joined || here in told) return if (joined) Sight(h, true, false) else null
        return Sight(h, joined, tell)
    }

    companion object { const val QUIET_MS = 30 * 60_000L
        private val SIGNS = setOf(EventType.CHAT, EventType.LIKE, EventType.GIFT, EventType.FOLLOW, EventType.SHARE, EventType.SUBSCRIBE, EventType.SUPER_FAN) }
}
