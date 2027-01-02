package app.liverelay.android

import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.liverelay.core.alerts.AlertConfig
import app.liverelay.core.alerts.AnnouncementDrag
import app.liverelay.core.alerts.ChatConfig
import app.liverelay.core.alerts.LayerConfig
import app.liverelay.core.alerts.Layer
import app.liverelay.core.alerts.OverlayEdit
import app.liverelay.core.alerts.PopupPlace
import app.liverelay.core.alerts.PopupConfig
import app.liverelay.core.app.AppCore
import app.liverelay.core.donations.DonationMedia
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.abs

/** What the settings screen asks about pop-ups on this phone. */
class PhonePopups(private val context: Context) : PopupHost {
    override val allowed get() = Settings.canDrawOverlays(context)
    override fun askPermission() {
        val own = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Some phones have only the general list, a few have neither.
        runCatching { context.startActivity(own) }.recoverCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .recoverCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    override val opensList = Build.VERSION.SDK_INT >= 30
    // Restricted settings came with Android 13. The pop-up permission is one of them since 15, on some phones maybe earlier.
    override val mayRefuse = Build.VERSION.SDK_INT >= 33
    override val mayAddTile = Build.VERSION.SDK_INT >= 33
    override fun addTile() { if (Build.VERSION.SDK_INT >= 33) context.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(context, ChatTile::class.java), "Comments", Icon.createWithResource(context, R.drawable.ic_chat), context.mainExecutor) {} }
    override fun openAppInfo() { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    override val turns = true
    override val maxOpacity get() = maxOpacity(context)
    companion object {
        /** From Android 12 on, touches pass through a pop-up only when it is at least a little see-through. */
        fun maxOpacity(c: Context) = if (Build.VERSION.SDK_INT >= 31) (c.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch * 100).toInt().coerceIn(40, 100) else 90
    }
}

/**
 * Draws the pop-ups in a window above every other app. The window exists only while there is something to show, takes no
 * touches (only the bar of the comments does), and never reaches under the camera cut-out. All methods run on the main thread.
 */
class PopupOverlay(private val app: App, private val core: AppCore) {
    private val context: Context = if (Build.VERSION.SDK_INT >= 30) app.createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) else app
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density get() = context.resources.displayMetrics.density
    private val turned = MutableStateFlow(0)
    private var view: Frame? = null; private var params: WindowManager.LayoutParams? = null; private var owner: Owner? = null; private var leaving: Job? = null
    private val look = mutableStateOf(Look(PopupConfig(), false, false))
    /** [left], [right]: how much wider than the pop-ups the window is, for what flies out of them. */
    private data class Look(val popup: PopupConfig, val wide: Boolean, val placing: Boolean, val left: Float = 0f, val right: Float = 0f)
    /** Usable part of the screen in pixels: without the bars that are visible now and without the cut-out. */
    private class Area(val w: Int, val h: Int) { val wide get() = w > h }

    private val host = object : DrawOnlyHost(true) { override fun decodeImage(bytes: ByteArray) = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        @Composable override fun Moving(name: String, load: () -> ByteArray?, modifier: Modifier) = MovingImage(name, load, modifier)
        @Composable override fun Video(media: DonationMedia, volume: Int, ended: (String?) -> Unit, modifier: Modifier) = DonationVideo(media, volume, ended, modifier) }

