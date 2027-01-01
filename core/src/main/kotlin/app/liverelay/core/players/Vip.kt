package app.liverelay.core.players

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A player whom the owner of the LIVE lets go first. Typed in by hand and kept on this device only. It lasts either
 * [until] a moment or for a number of [matches]; exactly one of the two is set. A VIP is recognised by the [name]
 * after "!main". A [gameId] is there when it was typed in before 1.7 or taken from the player list, and counts as well.
 */
@Serializable
data class Vip(val gameId: String = "", val name: String = "", val until: Long? = null, val matches: Int? = null, val note: String = "", val addedAt: Long = 0, val id: String = "", val tiktok: String = "") {
    val displayName: String get() = name.ifEmpty { "No name" }
    fun active(at: Long): Boolean = if (matches != null) matches > 0 else until != null && at < until
}

object Vips {
    const val MAX_DAYS = 3650; const val MAX_MATCHES = 9999

    /** "#2PP0LVQ" and "2pp0lvq" are one player. */
    fun key(gameId: String) = gameId.trim().trimStart('#').lowercase()
    /** "Akim", "@akim" and "AKIM 🔥" are one name: only letters and digits count, whatever font they are in. */
    fun nameKey(name: String): String { val n = java.text.Normalizer.normalize(PlayerCommands.clean(name), java.text.Normalizer.Form.NFKC).lowercase(); return n.filter(Char::isLetterOrDigit).ifEmpty { n.filterNot(Char::isWhitespace) } }
    /** The VIP this player is. The ID is surer than the name. */
    fun find(all: List<Vip>, gameId: String, name: String): Vip? { val k = key(gameId); val n = nameKey(name); return (if (k.isEmpty()) null else all.firstOrNull { key(it.gameId) == k }) ?: if (n.isEmpty()) null else all.firstOrNull { nameKey(it.name) == n } }
    /** Would both be taken for the same person? Two old ones with different IDs stay two. */
    fun same(a: Vip, b: Vip) = if (a.gameId.isNotEmpty() && b.gameId.isNotEmpty()) key(a.gameId) == key(b.gameId) else nameKey(a.name).let { it.isNotEmpty() && it == nameKey(b.name) }
    /** Those stored by an older version have no [Vip.id] yet. */
    fun numbered(all: List<Vip>) = all.map { if (it.id.isEmpty()) it.copy(id = "g:" + key(it.gameId)) else it }
    fun newId() = java.util.UUID.randomUUID().toString()

    private fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    /** Seven days from 30 December run until the end of 6 January. */
    fun endOf(days: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long = day(now, zone).plusDays(days + 1L).atStartOfDay(zone).toInstant().toEpochMilli()
    /** 0 on the last day. */
    fun daysLeft(until: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int = ChronoUnit.DAYS.between(day(now, zone), day(until - 1, zone)).toInt().coerceAtLeast(0)

    /** VIPs first, everybody else behind them; within each group the order stays as it was. */
    fun <T> first(waiting: List<T>, vip: (T) -> Boolean): List<T> = waiting.filter(vip) + waiting.filterNot(vip)
}
