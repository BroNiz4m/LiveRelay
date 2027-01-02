package app.liverelay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal fun Modifier.hand(enabled: Boolean = true) =
    if (enabled) pointerHoverIcon(PointerIcon.Hand) else this

/** Shared feedback for controls that actually have an action. Retains platform press indication. */
internal fun Modifier.actionable(enabled: Boolean = true, onClickLabel: String? = null,
                               role: Role? = Role.Button, onClick: () -> Unit): Modifier = composed {
    if (!enabled || LocalHost.current.isPhone) {
        clickable(enabled, onClickLabel, role, onClick)
    } else {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        val focused by interactions.collectIsFocusedAsState()
        pointerHoverIcon(PointerIcon.Hand).drawWithContent {
            drawContent()
            if (hovered) drawRect(C.accent.copy(alpha = .08f))
            if (focused) drawRoundRect(C.link, cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(4.dp.toPx()))
        }.clickable(interactions, LocalIndication.current, enabled, onClickLabel, role, onClick)
    }
}

@Composable internal fun DetailsArrow(small: Boolean = false) {
    Icon(Icons.ChevronRight, null, Modifier.size(if (small) 15.dp else 19.dp), tint = C.link)
}

/** The edges of one continuous panel drawn per lazy item. No screen-sized layers or per-row blur. */
@Composable internal fun Modifier.listSurface(first: Boolean = true, last: Boolean = true, inset: Boolean = true): Modifier {
    val r = 20.dp
    val top = if (first) r else 0.dp
    val bottom = if (last) r else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    val ink = if (C.dark) Color(0xFF222A35) else Color.White
    val rim = Color.White.copy(alpha = if (C.dark) .26f else .89f)
    val separator = C.muted.copy(alpha = .14f)
    val shade = C.dark
    return fillMaxWidth().padding(horizontal = if (inset) edge else 0.dp).clip(shape).drawWithCache {
        val fill = Brush.horizontalGradient(listOf(ink.copy(alpha = if (shade) .8f else .62f),
            ink.copy(alpha = if (shade) .65f else .43f), ink.copy(alpha = if (shade) .76f else .54f)))
        val radius = r.toPx()
        val stroke = 1.dp.toPx()
        val start = if (first) stroke / 2 else -radius
        val end = if (last) size.height - stroke / 2 else size.height + radius
        onDrawBehind {
            drawRect(fill)
            drawRoundRect(rim, Offset(stroke / 2, start), Size(size.width - stroke, end - start),
                CornerRadius(radius), style = Stroke(stroke))
            if (!last) drawLine(separator, Offset(14.dp.toPx(), size.height),
                Offset(size.width - 14.dp.toPx(), size.height), stroke * 2)
        }
    }
}
