package app.liverelay.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.max

/*
 * The look of LiveRelay since 1.17: ice behind everything, and cards of glass on it. The edge of a card bends what is
 * behind it, like a thick pane does. What is behind is always the ice, which is a formula, so nothing has to be
 * photographed or blurred: the graphics chip works out both in one go. Devices without such programs (before Android 13)
 * get the same glass painted, without the bend.
 */

/** Fills in the numbers of a program for the graphics chip and returns what to paint with. */
typealias Lens = (FloatArray) -> Shader
internal val LocalLens = staticCompositionLocalOf<Lens?> { null }

/** The ice: a pale ground and three large soft shapes. Places are parts of the window, sizes parts of its longer side. */
internal class Ice(val top: Long, val bottom: Long, val shapes: List<Shape>, /** What the middle of a card is mixed with. */ val body: Long, val middle: Float, val rim: Float, val light: Float, val shade: Long, val shadow: Long, val dim: Float) {
    class Shape(val x: Float, val y: Float, val r: Float, val color: Long, val much: Float)
    companion object {
        val DAY = Ice(0xFFF3F4F5, 0xFFDFE4EB, listOf(
            Shape(0.06f, 0.26f, 0.44f, 0xFFBDCDD1, 0.95f),
            Shape(0.42f, 0.02f, 0.40f, 0xFFFFF0D8, 0.78f),
            Shape(1.05f, 0.64f, 0.51f, 0xFFB4C4D7, 0.97f),
            Shape(0.18f, 1.05f, 0.45f, 0xFFC3CBD7, 0.90f)),
            0xFFFFFFFF, 0.29f, 0.06f, 1f, 0xFF616E7D, 0xFF233040, 0.17f)
        val NIGHT = Ice(0xFF202328, 0xFF090D14, listOf(
            Shape(0.07f, 0.32f, 0.40f, 0xFF31454A, 0.82f),
            Shape(0.46f, 0.10f, 0.36f, 0xFF463E37, 0.71f),
            Shape(1.0f, 0.74f, 0.54f, 0xFF29394F, 0.88f),
            Shape(0.18f, 1.05f, 0.47f, 0xFF272D38, 0.90f)),
            0xFF14181F, 0.30f, 0.07f, 0.62f, 0xFF020407, 0xFF000003, 0.39f)
        val now get() = if (C.dark) NIGHT else DAY
        const val PLAIN = 0f; const val MELT = 1f; const val CARD = 2f
    }
    /** In the language of Android's and Skia's graphics programs. v: size, place in the window, size of the window, corner, one dp, kind, tint and how much of it. */
    val program: String by lazy { fun c(l: Long) = "float3(${(l shr 16 and 255) / 255f}, ${(l shr 8 and 255) / 255f}, ${(l and 255) / 255f})"
        """
        uniform float v[14];
        float3 frost(float2 p, float blur) {
          float2 w = float2(v[4], v[5]); float m = max(w.x, w.y); float3 c = mix(${c(top)}, ${c(bottom)}, clamp(p.y / w.y, 0.0, 1.0));
          ${shapes.joinToString("\n          ") { "c = mix(c, ${c(it.color)}, ${it.much} * (1.0 - smoothstep(0.35, 1.0, length(p - w * float2(${it.x}, ${it.y})) / (m * ${it.r}))));" }}
          float2 uv = p / w;
          float x = uv.x;
          // Two continuous folds of the same wallpaper. Broaden the highlights
          // and soften the crossing into the frosted interior of each pane.
          float a = uv.y - 0.36 - 0.22 * sin(5.65 * x - 0.45) + 0.17 * (x - 0.45);
          float b = uv.y - 0.77 + 0.23 * sin(4.72 * x - 2.75) + 0.16 * (x - 0.5);
          float spread = 0.048 * blur;
          float first = (1.0 - smoothstep(0.0, 0.26, abs(a + 0.04))) * (0.077 - 0.131 * smoothstep(-0.003-spread, 0.022+spread, a));
          float second = (1.0 - smoothstep(0.0, 0.22, abs(b))) * (0.094 - 0.155 * smoothstep(-0.012-spread, 0.009+spread, b));
          float line = (1.0 - smoothstep(0.0, 0.004+spread, abs(a))) + (1.0 - smoothstep(0.0, 0.005+spread, abs(b)));
          float response = ${if (this === NIGHT) 0.52f else 1.0f};
          float3 base = c + response * (first + second + (0.115 - 0.103*blur) * line);
          return clamp(base, ${if (this === NIGHT) 0.018f else 0.697f}, ${if (this === NIGHT) 0.31f else 1.0f});
        }
        float3 ice(float2 p) {
          return frost(p, 0.0);
        }
        float box(float2 q, float2 h, float r) { float2 d = abs(q) - h + r; return length(max(d, float2(0.0))) + min(max(d.x, d.y), 0.0) - r; }
        float grain(float2 p) { return (fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 170.0; }
        half4 main(float2 p) {
          float2 at = float2(v[2], v[3]); float dp = v[7]; float kind = v[8];
          if (kind < 0.5) return half4(half3(ice(p + at) + grain(p)), 1.0);
          if (kind < 1.5) { float a = clamp(v[13] > 0.0 ? 1.0 - p.y / v[1] : p.y / v[1], 0.0, 1.0); a = a * a * (3.0 - 2.0 * a); return half4(half3(ice(p + at) * a), a); }
          float2 h = float2(v[0], v[1]) * 0.5; float2 q = p - h; float r = min(v[6], min(h.x, h.y)); float d = box(q, h, r); float cover = clamp(0.5 - d, 0.0, 1.0);
          float s = box(q - float2(0.0, 7.0 * dp), h - 3.0 * dp, r); float fall = 1.0 - smoothstep(-6.0 * dp, 22.0 * dp, s); float under = $dim * fall * fall; float3 dark = ${c(shadow)};
          if (cover <= 0.0) return half4(half3(dark * under), under);
          float2 n = normalize(float2(box(q + float2(0.5, 0.0), h, r) - box(q - float2(0.5, 0.0), h, r), box(q + float2(0.0, 0.5), h, r) - box(q - float2(0.0, 0.5), h, r)) + 0.0001);
          float e = max(-d, 0.0) / dp;
          float bend = 1.0 - smoothstep(0.0, 11.0, e);
          float2 world = p + at;
          float2 lens = world - n * (bend * bend * 54.0 + bend * 12.0) * dp;
          float3 back = frost(lens, 1.0 - bend);
          float3 body = mix(${c(body)}, float3(v[9], v[10], v[11]), v[12]);
          float3 c = mix(back, body, mix($middle, $rim, bend));
          float side = dot(n, float2(-0.52, -0.854));
          float glint = 0.24 + 0.76 * side * side;
          float ring = 1.0 - smoothstep(0.48, 1.63, e);
          float wall = smoothstep(0.66, 2.1, e) * (1.0 - smoothstep(2.1, 5.5, e));
          float light = $light * (ring * (0.52 + glint * 0.48) + 0.32 * bend * max(side, 0.0));
          c = mix(c, ${c(shade)}, wall * (0.068 + 0.136 * max(-side, 0.0)));
          c = mix(c, float3(1.0), clamp(light, 0.0, 1.0));
          c += grain(p);
          // Keep a clear centre with a more reflective and refractive perimeter.
          float alpha = mix(0.77, 1.0, bend);
          return half4(half3(mix(dark * under, c * alpha, cover)), mix(under, alpha, cover));
        }
        """.trimIndent() }
}

