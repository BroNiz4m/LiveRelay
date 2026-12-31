package app.liverelay.core.alerts

import app.liverelay.core.donations.DonationLook
import app.liverelay.core.model.CanonicalEvent
import app.liverelay.core.model.EventType
import app.liverelay.core.players.PlayerQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** [needsSound]: stays off until the streamer adds a sound of their own. [silent]: a pop-up, without a sound until one is added; these have a place of their own in the settings. */
enum class AlertKind(val label: String, val needsSound: Boolean = false, val silent: Boolean = false) {
    FOLLOW("Follows"), GIFT("Gifts"), BIG_GIFT("Big gifts"), SUBSCRIBE("Subscribers", true), SUPER_FAN("Super Fans", true), /** Who plays next. */ PLAYER("Player queue", silent = true), DONATION("Donations", silent = true),
    /** Somebody from the list of special guests is here. */
    GUEST("Special guests", silent = true),
    /** The same for everybody whom TikTok marks with a badge. */
    SUPER_HERE("Super Fans joining", silent = true), MOD_HERE("Moderators joining", silent = true), FAN_HERE("Fans joining", silent = true),
    /** Many gifts of one person in a row. */
    COMBO("Gift Combo", silent = true),
    /** Somebody has taken one of the first three places among the gifters. Somebody else has tapped the most. */
    TOP("Top gifter battle", silent = true), TAPPER("Top Tapper", silent = true),
    GOAL("Like goal", silent = true);
    val isGift get() = this == GIFT || this == BIG_GIFT || this == COMBO
    /** Somebody special has come. */
    val isArrival get() = this in ARRIVALS
    companion object { /** The highest first: everybody gets one bar. */ val ARRIVALS = listOf(GUEST, SUPER_HERE, MOD_HERE, FAN_HERE) }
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
    /** The picture of a gift comes up large first. */ val animate: Boolean = true,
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
    val guest: AlertRule = AlertRule(), val superHere: AlertRule = AlertRule(), val modHere: AlertRule = AlertRule(), val fanHere: AlertRule = AlertRule(),
    val combo: AlertRule = AlertRule(), val top: AlertRule = AlertRule(), val tapper: AlertRule = AlertRule(), val goal: AlertRule = AlertRule(),
) {
    fun rule(k: AlertKind) = when (k) { AlertKind.FOLLOW -> follow; AlertKind.GIFT -> gift; AlertKind.BIG_GIFT -> bigGift; AlertKind.SUBSCRIBE -> subscribe; AlertKind.SUPER_FAN -> superFan; AlertKind.PLAYER -> player; AlertKind.DONATION -> donation; AlertKind.GUEST -> guest
        AlertKind.SUPER_HERE -> superHere; AlertKind.MOD_HERE -> modHere; AlertKind.FAN_HERE -> fanHere; AlertKind.COMBO -> combo; AlertKind.TOP -> top; AlertKind.TAPPER -> tapper; AlertKind.GOAL -> goal }
    fun with(k: AlertKind, r: AlertRule) = when (k) { AlertKind.FOLLOW -> copy(follow = r); AlertKind.GIFT -> copy(gift = r); AlertKind.BIG_GIFT -> copy(bigGift = r); AlertKind.SUBSCRIBE -> copy(subscribe = r); AlertKind.SUPER_FAN -> copy(superFan = r); AlertKind.PLAYER -> copy(player = r); AlertKind.DONATION -> copy(donation = r); AlertKind.GUEST -> copy(guest = r)
        AlertKind.SUPER_HERE -> copy(superHere = r); AlertKind.MOD_HERE -> copy(modHere = r); AlertKind.FAN_HERE -> copy(fanHere = r); AlertKind.COMBO -> copy(combo = r); AlertKind.TOP -> copy(top = r); AlertKind.TAPPER -> copy(tapper = r); AlertKind.GOAL -> copy(goal = r) }
    /** Choosing a sound switches on the alerts that wait for one; taking it away switches them off again. */
    fun withSound(k: AlertKind, sound: String) = with(k, rule(k).let { it.copy(sound = sound, enabled = if (k.needsSound) sound.isNotEmpty() else it.enabled) })
    fun isOn(k: AlertKind) = rule(k).let { it.enabled && (!k.needsSound || it.sound.isNotEmpty()) }
    private fun sounds(f: (String) -> String) = AlertKind.entries.fold(copy(giftRules = giftRules.map { it.copy(rule = it.rule.copy(sound = f(it.rule.sound))) })) { c, k -> f(c.rule(k).sound).let { s -> if (s == c.rule(k).sound) c else c.withSound(k, s) } }
    fun withoutSound(sound: String) = sounds { if (it == sound) "" else it }
    /** Settings saved by version 1.1 and older may name built-in tones, which no longer exist, or gift rules without a gift. */
    fun cleaned() = sounds { if (it.startsWith("file:")) it else "" }.let { c -> c.copy(giftRules = c.giftRules.filter { it.giftName.isNotBlank() }) }
}

