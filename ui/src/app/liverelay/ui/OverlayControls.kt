package app.liverelay.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.liverelay.core.alerts.*
import app.liverelay.core.highlight.CommentCard
import app.liverelay.core.players.Waiting
import app.liverelay.core.recovery.Control
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable fun LiveQueueCard(players: List<Waiting>, size: PopupSize) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * size.scale, 1f)) {
        Column(Modifier.width(174.dp).clear(16.dp, .74f).gleam(16.dp).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val small = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Player queue", Modifier.weight(1f), style = small, fontWeight = FontWeight.Bold)
                Text(players.size.toString(), style = small, color = Color(0xFFB6DEFF))
            }
            if (players.isEmpty()) Text("Nobody waiting", style = small)
            players.take(5).forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (i == 0) "Now" else "${i+1}", Modifier.width(34.dp), style = small, color = Color(0xFFB6DEFF))
                    Text(p.name, Modifier.weight(1f), style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.vip) Text(" VIP", style = small, color = Color(0xFFFFDA85))
                }
            }
            if (players.size > 5) Text("+${players.size - 5} waiting", style = small)
        }
    }
}

/** The canvas uses the phone's available dp, excluding system bars. Alert sizes are estimates. */
internal fun OverlayLayout.frame(layer: Layer, cfg: LayerConfig = layers.getValue(layer)): Rect {
    val w = width.toFloat()
    val h = height.toFloat()
    val at = cfg.at(wide)
    val k = cfg.size.scale
    val (bw, bh) = when (layer) {
        Layer.CHAT -> {
            val s = minOf(k * if (wide) .94f else 1.12f, w / ChatGeometry.WIDTH)
            ChatGeometry.WIDTH * s to ChatGeometry.HEIGHT * s
        }
        Layer.HIGHLIGHT -> {
            val s = minOf(k * if (wide) .94f else 1.12f, w / ChatGeometry.WIDTH)
            ChatGeometry.WIDTH * s to 78f * s
        }
        Layer.NOTICE2 -> (secondWidth.takeIf { it > 0 }?.toFloat() ?: 150f * k) to
            (secondHeight.takeIf { it > 0 }?.toFloat() ?: 44f * k)
        Layer.NOTICE -> noticeWidth.takeIf { it > 0 }?.toFloat().let { it ?: 150f * k } to
            (noticeHeight.takeIf { it > 0 }?.toFloat() ?: 44f * k)
        Layer.QUEUE -> 174f * k to (36 + 20 * (count.coerceIn(1, 6))) * k
        Layer.ALERTS -> PopupGeometry.width(w, wide, cfg.size) to PopupGeometry.card(wide, cfg.size)
        Layer.DONATION -> DonationGeometry.width(w, wide, cfg.size) to DonationGeometry.height(cfg.size)
    }
    val pad = if (layer == Layer.ALERTS) PopupGeometry.MARGIN else 0f
    val x = pad + at.x * (w - bw - pad*2).coerceAtLeast(0f)
    val y = pad + at.y * (h - bh - pad*2).coerceAtLeast(0f)
    return Rect(x, y, x + bw.coerceAtMost(w), y + bh.coerceAtMost(h))
}

internal fun OverlayLayout.conflicts(): List<String> {
    val visible = layers.filterValues { it.shown }.keys.toList()
    return visible.flatMapIndexed { i, a -> visible.drop(i+1).filter { b -> frame(a).overlaps(frame(b)) }
        .map { b -> a.label + " / " + b.label } }
}