/** The ice over the whole window. */
internal fun Modifier.ice(lens: Lens?) = drawBehind { drawIce(lens, Offset.Zero, size, size) }
private fun DrawScope.drawIce(lens: Lens?, at: Offset, size: Size, window: Size) { val ice = Ice.now
    if (lens != null) return drawRect(ShaderBrush(lens(floatArrayOf(size.width, size.height, at.x, at.y, window.width, window.height, 0f, density, Ice.PLAIN, 0f, 0f, 0f, 0f, 0f))), size = size)
    drawRect(Brush.verticalGradient(listOf(Color(ice.top), Color(ice.bottom)), -at.y, window.height - at.y), size = size); val m = max(window.width, window.height)
    for (s in ice.shapes) { val c = Color(s.color).copy(alpha = s.much); drawRect(Brush.radialGradient(0f to c, 0.35f to c, 0.67f to c.copy(alpha = s.much / 2), 1f to c.copy(alpha = 0f), center = Offset(window.width * s.x, window.height * s.y) - at, radius = m * s.r), size = size) } }

/** A page ends softly under the bars above and below it, instead of being cut off. */
fun Modifier.melt(top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier = this then MeltElement(top, bottom)
private data class MeltElement(val top: Dp, val bottom: Dp) : ModifierNodeElement<MeltNode>() { override fun create() = MeltNode(top, bottom); override fun update(node: MeltNode) { node.top = top; node.bottom = bottom; node.invalidateDraw() } }
private class MeltNode(var top: Dp, var bottom: Dp) : Placed(), DrawModifierNode {
    override fun ContentDrawScope.draw() { val lens = currentValueOf(LocalLens); if (lens == null) return faded(); drawContent(); if (window.minDimension <= 0f) return
        fun strip(high: Float, y: Float, up: Boolean) { if (high <= 0f) return; translate(0f, y) { val s = Size(size.width, high)
            drawRect(ShaderBrush(lens(floatArrayOf(s.width, s.height, at.x, at.y + y, window.width, window.height, 0f, density, Ice.MELT, 0f, 0f, 0f, 0f, if (up) 1f else -1f))), size = s) } }
        strip(top.toPx(), 0f, true); strip(bottom.toPx(), size.height - bottom.toPx(), false) }
    /** Without the formula at hand: the two edges are drawn apart, each in a small layer that fades out. */
    private fun ContentDrawScope.faded() { val a = top.toPx(); val b = size.height - bottom.toPx(); val out = 40.dp.toPx()
        clipRect(-out, a, size.width + out, b) { this@faded.drawContent() }
        for ((y, end) in listOf(0f to a, b to size.height)) { if (end <= y) continue; val r = Rect(-out, y, size.width + out, end); val canvas = drawContext.canvas; canvas.saveLayer(r, Paint())
            clipRect(r.left, r.top, r.right, r.bottom) { this@faded.drawContent() }
            drawRect(Brush.verticalGradient(if (y == 0f) listOf(Color.Transparent, Color.Black) else listOf(Color.Black, Color.Transparent), y, end), r.topLeft, r.size, blendMode = BlendMode.DstIn); canvas.restore() } }
}

/** A card of glass. [tint] colours it, for a card that says something special. What stands on it is cut off at its corners. */
fun Modifier.glass(radius: Dp, tint: Color = Color.Transparent): Modifier = graphicsLayer {}.then(GlassElement(radius, tint)).graphicsLayer {}.clip(RoundedCornerShape(radius))
private data class GlassElement(val radius: Dp, val tint: Color) : ModifierNodeElement<GlassNode>() { override fun create() = GlassNode(radius, tint); override fun update(node: GlassNode) { node.radius = radius; node.tint = tint; node.invalidateDraw() } }

/** Knows where it stands in its window. The layers around a card keep a page that scrolls from being drawn anew: only the glass is. */
private abstract class Placed : Modifier.Node(), GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    var at = Offset.Zero; var window = Size.Zero
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { if (!coordinates.isAttached) return; val root = coordinates.findRootCoordinates(); val now = root.localPositionOf(coordinates, Offset.Zero); val size = root.size.toSize()
        if (now != at || size != window) { at = now; window = size; (this as DrawModifierNode).invalidateDraw() } }
}
private class GlassNode(var radius: Dp, var tint: Color) : Placed(), DrawModifierNode {
    override fun ContentDrawScope.draw() { val lens = currentValueOf(LocalLens); val r = radius.toPx(); val ice = Ice.now
        if (lens != null && window.minDimension > 0f) { val out = 30.dp.toPx(); val b = ShaderBrush(lens(floatArrayOf(size.width, size.height, at.x, at.y, window.width, window.height, r, density, Ice.CARD, tint.red, tint.green, tint.blue, tint.alpha, 0f)))
            drawRect(b, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out)) }
        else { val body = tint.compositeOver(Color(ice.body)); val low = tint.alpha; val shade = Color(ice.shadow)
            for (i in 1..4) { val w = i * 3.dp.toPx(); drawRoundRect(shade.copy(alpha = ice.dim * 0.13f), Offset(-w / 2, -w / 2 + 3.dp.toPx()), Size(size.width + w, size.height + w), CornerRadius(r + w / 2), Stroke(w)) }
            drawRoundRect(Brush.verticalGradient(listOf(body.copy(alpha = ice.middle + 0.08f + 0.1f * low), body.copy(alpha = ice.middle - 0.04f + 0.1f * low))), cornerRadius = CornerRadius(r)); rim(r, ice.light) }
        drawContent() }
}

