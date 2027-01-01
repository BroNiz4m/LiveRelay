package app.liverelay.core

import app.liverelay.core.alerts.*
import kotlin.test.*

class AnnouncementDragTest {
    private val note = Announcement("W 1\nL 2", upright = PopupPlace(.5f, .5f))
    private fun gesture() = AnnouncementDrag(false, note.upright, 100f, 200f, 8)

    @Test fun tapsAndSmallJitterDoNotSave() {
        val drag = gesture()
        drag.move(107f, 194f, 300, 600)
        assertNull(drag.preview)
        assertSame(note, drag.released(note))
    }

    @Test fun movementIsRelativeToTheFingerAndConstrainedByTheWholeBubble() {
        val drag = gesture()
        drag.move(175f, 50f, 300, 600)
        assertEquals(PopupPlace(.75f, .25f), drag.preview)
        drag.move(-500f, 3000f, 300, 600)
        assertEquals(PopupPlace(0f, 1f), drag.preview)
        drag.move(700f, -800f, 300, 600)
        assertEquals(PopupPlace(1f, 0f), drag.preview)
        assertEquals(note.sideways, drag.released(note).sideways)
    }

    @Test fun noSpaceOnOneAxisAndRemoteHideAreSafe() {
        val drag = gesture()
        drag.move(380f, 500f, -5, 600)
        assertEquals(PopupPlace(.5f, 1f), drag.preview)
        val hidden = note.copy(enabled = false)
        assertSame(hidden, drag.released(hidden))
        assertFalse(drag.released(Announcement()).visible)
    }
}
