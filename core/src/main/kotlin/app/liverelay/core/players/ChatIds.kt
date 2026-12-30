package app.liverelay.core.players

import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.CanonicalEvent

/** Somebody who wrote a game ID in the chat without a command: a viewer who would like to play. */
data class ChatId(val gameId: String, val server: String?, val name: String, val avatar: String?, val text: String, val at: Long) {
    /** What the moderator has to write so that every LiveRelay on this LIVE puts this player on its list. */
    val command: String get() = listOfNotNull(PlayerCommands.ADD, name.ifEmpty { null }, gameId, server?.let { "($it)" }).joinToString(" ")
    val asPlayer get() = PlayerCommand.Add(name, gameId, server)
}

object ChatIds {
    private val DIGITS = Regex("""\d{7,15}""")
    /** "+60…", "2026-12-31", "31.12.2026" and "10.000.000" are long numbers too, but no IDs. */
    private val OTHER = Regex("""\+\s?\d|(?<!\d)(?:(?:19|20)\d\d[-./ ]\d{1,2}[-./ ]\d{1,2}|\d{1,2}[-./ ]\d{1,2}[-./ ](?:19|20)\d\d)(?!\d)|\d[.,]\d{3}""")

    /**
     * The ID in an ordinary comment. Stricter than what follows a command: only a long number counts, and none that
     * looks like a Malaysian or Indonesian phone number, which nobody should be handing around.
     */
    fun of(e: CanonicalEvent): ChatId? { val u = e.user ?: return null; return read(e.text ?: return null, plainName(u.nickname).ifEmpty { plainName(u.handle) }, u.avatar, e.serverTime) }
    /** The same for a message that came with a donation. */
    fun of(name: String, message: String, at: Long): ChatId? = read(message, plainName(name), null, at)

    private fun read(text: String, name: String, avatar: String?, at: Long): ChatId? {
        if (text.count(Char::isDigit) < 7 || OTHER.containsMatchIn(text) || PlayerCommands.parse(text).isNotEmpty() || Highlights.parse(text) != null) return null
        val p = PlayerCommands.read(text).firstOrNull { DIGITS.matches(it.gameId) } ?: return null
        if (p.gameId.startsWith("0") || p.gameId.length >= 10 && (p.gameId.startsWith("60") || p.gameId.startsWith("62"))) return null
        return ChatId(p.gameId, p.server, name, avatar, text.trim(), at)
    }

    /** A name that can stand between "!main" and the ID without being read as something else. */
    private fun plainName(s: String?): String = s.orEmpty().replace(Regex("""[!,;()\[\]]"""), " ").split(' ').filter { w -> w.isNotEmpty() && w.count(Char::isDigit) < 5 }.joinToString(" ").take(PlayerCommands.MAX_NAME).trim()
}
