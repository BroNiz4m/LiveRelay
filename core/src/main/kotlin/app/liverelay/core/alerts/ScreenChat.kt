package app.liverelay.core.alerts

import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.*
import app.liverelay.core.players.PlayerCommands
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** Where the comments stand on the streamer's screen and how they look. A place is that of the small bar above them. */
@Serializable
data class ChatConfig(val upright: PopupPlace = PopupPlace(0.02f, 0.6f), val sideways: PopupPlace = PopupPlace(0.02f, 0.36f), val size: PopupSize = PopupSize.MEDIUM, /** 0 is clear glass, 60 the darkest. */ val smoke: Int = 22) {
    fun place(wide: Boolean) = if (wide) sideways else upright
    fun with(wide: Boolean, p: PopupPlace) = if (wide) copy(sideways = p) else copy(upright = p)
}

/** One comment, cut down to what fits into a line. */
data class ChatLine(val id: String, val name: String, val avatar: String?, val text: String, val stickers: List<String> = emptyList(), val moderator: Boolean = false)

/** What is on the screen. [folded]: only the bar, which says how many comments are [fresh] since then. */
data class ChatView(val lines: List<ChatLine> = emptyList(), val folded: Boolean = false, val fresh: Int = 0, val likes: Long? = null, val viewers: Long? = null)

/**
 * The newest comments of a LIVE, for the streamer who sees a game instead of TikTok. A new one comes in at the bottom and
 * the topmost goes; nothing fades by itself. It listens also while it is not shown, so that it is never empty at first.
 */
class ScreenChat(private val clock: () -> Long = System::currentTimeMillis) {
    private val _view = MutableStateFlow(ChatView()); val view: StateFlow<ChatView> = _view
    private var room: String? = null
    /** Who said what, and when: the same again within a minute is left out. */
    private val said = LinkedHashMap<String, Long>()

    @Synchronized fun offer(e: CanonicalEvent) {
        if (e.roomId != room) { clear(); room = e.roomId }
        val v = _view.value; val counted = v.copy(likes = e.likeTotal ?: v.likes, viewers = e.viewers ?: v.viewers); val line = if (e.type == EventType.CHAT) line(e) else null
        _view.value = if (line == null) counted else counted.copy(lines = (v.lines + line).takeLast(LINES), fresh = if (v.folded) v.fresh + 1 else 0)
    }
    /** What was said before this app was there, oldest first. Counts as nothing new. */
    @Synchronized fun fill(roomId: String, before: List<CanonicalEvent>, likes: Long? = null, viewers: Long? = null) {
        if (roomId != room) { clear(); room = roomId }; val v = _view.value
        _view.value = v.copy(lines = (before.mapNotNull(::line) + v.lines).takeLast(LINES), likes = v.likes ?: likes, viewers = v.viewers ?: viewers)
    }
    @Synchronized fun fold(on: Boolean) { _view.value = _view.value.copy(folded = on, fresh = 0) }
    @Synchronized fun clear() { room = null; said.clear(); _view.value = ChatView() }

    private fun line(e: CanonicalEvent): ChatLine? {
        // Commands are for LiveRelay, not for the streamer.
        val text = e.text.orEmpty().replace(SPACE, " ").trim(); if (!Highlights.usable(e) || text.startsWith("!") || text.startsWith("！") || PlayerCommands.parse(text).isNotEmpty()) return null
        val u = e.user!!; val stickers = e.stickers.orEmpty().mapNotNull { it.url }; val now = clock(); said.values.removeAll { now - it > SAME_AGAIN }
        if (said.put("${u.id}\n${text.lowercase().ifEmpty { stickers.joinToString() }}", now) != null) return null
        return ChatLine(e.key, u.nickname?.replace(SPACE, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: u.handle ?: "Someone", u.avatar, text.take(200), stickers.take(3), u.moderator)
    }
    companion object { const val LINES = 4; const val SAME_AGAIN = 60_000L; private val SPACE = Regex("""\s+""") }
}
