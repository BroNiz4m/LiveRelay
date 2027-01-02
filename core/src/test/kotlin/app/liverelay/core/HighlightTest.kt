package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.players.Vip
import app.liverelay.core.proto.PbWriter
import app.liverelay.core.highlight.*
import app.liverelay.core.model.*
import app.liverelay.core.players.PlayerCommands
import app.liverelay.core.model.RawMessage
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.sim.SimFactory
import kotlin.random.Random
import kotlin.test.*

class HighlightTest {
    private val razlan = EventUser("11", "razlan.putra", "razlan putra jaya"); private val short = EventUser("12", "razlan_x", "razlan"); private val fancy = EventUser("13", "sara", "sαrα :‹"); private val kira = EventUser("14", "kira", "K I R A✓"); private val mod = EventUser("15", "modi", "Modi", moderator = true)
    private var t = 1_000L; private var step = 1L
    private fun say(u: EventUser, text: String) = CanonicalEvent(key = "m${t}", roomId = "7", type = EventType.CHAT, serverTime = t.also { t += step }, receivedAt = 0, receivedBy = "x", user = u, text = text)
    private fun chat(vararg l: Pair<EventUser, String>) = l.map { (u, s) -> say(u, s) }.reversed()
    private fun ask(command: String, all: List<CanonicalEvent>) = (Highlights.parse(command) as HighlightCommand.Show).let { Highlights.find(it, all)?.text }

