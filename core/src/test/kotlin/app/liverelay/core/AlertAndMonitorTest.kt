package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.LiveStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class AlertTest {
    private var now = T0
    private val f = SimFactory(3, now = { T0 }); private val norm = Normalizer("d"); private val log = ArrayList<Pair<AlertOutcome, AlertKind>>(); private val out get() = log.map { it.first }
    private fun ev(r: RawMessage, room: String = ROOM) = (norm.normalize(r, room) as Normalizer.Result.Event).event
    private val bell = "file:/s/bell.wav"; private val voice = "file:/s/voice.wav"; private val horn = "file:/s/horn.wav"
    // Without Gift Combo, which has tests of its own (ViewersTest): here it is about the ordinary pop-up of a gift.
    private val withSounds = AlertConfig(follow = AlertRule(sound = voice), gift = AlertRule(sound = bell), combo = AlertRule(enabled = false))
    private var places = 3
    private fun engine(c: AlertConfig = withSounds) = AlertEngine(c, { now }, { places }) { k, _, o, _ -> log += o to k }
    private fun AlertEngine.wait(ms: Long) { repeat((ms / 100).toInt()) { now += 100; tick() } }
    private fun AlertEngine.sounds() = generateSequence { nextSound() }.map { it.sound }.toList()
    private fun AlertEngine.names() = cards.value.map { it.name }
    /** Plays like a loudspeaker: one after another, each [length] long. Returns when each sound began. */
    private fun AlertEngine.play(ms: Long, length: Long = 1_200): List<Pair<Long, String>> { val r = ArrayList<Pair<Long, String>>(); val begin = now; var free = now; while (now < begin + ms) { if (now >= free) nextSound()?.let { r += now - begin to it.sound; free = now + length }; now += 100; tick() }; return r }

    @Test fun `twenty taps are one pop-up with a rising number and one sound`() {
        val e = engine(); val all = f.streak(f.users[0], SimFactory.ROSE, 20); val seen = ArrayList<Long>(); var heard = 0
        for (m in all) { e.offer(ev(m)); seen += e.cards.value.single().gifts.single().count; heard += e.sounds().size; now += 250 }
        assertEquals((1L..20L).toList() + 20L, seen); assertEquals(1, heard); assertEquals("Aisyah", e.names().single())
        e.wait(2_000); assertEquals(1, e.cards.value.size); e.wait(1_000); assertTrue(e.cards.value.isEmpty()); assertFalse(e.active.value)
    }
    @Test fun `two people sending at once and two follows - everyone has a pop-up and a sound, none overlap or repeat`() {
        val e = engine(); val a = f.streak(f.users[0], SimFactory.ROSE, 20).map { ev(it) }; val b = f.streak(f.users[7], SimFactory.FINGER_HEART, 15).map { ev(it) }; val heard = ArrayList<Pair<Long, String>>(); val people = LinkedHashSet<String>(); var free = 0L
        for (t in 0..100) { if (t % 3 == 0) { a.getOrNull(t / 3)?.let(e::offer); if (t >= 6) b.getOrNull(t / 3 - 2)?.let(e::offer) }; if (t == 20) e.offer(ev(f.follow(f.users[11]))); if (t == 30) e.offer(ev(f.follow(f.users[2])))
            e.tick(); people += e.names(); assertTrue(e.cards.value.size <= 3); if (t * 100L >= free) e.nextSound()?.let { heard += t * 100L to it.sound; free = t * 100L + 1_300 }; now += 100 }
        assertEquals(setOf(f.users[0].nickname, f.users[7].nickname, f.users[11].nickname, f.users[2].nickname), people); assertEquals(listOf(bell, bell, voice, voice), heard.map { it.second }); assertTrue(heard.zipWithNext().all { (x, y) -> y.first - x.first >= 1_300 }, "$heard")
        assertTrue(e.cards.value.isEmpty() || now < T0 + 10_200)
    }
    @Test fun `four sounds wait in line and are over within six seconds`() {
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1))); e.offer(ev(f.gift(f.users[1], SimFactory.ROSE, 1))); e.offer(ev(f.follow(f.users[2]))); e.offer(ev(f.follow(f.users[3])))
        val r = e.play(8_000); assertEquals(listOf(bell, bell, voice, voice), r.map { it.second }); assertTrue(r.last().first + 1_200 <= 6_000, "$r")
    }
    @Test fun `pop-ups make room for a donation, wait, and nobody is lost or rings twice`() {
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, true))); e.wait(500); e.offer(ev(f.follow(f.users[1]))); e.offer(ev(f.follow(f.users[2]))); assertEquals(3, e.cards.value.size); assertEquals(3, e.sounds().size); e.wait(500)
        places = 1; e.wait(200); assertEquals(listOf(f.users[0].nickname), e.names()); places = 0; e.wait(200); assertTrue(e.cards.value.isEmpty()); assertTrue(e.active.value)
        e.offer(ev(f.gift(f.users[4], SimFactory.LION, 1, true))); e.offer(ev(f.follow(f.users[5]))); e.wait(6_000); assertTrue(e.cards.value.isEmpty()); assertTrue(e.sounds().isEmpty(), "a sound comes with its pop-up")
        places = 3; val people = LinkedHashSet<String>(); val heard = ArrayList<String>(); repeat(120) { e.wait(100); people += e.names(); assertTrue(e.cards.value.size <= 3); heard += e.sounds() }
        assertEquals(listOf(0, 1, 2, 4, 5).map { f.users[it].nickname }.toSet(), people); assertEquals(listOf(voice), heard, "a big gift has no sound of its own here"); assertFalse(e.active.value); assertTrue(AlertOutcome.SKIPPED_LATE !in out)
    }
    @Test fun `the end marker that comes later does not bring the pop-up back`() {
        val e = engine(); val all = f.streak(f.users[0], SimFactory.ROSE, 5); all.dropLast(1).forEach { e.offer(ev(it)) }; e.sounds(); e.wait(5_000); assertTrue(e.cards.value.isEmpty()); e.offer(ev(all.last())); assertTrue(e.cards.value.isEmpty()); assertTrue(e.sounds().isEmpty())
    }
    @Test fun `someone who stops and sends again later rings again, someone still on screen does not`() {
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 3, true))); assertEquals(listOf(bell), e.sounds()); e.wait(1_000)
        e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 2, true))); assertTrue(e.sounds().isEmpty()); assertEquals(5, e.cards.value.single().gifts.single().count)
        e.wait(4_000); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, true))); assertEquals(listOf(bell), e.sounds()); assertEquals(1, e.cards.value.single().gifts.single().count)
    }
    @Test fun `a streak that pauses and goes on shows again without a second sound`() {
        val e = engine(); val g = f.nextGroup(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 3, false, g))); e.sounds(); e.wait(5_000); assertTrue(e.cards.value.isEmpty())
        e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 4, false, g))); assertEquals(4, e.cards.value.single().gifts.single().count); assertTrue(e.sounds().isEmpty())
    }
    @Test fun `streaks without a group id start again at one`() {
        val e = engine(); (1..3).forEach { e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, it, false, null))) }; e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 3, true, null))); assertEquals(3, e.cards.value.single().gifts.single().count); e.sounds(); e.wait(5_000)
        e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, false, null))); assertEquals(1, e.cards.value.single().gifts.single().count); assertEquals(listOf(bell), e.sounds())
    }
    @Test fun `different gifts of one person share a pop-up, the most valuable first`() {
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 4, true))); e.offer(ev(f.gift(f.users[0], SimFactory.HAT))); e.offer(ev(f.gift(f.users[0], SimFactory.HAT)))
        assertEquals(listOf("Hat and Mustache" to 2L, "Rose" to 4L), e.cards.value.single().gifts.map { it.name to it.count }); assertEquals(listOf(bell), e.sounds())
    }
    @Test fun `follow, unfollow, follow again is announced once in a LIVE`() {
        val e = engine(); repeat(3) { e.offer(ev(f.follow(f.users[0]))); e.wait(4_000) }; assertEquals(2, out.count { it == AlertOutcome.SUPPRESSED_COOLDOWN }); val left = e.sounds().size; assertEquals(1, left + log.count { it.first == AlertOutcome.SKIPPED_LATE })
        e.offer(ev(f.follow(f.users[0]), "7000000000000000009")); assertEquals(1, e.cards.value.size)
    }
    @Test fun `gifts never push follows out, also when three people keep sending`() {
        val e = engine(); val g = (0..2).map { f.nextGroup() }; fun tap(n: Int) = g.forEachIndexed { i, id -> e.offer(ev(f.gift(f.users[i], SimFactory.ROSE, n, false, id))) }
        var n = 1; tap(n); assertEquals(3, e.cards.value.size); repeat(4) { now += 500; tap(++n) }; e.offer(ev(f.follow(f.users[9]))); val asked = now
        while (f.users[9].nickname !in e.names()) { now += 500; tap(++n); e.tick(); assertTrue(now - asked <= 3_000) }
        assertEquals(3, e.cards.value.size); repeat(20) { now += 500; tap(++n); e.tick() }; assertEquals(setOf(0, 1, 2).map { f.users[it].nickname }.toSet(), e.names().toSet()); assertEquals(3, e.sounds().size + out.count { it == AlertOutcome.SKIPPED_LATE } - 1)
    }
    @Test fun `people who keep sending make room, so that everyone has a turn`() {
        val e = engine(); val ids = (0..5).map { f.nextGroup() }; val seen = HashSet<String>(); for (n in 1..40) { ids.forEachIndexed { i, id -> e.offer(ev(f.gift(f.users[i], SimFactory.ROSE, n, false, id))) }; now += 250; e.tick(); seen += e.names(); assertTrue(e.cards.value.size <= 3) }
        assertEquals(6, seen.size)
    }
    @Test fun `thirty follows at once - turns for ten seconds, then the rest together, and nobody is lost`() {
        val e = engine(); repeat(30) { e.offer(ev(f.follow(f.users[it]))) }; val alone = LinkedHashSet<String>(); var more = 0; val heard = e.let { val r = ArrayList<String>(); var free = 0L; for (t in 0..250) { e.tick(); e.cards.value.forEach { c -> alone += c.name; more = maxOf(more, c.others) }; if (t * 100L >= free) e.nextSound()?.let { r += it.sound; free = t * 100L + 1_300 }; now += 100 }; r }
        assertEquals(30, alone.size + more); assertEquals(more, out.count { it == AlertOutcome.MERGED }); assertTrue(more in 10..20, "$more"); assertEquals(alone.size, heard.size + out.count { it == AlertOutcome.SKIPPED_LATE }); assertTrue(e.cards.value.isEmpty())
    }
    @Test fun `the biggest gifts come first and are never put together`() {
        val e = engine(withSounds.copy(bigGift = AlertRule(sound = horn))); (10..40).forEach { e.offer(ev(f.gift(f.users[it], SimFactory.ROSE, 1, true))) }; e.wait(3_000); e.offer(ev(f.gift(f.users[0], SimFactory.LION))); e.offer(ev(f.gift(f.users[1], SimFactory.GALAXY)))
        e.wait(100); assertEquals(2, e.cards.value.count { it.kind == AlertKind.BIG_GIFT }, "big gifts are up at once"); assertEquals(3, e.cards.value.size); assertEquals(horn, e.nextSound()!!.sound); e.wait(12_000); assertTrue(log.none { it.first == AlertOutcome.MERGED && it.second == AlertKind.BIG_GIFT })
    }
    @Test fun `TikTok says which gifts have an animation, and it is not stored`() {
        val heart = ev(f.gift(f.users[0], SimFactory.HAND_HEART)); assertTrue(heart.gift!!.animated); assertFalse(ev(f.gift(f.users[0], SimFactory.ROSE)).gift!!.animated); val text = LiveJson.encodeToString(GiftData.serializer(), heart.gift!!); assertFalse("animated" in text, text); assertEquals(heart.gift!!.copy(animated = false), LiveJson.decodeFromString(GiftData.serializer(), text))
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.FINGER_HEART, 1, true))); assertEquals(0, e.cards.value.single().scene!!.tier); assertEquals(listOf(1, 1, 2, 3, 3), listOf(null, 100, 500, 1_000, 29_999).map { GiftScene(1, "1", null, it).tier })
        val off = engine(withSounds.copy(popup = PopupConfig(animate = false))); off.offer(ev(f.gift(f.users[0], SimFactory.GALAXY))); assertNull(off.cards.value.single().scene)
    }
    @Test fun `the gifts sent the most have an animation of their own`() {
        val e = engine(); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, true))); val s = e.cards.value.single().scene!!; assertEquals(GiftAct.ROSE to 1_550L, s.act to s.length); e.wait(1_000); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, true))); assertSame(s, e.cards.value.single().scene, "once for a pop-up"); e.wait(5_000); assertTrue(e.cards.value.isEmpty())
        // Known by the number TikTok gives them, and by their name in case that changes.
        assertEquals(listOf(GiftAct.TWINKLE, GiftAct.VOTE, GiftAct.ROSA, GiftAct.ROSE, null), listOf(GiftAct.of("1499230", null), GiftAct.of("13651", "x"), GiftAct.of("1", "rosa"), GiftAct.of("5655", "Rosa"), GiftAct.of("1", "Donut")))
    }
    @Test fun `every other gift makes a short jump, once`() {
        val e = engine(); val id = f.nextGroup(); fun roses(n: Int) { e.offer(ev(f.gift(f.users[0], SimFactory.FINGER_HEART, n, n == 4, id))) }
        roses(1); val s = e.cards.value.single().scene!!; assertTrue(s.small && s.length in 400L..600L, "${s.length}"); for (n in 2..4) { e.wait(2_900); roses(n); assertSame(s, e.cards.value.single().scene) }
        e.wait(2_900); e.offer(ev(f.gift(f.users[0], SimFactory.FINGER_HEART, 1, true))); assertSame(s, e.cards.value.single().scene, "also after ten seconds, while the pop-up is up")
        // In a combo the gift stands there already and grows with the number, so nothing jumps.
        val c = engine(withSounds.copy(combo = AlertRule())); val g = f.nextGroup(); for (n in 1..30) { c.offer(ev(f.gift(f.users[3], SimFactory.FINGER_HEART, n, false, g))); c.wait(500) }; val first = c.cards.value.single().also { assertEquals(AlertKind.COMBO, it.kind) }.scene!!; c.offer(ev(f.gift(f.users[3], SimFactory.DONUT, 1, true))); assertEquals(first.id, c.cards.value.single().scene!!.id)
        // A dear one is never small, also when TikTok says nothing. One that TikTok marks is not either, however cheap.
        fun scene(g: app.liverelay.core.sim.SimGift): GiftScene { val x = engine(); x.offer(ev(f.gift(f.users[0], g))); return x.cards.value.single().scene!! }
        assertFalse(scene(SimFactory.HAT.copy(animated = false)).small); assertTrue(scene(SimFactory.DONUT).small); assertFalse(scene(SimFactory.FINGER_HEART.copy(animated = true)).small)
    }
    @Test fun `a gift with an animation can be read as long as any other, once it has landed`() {
        for (g in listOf(SimFactory.HAND_HEART, SimFactory.MONEY_GUN, SimFactory.GALAXY)) { val e = engine(); e.offer(ev(f.gift(f.users[0], g))); val s = e.cards.value.single().scene!!; assertEquals(SimFactory.run { listOf(HAND_HEART, MONEY_GUN, GALAXY) }.indexOf(g) + 1, s.tier); val begin = now; while (e.cards.value.isNotEmpty()) { assertSame(s, e.cards.value.single().scene); now += 10; e.tick() }; assertTrue(now - begin in s.length + 3_000..s.length + 3_010, "${now - begin}"); e.sounds(); assertFalse(e.active.value) }
        // Also when others are waiting.
        val e = engine(); places = 1; e.offer(ev(f.gift(f.users[0], SimFactory.HAND_HEART))); val length = e.cards.value.single().scene!!.length; e.offer(ev(f.gift(f.users[1], SimFactory.ROSE, 1, true))); e.wait(length / 100 * 100 + 2_900); assertEquals(listOf(f.users[0].nickname), e.names()); e.wait(200); assertEquals(listOf(f.users[1].nickname), e.names())
    }
    @Test fun `the same gift is not made large all the time, a dearer one goes first`() {
        val e = engine(); fun give(g: app.liverelay.core.sim.SimGift) { e.offer(ev(f.gift(f.users[0], g))) }; fun scene() = e.cards.value.single().scene!!
        give(SimFactory.HAND_HEART); val first = scene(); e.wait(500); give(SimFactory.HAND_HEART); assertSame(first, scene()); assertEquals(2, e.cards.value.single().gifts.single().count)
        give(SimFactory.GALAXY); val dear = scene(); assertEquals(3, dear.tier); assertNotEquals(first.id, dear.id); e.wait(500); give(SimFactory.MONEY_GUN); assertSame(dear, scene(), "a cheaper one does not interrupt"); e.wait(2_500); give(SimFactory.MONEY_GUN); assertEquals(2, scene().tier, "afterwards it has its turn")
        e.wait(2_500); give(SimFactory.HAND_HEART); assertEquals(2, scene().tier, "too soon after the last one"); e.wait(2_500); give(SimFactory.ROSE); e.wait(2_500); give(SimFactory.HAND_HEART); assertEquals(1, scene().tier); assertNotEquals(first.id, scene().id)
    }
    @Test fun `an animation waits with its pop-up and is not repeated when that comes back`() {
        val e = engine(); places = 0; e.offer(ev(f.gift(f.users[0], SimFactory.HAND_HEART))); e.offer(ev(f.gift(f.users[0], SimFactory.MONEY_GUN))); e.wait(4_000); assertTrue(e.cards.value.isEmpty()); places = 1; e.wait(100); assertEquals(2, e.cards.value.single().scene!!.tier); e.wait(1_000)
        places = 0; e.wait(300); places = 1; e.wait(100); assertNull(e.cards.value.single().scene); assertEquals(2, e.cards.value.single().gifts.size); e.wait(3_100); assertTrue(e.cards.value.isEmpty())
        // Five in a row are a combo, which keeps its number; the gift is made large above it.
        val c = engine(withSounds.copy(combo = AlertRule())); repeat(5) { c.offer(ev(f.gift(f.users[3], SimFactory.HAND_HEART))); c.wait(300) }; c.cards.value.single().let { assertEquals(AlertKind.COMBO, it.kind); assertNotNull(it.scene) }
    }
    @Test fun `a streak that reaches the value of a big gift becomes one, with its sound once`() {
        val e = engine(withSounds.copy(bigGiftCoins = 100, bigGift = AlertRule(sound = horn))); val g = f.nextGroup(); val heard = ArrayList<String>(); for (n in 1..30) { e.offer(ev(f.gift(f.users[0], SimFactory.FINGER_HEART, n, false, g))); heard += e.sounds(); now += 200 }
        assertEquals(listOf(bell, horn), heard); assertEquals(AlertKind.BIG_GIFT, e.cards.value.single().kind)
        // With big gifts switched off they are ordinary gifts.
        val o = engine(withSounds.copy(bigGift = AlertRule(enabled = false, sound = horn))); o.offer(ev(f.gift(f.users[1], SimFactory.LION))); assertEquals(AlertKind.GIFT, o.cards.value.single().kind); assertEquals(listOf(bell), o.sounds())
    }
    @Test fun `an alert without a sound shows its pop-up in silence`() { val e = engine(AlertConfig()); e.offer(ev(f.gift(f.users[0], SimFactory.LION))); e.offer(ev(f.follow(f.users[1]))); assertEquals(2, e.cards.value.size); assertTrue(e.sounds().isEmpty()); assertEquals(listOf(AlertOutcome.SHOWN, AlertOutcome.SHOWN), out) }
    @Test fun `subscribers and Super Fans are silent and hidden until they get a sound, and again when it is taken away`() {
        val e = engine(); e.offer(ev(f.subscribe(f.users[0]))); e.offer(ev(f.superFan(f.users[1]))); assertTrue(e.cards.value.isEmpty()); assertEquals(listOf(AlertOutcome.SUPPRESSED_DISABLED, AlertOutcome.SUPPRESSED_DISABLED), out)
        val c = withSounds.withSound(AlertKind.SUBSCRIBE, horn); assertTrue(c.isOn(AlertKind.SUBSCRIBE)); e.configure(c); e.offer(ev(f.subscribe(f.users[0]))); assertEquals(1, e.cards.value.size); assertEquals(listOf(horn), e.sounds())
        assertFalse(c.withSound(AlertKind.SUBSCRIBE, "").isOn(AlertKind.SUBSCRIBE)); assertFalse(c.withoutSound(horn).isOn(AlertKind.SUBSCRIBE)); assertTrue(c.withoutSound(bell).let { it.isOn(AlertKind.GIFT) && it.gift.sound.isEmpty() })
    }
    @Test fun `a new Super Fan is thanked once, also when TikTok reports a subscription as well`() {
        val c = withSounds.withSound(AlertKind.SUBSCRIBE, horn).withSound(AlertKind.SUPER_FAN, horn); val e = engine(c); e.offer(ev(f.superFan(f.users[0], T0))); e.offer(ev(f.subscribe(f.users[0], time = T0 + 10))); assertEquals(AlertKind.SUPER_FAN, e.cards.value.single().kind); assertEquals(1, e.sounds().size)
        now += 61_000; e.offer(ev(f.subscribe(f.users[0], time = T0 + 61_000))); assertEquals(1, e.sounds().size)
        val o = engine(c.withSound(AlertKind.SUPER_FAN, "")); o.offer(ev(f.superFan(f.users[1], T0))); o.offer(ev(f.subscribe(f.users[1], time = T0))); assertEquals(AlertKind.SUBSCRIBE, o.cards.value.single().kind)
    }
    @Test fun `shares, likes, chat and recovered events never alert`() {
        val e = engine(); listOf(f.share(f.users[0]), f.like(f.users[0], 5, 6_000), f.chat(f.users[0], "hi"), f.join(f.users[0])).forEach { e.offer(ev(it)) }; assertFalse(e.active.value); assertTrue(log.isEmpty())
        e.offer(ev(f.gift(f.users[0], SimFactory.LION)), live = false); assertFalse(e.active.value); assertEquals(listOf(AlertOutcome.SKIPPED_RECOVERED), out)
    }
    @Test fun `small gifts can be left out until they add up`() {
        val e = engine(withSounds.copy(minGiftCoins = 10)); val g = f.nextGroup(); (1..9).forEach { e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, it, false, g))) }; assertTrue(e.cards.value.isEmpty()); assertEquals(1, out.size)
        e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 10, false, g))); assertEquals(10, e.cards.value.single().gifts.single().count); assertEquals(listOf(bell), e.sounds())
    }
    @Test fun `one gift can have its own sound`() {
        val e = engine(withSounds.copy(gift = AlertRule(enabled = false), giftRules = listOf(GiftRule("galaxy", AlertRule(sound = horn))))); e.offer(ev(f.gift(f.users[0], SimFactory.ROSE, 1, true))); assertTrue(e.cards.value.isEmpty())
        e.offer(ev(f.gift(f.users[0], SimFactory.GALAXY))); assertEquals(listOf(horn), e.sounds())
    }
    @Test fun `without pop-ups the sounds still play once each`() {
        val e = engine(withSounds.copy(popup = PopupConfig(enabled = false))); f.streak(f.users[0], SimFactory.ROSE, 9).forEach { e.offer(ev(it)) }; repeat(4) { e.offer(ev(f.follow(f.users[it + 1]))) }; assertTrue(e.cards.value.isEmpty()); assertEquals(listOf(bell, voice, voice, voice, voice), e.sounds()); e.wait(3_100); assertFalse(e.active.value)
    }
    @Test fun `a phone held sideways shows two at a time, one of each side`() { places = 2; val e = engine(); repeat(3) { e.offer(ev(f.gift(f.users[it], SimFactory.ROSE, 1, true))) }; e.offer(ev(f.follow(f.users[5]))); e.wait(4_700); assertEquals(2, e.cards.value.size); assertTrue(e.cards.value.any { it.kind == AlertKind.FOLLOW }) }
    @Test fun `switching alerts off clears the screen at once`() { val e = engine(); e.offer(ev(f.follow(f.users[0]))); e.configure(withSounds.copy(enabled = false)); assertTrue(e.cards.value.isEmpty()); assertTrue(e.sounds().isEmpty()); e.offer(ev(f.follow(f.users[1]))); assertTrue(e.cards.value.isEmpty()) }
    @Test fun `a flood of gifts stays within limits`() {
        val e = engine(); val began = System.nanoTime(); for (i in 0 until 5_000) { e.offer(ev(f.gift(f.users[i], if (i % 500 == 0) SimFactory.LION else SimFactory.HAT))); if (i % 50 == 0) { now += 100; e.tick(); e.nextSound() } }; e.wait(60_000)
        val ms = (System.nanoTime() - began) / 1_000_000; println("ALERTS 5000 gifts in 10 s: $ms ms"); e.sounds(); assertFalse(e.active.value); assertTrue(ms < 10_000); assertTrue(log.none { it.first == AlertOutcome.MERGED && it.second == AlertKind.BIG_GIFT })
    }
    @Test fun `settings of version 1_1 are read, and the old tones are gone`() {
        val old = """{"globalCooldownSec":2,"likeStep":500,"streakAtStart":true,"gift":{"sound":"tone:bell","speak":true,"template":"hi","cooldownSec":5},"follow":{"sound":"file:/x/a.wav","enabled":false},"share":{"enabled":true},"subscribe":{"sound":"tone:fanfare"},"likes":{"sound":"tone:pop"},"giftRules":[{"minCoins":1000,"rule":{"sound":"tone:fanfare"}},{"giftName":"Rose","rule":{"sound":"file:/x/b.wav"}}]}"""
        val c = LiveJson.decodeFromString(AlertConfig.serializer(), old).cleaned(); assertEquals("", c.gift.sound); assertTrue(c.isOn(AlertKind.GIFT)); assertEquals("file:/x/a.wav", c.follow.sound); assertFalse(c.isOn(AlertKind.FOLLOW)); assertFalse(c.isOn(AlertKind.SUBSCRIBE)); assertEquals(listOf("Rose"), c.giftRules.map { it.giftName })
        assertEquals(c, LiveJson.decodeFromString(AlertConfig.serializer(), LiveJson.encodeToString(AlertConfig.serializer(), c)))
    }
}

