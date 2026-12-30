package app.liverelay.core.store

import app.liverelay.core.model.CanonicalEvent

/**
 * Gift counting rules (docs/EVENT_SCHEMA.md §5). Pure functions of the stored events, so live processing,
 * recovery and a full rebuild always give the same answer regardless of arrival order.
 */
object Streaks {
    data class Segment(val events: List<CanonicalEvent>) {
        val quantity: Int = events.maxOf { it.gift!!.repeatCount * it.gift.sendSize }
        val coins: Int? = events.mapNotNull { it.gift!!.coins }.maxOrNull()
        val name: String? = events.firstNotNullOfOrNull { it.gift!!.name }
        val icon: String? = events.firstNotNullOfOrNull { it.gift!!.icon }
        val first: Long = events.minOf { it.serverTime }
        val last: Long = events.maxOf { it.serverTime }
        val ended: Boolean = events.any { it.gift!!.repeatEnd } || !events.first().gift!!.streakable
    }

    /**
     * Splits the messages of one streak key into streaks. TikTok's groupId identifies a streak, so with a groupId
     * there is exactly one and its size is the highest count seen. Without a groupId, several streaks of the same
     * gift share the key; a count that restarts marks a new one.
     */
    fun segment(unsorted: List<CanonicalEvent>): List<Segment> {
        if (unsorted.isEmpty()) return emptyList()
        val events = unsorted.sortedWith(compareBy({ it.serverTime }, { it.gift!!.repeatCount }, { it.key }))
        val group = events.first().gift!!.groupId
        if (!events.first().gift!!.streakable || (group != null && group != "0")) return listOf(Segment(events))
        val out = ArrayList<Segment>()
        var current = ArrayList<CanonicalEvent>()
        var max = 0
        var ended = false
        for (e in events) {
            val n = e.gift!!.repeatCount
            val restarts = n < max || (ended && !(e.gift.repeatEnd && n == max))
            if (current.isNotEmpty() && restarts) { out += Segment(current); current = ArrayList(); max = 0; ended = false }
            current += e
            max = maxOf(max, n)
            ended = ended || e.gift.repeatEnd
        }
        out += Segment(current)
        return out
    }
}
