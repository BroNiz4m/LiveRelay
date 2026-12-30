package app.liverelay.core.alerts

import app.liverelay.core.donations.DonationLook
import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** [needsSound]: stays off until the streamer adds a sound of their own. [silent]: a pop-up only, never a sound. */
/** [silent]: not among the alerts of the LIVE itself. Players, donations and special guests have their own place in the settings. */
enum class AlertKind(val label: String, val needsSound: Boolean = false, val silent: Boolean = false) {
    FOLLOW("Follows"), GIFT("Gifts"), BIG_GIFT("Big gifts"), SUBSCRIBE("Subscribers", true), SUPER_FAN("Super Fans", true), PLAYER("Players", silent = true), DONATION("Donations", silent = true),
    /** Somebody from the list of special guests is here. */
    GUEST("Special guests", silent = true);
    val isGift get() = this == GIFT || this == BIG_GIFT
}

/** [sound] is "file:<path>", or empty for none: LiveRelay has no sounds of its own. */
@Serializable
data class AlertRule(val enabled: Boolean = true, val sound: String = "", val volume: Int = 80, val popup: Boolean = true, val vibrate: Boolean = false)

/** One gift with its own sound. */
@Serializable
data class GiftRule(val giftName: String = "", val rule: AlertRule = AlertRule())

/** Where the pop-ups are, as a share of the free space: 0,0 is the top left corner and 1,1 the bottom right one. */
@Serializable
data class PopupPlace(val x: Float = 0.5f, val y: Float = 0f)
@Serializable enum class PopupSize(val label: String, val scale: Float) { SMALL("Small", 0.85f), MEDIUM("Medium", 1f), LARGE("Large", 1.2f) }

@Serializable
data class PopupConfig(
    val enabled: Boolean = true, val upright: PopupPlace = PopupPlace(), val sideways: PopupPlace = PopupPlace(),
    val size: PopupSize = PopupSize.MEDIUM, val seconds: Int = 3, val opacity: Int = 80,
) {
    fun place(wide: Boolean) = if (wide) sideways else upright
    fun with(wide: Boolean, p: PopupPlace) = if (wide) copy(sideways = p) else copy(upright = p)
}

/** The comment a moderator highlights. Its place is how far down it stands: 0 is the top, 1 the bottom. */
@Serializable
data class CommentConfig(val enabled: Boolean = true, val seconds: Int = 8, val upright: Float = 0.5f, val sideways: Float = 0.5f) { fun place(wide: Boolean) = if (wide) sideways else upright }

@Serializable
data class AlertConfig(
    val enabled: Boolean = true,
    /** Gifts worth less are not announced. A streak is announced once it reaches this value. */
    val minGiftCoins: Int = 0,
    /** From this value on a person's gifts count as a big gift. */
    val bigGiftCoins: Int = 1000,
    val follow: AlertRule = AlertRule(), val gift: AlertRule = AlertRule(), val bigGift: AlertRule = AlertRule(),
    val subscribe: AlertRule = AlertRule(enabled = false), val superFan: AlertRule = AlertRule(enabled = false),
    val player: AlertRule = AlertRule(), val giftRules: List<GiftRule> = emptyList(), val popup: PopupConfig = PopupConfig(),
    val comment: CommentConfig = CommentConfig(),
    /** Donations through Sociabuzz. */
    val donation: AlertRule = AlertRule(), val donations: DonationLook = DonationLook(),
    /** Special guests. In silence until the streamer adds a sound. */
    val guest: AlertRule = AlertRule(),
) {
    fun rule(k: AlertKind) = when (k) { AlertKind.FOLLOW -> follow; AlertKind.GIFT -> gift; AlertKind.BIG_GIFT -> bigGift; AlertKind.SUBSCRIBE -> subscribe; AlertKind.SUPER_FAN -> superFan; AlertKind.PLAYER -> player; AlertKind.DONATION -> donation; AlertKind.GUEST -> guest }
    fun with(k: AlertKind, r: AlertRule) = when (k) { AlertKind.FOLLOW -> copy(follow = r); AlertKind.GIFT -> copy(gift = r); AlertKind.BIG_GIFT -> copy(bigGift = r); AlertKind.SUBSCRIBE -> copy(subscribe = r); AlertKind.SUPER_FAN -> copy(superFan = r); AlertKind.PLAYER -> copy(player = r); AlertKind.DONATION -> copy(donation = r); AlertKind.GUEST -> copy(guest = r) }
    /** Choosing a sound switches on the alerts that wait for one; taking it away switches them off again. */
    fun withSound(k: AlertKind, sound: String) = with(k, rule(k).let { it.copy(sound = sound, enabled = if (k.needsSound) sound.isNotEmpty() else it.enabled) })
    fun isOn(k: AlertKind) = rule(k).let { it.enabled && (!k.needsSound || it.sound.isNotEmpty()) }
    private fun sounds(f: (String) -> String) = AlertKind.entries.fold(copy(giftRules = giftRules.map { it.copy(rule = it.rule.copy(sound = f(it.rule.sound))) })) { c, k -> f(c.rule(k).sound).let { s -> if (s == c.rule(k).sound) c else c.withSound(k, s) } }
    fun withoutSound(sound: String) = sounds { if (it == sound) "" else it }
    /** Settings saved by version 1.1 and older may name built-in tones, which no longer exist, or gift rules without a gift. */
    fun cleaned() = sounds { if (it.startsWith("file:")) it else "" }.let { c -> c.copy(giftRules = c.giftRules.filter { it.giftName.isNotBlank() }) }
}

