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

    private fun room(free: () -> Boolean) = object : Screen { override fun shows(kind: AlertKind) = true; override fun free(kind: AlertKind, who: String?) = free() }
    @Test fun `whoever gives more takes one of the first three places`() {
        val rows = ArrayList<Place>(); var kept = Led(); var free = true; var whole = true; fun watch(led: Led = Led()) = LiveWatch({ rows.sortedByDescending { it.value } }, { emptyList() }, { LikeGoal(0) }, led, room { free }, { whole }) { kept = it }
        var w = watch(); var now = T0; fun name(p: Place) = listOf("a", "b", "c", "d").getOrElse(rows.map { it.id }.sorted().indexOf(p.id)) { "?" }
        fun news(): String? { now += 500; return w.look(now).singleOrNull()?.let { it as Duel }?.run { "$rank ${name(winner)}${loser?.let { " over " + name(it) } ?: ""}, $before to ${winner.value}, needs $needs" + (if (back) ", back" else "") + if (first) ", first" else "" } }
        fun gives(who: Int, coins: Long, live: Boolean = true): String? { val id = "${u[who].id}"; val i = rows.indexOfFirst { it.id == id }; rows[i] = rows[i].copy(value = rows[i].value + coins); if (live) w.see(ev(f.gift(u[who], SimFactory.ROSE))); return news() }
        for (i in 1..4) rows += Place("${u[i].id}", u[i].nickname, 0); val (a, b, c, d) = (1..4).sortedBy { "${u[it].id}" }
        // The places fill up. With as many coins the first one keeps the place.
        assertEquals("1 a, 0 to 5, needs 0, first", gives(a, 5)); assertNull(news()); assertNull(gives(a, 5), "still the same person"); assertEquals("2 b, 0 to 10, needs 1", gives(b, 10)); assertNull(news())
        assertEquals("1 b over a, 10 to 11, needs 2", gives(b, 1)); assertNull(news(), "nothing for the one who is pushed down"); assertEquals("1 a over b, 10 to 15, needs 5, back", gives(a, 5)); assertEquals("1 b over a, 11 to 16, needs 2, back", gives(b, 5)); assertEquals("3 c, 0 to 3, needs 13", gives(c, 3))
        // What happens while nothing can be shown ends in one fight, for the highest place.
        free = false; assertNull(gives(c, 12)); assertNull(gives(c, 1)); assertNull(gives(c, 20)); assertEquals(now + 300, w.next()); free = true; assertEquals("1 c over b, 15 to 36, needs 21", news()); assertNull(news()); free = false; assertNull(gives(a, 2)); assertNull(gives(b, 3)); free = true; assertNull(news(), "passed and passed again: nothing has changed")
        // Gifts that were missed change the places without a word, also after a restart.
        assertNull(gives(d, 90, live = false)); assertNull(gives(a, 1), "18 against 19"); assertEquals("1 c over d, 36 to 96, needs 7", gives(c, 60)); w = watch(kept); assertNull(gives(c, 5)); assertEquals("1 d over c, 90 to 121, needs 21", gives(d, 31)); assertNull(news()); w = watch(kept); assertEquals("1 c over d, 131 to 131, needs 11", gives(c, 30), "what they had before is not known any more")
        // Another LIVE begins with empty places. Who came too late does not know who was first.
        rows.replaceAll { it.copy(value = 0) }; whole = false; rows[0] = rows[0].copy(value = 7); w.see(ev(f.gift(u[1], SimFactory.ROSE), r1)); assertEquals("1 a, 0 to 7, needs 0", news())
    }
    @Test fun `knights fight one after the other and leave room for the rest`() {
        var now = 1_000_000L; var quiet = true; var room = 2; val e = AlertEngine(AlertConfig(), { now }, { room }, quiet = { quiet }); fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        fun kinds() = e.cards.value.map { it.kind }
        val id = "${u[1].id}"; fun fight(rank: Int, back: Boolean = false) = Duel(rank, Place(id, "Mira", 140), Place("x", "Hafiz", 110), 40, back = back, needs = 31).also { e.play(it, ROOM) }
        assertEquals(listOf(6_000L, 4_500, 3_500, 3_500, 2_000), listOf(Duel(1, Place("", "", 1), Place("", "", 1), 0), Duel(2, Place("", "", 1), Place("", "", 1), 0), Duel(3, Place("", "", 1), Place("", "", 1), 0), Duel(1, Place("", "", 1), Place("", "", 1), 0, back = true), Duel(1, Place("", "", 1), null, 0)).map { it.length })
        // First the gift, then the fight alone, then those who came meanwhile.
        e.offer(ev(f.gift(u[1], SimFactory.ROSE))); assertEquals(listOf(AlertKind.GIFT), kinds()); assertFalse(e.free(AlertKind.TOP, id)); wait(3_000); assertFalse(e.free(AlertKind.TOP, id), "its animation, and time to read it"); wait(100); assertTrue(e.free(AlertKind.TOP, id)); val d = fight(1); assertEquals(d, e.cards.value.single().show)
        e.offer(ev(f.follow(u[3]))); e.offer(ev(f.gift(u[4], SimFactory.ROSE))); wait(3_200); assertEquals(listOf(AlertKind.TOP), kinds()); assertFalse(e.free(AlertKind.TOP, id)); e.over(d.copy(id = 9)); assertEquals(listOf(AlertKind.TOP), kinds(), "of another one"); e.over(d); assertEquals(setOf(AlertKind.FOLLOW, AlertKind.GIFT), kinds().toSet()); assertFalse(e.free(AlertKind.TOP, id)); wait(4_900); assertFalse(e.free(AlertKind.TOP, id)); wait(100); assertTrue(e.free(AlertKind.TOP, id)); wait(8_000); assertTrue(kinds().isEmpty())
        // Not into a donation, a special guest, or where there is no room. A screen that says nothing does not hold the others up for long.
        quiet = false; assertFalse(e.free(AlertKind.TOP, id)); fight(3); wait(9_000); assertTrue(kinds().isEmpty()); quiet = true; wait(100); assertEquals(listOf(AlertKind.TOP), kinds()); wait(5_900); assertEquals(listOf(AlertKind.TOP), kinds()); wait(100); assertTrue(kinds().isEmpty()); wait(5_000); room = 0; assertFalse(e.free(AlertKind.TOP, id)); room = 2
        e.guest("Dato Amir", null, "4", ROOM, null, true); assertFalse(e.free(AlertKind.TOP, id)); wait(9_000); assertTrue(e.free(AlertKind.TOP, id)); fight(2, true); e.guest("Dato Amir", null, "5", ROOM, null, true); assertEquals(listOf(AlertKind.TOP), kinds()); wait(6_000); assertEquals(listOf(AlertKind.GUEST), kinds())
        wait(9_000); room = 1; e.offer(ev(f.follow(u[5]))); e.offer(ev(f.gift(u[1], SimFactory.ROSE))); wait(2_900); assertEquals(listOf(AlertKind.FOLLOW), kinds()); assertFalse(e.free(AlertKind.TOP, id), "its gift has not been seen yet"); wait(300); assertEquals(listOf(AlertKind.GIFT), kinds()); assertFalse(e.free(AlertKind.TOP, id)); wait(3_100); assertTrue(e.free(AlertKind.TOP, id))
        // Switched off, the places still change hands, without a picture.
        e.configure(AlertConfig(top = AlertRule(enabled = false))); assertTrue(e.free(AlertKind.TOP, id)); fight(1); wait(100); assertFalse(AlertKind.TOP in kinds())
    }
    @Test fun `the like goal is announced when it is near and when it is reached, and the next one follows`() {
        var g = LikeGoal(10_000); val w = LiveWatch({ emptyList() }, { emptyList() }, { g }); var now = T0; fun likes(n: Long, room: String = ROOM): Pair<Long, Long>? { w.see(ev(f.like(u[1], 5, n), room)); return w.look(now).singleOrNull()?.let { (it as GoalShow).likes to it.goal } }
        assertNull(likes(15)); assertNull(likes(8_999)); assertEquals(9_005L to 10_000L, likes(9_005)); assertNull(likes(9_400), "once"); assertNull(likes(9_740)); assertEquals(9_760L to 10_000L, likes(9_760), "and once more just before the end"); assertNull(likes(9_900)); assertEquals(10_020L to 10_000L, likes(10_020)); assertNull(likes(10_030)); now += 61_000; assertEquals(19_100L to 20_000L, likes(19_100))
        // Typed after the first one was reached; the time without a connection may have skipped several.
        g = LikeGoal(10_000, 25_000, 19_200); assertEquals(24_990L to 25_000L, likes(24_990)); assertEquals(41_000L to 40_000L, likes(41_000))
        assertNull(likes(12_000, r1), "a start in the middle of a LIVE says nothing about when it was reached"); g = LikeGoal(0); assertNull(likes(20_500, r1)); assertNull(likes(90_500, r1))
        // Goals that follow by themselves come at most once a minute; the one that was typed is always told.
        g = LikeGoal(1_000); assertEquals(92_000L to 92_000L, likes(92_000, r1)); now += 20_000; assertNull(likes(92_950, r1)); assertNull(likes(93_000, r1)); g = LikeGoal(1_000, 93_500, 93_100); assertEquals(93_500L to 93_500L, likes(93_500, r1))
        now += 61_000; assertEquals(94_000L to 94_000L, likes(94_000, r1))
    }

    /** A LIVE in which only taps count. What is told comes back as short words. */
    private inner class Tapping { val rows = LinkedHashMap<String, Place>(); var kept = Led(); var now = T0; var free = true; var battles = true; var whole = true; var room = ROOM; var w = watch(Led())
        fun watch(led: Led) = LiveWatch({ emptyList() }, { rows.values.sortedByDescending { it.value }.take(10) }, { LikeGoal(0) }, led, object : Screen { override fun shows(kind: AlertKind) = kind != AlertKind.TAPPER || battles; override fun free(kind: AlertKind, who: String?) = free }, { whole }, { rows[it] }, { rows.size }) { kept = it }
        fun news(after: Long = 0): List<String> { now += after; return w.look(now).map { when (it) { is Step -> "${it.who.name} ${it.taps}" + if (it.alone) " alone" else ""; is Lead -> "${it.who.name} over ${it.rival?.name}, ${it.from} to ${it.who.value}, needs ${it.needs}" + if (it.first) ", first" else ""; else -> "?" } } }
        fun add(name: String, n: Int) { val i = 1 + "abcdef".indexOf(name); val id = "${u[i].id}"; rows[id] = Place(id, name, (rows[id]?.value ?: 0) + n) }
        fun taps(name: String, n: Int, after: Long = 0): List<String> { now += after; add(name, n); w.see(ev(f.like(u[1 + "abcdef".indexOf(name)], n, 1, now), room)); return news() } }
    @Test fun `everybody is told every 500 taps, and only the highest step`() = Tapping().run {
        assertEquals(emptyList(), taps("a", 300)); assertEquals(listOf("a over null, 0 to 550, needs 0, first"), taps("a", 250), "the first of all says more than 500 taps"); assertEquals(emptyList(), news(5_000))
        assertEquals(emptyList(), taps("b", 499)); assertEquals(listOf("b 500"), taps("b", 11)); assertEquals(emptyList(), taps("b", 5)); assertEquals(listOf("a 1500"), taps("a", 1_000), "not the thousand as well"); assertEquals(listOf("c 500"), taps("c", 500))
        // The large ones need the screen for themselves. They wait, one after the other, and a small one does not take their place.
        free = false; assertEquals(emptyList(), taps("c", 4_600)); assertEquals(emptyList(), taps("c", 500)); assertEquals(listOf("d 500"), taps("d", 600)); assertEquals(emptyList(), taps("b", 4_500)); assertEquals(now + 300, w.next())
        free = true; assertEquals(emptyList(), news(200), "too early to look again"); assertEquals(listOf("c 5000 alone"), news(100)); assertEquals(listOf("b 5000 alone"), news(300)); assertEquals(emptyList(), news(300)); assertEquals(listOf("c 6000"), taps("c", 400))
        // What was there before LiveRelay came, or while it was not connected, is no news. Who is the first of all is.
        w = watch(kept); assertEquals(listOf("c over a, 1550 to 6010, needs 4461"), taps("c", 10)); assertEquals(emptyList(), taps("a", 10)); assertEquals(listOf("a 2000"), taps("a", 450)); add("d", 2_000); assertEquals(emptyList(), taps("d", 5)); assertEquals(listOf("d 3000"), taps("d", 500)); Unit }
    @Test fun `whoever taps the most is told once in three minutes, instead of the 500 taps`() = Tapping().run {
        assertEquals(listOf("a over null, 0 to 600, needs 0, first"), taps("a", 600)); assertEquals(listOf("b 500"), taps("b", 700), "too soon for the first place"); assertEquals(T0 + 180_000, w.next())
        assertEquals(emptyList(), news(179_900)); assertEquals(listOf("b over a, 0 to 700, needs 101"), news(100)); assertEquals(emptyList(), news(300))
        // While there is no room the 500 taps of the new first one wait too, and are not told afterwards.
        assertEquals(emptyList(), taps("a", 50, 200_000)); free = false; assertEquals(emptyList(), taps("a", 400)); assertEquals(emptyList(), news(300)); free = true; assertEquals(listOf("a over b, 600 to 1050, needs 351"), news(300), "from where they began to tap again"); assertEquals(emptyList(), news(300))
        // Taps that were recovered change the first place without a word.
        add("c", 3_000); assertEquals(emptyList(), taps("b", 10, 200_000)); assertEquals(listOf("b 2000"), taps("b", 1_500)); assertEquals(listOf("b over c, 700 to 4210, needs 1211"), taps("b", 2_000))
        // Without the battle the 500 taps are told as always. After a restart nobody is told again.
        battles = false; assertEquals(listOf("c over b, 3000 to 4500, needs 291", "c 4500"), taps("c", 1_500, 200_000)); w = watch(kept); assertEquals(emptyList(), taps("c", 5))
        // In another LIVE it begins again. Who came too late does not know who was the first of all.
        room = r1; whole = false; assertEquals(listOf("c over null, 4505 to 4510, needs 0"), taps("c", 5)); Unit }
    @Test fun `a goal that is reached waits for room and shows who tapped`() {
        val all = (1..5).map { Place("${u[it].id}", "N$it", 100L - it) }; var free = false; var crowd = 40; val w = LiveWatch({ emptyList() }, { all }, { LikeGoal(10_000) }, Led(), room { free }, tapsOf = { null }, crowd = { crowd }); var now = T0
        fun likes(n: Long): GoalShow? { w.see(ev(f.like(u[1], 5, n))); return w.look(now).singleOrNull() as GoalShow? }
        assertNull(likes(8_000)); val near = likes(9_100)!!; assertFalse(near.reached || near.alone); assertEquals(listOf("N1", "N2", "N3") to 37, near.faces.map { it.name } to near.others)
        assertNull(likes(10_010)); assertEquals(now + 300, w.next()); now += 300; assertNull(likes(10_400)); free = true; now += 300; val told = w.look(now).single() as GoalShow; assertTrue(told.reached && told.alone); assertEquals(listOf(10_400L, 10_000L, 20_000L, 10_000L), listOf(told.likes, told.goal, told.next, told.size)); assertTrue(w.look(now + 300).isEmpty())
        crowd = 2; now += 61_000; assertEquals(0, likes(19_200)!!.others, "never fewer than nobody")
    }

    @Test fun independentGiftCombos() {
        val engine = AlertEngine(AlertConfig(), { 1000000L })
        fun send(who: Int, gift: SimGift) = engine.offer(ev(f.gift(u[who], gift, 1, true)))
        send(1, SimFactory.DONUT)
        repeat(4) { send(1, SimFactory.ROSE) }
        send(2, SimFactory.ROSE)
        assertEquals(listOf(1L, 1L, 4L), engine.cards.value.map { it.gifts.single().count }.sorted())
        assertTrue(engine.cards.value.all { it.kind == AlertKind.GIFT })
        send(1, SimFactory.ROSE)
        val combo = engine.cards.value.single { it.kind == AlertKind.COMBO }
        assertEquals("Rose", combo.gifts.single().name)
        assertEquals(5L, combo.count)
        assertEquals(3, engine.cards.value.size)
    }

    @Test fun `gifts in a row become a combo that ends by itself`() {
        var now = 1_000_000L; val e = AlertEngine(AlertConfig(gift = AlertRule(sound = "file:g"), combo = AlertRule(sound = "file:c")), { now }); fun wait(ms: Long) = repeat((ms / 100).toInt()) { now += 100; e.tick() }
        fun one(who: Int, g: SimGift = SimFactory.ROSE) = e.offer(ev(f.gift(u[who], g, 1, true)))
        fun card() = e.cards.value.singleOrNull()
        repeat(4) { one(1); wait(8_000) }; assertNull(card(), "eight seconds apart: every gift has come and gone"); one(1); assertEquals(AlertKind.COMBO to 5L, card()?.let { it.kind to it.count }); assertEquals(now + 20_000, card()!!.until)
        wait(19_000); one(1, SimFactory.FINGER_HEART)
        assertEquals(2, e.cards.value.size)
        assertEquals(5L, e.cards.value.single { it.kind == AlertKind.COMBO }.count)
        wait(1_100); assertEquals(AlertKind.GIFT, card()?.kind, "another gift cannot extend the Rose timer")
        wait(19_000); assertNull(card()); one(1); assertEquals(AlertKind.GIFT, card()?.kind, "begins again"); wait(6_000)
        // A streak counts with its number, and only what is new of it.
        for (n in 1..60) e.offer(ev(f.gift(u[3], SimFactory.ROSE, n, n == 60, 77))); assertEquals(60, card()?.count); assertEquals(60, card()?.gifts?.single()?.count)
        // A big gift is worth a pop-up of its own beside it, and does not end it.
        one(3, SimFactory.LION); assertEquals(setOf(AlertKind.COMBO to 60L, AlertKind.BIG_GIFT to 0L), e.cards.value.map { it.kind to it.count }.toSet()); wait(25_000)
        one(4, SimFactory.LION); repeat(9) { one(4) }; assertEquals(setOf(AlertKind.BIG_GIFT, AlertKind.COMBO), e.cards.value.map { it.kind }.toSet()); wait(30_000)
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
        fun goal() = e.cards.value.single { it.kind == AlertKind.GOAL }.show as GoalShow
        val near = GoalShow(9_200, 10_000, 20_000, 10_000, id = 2)
        e.arrival(AlertKind.FAN_HERE, "Danish", null, "1", ROOM, null, true, 4); e.play(Step(Place("2", "Ali", 500), 500, 1), ROOM); e.play(near, ROOM); assertEquals(3, kinds().size); e.guest("Dato Amir", null, "4", ROOM, null, true); assertEquals(AlertKind.GUEST, kinds().first()); assertEquals(3, kinds().size); assertFalse(e.free(AlertKind.GOAL, null), "not into a special guest")
        e.likes(9_800, ROOM); assertEquals(9_800, goal().likes); wait(9_000); assertTrue(e.free(AlertKind.GOAL, null)); e.offer(ev(f.follow(u[7]))); e.play(near.copy(likes = 10_050, id = 3), ROOM); assertEquals(listOf(AlertKind.GOAL), kinds(), "reached: it has the screen for itself"); e.likes(10_400, ROOM); assertEquals(10_050, goal().likes); wait(9_300); assertEquals(listOf(AlertKind.GOAL), kinds()); wait(100); assertEquals(listOf(AlertKind.FOLLOW), kinds()); wait(12_000); assertTrue(kinds().isEmpty())
        repeat(40) { e.arrival(AlertKind.FAN_HERE, "Fan $it", null, "f$it", ROOM, null, true, 4) }; wait(12_000); assertTrue(e.cards.value.any { it.others > 5 }, "a rush of fans does not block the rest"); for (k in AlertKind.entries) { val off = AlertConfig().with(k, AlertRule(enabled = false)); assertFalse(off.rule(k).enabled); assertEquals(AlertConfig(), off.with(k, AlertConfig().rule(k))) }
    }
}