    @Test fun `the command is recognised in every way it is written`() {
        for (s in listOf("@razlan !show", "!show 4731", "!SHOW", "! show mvp", "\uFF01show", "@razlan!show", "!show4731", "@a \u200E!show")) assertTrue(Highlights.parse(s) is HighlightCommand.Show, s)
        for (s in listOf("!hide", "@razlan !Hide", "! hide")) assertEquals(HighlightCommand.Hide, Highlights.parse(s), s)
        for (s in listOf(null, "", "show", "!showtime", "!hidden", "!main Akim 737373737", "wow!", "sho!w")) assertNull(Highlights.parse(s), "$s")
        assertTrue(PlayerCommands.parse("@razlan !show 737373737").isEmpty(), "never a player")
    }
    @Test fun `the newest comment of the person who was answered, or the one with the word`() {
        val all = chat(razlan to "bang kalau mvp dapat main lagi kan bang", kira to "nak main berapa game", razlan to "nak join boleh", fancy to "boleh ke nak kenal", razlan to "haha", short to "saya razlan lain", mod to "@razlan putra jaya !show", razlan to "nak join boleh tak bang")
        val before = all.drop(1)
        assertEquals("haha", ask("@razlan putra jaya !show", before)); assertEquals("nak join boleh tak bang", ask("@razlan putra jaya !show", all), "a command is never the comment")
        assertEquals("bang kalau mvp dapat main lagi kan bang", ask("@razlan putra jaya !show mvp", all)); assertEquals("bang kalau mvp dapat main lagi kan bang", ask("@razlan putra jaya  mvp !show", all)); assertEquals("bang kalau mvp dapat main lagi kan bang", ask("!show @Razlan Putra Jaya MVP", all))
        assertEquals("nak join boleh tak bang", ask("@razlan putra jaya !show join", all)); assertEquals("bang kalau mvp dapat main lagi kan bang", ask("@razlan putra jaya !show mvp lagi", all), "all words, in any place")
        assertNull(ask("@razlan putra jaya !show piano", all), "no such word: nothing rather than another comment")
        assertEquals("saya razlan lain", ask("@razlan !show", all), "the longer name is somebody else"); assertEquals("boleh ke nak kenal", ask("@sαrα :‹ !show", all)); assertEquals("nak main berapa game", ask("@K I R A✓ !show", all)); assertEquals("nak main berapa game", ask("@kira !show", all), "by username")
        assertNull(ask("@siapa ni !show", all)); assertNull(ask("!show", all)); assertNull(ask("@ !show", all)); assertNull(ask("@razlan putra jaya !show", emptyList()))
    }
    @Test fun `a name typed by hand counts only when it can be one person`() {
        val one = chat(razlan to "satu", kira to "dua"); assertEquals("satu", ask("!show razlan", one)); assertEquals("satu", ask("!show razlan satu", one)); assertNull(ask("!show razlan tiga", one)); assertNull(ask("!show ra", one))
        val two = chat(EventUser("21", null, "Akim Gaming") to "a1", EventUser("22", null, "Akim Official") to "a2"); assertNull(ask("!show akim", two)); assertEquals("a1", ask("!show akim gaming", two))
        val same = chat(EventUser("31", null, "Ali") to "mvp saya", EventUser("32", null, "Ali") to "hai"); assertEquals("hai", ask("@Ali !show", same)); assertEquals("mvp saya", ask("@Ali !show mvp", same))
    }
    @Test fun `a code means exactly one comment, also on another device`() { step = 6_000   // ten comments a minute
        val r = Random(4); val people = List(60) { EventUser("9$it", "u$it", "Orang $it") }; val all = List(2_000) { say(people[r.nextInt(60)], "komen nombor $it") }.reversed()
        val lengths = HashMap<Int, Int>()
        for (e in all) { val c = Highlights.shortCode(e, all); lengths.merge(c.length, 1, Int::plus); val there = all.map { it.copy(key = "other-${it.key}", receivedBy = "phone", receivedAt = 5) }; if (e.serverTime / step % 20 == 0L) assertEquals(e.text, ask("!show $c", there)) }
        println("HIGHLIGHT code lengths $lengths"); assertTrue(lengths.keys.all { it in 4..8 }); assertTrue(lengths.getOrDefault(4, 0) > 1_500) // Also exclude collisions with older rows.
        assertEquals("sama", ask("!show " + Highlights.shortCode(say(razlan, "sama"), emptyList()), chat(razlan to "sama", kira to "lain", razlan to "sama"))); assertNull(ask("!show 0000", chat(razlan to "x")).takeIf { !Highlights.code(say(razlan, "x")).startsWith("0000") })
        assertEquals(Highlights.code(say(razlan, "a b")), Highlights.code(say(razlan, " a b ").copy(user = razlan.copy(nickname = "nama baru"))))
    }
    @Test fun `a code can be sent again with other words around it`() {
        val all = chat(razlan to "nak main", kira to "8 orang", razlan to "haha"); val n = Highlights.code(all[2]).take(4)
        for (s in listOf("!show $n", "!show $n lagi", "!SHOW $n lagi sekali bang", "$n !show", "!show$n", "@razlan putra jaya !show $n lagi")) assertEquals("nak main", ask(s, all), s)
        assertNull(ask("tengok ni $n !show", all), "words before the command are a name"); assertEquals("8 orang", ask("@kira !show", all))
    }
    @Test fun `in a fast chat a code still means the same comment two minutes later`() {
        val people = List(1_000) { EventUser("8$it", "v$it", "Viewer $it") }; val r = Random(12); val digits = LinkedHashMap<Int, Int>()
        for (perSecond in listOf(1, 5, 20, 50)) { t = 1_000; step = 1_000L / perSecond; val all = List(perSecond * 240) { say(people[r.nextInt(1_000)], "komen $it ${r.nextInt()}") }; val half = perSecond * 120
            val seen = all.subList(0, half).reversed(); val later = all.reversed(); var wrong = 0; val pick = all.subList(maxOf(0, half - 1_200), half).shuffled(r).take(400)
            for (e in pick) { val c = Highlights.shortCode(e, seen); digits[perSecond] = c.length; val hit = Highlights.find(HighlightCommand.Show("", c), later); if (hit == null) wrong++ else assertEquals(e.key, hit.key) }
            println("HIGHLIGHT $perSecond/s: ${digits[perSecond]} digits, $wrong of ${pick.size} codes unavailable after two minutes"); assertTrue(wrong * 50 <= pick.size, "$perSecond/s: $wrong") }
        assertTrue(digits[1]!! <= 5 && digits[50]!! >= 6, "$digits"); step = 1
    }
    @Test fun `ambiguous short codes never select the newer person`() {
        val rows = List(500) { say(razlan, "different $it") }
        val pair = rows.groupBy { Highlights.code(it).take(4) }.values.first { it.size > 1 }
        assertNull(ask("!show " + Highlights.code(pair.first()).take(4), pair))
        for (e in pair) assertEquals(e.text, ask("!show " + Highlights.shortCode(e, pair), pair))
    }
    @Test fun `random text never breaks it`() {
        val r = Random(9); val bits = listOf("@", "!show", "!hide", " ", "razlan", "\uFF01", "\uD83D\uDE00", "\uD83D", "4731", "mvp", "\u200D", "ا", "!", "(", "\\", "[", "$", "\n"); val all = chat(razlan to "mvp", fancy to "\uD83D\uDE00", kira to "a")
        repeat(20_000) { val s = List(r.nextInt(9)) { bits[r.nextInt(bits.size)] }.joinToString(""); (Highlights.parse(s) as? HighlightCommand.Show)?.let { Highlights.find(it, all) } }
    }
    @Test fun `comments take turns, each for its full time`() {
        var now = 0L; val b = CommentBoard { now }
        fun card(id: String) = CommentCard(id, id, null, id)
        fun up() = b.card.value?.id
        b.show(card("a")); b.show(card("b")); assertEquals("a", up()); now = 7_900; b.tick(); assertEquals("a", up()); now = 8_000; b.tick(); assertEquals("b", up()); now = 15_900; b.tick(); assertEquals("b", up()); b.show(card("b")); now = 16_100; b.tick(); assertEquals("b", up(), "asked for again: starts over"); now = 23_900; b.tick(); assertNull(up())
        b.show(card("c")); b.show(card("d")); b.close("x"); assertEquals("c", up()); b.close("c"); assertEquals("d", up()); b.close("c"); assertEquals("d", up(), "a late swipe does not take the next one"); b.close(); assertNull(up()); b.close(); assertNull(up())
        b.show(card("0")); for (i in 1..9) b.show(card("$i")); val seen = ArrayList<String>(); while (true) { seen.add(up() ?: break); b.close() }; assertEquals(listOf("0", "5", "6", "7", "8", "9"), seen); b.show(card("z")); b.show(card("y")); b.clear(); assertNull(up())
    }
}

