package app.liverelay.core.alerts

import app.liverelay.core.model.*
import app.liverelay.core.players.PlayerCommands
import app.liverelay.core.store.LiveStore
import kotlinx.serialization.Serializable
import java.text.Normalizer

/** A line actually rendered by TikTok. It carries no account ID, role or permission. */
@Serializable data class WebChatLine(val index: Int, val name: String, val text: String)

/** A single Windows chat window, bound to one recording. Called serially, off the UI thread. */
class WebChatBackup(private val store: LiveStore, private val room: String) {
    private val session = store.sessionId(room)
    private val seen = LinkedHashSet<String>()
    private var high = -1
    private var previous = emptySet<String>()
    private val spaces = Regex("[\\s\\p{Z}]+")
    private val icons = Regex("""\[[^\[\]]{1,40}]""")
    private fun clean(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC)
        .replace(Regex("[\u200b\u200e\u200f\ufe0f]"), "").replace(spaces, " ").trim()

    data class Result(val added: List<CanonicalEvent>, val fresh: List<CanonicalEvent>)

    // Wait for direct messages before calling. DOM indices only identify rows in this window.
    fun accept(input: List<WebChatLine>, at: Long, received: Long): Result {
        val empty = Result(emptyList(), emptyList())
        val rows = input.takeLast(160).filter { it.index >= 0 && it.name.length in 1..100 &&
            it.text.length in 1..500 && it.name.isNotBlank() && it.text.isNotBlank() }.sortedBy { it.index }
        if (rows.isEmpty()) {
            previous = emptySet()
            return empty
        }
        val marks = rows.map { sha256("${it.index}|${it.name.length}|${it.name}|${it.text}").toHex() }
        val continuous = marks.any { it in previous }
        val oldHigh = high
        val pending = rows.indices.filter { marks[it] !in seen }.distinctBy { marks[it] }
        if (pending.isEmpty()) return empty
        val history = !continuous || pending.any { rows[it].index <= oldHigh } || pending.size > 12
        val recent = store.comments(room, if (history) 2000 else 300)
        val known = HashSet<Pair<String, String>>()
        for (event in recent) {
            val user = event.user ?: continue
            val text = event.text ?: continue
            if (!history && event.receivedAt < received - 15_000) continue
            val name = user.nickname?.let { if (event.key.startsWith("f:web:")) it.removeSuffix(" · Web") else it }
            for (alias in listOfNotNull(name, user.handle)) {
                val who = clean(alias)
                known.add(who to clean(text))
                if ('[' in text) known.add(who to clean(text.replace(icons, "")))
            }
        }
        val keys = rows.map { clean(it.name) to clean(it.text) }
        // Do not import an unanchored pre-roll (possibly another room after navigation).
        if (!continuous && keys.none { it in known }) {
            previous = emptySet()
            return empty
        }
        high = if (continuous) maxOf(high, rows.last().index) else rows.last().index
        previous = marks.toSet()
        seen.addAll(marks)
        while (seen.size > 4096) seen.remove(seen.first())
        val fresh = HashSet<String>()
        val missing = pending.mapNotNull { i ->
            val key = keys[i]
            if (key.first.isEmpty() || key.second.isEmpty() || key in known) return@mapNotNull null
            val text = rows[i].text.trim()
            if (text.startsWith("!") || text.startsWith("！") || PlayerCommands.parse(text).isNotEmpty()) return@mapNotNull null
            val prefix = if (history) "f:web:history:" else "f:web:live:"
            val id = prefix + sha256("$room|${marks[i]}|$received").toHex().take(32)
            val e = CanonicalEvent(key = id, keyKind = CanonicalEvent.FINGERPRINT, roomId = room,
                type = EventType.CHAT, serverTime = at, receivedAt = received, receivedBy = store.deviceId,
                user = EventUser(LiveStore.UNKNOWN_USER, nickname = key.first + " · Web"), text = text)
            if (!ScreenChat.eligible(e)) return@mapNotNull null
            if (!history && rows[i].index > oldHigh) fresh.add(id)
            e
        }
        val saved = store.restoreComments(session, missing, Provenance.IMPORT)
        return Result(saved, saved.filter { it.key in fresh })
    }
}