data class GiftLine(val id: String, val name: String, val icon: String?, val count: Long, val coins: Int?) { val value: Long? get() = coins?.let { it * count } }

/**
 * The picture of a gift comes up large before the pop-up shows who sent it. TikTok's own animation belongs to TikTok and
 * is not used. [id] is a new one for every time it is shown. All times are milliseconds.
 */
data class GiftScene(val id: Long, val giftId: String, val icon: String?, val coins: Int?, /** One of the many cheap ones, of which TikTok does not say that they have an animation: only a short jump. */ val small: Boolean = false) {
    /** 1 to 3: the dearer, the larger. 0 is a [small] one. */
    val tier get() = when { small -> 0; (coins ?: 0) >= 1000 -> 3; (coins ?: 0) >= 500 -> 2; else -> 1 }
    /** The picture is large for so long, and then on its way to its place. */
    val large get() = when (tier) { 3 -> 1_850L; 2 -> 1_350L; 1 -> 950L; else -> 300L }
    val landing get() = if (small) 220L else LANDING
    val length get() = large + landing
    companion object { const val LANDING = 380L; /** From this price on a gift is no small one, whatever TikTok says. */ const val DEAR = 99; /** The same gift of the same person is not made large again before. */ const val AGAIN = 10_000L }
}

/** One pop-up: one person. [others] is how many more people it stands for when a rush is too big to show everyone. */
data class AlertCard(val id: String, val kind: AlertKind, val name: String, val avatar: String?, val gifts: List<GiftLine> = emptyList(), val others: Int = 0, val simulated: Boolean = false,
    /** Of a special guest: TikTok reported the join. Otherwise we only know that they are here. */
    val joined: Boolean = true,
    /** Of somebody who joins: their fan level, and whether they have just [reached] it. */
    val level: Int? = null, val reached: Boolean = false,
    /** Of a [AlertKind.COMBO]: gifts in a row, and when it ends without another one. */
    val count: Long = 0, val until: Long = 0, val lasts: Long = 0,
    /** Of a ranking, best first. */
    val rows: List<Place> = emptyList(),
    /** Of the like goal: the likes so far and the goal. It is reached when they are not fewer. */
    val likes: Long = 0, val goal: Long = 0,
    /** Of a gift whose picture comes up large. */
    val scene: GiftScene? = null,
    /** Of a [AlertKind.TOP]. */
    val duel: Duel? = null,
    /** Of a [AlertKind.PLAYER]. */
    val queue: PlayerQueue? = null)

/** One line of a ranking: coins or taps. */
data class Place(val id: String, val name: String, val value: Long, val avatar: String? = null)

/**
 * Somebody has taken the place [rank] (1 to 3) among the gifters of this LIVE. [loser] had it before; nobody had an empty
 * one. The coins of the winner rose from [before] through a gift with the picture [gift].
 */
