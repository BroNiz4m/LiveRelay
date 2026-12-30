package app.liverelay.core.store

import app.liverelay.core.model.Badges
import app.liverelay.db.Gifter

enum class GifterSort(val label: String) { VALUE("Coin value"), COUNT("Gift count"), FIRST("First gift"), LATEST("Latest gift"), NAME("Name") }
enum class SourceFilter(val label: String) { ALL("All sources"), LOCAL("Received here"), PEER("Includes recovered") }

enum class PeopleFilter(val label: String, val test: (Badges) -> Boolean) {
    ALL("Everyone", { true }), SUPER_FAN("Super Fans", { it.superFan }), SUBSCRIBER("Subscribers", { it.subscriber }),
    FAN("Fan club", { it.fanLevel != null || it.superFan }), MODERATOR("Moderators", { it.moderator })
}
data class GifterFilter(val query: String = "", val sort: GifterSort = GifterSort.VALUE, val source: SourceFilter = SourceFilter.ALL, val minCoins: Long = 0, val people: PeopleFilter = PeopleFilter.ALL)

val Gifter.badgeSet: Badges get() = Badges.decode(badges)

val Gifter.displayName: String get() = nickname?.takeIf { it.isNotBlank() } ?: handle?.let { "@$it" } ?: if (user_id == LiveStore.UNKNOWN_USER) "Unknown user" else "User $user_id"

/** The input list is already in ranking order, so sorting by value keeps the documented tie-break. */
fun List<Gifter>.apply(f: GifterFilter): List<Gifter> {
    val needle = f.query.trim().removePrefix("@").lowercase()
    val kept = filter {
        (needle.isEmpty() || it.nickname?.lowercase()?.contains(needle) == true || it.handle?.lowercase()?.contains(needle) == true) &&
            (f.people == PeopleFilter.ALL || f.people.test(it.badgeSet)) && it.total_coins >= f.minCoins && when (f.source) { SourceFilter.ALL -> true; SourceFilter.LOCAL -> it.has_peer_data == 0L; SourceFilter.PEER -> it.has_peer_data != 0L }
    }
    return when (f.sort) {
        GifterSort.VALUE -> kept
        GifterSort.COUNT -> kept.sortedByDescending { it.gift_count }
        GifterSort.FIRST -> kept.sortedBy { it.first_gift_at }
        GifterSort.LATEST -> kept.sortedByDescending { it.last_gift_at }
        GifterSort.NAME -> kept.sortedBy { it.displayName.lowercase() }
    }
}

fun List<Gifter>.toCsv(): String = buildString {
    append("rank,nickname,handle,user_id,gift_count,coin_value,gifts_with_unknown_value,first_gift,latest_gift,includes_recovered,badges\r\n")
    // A leading = + - @ would be run as a formula by spreadsheet apps; names are chosen by strangers.
    fun cell(s: String?) = "\"" + (s ?: "").let { if (it.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$it" else it }.replace("\"", "\"\"") + "\""
    this@toCsv.forEachIndexed { i, g ->
        append("${i + 1},${cell(g.nickname)},${cell(g.handle)},${cell(g.user_id)},${g.gift_count},${g.total_coins},${g.unknown_value_tx},")
        append("${java.time.Instant.ofEpochMilli(g.first_gift_at)},${java.time.Instant.ofEpochMilli(g.last_gift_at)},${g.has_peer_data != 0L},${cell(g.badges?.replace(',', ' '))}\r\n")
    }
}
