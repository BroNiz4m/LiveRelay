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
    val vip: Boolean = false, val special: Boolean = false,
    val at: Long = 0, val gift: ChatGift? = null, val repetitions: Int = 1, val expires: Long = Long.MAX_VALUE) {
    fun durationMs(): Long {
        val words = text.split(Regex("\\s+")).count { word -> word.any { it.isLetterOrDigit() } }
        return when { words <= 3 -> 5000L; words <= 8 -> 7000L; words <= 15 -> 10000L; else -> 12000L }
    }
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

data class ChatGift(val key: String, val name: String, val image: String?, val count: Long, val repeat: Int, val ended: Boolean)

/** What is on the screen. [folded]: only the bar, which says how many comments are [fresh] since then. */
data class ChatView(val lines: List<ChatLine> = emptyList(), val folded: Boolean = false, val fresh: Int = 0, val likes: Long? = null, val viewers: Long? = null, val count: Int = 0)

/**
 * The newest comments of a LIVE, for the streamer who sees a game instead of TikTok. A new one comes in at the bottom and
 * the UI expires its two compact rows independently from the anti-spam buffer. It listens also while it is not shown, so that it is never empty at first.
 */
class ScreenChat(private val clock: () -> Long = System::currentTimeMillis) {
    private val _view = MutableStateFlow(ChatView()); val view: StateFlow<ChatView> = _view
    private var room: String? = null
    private val seen = LinkedHashSet<String>()
    private val repeats = ChatRepetitions()
    private var groupedComments = 0
    private val painted = LinkedHashSet<String>()
    private var local = 0
    private var relayed = 0
    private var duplicate = 0
    private var commands = 0
    private var invalid = 0
    private var displayed = 0
    @Synchronized fun received(id: String) = id in seen
    @Synchronized fun rendered(ids: List<String>) {
        for (id in ids) if (id in seen && painted.add(id)) displayed++
        while (painted.size > 512) painted.remove(painted.first())
    }
    @Synchronized fun summary() = "Local $local · peer $relayed · drawn $displayed"
    @Synchronized fun skipped() = "Duplicate $duplicate · grouped $groupedComments · command $commands · invalid $invalid"

    @Synchronized fun offer(e: CanonicalEvent) {
        if (e.roomId != room) { clear(); room = e.roomId }
        val v = _view.value
        val counted = v.copy(likes = e.likeTotal ?: v.likes, viewers = e.viewers ?: v.viewers)
        _view.value = append(counted, e, false, true)
    }

    /** A peer can supplement the visible feed but cannot trigger notifications or moderator actions. */
    @Synchronized fun supplement(roomId: String, events: List<CanonicalEvent>, history: Boolean) {
        if (room != null && room != roomId) return
        room = roomId
        var v = _view.value
        for (e in events.sortedBy { it.serverTime }) if (e.roomId == roomId) v = append(v, e, true, !history)
        _view.value = v
    }

    private fun append(v: ChatView, e: CanonicalEvent, peer: Boolean, fresh: Boolean): ChatView {
        // Web history has a capture time only. Keep it in Full Chat without a new pop-up.
        if (e.key.startsWith("f:web:history:")) return v
        if (e.type != EventType.CHAT && e.type != EventType.GIFT) return v
        val item = line(e, peer) ?: return v
        val g = item.gift
        if (g != null) {
            val idx = v.lines.indexOfLast { it.gift?.key == g.key }
            if (idx >= 0) {
                val old = v.lines[idx]
                val prior = old.gift!!
                val grouped = e.gift?.groupId?.let { it != "0" && it.isNotBlank() } == true
                val restart = !grouped && (g.repeat < prior.repeat || prior.ended && !(g.ended && g.repeat == prior.repeat))
                if (item.at < old.at && !grouped) return v
                if (!restart) {
                    val next = prior.copy(count = maxOf(prior.count, g.count), repeat = maxOf(prior.repeat, g.repeat),
                        ended = prior.ended || g.ended, image = prior.image ?: g.image)
                    return v.copy(lines = v.lines.toMutableList().apply { set(idx, old.copy(gift = next, expires = if (fresh) clock() + item.durationMs() else old.expires)) })
                }
            }
        }
        if (g == null) {
            val original = repeats.original(e, item)
            if (original != null) {
                groupedComments++
                val index = v.lines.indexOfFirst { it.id == original }
                if (index < 0) return v
                val row = v.lines[index]
                return v.copy(lines = v.lines.toMutableList().apply {
                    set(index, row.copy(repetitions = row.repetitions + 1))
                })
            }
        }
        val start = if (fresh) clock() else minOf(clock(), item.at)
        val entries = v.lines + item.copy(expires = start + item.durationMs())
        val lines = (if (fresh) entries else entries.sortedBy { it.at }).fairSlots()
        return v.copy(lines = lines, count = v.count + 1, fresh = if (v.folded && fresh && lines.any { it.id == item.id }) v.fresh + 1 else v.fresh)
    }

    /** What was said before this app was there, oldest first. Counts as nothing new. */
    @Synchronized fun fill(roomId: String, before: List<CanonicalEvent>, likes: Long? = null, viewers: Long? = null) {
        if (roomId != room) { clear(); room = roomId }
        var v = _view.value
        for (event in before) if (event.roomId == roomId) v = append(v, event, false, false)
        _view.value = v.copy(likes = v.likes ?: likes, viewers = v.viewers ?: viewers)
    }
    @Synchronized fun fold(on: Boolean) { _view.value = _view.value.copy(folded = on, fresh = 0) }
    @Synchronized fun clear() { room = null; repeats.clear(); groupedComments = 0; seen.clear(); painted.clear(); local = 0; relayed = 0; duplicate = 0; commands = 0; invalid = 0; displayed = 0; _view.value = ChatView() }

    private fun line(e: CanonicalEvent, peer: Boolean): ChatLine? {
        val u = e.user
        if (u == null || (e.type == EventType.CHAT && e.text.isNullOrBlank() && e.stickers.isNullOrEmpty())) { invalid++; return null }
        if (!seen.add(e.key)) { duplicate++; return null }
        if (seen.size > 2048) seen.remove(seen.first())
        val text = e.text.orEmpty().replace(SPACE, " ").trim()
        if (e.type == EventType.CHAT && !eligible(e)) { commands++; return null }
        val row = makeLine(e, text.take(200).dropLastWhile { it.isHighSurrogate() }, clock()) ?: return null
        if (peer) relayed++ else local++
        return row
    }
    companion object {
        fun historyLine(e: CanonicalEvent): ChatLine? {
            if (e.type != EventType.GIFT && !eligible(e)) return null
            return makeLine(e, e.text.orEmpty(), e.serverTime)
        }
        private fun makeLine(e: CanonicalEvent, text: String, now: Long): ChatLine? {
            val u = e.user ?: return null
            val gift = if (e.type == EventType.GIFT) {
                val g = e.gift ?: return null
                ChatGift(e.streakKey ?: return null, g.name?.takeIf { it.isNotBlank() } ?: "Gift", g.icon,
                    g.repeatCount.toLong().coerceAtLeast(1) * g.sendSize, g.repeatCount, g.repeatEnd)
            } else null
            return ChatLine(e.key, visibleName(u.nickname?.replace(SPACE, " ")) ?: visibleName(u.handle) ?: "Someone",
                u.avatar, text, e.stickers.orEmpty().mapNotNull { it.url }.take(3),
                u.moderator, u.id, u.handle, u.badges, at = e.serverTime.takeIf { it > 0 } ?: now, gift = gift)
        }
        const val LINES = 4
        private val SPACE = Regex("""\s+""")
        fun eligible(e: CanonicalEvent) = Highlights.usable(e) && QueueRequest.parse(e.text) == null &&
            PlayerCommands.parse(e.text).none { it !is app.liverelay.core.players.PlayerCommand.Unclear }
    }

}