data class Duel(val rank: Int, val winner: Place, val loser: Place?, val before: Long, val gift: String? = null,
    /** The same two again, the other way round. */ val back: Boolean = false, /** The first gift of the LIVE. */ val first: Boolean = false,
    /** What the loser has to give to win it back; for an empty place, what the winner needs for the next one up. */ val needs: Long = 0, val id: Long = 0) {
    /** How long it is shown. It covers part of a game, so it is never long. */
    val length get() = when { loser == null -> 2_000L; back || rank == 3 -> 1_500L; rank == 2 -> 2_000L; else -> 3_000L }
    companion object { /** The screen says when it is over. If it does not, for example because nothing can be shown, the others wait no longer than this. */ const val SLACK = 2_500L; /** Afterwards the other pop-ups have their turn. */ const val REST = 5_000L; /** The gift that led to it can be read first. */ const val GIFT_FIRST = 1_500L; /** It may have to wait for its turn, but not for ever. */ const val GIFT_WAITS = 8_000L }
}

/** One sound to play now. */
data class SoundJob(val kind: AlertKind, val sound: String, val volume: Int, val vibrate: Boolean, val eventKey: String?, internal val at: Long = 0, internal val order: Long = 0)

enum class AlertOutcome { PLAYED, SHOWN, SUPPRESSED_DISABLED, SUPPRESSED_COOLDOWN, MERGED, SKIPPED_LATE, SKIPPED_RECOVERED, FAILED }

/**
 * Decides which pop-ups are up and which sounds play. Platform code feeds live events in, calls [tick] while [active],
 * draws [cards] and plays what [nextSound] returns, one at a time.
 *
 * Every person gets a pop-up and a sound of their own, and no sound twice: a gift streak is one pop-up whose number
 * rises and one sound at its first gift. When more people come than there are places, they take turns. From
 * [COMBO_FROM] gifts in a row on, whatever they are, the pop-up of the gifts becomes a combo until [comboMs] pass without another one.
 */
