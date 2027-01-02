package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.core.store.LiveStore
import kotlin.test.*

class WebChatBackupTest {
    @Test fun gapsAndReloads() {
        val db = memoryStore()
        try {
            val id = db.open()
            val f = SimFactory(42)
            val u = f.users[2]
            val gaps = setOf(4, 6, 10, 11, 12, 19, 24, 29, 34, 36, 54, 55)
            val lines = (1..68).map { WebChatLine(it, u.nickname, "sample $it") }
            db.feed(id, lines.filter { it.index !in gaps }.map { f.chat(u, it.text, T0 + it.index) })
            val before = db.fingerprint(id)
            val backup = WebChatBackup(db, ROOM)
            val result = backup.accept(lines, T0 + 100, T0 + 100)
            assertEquals(gaps.map { "sample $it" }, result.added.map { it.text })
            assertTrue(result.fresh.isEmpty())
            val screen = ScreenChat()
            screen.supplement(ROOM, result.added, true)
            assertTrue(screen.view.value.lines.isEmpty())
            assertTrue(backup.accept(lines, T0 + 200, T0 + 200).added.isEmpty())
            val reopened = WebChatBackup(db, ROOM)
            assertTrue(reopened.accept(lines, T0 + 300, T0 + 300).added.isEmpty())
            assertEquals(68, db.comments(ROOM, 200).size)
            assertEquals(before, db.fingerprint(id))
        } finally { db.close() }
    }

    @Test fun newMessagesAndRoomChange() {
        val db = memoryStore()
        try {
            val id = db.open()
            val f = SimFactory(42)
            val u = f.users[1]
            val backup = WebChatBackup(db, ROOM)
            val base = listOf(WebChatLine(1, u.nickname, "hello"))
            assertTrue(backup.accept(base, T0, T0).added.isEmpty())
            db.feed(id, listOf(f.chat(u, "hello [smile]", T0 + 1)))
            assertTrue(backup.accept(base, T0 + 10, T0 + 10).added.isEmpty())
            val more = base + listOf(WebChatLine(2, "One", "hello"), WebChatLine(3, "Two", "hello"),
                WebChatLine(4, "Three", "!showqueue"), WebChatLine(5, "Four", "   "))
            val result = backup.accept(more, T0 + 20, T0 + 20)
            assertEquals(2, result.fresh.size)
            assertTrue(result.fresh.all { it.user?.id == LiveStore.UNKNOWN_USER && it.user?.moderator == false })
            val screen = ScreenChat()
            screen.supplement(ROOM, result.fresh, false)
            assertEquals(2, screen.view.value.lines.size)
            val room = "7000000000000000002"
            db.openSession(room, "streamer", "999", null, T0 + 30)
            assertTrue(WebChatBackup(db, room).accept(more, T0 + 40, T0 + 40).added.isEmpty())
            assertTrue(db.comments(room, 100).isEmpty())
        } finally { db.close() }
    }
}
