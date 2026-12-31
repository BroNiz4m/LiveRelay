package app.liverelay.core.sim

import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.proto.PbWriter
import kotlinx.coroutines.*
import kotlin.random.Random

/** [icon] is the name of the gift's picture on TikTok's public image server; the picture itself is not part of the app. In TikTok all gifts that cannot be sent in a streak have an animation, and no others. */
data class SimGift(val id: Long, val name: String, val coins: Int, val streakable: Boolean, val icon: String? = null, val animated: Boolean = !streakable)
data class SimUser(val id: Long, val handle: String, val nickname: String, val badges: Badges = Badges())

/**
 * Builds TikTok-format messages so that test events travel through the same decoder, store and alert code as real
 * ones. Nothing here opens a network connection: simulated events cannot reach TikTok. The screens may still load the
 * public pictures of the gifts.
 */
class SimFactory(seed: Long = 1, private val roomId: Long = 7_000_000_000_000_000_001L, var now: () -> Long = System::currentTimeMillis) {
    val rnd = Random(seed)
    private var msg = 7_100_000_000_000_000_000L + (seed and 0xffff) * 1_000_000_000L
    private var group = 1_000L * (seed and 0xffff) + 1
    val users = List(5000) { SimUser(6_900_000_000_000_000_000L + it, "sim_user_$it", NAMES[it % NAMES.size] + if (it < NAMES.size) "" else " $it",
        Badges(superFan = it % 9 == 2, subscriber = it % 13 == 5, moderator = it == 7, fanLevel = if (it % 3 == 2) 1 + it % 30 else null)) }

    /** Whether somebody follows the streamer: 0 no, 1 yes. Whoever is missing says nothing about it. */
    val following = HashMap<Long, Int>()

    fun nextGroup() = group++
    private fun raw(method: String, time: Long, build: PbWriter.(PbWriter.() -> Unit) -> Unit): RawMessage {
        val id = msg++
        val common: PbWriter.() -> Unit = { str(1, method); long(2, id); long(3, roomId); long(4, time) }
        return RawMessage(method, PbWriter().apply { build(common) }.toByteArray(), now())
    }
    private fun PbWriter.user(n: Int, u: SimUser) = msg(n) {
        long(1, u.id); str(3, u.nickname); str(38, u.handle); val b = u.badges
        fun badge(scene: Int, picture: String, level: Int? = null) = msg(64) { int(1, 1); int(3, scene); level?.let { l -> msg(12) { str(5, "$l") } }; msg(20) { msg(2) { str(1, "https://simulated.invalid/$picture.png") } } }
        if (b.moderator) badge(1, "moderator"); if (b.subscriber) badge(4, "sub_1"); b.fanLevel?.let { badge(10, "fans_level", it) }; if (b.superFan) badge(10, "superfan_badge")
        following[u.id]?.let { s -> msg(22) { int(1, 25); if (s > 0) int(3, s) } }
    }

    fun gift(u: SimUser, g: SimGift, repeat: Int = 1, end: Boolean = !g.streakable, groupId: Long? = nextGroup(), time: Long = now(), groupCount: Int = 1) =
        raw("WebcastGiftMessage", time) { c ->
            msg(1, c); long(2, g.id); int(4, groupCount); int(5, repeat); user(7, u); bool(9, end); long(11, groupId)
            msg(15) { picture(g)?.let { p -> msg(1) { str(1, p) } }; long(5, g.id); bool(10, g.streakable); int(11, if (g.streakable) 1 else 2); int(12, g.coins); if (g.animated) long(14, g.id); str(16, g.name) }
        }

    /** A full streak: counts 1..n, then the end marker. */
    fun streak(u: SimUser, g: SimGift, n: Int, time: Long = now(), stepMs: Long = 300): List<RawMessage> {
        val id = nextGroup()
        return (1..n).map { gift(u, g, it, false, id, time + it * stepMs) } + gift(u, g, n, true, id, time + (n + 1) * stepMs)
    }

