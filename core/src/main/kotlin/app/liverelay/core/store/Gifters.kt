package app.liverelay.core.store

import app.liverelay.core.alerts.GiftLine
import app.liverelay.core.model.Badges
import app.liverelay.db.Gifter
import app.liverelay.db.Session
import app.liverelay.db.Viewer

val Gifter.badgeSet: Badges get() = Badges.decode(badges)
private fun named(nickname: String?, handle: String?, id: String) = nickname?.takeIf { it.isNotBlank() } ?: handle?.let { "@$it" } ?: if (id == LiveStore.UNKNOWN_USER) "Unknown user" else "User $id"
val Gifter.displayName: String get() = named(nickname, handle, user_id)
val Viewer.displayName: String get() = named(nickname, handle, user_id)

/** Somebody who was seen in a LIVE, whether or not they ever gave anything. */
data class Person(val userId: String, val handle: String?, val nickname: String?, val avatar: String?, val badges: Badges, /** LIVEs they were seen in. */ val lives: Int, val taps: Long, val gifts: Long, val coins: Long, val firstAt: Long, val lastAt: Long) {
    val displayName get() = named(nickname, handle, userId)
}
/** One LIVE somebody was seen in, from the first to the last thing they did there. TikTok does not say when they left. */
data class Visit(val session: Session, val from: Long, val to: Long, val taps: Long, val gifts: Long, val coins: Long)
/** [gifts]: every gift they ever sent, most often first. [visits]: newest first. */
data class PersonCard(val person: Person, val gifts: List<GiftLine>, val visits: List<Visit>)

enum class PersonSort(val label: String) { LIVES("Most LIVEs"), COINS("Most coins"), GIFTS("Most gifts"), TAPS("Most taps"), LATEST("Last seen"), NAME("Name") }
enum class PeopleFilter(val label: String, val test: (Person) -> Boolean) {
    ALL("Everyone", { true }), GIFTER("Gifters", { it.gifts > 0 }), SUPER_FAN("Super Fans", { it.badges.superFan }), SUBSCRIBER("Subscribers", { it.badges.subscriber }),
    FAN("Fan club", { it.badges.fanLevel != null || it.badges.superFan }), MODERATOR("Moderators", { it.badges.moderator })
}
data class PersonFilter(val query: String = "", val sort: PersonSort = PersonSort.LIVES, val who: PeopleFilter = PeopleFilter.ALL)

fun List<Person>.apply(f: PersonFilter): List<Person> {
    val needle = f.query.trim().removePrefix("@").lowercase()
    val kept = filter { (needle.isEmpty() || it.nickname?.lowercase()?.contains(needle) == true || it.handle?.lowercase()?.contains(needle) == true) && f.who.test(it) }
    // Whoever is equal in one thing is told apart by the others, so that the list does not jump about.
    val rest = compareByDescending<Person> { it.coins }.thenByDescending { it.taps }.thenByDescending { it.lastAt }.thenBy { it.userId }
    return when (f.sort) {
        PersonSort.LIVES -> kept.sortedWith(compareByDescending<Person> { it.lives }.then(rest))
        PersonSort.COINS -> kept.sortedWith(rest)
        PersonSort.GIFTS -> kept.sortedWith(compareByDescending<Person> { it.gifts }.then(rest))
        PersonSort.TAPS -> kept.sortedWith(compareByDescending<Person> { it.taps }.then(rest))
        PersonSort.LATEST -> kept.sortedByDescending { it.lastAt }
        PersonSort.NAME -> kept.sortedBy { it.displayName.lowercase() }
    }
}

fun List<Person>.toCsv(): String = buildString {
    append("nickname,handle,user_id,lives,taps,gift_count,coin_value,first_seen,last_seen,badges\r\n")
    // A leading = + - @ would be run as a formula by spreadsheet apps; names are chosen by strangers.
    fun cell(s: String?) = "\"" + (s ?: "").let { if (it.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$it" else it }.replace("\"", "\"\"") + "\""
    for (p in this@toCsv) append("${cell(p.nickname)},${cell(p.handle)},${cell(p.userId)},${p.lives},${p.taps},${p.gifts},${p.coins},${java.time.Instant.ofEpochMilli(p.firstAt)},${java.time.Instant.ofEpochMilli(p.lastAt)},${cell(p.badges.encode()?.replace(',', ' '))}\r\n")
}
