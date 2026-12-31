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

/**
 * Watches who holds the first three places among the gifters, who has tapped the most, when somebody reaches another 500
 * taps, and how far the likes are from their goal. [gifts] and [taps] read the first places from the recording, [tapsOf]
 * one person, [crowd] how many have tapped. [screen]: whether there is room for it now; what has to wait is looked at
 * again, so only what is still true is shown. Only somebody who did something live just now can be announced: a paired app
 * that hands in old gifts may change the order, but that is no news.
 */
class LiveWatch(private val gifts: () -> List<Place>, private val taps: () -> List<Place>, private val goal: (String) -> LikeGoal, private var led: Led = Led(), private val screen: Screen = Screen.OPEN, /** Whether the LIVE was recorded from its beginning. */ private val whole: () -> Boolean = { true },
    private val tapsOf: (String) -> Place? = { null }, private val crowd: () -> Int = { 0 }, private val save: (Led) -> Unit = {}) {
    private var n = 0L; /** Something that needs the screen for itself is told in this look: the others wait. */ private var busy = false
    private fun free(k: AlertKind, who: String?) = !busy && screen.free(k, who)
    /**
     * Everybody may fight as often as they like, and one coin is enough: whoever has more takes the place, with as many the
     * first one keeps it. What changes while a fight cannot be shown is looked at afterwards, so somebody who climbs from
     * the third place to the first fights once.
     */
    private inner class Throne {
        /** Who gave something live since all was told, and the picture of their dearest gift. */
        val gave = HashMap<String, Pair<String?, Int>>(); var coins: Map<String, Long> = emptyMap(); val last = HashMap<Int, Pair<String, String>>(); var changed = false; var later = 0L
        fun see(id: String, icon: String?, value: Int) { if (value >= (gave[id]?.second ?: 0)) gave[id] = icon to value; changed = true }
        fun look(now: Long): Show? { if (!changed && (later == 0L || now < later)) return null; changed = false; later = 0; var held = led.throne
            val all = gifts().filter { it.value > 0 }.sortedWith(compareByDescending<Place> { it.value }.thenBy { p -> held.indexOf(p.id).let { if (it < 0) 3 else it } }); held = held.filter { h -> all.any { it.id == h } }
            while (true) { val r = (0 until minOf(3, all.size)).firstOrNull { all[it].id != held.getOrNull(it) } ?: break; val w = all[r]; val after = (held - w.id).toMutableList().apply { add(r, w.id) }.take(3); val by = gave[w.id]
                // A place that changed through recovered gifts is taken over without a word.
                if (by == null) { held = after; continue }
                if (!free(AlertKind.TOP, w.id)) { keep(held); later = now + AGAIN; return null }
                val l = held.getOrNull(r)?.let { id -> all.first { it.id == id } }; val back = l != null && last[r] == l.id to w.id; if (l != null) last[r] = w.id to l.id
                // After a restart nobody knows what they had before: then the number does not count up.
                val before = if (coins.isEmpty() && held.isNotEmpty()) w.value else (coins[w.id] ?: 0).coerceAtMost(l?.value ?: w.value)
                coins = coins + (w.id to w.value); keep(after); later = now + AGAIN; busy = true
                return Duel(r + 1, w, l, before, by.first, back, l == null && r == 0 && whole(), if (l != null) w.value - l.value + 1 else if (r > 0) all[r - 1].value - w.value + 1 else 0, ++n) }
            keep(held); gave.clear(); coins = all.associate { it.id to it.value }; return null }
        fun keep(ids: List<String>) { if (ids != led.throne) { led = led.copy(throne = ids); save(led) } }
        fun clear() { gave.clear(); coins = emptyMap(); last.clear(); changed = false; later = 0 }
    }

    /** Of one person who taps. [step]: the last 500 that is told or was there before we came. [fresh]: taps since the last look. [start]: how many it was when they began to tap, after a rest. */
    private class Tapper { var step = -1L; var fresh = 0L; var start = -1L; var last = 0L }
    private inner class Taps {
        val all = HashMap<String, Tapper>(); /** Who tapped live since the first place was told. */ val acted = HashSet<String>(); val moved = LinkedHashSet<String>(); /** Reached, but not told yet. */ val due = LinkedHashMap<String, Place>(); var toldAt = 0L; var changed = false; var later = 0L
        fun see(id: String, count: Long, at: Long) { val t = all.getOrPut(id) { Tapper() }; if (at - t.last > REST) t.start = -1; t.last = at; t.fresh += count; acted += id; moved += id; changed = true }
        fun look(now: Long): List<Show> { if (!changed && (later == 0L || now < later)) return emptyList(); changed = false; later = 0; val out = ArrayList<Show>()
            for (id in moved) { val t = all[id] ?: continue; val p = tapsOf(id) ?: continue; val before = (p.value - t.fresh).coerceAtLeast(0); t.fresh = 0; if (t.start < 0) t.start = before; if (t.step < 0) t.step = before / Step.EVERY * Step.EVERY
                val at = p.value / Step.EVERY * Step.EVERY; if (at <= t.step) continue; t.step = at; if (due[id]?.let { it.value % Step.LARGE == 0L } != true || at % Step.LARGE == 0L) due[id] = p.copy(value = at) }
            moved.clear(); val wait = lead(now, out)
            // Not a word about 500 taps when the same person is about to be the first of all: that says more.
            for ((id, p) in due.entries.map { it.key to it.value }) { if (id == wait) continue; val s = Step(p, p.value, ++n); if (s.alone) { if (!free(AlertKind.TAPS, id)) { later = now + AGAIN; continue }; busy = true }; due.remove(id); out += s }
            return out }
        /** Returns who has to wait to be told. */
        private fun lead(now: Long, out: MutableList<Show>): String? { val r = taps(); val first = r.firstOrNull()?.takeIf { it.value >= Step.EVERY } ?: return null; if (first.id == led.taps) return null
            if (first.id !in acted) { hold(first.id); return null }
            // Not too often: whoever is first when the time is over.
            if (toldAt > 0 && now - toldAt < GAP) { later = toldAt + GAP; return null }
            if (!free(AlertKind.TAPPER, first.id)) { later = now + AGAIN; return first.id }
            val rival = led.taps?.let { old -> r.firstOrNull { it.id == old } ?: tapsOf(old) ?: r.getOrNull(1) }; val from = all[first.id]?.start?.takeIf { it >= 0 } ?: 0
            out += Lead(first, rival, from.coerceAtMost(rival?.value ?: first.value), rival == null && whole(), if (rival == null) 0 else first.value - rival.value + 1, ++n); busy = true
            hold(first.id); acted.clear(); toldAt = now; if (screen.shows(AlertKind.TAPPER)) due.remove(first.id); return null }
        private fun hold(id: String) { led = led.copy(taps = id); save(led) }
        fun clear() { all.clear(); acted.clear(); moved.clear(); due.clear(); toldAt = 0; changed = false; later = 0 }
    }
    private val top = Throne(); private val tappers = Taps(); private var room: String? = null
    /** [near] and [close]: the goal of which we said that a tenth, and that very little is missing. [owed]: one that is reached and waits for room. */
    private var likes = 0L; private var before = -1L; private var near = 0L; private var close = 0L; private var reachedAt = 0L; private var owed: GoalShow? = null; private var later = 0L

    /** Something has just happened live. True when it may be news: then [look] soon. */
    @Synchronized fun see(e: CanonicalEvent): Boolean {
        if (e.roomId != room) { room = e.roomId; top.clear(); tappers.clear(); likes = 0; before = -1; near = 0; close = 0; reachedAt = 0; owed = null; later = 0; if (led.room != e.roomId) led = Led(e.roomId) }
        when (e.type) { EventType.GIFT -> top.see(e.user?.id ?: return false, e.gift?.icon, e.gift?.coins ?: 0)
            EventType.LIKE -> { e.user?.id?.let { tappers.see(it, (e.likes ?: 0).toLong(), e.serverTime) }; e.likeTotal?.let { likes = maxOf(likes, it) } }
            else -> return false }
        return true
    }

    @Synchronized fun look(now: Long): List<Show> { busy = false; return listOfNotNull(top.look(now)) + tappers.look(now) + listOfNotNull(goal(now)) }
    /** When to [look] again although nothing happens. */
    @Synchronized fun next(): Long? = listOf(top.later, tappers.later, later).filter { it > 0 }.minOrNull()

    private fun show(goal: Long, next: Long, size: Long): GoalShow { val r = taps(); return GoalShow(likes, goal, next, size, r.take(3), (crowd() - r.size.coerceAtMost(3)).coerceAtLeast(0), ++n) }
    private fun goal(now: Long): Show? { later = 0; owed?.let { o -> if (!free(AlertKind.GOAL, null)) { later = now + AGAIN; return null }; owed = null; busy = true; return show(o.goal, o.next, o.size) }
        val r = room ?: return null; val g = goal(r); val was = before; if (likes == 0L || likes == was) return null; before = likes; if (!g.on) return null
        // The first number after a start says nothing about when a goal was reached.
        val (last, next) = g.at(likes)
        // Goals that follow by themselves are told at most once a minute. The one that was typed is always told.
        val soon = reachedAt > 0 && now - reachedAt < 60_000
        if (was >= 0 && was < last) { val (from, to) = g.at(maxOf(was, g.from)); if (to <= likes) { if (soon && last != g.own) return null; reachedAt = now; val s = show(last, next, last - minOf(from, last - 1))
            if (!free(AlertKind.GOAL, null)) { owed = s; later = now + AGAIN; return null }; busy = true; return s } }
        // Once when a tenth is missing, and once more just before the end: that is when it helps to tap.
        if (likes >= next - maxOf(1, (next - last) / 10) && close != next && (!soon || next == g.own)) { val end = likes >= next - (next - last) / 40; if (end || near != next) { near = next; if (end) close = next; return show(next, g.at(next).second, next - last) } }
        return null }
    private companion object { const val AGAIN = 300L; const val GAP = 180_000L; const val REST = 30_000L }
}
