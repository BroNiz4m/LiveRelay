package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import app.liverelay.core.alerts.Announcement
import app.liverelay.core.alerts.Layer
import app.liverelay.core.alerts.OverlayEdit
import app.liverelay.core.alerts.PopupPlace
import kotlin.math.roundToInt

/** Same placement convention as the phone window. The full bubble must fit at either edge. */
internal class PreviewBounds(screen: IntSize, private val bubble: IntSize) {
    private val w = (screen.width - bubble.width).coerceAtLeast(0)
    private val h = (screen.height - bubble.height).coerceAtLeast(0)
    fun offset(at: PopupPlace) = IntOffset((w * at.x).roundToInt(), (h * at.y).roundToInt())
    fun centre(point: Offset) = move(PopupPlace(0f, 0f),
        point - Offset(bubble.width / 2f, bubble.height / 2f))
    fun move(at: PopupPlace, delta: Offset) = PopupPlace(
        if (w == 0) at.x else (at.x + delta.x / w).coerceIn(0f, 1f),
        if (h == 0) at.y else (at.y + delta.y / h).coerceIn(0f, 1f))
}

@Composable internal fun AnnouncementPreview(value: Announcement, wide: Boolean, modifier: Modifier = Modifier,
                                             layer: Layer = Layer.NOTICE, commit: (PopupPlace) -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val send by rememberUpdatedState(commit)
    val saved = value.place(wide)
    var drag by remember(wide) { mutableStateOf<PopupPlace?>(null) }
    val latest by rememberUpdatedState(saved)
    val sample = value.copy(text = value.text.ifBlank { "Your announcement" })
    val app = LocalApp.current
    val target by app.screen.collectAsState()
    val local by app.isStreaming.collectAsState()
    val remote = app.peers.screens.collectAsState().value.firstOrNull { it.target.id == target?.id }?.layout
    val size = if (local) app.phoneSize.collectAsState().value else remote?.let { it.width to it.height }
    val small = size?.let { minOf(it.first, it.second) }?.takeIf { it in 100..10000 } ?: 360
    val large = size?.let { maxOf(it.first, it.second) }?.takeIf { it in 100..10000 } ?: 780
    val screenWidth = (if (wide) large else small).toFloat()
    val aspect = screenWidth / if (wide) small else large
    val sky = Brush.linearGradient(listOf(Color(0xFF20314D), Color(0xFF548490), Color(0xFFC7A77C)))
    var screen by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.heightIn(max = if (wide) 300.dp else 426.dp).aspectRatio(aspect)
        .onSizeChanged { screen = it }.clip(shape).background(sky).border(1.dp, Color.White.copy(alpha = .46f), shape)
        .semantics { contentDescription = "Announcement position. Tap or drag to move." }) {
        if (screen.width <= 0 || screen.height <= 0) return@Box
        var measured by remember(wide) { mutableStateOf(IntSize.Zero) }
        val bounds = remember(screen, measured) { PreviewBounds(screen, measured) }
        val d = LocalDensity.current
        Box(if (value.stay) Modifier.fillMaxSize() else Modifier.fillMaxSize().pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(bounds) { detectTapGestures { send(bounds.centre(it)) } }
            .pointerInput(bounds) {
                try {
                    detectDragGestures(onDragEnd = { drag?.let(send); drag = null }, onDragCancel = { drag = null }) { change, delta ->
                        change.consume()
                        drag = bounds.move(drag ?: latest, delta)
                        app.moving(OverlayEdit(layer, wide, position = drag))
                    }
                } finally { drag = null }
            }) {
            // Scale the entire shared renderer, including padding, line height, rim and shadow.
            CompositionLocalProvider(LocalDensity provides Density(screen.width.coerceAtLeast(1) / screenWidth, d.fontScale)) {
                AnnouncementBubble(sample, Modifier.offset { bounds.offset(drag ?: saved) }.onSizeChanged { measured = it })
            }
        }
    }
}
