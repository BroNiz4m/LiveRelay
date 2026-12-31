package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.model.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.recovery.*
import app.liverelay.core.sim.*
import app.liverelay.core.store.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Everybody who was in a LIVE, the first places, the like goal and combos. */
class ViewersTest {
    private val f = SimFactory(9); private val u = f.users; private val min = 60_000L
    private fun ev(m: RawMessage, room: String = ROOM) = (Normalizer("x").normalize(m, room) as Normalizer.Result.Event).event
    private fun LiveStore.live(room: String, at: Long, over: Boolean = true, m: List<RawMessage>): String { val id = openSession(room, "streamer", "999", null, at); val span = openSpan(id, at); feed(id, m); closeSpan(span, at + 60 * min, "END"); if (over) setStatus(id, LiveStore.ENDED, at + 60 * min); return id }
    private val r1 = "7000000000000000011"; private val r2 = "7000000000000000012"; private val day = 24 * 60 * min
    private fun first() = listOf(f.join(u[4], T0 - day + 1_000), f.like(u[4], 500, 500, T0 - day + 5 * min), f.gift(u[4], SimFactory.ROSE, 3, true, time = T0 - day + 7 * min), f.chat(u[9], "hai", T0 - day + 8 * min), f.gift(u[4], SimFactory.DONUT, 2, true, time = T0 - day + 9 * min))
    private fun second() = listOf(f.like(u[4], 200, 200, T0 + 2 * min), f.gift(u[4], SimFactory.ROSE, 4, true, time = T0 + 3 * min), f.join(u[10], T0 + 4 * min), f.like(SimUser(999, "streamer", "Streamer"), 50, 250, T0 + 5 * min))

    @Test fun `the card of a viewer spans all LIVEs, and the streamer is no viewer`() {
        val s = memoryStore(); s.live(r1, T0 - day, m = first()); s.live(r2, T0, m = second()); val c = s.person("${u[4].id}")!!
        assertEquals(listOf(2L, 700, 9, 67), c.person.run { listOf(lives.toLong(), taps, gifts, coins) }); assertEquals(T0 - day + 1_000, c.person.firstAt); assertEquals(listOf("Rose" to 7L, "Doughnut" to 2L), c.gifts.map { it.name to it.count }); assertTrue(c.gifts.all { it.icon != null })
        assertEquals(listOf(listOf(T0 + 2 * min, T0 + 3 * min, 200, 4), listOf(T0 - day + 1_000, T0 - day + 9 * min, 500, 63)), c.visits.map { listOf(it.from, it.to, it.taps, it.coins) })
        assertEquals(listOf(1L, 0L, 0L), s.person("${u[9].id}")!!.person.run { listOf(lives.toLong(), taps, coins) }, "somebody who only wrote"); assertNull(s.person("1"))
        val all = s.people(); assertEquals(listOf(u[4].id, u[10].id, u[9].id).map { "$it" }.toSet(), all.map { it.userId }.toSet()); assertEquals("${u[4].id}", all.apply(PersonFilter()).first().userId); assertEquals(2, s.people(s.sessionId(r2)).size); assertEquals(listOf("${u[4].id}"), s.topTappers(s.sessionId(r2)).map { it.user_id })
        s.deleteSession(s.sessionId(r1)); assertEquals(1, s.person("${u[4].id}")!!.visits.size); assertNull(s.person("${u[9].id}")); assertEquals(listOf(r1), s.deletedRooms())
    }