    fun start(scope: CoroutineScope) {
        app.getSystemService(DisplayManager::class.java).registerDisplayListener(object : DisplayManager.DisplayListener { override fun onDisplayAdded(id: Int) {}; override fun onDisplayRemoved(id: Int) {}; override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) turned.value++ } }, Handler(Looper.getMainLooper()))
        scope.launch(Dispatchers.Main) {
            core.refreshOverlay.drop(1).collect {
                removeChat()
                floating.keys.toList().forEach { display(it, false) }
                drawQueue(false, core.settings.value.overlays.queue)
                turned.value++
            }
        }
        scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(3500)
                val live = core.production.monitor.state.value.recording && core.isScreen() && !core.inFront.value
                val needsChat = live && core.chatOn.value && core.chat.value != null
                val needsNotice = live && banners.any { banner(it).value.visible }
                val needsQueue = live && core.queueVisible.value
                val allowed = Settings.canDrawOverlays(app)
                val lostChat = needsChat && (chatBar?.view?.isAttachedToWindow != true || chatLines?.view?.isAttachedToWindow != true)
                val lostBanner = needsNotice && banners.any { banner(it).value.visible && floating[it]?.view?.isAttachedToWindow != true }
                val lostQueue = needsQueue && queuePane?.view?.isAttachedToWindow != true
                if (allowed && (lostChat || lostBanner || lostQueue)) {
                    if (lostChat) removeChat()
                    if (lostBanner) banners.forEach { display(it, false) }
                    if (lostQueue) drawQueue(false, core.settings.value.overlays.queue)
                    turned.value++
                    delay(900)
                }
                core.overlayIssue.value = when {
                    !live -> null
                    (needsChat || needsNotice || needsQueue) && !allowed -> "Allow LiveRelay to display over other apps on the phone."
                    lostChat && core.chatOn.value && chatBar?.view?.isAttachedToWindow != true -> "Comments could not be restored."
                    lostBanner && banners.any { banner(it).value.visible && floating[it]?.view?.isAttachedToWindow != true } -> "Announcement unavailable."
                    lostQueue && core.queueVisible.value && queuePane?.view?.isAttachedToWindow != true -> "Queue unavailable."
                    else -> null
                }
            }
        }
        scope.launch(Dispatchers.Main) {
            turned.collect { val a = area(); core.phoneSize.value = (a.w / density).toInt() to (a.h / density).toInt() }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.queueVisible, core.settings.map { it.overlays.queue }.distinctUntilChanged(), turned, core.inFront) {
                visible, style, _, own -> (visible && !own) to style
            }.collect { (visible, style) ->
                try { drawQueue(visible, style) } catch (e: Exception) {
                    core.diag.warn("popup", "Queue unavailable: ${e.javaClass.simpleName}")
                    drawQueue(false, style)
                }
            }
        }
        for (layer in banners) scope.launch(Dispatchers.Main) {
            combine(banner(layer), core.settings.map { it.overlays }.distinctUntilChanged(),
                core.production.monitor.state.combine(core.isStreaming) { state, target -> state.recording && target }.distinctUntilChanged(),
                turned, core.inFront) { notice, _, live, _, own -> live && !own && notice.visible
            }.collect { on ->
                try { display(layer, on) } catch (e: Exception) {
                    core.diag.warn("popup", "Announcement unavailable: " + e.javaClass.simpleName)
                    display(layer, false)
                }
            }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.motion, turned, core.isStreaming) { c, _, active ->
                c?.takeIf { active && it.action == "drag" }?.edit
            }.collectLatest {
                try { animateMotion(it) } catch (e: CancellationException) { throw e }
                catch (e: Exception) { core.diag.warn("popup", "Preview unavailable: " + e.javaClass.simpleName) }
            }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.comments.card, core.isStreaming, core.settings.map { it.chat to it.overlays }.distinctUntilChanged(),
                turned, core.inFront) { card, active, _, _, own -> !own && card != null && (active || card.simulated)
            }.collectLatest { on ->
                if (!on && core.comments.card.value == null && !core.inFront.value) delay(260)
                try { display(Layer.HIGHLIGHT, on) } catch (e: Exception) {
                    core.diag.warn("popup", "Highlight unavailable: " + e.javaClass.simpleName)
                    display(Layer.HIGHLIGHT, false)
                }
            }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.donation.map { it != null }.distinctUntilChanged(), core.settings.map { it.alerts to it.overlays.donation }.distinctUntilChanged().map { it.first }, turned, core.inFront) { any, a, _, own -> (any && !own) to a }.collect { (any, a) ->
                try { donation(any, a) } catch (e: Exception) { core.diag.warn("popup", "A donation cannot be shown: ${e.javaClass.simpleName} ${e.message}"); removeDonation() }
            }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.chat.map { it != null }.distinctUntilChanged(), core.comments.card.combine(core.isStreaming) { card, active -> card != null && (active || card.simulated) }.distinctUntilChanged(), core.settings.map { it.chat to it.overlays.chatOpacity }.distinctUntilChanged().map { it.first }, turned, core.inFront) { any, one, c, _, own -> Triple(any && !own, one && !own, c) }.collectLatest { (any, one, c) ->
                // The highlighted comment goes softly, and until then its window has to stay.
                if (!any && !one && chatBar == null && chatLines != null) delay(260)
                try { chat(any, one, c) } catch (e: Exception) { core.diag.warn("popup", "Comments cannot be shown: ${e.javaClass.simpleName} ${e.message}"); removeChat() }
            }
        }
        scope.launch(Dispatchers.Main) {
            combine(core.popups.map { it.isNotEmpty() }.distinctUntilChanged(), core.placing, core.settings.map { it.alerts.popup }.distinctUntilChanged(), turned, core.inFront) { any, placing, popup, _, own -> Triple(any && !own, placing, popup) }.collect { (any, placing, popup) ->
                try { val area = area(); core.popupPlaces = if (area.wide) 2 else 3; show(any || placing, placing, popup, area) } catch (e: Exception) { core.diag.warn("popup", "Pop-ups cannot be shown: ${e.javaClass.simpleName} ${e.message}"); remove(); if (placing) core.placing.value = false }
            }
        }
    }

    // Before Android 11 there is no other way to ask for the height of the status bar without a visible screen of one's own.
    @SuppressLint("DiscouragedApi", "InternalInsetResource") private fun area(): Area {
        if (Build.VERSION.SDK_INT >= 30) { val m = windows.maximumWindowMetrics; val i = m.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); return Area(m.bounds.width() - i.left - i.right, m.bounds.height() - i.top - i.bottom) }
        @Suppress("DEPRECATION") val p = Point().also { windows.defaultDisplay.getSize(it) }; val bar = context.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) context.resources.getDimensionPixelSize(it) else (24 * density).toInt() }
        return Area(p.x, p.y - bar)
    }

    private fun show(on: Boolean, placing: Boolean, popup: PopupConfig, area: Area) {
        if (!on || !Settings.canDrawOverlays(app)) { if (placing && on) core.placing.value = false
            // While LiveRelay is in front it draws them itself, or they would be there twice.
            if (core.inFront.value) { leaving?.cancel(); remove(); return }
            // Kept for a moment: the next gift often comes within a second.
            if (view != null && leaving == null) leaving = app.scope.launch(Dispatchers.Main) { delay(1_500); remove() }; return }
        leaving?.cancel(); leaving = null
        val d = density; val wide = area.wide; val w = PopupGeometry.width(area.w / d, wide, popup.size); val card = PopupGeometry.card(wide, popup.size); val at = popup.place(wide); val (x, y) = PopupGeometry.offset(at, area.w / d, area.h / d, w, card)
        val p = params ?: WindowManager.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, PixelFormat.TRANSLUCENT).apply { title = "LiveRelay pop-ups" }
        val (left, right) = if (placing) 0f to 0f else PopupGeometry.sides(x, w, area.w / d); p.width = ((left + w + right) * d).toInt(); p.gravity = Gravity.START or (if (PopupGeometry.fromBottom(at)) Gravity.BOTTOM else Gravity.TOP); p.x = ((x - left) * d).toInt(); p.y = (y * d).toInt()
        // The opacity has to be that of the window: Android ignores the opacity of what is drawn inside it.
        p.alpha = if (placing) 1f else popup.opacity.coerceAtMost(PhonePopups.maxOpacity(app)) / 100f
        p.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or (if (placing) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        look.value = Look(popup, wide, placing, left, right)
        val v = view; if (v != null) { windows.updateViewLayout(v, p); return }
        val o = Owner(); val f = Frame(); f.setViewTreeLifecycleOwner(o); f.setViewTreeSavedStateRegistryOwner(o)
        f.addView(ComposeView(context).apply { setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow); setContent { LrTheme(core, host, background = false) { Drawn() } } })
        windows.addView(f, p); o.start(); view = f; params = p; owner = o
    }

    private var donationView: FrameLayout? = null; private var donationParams: WindowManager.LayoutParams? = null; private var donationOwner: Owner? = null; private class DonationState(val alerts: AlertConfig, val wide: Boolean); private val donationLook = mutableStateOf(DonationState(AlertConfig(), false))
    /** A donation: a picture and words without a background. The window takes no touches, because sideways it stands above the game. */
    private fun donation(on: Boolean, a: AlertConfig) {
        val saved = core.settings.value.overlays.donation
        val move = preview?.takeIf { it.layer == Layer.DONATION && it.wide == area().wide }
        val custom = if (move == null) saved else (saved ?: LayerConfig(size = a.popup.size)).edit(move)
        if (!on || !Settings.canDrawOverlays(app) || custom?.shown == false) return removeDonation()
        val d = density; val area = area(); val wide = area.wide; val size = custom?.size ?: a.popup.size
        val p = donationParams ?: WindowManager.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply { title = "LiveRelay donation"; gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        core.popupsBesideDonation = DonationGeometry.beside(a, wide, area.w / d, area.h / d)
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; p.x = 0
        p.width = (DonationGeometry.width(area.w / d, wide, size) * d).toInt(); p.y = (DonationGeometry.top(a.donations, wide, area.h / d, size) * d).toInt(); p.alpha = PhonePopups.maxOpacity(app) / 100f
        if (custom != null) {
            p.gravity = Gravity.TOP or Gravity.LEFT
            p.x = ((area.w - p.width).coerceAtLeast(0) * custom.at(wide).x).toInt()
            p.y = ((area.h - DonationGeometry.height(size) * d).coerceAtLeast(0f) * custom.at(wide).y).toInt()
            p.alpha = minOf(custom.opacity, PhonePopups.maxOpacity(app)) / 100f
        }
        donationLook.value = DonationState(a.copy(popup = a.popup.copy(size = size)), wide); val v = donationView; if (v != null) { windows.updateViewLayout(v, p); return }
        val o = Owner(); val f = FrameLayout(context); f.setViewTreeLifecycleOwner(o); f.setViewTreeSavedStateRegistryOwner(o)
        f.addView(ComposeView(context).apply { setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow); setContent { LrTheme(core, host, background = false) { DrawnDonation() } } })
        windows.addView(f, p); o.start(); donationView = f; donationParams = p; donationOwner = o
    }
    @Composable private fun DrawnDonation() { val c = core.donation.collectAsState().value ?: return; val l = donationLook.value; DonationOverlay(c, l.alerts.donations, l.alerts.donation.volume, l.alerts.popup.size, l.wide, core::videoEnded, Modifier.fillMaxWidth()) }
    private fun removeDonation() { donationView?.let { v -> runCatching { windows.removeViewImmediate(v) } }; donationOwner?.stop(); donationView = null; donationParams = null; donationOwner = null }

    private class Pane(val view: FrameLayout, val params: WindowManager.LayoutParams, val owner: Owner)
    private var chatBar: Pane? = null; private var chatLines: Pane? = null; private val chatLook = mutableStateOf(ChatConfig() to false)
    /**
     * The comments are two windows. The lines let every touch through to the game, and must therefore be a little
     * see-through themselves; only the small bar above them can be touched, to fold them and to move them. A highlighted
     * comment stands among the lines, also when there are no other comments on the screen ([on] is false).
     */
    private fun pane(name: String, touch: Boolean, view: FrameLayout, draw: @Composable () -> Unit): Pane { val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE), PixelFormat.TRANSLUCENT).apply { title = name; gravity = Gravity.START or Gravity.TOP; alpha = if (touch) 0.94f else PhonePopups.maxOpacity(app) / 100f }
        val o = Owner(); view.setViewTreeLifecycleOwner(o); view.setViewTreeSavedStateRegistryOwner(o); view.addView(ComposeView(context).apply { setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow); setContent { LrTheme(core, host, background = false) { draw() } } }); return Pane(view, p, o) }

    private val floating = mutableMapOf<Layer, Pane>()
    private val banners = listOf(Layer.NOTICE, Layer.NOTICE2)
    private var preview: OverlayEdit? = null
    private var reserved by mutableIntStateOf(0)
    private var cardScale by mutableFloatStateOf(1f)

    private fun banner(layer: Layer) = if (layer == Layer.NOTICE2) core.secondAnnouncement else core.announcement
    private fun measured(layer: Layer) = if (layer == Layer.NOTICE2) core.secondSize else core.noticeSize
    private fun config(layer: Layer): LayerConfig {
        val settings = core.settings.value
        val opts = settings.overlays
        if (layer == Layer.HIGHLIGHT) return opts.card(settings.chat)
        val notice = banner(layer).value
        return LayerConfig(notice.upright, notice.sideways, notice.size,
            if (layer == Layer.NOTICE2) opts.secondOpacity else opts.noticeOpacity, notice.stay)
    }

    private fun display(layer: Layer, on: Boolean) {
        if (!on || !Settings.canDrawOverlays(app)) {
            floating.remove(layer)?.let(::drop)
            if (layer == Layer.HIGHLIGHT) reserved = 0 else measured(layer).value = 0 to 0
            return
        }
        val p = floating[layer] ?: pane("LiveRelay " + layer.label, true, FloatingGrip(layer)) {
            if (layer == Layer.HIGHLIGHT) {
                val s by core.settings.collectAsState()
                ChatLines(null, s.chat, chatLook.value.second, card = core.comments.card.collectAsState().value, scale = cardScale)
            } else AnnouncementBubble(banner(layer).collectAsState().value)
        }.also { next ->
            next.params.gravity = Gravity.LEFT or Gravity.TOP
            floating[layer] = next
            next.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (floating[layer] === next) position(layer, next)
            }
            windows.addView(next.view, next.params)
            next.owner.start()
        }
        position(layer, p)
    }

    private inner class FloatingGrip(val layer: Layer) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        var drag: AnnouncementDrag? = null
        override fun onInterceptTouchEvent(e: MotionEvent) = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = floating[layer]?.takeIf { it.view === this } ?: return false
            val bounds = area()
            if (config(layer).locked || !core.isScreen()) { drag = null; return true }
            val dx = (bounds.w - width).coerceAtLeast(0)
            val dy = (bounds.h - height).coerceAtLeast(0)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val at = PopupPlace(p.params.x.toFloat() / dx.coerceAtLeast(1), p.params.y.toFloat() / dy.coerceAtLeast(1))
                    drag = AnnouncementDrag(bounds.wide, at, e.rawX, e.rawY, slop)
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> drag = null
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val gesture = drag ?: return true
                    if (gesture.wide != bounds.wide) drag = null else {
                        gesture.move(e.rawX, e.rawY, dx, dy)
                        val end = e.actionMasked == MotionEvent.ACTION_UP
                        if (end) drag = null
                        gesture.preview?.let {
                            val edit = OverlayEdit(layer, bounds.wide, position = it)
                            if (end) runCatching { core.editOverlay(edit) } else core.moving(edit)
                        }
                    }
                }
                else -> return true
            }
            position(layer, p, bounds)
            return true
        }
    }

    private fun position(layer: Layer, p: Pane, area: Area = area()) {
        if (!p.view.isAttachedToWindow) return
        val grip = p.view as FloatingGrip
        val style = config(layer)
        if (style.locked || grip.drag?.wide != area.wide) grip.drag = null
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val flags = if (style.locked) p.params.flags or flag else p.params.flags and flag.inv()
        val opacity = minOf(style.opacity, PhonePopups.maxOpacity(app)) / 100f
        val changed = flags != p.params.flags || p.params.alpha != opacity
        p.params.flags = flags
        p.params.alpha = opacity
        val moving = grip.drag?.preview ?: preview?.takeIf { it.layer == layer && it.wide == area.wide && !style.locked }?.position
        val at = moving ?: style.at(area.wide)
        val dx = (area.w - p.view.width).coerceAtLeast(0)
        val dy = (area.h - p.view.height).coerceAtLeast(0)
        var x = (dx * at.x).toInt()
        var y = (dy * at.y).toInt()
        if (layer == Layer.HIGHLIGHT) {
            val s = core.settings.value
            cardScale = minOf(ChatGeometry.scale(s.chat.copy(size = style.size), area.wide), area.w / density / ChatGeometry.WIDTH)
            val follow = !s.overlays.detached(area.wide) && moving == null
            if (follow) {
                x = anchorX.coerceIn(0, dx)
                y = (anchorY + ((ChatGeometry.EDGE + ChatGeometry.BAR + 6) * chatScale * density).toInt()).coerceIn(0, dy)
            }
            reserved = if (follow) p.view.height else 0
        } else measured(layer).value = (p.view.width / density).toInt() to (p.view.height / density).toInt()
        if (changed || p.params.x != x || p.params.y != y) {
            p.params.x = x
            p.params.y = y
            runCatching { windows.updateViewLayout(p.view, p.params) }
        }
    }

    // Only the selected window moves. No layout persistence, heartbeat or timer while idle.
    private fun renderMotion(layer: Layer, a: Area) {
        val at = preview?.takeIf { it.layer == layer && it.wide == a.wide }?.position
        when (layer) {
            Layer.NOTICE, Layer.NOTICE2, Layer.HIGHLIGHT -> floating[layer]?.let { position(layer, it, a) }
            Layer.CHAT -> if (chatLines != null) {
                val pos = at ?: core.settings.value.chat.place(a.wide)
                val (x, y) = ChatGeometry.offset(pos, a.w / density, a.h / density, chatScale)
                putChat((x * density).toInt(), (y * density).toInt(), chatScale * density)
            }
            Layer.QUEUE -> queuePane?.let { positionQueue(it) }
            Layer.ALERTS -> if (view != null && !core.inFront.value) {
                val popup = core.settings.value.alerts.popup
                show(true, core.placing.value, if (at == null) popup else popup.with(a.wide, at), a)
            }
            Layer.DONATION -> if (donationView != null && !core.inFront.value) donation(true, core.settings.value.alerts)
        }
    }

    private suspend fun animateMotion(edit: OverlayEdit?) {
        val active = preview
        if (edit == null && active == null) return
        val a = area()
        if (active != null && (active.layer != edit?.layer || edit.wide != a.wide || active.wide != a.wide)) {
            preview = null
            renderMotion(active.layer, a)
        }
        val to = edit?.position ?: return
        if (edit.wide != a.wide || !core.isScreen()) return
        val style = core.phoneLayout()?.expanded()?.layers?.get(edit.layer) ?: return
        if (style.locked) return
        val from = preview?.position ?: style.at(a.wide)
        for (step in 1..5) {
            val t = step / 5f
            preview = edit.copy(position = PopupPlace(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t))
            renderMotion(edit.layer, a)
            if (step < 5) delay(16)
        }
    }

    private var queuePane: Pane? = null
    private val queueStyle = mutableStateOf(LayerConfig())

    private fun drawQueue(show: Boolean, style: LayerConfig) {
        if (!show || !Settings.canDrawOverlays(app)) {
            queuePane?.let(::drop)
            queuePane = null
            return
        }
        queueStyle.value = style
        val p = queuePane ?: pane("LiveRelay player queue", false, FrameLayout(context)) {
            LiveQueueCard(core.queuePlayers.collectAsState().value, queueStyle.value.size)
        }.also { next ->
            queuePane = next
            next.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (queuePane === next) positionQueue(next)
            }
        }
        p.params.alpha = minOf(style.opacity, PhonePopups.maxOpacity(app)) / 100f
        if (p.view.isAttachedToWindow) positionQueue(p)
        else { windows.addView(p.view, p.params); p.owner.start() }
    }

    private fun positionQueue(p: Pane) {
        val a = area()
        val at = preview?.takeIf { it.layer == Layer.QUEUE && it.wide == a.wide }?.position ?: queueStyle.value.at(a.wide)
        p.params.x = ((a.w - p.view.width).coerceAtLeast(0) * at.x).toInt()
        p.params.y = ((a.h - p.view.height).coerceAtLeast(0) * at.y).toInt()
        if (p.view.isAttachedToWindow) runCatching { windows.updateViewLayout(p.view, p.params) }
    }

    private var interactive = false
    private var full by mutableStateOf(false)
    private var depth by mutableFloatStateOf(0f)
    private var chatScale by mutableFloatStateOf(1f)
    private var anchorX = 0
    private var anchorY = 0

    private fun switchPanel() {
        full = !full
        if (full) interactive = false
        putChat(anchorX, anchorY, chatScale * density)
    }

    private fun chat(on: Boolean, one: Boolean, c: ChatConfig) {
        if (!on && !one || !Settings.canDrawOverlays(app)) return removeChat()
        val a = area()
        val d = density
        chatLook.value = c to a.wide
        chatScale = minOf(ChatGeometry.scale(c, a.wide), a.w / d / ChatGeometry.WIDTH)
        val (x, y) = ChatGeometry.offset(c.place(a.wide), a.w / d, a.h / d, chatScale)
        val new = ArrayList<Pane>()
        if (!on) { chatBar?.let(::drop); chatBar = null; full = false }
        if (chatLines == null) chatLines = pane("LiveRelay comments", false, FrameLayout(context)) {
            // Retain a non-zero surface without collecting or animating hidden cards.
            if (full) Spacer(Modifier.size(1.dp))
            else ChatLines(core.compactChat.collectAsState(initial = null).value, chatLook.value.first, chatLook.value.second,
                scale = chatScale, reservedPx = reserved,
                onOpen = { if (!full && chatBar != null) switchPanel() },
                onInteractive = { enabled ->
                    if (interactive != enabled) {
                        interactive = enabled
                        chatLines?.view?.post { putChat(anchorX, anchorY, chatScale * density) }
                    }
                })
        }.also { new += it }
        if (on && chatBar == null) chatBar = pane("LiveRelay LIVE bar", true, Grip()) {
            core.chat.collectAsState().value?.let { v ->
                ChatBar(v, chatLook.value.first, chatLook.value.second, tap = {
                    if (full) switchPanel() else core.foldChat(!v.folded)
                }, panel = depth, toggle = ::switchPanel, scale = chatScale)
            }
        }.also { new += it }
        putChat((x * d).toInt(), (y * d).toInt(), chatScale * d)
        for (p in new) { windows.addView(p.view, p.params); p.owner.start() }
    }

    private fun putChat(x: Int, y: Int, unit: Float) {
        anchorX = x
        anchorY = y
        floating[Layer.HIGHLIGHT]?.let { position(Layer.HIGHLIGHT, it) }
        val lines = chatLines ?: return
        val opacity = core.settings.value.overlays.chatOpacity
        depth = if (full) ChatGeometry.depth(area().h.toFloat(), y.toFloat(), unit) else 0f
        chatBar?.params?.apply {
            this.x = x
            this.y = y + (minOf(0f, depth) * unit).toInt()
            alpha = .94f * opacity / 80f
        }
        // The bar and cards are separate WindowManager surfaces. Hide the entire old surface while reading.
        val mask = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lines.params.flags = if (full || !interactive || chatBar == null) lines.params.flags or mask
            else lines.params.flags and mask.inv()
        lines.params.alpha = if (full) 0f else minOf(opacity, PhonePopups.maxOpacity(app)) / 100f
        lines.params.x = x
        lines.params.y = y + ((ChatGeometry.EDGE + ChatGeometry.BAR + 6) * unit).toInt()
        for (p in listOfNotNull(lines, chatBar)) if (p.view.isAttachedToWindow) windows.updateViewLayout(p.view, p.params)
    }

    private fun drop(p: Pane) { runCatching { windows.removeViewImmediate(p.view) }; p.owner.stop() }
    private fun removeChat() {
        interactive = false
        full = false
        depth = 0f
        chatBar?.let(::drop); chatBar = null
        chatLines?.let(::drop); chatLines = null
    }

    /** Only intercept drags that begin on the header. The list owns the rest of the panel. */
    private inner class Grip : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var fromX = 0
        private var fromY = 0
        private var onHeader = false
        private var dragging = false
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = e.rawX; downY = e.rawY
                fromX = anchorX; fromY = anchorY
                val top = -minOf(depth, 0f)
                onHeader = e.y / (chatScale * density) in top..(top + ChatGeometry.BAR + 2 * ChatGeometry.EDGE)
                dragging = false
            }
            if (onHeader && e.actionMasked == MotionEvent.ACTION_MOVE &&
                (abs(e.rawX - downX) >= slop || abs(e.rawY - downY) >= slop)) dragging = true
            return dragging
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!dragging) return true
            val a = area()
            val d = density
            val unit = chatScale * d
            if (core.settings.value.overlays.chatLocked || e.pointerCount > 1 ||
                e.actionMasked == MotionEvent.ACTION_CANCEL || a.wide != chatLook.value.second) {
                dragging = false
                val at = ChatGeometry.offset(core.settings.value.chat.place(a.wide), a.w / d, a.h / d, chatScale)
                putChat((at.first * d).toInt(), (at.second * d).toInt(), unit)
                return true
            }
            val x = (fromX + e.rawX - downX).toInt().coerceIn(0, (a.w - ChatGeometry.WIDTH * unit).toInt().coerceAtLeast(0))
            val y = (fromY + e.rawY - downY).toInt().coerceIn(0, (a.h - ChatGeometry.HEIGHT * unit).toInt().coerceAtLeast(0))
            putChat(x, y, unit)
            if (e.actionMasked == MotionEvent.ACTION_MOVE)
                core.moving(OverlayEdit(Layer.CHAT, a.wide, position = ChatGeometry.placeAt(x / d, y / d, a.w / d, a.h / d, chatScale)))
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                dragging = false
                val at = ChatGeometry.placeAt(x / d, y / d, a.w / d, a.h / d, chatScale)
                core.saveChat { it.with(a.wide, at) }
            }
            return true
        }
    }

    /** Not called Content: inside a ComposeView that name means the view's own content, which would then draw itself without end. */
    @Composable private fun Drawn() { val l = look.value; val cards by core.popups.collectAsState()
        if (l.placing) PlacingCard(l.popup.size, l.wide, { core.placing.value = false }, Modifier.fillMaxWidth()) else PopupStack(cards, l.popup.size, l.wide, PopupGeometry.fromBottom(l.popup.place(l.wide)), Modifier.fillMaxWidth().padding(start = (l.left / l.popup.size.scale).dp, end = (l.right / l.popup.size.scale).dp), true) }

    private fun remove() { leaving = null; view?.let { v -> runCatching { windows.removeViewImmediate(v) } }; owner?.stop(); view = null; params = null; owner = null }

    /** Moves the window with the finger while a place is chosen; a tap still reaches the Done button. */
    private inner class Frame : FrameLayout(context) {
        private var downX = 0f; private var downY = 0f; private var fromX = 0; private var fromY = 0; private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private fun down(e: MotionEvent) { val p = params ?: return; downX = e.rawX; downY = e.rawY; val a = area(); fromX = p.x; fromY = if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) a.h - p.y - height else p.y }
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean { if (!look.value.placing) return false; if (e.actionMasked == MotionEvent.ACTION_DOWN) down(e); return e.actionMasked == MotionEvent.ACTION_MOVE && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) }
        @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = params ?: return false; if (!look.value.placing) return false; val a = area()
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> { p.gravity = Gravity.START or Gravity.TOP; p.x = (fromX + e.rawX - downX).toInt().coerceIn(0, (a.w - width).coerceAtLeast(0)); p.y = (fromY + e.rawY - downY).toInt().coerceIn(0, (a.h - height).coerceAtLeast(0)); windows.updateViewLayout(this, p)
                    val d = density
                    core.moving(OverlayEdit(Layer.ALERTS, a.wide, position = PopupGeometry.placeAt(p.x / d, p.y / d, a.w / d, a.h / d, width / d, height / d)))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) { val d = density; val at = PopupGeometry.placeAt(p.x / d, p.y / d, a.w / d, a.h / d, width / d, height / d); core.saveAlerts { it.copy(popup = it.popup.with(a.wide, at)) } } }
            }
            return true
        }
    }

    /** Compose needs an owner with a life cycle; a window that belongs to no screen has to bring its own. */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this); private val saved = SavedStateRegistryController.create(this).apply { performRestore(Bundle()) }
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        fun start() { registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }
}
