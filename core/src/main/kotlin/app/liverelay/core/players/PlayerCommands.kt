package app.liverelay.core.players

/** What a moderator asked for in one comment. */
sealed interface PlayerCommand {
    data class Add(val name: String, val gameId: String, val server: String? = null) : PlayerCommand
    /** By ID; [name] is everything after the command, for a comment that names the player instead. */
    data class Remove(val gameId: String?, val name: String) : PlayerCommand
    /** The command is there, but nothing that could be an ID. */
    data object Unclear : PlayerCommand
}

/**
 * Reads "!main Akim 737373737 (1234)" and "!buang 737373737" in all the ways people write them in a hurry: with or
 * without brackets, the ID first, spaces inside the ID, several players in one comment. An ID stays text, so a zero
 * at its beginning is kept.
 */
object PlayerCommands {
    const val ADD = "!main"; const val REMOVE = "!buang"
    const val MAX_NAME = 40
    // Written for the expression engines of both Java and Android: a class never begins with "[:", which Android reads differently.
    private val WORD = Regex("""(?:^|(?<=\s))!\s?(main|mod|player|buang|remove)(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val REMOVE_WORDS = setOf("buang", "remove")

    fun parse(text: String?): List<PlayerCommand> {
        if (text == null || '!' !in text && '\uFF01' !in text) return emptyList()
        val t = clean(text); val hits = WORD.findAll(t).toList(); if (hits.isEmpty()) return emptyList()
        // Answering someone's comment puts their name first: "@Akim !main 737373737".
        val mention = t.substring(0, hits[0].range.first).trim().takeIf { it.startsWith("@") }?.let(::tidy)
        return hits.flatMapIndexed { i, h ->
            val rest = t.substring(h.range.last + 1, hits.getOrNull(i + 1)?.range?.first ?: t.length)
            if (h.groupValues[1].lowercase() in REMOVE_WORDS) removals(rest) else read(rest).map { if (i == 0 && mention != null && it.name.isEmpty()) it.copy(name = mention) else it }.ifEmpty { listOf(PlayerCommand.Unclear) }
        }
    }

    /** The players in a text without a command, as typed into the app by hand. */
    fun read(text: String): List<PlayerCommand.Add> = split(clean(text)).mapNotNull(::one)

    private fun removals(rest: String): List<PlayerCommand> {
        val parts = rest.split(',', ';', '\n').filter { it.isNotBlank() }
        val each = if (parts.size > 1 && parts.all { one(it) != null }) parts else listOf(rest)
        return each.map { p -> val f = one(p); val name = tidy(p); if (f == null && name.isEmpty()) PlayerCommand.Unclear else PlayerCommand.Remove(f?.gameId, name) }
    }

    /** Several players in one comment, but only when every part is a player of its own: "Akim, 737373737" is one. */
    private fun split(s: String): List<String> {
        val parts = s.split(',', ';', '\n').filter { it.isNotBlank() }
        val whole = parts.size > 1 && parts.all { p -> one(p)?.let { it.name.isNotEmpty() && it.name.any(Char::isLetter) || it.gameId.length >= 7 } == true }
        return if (whole) parts else listOf(parts.joinToString(" "))
    }

    // ------------------------------------------------------------------ one player

    private const val ALONE_BEFORE = """(?<![\p{L}\p{N}])"""; private const val ALONE_AFTER = """(?![\p{L}\p{N}])"""
    private val NUMBER = Regex("""$ALONE_BEFORE\d{5,20}$ALONE_AFTER""")
    private val SPACED = Regex("""$ALONE_BEFORE\d{2,4}(?:[ .-]\d{1,4}){2,4}$ALONE_AFTER""")
    private val GLUED = Regex("""(?<!\d)\d{7,20}(?!\d)""")
    private val BRACKETED = Regex("""[(\[]\s*([^\s()\[\]]{3,30})\s*[)\]]""")
    private val WORDS = Regex("""\S+""")
    private val SERVER = Regex("""^[\s)\]]*[(\[/|:.-]?\s*(?:(?:server|svr|sv|zone|s)\s*[=.:]?\s*)?(\d{3,6})$ALONE_AFTER\s*[)\]]?""", RegexOption.IGNORE_CASE)
    private val ID_LABEL = Regex("""(?:^|(?<=[\s(\[]))(?:game\s*|user\s*)?u?id\s*[=.#:-]*\s*$""", RegexOption.IGNORE_CASE)
    private val NAME_LABEL = Regex("""^(?:nama|name|nick|ign)\s*[=:]\s*""", RegexOption.IGNORE_CASE)

    private fun one(s: String): PlayerCommand.Add? {
        val spaced = SPACED.findAll(s).map { it.range to it.value.filter(Char::isDigit) }.filter { it.second.length >= 7 }
        val number = (NUMBER.findAll(s).map { it.range to it.value } + spaced).maxByOrNull { it.second.length } ?: GLUED.find(s)?.let { it.range to it.value }
        if (number != null) {
            val after = s.substring(number.first.last + 1); val server = SERVER.find(after)
            return PlayerCommand.Add(name(s.substring(0, number.first.first), if (server == null) after else after.substring(server.range.last + 1)), number.second, server?.groupValues?.get(1))
        }
        // Not every game has numbers for IDs: "Akim (akim.99)", "Akim #2PP0LVQ".
        val word = BRACKETED.findAll(s).lastOrNull()?.let { it.range to it.groupValues[1] }
            ?: WORDS.findAll(s).map { it.range to it.value.trim('(', ')', '[', ']', ':') }.lastOrNull { (_, w) -> w.length in 4..30 && (w.any(Char::isDigit) || w.startsWith("#")) && w.any(Char::isLetterOrDigit) }
            ?: return null
        return PlayerCommand.Add(name(s.substring(0, word.first.first), s.substring(word.first.last + 1)), word.second, null)
    }

    private fun name(before: String, after: String) = tidy(before.replace(ID_LABEL, "")).ifEmpty { tidy(after) }

    private fun tidy(s: String): String {
        val t = s.replace(Regex("""\s+"""), " ").trim().trim(*EDGES).replace(NAME_LABEL, "").trim(*EDGES)
        return if (t.length <= MAX_NAME) t else t.take(if (t[MAX_NAME - 1].isHighSurrogate()) MAX_NAME - 1 else MAX_NAME).trim()
    }
    private val EDGES = " ()[]{}<>:;,|/\\-=@#\"'".toCharArray()

    /** Digits of every script become 0-9; marks nobody sees go, except the one that joins emoji. */
    internal fun clean(s: String) = buildString(s.length) {
        for (c in s) when {
            c == '\uFF01' -> append('!')
            c.isDigit() -> append('0' + Character.digit(c, 10))
            c == '\u00A0' || c == '\t' || c == '\r' -> append(' ')
            c != '\u200D' && Character.getType(c) == Character.FORMAT.toInt() -> {}
            else -> append(c)
        }
    }
}
