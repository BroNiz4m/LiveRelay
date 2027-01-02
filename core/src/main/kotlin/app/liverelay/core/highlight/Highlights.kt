package app.liverelay.core.highlight

import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType
import app.liverelay.core.model.EventUser
import app.liverelay.core.players.PlayerCommands
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/** What a moderator wants to happen to the comment on the streamer's screen. */
sealed interface HighlightCommand {
    /** The text on both sides of the command. Answering a comment in TikTok puts the name first: "@Razlan !show mvp". */
    data class Show(val before: String, val after: String) : HighlightCommand
    data object Hide : HighlightCommand
}

/** The last command: which comment it meant, or null when there was none like that. */
data class Highlighted(val roomId: String, val by: EventUser, val said: String, val comment: CanonicalEvent?, val at: Long)

/**
 * Finds the comment that "!show" means. The streamer's phone and the moderator's computer read the same chat, so the
 * chat itself carries the request: nothing has to be paired. When in doubt nothing is shown, because a wrong comment
 * on the screen of a running LIVE is worse than none.
 */
object Highlights {
    const val SHOW = "!show"; const val HIDE = "!hide"
    /** How many comments are read at first, and how many when the comment is not among them: in a fast chat 2,000 pass in a minute or two. */
    const val LOOK_BACK = 2_000L; const val LOOK_FURTHER = 20_000L
    private const val MIN_CODE = 4; private const val MAX_CODE = 8
    private val WORD = Regex("""!\s?(show|hide)(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val SPACE = Regex("""\s+"""); private val CODE = Regex("""\d{$MIN_CODE,$MAX_CODE}""")
    /** Allow extra digits for arrivals during the next two minutes. Ambiguous codes never select a winner. */
    private const val CODE_LASTS = 120_000L; private const val RISK = 700.0

    fun parse(text: String?): HighlightCommand? {
        if (text == null || '!' !in text && '\uFF01' !in text) return null
        val t = PlayerCommands.clean(text); val hit = WORD.find(t) ?: return null
        return if (hit.groupValues[1].lowercase() == "hide") HighlightCommand.Hide else HighlightCommand.Show(t.substring(0, hit.range.first).trim(), t.substring(hit.range.last + 1).trim())
    }

    /** [comments]: newest first, none written after the command. */
    fun find(c: HighlightCommand.Show, comments: List<CanonicalEvent>): CanonicalEvent? {
        val all = comments.filter(::usable); val said = plain("${c.before} ${c.after}").removePrefix("@").trim(); if (said.isEmpty()) return null
        // Words around a code change nothing: TikTok may hold back the same comment sent twice, "!show 8078 lagi" is another one.
        coded(c)?.let { return resolve(it, all) }
        // The longest name wins: "razlan" may be somebody else than "razlan putra jaya".
        val length = all.maxOfOrNull { e -> names(e.user!!).filter { begins(said, it) }.maxOfOrNull { it.length } ?: 0 } ?: 0
        if (length > 0) return pick(all.filter { e -> names(e.user!!).any { it.length == length && begins(said, it) } }, said.substring(length))
        // Only the beginning of a name, typed by hand. It counts when it can be one person only.
        val words = said.split(' ')
        for (n in words.size downTo 1) {
            val start = words.take(n).joinToString(" "); if (start.length < 3) return null
            val theirs = all.filter { e -> names(e.user!!).any { begins(it, start) } }
            if (theirs.isNotEmpty()) return if (theirs.distinctBy { it.user!!.id }.size == 1) pick(theirs, words.drop(n).joinToString(" ")) else null
        }
        return null
    }

    fun usesCode(c: HighlightCommand.Show) = coded(c) != null

    private fun resolve(prefix: String, events: List<CanonicalEvent>): CanonicalEvent? {
        var match: CanonicalEvent? = null
        for (e in events) if (code(e).startsWith(prefix)) {
            if (match == null) match = e
            else if (match.user?.id != e.user?.id || match.text?.trim() != e.text?.trim() || match.stickers != e.stickers) return null
        }
        return match
    }

    /** The code in "!show 8078", "!show 8078 lagi" and "8078 !show"; none when a person is named before the command. */
    private fun coded(c: HighlightCommand.Show): String? = (if (c.before.isBlank()) plain(c.after).substringBefore(' ') else plain(c.before).takeIf { c.after.isBlank() })?.takeIf { CODE.matches(it) }

    /** The newest, or the newest with these words in it. */
    private fun pick(theirs: List<CanonicalEvent>, rest: String): CanonicalEvent? {
        val words = rest.trim(' ', ':', ',', '.', '"', '\'', '“', '”'); if (words.isEmpty()) return theirs.firstOrNull()
        val each = words.split(' ')
        return theirs.firstOrNull { words in plain(it.text.orEmpty()) } ?: theirs.firstOrNull { e -> plain(e.text.orEmpty()).let { t -> each.all { it in t } } } ?: each[0].takeIf { CODE.matches(it) }?.let { w -> resolve(w, theirs) }
    }

    /** A number for exactly this comment, the same in every app that saw it: made of who wrote it and what it says. */
    fun code(e: CanonicalEvent): String {
        // Only a comment without words is known by its stickers, so that the number of every other one stays what older versions say.
        val said = e.text.orEmpty().trim().ifEmpty { e.stickers?.joinToString(",", "sticker:") { it.id }.orEmpty() }
        val h = MessageDigest.getInstance("SHA-256").digest("${e.user?.id}\n$said".toByteArray())
        return ((0 until 7).fold(0L) { n, i -> (n shl 8) or (h[i].toLong() and 0xff) } % 100_000_000L).toString().padStart(MAX_CODE, '0')
    }
    /** Disambiguate against the whole lookup window, including older comments. */
    fun shortCode(e: CanonicalEvent, comments: List<CanonicalEvent>): String {
        val full = code(e)
        var length = enough(comments)
        for (other in comments) {
            if (other.key == e.key || !usable(other)) continue
            val candidate = code(other)
            if (candidate != full) while (length < MAX_CODE && candidate.startsWith(full.take(length))) length++
        }
        return full.take(length)
    }

    /** The faster the chat, the more digits: of 10,000 four-digit codes one is soon used by a newer comment. */
    private fun enough(comments: List<CanonicalEvent>): Int {
        val now = comments.firstOrNull()?.serverTime ?: return MIN_CODE; val last = comments.takeWhile { now - it.serverTime < 60_000 }
        val coming = if (last.size < 20) 0.0 else last.size.toDouble() / (now - last.last().serverTime).coerceAtLeast(1_000) * CODE_LASTS
        var n = MIN_CODE; while (n < MAX_CODE && coming * RISK > Math.pow(10.0, n.toDouble())) n++; return n
    }

    fun usable(e: CanonicalEvent) = e.type == EventType.CHAT && e.user != null && (!e.text.isNullOrBlank() || !e.stickers.isNullOrEmpty()) && parse(e.text) == null
    private fun plain(s: String) = PlayerCommands.clean(s).replace(SPACE, " ").trim().lowercase()
    private fun names(u: EventUser) = listOfNotNull(u.nickname, u.handle).map(::plain).filter { it.isNotEmpty() }
    private fun begins(text: String, name: String) = text.startsWith(name) && (text.length == name.length || !text[name.length].isLetterOrDigit())
}

/** One comment as it is drawn. */
data class CommentCard(val id: String, val name: String, val avatar: String?, val text: String, val simulated: Boolean = false, val stickers: List<String> = emptyList())

/** Shows one comment at a time. Those asked for in the chat take turns; one chosen with the button comes at once. */
class CommentBoard(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile var seconds = 8
    private val waiting = ArrayDeque<CommentCard>(); private var since = 0L
    private val _card = MutableStateFlow<CommentCard?>(null)
    val card: StateFlow<CommentCard?> = _card

    @Synchronized fun show(c: CommentCard, now: Boolean = false) {
        if (_card.value?.id == c.id) { since = clock(); return }
        waiting.removeAll { it.id == c.id }; if (now) { since = clock(); _card.value = c; return }
        waiting.addLast(c); while (waiting.size > MAX_WAITING) waiting.removeFirst()
        if (_card.value == null) next()
    }
    /** Takes away the comment on screen, or only [id] if that is still the one. */
    @Synchronized fun close(id: String? = null) { if (_card.value != null && (id == null || _card.value?.id == id)) next() }
    @Synchronized fun clear() { waiting.clear(); _card.value = null }
    /** Call a few times a second while there is a card. */
    @Synchronized fun tick() { if (_card.value != null && clock() - since >= seconds * 1000L) next() }
    private fun next() { since = clock(); _card.value = waiting.removeFirstOrNull() }
    companion object { const val MAX_WAITING = 5 }
}
