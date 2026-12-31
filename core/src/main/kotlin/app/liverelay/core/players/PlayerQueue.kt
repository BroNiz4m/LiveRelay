package app.liverelay.core.players

import app.liverelay.db.Player

/** Somebody on the player list who has not played yet. */
data class Waiting(val id: String, val name: String, val vip: Boolean = false)

/**
 * The player list as a pop-up: who waited [before] the news, and who waits [now], in their order. [done]: who has just
 * played. [asked]: nothing has changed, a viewer wants to know.
 */
data class PlayerQueue(val now: List<Waiting>, val before: List<Waiting> = now, val done: Set<String> = emptySet(), val asked: Boolean = false) {
    private val new get() = now.filter { n -> before.none { it.id == n.id } }
    /** What has changed, in a few words: a name that may be shortened, and what follows it. */
    val news: Pair<String?, String> get() { val new = new; val one = new.singleOrNull(); return when {
        now.isEmpty() -> null to "Nobody is waiting"
        done.isNotEmpty() || one != null && now.first() == one && !(one.vip && now.size > 1) -> now.first().name to "is next"
        one != null && now.first() == one -> null to "VIP goes first"
        one != null -> one.name to "is number ${now.indexOf(one) + 1}"
        new.size > 1 -> null to "${new.size} new players"
        else -> null to "${now.size} waiting" } }
    val changed get() = done.isNotEmpty() || new.isNotEmpty()
    /** More news before this could be read: both together. */
    fun then(later: PlayerQueue) = (done + later.done).filterTo(HashSet()) { d -> later.now.none { it.id == d } }.let { later.copy(before = before, done = it, asked = asked && !later.changed) }
}

/** Follows the player list of the LIVE that is being recorded and says what is worth a pop-up. */
class QueueWatch {
    private var id: String? = null
    private var last = emptyList<Waiting>()

    /**
     * [all] is the whole list, [waiting] those who wait, in their order. Only what happened within the last minute is news:
     * a paired app may tell of changes from long ago. Somebody taken off the list, or put back by Undo, is not announced,
     * but a pop-up that is up has to follow: that is the second value.
     */
    @Synchronized fun look(session: String?, all: List<Player>, waiting: List<Waiting>, now: Long): Pair<PlayerQueue, Boolean>? {
        if (session == null) return null
        fun fresh(at: Long?) = at != null && now - at < FRESH
        val rows = all.associateBy { it.game_id }; val start = session != id
        // Whoever is there when the LIVE begins, or when the app was restarted during it, has been there before.
        val before = if (start) waiting.filterNot { fresh(rows[it.id]?.added_at) } else last
        id = session; last = waiting; if (before == waiting) return null
        val done = before.filter { b -> rows[b.id]?.let { it.state == PlayerState.DONE && fresh(it.done_at) } == true }.mapTo(HashSet()) { it.id }
        // Those who came unnoticed stand there already, so that the news is only about the others.
        val q = PlayerQueue(waiting, before + waiting.filter { w -> before.none { it.id == w.id } && !fresh(rows[w.id]?.added_at) }, done)
        return q to q.changed
    }
    companion object { const val FRESH = 60_000L }
}

/**
 * Recognises a viewer who asks whose turn it is: "lepas ni sape", "bangggg saya bila", "sy no brp". Everything happens on
 * this device. Words are brought to one spelling first, then only what stands close together counts, in any order.
 */
object QueueQuestions {
    private const val LONGEST = 9
    private val SPELLINGS = mapOf(
        "siapa" to "siapa sape sapa saper sapo sp spe spa sapekah who", "bila" to "bila bile bl ble bilo when", "saya" to "saya sy aku ak sye saye sya kita kite me i my gua gue",
        "nombor" to "nombor nombo nmbr nmbor no number nomor num nom", "berapa" to "berapa brapa brp brape berape bape bapa apa ape", "giliran" to "giliran gilir giliranku turn queue barisan que",
        "next" to "next nxt seterusnya", "lepas" to "lepas lps lpas pas selepas slps", "lagi" to "lagi lg lagii", "tunggu" to "tunggu tggu tgu waiting wait menunggu", "main" to "main mainn play join masuk msuk",
        "orang" to "orang org", "lama" to "lama lame").flatMap { (word, all) -> all.split(' ').map { it to word } }.toMap()
    /** With one of these it is about something else, unless it asks for a person or a time. */
    private val OTHER = setOf("nak", "nk", "tournament", "custom", "rank", "makan")
    /** With one of these it is never about the turn: "sejak bila", "siapa tak masuk group". */
    private val NEVER = setOf("sejak", "x", "tak", "tk", "group", "gruop", "grup", "wasap", "whatsapp")
    private val MENTION = Regex("""@\S+"""); private val LONG = Regex("""(.)\1{2,}"""); private val SPLIT = Regex("""[^\p{L}\p{N}]+"""); private val LAST_TWICE = Regex("""(.)\1+$"""); private val ENDING = Regex("""(lah|la|kah|ke)$""")

    internal fun words(text: String): List<String> = java.text.Normalizer.normalize(PlayerCommands.clean(text).replace(MENTION, " "), java.text.Normalizer.Form.NFKC).lowercase().replace(LONG, "$1").split(SPLIT).filter { it.isNotEmpty() }
        .map { w -> SPELLINGS[w] ?: SPELLINGS[w.replace(LAST_TWICE, "$1")] ?: SPELLINGS[w.replace(ENDING, "")] ?: w }

    fun asks(text: String?): Boolean {
        if (text == null || text.length > 150 || text.trimStart().startsWith("!")) return false
        val w = words(text); if (w.isEmpty() || w.size > LONGEST || w.any { it in NEVER }) return false
        fun near(a: String, b: String, n: Int) = w.withIndex().any { (i, x) -> x == a && w.withIndex().any { (j, y) -> y == b && kotlin.math.abs(i - j) <= n } }
        if (w.any { it in OTHER } && "bila" !in w && "siapa" !in w) return false
        return near("siapa", "next", 3) || near("siapa", "lepas", 3) || near("siapa", "giliran", 3) || near("siapa", "main", 2) || near("saya", "bila", 2) && w.size <= 6 || near("bila", "giliran", 4) || near("bila", "main", 2) ||
            near("nombor", "berapa", 2) && ("saya" in w || w.size <= 3) || near("saya", "giliran", 2) || near("berapa", "orang", 2) && ("lagi" in w || "tunggu" in w) || near("lama", "lagi", 1) || w.size <= 2 && "giliran" in w || near("saya", "next", 2) && '?' in text
    }
}
