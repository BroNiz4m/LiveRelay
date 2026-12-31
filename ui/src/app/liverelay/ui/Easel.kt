package app.liverelay.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.liverelay.core.alerts.Place
import kotlin.math.*

/*
 * The short films of the pop-ups (Film*.kt) were first drawn on the canvas of a web page, where the owner of the LIVE
 * chose them. This draws with the same words, so that they look here as they did there. One unit is one point of a pop-up
 * 300 points wide; whoever shows a film enlarges the whole drawing.
 */

internal const val PIF = PI.toFloat(); internal const val TAU = 2 * PIF

/** A colour that changes from one place to another. Written like the one of a web page. */
internal class Fade(private val radial: Boolean, private val x0: Float, private val y0: Float, private val r0: Float, private val x1: Float, private val y1: Float, private val r1: Float) {
    private val stops = ArrayList<Float>(); private val colors = ArrayList<Color>()
    fun addColorStop(at: Float, color: String) { stops += if (radial) (r0 + at * (r1 - r0)) / r1 else at; colors += Easel.color(color) }
    val key get() = listOf(radial, x0, y0, x1, y1, r1, stops, colors)
    fun shader(dx: Float = 0f, dy: Float = 0f): Shader = if (radial) RadialGradientShader(Offset(x1 - dx, y1 - dy), r1, colors, stops) else LinearGradientShader(Offset(x0 - dx, y0 - dy), Offset(x1 - dx, y1 - dy), colors, stops)
    fun brush(dx: Float, dy: Float) = ShaderBrush(shader(dx, dy))
}

/** [faces]: the pictures of the people, by their TikTok number. Whoever has none is shown with the first letter. [style]: the letters of the app. */
internal class Easel(private val pen: TextMeasurer, private val style: TextStyle) {
    private val pictures = mutableStateOf<Pair<Map<String, ImageBitmap?>, ImageBitmap?>>(emptyMap<String, ImageBitmap?>() to null)
    /** The faces of the people and the picture of the gift. A picture that comes late from the internet is drawn as soon as it is there, also where nothing moves. */
    fun show(faces: Map<String, ImageBitmap?>, gift: ImageBitmap?) { pictures.value = faces to gift }
    var faces: Map<String, ImageBitmap?> = emptyMap(); private set
    var gift: ImageBitmap? = null; private set
    private class State(var alpha: Float = 1f, var fill: Any = "#000", var stroke: Any = "#000", var width: Float = 1f, var cap: String = "butt", var join: String = "miter", var blur: Float = 0f, var shade: String = "#000", var drop: Float = 0f, var on: Float = 0f, var off: Float = 0f, var shift: Float = 0f) {
        fun set(o: State) { alpha = o.alpha; fill = o.fill; stroke = o.stroke; width = o.width; cap = o.cap; join = o.join; blur = o.blur; shade = o.shade; drop = o.drop; on = o.on; off = o.off; shift = o.shift } }
    private val stack = ArrayList<State>(); private var depth = 0; private var s = State(); private lateinit var scope: DrawScope; private val canvas get() = scope.drawContext.canvas
    private val path = Path(); private val part = Path(); private val turn = Matrix(); private val paint = Paint().apply { isAntiAlias = true }; private val soft = Paint().apply { isAntiAlias = true; style = PaintingStyle.Stroke; strokeJoin = StrokeJoin.Round; strokeCap = StrokeCap.Round }
    /** How dark the glass is. */
    var smoke = 0.46f
    /** Without shadows and small extras, for a phone that is too slow for them. */
    var light = false

    /** Everything is drawn inside of this. The point 0,0 is that of the example, whose pop-up begins at 230. */
    fun draw(on: DrawScope, paint: Easel.() -> Unit) { pictures.value.let { faces = it.first; gift = it.second }; scope = on; depth = 0; s.set(FRESH); val c = canvas; c.save(); try { paint() } finally { while (depth > 0) restore(); c.restore() } }

