package app.liverelay.core.alerts

import app.liverelay.core.model.CanonicalEvent

/** Only ScreenChat owns this index. Identity is independent of display names and badges. */
internal class ChatRepetitions {
    private data class Key(val user: String, val text: String, val stickers: List<String>, val game: Boolean)
    private data class Group(val line: String, val first: Long, val last: Long)
    private val groups = LinkedHashMap<Key, Group>()

    fun clear() = groups.clear()

    /** Returns the original line ID even after it has scrolled away. Repeats never extend a window. */
    fun original(event: CanonicalEvent, line: ChatLine): String? {
        if (!line.identified) return null
        val text = event.text.orEmpty()
        // A truncated prefix must never be taken as proof that the rest is the same.
        if (text.length > 512) return null
        val plain = text.trim().replace(spaces, " ").lowercase()
        val stickers = event.stickers.orEmpty().map { it.id.ifBlank { it.url.orEmpty() } }
        val game = if (stickers.isEmpty() && plain.any(Char::isDigit)) gameId(plain) else null
        val key = Key(line.userId, game ?: normalText(plain), stickers, game != null)
        val window = if (game != null) 30_000L else 5_000L
        val prior = groups[key]
        if (prior != null) {
            // Paired catch-up can arrive after the direct copy of a later message.
            val first = minOf(prior.first, line.at)
            val last = maxOf(prior.last, line.at)
            if (last - first < window) {
                groups[key] = prior.copy(first = first, last = last)
                return prior.line
            }
            if (line.at < prior.first) return null
            groups.remove(key)
        }
        groups[key] = Group(line.id, line.at, line.at)
        if (groups.size > 4096) groups.remove(groups.keys.first())
        return null
    }

    private fun normalText(text: String): String {
        val plain = text.replace("\uFE0F", "")
        // Only join spaces in a stretched shout ("BAN GGG"), never in normal sentences.
        if (shout.matches(plain) && stretched.containsMatchIn(plain)) {
            return stretched.replace(plain.replace(" ", ""), "$1")
        }
        if (plain.isNotEmpty() && Character.getType(plain.codePointAt(0)) == Character.OTHER_SYMBOL.toInt()) {
            // Repeated identical emoji, including modifiers and joined sequences.
            for (n in 1..minOf(plain.length / 2, 32)) {
                if (plain.length % n == 0 && plain.substring(0, n).repeat(plain.length / n) == plain)
                    return plain.substring(0, n)
            }
        }
        return plain
    }

    /** Recognise a single numeric ID with an optional server. Keep questions, corrections,
     * amounts, scores and other information out of the longer grouping window. */
    private fun gameId(text: String): String? {
        if ('?' in text || '？' in text) return null
        val body = text.trim(' ', '!', '.', ',')
        val suffix = server.find(body)
        val main = if (suffix == null) body else body.substring(0, suffix.range.first).trimEnd()
        val number = digits.find(main) ?: return null
        val words = (main.substring(0, number.range.first) + " " + main.substring(number.range.last + 1))
            .split(separators).filter { it.isNotEmpty() }
        if (words.any { it !in fillers }) return null
        val parts = number.value.split(' ')
        val bareServer = parts.size == 2 && parts[0].length >= 5 && parts[1].length in 3..6 && suffix == null
        val id = if (bareServer) parts[0] else parts.joinToString("")
        if (id.length !in 5..20) return null
        val zone = if (bareServer) parts[1] else suffix?.groupValues?.get(1).orEmpty()
        return "$id/$zone"
    }

    private companion object {
        val spaces = Regex("""\s+""")
        val shout = Regex("""[a-z ]{3,24}""")
        val stretched = Regex("""([a-z])\1{2,}""")
        val server = Regex("""(?:\(|\[|(?:server|svr|sv|zone)\s*[:=]?|/)\s*([0-9]{3,6})\s*[\])]?$""")
        val digits = Regex("""[0-9]+(?: [0-9]+)*""")
        val separators = Regex("""[ ,.:=#-]+""")
        val fillers = setOf("bang", "abang", "bro", "boss", "bos", "ni", "ini", "id", "uid", "game",
            "saya", "aku", "sy", "ku", "sya", "invite", "inv", "add", "jemput", "tolong", "pls", "please", "my")
    }
}

internal val ChatLine.identified get() = userId.isNotBlank() && userId != "0" && userId != "?"

/** Apply the cap before dropping the oldest row, so flooding cannot push the sole other viewer out. */
internal fun List<ChatLine>.fairSlots(): List<ChatLine> {
    if (size <= 2) return this
    val competing = any { a -> a.gift == null && any { b -> b.gift == null && b.userId != a.userId } }
    if (!competing) return takeLast(ScreenChat.LINES)
    val kept = ArrayList<ChatLine>(ScreenChat.LINES)
    for (i in indices.reversed()) {
        val row = this[i]
        if (row.gift == null && row.identified && kept.count { it.gift == null && it.userId == row.userId } >= 2) continue
        kept.add(row)
        if (kept.size == ScreenChat.LINES) break
    }
    kept.reverse()
    return kept
}
