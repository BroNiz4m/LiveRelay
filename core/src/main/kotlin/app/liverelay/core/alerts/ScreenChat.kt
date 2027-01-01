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
data class ChatLine(val id: String, val name: String, val avatar: String?, val text: String, val stickers: List<String> = emptyList(), val moderator: Boolean = false,
    val userId: String = "", val handle: String? = null, val badges: Badges = Badges(),
    val vip: Boolean = false, val special: Boolean = false) {
    val roles get() = buildList {
        if (special) add(ChatRole.GUEST)
        if (badges.superFan) add(ChatRole.SUPER)
        if (moderator || badges.moderator) add(ChatRole.MOD)
        if (vip) add(ChatRole.VIP)
        if (badges.subscriber) add(ChatRole.SUB)
        if (badges.fanLevel != null) add(ChatRole.FAN)
    }
}

/** Bind exact TikTok handles to IDs for this process. Never compare display names or command authors. */
internal class ChatVips {
    private val owners = mutableMapOf<Pair<String, String>, String>()
    fun apply(lines: List<ChatLine>, active: List<app.liverelay.core.players.Vip>): List<ChatLine> {
        val links = active.associate { vip ->
            val handle = vip.tiktok.ifBlank { vip.name }.trim().removePrefix("@").lowercase()
            (vip.id to handle) to handle
        }
        owners.keys.retainAll(links.keys)
        for ((key, handle) in links) {
            if (handle.isBlank() || key in owners) continue
            val user = lines.firstOrNull { it.handle.equals(handle, true) && it.userId.isNotBlank() }
            if (user != null) owners[key] = user.userId
        }
        return lines.map { it.copy(vip = it.userId in owners.values) }
    }
}

enum class ChatRole { GUEST, SUPER, MOD, VIP, SUB, FAN }

internal fun visibleName(name: String?): String? = name?.trim()?.takeIf { n ->
    n.codePoints().anyMatch { cp -> Character.isDefined(cp) && !Character.isIdentifierIgnorable(cp) &&
        !Character.isSpaceChar(cp) && !Character.isWhitespace(cp) && cp !in 0xFFF0..0xFFFB &&
        cp !in 0xFE00..0xFE0F && cp != 0x2800 && cp != 0x3164 && cp != 0x115F && cp != 0x1160 }
}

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

    private val seen = LinkedHashSet<String>()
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
    @Synchronized fun clear() { room = null; said.clear(); seen.clear(); _view.value = ChatView() }

    private fun line(e: CanonicalEvent): ChatLine? {
        // Commands are for LiveRelay, not for the streamer.
        val text = e.text.orEmpty().replace(SPACE, " ").trim(); if (!Highlights.usable(e) || text.startsWith("!") || text.startsWith("！") || PlayerCommands.parse(text).isNotEmpty()) return null
        val u = e.user!!; val stickers = e.stickers.orEmpty().mapNotNull { it.url }; val now = clock(); said.values.removeAll { now - it > SAME_AGAIN }
        if (!seen.add(e.key)) return null
        if (seen.size > 512) seen.remove(seen.first())
        // Distinct reactions can contain the same emoji or sticker.
        if (e.stickers.isNullOrEmpty() && text.any(Char::isLetterOrDigit) && !text.contains('\u20E3') && said.put("${u.id}\n${text.lowercase().ifEmpty { stickers.joinToString() }}", now) != null) return null
        return ChatLine(e.key, visibleName(u.nickname?.replace(SPACE, " ")) ?: visibleName(u.handle) ?: "Someone", u.avatar, text.take(200).dropLastWhile { it.isHighSurrogate() }, stickers.take(3), u.moderator, u.id, u.handle, u.badges)
    }
    companion object { const val LINES = 4; const val SAME_AGAIN = 60_000L; private val SPACE = Regex("""\s+""") }
}
