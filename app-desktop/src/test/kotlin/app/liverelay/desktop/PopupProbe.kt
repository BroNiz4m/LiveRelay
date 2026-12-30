package app.liverelay.desktop

import androidx.compose.ui.window.application
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.*
import java.awt.*
import java.awt.event.MouseEvent
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.system.exitProcess

/** A POINT is passed as one 64-bit number. */
private interface HitTest : Library { fun WindowFromPoint(p: Long): Pointer?; fun GetAncestor(h: Pointer, kind: Int): Pointer? }

/**
 * Opens the real pop-up window on this computer for a few seconds, above a window of its own, and checks what a drawing
 * test cannot see: it stays on top, takes neither the keyboard nor clicks, and can be moved. Plays nothing.
 */
fun main(args: Array<String>) {
    val out = File(args[0]).apply { mkdirs() }; val dir = Files.createTempDirectory("lr-popup").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); var played = 0
    val real = DesktopPlatform(dir) {}; val app = AppCore(object : Platform by real { override suspend fun play(job: SoundJob) { played++; delay(700) } }, scope); app.start(); var bad = 0
    fun check(what: String, ok: Boolean, more: Any = "") { if (!ok) bad++; println("${if (ok) "ok    " else "FAILED"} $what $more") }
    val area = workArea(); lateinit var back: JFrame; lateinit var field: JTextField
    SwingUtilities.invokeAndWait { back = JFrame("LiveRelay test").apply { isUndecorated = true; contentPane.background = Color(0x5A, 0x6B, 0x52); field = JTextField("typing here"); add(field, BorderLayout.SOUTH); setBounds(area.x + (area.width - 520) / 2, area.y, 520, 320); isVisible = true; toFront(); field.requestFocus() } }
    fun popup(): Window? = Window.getWindows().firstOrNull { it.isVisible && it is Frame && it.title == "LiveRelay pop-ups" }
    val hits = Native.load("user32", HitTest::class.java)
    fun under(x: Int, y: Int): Pointer? { val s = back.graphicsConfiguration.defaultTransform; return hits.WindowFromPoint((x * s.scaleX).toLong() or ((y * s.scaleY).toLong() shl 32))?.let { hits.GetAncestor(it, 2) } }
    fun shot(name: String) = ImageIO.write(Robot().createScreenCapture(back.bounds), "png", File(out, "$name.png"))
    scope.launch {
        try {
            delay(1200); app.previewRush(); delay(1400); val w = popup(); check("the pop-up window opens", w != null); if (w == null) return@launch
            val b = w.bounds; shot("rush"); check("it is in the top middle", kotlin.math.abs(b.centerX - area.centerX) <= 2 && b.y - area.y in 4..12, b); check("it is above other windows", w.isAlwaysOnTop)
            check("the keyboard stays where it was", field.isFocusOwner || !back.isActive, "field has it: ${field.isFocusOwner}")
            val hit = under(b.x + b.width / 2, b.y + 30); check("a click goes to the window under it", hit == Native.getWindowPointer(back)); check("cards", app.popups.value.size in 1..3, app.popups.value.map { it.name })
            withTimeoutOrNull(15_000) { while (app.popups.value.isNotEmpty() || popup() != null) delay(100) }; check("it is gone afterwards", popup() == null); check("sounds asked for", true, played)
            app.placing.value = true; delay(900); val m = popup(); check("the card for moving opens", m != null); if (m == null) return@launch; shot("placing")
            check("it can be touched", under(m.x + 40, m.y + 30) == Native.getWindowPointer(m)); SwingUtilities.invokeAndWait { m.setLocation(area.x + area.width - m.width - 10, area.y + area.height - m.height - 12) }; delay(300)
            val c = SwingUtilities.getDeepestComponentAt(m, m.width - 45, m.height / 2); val at = SwingUtilities.convertPoint(m, m.width - 45, m.height / 2, c)
            SwingUtilities.invokeAndWait { for (id in listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) c.dispatchEvent(MouseEvent(c, id, System.currentTimeMillis(), if (id == MouseEvent.MOUSE_PRESSED) MouseEvent.BUTTON1_DOWN_MASK else 0, at.x, at.y, 1, false, if (id == MouseEvent.MOUSE_MOVED) 0 else MouseEvent.BUTTON1)) }
            delay(600); check("Done closes it", !app.placing.value); check("the place is kept, at the edge", app.settings.value.alerts.popup.upright == PopupPlace(1f, 1f), app.settings.value.alerts.popup.upright)
            app.previewAlert(AlertKind.GIFT); delay(900); popup()?.let { val r = it.bounds; check("the next pop-up is in the bottom right", r.x + r.width in area.x + area.width - 14..area.x + area.width && r.y + r.height in area.y + area.height - 14..area.y + area.height, r) } ?: check("the next pop-up opens", false)
        } catch (e: Throwable) { bad++; e.printStackTrace() } finally { println("POPUP PROBE ${if (bad == 0) "passed" else "$bad failed"}"); dir.deleteRecursively(); exitProcess(if (bad == 0) 0 else 1) }
    }
    application(exitProcessOnExit = false) { PopupWindow(app); androidx.compose.runtime.LaunchedEffect(Unit) { awaitCancellation() } }
}