    fun save() { if (stack.size == depth) stack.add(State()); stack[depth++].set(s); canvas.save() }
    fun restore() { if (depth == 0) return; s.set(stack[--depth]); canvas.restore() }
    fun translate(x: Float, y: Float) = canvas.translate(x, y); fun rotate(a: Float) = canvas.rotate(a / PIF * 180); fun scale(x: Float, y: Float) = canvas.scale(if (abs(x) < 0.001f) 0.001f else x, if (abs(y) < 0.001f) 0.001f else y)
    var globalAlpha: Float get() = s.alpha; set(v) { s.alpha = v.coerceIn(0f, 1f) }
    var fillStyle: Any get() = s.fill; set(v) { s.fill = v }
    var strokeStyle: Any get() = s.stroke; set(v) { s.stroke = v }
    var lineWidth: Float get() = s.width; set(v) { s.width = v }
    var lineCap: String get() = s.cap; set(v) { s.cap = v }
    var lineJoin: String get() = s.join; set(v) { s.join = v }
    var shadowBlur: Float get() = s.blur; set(v) { s.blur = v }
    var shadowColor: String get() = s.shade; set(v) { s.shade = v }
    var shadowOffsetY: Float get() = s.drop; set(v) { s.drop = v }
    var lineDashOffset: Float get() = s.shift; set(v) { s.shift = v }
    fun setLineDash(on: Float, off: Float) { s.on = on; s.off = off }

    fun beginPath() = path.rewind(); fun moveTo(x: Float, y: Float) = path.moveTo(x, y); fun closePath() = path.close()
    fun lineTo(x: Float, y: Float) = if (path.isEmpty) path.moveTo(x, y) else path.lineTo(x, y)
    fun quadraticCurveTo(a: Float, b: Float, x: Float, y: Float) = path.quadraticTo(a, b, x, y)
    fun bezierCurveTo(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = path.cubicTo(a, b, c, d, x, y)
    fun rect(x: Float, y: Float, w: Float, h: Float) = path.addRect(Rect(x, y, x + w, y + h))
    fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) { if (w > 0 && h > 0) path.addRoundRect(RoundRect(x, y, x + w, y + h, min(r, min(w, h) / 2), min(r, min(w, h) / 2))) }
    fun arc(x: Float, y: Float, r: Float, from: Float, to: Float) = ellipse(x, y, r, r, 0f, from, to)
    fun ellipse(x: Float, y: Float, rx: Float, ry: Float, turned: Float, from: Float, to: Float) { val box = Rect(-abs(rx), -abs(ry), abs(rx), abs(ry)); var by = to - from; if (by < 0) by += TAU
        if (by >= TAU - 0.001f) { if (turned == 0f) path.addOval(box.translate(x, y)) else { part.rewind(); part.addOval(box); turn.reset(); turn.translate(x, y); turn.rotateZ(turned / PIF * 180); part.transform(turn); path.addPath(part) } }
        else path.arcTo(box.translate(x, y), from / PIF * 180, by / PIF * 180, false) }
    fun clip() = canvas.clipPath(path)