/** The fine light on the edge of glass: brightest at the top left, and once more across from it. */
internal fun DrawScope.rim(r: Float, light: Float, width: Float = 1.2.dp.toPx(), color: Color = Color.White) = drawRoundRect(Brush.linearGradient(0f to color.copy(alpha = light), 0.42f to color.copy(alpha = light * 0.34f), 0.62f to color.copy(alpha = light * 0.3f), 1f to color.copy(alpha = light * 0.8f), start = Offset.Zero, end = Offset(size.width, size.height)),
    Offset(width / 2, width / 2), Size(size.width - width, size.height - width), CornerRadius((r - width / 2).coerceAtLeast(0f)), style = Stroke(width))

/** A drop of glass: buttons, and whatever else is pressed. [color] fills it; the light on it comes from above. */
fun Modifier.drop(radius: Dp, color: Color, solid: Boolean, shadow: Boolean = true) = drawBehind { val r = radius.toPx().coerceAtMost(size.minDimension / 2); val dark = C.dark; val round = CornerRadius(r)
    if (shadow) for (i in 1..3) { val w = i * 2.dp.toPx(); drawRoundRect((if (solid) color else Color(Ice.now.shadow)).copy(alpha = if (solid) 0.10f else 0.023f), Offset(-w / 2, -w / 2 + 2.dp.toPx()), Size(size.width + w, size.height + w), CornerRadius(r + w / 2)) }
    drawRoundRect(if (solid) Brush.verticalGradient(listOf(lerp(color, Color.White, 0.09f), color, lerp(color, Color.Black, 0.06f))) else SolidColor(color), cornerRadius = round)
    // The light that gathers at the upper edge and, weaker, at the lower one.
    val top = if (solid) 0.26f else if (dark) 0.10f else 0.55f; val low = if (solid) 0.10f else if (dark) 0.04f else 0.30f
    drawRoundRect(Brush.verticalGradient(0f to Color.White.copy(alpha = top), 0.22f to Color.White.copy(alpha = top * 0.12f), 0.5f to Color.Transparent, 0.82f to Color.Transparent, 1f to Color.White.copy(alpha = low)), cornerRadius = round)
    rim(r, if (solid) 0.62f else if (dark) 0.34f else 1f, 1.dp.toPx()) }