class SoundTest {
    private fun tone(silenceBefore: Double, length: Double, silenceAfter: Double, loud: Double, rate: Int = 44_100, ch: Int = 2): Pcm { val n = ((silenceBefore + length + silenceAfter) * rate).toInt(); return Pcm(ShortArray(n * ch) { i -> val t = (i / ch).toDouble() / rate; if (t < silenceBefore || t > silenceBefore + length) (i % 3 - 1).toShort() else (Math.sin(t * 2 * Math.PI * 440) * loud * 32767).toInt().toShort() }, rate, ch) }
    private fun Pcm.loudest(): Double { val w = rate / 10 * channels; return (0..samples.size - w step w).maxOf { i -> Math.sqrt((i until i + w).sumOf { (samples[it] / 32768.0).let { v -> v * v } } / w) } }

    @Test fun `silence is cut and quiet and loud sounds end up equally loud`() {
        for (loud in listOf(0.03, 0.2, 0.95)) { val p = SoundPrep.prepare(tone(0.7, 1.0, 1.3, loud)); assertTrue(p.seconds in 0.98..1.05, "${p.seconds}"); assertEquals(0.22, p.loudest(), 0.03); assertTrue(p.samples.all { Math.abs(it.toInt()) < 32_000 }) }
        // The sound begins within a hundredth of a second and ends in silence.
        val p = SoundPrep.prepare(tone(0.7, 1.0, 1.3, 0.5)); assertTrue(p.samples.take(p.rate / 40 * p.channels).any { Math.abs(it.toInt()) > 1_000 }); assertTrue(p.samples.takeLast(20).all { Math.abs(it.toInt()) < 600 })
    }
    @Test fun `long sounds are shortened and silent files refused`() { assertEquals(10.0, SoundPrep.prepare(tone(0.0, 14.0, 0.0, 0.5, 8_000, 1)).seconds, 0.01); assertFailsWith<IllegalArgumentException> { SoundPrep.prepare(tone(1.0, 0.0, 1.0, 0.5)) } }
    @Test fun `a WAV file survives writing and reading`() { val p = tone(0.0, 0.2, 0.0, 0.4, 48_000, 1); val r = Pcm.fromWav(p.wav()); assertContentEquals(p.samples, r.samples); assertEquals(48_000 to 1, r.rate to r.channels); assertFailsWith<IllegalArgumentException> { Pcm.fromWav(ByteArray(100)) } }
    @Test fun `sounds keep their own files and can be removed`() {
        val d = java.nio.file.Files.createTempDirectory("lr-snd").toFile(); val l = SoundLibrary(d); val p = tone(0.1, 0.3, 0.1, 0.5); val a = l.add("../../thank you <3.mp3", p); val b = l.add("thank you 3.mp3", p)
        assertEquals(listOf("thank you 3", "thank you 3 2"), l.list().map { SoundLibrary.name(it) }); assertNotEquals(a, b); assertTrue(java.io.File(a.drop(5)).canonicalPath.startsWith(d.canonicalPath)); l.delete(a); assertFalse(l.exists(a)); assertTrue(l.exists(b))
        val outside = java.io.File(d.parentFile, "lr-keep.wav").apply { writeText("x") }; l.delete("file:${outside.path}"); assertTrue(outside.exists()); outside.delete()
    }
}