class AlertEngine(
    private var config: AlertConfig, private val clock: () -> Long = System::currentTimeMillis, private val slots: () -> Int = { 3 }, private val comboMs: Long = COMBO_MS,
    /** Whether somebody pressed Follow earlier in this LIVE, for after a restart. */ private val followedBefore: (CanonicalEvent) -> Boolean = { false },
    /** Whether there is room for a fight: no donation is up. */ private val quiet: () -> Boolean = { true },
    private val onOutcome: (AlertKind, String?, AlertOutcome, String) -> Unit = { _, _, _, _ -> },
) {
    private class Streak(var count: Long = 0, var told: Long = 0, var ended: Boolean = false, var logged: Boolean = false, val played: MutableSet<String> = HashSet())
    private class Entry(val id: String, var kind: AlertKind, var name: String, var avatar: String?, var eventKey: String?, var popup: Boolean, var arrived: Long, val order: Long) {
        val gifts = LinkedHashMap<String, GiftLine>(); val played = HashSet<String>(); val pending = ArrayList<SoundJob>()
        var shownAt = 0L; var lastAt = arrived; var seen = false; var others = 0; var logged = false; var joined = true
        var level: Int? = null; var reached = false; var count = 0L; var until = 0L; var lasts = 0L; var rows = emptyList<Place>(); var likes = 0L; var goal = 0L
        /** Holds a single gift that is big by itself: that is not hidden behind a combo. */
        var huge = false
        /** The animation that waits for its turn or is on the screen until [sceneEnds], and when each gift had one. */
        var duel: Duel? = null; var queue: PlayerQueue? = null
        var scene: GiftScene? = null; var sceneEnds = 0L; val scenes = HashMap<String, Long>()
        /** Who sent it can only be read after the animation, so that is when the time of a pop-up begins. */
        val from get() = maxOf(shownAt, sceneEnds)
        /** Off the screen, to come back later without the animation. */
        fun down() { shownAt = 0; scene = null; sceneEnds = 0 }
        val up get() = shownAt > 0; val value get() = gifts.values.sumOf { it.value ?: 0L }
        fun card() = AlertCard(id, kind, name, avatar, gifts.values.sortedByDescending { it.value ?: 0L }, others, joined = joined, level = level, reached = reached,
            count = if (kind == AlertKind.COMBO) count else 0, until = if (kind == AlertKind.COMBO) until else 0, lasts = if (kind == AlertKind.COMBO) lasts else 0, rows = rows, likes = likes, goal = goal, scene = scene, duel = duel, queue = queue)
    }
    /** Gifts of one person in a row, whether or not anything of it is on the screen. */
    private class Run { var count = 0L; var value = 0L; var last = 0L }
    private val runs = HashMap<String, Run>()
    private val entries = LinkedHashMap<String, Entry>()
    private val queue = ArrayList<SoundJob>()
    private val streaks = object : LinkedHashMap<String, Streak>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Streak>?) = size > 5000 }
    private val followed = HashSet<String>()
    private val thanked = HashMap<String, Long>()
    private var room: String? = null
    private var order = 0L
    /** No fight for a place before this moment. */
    private var rested = 0L
    /** When a viewer was last shown the player list. */
    private var answered = 0L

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
            AlertKind.FOLLOW -> if (on(kind, e)) { if (e.user?.id?.let { followed.add(it) && !followedBefore(e) } != false) person(e, kind, "f") else onOutcome(kind, e.key, AlertOutcome.SUPPRESSED_COOLDOWN, "followed before in this LIVE") }
            else -> if (on(kind, e) && firstThanks(e, kind)) person(e, kind, "s")
        }
        // In a rush the next tick does it; sorting a long queue for every event would only cost battery.
        if (entries.values.count { !it.up } <= 4) arrange(clock())
        publish()
    }

    /**
     * News about the player list, without a sound. There is one pop-up for all of it, and nothing while nobody waits.
     * Without [tell] it only follows what has changed while it is up.
     */
    @Synchronized fun queue(q: PlayerQueue, roomId: String, eventKey: String? = null, tell: Boolean = true) {
        val old = entries[QUEUE]?.takeIf { room == null || roomId == room }
        if (q.now.isEmpty()) { if (entries.remove(QUEUE) != null) { arrange(clock()); publish() }; return }
        // Still waiting for its turn: what happened first has not been seen by anybody.
        val both = old?.queue?.takeIf { !old.up && !old.seen }?.then(q) ?: q
        // What was to be told has been taken back in the meantime.
        if (!tell) { if (old != null) { if (!old.up && !both.changed && !both.asked) entries.remove(QUEUE) else old.queue = both; publish() }; return }
        special(AlertKind.PLAYER, QUEUE, both.now.first().name, null, roomId, eventKey) { it.queue = both; if (old != null && !old.up && !old.seen) it.arrived = old.arrived }
    }
    /** A viewer asks whose turn it is. Once a minute is enough, and not while the answer is up. */
    @Synchronized fun queueAsked(q: PlayerQueue, roomId: String, eventKey: String?) { val now = clock()
        if (q.now.isEmpty() || roomId == room && entries[QUEUE]?.let { it.up || !it.seen } == true) return
        if (answered > 0 && now - answered < ASKED_AGAIN) return onOutcome(AlertKind.PLAYER, eventKey, AlertOutcome.SUPPRESSED_COOLDOWN, "asked a moment ago")
        answered = now; queue(q.copy(before = q.now, done = emptySet(), asked = true), roomId, eventKey) }

    /** A special guest has come. One after the other, ahead of everything that waits, and longer than the rest. */
    fun guest(name: String, avatar: String?, userId: String, roomId: String, eventKey: String?, joined: Boolean) = arrival(AlertKind.GUEST, name, avatar, userId, roomId, eventKey, joined)
    /** Somebody special has come, or has [reached] a new fan [level]. Only special guests go ahead of the others. */
    @Synchronized fun arrival(kind: AlertKind, name: String, avatar: String?, userId: String, roomId: String, eventKey: String?, joined: Boolean, level: Int? = null, reached: Boolean = false) =
        special(kind, "v:$userId", name, avatar, roomId, eventKey) { it.joined = joined; it.level = level; it.reached = reached }
    /** The first places of this LIVE have changed. */
    @Synchronized fun ranking(kind: AlertKind, rows: List<Place>, roomId: String, eventKey: String? = null) = special(kind, "r:$kind", rows.first().name, null, roomId, eventKey) { it.rows = rows }
    /**
     * Whether [winner] may fight for a place now. One fight at a time, then the others have their turn; never into a
     * special guest or a donation; and first the gift that led to it can be read.
     */
    @Synchronized fun mayFight(winner: String): Boolean { val now = clock(); if (!config.enabled || !config.top.enabled || !config.top.popup || !config.popup.enabled) return true
        return DUEL !in entries && now >= rested && quiet() && slots() > 0 && entries.values.none { it.up && it.kind == AlertKind.GUEST } &&
            listOf("g:$winner", "b:$winner").mapNotNull { entries[it] }.all { !it.popup || if (it.up) now - it.from >= Duel.GIFT_FIRST else now - it.arrived > Duel.GIFT_WAITS } }
    /** Somebody has taken a place. While they fight nothing else is up. */
    @Synchronized fun duel(d: Duel, roomId: String, eventKey: String? = null) = special(AlertKind.TOP, DUEL, d.winner.name, d.winner.avatar, roomId, eventKey) { it.duel = d }
    /** The last picture of it has been shown. */
    @Synchronized fun duelOver(d: Duel) { if (entries[DUEL]?.duel != d) return; entries.remove(DUEL); rested = clock() + Duel.REST; arrange(clock()); publish() }
    /** The likes come close to the goal, or have reached it. */
    @Synchronized fun goal(likes: Long, goal: Long, roomId: String, eventKey: String? = null) = special(AlertKind.GOAL, "goal", "", null, roomId, eventKey) { it.likes = likes; it.goal = goal }
    /** The number on the bar goes on rising while it is up. */
    @Synchronized fun likes(total: Long, roomId: String) { val c = entries["goal"] ?: return; if (roomId == room && total > c.likes && c.likes < c.goal && total < c.goal) { c.likes = total; publish() } }

    private fun special(kind: AlertKind, id: String, name: String, avatar: String?, roomId: String, eventKey: String?, fill: (Entry) -> Unit) {
        if (roomId != room) { if (room != null) forget(); room = roomId }; val r = config.rule(kind)
        if (!config.enabled || !r.enabled) return onOutcome(kind, eventKey, AlertOutcome.SUPPRESSED_DISABLED, "")
        val c = Entry(id, kind, name, avatar, eventKey, r.popup, clock(), order++); fill(c); val old = entries.put(id, c)
        if (r.sound.isNotEmpty() || r.vibrate) c.pending += SoundJob(kind, r.sound, r.volume, r.vibrate, eventKey, clock(), order++)
        // News about the same thing changes the pop-up that is up instead of standing in line behind it.
        if (old?.up == true) show(c, clock()); arrange(clock()); publish()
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
    private fun forget() { entries.clear(); queue.clear(); streaks.clear(); followed.clear(); thanked.clear(); runs.clear(); rested = 0; answered = 0 }

    // ------------------------------------------------------------------ what happened

    private fun on(k: AlertKind, e: CanonicalEvent): Boolean = (config.enabled && config.isOn(k)).also { if (!it) onOutcome(k, e.key, AlertOutcome.SUPPRESSED_DISABLED, "") }

    private fun person(e: CanonicalEvent, kind: AlertKind, prefix: String) { val r = config.rule(kind); val c = entry(e, kind, prefix, r.popup); sound(c, r, kind, e, null) }

    private fun gift(e: CanonicalEvent) {
        val g = e.gift ?: return; val key = e.streakKey ?: return; val n = g.repeatCount.toLong() * g.sendSize; val now = clock()
        val known = streaks[key]?.takeUnless { g.groupId == null && (n < it.count || it.ended && !(g.repeatEnd && n == it.count)) }
        // The end marker repeats the last count, often seconds later. It must not bring the pop-up back.
        if (known != null && n <= known.count) { known.ended = known.ended || g.repeatEnd; return }
        val s = known ?: Streak().also { streaks[key] = it }; val run = run(e, n - s.count, g.coins, now)
        s.count = n; s.ended = g.repeatEnd
        // One gift that is big by itself is worth more than a number, so it gets its own pop-up beside a combo.
        val huge = config.bigGift.enabled && (g.coins ?: 0).toLong() * g.sendSize >= config.bigGiftCoins; val who = e.user?.id ?: key; val place = if (huge && entries["g:$who"]?.kind == AlertKind.COMBO) "b" else "g"
        val c = entries["$place:$who"]; val combo = place == "g" && !huge && c?.huge != true && config.combo.enabled && run != null && run.count >= COMBO_FROM && run.value >= config.minGiftCoins; val more = n - s.told; val lineId = g.id
        val total = g.coins?.let { it.toLong() * (more + (c?.gifts?.get(lineId)?.count ?: (n - more))) }
        fun drop(why: String) { if (!s.logged) { s.logged = true; onOutcome(AlertKind.GIFT, e.key, AlertOutcome.SUPPRESSED_DISABLED, why) } }
        if (!config.enabled) return drop("")
        if (c == null && !combo && total != null && total < config.minGiftCoins) return drop("below minimum value")
        val everything = (c?.gifts?.values?.sumOf { if (it.id == lineId) 0L else it.value ?: 0L } ?: 0L) + (total ?: 0L)
        val big = config.bigGift.enabled && everything >= config.bigGiftCoins
        val own = g.name?.let { name -> config.giftRules.firstOrNull { it.giftName.equals(name, ignoreCase = true) } }
        val rule = own?.rule ?: if (big) config.bigGift else config.gift
        if (own == null && !rule.enabled && c == null && !combo) return drop("")
        s.told = n
        val x = c ?: entry(e, AlertKind.GIFT, place, rule.popup && (rule.enabled || own != null), key); x.huge = x.huge || huge
        if (combo) { x.kind = AlertKind.COMBO; x.count = run!!.count; x.until = now + comboMs; x.lasts = comboMs; if (config.combo.popup) x.popup = true } else if (big) x.kind = AlertKind.BIG_GIFT; if (rule.popup && !combo) x.popup = true
        if (place == "b") entries["g:$who"]?.let { it.count = run!!.count; it.until = now + comboMs; it.lastAt = now }
        x.lastAt = now; x.gifts[lineId] = GiftLine(lineId, g.name ?: "Gift ${g.id}", g.icon ?: x.gifts[lineId]?.icon, x.gifts[lineId]?.let { it.count + more } ?: n, g.coins)
        if (config.popup.enabled && config.popup.animate) scene(x, GiftScene(order++, lineId, g.icon, g.coins, !g.animated && (g.coins ?: 0).toLong() * g.sendSize < GiftScene.DEAR), now)
        if (rule.enabled || own != null) sound(x, rule, if (big) AlertKind.BIG_GIFT else x.kind, e, s)
        if (combo) sound(x, config.combo, AlertKind.COMBO, e, null)
    }
    /** One at a time: while one is running or waiting, only a dearer gift takes its place. A small one comes once, however many follow. */
    private fun scene(x: Entry, s: GiftScene, now: Long) { val old = x.scene?.takeIf { !x.up || now < x.sceneEnds }
        if (old != null && s.tier <= old.tier || x.scenes[s.giftId]?.let { s.small || now - it < GiftScene.AGAIN } == true) return
        x.scenes[s.giftId] = now; x.scene = s; if (x.up) x.sceneEnds = now + s.length }
    private fun run(e: CanonicalEvent, more: Long, coins: Int?, now: Long): Run? { val id = e.user?.id ?: return null; if (runs.size > 300) runs.values.removeAll { now - it.last > comboMs }
        val r = runs[id]?.takeIf { now - it.last <= comboMs } ?: Run().also { runs[id] = it }; r.count += more; r.value += more * (coins ?: 0); r.last = now; return r }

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
        entries[DUEL]?.let { if (it.up && now >= it.shownAt + (it.duel?.length ?: 0) + Duel.SLACK) { entries.remove(DUEL); rested = now + Duel.REST } }
        // Gone some seconds after the last gift. Someone who already had a turn and has stopped does not come back.
        entries.values.removeAll { it.duel == null && (it.up || it.seen) && now >= if (it.kind == AlertKind.COMBO) maxOf(it.until, it.from + 3_000) else maxOf(it.from, it.lastAt) + if (it.kind in LONGER) maxOf(hold, GUEST_STAYS) else if (it.kind == AlertKind.PLAYER) maxOf(hold, QUEUE_STAYS) else hold }
        // A combo that ended before there was room for it is a gift like any other.
        entries.values.filter { it.kind == AlertKind.COMBO && !it.up && !it.seen && now >= it.until }.forEach { it.kind = if (config.bigGift.enabled && it.value >= config.bigGiftCoins) AlertKind.BIG_GIFT else AlertKind.GIFT }
        entries.values.filter { !it.up && (!it.popup || !config.popup.enabled) }.forEach { show(it, now) }
        if (!config.popup.enabled) return
        val places = slots().coerceAtLeast(0)
        // A fight needs the room of all others. They come back, except those who could be read by then.
        entries[DUEL]?.takeIf { it.popup }?.let { d -> if (places == 0 || !quiet()) { if (d.up) d.down() } else {
            entries.values.filter { it !== d && it.up && it.popup }.forEach { it.seen = now - it.from >= if (it.id.endsWith(":${d.duel?.winner?.id}")) 1_000 else hold * 2 / 3; it.down() }
            if (!d.up) show(d, now); return } }
        // The player list is never beside a donation.
        val calm = quiet(); if (!calm) entries[QUEUE]?.takeIf { it.up && it.popup }?.let { it.seen = now - it.from >= hold; it.down() }
        // A donation or a turned phone needs the room: the last ones give way, wait, and get the rest of their turn afterwards.
        entries.values.filter { it.up && it.popup }.sortedWith(FIRST).drop(places).forEach { it.seen = now - it.from >= hold; it.down() }
        if (places == 0) return
        while (true) {
            val up = entries.values.filter { it.up && it.popup }; val guest = up.any { it.kind == AlertKind.GUEST }; val waiting = entries.values.filter { !it.up && it.duel == null && !(guest && it.kind == AlertKind.GUEST) && (calm || it.kind != AlertKind.PLAYER) }
            if (waiting.isEmpty()) return
            val new = waiting.filter { !it.seen }; val free = up.size < places
            // Gifts must not crowd out follows, nor the other way round: the side with fewer pop-ups goes first.
            val others = up.count { !it.kind.isGift && it.kind != AlertKind.GUEST }; val giftsFirst = up.count { it.kind.isGift } <= others
            val turn = new.sortedWith(compareBy<Entry> { it.kind != AlertKind.GUEST }.thenBy { it.kind != AlertKind.PLAYER || now - it.arrived < QUEUE_WAITS }.thenBy { it.kind.isGift != giftsFirst }.thenBy { when (it.kind) { AlertKind.PLAYER, AlertKind.FAN_HERE -> 2; AlertKind.GIFT, AlertKind.FOLLOW, AlertKind.MOD_HERE, AlertKind.SUPER_HERE -> 1; else -> 0 } }.thenByDescending { if (it.kind.isGift) it.value else 0L }.thenBy { it.order })
            val pick = if (free) turn.firstOrNull() ?: waiting.minByOrNull { it.order }!! else {
                // A big gift does not wait: it takes the place of the smallest gift, whose turn is made up for afterwards. A guest takes any place.
                val big = turn.firstOrNull { it.kind == AlertKind.GUEST } ?: turn.firstOrNull { it.kind == AlertKind.BIG_GIFT }; val small = up.filter { it.kind == AlertKind.GIFT }.minByOrNull { it.value } ?: if (big?.kind == AlertKind.GUEST) up.minByOrNull { it.shownAt } else null
                if (big != null && small != null) { small.seen = now - small.from >= hold; small.down(); big } else {
                    // Only a person who is still sending gifts stays longer than the others wait. After a full turn they make room.
                    val next = turn.firstOrNull { it.kind.isGift || others == 0 } ?: return
                    // A combo stands until it ends, unless there is nothing but combos.
                    val yielding = up.filter { it.kind.isGift && now - it.from >= hold && (it.kind != AlertKind.COMBO || up.all { o -> o.kind == AlertKind.COMBO }) }.minByOrNull { it.shownAt } ?: return
                    yielding.down(); yielding.seen = true; next
                }
            }
            // Someone waited too long: the rest of this kind share one pop-up. Big gifts never do.
            val rest = new.filter { it !== pick && it.kind == pick.kind && it.others == 0 }
            if (pick.kind !in ALONE && (rest + pick).any { now - it.arrived > MAX_CARD_WAIT }) { pick.others += rest.size; rest.forEach { entries.remove(it.id); onOutcome(it.kind, it.eventKey, AlertOutcome.MERGED, "shown with ${pick.name}") } }
            show(pick, now)
        }
    }

    private fun show(c: Entry, now: Long) {
        c.shownAt = now; c.scene?.let { c.sceneEnds = now + it.length }
        if (!c.logged) { c.logged = true; if (c.pending.isEmpty()) onOutcome(c.kind, c.eventKey, AlertOutcome.SHOWN, "") }
        c.pending.forEach { queue += it.copy(at = now) }; c.pending.clear()
    }

    private fun publish() {
        _cards.value = if (!config.popup.enabled) emptyList() else entries.values.filter { it.up && it.popup }.sortedWith(FIRST).map { it.card() }
        _active.value = entries.isNotEmpty() || queue.isNotEmpty()
    }

    private fun kindOf(e: CanonicalEvent) = when (e.type) { EventType.GIFT -> AlertKind.GIFT; EventType.FOLLOW -> AlertKind.FOLLOW; EventType.SUBSCRIBE -> AlertKind.SUBSCRIBE; EventType.SUPER_FAN -> AlertKind.SUPER_FAN; else -> null }

    companion object { const val MAX_SOUND_WAIT = 5_000L; const val MAX_CARD_WAIT = 10_000L; const val GUEST_STAYS = 8_000L; const val COMBO_MS = 20_000L; const val COMBO_FROM = 5
        /** There is more to read on these. */
        private val LONGER = setOf(AlertKind.GUEST, AlertKind.TAPPER, AlertKind.GOAL)
        private const val DUEL = "duel"; private const val QUEUE = "queue"
        /** The player list: first who waited, then what is new. */
        const val QUEUE_STAYS = 5_200L; const val ASKED_AGAIN = 60_000L
        /** It is the last to have its turn, but in a busy LIVE it would never come: after this it gets the next free place. */
        const val QUEUE_WAITS = 6_000L
        /** Never "and 3 others". */
        private val ALONE = LONGER + setOf(AlertKind.TOP, AlertKind.BIG_GIFT, AlertKind.COMBO, AlertKind.PLAYER)
        /** From the top down: a guest above the others, who stand in the order in which they came. */
        private val FIRST = compareBy<Entry> { it.kind != AlertKind.GUEST }.thenBy { it.shownAt }.thenBy { it.order } }
}