@Composable fun OverlayControls() {
    val app = LocalApp.current
    val target by app.screen.collectAsState()
    val phone = app.peers.screens.collectAsState().value.firstOrNull { it.target.id == target?.id }
    val local by app.isStreaming.collectAsState()
    if (!local && app.peers.peers.collectAsState().value.isEmpty()) return
    val scope = rememberCoroutineScope()
    val layout = if (local) {
        app.phoneSize.collectAsState().value
        app.noticeSize.collectAsState().value
        app.secondSize.collectAsState().value
        app.secondAnnouncement.collectAsState().value
        app.queuePlayers.collectAsState().value
        app.queueVisible.collectAsState().value
        app.settings.collectAsState().value
        app.announcement.collectAsState().value
        app.chatOn.collectAsState().value
        app.production.monitor.state.collectAsState().value
        app.phoneLayout()?.expanded()
    } else phone?.layout?.expanded()
    Panel(Modifier.fillMaxWidth(), gap = 12.dp) {
        Text(if (local) "Overlay layout" else "Remote overlay preview", style = MaterialTheme.typography.titleMedium)
        if (layout == null || layout.width !in 100..10000 || layout.height !in 100..10000 ||
            !layout.layers.keys.containsAll(Layer.entries - setOf(Layer.NOTICE2, Layer.HIGHLIGHT))) {
            Muted(if (local) "Waiting for screen dimensions." else "Check the streaming phone in Pairing. Both devices need LiveRelay 1.23 or later.")
            return@Panel
        }
        key(phone?.target?.id) {
            var error by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            Muted((if (local) "This phone" else phone!!.target.name) + " · ${layout.width} × ${layout.height} dp · " + if (layout.wide) "Landscape" else "Portrait")
            if (!layout.permitted) Muted("Allow LiveRelay to display over other apps on the phone.")
            if (Layer.HIGHLIGHT !in layout.layers) Muted("Update the streaming phone for Highlight and Announcement 2.")
            OverlayEditor(layout, busy) { edit ->
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            error = if (local) runCatching { app.editOverlay(edit) }.isFailure
                                else runCatching { app.remote(Control(phone!!.target.id, "layout", edit = edit)) }.isFailure
                        } finally { busy = false }
                    }
                }
            }
            if (error) Muted("Change not confirmed. Check the phone connection and position lock.")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun OverlayEditor(layout: OverlayLayout, busy: Boolean, send: (OverlayEdit) -> Unit) {
    var layer by remember(layout.layers.keys) { mutableStateOf(Layer.CHAT) }
    val cfg = layout.layers.getValue(layer)
    val wide = layout.wide
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Layer.entries.filter { it in layout.layers }.forEach { item ->
            Btn(item.label, { layer = item }, primary = layer == item)
        }
    }
    val map: @Composable (Modifier) -> Unit = { m ->
        Column(m, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            OverlayCanvas(layout, layer, busy) { send(OverlayEdit(layer, wide, position = it)) }
            Muted(if (cfg.locked) "Position locked" else "Tap or drag to place ${layer.label.lowercase()}.")
            val collisions = layout.conflicts().filter { layer.label in it }
            if (collisions.isNotEmpty()) Text("Possible overlap · " + collisions.joinToString(" · "), color = C.warn, style = MaterialTheme.typography.bodySmall)
        }
    }
    val controls: @Composable (Modifier) -> Unit = { m ->
        Column(m, Arrangement.spacedBy(10.dp)) {
            Text(layer.label, style = MaterialTheme.typography.titleMedium)
            val canShow = layer != Layer.QUEUE || layout.recording
            Toggle(if (layer == Layer.QUEUE) "Keep on screen" else "Show on screen", when (layer) {
                Layer.QUEUE -> if (canShow) "!queue for 10 seconds · !showqueue to keep · !hidequeue to hide" else "Available during a LIVE"
                Layer.NOTICE, Layer.NOTICE2 -> "Needs a saved message"
                Layer.HIGHLIGHT -> "Appears when a moderator highlights a comment"
                Layer.ALERTS -> "Uses the phone’s pop-up and alert settings"
                else -> null
            }, cfg.shown, enabled = !busy && canShow) { send(OverlayEdit(layer, shown = it)) }
            Toggle("Lock position", null, cfg.locked, enabled = !busy) { send(OverlayEdit(layer, locked = it)) }
            if (Layer.HIGHLIGHT in layout.layers) Btn("Reset position",
                { send(OverlayEdit(layer, wide, reset = true)) }, enabled = !busy && !cfg.locked)
            Size(cfg.size) { if (!busy) send(OverlayEdit(layer, size = it)) }
            var amount by remember(layer, cfg.opacity) { mutableFloatStateOf(cfg.opacity.toFloat()) }
            Text("Opacity  ${amount.roundToInt()}%", style = MaterialTheme.typography.labelLarge)
            Slider(value = amount, onValueChange = { amount = it }, enabled = !busy, valueRange = 20f..80f,
                onValueChangeFinished = { send(OverlayEdit(layer, opacity = amount.roundToInt())) })
            Muted("Sample content at phone scale. Actual alert sizes vary. No gameplay is captured.")
        }
    }
    Grid(listOf(map, controls), 295.dp)
}