    private class Link(val a: LiveStore, val b: LiveStore) { var asked = 0; val at = SyncEngine(a); val bt = SyncEngine(b)
        suspend fun aAsks() = at.pullPast("b", b.epoch, "LAN", null) { asked++; bt.answer(it) ?: throw PeerError("UNSUPPORTED") }
        suspend fun bAsks() = bt.pullPast("a", a.epoch, "LAN", null) { asked++; at.answer(it) ?: throw PeerError("UNSUPPORTED") } }
    private fun LiveStore.seenBy() = sessions().sortedBy { it.room_id }.map { s -> s.room_id to people(s.id).sortedBy { it.userId }.map { listOf(it.userId, it.nickname, it.taps, it.gifts, it.coins, it.firstAt, it.lastAt) } }
    @Test fun `both devices show the same about LIVEs that only one of them recorded`() = runBlocking<Unit> {
        // The phone was not there in the first LIVE; in the second one each has missed something.
        val pc = memoryStore("pc"); val phone = memoryStore("phone"); val b = second(); pc.live(r1, T0 - day, m = first()); pc.live(r2, T0, m = b.drop(1)); phone.live(r2, T0, m = b.dropLast(2) + f.join(u[12], T0 + 6 * min)); val l = Link(phone, pc)
        assertEquals(2, l.aAsks()); assertEquals(2, l.bAsks()); assertEquals(pc.seenBy(), phone.seenBy()); assertEquals(3, phone.people(phone.sessionId(r1)).size + 1); assertEquals(3, phone.people(phone.sessionId(r2)).size)
        val old = phone.session(phone.sessionId(r1))!!; assertEquals(listOf(LiveStore.ENDED, T0 - day), listOf(old.status, old.first_monitored)); assertEquals(r2, phone.sessions().first().room_id, "the newest LIVE stays the newest")
        // Nothing new: after both have heard of the other's additions only the list itself is asked for.
        repeat(3) { l.aAsks(); l.bAsks() }; l.asked = 0; assertEquals(0, l.aAsks() + l.bAsks()); assertEquals(2, l.asked)
        // Deleted here means gone here, and only here.
        phone.deleteSession(phone.sessionId(r1)); l.aAsks(); assertNull(phone.session(phone.sessionId(r1))); l.bAsks(); assertNotNull(pc.session(pc.sessionId(r1)))
        // A LIVE that is still running is nobody's past.
        pc.live("7000000000000000013", T0 + 50 * min, over = false, m = listOf(f.join(u[4], T0 + 51 * min))); l.aAsks(); assertNull(phone.session(phone.sessionId("7000000000000000013")))
    }
    @Test fun `nonsense about viewers changes nothing`() { val s = memoryStore(); val id = s.live(r2, T0, m = second()); val before = s.people(id)
        fun row(user: String = "5", from: Long = T0, to: Long = T0 + 1, level: Long = 1) = app.liverelay.db.Viewer(id, user, "h", "n", "http://x", "FAN:1", level, from, to, 9_999, 1, 1, 2, T0 + day, 3, T0 + day)
        s.mergeSeen(id, listOf(row("x"), row(""), row("0"), row(from = 5), row(from = T0 + 9), row(to = T0 + day), row(level = -1))); assertEquals(before, s.people(id))
        s.mergeSeen(id, listOf(row())); val new = s.people(id).single { it.userId == "5" }; assertEquals(0, new.taps, "taps are added up from the likes alone"); assertNull(new.avatar); assertNull(s.stats(id).follows)
    }

