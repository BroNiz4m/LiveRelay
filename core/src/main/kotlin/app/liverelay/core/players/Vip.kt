package app.liverelay.core.players

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A player whom the owner of the LIVE lets go first. Typed in by hand and kept on this device only. It lasts either
 * [until] a moment or for a number of [matches]; exactly one of the two is set.
 */
@Serializable
data class Vip(val gameId: String, val name: String = "", val until: Long? = null, val matches: Int? = null, val note: String = "", val addedAt: Long = 0) {
    val displayName: String get() = name.ifEmpty { "No name" }
    fun active(at: Long): Boolean = if (matches != null) matches > 0 else until != null && at < until
}

object Vips {
    const val MAX_DAYS = 3650; const val MAX_MATCHES = 9999

    /** "#2PP0LVQ" and "2pp0lvq" are one player. */
    fun key(gameId: String) = gameId.trim().trimStart('#').lowercase()
    fun find(all: List<Vip>, gameId: String): Vip? { val k = key(gameId); return all.firstOrNull { key(it.gameId) == k } }

    private fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    /** Seven days from 30 December run until the end of 6 January. */
    fun endOf(days: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long = day(now, zone).plusDays(days + 1L).atStartOfDay(zone).toInstant().toEpochMilli()
    /** 0 on the last day. */
    fun daysLeft(until: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int = ChronoUnit.DAYS.between(day(now, zone), day(until - 1, zone)).toInt().coerceAtLeast(0)

    /** The ID in what was typed, which may be "Akim 737373737 (1234)" copied from the chat. Null when there is none. */
    fun idIn(text: String): String? { val t = text.trim(); return PlayerCommands.read(t).singleOrNull()?.gameId ?: t.takeIf { it.length in 3..40 && it.none(Char::isWhitespace) && it.any(Char::isLetterOrDigit) } }

    /** VIPs first, everybody else behind them; within each group the order stays as it was. */
    fun <T> first(waiting: List<T>, vip: (T) -> Boolean): List<T> = waiting.filter(vip) + waiting.filterNot(vip)
}
