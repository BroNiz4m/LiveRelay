package app.liverelay.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.liverelay.core.app.AppCore
import app.liverelay.core.highlight.CommentCard
import app.liverelay.ui.*
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit

class DesktopDrawing : DrawOnlyHost(false) { override fun decodeImage(bytes: ByteArray) = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    @Composable override fun Moving(name: String, load: () -> ByteArray?, modifier: Modifier) = MovingImage(name, load, modifier) }

object DesktopPopups : PopupHost { override val allowed = true; override fun askPermission() {}; override val turns = false; override val maxOpacity = 100 }

/** The main screen without the taskbar. */
fun workArea(): Rectangle { val g = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration; val b = g.bounds; val i = Toolkit.getDefaultToolkit().getScreenInsets(g); return Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom) }

/** The pop-ups in a window of their own: above other windows, never taking the keyboard, and letting clicks through. */
@Composable fun ApplicationScope.PopupWindow(app: AppCore) {
    val cards by app.popups.collectAsState(); val placing by app.placing.collectAsState(); val solid by app.inFront.collectAsState(); val settings by app.settings.collectAsState(); val popup = settings.alerts.popup
    if (cards.isEmpty() && !placing) return
    val area = remember(cards.isEmpty()) { workArea() }; val at = popup.place(false); val w = PopupGeometry.width(area.width.toFloat(), false, popup.size); val card = PopupGeometry.card(false, popup.size); val up = PopupGeometry.fromBottom(at)
    val h = if (placing) card else PopupGeometry.TALLEST * popup.size.scale + 2; val (x, y) = PopupGeometry.offset(at, area.width.toFloat(), area.height.toFloat(), w, card)
    // Wings, hearts and paper fly out at both sides.
    val (left, right) = if (placing) 0f to 0f else PopupGeometry.sides(x, w, area.width.toFloat()); val full = left + w + right
    val position = WindowPosition((area.x + x - left).dp, (if (up) area.y + area.height - y - h else area.y + y).dp); val state = rememberWindowState(position = position, size = DpSize(full.dp, h.dp))
    LaunchedEffect(position, h, full) { state.position = position; state.size = DpSize(full.dp, h.dp) }
    val host = remember { DesktopDrawing() }
    key(placing) { Window({ app.placing.value = false }, state, title = "LiveRelay pop-ups", undecorated = true, transparent = true, resizable = false, focusable = false, alwaysOnTop = true) {
        LaunchedEffect(Unit) { ClickThrough.set(window, !placing) }
        LrTheme(app, host, background = false) {
            if (placing) WindowDraggableArea { PlacingCard(popup.size, false, {
                val b = window.bounds; val to = PopupGeometry.placeAt((b.x - area.x).toFloat(), (b.y - area.y).toFloat(), area.width.toFloat(), area.height.toFloat(), w, card); app.saveAlerts { it.copy(popup = it.popup.with(false, to)) }; app.placing.value = false }) }
            else Box(Modifier.fillMaxSize().alpha(if (solid) 1f else popup.opacity / 100f).padding(start = left.dp, end = right.dp), contentAlignment = if (up) Alignment.BottomStart else Alignment.TopStart) { PopupStack(cards, popup.size, false, up, Modifier.fillMaxWidth()) }
        } } }
}

/** The comment a moderator highlighted, at the left where the streamer has the comments. Every click goes through it. */
@Composable fun ApplicationScope.CommentWindow(app: AppCore) { val card = app.comments.card.collectAsState().value; var last by remember { mutableStateOf<CommentCard?>(null) }; LaunchedEffect(card) { if (card == null) delay(260); last = card }; if (last == null) return
    val settings by app.settings.collectAsState()
    val style = settings.overlays.card(settings.chat)
    val c = settings.chat.copy(size = style.size)
    val area = remember { workArea() }
    val scale = ChatGeometry.scale(c, false)
    val (x, y) = ChatGeometry.offset(style.portrait, area.width.toFloat(), area.height.toFloat(), scale); val host = remember { DesktopDrawing() }
    val state = rememberWindowState(position = WindowPosition((area.x + x).dp, (area.y + y).dp), size = DpSize((ChatGeometry.WIDTH * scale).dp, (ChatGeometry.CARD * scale).dp))
    Window({ app.comments.close() }, state, title = "LiveRelay comment", undecorated = true, transparent = true, resizable = false, focusable = false, alwaysOnTop = true) {
        LaunchedEffect(Unit) { ClickThrough.set(window, true) }
        LrTheme(app, host, background = false) { ChatLines(null, c, false, Modifier.alpha(style.opacity / 80f), card = card) } }
}

/** A donation: a picture and words on nothing, in a window of its own that lets every click through. */
@Composable fun ApplicationScope.DonationWindow(app: AppCore) {
    val c = app.donation.collectAsState().value ?: return; val alerts = app.settings.collectAsState().value.alerts; val size = alerts.popup.size
    val area = remember(c.id) { workArea() }; val w = DonationGeometry.width(area.width.toFloat(), false, size); val h = DonationGeometry.height(size) + 90 * size.scale; SideEffect { app.popupsBesideDonation = DonationGeometry.beside(alerts, false, area.width.toFloat(), area.height.toFloat()) }; val position = WindowPosition((area.x + (area.width - w) / 2).dp, (area.y + DonationGeometry.top(alerts.donations, false, area.height.toFloat(), size)).dp)
    val state = rememberWindowState(position = position, size = DpSize(w.dp, h.dp)); LaunchedEffect(position, w, h) { state.position = position; state.size = DpSize(w.dp, h.dp) }; val host = remember { DesktopDrawing() }
    Window({}, state, title = "LiveRelay donation", undecorated = true, transparent = true, resizable = false, focusable = false, alwaysOnTop = true) {
        LaunchedEffect(Unit) { ClickThrough.set(window, true) }
        LrTheme(app, host, background = false) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { DonationOverlay(c, alerts.donations, alerts.donation.volume, size, false, app::videoEnded, Modifier.fillMaxWidth()) } } }
}

/** Clicks on the pop-up reach the window under it, and the pop-up has no button in the taskbar. */
object ClickThrough {
    private interface User32 : Library { fun GetWindowLongPtrW(h: Pointer, i: Int): Long; fun SetWindowLongPtrW(h: Pointer, i: Int, v: Long): Long }
    private const val EX_STYLE = -20; private const val TRANSPARENT = 0x20L; private const val LAYERED = 0x80000L; private const val TOOL = 0x80L; private const val NO_ACTIVATE = 0x08000000L; private const val APP_WINDOW = 0x40000L
    fun set(w: java.awt.Window, through: Boolean) { runCatching { val u = Native.load("user32", User32::class.java); val h = Native.getWindowPointer(w); val old = u.GetWindowLongPtrW(h, EX_STYLE) and APP_WINDOW.inv() or TOOL
        u.SetWindowLongPtrW(h, EX_STYLE, if (through) old or TRANSPARENT or LAYERED or NO_ACTIVATE else old and TRANSPARENT.inv()) } }
}