    private fun says(n: Int, s: Int?, m: SimFactory.(SimUser) -> RawMessage): RawMessage { if (s == null) f.following.remove(u[n].id) else f.following[u[n].id] = s; return f.m(u[n]) }
    @Test fun `TikTok says who follows in joins, comments and likes only`() { fun of(s: Int?, m: SimFactory.(SimUser) -> RawMessage) = ev(says(1, s, m)).user!!.follows
        assertEquals(listOf(false, true, true, null), listOf(0, 1, 2, null).map { of(it) { u -> join(u) } }); assertEquals(true, of(1) { chat(it, "hai") }); assertEquals(false, of(0) { like(it, 5, 5) }); assertEquals(true, of(2) { share(it) })
        // A gift carries other numbers there, and a follow what was true before it.
        assertNull(of(1) { gift(it, SimFactory.ROSE) }); assertNull(of(0) { follow(it) })
    }
    @Test fun `a new follower counts once, and only as long as they follow`() { val s = memoryStore(); val id = s.live(r2, T0, over = false, m = listOf(f.join(u[1], T0))); var t = T0; fun after(vararg m: RawMessage): Long? { s.feed(id, m.toList()); return s.stats(id).follows }
        fun follow(n: Int) = says(n, 0) { follow(it, t) }
        fun yes(n: Int) = says(n, 1) { join(it, t) }
        fun no(n: Int) = says(n, 0) { like(it, 1, 1, t) }
        fun step() { t += min }
        assertNull(s.stats(id).follows, "nobody has pressed it"); step(); assertEquals(1, after(follow(1))); repeat(20) { step(); assertEquals(1, after(follow(1)), "the same person again and again") }
        step(); assertEquals(0, after(no(1)), "seen without following"); step(); assertEquals(1, after(follow(1)), "and back again"); step(); assertEquals(1, after(yes(1))); step(); assertEquals(0, after(no(1)))
        step(); after(yes(3)); step(); assertEquals(0, after(no(3), follow(3)), "a follower who left and came back is not new")
        // Messages about one moment come in any order.
        step(); assertEquals(1, after(follow(4), says(4, 0) { like(it, 1, 1, t + 3_000) })); step(); assertEquals(1, after(yes(4))); step(); assertEquals(2, after(says(6, 1) { like(it, 1, 1, t - 2_000) }, follow(6))); assertEquals(2, after(says(7, 1) { join(it, t) }), "a follower who only looks in")
    }
    @Test fun `a follower of an earlier LIVE is not new in a later one`() { val s = memoryStore(); val a = s.live(r1, T0 - day, m = listOf(f.follow(u[1], T0 - day + min), says(3, 1) { join(it, T0 - day + min) }, says(4, 0) { join(it, T0 - day + min) }))
        val b = s.live(r2, T0, m = listOf(1, 3, 4, 5).map { n -> says(n, 0) { follow(it, T0 + n * min) } }); assertEquals(1L to 2L, s.stats(a).follows to s.stats(b).follows)
        // Somebody else's LIVE says nothing about this streamer.
        val o = s.openSession("7000000000000000019", "other", "77", null, T0 + 60 * min); val span = s.openSpan(o, T0 + 60 * min); s.feed(o, listOf(f.follow(u[1], T0 + 61 * min))); s.closeSpan(span, T0 + 62 * min, "END"); assertEquals(1, s.stats(o).follows)
    }
    @Test fun `both devices come to the same number of new followers`() = runBlocking<Unit> {
        val all = (0..40).flatMap { n -> val t = T0 + n * 40_000L; when (n % 5) { 0 -> listOf(says(n, 1) { join(it, t) }, says(n, 0) { follow(it, t + 20_000) }); 1 -> listOf(says(n, 0) { follow(it, t) }, says(n, 0) { chat(it, "x", t + 20_000) }); 2 -> listOf(says(n, 0) { follow(it, t) }, says(n, 1) { join(it, t + 30_000) }); 3 -> listOf(says(n, 0) { follow(it, t) }, says(n, 0) { join(it, t + 9_000) }, says(n, 0) { follow(it, t + 25_000) }); else -> listOf(says(n, 0) { join(it, t) }) } }
        val whole = memoryStore("w"); whole.live(r2, T0, m = all); val right = whole.stats(whole.sessionId(r2)).follows; assertEquals(16, right)
        val pc = memoryStore("pc"); val phone = memoryStore("phone"); pc.live(r2, T0, m = all.filterIndexed { i, _ -> i % 3 != 0 }.reversed()); phone.live(r2, T0, m = all.filterIndexed { i, _ -> i % 3 != 1 }.shuffled(kotlin.random.Random(4))); val l = Link(phone, pc)
        l.aAsks(); l.bAsks(); assertEquals(listOf(right, right), listOf(phone, pc).map { it.stats(it.sessionId(r2)).follows }); repeat(3) { l.aAsks(); l.bAsks() }; l.asked = 0; l.aAsks(); l.bAsks(); assertEquals(2, l.asked)
    }
    @Test fun `a follow is announced once in a LIVE, also after a restart`() { val told = ArrayList<AlertOutcome>(); val s = memoryStore(); val id = s.live(r2, T0, over = false, m = listOf(f.follow(u[1], T0 + min))); fun engine() = AlertEngine(AlertConfig(), followedBefore = s::followedBefore) { _, _, o, _ -> told += o }
        var e = engine(); fun press(n: Int, t: Long) { val m = f.follow(u[n], t); s.feed(id, listOf(m)); e.offer(ev(m, r2)) }
        press(1, T0 + 2 * min); assertEquals(listOf(AlertOutcome.SUPPRESSED_COOLDOWN), told); assertTrue(e.cards.value.isEmpty()); press(3, T0 + 3 * min); assertEquals(1, e.cards.value.size); e = engine(); press(3, T0 + 4 * min); assertTrue(e.cards.value.isEmpty()); press(4, T0 + 5 * min); assertEquals(1, e.cards.value.size)
    }
    @Test fun `people with a badge are listed by the newest LIVE they were in`() { val s = memoryStore(); val mod = Badges(moderator = true)
        fun u(id: Long, b: Badges) = SimUser(id, "h$id", "N$id", b)
        s.live(r1, T0 - day, m = listOf(f.join(u(1, mod), T0 - day + 1), f.join(u(2, mod), T0 - day + 2), f.join(u(3, Badges(fanLevel = 5)), T0 - day + 3), f.join(u(9, Badges()), T0 - day + 4)))
        s.live(r2, T0, m = listOf(f.join(u(1, Badges()), T0 + 1), f.chat(u(3, Badges(superFan = true, fanLevel = 6)), "hai", T0 + 2), f.join(u(4, Badges(subscriber = true)), T0 + 3)))
        assertEquals(mapOf("2" to mod, "3" to Badges(superFan = true, fanLevel = 6), "4" to Badges(subscriber = true)), s.badged().associate { it.userId to it.badges }); assertEquals(2, s.badged().single { it.userId == "3" }.lives)
    }