/** The newest comments above the game. */
class ScreenChatTest {
    private var now = 1_800_000_000_000L; private val f = SimFactory(5, now = { now }); private val reader = Normalizer("t"); private val chat = ScreenChat { now }
    private fun ev(r: RawMessage, room: String = "7") = (reader.normalize(r, room) as Normalizer.Result.Event).event
    private fun say(n: Int, text: String, room: String = "7", stickers: List<Int> = emptyList()) { now += 1_000; chat.offer(ev(f.chat(f.users[n], text, stickers = stickers), room)) }
    private val texts get() = chat.view.value.lines.map { it.text }

    @Test fun adaptiveChatTimes() {
        for ((count, seconds) in listOf(0 to 5, 3 to 5, 4 to 7, 8 to 7, 9 to 10, 15 to 10, 16 to 12)) {
            say(count + 1, if (count == 0) "🤣 🎉 🤣 🎉" else "word ".repeat(count))
            assertEquals(now + seconds * 1000L, chat.view.value.lines.last().expires)
        }
    }

    @Test fun `emoji and emote events use message identity and invisible names fall back to handle`() {
        val raw = f.chat(f.users[2], "😂👍🏽❤️‍🔥")
        val first = ev(raw)
        chat.offer(first.copy(user = first.user!!.copy(nickname = "\uFFF4\u200B")))
        chat.offer(first)
        chat.offer(first.copy(key = "next"))
        assertEquals(listOf("😂👍🏽❤️‍🔥"), texts)
        assertEquals(2, chat.view.value.lines.single().repetitions)
        assertEquals(f.users[2].handle, chat.view.value.lines.first().name)
        val bytes = PbWriter().msg(1) { long(2, 909); long(3, 900000) }
            .msg(2) { long(1, 55); str(3, "sample") }
            .msg(3) { str(1, "99"); msg(2) { str(1, "https://example.org/sample.webp") } }.toByteArray()
        val sticker = ev(RawMessage("WebcastEmoteChatMessage", bytes, now))
        chat.offer(sticker)
        assertEquals(listOf("https://example.org/sample.webp"), chat.view.value.lines.last().stickers)
    }

    @Test fun `VIP follows account identity and role fallback without changing text`() {
        val links = ChatVips()
        val line = ChatLine("a", "duplicate", null, "hello", userId = "1", handle = "one", badges = Badges(fanLevel = 8))
        val other = line.copy(id = "b", userId = "2", handle = "two")
        val v = Vip(name = "duplicate", tiktok = "ONE", matches = 1, id = "1")
        val both = links.apply(listOf(line, other), listOf(v))
        assertEquals(listOf(ChatRole.VIP, ChatRole.FAN), both.first().roles)
        assertFalse(both.last().vip)
        val renamed = links.apply(listOf(line.copy(handle = "renamed")), listOf(v)).single()
        assertTrue(renamed.vip)
        assertEquals(listOf(ChatRole.SUPER, ChatRole.VIP), renamed.copy(badges = Badges(superFan = true)).roles)
        assertEquals(ChatRole.MOD, renamed.copy(moderator = true).roles.first())
        assertEquals(ChatRole.GUEST, renamed.copy(special = true).roles.first())
        val expired = links.apply(both, listOf(v.copy(matches = 0)).filter { it.active(now) })
        assertEquals(listOf(ChatRole.FAN), expired.first().roles)
        assertEquals("hello", expired.first().text)
    }