class MonitorTest {
    private val fast = MonitorConfig(backoffMs = listOf(20, 20, 20), waitPollMs = 30, batchMs = 5, aliveMs = 20)
    private class Fake(val script: MutableList<suspend (LiveConnector.Sink) -> Unit>, var lookups: MutableList<Any> = mutableListOf()) : LiveConnector {
        var streams = 0
        override suspend fun lookup(username: String): Lookup = when (val r = lookups.removeFirstOrNull() ?: Lookup.Live(Room(ROOM, username, "999", startedAt = null))) { is Exception -> throw r; else -> r as Lookup }
        override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) { streams++; sink.signRequest(); (script.removeFirstOrNull() ?: { it.opened(null); awaitCancellation() })(sink) }
    }
    private fun run(fake: Fake, store: LiveStore = memoryStore(clock = System::currentTimeMillis), config: MonitorConfig = fast, block: suspend CoroutineScope.(Monitor, LiveStore, Diagnostics) -> Unit) = runBlocking {
        withTimeout(20_000) { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val d = Diagnostics(null); val m = Monitor(store, fake, scope, d, config); try { block(m, store, d) } finally { scope.cancel() } }
    }
    private val f = SimFactory(4)
    private suspend fun Monitor.until(p: (MonitorState) -> Boolean) = state.first(p)

    @Test fun `a full input buffer slows reception without losing the tail at stop`() {
        val sent = CompletableDeferred<Unit>()
        val messages = List(2500) { f.chat(f.users[1], "burst $it") }
        val fake = Fake(mutableListOf({ sink ->
            sink.opened(null)
            sink.messages(messages, null)
            sent.complete(Unit)
            awaitCancellation()
        }))
        run(fake, config = MonitorConfig()) { m, store, _ ->
            m.start("streamer")
            sent.await()
            val id = m.state.value.sessionId!!
            m.stop()
            assertEquals(2500, store.chatAfter(id, 0, 3000).size)
        }
    }
    @Test fun stopFlush() {
        val sent = CompletableDeferred<Unit>()
        val fake = Fake(mutableListOf({ s -> s.opened(null); s.messages(listOf(f.gift(f.users[1], SimFactory.LION)), null); sent.complete(Unit); awaitCancellation() }))
        run(fake, config=MonitorConfig()) { m, store, d ->
            m.start("streamer"); sent.await(); delay(30)
            val id=m.state.value.sessionId!!
            m.stop()
            assertEquals(1,store.stats(id).giftCount)
        }
    }
    @Test fun failedResume() {
        val fake=Fake(mutableListOf(),MutableList<Any>(3){ConnectorException(ConnectorException.Kind.PROTOCOL,"bad response")})
        run(fake) { m, store, _ ->
            m.start("streamer"); m.until { it.phase==Phase.FAILED }
            assertFalse(m.resumeIfWanted())
        }
    }
    @Test fun reconnectNow() {
        val fake=Fake(mutableListOf())
        run(fake,config=fast.copy(backoffMs=listOf(60000))) { m, _, _ ->
            m.start("streamer"); m.until { it.phase==Phase.CONNECTED }; delay(100); m.reconnect()
            withTimeout(3000) { m.until { fake.streams == 2 && it.phase == Phase.CONNECTED } }; m.stop()
        }
    }
    @Test fun `disconnects reconnect into the same session and overlap is not double counted`() {
        val a = f.streak(f.users[0], SimFactory.ROSE, 6); val b = listOf(f.gift(f.users[1], SimFactory.LION))
        val fake = Fake(mutableListOf({ s -> s.opened(null); s.messages(a, "c1") }, { s -> s.opened(null); s.messages(a + b, null); awaitCancellation() }))
        run(fake) { m, store, d ->
            m.start("@Streamer"); m.until { fake.streams == 2 && it.phase == Phase.CONNECTED }; delay(200)
            val id = m.state.value.sessionId!!
            assertEquals(1, store.sessions().size); assertEquals(7, store.stats(id).giftCount); assertEquals(a.size.toLong(), d.duplicates.get())
            m.stop(); assertEquals(Phase.IDLE, m.state.value.phase); assertTrue(store.spans(id).all { it.ended_at != null }); assertEquals(listOf("DISCONNECT", "USER"), store.spans(id).map { it.end_reason })
        }
    }
    @Test fun `a returning network ends the wait, but not one the server asked for`() {
        val slow = fast.copy(backoffMs = listOf(60_000))
        val fake = Fake(mutableListOf(), mutableListOf(ConnectorException(ConnectorException.Kind.NETWORK, "no route")))
        run(fake, config = slow) { m, _, _ -> m.start("streamer"); m.until { it.phase == Phase.RECONNECTING }; delay(100); assertEquals(0, fake.streams); m.networkBack(); withTimeout(3_000) { m.until { it.phase == Phase.CONNECTED } } }
        val limited = Fake(mutableListOf(), mutableListOf(ConnectorException(ConnectorException.Kind.RATE_LIMITED, "slow down", 60_000)))
        run(limited, config = slow) { m, _, _ -> m.start("streamer"); m.until { it.phase == Phase.RECONNECTING }; delay(100); m.networkBack(); delay(900); assertEquals(0, limited.streams) }
    }
    @Test fun `pause does not end the session, end does`() {
        val fake = Fake(mutableListOf({ s -> s.opened(null); s.messages(listOf(f.control(1)), null); delay(150); s.messages(listOf(f.control(2)), null); delay(100); s.messages(listOf(f.control(3)), null); awaitCancellation() }))
        run(fake) { m, store, _ ->
            m.start("streamer"); m.until { it.paused }; assertEquals(LiveStore.ACTIVE, store.sessions().single().status)
            m.until { it.phase == Phase.CONNECTED && !it.paused }; m.until { it.phase == Phase.ENDED }; assertEquals(LiveStore.ENDED, store.sessions().single().status); assertEquals(1, fake.streams)
        }
    }
    @Test fun `suspended checks the room again instead of ending`() {
        val fake = Fake(mutableListOf({ s -> s.opened(null); s.messages(listOf(f.control(4)), null); awaitCancellation() }))
        run(fake) { m, store, _ -> m.start("streamer"); m.until { fake.streams == 2 && it.phase == Phase.CONNECTED }; assertEquals(LiveStore.ACTIVE, store.sessions().single().status) }
    }
    @Test fun `not live and unknown user are reported plainly`() {
        run(Fake(mutableListOf(), mutableListOf(Lookup.NotLive))) { m, s, _ -> m.start("streamer"); m.until { it.phase == Phase.NOT_LIVE }; assertTrue(s.sessions().isEmpty()) }
        run(Fake(mutableListOf(), mutableListOf(Lookup.NoSuchUser))) { m, _, _ -> m.start("streamer"); m.until { it.phase == Phase.NO_USER } }
        run(Fake(mutableListOf())) { m, _, _ -> m.start("bad name!"); assertEquals(Phase.FAILED, m.state.value.phase) }
    }
    @Test fun `waits for a live to start`() { run(Fake(mutableListOf(), mutableListOf(Lookup.NotLive, Lookup.NotLive))) { m, _, _ -> m.start("streamer", waitForLive = true); m.until { it.phase == Phase.WAITING }; m.until { it.phase == Phase.CONNECTED } } }
    @Test fun `the switch counts for a check that is already running`() { run(Fake(mutableListOf(), mutableListOf(Lookup.NotLive, Lookup.NotLive))) { m, _, _ -> m.start("streamer"); m.waitForLive(true); m.until { it.phase == Phase.CONNECTED } } }
    @Test fun `waiting goes on after a restart`() {
        val store = memoryStore(clock = System::currentTimeMillis)
        run(Fake(mutableListOf(), generateSequence<Lookup> { Lookup.NotLive }.take(500).toMutableList()), store) { m, _, _ -> m.start("streamer", waitForLive = true); m.until { it.phase == Phase.WAITING } }   // scope cancelled = killed
        run(Fake(mutableListOf(), mutableListOf(Lookup.NotLive, Lookup.NotLive)), store) { m, _, _ -> assertTrue(m.resumeIfWanted(true)); m.until { it.phase == Phase.WAITING }; m.until { it.phase == Phase.CONNECTED }; m.stop(); assertFalse(m.resumeIfWanted(true)) }
    }
    @Test fun `rate limit waits as long as the service asks`() {
        val fake = Fake(mutableListOf({ _ -> throw ConnectorException(ConnectorException.Kind.RATE_LIMITED, "429", 400) }))
        run(fake) { m, _, _ -> val t = System.currentTimeMillis(); m.start("streamer"); m.until { it.phase == Phase.RECONNECTING && it.retryAt != null }; m.until { it.phase == Phase.CONNECTED }; assertTrue(System.currentTimeMillis() - t >= 400) }
    }
    @Test fun `daily signing budget stops further requests`() {
        val fake = Fake(generateSequence<suspend (LiveConnector.Sink) -> Unit> { { s -> s.opened(null) } }.take(20).toMutableList())
        run(fake, config = fast.copy(dailySignBudget = 3)) { m, _, _ -> m.start("streamer"); m.until { it.detail == "Daily connection budget used" }; delay(200); assertEquals(3, fake.streams); assertEquals(3, m.signsToday()) }
    }
    @Test fun `a LIVE whose recording was stopped is over as soon as TikTok says so, and goes on if it is still there`() {
        val fake = Fake(mutableListOf()); run(fake) { m, store, _ ->
            m.start("streamer"); m.until { it.phase == Phase.CONNECTED }; val id = m.state.value.sessionId!!; assertNull(m.stillOn(store.session(id)!!), "nothing is asked while it records"); m.stop()
            fun s() = store.session(id)!!
            fake.lookups += ConnectorException(ConnectorException.Kind.NETWORK, "no route"); assertNull(m.stillOn(s())); assertEquals(LiveStore.ACTIVE, s().status, "no answer changes nothing")
            fake.lookups += Lookup.NoSuchUser; assertNull(m.stillOn(s())); assertEquals(LiveStore.ACTIVE, s().status)
            assertEquals(true, m.stillOn(s())); assertEquals(LiveStore.ACTIVE, s().status)
            val before = store.playersRevision.value; fake.lookups += Lookup.NotLive; assertEquals(false, m.stillOn(s())); assertEquals(LiveStore.ENDED, s().status); assertNull(s().live_ended_at, "nobody saw when"); assertTrue(store.over(s())); assertTrue(store.playersRevision.value > before)
            // The answer was wrong, or came a moment too early: the same LIVE is recorded again.
            m.start("streamer"); m.until { it.phase == Phase.CONNECTED }; assertEquals(LiveStore.ACTIVE, s().status); assertEquals(1, store.sessions().size); m.stop()
            fake.lookups += Lookup.Live(Room("7000000000000000999", "streamer", "999", startedAt = null)); assertEquals(false, m.stillOn(s()), "they are live again, in another LIVE"); assertEquals(LiveStore.ENDED, s().status)
        }
    }
    @Test fun `Connect finds out that the LIVE before is over, and leaves other streamers alone`() {
        val store = memoryStore(clock = System::currentTimeMillis); val old = store.openSession("7000000000000000111", "Streamer"); val other = store.openSession("7000000000000000222", "somebody"); val seen = store.openSession("7000000000000000333", "streamer"); store.setStatus(seen, LiveStore.ENDED, 5)
        run(Fake(mutableListOf(), mutableListOf(Lookup.NotLive)), store) { m, _, _ -> m.start("streamer"); m.until { it.phase == Phase.NOT_LIVE }; assertEquals(LiveStore.ENDED, store.session(old)!!.status); assertEquals(LiveStore.ACTIVE, store.session(other)!!.status); assertEquals(5, store.session(seen)!!.live_ended_at)
            store.openSession("7000000000000000333", "streamer"); assertEquals(LiveStore.ENDED, store.session(seen)!!.status, "an end that TikTok reported stays") }
    }
    @Test fun `resumes after a crash and closes the open span at the last sign of life`() {
        val store = memoryStore(clock = System::currentTimeMillis)
        run(Fake(mutableListOf()), store) { m, _, _ -> m.start("streamer"); m.until { it.phase == Phase.CONNECTED } }   // scope cancelled = killed
        val id = store.sessions().single().id
        store.update { it.insertSpan(id, "dev-a", "LOCAL", 1000, null, 5000, null, "x") }
        run(Fake(mutableListOf()), store) { m, _, _ ->
            var restored = false
            assertTrue(m.resumeIfWanted(restoring = { ids ->
                assertTrue(id in ids)
                assertEquals(Phase.IDLE, m.state.value.phase)
                restored = true
            }))
            assertTrue(restored)
            m.until { it.phase == Phase.CONNECTED }
            assertEquals(5000, store.spans(id).first { it.started_at == 1000L }.ended_at); assertEquals(1, store.sessions().size); m.stop(); assertFalse(m.resumeIfWanted())
        }
    }
    @Test fun `history delivered at connect is stored but not alerted`() {
        val old = f.gift(f.users[0], SimFactory.LION, time = System.currentTimeMillis() - 600_000); val new = f.gift(f.users[1], SimFactory.GALAXY, time = System.currentTimeMillis() + 50)
        val fake = Fake(mutableListOf({ s -> s.opened(null); s.messages(listOf(old, new), null); awaitCancellation() }))
        run(fake) { m, store, _ ->
            val got = ArrayList<CanonicalEvent>(); val j = launch(start = CoroutineStart.UNDISPATCHED) { m.live.collect { got += it } }
            m.start("streamer"); m.until { it.phase == Phase.CONNECTED }; delay(300); assertEquals(listOf("Galaxy"), got.map { it.gift!!.name }); assertEquals(2, store.stats(m.state.value.sessionId!!).giftCount); j.cancel()
        }
    }
    @Test fun `usernames and links`() {
        assertEquals("some.user_1", Monitor.cleanUsername(" @Some.User_1 ")); assertEquals("abc", Monitor.cleanUsername("https://www.tiktok.com/@abc/live?x=1")); assertNull(Monitor.cleanUsername("a b"))
    }
    @Test fun `logs hide secrets, addresses and home folders`() {
        val r = Diagnostics.redact("""apiKey=abc123&x=1 Cookie: ttwid=zz 192.168.1.20 C:\Users\Someone\x token="qq" """)
        for (s in listOf("abc123", "zz", "192.168", "Someone", "qq")) assertFalse(s in r, "$s leaked: $r")
    }
}