    @Test fun `New Top 1 is somebody else, from 100 coins, once a minute, and by what happens live`() {
        val rows = ArrayList<Place>(); var kept = Led(); fun watch(led: Led = Led()) = LiveWatch({ rows.sortedByDescending { it.value }.take(2) }, { emptyList() }, { LikeGoal(0) }, led) { kept = it }
        var w = watch(); var now = T0
        fun gives(who: Int, coins: Long, live: Boolean = true): List<String> { val old = rows.find { it.id == "${u[who].id}" }; rows.remove(old); rows += Place("${u[who].id}", u[who].nickname, (old?.value ?: 0) + coins); if (live) w.see(ev(f.gift(u[who], SimFactory.ROSE))); return w.look(now).map { (it as News.Top).rows.first().id } }
        val (a, b, c) = listOf(1, 3, 4); fun id(n: Int) = listOf("${u[n].id}")
        val none = emptyList<String>()
        assertEquals(none, gives(a, 99)); assertEquals(id(a), gives(a, 1)); assertEquals(none, gives(a, 50), "the same person gives more")
        now += 10_000; assertEquals(none, gives(b, 200)); assertEquals(none, gives(c, 300)); assertEquals(T0 + 60_000, w.next()); now = T0 + 60_000; assertEquals(id(c), w.look(now).map { (it as News.Top).rows.first().id }, "the newest one when the minute is over")
        now += 5 * min; assertEquals(none, gives(9, 9_000, live = false)); assertEquals(none, gives(a, 1), "somebody first by recovered gifts is no news"); assertEquals(id(c), gives(c, 9_000))
        w = watch(kept); now += 5 * min; assertEquals(none, gives(c, 5), "nor is it after a restart"); assertEquals(id(b), gives(b, 20_000))
    }
    @Test fun `the like goal is announced when it is near and when it is reached, and the next one follows`() {
        var g = LikeGoal(10_000); val w = LiveWatch({ emptyList() }, { emptyList() }, { g }); var now = T0; fun likes(n: Long, room: String = ROOM): Pair<Long, Long>? { w.see(ev(f.like(u[1], 5, n), room)); return w.look(now).singleOrNull()?.let { (it as News.Goal).likes to it.goal } }
        assertNull(likes(15)); assertNull(likes(8_999)); assertEquals(9_005L to 10_000L, likes(9_005)); assertNull(likes(9_400), "once"); assertEquals(10_020L to 10_000L, likes(10_020)); assertNull(likes(10_030)); now += 61_000; assertEquals(19_100L to 20_000L, likes(19_100))
        // Typed after the first one was reached; the time without a connection may have skipped several.
        g = LikeGoal(10_000, 25_000, 19_200); assertEquals(24_990L to 25_000L, likes(24_990)); assertEquals(41_000L to 40_000L, likes(41_000))
        assertNull(likes(12_000, r1), "a start in the middle of a LIVE says nothing about when it was reached"); g = LikeGoal(0); assertNull(likes(20_500, r1)); assertNull(likes(90_500, r1))
        // Goals that follow by themselves come at most once a minute; the one that was typed is always told.
        g = LikeGoal(1_000); assertEquals(92_000L to 92_000L, likes(92_000, r1)); now += 20_000; assertNull(likes(92_950, r1)); assertNull(likes(93_000, r1)); g = LikeGoal(1_000, 93_500, 93_100); assertEquals(93_500L to 93_500L, likes(93_500, r1))
        now += 61_000; assertEquals(94_000L to 94_000L, likes(94_000, r1))
    }