    @Test fun `distinct joins queue separately and timing is recorded once per display`() {
        val alerts = AlertEngine(AlertConfig(), clock = { now }, slots = { 1 })
        val delays = mutableListOf<Long>()
        repeat(3) { index ->
            alerts.arrival(AlertKind.SUPER_HERE, "Sim", null, "1", "7", "event$index", true) { queued, shown -> delays += shown - queued }
        }
        assertEquals(listOf(0L), delays)
        repeat(3) { now += 20_000; alerts.tick() }
        assertEquals(listOf(0L, 20_000L, 40_000L), delays)
    }

    @Test fun `a gift takes one comment slot, a combo changes quantity and peer replay stays silent`() {
        say(1, "!wow")
        val user = f.users[2]
        val first = ev(f.gift(user, SimFactory.ROSE, 1, false, 909))
        val last = ev(f.gift(user, SimFactory.ROSE, 5, true, 909))
        chat.offer(first); chat.offer(last); chat.offer(first)
        assertEquals(2, texts.size)
        assertEquals("!wow", texts.first())
        assertEquals(5L, chat.view.value.lines.last().gift?.count)
        assertEquals(first.key, chat.view.value.lines.last().id)
        chat.fold(true)
        val old = ev(f.chat(user, "missed"))
        chat.supplement("7", listOf(last, old, old), true)
        chat.offer(old)
        assertEquals(1, texts.count { it == "missed" })
        assertEquals(0, chat.view.value.fresh)
        chat.supplement("9", listOf(old.copy(roomId = "9", key = "wrong")), false)
        assertEquals(3, texts.size)
        chat.offer(ev(f.gift(user, SimFactory.ROSE, 1, true, 910)))
        assertEquals(2, chat.view.value.lines.count { it.gift != null })
    }

    @Test fun `a new comment comes in at the bottom and the topmost goes`() {
        for (i in 1..4) say(i, "nombor $i"); assertEquals(listOf("nombor 1", "nombor 2", "nombor 3", "nombor 4"), texts); say(5, "  dua\n baris "); assertEquals(listOf("nombor 2", "nombor 3", "nombor 4", "dua baris"), texts); now += 3_600_000; assertEquals(4, texts.size, "nothing fades by itself")
        val l = chat.view.value.lines.last(); assertEquals(f.users[5].nickname, l.name); assertFalse(l.moderator); say(7, "aku mod"); assertTrue(chat.view.value.lines.last().moderator)
    }
    @Test fun `commands stay out and repeated messages share a slot only for the same viewer`() {
        say(1, "gg"); say(1, "GG"); say(2, "gg")
        assertEquals(listOf("gg", "gg"), texts)
        assertEquals(listOf(2, 1), chat.view.value.lines.map { it.repetitions })
        for (c in listOf("!main Akim 737373737 (1234)", "!show 8078", "!hide", "! buang 737373737", "@Akim !main 737373737")) say(3, c)
        assertEquals(2, texts.size)
        say(1, "gg"); assertEquals(3, texts.size)
        say(4, "", stickers = listOf(1, 2)); say(4, "", stickers = listOf(1, 2))
        assertEquals(2, chat.view.value.lines.last().repetitions)
        assertEquals(2, chat.view.value.lines.last().stickers.size)
        say(4, "", stickers = listOf(3))
        assertEquals(1, chat.view.value.lines.last().stickers.size)
        assertEquals(1, chat.view.value.lines.last().repetitions)
    }

    @Test fun `ID grouping keeps the first message, with a fixed 30 second deadline`() {
        say(1, "Bang ni ID saya 123456")
        say(1, "ni id 123456"); say(1, "123 456"); say(1, "Bang invite 123456")
        assertEquals("Bang ni ID saya 123456", texts.single())
        assertEquals(4, chat.view.value.lines.single().repetitions)
        now += 25_000
        say(1, "123456")
        assertEquals(5, chat.view.value.lines.single().repetitions)
        say(1, "123456")
        assertEquals(listOf(5, 1), chat.view.value.lines.map { it.repetitions })
    }

