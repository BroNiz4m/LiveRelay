package app.liverelay.core.alerts

import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType
import kotlinx.serialization.Serializable

/**
 * The goal for the likes of a LIVE. After [first] come its multiples by themselves. One that was typed for this LIVE
 * ([own], at a moment with [from] likes) counts instead of all that lie before it.
 */
data class LikeGoal(val first: Long, val own: Long? = null, val from: Long = 0) {
    val on get() = first > 0
    /** The last goal that [likes] have reached, 0 when there is none yet, and the next one. */
    fun at(likes: Long): Pair<Long, Long> { val auto = likes / first * first
        return if (own == null || likes < from) auto to auto + first else if (likes < own) from / first * first to own else maxOf(own, auto) to auto + first }
    companion object { const val DEFAULT = 10_000L; const val LEAST = 1_000L; const val MOST = 1_000_000_000L }
}

/** What is remembered of the LIVE that is recorded, so that a restart does not announce it again. */
@Serializable data class Led(val room: String = "", /** Who holds the first three places among the gifters. */ val throne: List<String> = emptyList(), val taps: String? = null)

sealed interface News { data class Top(val kind: AlertKind, val rows: List<Place>) : News; data class Throne(val duel: Duel) : News; data class Goal(val likes: Long, val goal: Long) : News }

/**
 * Watches who holds the first three places among the gifters and who has tapped the most, and how far the likes are from
 * their goal. [gifts] and [taps] read the first places from the recording. [free]: a fight of this person may be shown now. Only somebody who did something live just now can be announced:
 * a paired app that hands in old gifts may change the order, but that is no news.
 */
class LiveWatch(private val gifts: () -> List<Place>, private val taps: () -> List<Place>, private val goal: (String) -> LikeGoal, private var led: Led = Led(), private val free: (String) -> Boolean = { true }, /** Whether the LIVE was recorded from its beginning. */ private val whole: () -> Boolean = { true }, private val save: (Led) -> Unit = {}) {
    private inner class Podium(val kind: AlertKind, val least: Long, val gap: Long, val rows: () -> List<Place>, val get: () -> String?, val set: (String) -> Unit) {
        val acted = HashSet<String>(); var toldAt = 0L; var changed = false; var later = 0L
        fun look(now: Long): News? { if (!changed && (later == 0L || now < later)) return null; changed = false; later = 0
            val r = rows(); val first = r.firstOrNull()?.takeIf { it.value >= least } ?: return null; if (first.id == get()) return null
            if (first.id !in acted) { set(first.id); return null }
            // Not too often: whoever is first when the time is over.
            if (toldAt > 0 && now - toldAt < gap) { later = toldAt + gap; return null }
            set(first.id); acted.clear(); toldAt = now; return News.Top(kind, r) }
        fun clear() { acted.clear(); toldAt = 0; changed = false; later = 0 }
    }
    /**
     * Everybody may fight as often as they like, and one coin is enough: whoever has more takes the place, with as many the
     * first one keeps it. What changes while a fight cannot be shown is looked at afterwards, so only what is still true is
     * shown, and somebody who climbs from the third place to the first fights once.
     */
    private inner class Throne {
        /** Who gave something live since all was told, and the picture of their dearest gift. */
        val gave = HashMap<String, Pair<String?, Int>>(); var coins: Map<String, Long> = emptyMap(); val last = HashMap<Int, Pair<String, String>>(); var changed = false; var later = 0L; var n = 0L
        fun see(id: String, icon: String?, value: Int) { if (value >= (gave[id]?.second ?: 0)) gave[id] = icon to value; changed = true }
        fun look(now: Long): News? { if (!changed && (later == 0L || now < later)) return null; changed = false; later = 0; var held = led.throne
            val all = gifts().filter { it.value > 0 }.sortedWith(compareByDescending<Place> { it.value }.thenBy { p -> held.indexOf(p.id).let { if (it < 0) 3 else it } }); held = held.filter { h -> all.any { it.id == h } }
            while (true) { val r = (0 until minOf(3, all.size)).firstOrNull { all[it].id != held.getOrNull(it) } ?: break; val w = all[r]; val after = (held - w.id).toMutableList().apply { add(r, w.id) }.take(3); val by = gave[w.id]
                // A place that changed through recovered gifts is taken over without a word.
                if (by == null) { held = after; continue }
                if (!free(w.id)) { keep(held); later = now + 300; return null }
                val l = held.getOrNull(r)?.let { id -> all.first { it.id == id } }; val back = l != null && last[r] == l.id to w.id; if (l != null) last[r] = w.id to l.id
                // After a restart nobody knows what they had before: then the number does not count up.
                val before = if (coins.isEmpty() && held.isNotEmpty()) w.value else (coins[w.id] ?: 0).coerceAtMost(l?.value ?: w.value)
                coins = coins + (w.id to w.value); keep(after); later = now + 300
                return News.Throne(Duel(r + 1, w, l, before, by.first, back, l == null && r == 0 && whole(), if (l != null) w.value - l.value + 1 else if (r > 0) all[r - 1].value - w.value + 1 else 0, ++n)) }
            keep(held); gave.clear(); coins = all.associate { it.id to it.value }; return null }
        fun keep(ids: List<String>) { if (ids != led.throne) { led = led.copy(throne = ids); save(led) } }
        fun clear() { gave.clear(); coins = emptyMap(); last.clear(); changed = false; later = 0 }
    }
    private val top = Throne()
    private val tapper = Podium(AlertKind.TAPPER, 500, 180_000, taps, { led.taps }) { led = led.copy(taps = it); save(led) }
    private var room: String? = null
    private var likes = 0L; private var before = -1L; private var near = 0L; private var reachedAt = 0L

    /** Something has just happened live. True when it may be news: then [look] soon. */
    @Synchronized fun see(e: CanonicalEvent): Boolean {
        if (e.roomId != room) { room = e.roomId; top.clear(); tapper.clear(); likes = 0; before = -1; near = 0; reachedAt = 0; if (led.room != e.roomId) led = Led(e.roomId) }
        when (e.type) { EventType.GIFT -> top.see(e.user?.id ?: return false, e.gift?.icon, e.gift?.coins ?: 0)
            EventType.LIKE -> { e.user?.id?.let { tapper.acted += it; tapper.changed = true }; e.likeTotal?.let { likes = maxOf(likes, it) } }
            else -> return false }
        return true
    }

    @Synchronized fun look(now: Long): List<News> = listOfNotNull(top.look(now), tapper.look(now), goal(now))
    /** When to [look] again although nothing happens. */
    @Synchronized fun next(): Long? = listOf(top.later, tapper.later).filter { it > 0 }.minOrNull()

    private fun goal(now: Long): News? { val r = room ?: return null; val g = goal(r); val was = before; if (likes == 0L || likes == was) return null; before = likes; if (!g.on) return null
        // The first number after a start says nothing about when a goal was reached.
        val (last, next) = g.at(likes)
        // Goals that follow by themselves are told at most once a minute. The one that was typed is always told.
        val soon = reachedAt > 0 && now - reachedAt < 60_000
        if (was >= 0 && was < last && g.at(maxOf(was, g.from)).second <= likes) { if (soon && last != g.own) return null; reachedAt = now; return News.Goal(likes, last) }
        if (likes >= next - maxOf(1, (next - last) / 10) && near != next && (!soon || next == g.own)) { near = next; return News.Goal(likes, next) }
        return null }
}