    fun follow(u: SimUser, time: Long = now()) = social(u, "pm_main_follow_message_viewer_2", time)
    fun share(u: SimUser, time: Long = now()) = social(u, "pm_mt_guidance_share", time)
    private fun social(u: SimUser, key: String, time: Long) = raw("WebcastSocialMessage", time) { c -> msg(1) { c(); msg(8) { str(1, key) } }; user(2, u) }
    fun like(u: SimUser, count: Int, total: Long, time: Long = now()) = raw("WebcastLikeMessage", time) { c -> msg(1, c); int(2, count); long(3, total); user(5, u) }
    fun viewers(n: Long, time: Long = now()) = raw("WebcastRoomUserSeqMessage", time) { c -> msg(1, c); long(3, n); long(7, n * 3) }
    fun subscribe(u: SimUser, months: Int = 1, time: Long = now()) = raw("WebcastSubNotifyMessage", time) { c -> msg(1, c); user(2, u); int(4, months) }
    fun superFan(u: SimUser, time: Long = now()) = raw("WebcastBarrageMessage", time) { c -> msg(1, c); msg(5) { str(1, "ttlive_superFan_commentNotif_superFanJoined") }; user(50, u) }
    fun control(action: Int, time: Long = now()) = raw("WebcastControlMessage", time) { c -> msg(1, c); int(2, action) }
    /** [stickers]: numbers of pictures from the fan club, which stand in the comment as well as or instead of words. */
    fun chat(u: SimUser, text: String, time: Long = now(), stickers: List<Int> = emptyList()) = raw("WebcastChatMessage", time) { c -> msg(1, c); user(2, u); str(3, text); stickers.forEach { n -> msg(13) { msg(2) { str(1, "74000000000000$n"); msg(2) { str(1, "https://p16-webcast.tiktokcdn.com/sticker-$n.webp") } } } } }
    fun join(u: SimUser, time: Long = now()) = raw("WebcastMemberMessage", time) { c -> msg(1, c); user(2, u) }

    companion object {
        /** Where TikTok keeps the picture of a gift. */
        fun picture(g: SimGift) = g.icon?.let { i -> "https://p16-webcast.tiktokcdn.com/img/${if ("webcast-" in i) i else "maliva/webcast-va/$i"}~tplv-obj.webp" }
        val ROSE = SimGift(5655, "Rose", 1, true, "eba3a9bb85c33e017f3648eaf88d7189")
        val TWINKLE = SimGift(1499230, "Happy Twinkle", 1, true, "alisg/webcast-sg/resource/35bb531b2fb701c7b36376a54fa8ac95.png")
        val VOTE = SimGift(13651, "Popular Vote", 1, true, "alisg/webcast-sg/resource/b342e28d73dac6547e0b3e2ad57f6597.png")
        val ROSA = SimGift(8913, "Rosa", 10, true, "eb77ead5c3abb6da6034d3cf6cfeb438")
        val FINGER_HEART = SimGift(5487, "Finger Heart", 5, true, "a4c4dc437fd3a6632aba149769491f49.png")
        val DONUT = SimGift(5879, "Doughnut", 30, true, "4e7ad6bdf0a1d860c538f38026d4e812")
        val HAT = SimGift(6104, "Hat and Mustache", 99, false, "2f1e4f3f5c728ffbfa35705b480fdc92")
        val HAND_HEART = SimGift(5660, "Hand Heart", 100, false, "alisg/webcast-sg/resource/374dfe46d5b09ce1db19be06202d34f5.png")
        val MONEY_GUN = SimGift(7168, "Money Gun", 500, false, "e0589e95a2b41970f0f30f6202f5fce6")
        val GALAXY = SimGift(11046, "Galaxy", 1000, false, "resource/79a02148079526539f7599150da9fd28.png")
        val LION = SimGift(6369, "Lion", 29999, false, "4fb89af2082a290b37d704e20f4fe729")
        /** Those whose picture is known without a connection to a LIVE. */ val KNOWN = listOf(ROSE, FINGER_HEART, ROSA, TWINKLE, VOTE, DONUT, HAT, HAND_HEART, MONEY_GUN, GALAXY, LION)
        val GIFTS = listOf(ROSE, FINGER_HEART, DONUT, HAT, GALAXY, LION)
        /** What invented viewers write. */
        val SAID = listOf("gg bang, mantap", "lepas ni siapa main?", "savage tadi lawa 🔥", "hi abang, baru sampai", "push tower dulu bang", "bang main lagi tak", "nice 👍", "map dah nampak musuh", "jom like sampai 8k", "skin apa tu?", "terbaik la abang ni", "😂😂😂", "boleh join tak lepas ni?")
        private val NAMES = listOf("Aisyah", "小雨", "Danial 🎮", "Mei Ling", "Raj", "ياسمين", "Hafiz", "Siti", "Kumar", "Alex", "น้ำฝน", "Farah ✨")
    }
}