    @Test fun `another person, a corrected ID, a server change and questions stay distinct`() {
        say(1, "123456 (7890)"); say(1, "ID 123 456 server 7890"); say(1, "123456 7890")
        say(1, "123456 (7891)")
        assertEquals(listOf(3, 1), chat.view.value.lines.map { it.repetitions })
        chat.clear()
        say(1, "123456"); say(1, "123457"); say(1, "123456 dah invite ke?"); say(1, "salah id 123456")
        assertEquals(4, texts.size)
        chat.clear()
        say(1, "123456"); say(2, "id 123456")
        assertEquals(2, texts.size)
        for (text in listOf("RM10", "500 likes", "20k", "RM123456", "123456 likes", "123456?", "invite 123456 lepas ni")) {
            chat.clear(); say(1, text); now += 7_000; say(1, text)
            assertEquals(2, texts.size, text)
        }
    }

    @Test fun `stretched shouts and repeated emoji group without extending the five second window`() {
        say(1, "Banggg"); say(1, "Banggggg"); say(1, "BAN GGG")
        assertEquals(3, chat.view.value.lines.single().repetitions)
        now += 2_000; say(1, "bang")
        assertEquals(2, texts.size)
        say(1, "🔥"); say(1, "🔥🔥🔥"); say(1, "😂")
        assertEquals(listOf(3, 1, 2, 1), chat.view.value.lines.map { it.repetitions })
    }

    @Test fun `different messages share space, independent of badges and gifts`() {
        for (author in listOf(7, 2, 1)) {
            chat.clear()
            repeat(4) { say(author, "text $it") }
            assertEquals(4, texts.size)
            say(8, "other")
            repeat(6) { say(author, "next $it") }
            assertEquals(listOf("other", "next 4", "next 5"), texts)
            chat.offer(ev(f.gift(f.users[author], SimFactory.ROSE, 1, false, 901)))
            say(author, "next 6")
            chat.offer(ev(f.gift(f.users[author], SimFactory.ROSE, 4, true, 901)))
            assertEquals(listOf("other", "next 5", "", "next 6"), texts)
            assertEquals(4, chat.view.value.lines[2].gift?.count)
        }
    }

    @Test fun `an evicted ID cannot reappear until expiry, a new room is independent`() {
        say(1, "123456")
        repeat(4) { say(10 + it, "different") }
        say(1, "bang invite 123456")
        assertFalse(texts.contains("bang invite 123456"))
        now += 30_000; say(1, "123456")
        assertEquals("123456", texts.last())
        say(1, "123456", room = "9")
        assertEquals(1, chat.view.value.lines.single().repetitions)
    }

    @Test fun `recovered and local comments use one grouping rule and count each event once`() {
        chat.fold(true)
        val first = ev(f.chat(f.users[1], "123456"))
        val next = ev(f.chat(f.users[1], "ID 123456", time = now + 4000))
        chat.fill("7", listOf(first, next))
        chat.fold(true)
        chat.offer(first)
        chat.supplement("7", listOf(next, first), true)
        val third = ev(f.chat(f.users[1], "123 456", time = now + 8000))
        chat.supplement("7", listOf(third), false)
        chat.offer(third)
        assertEquals(3, chat.view.value.lines.single().repetitions)
        assertEquals(0, chat.view.value.fresh)
        assertEquals(first.key, chat.view.value.lines.single().id)
    }
    @Test fun `folded it counts what is new, and unfolds with the next LIVE`() {
        say(1, "a"); chat.fold(true); say(2, "b"); say(3, "c"); chat.offer(ev(f.like(f.users[1], 5, 7_914))); chat.offer(ev(f.viewers(31))); chat.view.value.let { assertEquals(2, it.fresh); assertEquals(7_914L, it.likes); assertEquals(31L, it.viewers); assertTrue(it.folded); assertEquals(3, it.lines.size) }
        chat.fold(false); assertEquals(0, chat.view.value.fresh); chat.fold(true); say(4, "d", room = "8"); chat.view.value.let { assertFalse(it.folded); assertEquals(listOf("d"), it.lines.map { l -> l.text }); assertNull(it.likes) }
    }
    @Test fun `what was said a moment ago is there at once and counts as nothing new`() {
        say(1, "baru"); chat.fold(true); val old = listOf("satu", "dua", "tiga", "empat").mapIndexed { i, t -> ev(f.chat(f.users[10 + i], t, time = now - 4000 + i)) }; chat.fill("7", old, 500, 12); chat.view.value.let { assertEquals(listOf("dua", "tiga", "empat", "baru"), it.lines.map { l -> l.text }); assertEquals(0, it.fresh); assertTrue(it.folded); assertEquals(500L, it.likes) }
        chat.fill("9", old.map { it.copy(roomId = "9") }); chat.view.value.let { assertFalse(it.folded); assertEquals(4, it.lines.size); assertNull(it.likes) }
    }
}