data class GiftLine(val id: String, val name: String, val icon: String?, val count: Long, val coins: Int?) { val value: Long? get() = coins?.let { it * count } }

/** One pop-up: one person. [others] is how many more people it stands for when a rush is too big to show everyone. */
data class AlertCard(val id: String, val kind: AlertKind, val name: String, val avatar: String?, val gifts: List<GiftLine> = emptyList(), val others: Int = 0, val simulated: Boolean = false,
    /** Of a special guest: TikTok reported the join. Otherwise we only know that they are here. */
    val joined: Boolean = true)

/** One sound to play now. */
data class SoundJob(val kind: AlertKind, val sound: String, val volume: Int, val vibrate: Boolean, val eventKey: String?, internal val at: Long = 0, internal val order: Long = 0)

enum class AlertOutcome { PLAYED, SHOWN, SUPPRESSED_DISABLED, SUPPRESSED_COOLDOWN, MERGED, SKIPPED_LATE, SKIPPED_RECOVERED, FAILED }

/**
 * Decides which pop-ups are up and which sounds play. Platform code feeds live events in, calls [tick] while [active],
 * draws [cards] and plays what [nextSound] returns, one at a time.
 *
 * Every person gets a pop-up and a sound of their own, and no sound twice: a gift streak is one pop-up whose number
 * rises and one sound at its first gift. When more people come than there are places, they take turns.
 */
