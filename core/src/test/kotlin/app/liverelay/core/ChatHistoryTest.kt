package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.sim.SimFactory
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ChatHistoryTest {
    @Test fun pagingAndCatchUp() = runBlocking {
        val db = memoryStore()
        try {
            val session = db.open()
            val f = SimFactory(9)
            fun send(range: IntRange) = db.feed(session, range.map { f.chat(f.users[1], "message $it", T0 + it) })
            send(1..2000)
            val reader = ChatReader()
            val window = ChatHistory(db, session)
            suspend fun load(): ChatPage {
                assertTrue(window.update(reader))
                return window.page().also { assertTrue(it.rows.size <= ChatHistory.KEEP) }
            }
            val start = System.nanoTime()
            var page = load()
            println("First page of 2000: " + page.rows.size + " rows in " + (System.nanoTime() - start) / 1000000 + " ms")
            assertEquals(96, page.rows.size)
            assertEquals("message 2000", page.rows.last().text)
            reader.follow(false)
            val read = linkedSetOf<String>()
            while (true) {
                read.addAll(page.rows.asReversed().map { it.text })
                if (page.before == null) break
                reader.older(page)
                page = load()
            }
            assertEquals((2000 downTo 1).map { "message $it" }, read.toList())
            val atStart = page.rows
            send(2001..2700)
            page = load()
            assertEquals(atStart, page.rows)
            assertEquals(700L, page.arrivals)
            val down = linkedSetOf<String>()
            while (true) {
                down.addAll(page.rows.map { it.text })
                if (page.after == null) break
                reader.newer(page)
                page = load()
            }
            assertEquals((1..2700).map { "message $it" }, down.toList())
            reader.older(page)
            page = load()
            assertNotNull(page.after)
            reader.latest()
            page = load()
            assertEquals("message 2700", page.rows.last().text)
            assertNull(page.after)
            send(2701..3400)
            assertEquals("message 3400", load().rows.last().text)
            assertFalse(window.update(reader))
        } finally { db.close() }
    }

    @Test fun sparseSessionAcrossUnrelatedEvents() {
        val db = memoryStore()
        try {
            val session = db.open()
            val f = SimFactory(8)
            db.feed(session, listOf(f.chat(f.users[1], "earlier")))
            val other = db.openSession("7000000000000000002", "other", "888", null, T0)
            db.feed(other, (1..4100).map { f.chat(f.users[1], "other $it", T0 + it) })
            db.feed(session, listOf(f.chat(f.users[1], "latest")))
            assertEquals(listOf("latest", "earlier"), db.fullChatBefore(session, db.chatHead() + 1, 96).map { it.second.text })
        } finally { db.close() }
    }

    @Test fun commandsAndStreaksAcrossPages() = runBlocking {
        val db = memoryStore()
        try {
            val session = db.open()
            val f = SimFactory(3)
            val u = f.users[1]
            db.feed(session, listOf(f.chat(u, "hello")) + (1..620).map { f.gift(u, SimFactory.ROSE, it, it == 620, 77) } +
                (1..100).map { f.chat(u, "!showqueue") })
            val reader = ChatReader()
            val window = ChatHistory(db, session)
            window.update(reader)
            assertEquals(620L, window.page().rows.single().gift?.count)
            repeat(6) { reader.older(window.page()); window.update(reader) }
            assertEquals(listOf("hello", ""), window.page().rows.map { it.text })
            assertEquals(620L, window.page().rows.last().gift?.count)
            assertNull(window.page().after)
        } finally { db.close() }
    }
}