    @Test fun `gifts in a row become a combo that ends by itself`() {
        var now = 1_000_000L; val e = AlertEngine(AlertConfig(gift = AlertRule(sound = "file:g"), combo = AlertRule(sound = "file:c")), { now }); fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        fun one(who: Int, g: SimGift = SimFactory.ROSE) = e.offer(ev(f.gift(u[who], g, 1, true)))
        fun card() = e.cards.value.singleOrNull()
        repeat(4) { one(1); wait(8_000) }; assertNull(card(), "eight seconds apart: every gift has come and gone"); one(1); assertEquals(AlertKind.COMBO to 5L, card()?.let { it.kind to it.count }); assertEquals(now + 20_000, card()!!.until)
        wait(19_000); one(1, SimFactory.FINGER_HEART); assertEquals(6L to listOf(5L, 1L), card()?.let { c -> c.count to c.gifts.map { it.coins!!.toLong() } }, "another gift of the same person"); wait(19_900); assertNotNull(card()); wait(200); assertNull(card()); one(1); assertEquals(AlertKind.GIFT, card()?.kind, "begins again"); wait(6_000)
        // A streak counts with its number, and only what is new of it.
        for (n in 1..60) e.offer(ev(f.gift(u[3], SimFactory.ROSE, n, n == 60, 77))); assertEquals(60, card()?.count); assertEquals(60, card()?.gifts?.single()?.count)
        // A big gift is worth a pop-up of its own beside it, and does not end it.
        one(3, SimFactory.LION); assertEquals(setOf(AlertKind.COMBO to 61L, AlertKind.BIG_GIFT to 0L), e.cards.value.map { it.kind to it.count }.toSet()); wait(25_000)
        one(4, SimFactory.LION); repeat(9) { one(4) }; assertEquals(AlertKind.BIG_GIFT, card()?.kind, "nor is it hidden by one"); wait(30_000)
        val sounds = generateSequence { e.nextSound() }.map { it.kind }.toList(); assertTrue(AlertKind.COMBO !in sounds, "sounds do not wait for ever")
        repeat(5) { one(6) }; assertEquals(listOf(AlertKind.GIFT, AlertKind.COMBO), generateSequence { e.nextSound() }.map { it.kind }.toList()); e.offer(ev(f.gift(u[6], SimFactory.ROSE, 1, true)), live = false); assertEquals(5, card()?.count, "never by recovered gifts")
        e.configure(AlertConfig(combo = AlertRule(enabled = false))); wait(30_000); repeat(9) { one(9) }; assertEquals(AlertKind.GIFT to 9L, card()?.let { it.kind to it.gifts.single().count })
    }
    @Test fun `a combo keeps its place, but not against other combos`() {
        var now = 1_000_000L; val e = AlertEngine(AlertConfig(), { now }, { 2 }); fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        fun gifts(who: Int, n: Int) = repeat(n) { e.offer(ev(f.gift(u[who], SimFactory.ROSE, 1, true))) }
        fun names() = e.cards.value.map { it.name }.toSet()
        gifts(1, 6); e.offer(ev(f.follow(u[3]))); e.offer(ev(f.follow(u[4]))); assertEquals(setOf(u[1].nickname, u[3].nickname), names()); wait(5_000); assertEquals(setOf(u[1].nickname, u[4].nickname), names()); wait(6_000); assertEquals(setOf(u[1].nickname), names())
        gifts(1, 1); val seen = names().toHashSet(); gifts(6, 6); gifts(9, 6); repeat(150) { wait(100); seen += names() }; assertEquals(3, seen.size, "everybody is seen")
    }
    @Test fun `bars, cards and the goal take turns with the rest`() {
        var now = 1_000_000L; val e = AlertEngine(AlertConfig(), { now }); fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        fun kinds() = e.cards.value.map { it.kind }
        e.arrival(AlertKind.FAN_HERE, "Danish", null, "1", ROOM, null, true, 4); e.ranking(AlertKind.TOP, listOf(Place("2", "Ali", 520), Place("3", "Farah", 500)), ROOM); e.goal(9_200, 10_000, ROOM); assertEquals(3, kinds().size); e.guest("Dato Amir", null, "4", ROOM, null, true); assertEquals(AlertKind.GUEST, kinds().first()); assertEquals(3, kinds().size)
        e.likes(9_800, ROOM); wait(3_000); e.goal(10_050, 10_000, ROOM); wait(100); val g = e.cards.value.single { it.kind == AlertKind.GOAL }; assertEquals(10_050L to 10_000L, g.likes to g.goal); e.likes(10_400, ROOM); assertEquals(10_050, e.cards.value.single { it.kind == AlertKind.GOAL }.likes); wait(7_000); assertTrue(AlertKind.GOAL in kinds(), "reached: its time begins anew"); wait(12_000); assertTrue(kinds().isEmpty())
        repeat(40) { e.arrival(AlertKind.FAN_HERE, "Fan $it", null, "f$it", ROOM, null, true, 4) }; wait(12_000); assertTrue(e.cards.value.any { it.others > 5 }, "a rush of fans does not block the rest"); for (k in AlertKind.entries) { val off = AlertConfig().with(k, AlertRule(enabled = false)); assertFalse(off.rule(k).enabled); assertEquals(AlertConfig(), off.with(k, AlertConfig().rule(k))) }
    }
}