/** A pretend LIVE for the Testing screen: the whole monitoring path runs, with no network at all. */
class SimConnector(private val eventsPerSecond: Double, private val dropAfterSec: Int? = null, seed: Long = System.currentTimeMillis()) : LiveConnector {
    private val roomId = 7_000_000_000_000_000_000L + (seed and 0xffffff)
    private val factory = SimFactory(seed, roomId)
    private val pending = ArrayDeque<List<RawMessage>>()
    private var likes = 0L
    private val startedAt = System.currentTimeMillis()

    override suspend fun lookup(username: String) = Lookup.Live(Room(roomId.toString(), username, title = "Simulated LIVE", startedAt = startedAt))

    fun inject(messages: List<RawMessage>) { synchronized(pending) { pending.addLast(messages) } }
    fun make(build: SimFactory.() -> List<RawMessage>) = synchronized(pending) { pending.addLast(factory.build()) }

    override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) {
        sink.opened(System.currentTimeMillis())
        val began = System.currentTimeMillis()
        val step = 200L
        var debt = 0.0
        while (dropAfterSec == null || System.currentTimeMillis() - began < dropAfterSec * 1000L) {
            debt += eventsPerSecond * step / 1000
            val batch = ArrayList<RawMessage>()
            synchronized(pending) {
                while (debt >= 1) { batch += random(); debt -= 1 }
                while (pending.isNotEmpty()) batch += pending.removeFirst()
            }
            if (batch.isNotEmpty()) sink.messages(batch, null)
            delay(step)
        }
    }

    private fun random(): List<RawMessage> = with(factory) {
        // Every third invented user is a fan. In a real LIVE they are rare, and each of them is announced.
        val n = (rnd.nextDouble() * rnd.nextDouble() * 400).toInt(); val u = users[if (n % 3 == 2 && rnd.nextInt(8) != 0) n - 2 else n]
        // Half of them follow already. Some press Follow again and again.
        val f = following.getOrPut(u.id) { n / 3 % 2 }
        when (rnd.nextInt(100)) {
            in 0..34 -> { val n = rnd.nextInt(1, 40); likes += n; listOf(like(u, n, likes)) }
            in 35..54 -> listOf(chat(u, SimFactory.SAID[(likes + n).toInt() % SimFactory.SAID.size]))
            in 55..69 -> listOf(join(u))
            in 70..77 -> listOf(viewers(150L + rnd.nextInt(60)))
            in 78..84 -> { following[u.id] = 0; val away = if (f > 0) listOf(join(u)) else emptyList(); (away + follow(u)).also { following[u.id] = 1 } }
            in 85..88 -> listOf(share(u))
            89 -> listOf(if (rnd.nextBoolean()) subscribe(u) else superFan(u))
            in 90..96 -> streak(u, if (rnd.nextInt(4) == 0) SimFactory.FINGER_HEART else SimFactory.ROSE, rnd.nextInt(1, 12), stepMs = 20)
            in 97..98 -> listOf(gift(u, SimFactory.HAT))
            else -> listOf(gift(u, if (rnd.nextInt(5) == 0) SimFactory.LION else SimFactory.GALAXY))
        }
    }
}
