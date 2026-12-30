package app.liverelay.core

import app.liverelay.core.highlight.*
import app.liverelay.core.model.*
import app.liverelay.core.players.PlayerCommands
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
        println("HIGHLIGHT code lengths $lengths"); assertTrue(lengths.keys.all { it in 4..8 }); assertTrue(lengths[4]!! > 1_700)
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
            for (e in pick) { val c = Highlights.shortCode(e, seen); digits[perSecond] = c.length; if (Highlights.find(HighlightCommand.Show("", c), later)?.key != e.key) wrong++ }
            println("HIGHLIGHT $perSecond/s: ${digits[perSecond]} digits, $wrong of ${pick.size} codes wrong after two minutes"); assertTrue(wrong * 50 <= pick.size, "$perSecond/s: $wrong") }
        assertTrue(digits[1]!! <= 5 && digits[50]!! >= 6, "$digits"); step = 1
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