class AlertEngine(
    private var config: AlertConfig, private val clock: () -> Long = System::currentTimeMillis, private val slots: () -> Int = { 3 },
    private val onOutcome: (AlertKind, String?, AlertOutcome, String) -> Unit = { _, _, _, _ -> },
) {
    private class Streak(var count: Long = 0, var told: Long = 0, var ended: Boolean = false, var logged: Boolean = false, val played: MutableSet<String> = HashSet())
    private class Entry(val id: String, var kind: AlertKind, var name: String, var avatar: String?, var eventKey: String?, var popup: Boolean, val arrived: Long, val order: Long) {
        val gifts = LinkedHashMap<String, GiftLine>(); val played = HashSet<String>(); val pending = ArrayList<SoundJob>()
        var shownAt = 0L; var lastAt = arrived; var seen = false; var others = 0; var logged = false; var joined = true
        val up get() = shownAt > 0; val value get() = gifts.values.sumOf { it.value ?: 0L }
        fun card() = AlertCard(id, kind, name, avatar, gifts.values.sortedByDescending { it.value ?: 0L }, others, joined = joined)
    }
    private val entries = LinkedHashMap<String, Entry>()
    private val queue = ArrayList<SoundJob>()
    private val streaks = object : LinkedHashMap<String, Streak>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Streak>?) = size > 5000 }
    private val followed = HashSet<String>()
    private val thanked = HashMap<String, Long>()
    private var room: String? = null
    private var order = 0L

    private val _cards = MutableStateFlow<List<AlertCard>>(emptyList())
    val cards: StateFlow<List<AlertCard>> = _cards.asStateFlow()
    private val _active = MutableStateFlow(false)
    /** True while there is anything to move, show or play. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    @Synchronized fun configure(c: AlertConfig) { config = c; if (!c.enabled) { entries.clear(); queue.clear() }; publish() }

    @Synchronized fun offer(e: CanonicalEvent, live: Boolean = true) {
        val kind = kindOf(e) ?: return
        if (!live) { onOutcome(kind, e.key, AlertOutcome.SKIPPED_RECOVERED, ""); return }
        if (e.roomId != room) { if (room != null) forget(); room = e.roomId }
        when (kind) {
            AlertKind.GIFT -> gift(e)
            AlertKind.FOLLOW -> if (on(kind, e)) { if (e.user?.id?.let { followed.add(it) } != false) person(e, kind, "f") else onOutcome(kind, e.key, AlertOutcome.SUPPRESSED_COOLDOWN, "followed before in this LIVE") }
            else -> if (on(kind, e) && firstThanks(e, kind)) person(e, kind, "s")
        }
        // In a rush the next tick does it; sorting a long queue for every event would only cost battery.
        if (entries.values.count { !it.up } <= 4) arrange(clock())
        publish()
    }

    /** A moderator put somebody on the player list: a pop-up without a sound. */
    @Synchronized fun player(name: String, gameId: String, roomId: String, eventKey: String?) {
        if (roomId != room) { if (room != null) forget(); room = roomId }
        if (!config.enabled || !config.player.enabled) return onOutcome(AlertKind.PLAYER, eventKey, AlertOutcome.SUPPRESSED_DISABLED, "")
        Entry("p:$gameId", AlertKind.PLAYER, name, null, eventKey, true, clock(), order++).let { entries[it.id] = it }
        arrange(clock()); publish()
    }

    /** A special guest has come. One after the other, ahead of everything that waits, and longer than the rest. */
    @Synchronized fun guest(name: String, avatar: String?, userId: String, roomId: String, eventKey: String?, joined: Boolean) {
        if (roomId != room) { if (room != null) forget(); room = roomId }; val r = config.guest
        if (!config.enabled || !r.enabled) return onOutcome(AlertKind.GUEST, eventKey, AlertOutcome.SUPPRESSED_DISABLED, "")
        val c = Entry("v:$userId", AlertKind.GUEST, name, avatar, eventKey, r.popup, clock(), order++); c.joined = joined; entries[c.id] = c
        if (r.sound.isNotEmpty() || r.vibrate) c.pending += SoundJob(AlertKind.GUEST, r.sound, r.volume, r.vibrate, eventKey, clock(), order++)
        arrange(clock()); publish()
    }

    /** Call about ten times a second while [active]. */
    @Synchronized fun tick() { arrange(clock()); publish() }

    /** The next sound, special guests and big gifts first. A sound that had to wait too long would no longer belong to what is on screen. */
    @Synchronized fun nextSound(): SoundJob? {
        val now = clock()
        while (true) {
            val j = queue.minWithOrNull(compareBy<SoundJob> { if (it.kind == AlertKind.BIG_GIFT || it.kind == AlertKind.GUEST) 0 else 1 }.thenBy { it.order }) ?: return null.also { publish() }
            queue.remove(j)
            if (now - j.at <= MAX_SOUND_WAIT) { publish(); return j }
            onOutcome(j.kind, j.eventKey, AlertOutcome.SKIPPED_LATE, "too many at once")
        }
    }

    @Synchronized fun clear() { forget(); room = null; publish() }
    private fun forget() { entries.clear(); queue.clear(); streaks.clear(); followed.clear(); thanked.clear() }

    // ------------------------------------------------------------------ what happened

    private fun on(k: AlertKind, e: CanonicalEvent): Boolean = (config.enabled && config.isOn(k)).also { if (!it) onOutcome(k, e.key, AlertOutcome.SUPPRESSED_DISABLED, "") }

    private fun person(e: CanonicalEvent, kind: AlertKind, prefix: String) { val r = config.rule(kind); val c = entry(e, kind, prefix, r.popup); sound(c, r, kind, e, null) }

    private fun gift(e: CanonicalEvent) {
        val g = e.gift ?: return; val key = e.streakKey ?: return; val n = g.repeatCount.toLong() * g.sendSize; val now = clock()
        val known = streaks[key]?.takeUnless { g.groupId == null && (n < it.count || it.ended && !(g.repeatEnd && n == it.count)) }
        // The end marker repeats the last count, often seconds later. It must not bring the pop-up back.
        if (known != null && n <= known.count) { known.ended = known.ended || g.repeatEnd; return }
        val s = known ?: Streak().also { streaks[key] = it }
        s.count = n; s.ended = g.repeatEnd
        val c = entries["g:${e.user?.id ?: key}"]; val more = n - s.told; val lineId = g.id
        val total = g.coins?.let { it.toLong() * (more + (c?.gifts?.get(lineId)?.count ?: (n - more))) }
        fun drop(why: String) { if (!s.logged) { s.logged = true; onOutcome(AlertKind.GIFT, e.key, AlertOutcome.SUPPRESSED_DISABLED, why) } }
        if (!config.enabled) return drop("")
        if (c == null && total != null && total < config.minGiftCoins) return drop("below minimum value")
        val everything = (c?.gifts?.values?.sumOf { if (it.id == lineId) 0L else it.value ?: 0L } ?: 0L) + (total ?: 0L)
        val big = config.bigGift.enabled && everything >= config.bigGiftCoins
        val own = g.name?.let { name -> config.giftRules.firstOrNull { it.giftName.equals(name, ignoreCase = true) } }
        val rule = own?.rule ?: if (big) config.bigGift else config.gift
        if (own == null && !rule.enabled && c == null) return drop("")
        s.told = n
        val x = c ?: entry(e, AlertKind.GIFT, "g", rule.popup, key)
        if (big) x.kind = AlertKind.BIG_GIFT; if (rule.popup) x.popup = true
        x.lastAt = now; x.gifts[lineId] = GiftLine(lineId, g.name ?: "Gift ${g.id}", g.icon ?: x.gifts[lineId]?.icon, x.gifts[lineId]?.let { it.count + more } ?: n, g.coins)
        if (rule.enabled || own != null) sound(x, rule, x.kind, e, s)
    }

    private fun entry(e: CanonicalEvent, kind: AlertKind, prefix: String, popup: Boolean, fallback: String = e.key): Entry {
        val name = e.user?.nickname?.takeIf { it.isNotBlank() } ?: e.user?.handle ?: "Someone"
        return Entry("$prefix:${e.user?.id ?: fallback}", kind, name, e.user?.avatar, e.key, popup, clock(), order++).also { entries[it.id] = it }
    }

    /** At most once per pop-up and once per streak for the same sound. A big gift's sound replaces one that still waits. */
    private fun sound(c: Entry, r: AlertRule, kind: AlertKind, e: CanonicalEvent, s: Streak?) {
        if (r.sound.isEmpty() && !r.vibrate) return
        if (r.sound in c.played || s != null && r.sound in s.played) return
        c.played += r.sound; s?.played?.add(r.sound)
        val j = SoundJob(kind, r.sound, r.volume, r.vibrate, e.key, clock(), order++)
        if (c.up) queue += j else { if (kind == AlertKind.BIG_GIFT) c.pending.clear(); c.pending += j }
    }

    /** TikTok may announce one purchase both as a subscription and as a new Super Fan; one of them is enough. */
    private fun firstThanks(e: CanonicalEvent, kind: AlertKind): Boolean {
        val id = e.user?.id ?: return true; val now = clock(); thanked.values.removeAll { now - it > 60_000 }
        if (id in thanked) { onOutcome(kind, e.key, AlertOutcome.SUPPRESSED_COOLDOWN, "already thanked"); return false }
        thanked[id] = now; return true
    }

    // ------------------------------------------------------------------ taking turns

    private fun arrange(now: Long) {
        val hold = config.popup.seconds.coerceIn(1, 30) * 1000L
        // Gone some seconds after the last gift. Someone who already had a turn and has stopped does not come back.
        entries.values.removeAll { (it.up || it.seen) && now >= maxOf(it.shownAt, it.lastAt) + if (it.kind == AlertKind.GUEST) maxOf(hold, GUEST_STAYS) else hold }
        entries.values.filter { !it.up && (!it.popup || !config.popup.enabled) }.forEach { show(it, now) }
        if (!config.popup.enabled) return
        val places = slots().coerceAtLeast(0)
        // A donation or a turned phone needs the room: the last ones give way, wait, and get the rest of their turn afterwards.
        entries.values.filter { it.up && it.popup }.sortedWith(FIRST).drop(places).forEach { it.seen = now - it.shownAt >= hold; it.shownAt = 0 }
        if (places == 0) return
        while (true) {
            val up = entries.values.filter { it.up && it.popup }; val guest = up.any { it.kind == AlertKind.GUEST }; val waiting = entries.values.filter { !it.up && !(guest && it.kind == AlertKind.GUEST) }
            if (waiting.isEmpty()) return
            val new = waiting.filter { !it.seen }; val free = up.size < places
            // Gifts must not crowd out follows, nor the other way round: the side with fewer pop-ups goes first.
            val others = up.count { !it.kind.isGift && it.kind != AlertKind.GUEST }; val giftsFirst = up.count { it.kind.isGift } <= others
            val turn = new.sortedWith(compareBy<Entry> { it.kind != AlertKind.GUEST }.thenBy { it.kind.isGift != giftsFirst }.thenBy { when (it.kind) { AlertKind.PLAYER -> 2; AlertKind.GIFT, AlertKind.FOLLOW -> 1; else -> 0 } }.thenByDescending { if (it.kind.isGift) it.value else 0L }.thenBy { it.order })
            val pick = if (free) turn.firstOrNull() ?: waiting.minByOrNull { it.order }!! else {
                // A big gift does not wait: it takes the place of the smallest gift, whose turn is made up for afterwards. A guest takes any place.
                val big = turn.firstOrNull { it.kind == AlertKind.GUEST } ?: turn.firstOrNull { it.kind == AlertKind.BIG_GIFT }; val small = up.filter { it.kind == AlertKind.GIFT }.minByOrNull { it.value } ?: if (big?.kind == AlertKind.GUEST) up.minByOrNull { it.shownAt } else null
                if (big != null && small != null) { small.seen = now - small.shownAt >= hold; small.shownAt = 0; big } else {
                    // Only a person who is still sending gifts stays longer than the others wait. After a full turn they make room.
                    val next = turn.firstOrNull { it.kind.isGift || others == 0 } ?: return
                    val yielding = up.filter { it.kind.isGift && now - it.shownAt >= hold }.minByOrNull { it.shownAt } ?: return
                    yielding.shownAt = 0; yielding.seen = true; next
                }
            }
            // Someone waited too long: the rest of this kind share one pop-up. Big gifts never do.
            val rest = new.filter { it !== pick && it.kind == pick.kind && it.others == 0 }
            if (pick.kind != AlertKind.BIG_GIFT && pick.kind != AlertKind.GUEST && (rest + pick).any { now - it.arrived > MAX_CARD_WAIT }) { pick.others += rest.size; rest.forEach { entries.remove(it.id); onOutcome(it.kind, it.eventKey, AlertOutcome.MERGED, "shown with ${pick.name}") } }
            show(pick, now)
        }
    }

    private fun show(c: Entry, now: Long) {
        c.shownAt = now
        if (!c.logged) { c.logged = true; if (c.pending.isEmpty()) onOutcome(c.kind, c.eventKey, AlertOutcome.SHOWN, "") }
        c.pending.forEach { queue += it.copy(at = now) }; c.pending.clear()
    }

    private fun publish() {
        _cards.value = if (!config.popup.enabled) emptyList() else entries.values.filter { it.up && it.popup }.sortedWith(FIRST).map { it.card() }
        _active.value = entries.isNotEmpty() || queue.isNotEmpty()
    }

    private fun kindOf(e: CanonicalEvent) = when (e.type) { EventType.GIFT -> AlertKind.GIFT; EventType.FOLLOW -> AlertKind.FOLLOW; EventType.SUBSCRIBE -> AlertKind.SUBSCRIBE; EventType.SUPER_FAN -> AlertKind.SUPER_FAN; else -> null }

    companion object { const val MAX_SOUND_WAIT = 5_000L; const val MAX_CARD_WAIT = 10_000L; const val GUEST_STAYS = 8_000L
        /** From the top down: a guest above the others, who stand in the order in which they came. */
        private val FIRST = compareBy<Entry> { it.kind != AlertKind.GUEST }.thenBy { it.shownAt }.thenBy { it.order } }
}
