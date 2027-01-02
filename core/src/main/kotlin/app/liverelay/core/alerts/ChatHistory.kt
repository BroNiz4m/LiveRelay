package app.liverelay.core.alerts

import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** One controller per open panel. Edge requests refer to the page that was actually laid out. */
class ChatReader {
    internal data class Request(val edge: Long, val older: Boolean)
    internal val request = MutableStateFlow<Request?>(null)
    @Volatile internal var following = true
    fun follow(value: Boolean) { following = value }
    fun older(page: ChatPage) { if (page.before != null) request.value = Request(page.before, true) }
    fun newer(page: ChatPage) { if (page.after != null) request.value = Request(page.after, false) }
    fun latest() { following = true; request.value = Request(-1, false) }
}

data class ChatPage(val rows: List<ChatLine>, val before: Long? = null, val after: Long? = null,
                    val arrivals: Long = 0, val jump: Int = 0)

/** Keyset pagination. Only keep a few pages in memory, including while the reader is away from LIVE. */
internal class ChatHistory(private val store: LiveStore, private val session: String) {
    private data class Item(val seq: Long, val row: ChatLine, val grouped: Boolean)
    private val items = ArrayList<Item>()
    private var low = 0L
    private var high = 0L
    private var head = 0L
    private var arrivals = 0L
    private var jump = 0
    private var started = false
    private val recentGifts = object : LinkedHashMap<String, ChatGift>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChatGift>?) = size > 512
    }

    private fun item(seq: Long, event: CanonicalEvent): Item? {
        val row = ScreenChat.historyLine(event) ?: return null
        return Item(seq, row, event.gift?.groupId?.let { it != "0" && it.isNotBlank() } == true)
    }

    private fun restart(grouped: Boolean, gift: ChatGift, prior: ChatGift) = !grouped &&
        (gift.repeat < prior.repeat || prior.ended && !(gift.ended && gift.repeat == prior.repeat))

    private fun count(item: Item) {
        val gift = item.row.gift
        if (gift != null) {
            val prior = recentGifts.put(gift.key, gift)
            if (prior != null && !restart(item.grouped, gift, prior)) return
        }
        arrivals++
    }

    // Hundreds of updates to one streak must not fill both ends of the window and evict
    // the comment being read. Keep the latest update of each burst before trimming.
    private fun compactBursts() {
        if (items.size <= KEEP) return
        val last = HashMap<String, Item>()
        val redundant = HashSet<Long>()
        for (item in items) {
            val gift = item.row.gift ?: continue
            val prior = last.put(gift.key, item) ?: continue
            if (!restart(item.grouped, gift, prior.row.gift!!)) redundant.add(prior.seq)
        }
        if (redundant.isNotEmpty()) items.removeAll { it.seq in redundant }
    }

    private suspend fun older() {
        do {
            currentCoroutineContext().ensureActive()
            val page = store.fullChatBefore(session, low, PAGE)
            low = if (page.size < PAGE) 0L else page.last().first
            val valid = page.asReversed().mapNotNull { (seq, event) -> item(seq, event) }
            items.addAll(0, valid)
        } while (low > 0 && valid.isEmpty())
        compactBursts()
        if (items.size > KEEP) {
            items.subList(KEEP, items.size).clear()
            high = items.last().seq
        }
    }

    private fun append(batch: List<Item>) {
        items.addAll(batch)
        compactBursts()
        if (items.size > KEEP) {
            items.subList(0, items.size - KEEP).clear()
            low = items.first().seq
        }
    }

    suspend fun update(reader: ChatReader): Boolean {
        val request = reader.request.getAndUpdate { null }
        if (!started || request?.edge == -1L) {
            if (started) jump++
            started = true
            items.clear()
            recentGifts.clear()
            head = store.chatHead()
            high = head
            low = head + 1
            older()
            items.forEach(::count)
            arrivals = 0
            return true
        }
        var changed = false
        if (request?.older == true && request.edge == low && low > 0) {
            older()
            changed = true
        } else if (request?.older == false && request.edge == high && high < head) {
            do {
                currentCoroutineContext().ensureActive()
                val page = store.fullChatAfter(session, high, PAGE).takeWhile { it.first <= head }
                high = if (page.size < PAGE) head else page.last().first
                val valid = page.mapNotNull { (seq, event) -> item(seq, event) }
                append(valid)
            } while (high < head && valid.isEmpty())
            changed = true
        }
        // A fixed upper bound prevents a busy room from starving the first frame or a scroll request.
        val end = store.chatHead()
        while (head < end) {
            currentCoroutineContext().ensureActive()
            val page = store.fullChatAfter(session, head, PAGE).takeWhile { it.first <= end }
            val valid = page.mapNotNull { (seq, event) -> item(seq, event) }
            val attached = high == head && (reader.following || items.size + valid.size <= KEEP)
            head = if (page.size < PAGE) end else page.last().first
            valid.forEach(::count)
            if (attached) {
                append(valid)
                high = head
            }
            changed = changed || valid.isNotEmpty()
        }
        return changed
    }

    fun page(): ChatPage {
        val lines = ArrayList<ChatLine>(items.size)
        val gifts = HashMap<String, Int>()
        for (item in items) {
            val row = item.row
            val gift = row.gift
            val index = gift?.let { gifts[it.key] }
            val prior = index?.let { lines[it].gift }
            if (gift == null || index == null || prior == null || restart(item.grouped, gift, prior)) {
                if (gift != null) gifts[gift.key] = lines.size
                lines.add(row)
            } else if (gift.count >= prior.count) {
                lines[index] = row.copy(id = lines[index].id)
            }
        }
        return ChatPage(lines, low.takeIf { it > 0 }, high.takeIf { it < head }, arrivals, jump)
    }

    companion object {
        const val PAGE = 96L
        const val KEEP = 512
    }
}