    fun createLinearGradient(x0: Float, y0: Float, x1: Float, y1: Float) = Fade(false, x0, y0, 0f, x1, y1, 0f)
    fun createRadialGradient(x0: Float, y0: Float, r0: Float, x1: Float, y1: Float, r1: Float) = Fade(true, x0, y0, r0, x1, y1, r1)
    /** Many shapes of a film are the same in every picture, so their colours are made once. */
    private val shaders = object : LinkedHashMap<Any, Shader>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Any, Shader>?) = size > 160 }
    private fun ink(p: Paint, c: Any) { if (c is Fade) { p.color = Color.Black.copy(alpha = s.alpha); p.shader = shaders.getOrPut(c.key) { c.shader() } } else { val k = color(c as String); p.shader = null; p.color = k.copy(alpha = k.alpha * s.alpha) } }
    /** A soft shadow, made of three lines around the shape. */
    private fun shade(width: Float) { if (s.blur <= 0f || light) return; val c = color(s.shade); canvas.save(); canvas.translate(0f, s.drop); soft.color = c.copy(alpha = c.alpha * s.alpha * 0.26f); for (i in 1..3) { soft.strokeWidth = width + s.blur * 0.32f * i; canvas.drawPath(path, soft) }; canvas.restore() }
    fun fill() { shade(0f); paint.style = PaintingStyle.Fill; ink(paint, s.fill); canvas.drawPath(path, paint) }
    fun stroke() { shade(s.width); paint.style = PaintingStyle.Stroke; paint.strokeWidth = s.width; paint.strokeCap = if (s.cap == "round") StrokeCap.Round else StrokeCap.Butt; paint.strokeJoin = if (s.join == "round") StrokeJoin.Round else StrokeJoin.Miter
        paint.pathEffect = if (s.on > 0) PathEffect.dashPathEffect(floatArrayOf(s.on, s.off), s.shift) else null; ink(paint, s.stroke); canvas.drawPath(path, paint) }
    fun fillRect(x: Float, y: Float, w: Float, h: Float) { paint.style = PaintingStyle.Fill; ink(paint, s.fill); canvas.drawRect(x, y, x + w, y + h, paint) }

    // Letters: "800 15px", as on a web page.
    var font = "400 12px"; var textAlign = "left"; var letterSpacing = 0f; private val styles = HashMap<String, TextStyle>()
    class Width(val width: Float)
    private fun lay(t: String, most: Float = 0f): TextLayoutResult { val f = styles.getOrPut("$font $letterSpacing") { val (w, z) = font.split(' '); style.copy(fontSize = z.removeSuffix("px").toFloat().sp, fontWeight = FontWeight(w.toInt()), lineHeight = TextUnit.Unspecified, letterSpacing = letterSpacing.sp, textMotion = TextMotion.Animated, fontFeatureSettings = "tnum") }
        return pen.measure(t, f, TextOverflow.Ellipsis, false, 1, constraints = if (most > 0) Constraints(maxWidth = ceil(most).toInt()) else Constraints(), layoutDirection = LayoutDirection.Ltr, density = PLAIN) }
    fun measureText(t: String, most: Float = 0f) = Width(lay(t, most).size.width.toFloat())
    private fun place(l: TextLayoutResult, x: Float, y: Float) = Offset(x - when (textAlign) { "center" -> l.size.width / 2f; "right" -> l.size.width.toFloat(); else -> 0f }, y - l.size.height / 2f)
    fun fillText(t: String, x: Float, y: Float, most: Float = 0f) { val l = lay(t, most); val at = place(l, x, y); val f = s.fill; with(scope) { /* Fill has to be said: on Android the letters keep the style of the edge drawn before. */ if (f is Fade) drawText(l, f.brush(at.x, at.y), at, s.alpha, drawStyle = Fill) else drawText(l, color(f as String), at, s.alpha, drawStyle = Fill) } }
    fun strokeText(t: String, x: Float, y: Float, most: Float = 0f) { val l = lay(t, most); with(scope) { drawText(l, color(s.stroke as String), place(l, x, y), s.alpha, drawStyle = Stroke(s.width, join = StrokeJoin.Round, cap = StrokeCap.Round)) } }

    fun picture(i: ImageBitmap, x: Float, y: Float, w: Float, h: Float) { canvas.save(); canvas.translate(x, y); canvas.scale(w / i.width, h / i.height); paint.shader = null; paint.color = Color.Black.copy(alpha = s.alpha); paint.filterQuality = FilterQuality.Medium; canvas.drawImage(i, Offset.Zero, paint); canvas.restore() }
    /** Somebody's picture in a ring. [grey]: they have lost. */
    fun face(p: Place, x: Float, y: Float, r: Float, ring: String, grey: Float = 0f) { save(); translate(x, y); beginPath(); arc(0f, 0f, r + 2.6f, 0f, TAU); fillStyle = ring; fill(); beginPath(); arc(0f, 0f, r, 0f, TAU); val i = faces[p.id]
        if (i != null) { clip(); val z = 2 * r / min(i.width, i.height); picture(i, -i.width * z / 2, -i.height * z / 2, i.width * z, i.height * z) }
        else { val (back, ink) = C.person(p.name.trimStart('@')); paint.style = PaintingStyle.Fill; paint.shader = null; paint.color = back.copy(alpha = back.alpha * s.alpha); canvas.drawPath(path, paint); val old = font; font = "700 ${(r * 0.95f * 10).roundToInt() / 10f}px"; textAlign = "center"
            val l = lay(letter(p.name)); with(scope) { drawText(l, ink, place(l, 0f, 0f), s.alpha, drawStyle = Fill) }; font = old; textAlign = "left" }
        if (grey > 0f) { beginPath(); arc(0f, 0f, r, 0f, TAU); globalAlpha *= grey; fillStyle = "rgba(90,105,140,.48)"; fill() }; restore() }

    /** Darkness behind a picture, so that it stands out from any game. It fades away before the upper edge of the window. */
    fun shade(x: Float, y: Float, r: Float, tone: String, a: Float) { save(); translate(x, y); scale(1f, min(r, y) / r); val g = createRadialGradient(0f, 0f, 4f, 0f, 0f, r); g.addColorStop(0f, "rgba($tone,$a)"); g.addColorStop(1f, "rgba($tone,0)"); fillStyle = g; fillRect(-r, -r, 2 * r, 2 * r); restore() }

    /** The clear glass of the pop-ups. */
    fun glass(x: Float, y: Float, w: Float, h: Float, r: Float, rim: String) { canvas.save(); canvas.translate(x, y); val g = glasses.getOrPut(listOf(w, h, r, rim, smoke)) { ClearGlass(Size(w, h), r, smoke, color(rim), 1.8f, 1f) }; g.draw(scope, s.alpha); canvas.restore() }
    private val glasses = object : LinkedHashMap<Any, ClearGlass>(8, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Any, ClearGlass>?) = size > 40 }

    companion object {
        private val FRESH = State(); private val PLAIN = Density(1f, 1f); private val known = HashMap<String, Color>()
        /** "#fff", "#ffc21f", "#ffc21f66" or "rgba(255,255,255,.5)". */
        fun color(c: String): Color = known.getOrPut(c) { if (c[0] == '#') { val h = if (c.length == 4) c.drop(1).map { "$it$it" }.joinToString("") else c.drop(1); val n = h.toLong(16); if (h.length == 8) Color((n shr 24 and 255).toInt(), (n shr 16 and 255).toInt(), (n shr 8 and 255).toInt(), (n and 255).toInt()) else Color((n shr 16 and 255).toInt(), (n shr 8 and 255).toInt(), (n and 255).toInt()) }
            else c.substringAfter('(').dropLast(1).split(',').map { it.trim().toFloat() }.let { (r, g, b, a) -> Color(r / 255, g / 255, b / 255, a) } }
        fun letter(name: String): String { val n = name.trimStart('@').trim(); return if (n.isEmpty()) "?" else String(Character.toChars(n.codePointAt(0))).uppercase() }
    }
}