@Composable private fun SampleLayer(id: Layer, layout: OverlayLayout, target: LayerConfig) {
    val app = LocalApp.current
    when (id) {
        Layer.HIGHLIGHT -> {
            val config = ChatConfig(size = target.size)
            ChatLines(null, config, layout.wide, card = CommentCard(
                "example", "Viewer", null, "Highlighted comment"), still = true,
                scale = minOf(ChatGeometry.scale(config, layout.wide), layout.width / ChatGeometry.WIDTH))
        }
        Layer.NOTICE, Layer.NOTICE2 -> {
            val value by (if (id == Layer.NOTICE2) app.secondAnnouncement else app.announcement).collectAsState()
            AnnouncementBubble(value.copy(text = value.text.ifBlank { "Announcement" }, size = target.size))
        }
        Layer.QUEUE -> LiveQueueCard((1..layout.count.coerceIn(0, 999)).map { Waiting("$it", "Player $it", it == 1) }, target.size)
        Layer.CHAT -> {
            val view = remember { ChatView(listOf("Hello", "Nice game", "Next round?", "GG").mapIndexed { i, text ->
                ChatLine("$i", "Viewer ${i+1}", null, text, vip = i == 1)
            }, likes = 12000, viewers = 128) }
            val config = ChatConfig(size = target.size)
            val scale = minOf(ChatGeometry.scale(config, layout.wide), layout.width / ChatGeometry.WIDTH)
            Box(Modifier.fillMaxSize()) {
                ChatLines(view, config, layout.wide, Modifier.offset(y = (37 * scale).dp), still = true, scale = scale)
                ChatBar(view, config, layout.wide, scale = scale)
            }
        }
        Layer.ALERTS -> PopupStack(listOf(AlertCard("example", AlertKind.FOLLOW, "Viewer", null)),
            target.size, layout.wide, false, Modifier.fillMaxWidth(), still = 1f)
        Layer.DONATION -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Favorite, null, Modifier.size(48.dp), tint = Color(0xFFFF829C))
            Text("Sociabuzz", color = Color.White, fontWeight = FontWeight.Bold)
            Text("Sample donation", color = Color.White)
        }
    }
}

@Composable private fun OverlayCanvas(layout: OverlayLayout, layer: Layer, busy: Boolean, move: (PopupPlace) -> Unit) {
    val cfg = layout.layers.getValue(layer)
    val at = cfg.at(layout.wide)
    val r = layout.frame(layer)
    val app = LocalApp.current
    val signal by app.motion.collectAsState()
    val mirror = signal?.takeIf { it.action == "mirror" && it.target == app.screen.value?.id }?.edit
        ?.takeIf { it.wide == layout.wide && layout.layers[it.layer]?.locked == false }
    var held by remember(layer, layout.wide, at) { mutableStateOf<PopupPlace?>(null) }
    LaunchedEffect(held, busy) { if (!busy && held != null) { kotlinx.coroutines.delay(750); held = null } }
    val commit by rememberUpdatedState<(PopupPlace) -> Unit> { if (!busy) { held = it; move(it) } }
    var preview by remember(layout.width, layout.height, layer, cfg) { mutableStateOf<PopupPlace?>(null) }
    val shape = RoundedCornerShape(18.dp)
    val bg = Brush.linearGradient(listOf(Color(0xFF182534), Color(0xFF436271), Color(0xFF233040)))
    BoxWithConstraints(Modifier.heightIn(max = 410.dp).aspectRatio(layout.width.toFloat() / layout.height)
        .clip(shape).background(bg).border(1.dp, Color.White.copy(.5f), shape)
        .then(if (cfg.locked || busy) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(layer, at, r, layout.wide) {
                val scale = size.width.toFloat() / layout.width
                val bounds = PreviewBounds(size, IntSize((r.width * scale).roundToInt(), (r.height * scale).roundToInt()))
                detectTapGestures { commit(bounds.centre(it)) }
            }.pointerInput(layer, at, r, layout.wide) {
                val scale = size.width.toFloat() / layout.width
                val bounds = PreviewBounds(size, IntSize((r.width * scale).roundToInt(), (r.height * scale).roundToInt()))
                try {
                    detectDragGestures(onDragEnd = { preview?.let(commit); preview = null }, onDragCancel = { preview = null }) { ch, by ->
                        ch.consume()
                        preview = bounds.move(preview ?: held ?: at, by)
                        app.moving(OverlayEdit(layer, layout.wide, position = preview))
                    }
                } finally { preview = null }
            })) {
        val k = maxWidth.value / layout.width
        for (id in layout.layers.keys.filter { it == layer || layout.layers.getValue(it).shown }.sortedBy { it == layer }) key(id) {
            val target = layout.layers.getValue(id)
            val live = mirror?.takeIf { it.layer == id }?.position ?: target.at(layout.wide)
            val x by animateFloatAsState(live.x, tween(85))
            val y by animateFloatAsState(live.y, tween(85))
            val point = (preview ?: held).takeIf { layer == id } ?: PopupPlace(x, y)
            val box = layout.frame(id, target.edit(OverlayEdit(id, layout.wide, position = point)))
            val selected = id == layer
            val corner = RoundedCornerShape(8.dp)
            Box(Modifier.offset((box.left * k).dp, (box.top * k).dp).size((box.width * k).dp, (box.height * k).dp)
                .clip(corner).background((if (selected) Color(0xFF146A99) else Color(0xFF0E1828)).copy(if (selected) .4f else .2f))
                .border(if (selected) 2.dp else 1.dp, if (selected) Color(0xFF9BEAFF) else Color.White.copy(.55f), corner),
                contentAlignment = Alignment.Center) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density * k, 1f)) {
                    Box(Modifier.fillMaxSize().alpha((target.opacity / 80f).coerceIn(.2f, 1f)), contentAlignment = Alignment.Center) {
                        SampleLayer(id, layout, target)
                    }
                }
            }
        }
    }
}