/** Specular light follows the cursor on controls without a permanent frame loop. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.glassSelection(radius: Dp): Modifier = composed {
    val pointer = remember { mutableStateOf<Offset?>(null) }
    val pressed = remember { mutableStateOf(false) }
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                when (event.type) {
                    PointerEventType.Move -> pointer.value = event.changes.firstOrNull()?.position
                    PointerEventType.Press -> pressed.value = true
                    PointerEventType.Release -> { pressed.value = false; pointer.value = null }
                    PointerEventType.Exit -> { pressed.value = false; pointer.value = null }
                }
            }
        }
    }.drawBehind {
            val r = radius.toPx().coerceAtMost(size.minDimension / 2)
            val corner = CornerRadius(r)
            val dark = C.dark
            val shade = if (dark) Color.Black else Color(0xFF283849)
            val unit = 1.dp.toPx()
            val high = Color.White
            val depth = if (pressed.value) 0.42f else 1f
            // Only the outline casts a soft shadow. The centre passes the
            // underlying surface through without a fixed colour wash.
            for (i in 1..4) {
                val spread = i * unit * 1.4f
                drawRoundRect(shade.copy(alpha = depth * if (dark) 0.084f else 0.042f),
                    Offset(0f, depth * unit * 1.7f), size, corner,
                    style = Stroke(spread))
            }
            val body = if (dark) high.copy(0.118f) else shade.copy(0.096f)
            drawRoundRect(body, cornerRadius = corner)
            val sheen = if (dark) 0.58f else 1f
            drawRoundRect(Brush.verticalGradient(
                0f to high.copy(0.59f * sheen),
                0.11f to high.copy(0.17f * sheen),
                0.34f to high.copy(0.035f * sheen),
                0.78f to high.copy(0.012f),
                0.92f to shade.copy(0.063f),
                1f to high.copy(0.52f * sheen)), cornerRadius = corner)
            pointer.value?.let { pos ->
                drawRoundRect(Brush.radialGradient(listOf(high.copy(0.30f * sheen), Color.Transparent), pos, size.height * 1.38f), cornerRadius = corner)
            }
            if (pressed.value) drawRoundRect(shade.copy(alpha = 0.095f), cornerRadius = corner)
            rim(r, if (dark) 0.71f else 1f, 1.35.dp.toPx())
        }
}