// ------------------------------------------------------------------ what every film uses

internal fun cl(v: Float, a: Float = 0f, b: Float = 1f) = min(b, max(a, v)); internal fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
internal fun out(x: Float) = 1 - (1 - x) * (1 - x) * (1 - x); internal fun io(x: Float) = if (x < 0.5f) 2 * x * x else 1 - 2 * (1 - x) * (1 - x); internal fun back(x: Float) = 1 + 2.4f * (x - 1) * (x - 1) * (x - 1) + 1.4f * (x - 1) * (x - 1)
internal fun fmt(n: Float) = Fmt.n(n.roundToLong())
/** Chance that is the same every time, so that a film always looks the same. */
internal class Dice(private var s: Long) { fun roll(): Float { s = s * 16_807 % 2_147_483_647; return (s.toDouble() / 2_147_483_647).toFloat() } }
/** One of the many small things that fly. What the numbers mean each film says itself. */
internal class Dot(val a: Float = 0f, val v: Float = 0f, val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 0f, val s: Float = 0f, val r: Float = 0f, val at: Float = 0f, val c: String = "", val sp: Float = 0f)
/** Where a pop-up is. */ internal class Box4(val x: Float, val y: Float, val w: Float, val h: Float)

/** White letters with a dark edge. Returns how wide they are. [most]: a longer name ends with dots. */
internal fun word(x: Easel, s: String, X: Float, Y: Float, f: String, c: String, al: String = "left", most: Float = 0f): Float { x.font = f; x.textAlign = al; x.strokeStyle = "rgba(11,13,18,.86)"; x.lineWidth = 2.4f; x.strokeText(s, X, Y, most); x.fillStyle = c; x.fillText(s, X, Y, most); return x.measureText(s, most).width }
internal fun hp(x: Easel, z: Float) { x.beginPath(); x.moveTo(0f, 0.94f * z); x.bezierCurveTo(-0.24f * z, 0.74f * z, -1.04f * z, 0.2f * z, -1.04f * z, -0.36f * z); x.bezierCurveTo(-1.04f * z, -0.76f * z, -0.76f * z, -0.98f * z, -0.5f * z, -0.98f * z); x.bezierCurveTo(-0.24f * z, -0.98f * z, -0.07f * z, -0.8f * z, 0f, -0.6f * z)
    x.bezierCurveTo(0.07f * z, -0.8f * z, 0.24f * z, -0.98f * z, 0.5f * z, -0.98f * z); x.bezierCurveTo(0.76f * z, -0.98f * z, 1.04f * z, -0.76f * z, 1.04f * z, -0.36f * z); x.bezierCurveTo(1.04f * z, 0.2f * z, 0.24f * z, 0.74f * z, 0f, 0.94f * z); x.closePath() }
internal fun heart(x: Easel, X: Float, Y: Float, z: Float, c: String, r: Float = 0f, a: Float = 1f) { if (z <= 0f || a <= 0f) return; x.save(); x.translate(X, Y); x.rotate(r); x.globalAlpha *= a; hp(x, z); x.fillStyle = c; x.fill(); x.restore() }
