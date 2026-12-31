package app.liverelay.ui

import androidx.compose.ui.graphics.ImageBitmap
import app.liverelay.core.alerts.*
import kotlin.math.*

/*
 * Every 500 taps of anybody. Nine scenes for 500 to 4,500, which come again in gold, violet, ice and as a legend. The
 * 5,000s have large scenes of their own (FilmBig.kt). The words of the pop-up stay the same: who it is and how many.
 */

private const val Z = 24f; private val CARD = Box4(230f, 38f, 300f, 44f); private const val AX = 272f; private const val AY = 60f; private const val IN = 160f; private const val ACT = 1_080f; private val DICE = Dice(97)
internal val P = List(40) { Dot(a = DICE.roll() * TAU, r = DICE.roll(), x = DICE.roll() - 0.5f, y = DICE.roll() - 0.5f, z = DICE.roll(), w = DICE.roll() * 7) }
/** The colours of the levels: pink, gold (5,000), violet (10,000), ice (15,000) and legend (20,000). */
internal val RIMS = listOf("#ff6e8e", "#ffc845", "#b98bff", "#7fe3ff", "#ff8a4d")
internal val TC = listOf(listOf("#ffb3c4", "#fe2c55", "#c40d3a"), listOf("#fff6c2", "#ffc21f", "#b56400"), listOf("#efdcff", "#9b5cff", "#4312ac"), listOf("#f4feff", "#5fd4ff", "#0f6bbb"), listOf("#ffe7a0", "#ff4a2b", "#8c0c24"))
private val BOW = listOf("#ff4d6d", "#ff9f1c", "#ffe14d", "#3ddc84", "#4aa8ff", "#a66bff")
private val TONGUE = arrayOf(floatArrayOf(-25f, 2f, 20f, -7f), floatArrayOf(25f, 2f, 20f, 7f), floatArrayOf(-19f, -10f, 30f, -5f), floatArrayOf(19f, -10f, 30f, 5f), floatArrayOf(-9f, -12f, 34f, -2f), floatArrayOf(9f, -12f, 34f, 2f), floatArrayOf(0f, -6f, 38f, 0f))
private val FIRE = listOf(listOf("#ff4a1a", "#ff9a1f", "#ffe36b"), listOf("#ff9500", "#ffd21f", "#fffbe0"), listOf("#5a1fd6", "#a764ff", "#f3e4ff"), listOf("#0f7be0", "#4fd0ff", "#f0fdff"), listOf("#e0115f", "#ff7a1f", "#fff3a8"))
internal val ICE = listOf(listOf("#f3fdff", "#9be4ff", "#4bb4e8"), listOf("#fffbe0", "#ffd75a", "#d18a00"), listOf("#f7ecff", "#bf8dff", "#6a2fd0"), listOf("#ffffff", "#8fe6ff", "#2494dc"), listOf("#fff3cf", "#ff8d5a", "#c22436"))
/** The level of the film that is being drawn. Everything is drawn by one thread. */
internal var lv = 0
private fun pal(c: List<String>) = if (lv > 0) TC[lv] else c
private fun pop(u: Float, d: Float = 300f) = back(cl(u / d))

/** A full heart. [c]: light, middle, dark. */
internal fun body(x: Easel, z: Float, c: List<String>, l: Float = 1f) { x.save(); x.lineJoin = "round"; x.save(); x.shadowColor = "rgba(0,0,0,.4)"; x.shadowBlur = 8f; x.shadowOffsetY = 2f; hp(x, z); x.lineWidth = 5f
    x.strokeStyle = "#fff"; x.stroke(); x.restore(); if (l < 1f) { hp(x, z); x.fillStyle = "rgba(48,14,26,.72)"; x.fill() }; x.save(); hp(x, z); x.clip(); val g = x.createLinearGradient(0f, -z, 0f, z); g.addColorStop(0f, c[0])
    g.addColorStop(0.45f, c[1]); g.addColorStop(1f, c[2]); x.fillStyle = g; x.fillRect(-z * 1.2f, z - z * 2f * l, z * 2.4f, z * 2f * l + 2f); val q = x.createLinearGradient(0f, -z, 0f, 0f); q.addColorStop(0f, "rgba(255,255,255,.5)")
    q.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = q; x.fillRect(-z * 1.2f, -z * 1.2f, z * 2.4f, z * 1.2f); x.restore(); x.beginPath(); x.ellipse(-z * 0.52f, -z * 0.55f, z * 0.2f, z * 0.11f, -0.7f, 0f, TAU)
    x.fillStyle = "rgba(255,255,255,.9)"; x.fill(); x.restore() }
/** The person in it. */
private fun person(x: Easel, who: Place, z: Float, rim: String) { x.save(); x.lineJoin = "round"; x.save(); x.shadowColor = "rgba(0,0,0,.42)"; x.shadowBlur = 8f; x.shadowOffsetY = 2f; hp(x, z); x.lineWidth = 8f
    x.strokeStyle = "#fff"; x.stroke(); x.restore(); hp(x, z); x.lineWidth = 5f; x.strokeStyle = rim; x.stroke(); x.save(); hp(x, z); x.clip(); x.face(who, 0f, -2f, z * 1.12f, "#fff"); x.restore(); x.restore() }
internal fun sparkle(x: Easel, X: Float, Y: Float, z: Float, c: String = "#fff") { x.save(); x.translate(X, Y); x.beginPath(); for (i in 0 until 8) { val a = i * PIF / 4f; val d = if (i % 2 != 0) z * 0.26f else z
    x.lineTo(cos(a) * d, sin(a) * d) }; x.closePath(); x.fillStyle = c; x.fill(); x.restore() }
internal fun burst(x: Easel, u: Float, c: String, n: Float = 10f, d: Float = 34f) { if (u <= 0f || u >= 1f) return; x.save(); x.globalAlpha *= 1f - u * u; x.strokeStyle = c; x.lineCap = "round"
    x.lineWidth = 2.6f * (1f - u) + 0.4f; var i = 0; while (i < n) { val a = i / n * TAU + 0.2f; val r = Z + 4f + out(u) * d; x.beginPath(); x.moveTo(cos(a) * (r - 7f * (1f - u) - 2f), sin(a) * (r - 7f * (1f - u) - 2f))
    x.lineTo(cos(a) * r, sin(a) * r); x.stroke(); i++ }; x.restore() }
private fun rise(x: Easel, v: Float, c: List<String>, n: Float = 7f) { var i = 0; while (i < n) { val p = P[i]; val u = (v / 1300f + p.r) % 1f
    heart(x, p.x * 46f + sin(u * 6f + p.w) * 4f, 8f - u * 50f, (2.4f + p.z * 3f) * cl(u * 6f), c[i % 2], p.x, (1f - u * u) * cl(v / 200f)); i++ } }
private fun arrow(x: Easel, part: String = "") { x.save(); x.rotate(-0.42f); x.lineCap = "round"
    fun line(a: Float, b: Float) { x.lineWidth = 6f; x.strokeStyle = "#fff"; x.beginPath(); x.moveTo(a, 0f); x.lineTo(b, 0f); x.stroke(); x.lineWidth = 3.2f; x.strokeStyle = "#d99a2b"; x.beginPath(); x.moveTo(a, 0f); x.lineTo(b, 0f)
    x.stroke() }
    if (part != "tail") { line(6f, 38f); x.beginPath(); x.moveTo(50f, 0f); x.lineTo(35f, -8.5f); x.lineTo(39f, 0f); x.lineTo(35f, 8.5f); x.closePath(); x.lineJoin = "round"; x.lineWidth = 4f; x.strokeStyle = "#fff"; x.stroke()
    x.fillStyle = "#ff3b5c"; x.fill() }; if (part != "tip") { line(-42f, if (part != "") -15f else 8f); for (o in floatArrayOf(-44f, -38f, -32f)) { for (d in floatArrayOf(-1f, 1f)) { x.lineWidth = 5f; x.strokeStyle = "#fff"
    x.beginPath(); x.moveTo(o, 0f); x.lineTo(o - 7f, d * 8f); x.stroke(); x.lineWidth = 2.6f; x.strokeStyle = "#ff6e8e"; x.beginPath(); x.moveTo(o, 0f); x.lineTo(o - 7f, d * 8f); x.stroke() } } }; x.restore() }
internal fun flames(x: Easel, v: Float, k0: Float) { if (k0 <= 0f) return; val k = if (lv != 0) k0 * 1.32f else k0
    for ((c, m) in listOf(Pair(FIRE[lv][0], 1f), Pair(FIRE[lv][1], 0.72f), Pair(FIRE[lv][2], 0.42f))) TONGUE.forEachIndexed { i, (X, Y, h, lean) -> val f = 0.84f + 0.16f * sin(v / 68f + i * 2.1f); val H = h * m * k * f
    val w = 10.5f * (m * 0.55f + 0.45f); val sw = lean * k + sin(v / 95f + i * 1.7f) * 3.2f; x.beginPath(); x.moveTo(X - w, Y); x.bezierCurveTo(X - w * 1.25f, Y - H * 0.5f, X + sw - w * 0.15f, Y - H * 0.55f, X + sw, Y - H)
    x.bezierCurveTo(X + sw + w * 0.5f, Y - H * 0.55f, X + w * 1.35f, Y - H * 0.42f, X + w, Y); x.quadraticCurveTo(X, Y + w * 1.3f, X - w, Y); x.closePath(); x.fillStyle = c; x.fill() } }
private fun bolt(x: Easel, x1: Float, y1: Float, x2: Float, y2: Float, seed: Float, w: Float) { val n = 6f; x.beginPath(); x.moveTo(x1, y1); var i = 1; while (i < n) { val u = i / n
    val j = (seed * 7919f + i * 3571) % 97f / 97f - 0.5f; x.lineTo(mix(x1, x2, u) + j * 17f, mix(y1, y2, u) + j * 5f); i++ }; x.lineTo(x2, y2); x.lineJoin = "miter"; x.lineCap = "round"; x.lineWidth = w * 2.6f
    x.strokeStyle = listOf("rgba(150,110,255,.65)", "rgba(255,190,40,.75)", "rgba(190,120,255,.75)", "rgba(70,200,255,.75)", "rgba(255,90,60,.75)")[lv]; x.stroke(); x.lineWidth = w; x.strokeStyle = "#fff"; x.stroke() }
internal fun shards(x: Easel, k: Float, v: Float, in2: Float = 0f) { if (lv != 0 && in2 == 0f) { x.save(); x.rotate(0.26f); x.scale(1.24f, 1.24f); shards(x, k, v, 1f); x.restore() }
    for (i in 0 until 9) { val a = -PIF / 2f + (i - 4) * 0.52f; val l = (if (i % 2 != 0) 17f else 25f) * k; x.save(); x.rotate(a + PIF / 2f); x.translate(0f, -Z * 0.72f); x.beginPath(); x.moveTo(-5.5f, 0f); x.lineTo(-3.5f, -l * 0.7f)
    x.lineTo(0f, -l); x.lineTo(3.5f, -l * 0.7f); x.lineTo(5.5f, 0f); x.closePath(); val g = x.createLinearGradient(-5f, 0f, 5f, 0f); ICE[lv].forEachIndexed { i, c -> g.addColorStop(i / 2f, c) }; x.fillStyle = g; x.fill()
    x.lineWidth = 1.1f; x.strokeStyle = "#fff"; x.stroke(); x.restore() } }
private fun jet(x: Easel, v: Float, k: Float) { for ((c, m) in listOf(Pair("#ff6a1f", 1f), Pair("#ffb52e", 0.68f), Pair("#fff2b0", 0.36f))) { val l = (34f + sin(v / 38f) * 6f) * m * k; x.fillStyle = c; x.beginPath()
    x.moveTo(-9f * m, Z * 0.62f); x.quadraticCurveTo(-10f * m, Z * 0.8f + l * 0.5f, sin(v / 50f) * 2f, Z * 0.8f + l); x.quadraticCurveTo(10f * m, Z * 0.8f + l * 0.5f, 9f * m, Z * 0.62f); x.closePath(); x.fill() } }
private fun wings(x: Easel, v: Float, open: Float) { if (open <= 0f) return; x.save(); x.scale(0.66f * open, 0.66f * open); val f = sin(v / 115f) * 0.2f
    val c = if (lv != 0) listOf(TC[lv][2], TC[lv][1], TC[lv][0]) else listOf("#ff9db3", "#ffd7e0", "#fff"); if (lv != 0) { x.save(); x.translate(0f, 9f); x.scale(0.86f, 0.86f); for (d in floatArrayOf(-1f, 1f)) { x.save()
    x.scale(d, 1f); x.rotate(0.62f); wing(x, 1f, -f * 0.8f, c); x.restore() }; x.restore(); x.scale(1.14f, 1.14f) }; for (d in floatArrayOf(-1f, 1f)) wing(x, d, f, c); x.restore() }
private fun bowAt(u: Float) = floatArrayOf(mix(128f, 0f, u), -sin(u * PIF) * 42f + mix(14f, 0f, u))
private fun hue(v: Float) = BOW[(v / 260 % BOW.size).toInt()]
private fun ring(x: Easel, v: Float, front: Boolean) { x.save(); x.rotate(-0.3f); x.lineWidth = 2.4f; val g = x.createLinearGradient(-40f, 0f, 40f, 0f); g.addColorStop(0f, TC[lv][1]); g.addColorStop(0.5f, "#fff")
    g.addColorStop(1f, TC[lv][1]); x.strokeStyle = g; x.globalAlpha *= 0.9f * cl(v / 260f); x.beginPath(); x.ellipse(0f, 1f, 38f, 12f, 0f, if (front) 0f else PIF, if (front) PIF else TAU); x.stroke(); val a = v / 240f; val s = sin(a)
    if (s > 0f == front) sparkle(x, cos(a) * 38f, 1f + s * 12f, 5.5f + s * 1.5f); x.restore() }
internal fun rays(x: Easel, v: Float, a: Float) { if (a <= 0f) return; x.save(); x.rotate(v / 2400f); x.globalAlpha *= a; for (i in 0 until 12) { x.rotate(TAU / 12f); val g = x.createLinearGradient(0f, 0f, 0f, -62f)
    g.addColorStop(0f, TC[lv][0]); g.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = g; x.beginPath(); x.moveTo(0f, 0f); x.lineTo(-6.5f, -62f); x.lineTo(6.5f, -62f); x.closePath(); x.fill() }; x.restore() }
internal fun dust(x: Easel, t: Float, X: Float, Y: Float, W: Float, H: Float, n: Float = 16f) { var i = 0; while (i < n) { val p = P[i * 7 % 40]; val u = (t / 1700f + p.r) % 1f; x.save(); x.globalAlpha *= sin(u * PIF) * 0.95f
    sparkle(x, X + (p.x + 0.5f) * W + sin(u * 5f + p.w) * 5f, Y + u * H, 1.8f + p.z * 2.6f, if (i % 3 != 0) TC[lv][0] else "#fff"); x.restore(); i++ } }
/** A light that runs around the edge. */
internal fun runner(x: Easel, t: Float, C: Box4, r: Float) { x.save(); x.beginPath(); x.roundRect(C.x + 1f, C.y + 1f, C.w - 2f, C.h - 2f, r); x.lineCap = "round"; x.setLineDash(54f, 276f); x.lineDashOffset = -t * 0.34f
    x.lineWidth = 3f; x.strokeStyle = "#fff"; x.shadowColor = TC[lv][1]; x.shadowBlur = 9f; x.stroke(); x.restore() }

/** [act] is played first. [back] and [front] stay around the person afterwards. */
private abstract class Stunt(vararg colors: String, val bob: Float = 0f, val cycle: Boolean = false) { val c = colors.toList(); abstract fun act(x: Easel, u: Float); open fun back(x: Easel, v: Float) {}; open fun front(x: Easel, v: Float) {} }
/** It fills up to the top. From 5,000 taps on: poured from above. */
private object Fill : Stunt("#ff9db3", "#fe2c55", "#c40d3a") {
    override fun act(x: Easel, u: Float) { val l = cl(u / 900f); val k = 1f + 0.09f * abs(sin(u / 72f)) * (if (l < 1f) 1f else 0f) + 0.1f * cl((u - 900f) / 150f)
        if (lv != 0 && l < 1f && u > 90f) { val top = mix(-78f, Z - Z * 2f * l, cl((u - 90f) / 160f)); val w = 3.4f + sin(u / 45f) * 0.7f; x.save(); x.shadowColor = TC[lv][1]; x.shadowBlur = 10f; x.lineCap = "round"; x.lineWidth = w * 2f
        x.strokeStyle = TC[lv][1]; x.beginPath(); x.moveTo(0f, -78f); x.lineTo(sin(u / 60f), top); x.stroke(); x.shadowBlur = 0f; x.lineWidth = w * 0.8f; x.strokeStyle = TC[lv][0]; x.stroke(); x.restore() }
        x.scale(pop(u, 220f) * k, pop(u, 220f) * (2f - k)); body(x, Z, pal(c), l); if (lv != 0 && l < 1f) { x.save(); hp(x, Z); x.clip(); x.fillStyle = "rgba(255,255,255,.75)"; x.beginPath()
        x.ellipse(0f, Z - Z * 2f * l, Z * (0.5f + 0.12f * sin(u / 60f)), 2.6f, 0f, 0f, TAU); x.fill(); x.restore() }; rise(x, u, listOf("#ff6e8e", "#ffc2cf"), 5f) }
    override fun front(x: Easel, v: Float) { rise(x, v, listOf("#ff6e8e", "#ffc2cf")) }
}

/** Two hearts run into each other. From 5,000 taps on: three hearts, and two become moons. */
private object Merge : Stunt("#ffb0dc", "#ff3f9b", "#c4106c") {
    override fun act(x: Easel, u: Float) { val a = cl(u / 560f); val d = mix(92f, 13f, a * a * a); if (u < 600f && lv != 0) { for (i in 0 until 3) { val q = -PIF / 2f + i * TAU / 3f + a * a * 2.2f; x.save()
        x.translate(cos(q) * d, sin(q) * d * 0.72f); x.rotate(q + a * 4f); body(x, Z * 0.62f, pal(c)); x.restore() } } else if (u < 600f) { for (s in floatArrayOf(-1f, 1f)) { x.save(); x.translate(s * d, sin(a * PIF) * (-10f))
        x.rotate(s * 0.25f * a); body(x, Z * 0.66f, if (s < 0f) listOf("#ff9db3", "#fe2c55", "#c40d3a") else c); x.restore() } } else { val p = pop(u - 600f, 300f); x.save()
        x.scale(p * (1f + 0.12f * sin(cl((u - 600f) / 300f) * PIF)), p); body(x, Z, pal(c)); x.restore(); burst(x, (u - 590f) / 420f, "#ffd1ea", 12f) } }
    private fun moons(x: Easel, v: Float, front: Boolean) { for (i in 0 until 2) { val q = v / 330f + i * PIF; val s = sin(q); if (s > 0f == front) { x.save(); x.translate(cos(q) * 37f, s * 15f + 8f)
        body(x, Z * (0.27f + 0.07f * s) * pop(v, 260f), TC[lv]); x.restore() } } }
    override fun back(x: Easel, v: Float) { if (lv != 0) return moons(x, v, false); val b = 1f + 0.12f * max(0f, sin(v / 170f)); x.save(); x.translate(21f, -13f); x.rotate(0.3f)
        body(x, Z * 0.5f * b * pop(v, 260f), listOf("#ff9db3", "#fe2c55", "#c40d3a")); x.restore() }
    override fun front(x: Easel, v: Float) { if (lv != 0) moons(x, v, true); rise(x, v, listOf("#ff9ad0", "#ffd1ea"), 4f) }
}

/** An arrow. From 5,000 taps on: two arrows. */
private object Arrow : Stunt("#ff9a8a", "#ff2f3f", "#b80d23") {
    override fun act(x: Easel, u: Float) { val f = cl((u - 360f) / 230f); val h = u - 590f; val sh = if (h > 0f) sin(h / 28f) * 0.2f * exp(-h / 170f) else 0f; x.save(); x.scale(pop(u), pop(u)); x.rotate(sh)
        val f2 = if (lv != 0) cl((u - 560f) / 210f) else 0f
        fun flip(p: String) { x.save(); x.scale(-1f, 1f); arrow(x, p); x.restore() }
        if (f >= 1f) arrow(x, "tip"); if (f2 >= 1f) flip("tip"); body(x, Z, pal(c)); if (f >= 1f) arrow(x, "tail"); if (f2 >= 1f) flip("tail"); x.restore(); if (f2 > 0f && f2 < 1f) { x.save()
        x.translate(230f * (1f - f2), 100f * (1f - f2)); x.scale(-1f, 1f); arrow(x); x.restore() }; if (lv != 0) burst(x, (u - 770f) / 360f, TC[lv][0], 12f); if (f > 0f && f < 1f) { x.save(); x.translate(-210f * (1f - f), 92f * (1f - f))
        arrow(x); x.restore() }; burst(x, h / 400f, "#ffd9b0", 10f) }
    private fun both(x: Easel, p: String) { arrow(x, p); if (lv != 0) { x.save(); x.scale(-1f, 1f); arrow(x, p); x.restore() } }
    override fun back(x: Easel, v: Float) { both(x, "tip") }
    override fun front(x: Easel, v: Float) { both(x, "tail"); rise(x, v, listOf("#ff6e8e", "#ffc2cf"), 4f) }
}

/** It grows wings. From 5,000 taps on: four wings. */
private object Wings : Stunt("#ffc4d3", "#ff5f86", "#d42a58", bob = 3f) {
    override fun act(x: Easel, u: Float) { val sq = sin(cl((u - 300f) / 200f) * PIF); val j = cl((u - 480f) / 520f); x.translate(0f, -sin(j * PIF) * 13f + sq * 4f); x.scale(pop(u) * (1f + 0.16f * sq), pop(u) * (1f - 0.2f * sq))
        wings(x, u * 1.7f, back(cl((u - 470f) / 220f))); body(x, Z, pal(c)) }
    override fun back(x: Easel, v: Float) { wings(x, v, 1f) }
}

/** It burns. From 5,000 taps on: a larger fire. */
private object Fire : Stunt("#ffd45e", "#ff7a1f", "#d43a00") {
    override fun act(x: Easel, u: Float) { val k = out(cl((u - 240f) / 520f)); x.scale(pop(u), pop(u)); flames(x, u, k * 1.12f); val m = cl((u - 240f) / 400f)
        body(x, Z, if (m < 0.5f) listOf("#ff9db3", "#fe2c55", "#c40d3a") else pal(c)); sparks(x, u, k) }
    private fun sparks(x: Easel, v: Float, k: Float = 1f) { for (i in 0 until 9) { val p = P[i + 9]; val u = (v / 900f + p.r) % 1f; x.beginPath()
        x.arc(p.x * 54f + sin(u * 7f + p.w) * 4f, 6f - u * 56f, (1.2f + p.z * 1.4f) * (1f - u * 0.5f), 0f, TAU); x.save(); x.globalAlpha *= (1f - u) * k; x.fillStyle = FIRE[lv][1 + i % 2]; x.fill(); x.restore() } }
    override fun back(x: Easel, v: Float) { flames(x, v, 1f) }
    override fun front(x: Easel, v: Float) { sparks(x, v) }
}

/** Struck by lightning. From 5,000 taps on: more of it. */
private object Lightning : Stunt("#e2d0ff", "#8a5cff", "#4b1fc4") {
    override fun act(x: Easel, u: Float) { val HIT = if (lv != 0) arrayOf(floatArrayOf(330f, 18f), floatArrayOf(500f, -30f), floatArrayOf(670f, 34f), floatArrayOf(820f, -10f)) else arrayOf(floatArrayOf(430f, 18f), floatArrayOf(700f, -22f))
        val zz = 0f; var hit = -999f; for ((a, X) in HIT) if (u >= a) hit = a; val f = u - hit; x.save(); x.scale(pop(u), pop(u)); if (f < 220f) x.translate(sin(f / 14f) * 3f * (1f - f / 220f), 0f)
        body(x, Z, if (u < HIT[0][0]) listOf("#b9b4c8", "#6c6780", "#3c3850") else pal(c)); if (f < 130f) { x.globalAlpha *= 1f - f / 130f; hp(x, Z); x.fillStyle = "#fff"; x.fill() }; x.restore(); for ((a, X) in HIT) { val q = u - a
        if (q >= 0f && q < 190f) { x.save(); x.globalAlpha *= if (q < 60f) 1f else 1f - (q - 60f) / 130f; bolt(x, X, -74f, 0f, -Z * 0.55f, a + (q / 45f).toInt(), 2.6f); x.restore() } }; burst(x, f / 360f, "#d9c2ff", 9f, 26f)
        if (u > 720f) front(x, u) }
    override fun front(x: Easel, v: Float) { val s = (v / 85f).toInt(); for (i in 0 until if (lv != 0) 5 else 3) { val a = (s * 37 + i * 131) % 100 / 100f * TAU; val r = Z * 1.12f; x.save(); x.globalAlpha *= 0.95f
        bolt(x, cos(a) * r, sin(a) * r - 2f, cos(a + 0.5f) * (r + 13f), sin(a + 0.5f) * (r + 13f) - 2f, (s + i).toFloat(), 1.3f); x.restore() } }
}

/** It turns into a crystal. From 5,000 taps on: two rows of crystals. */
private object Crystal : Stunt("#f0fcff", "#63cdf5", "#1f86c9") {
    override fun act(x: Easel, u: Float) { val g = cl(u / 620f); if (g < 1f) { for (i in 0 until 11) { val p = P[i + 15]; val d = mix(96f, 8f, g * g); val a = p.a + g * 1.6f; x.save(); x.translate(cos(a) * d, sin(a) * d * 0.62f)
        x.rotate(p.w + g * 5f); x.globalAlpha *= cl(g * 5f); x.beginPath(); x.moveTo(0f, -9f); x.lineTo(5.5f, 2f); x.lineTo(0f, 9f); x.lineTo(-5.5f, 2f); x.closePath(); x.fillStyle = ICE[lv][i % 2]; x.fill(); x.lineWidth = 1.2f
        x.strokeStyle = "#fff"; x.stroke(); x.restore() } }; val p = pop(u - 560f, 300f); if (u > 560f) { x.save(); x.scale(p, p); shards(x, back(cl((u - 700f) / 300f)), u); body(x, Z, pal(c)); x.save(); hp(x, Z); x.clip()
        x.strokeStyle = "rgba(255,255,255,.75)"; x.lineWidth = 1.2f; for ((a, b, c, d) in arrayOf(floatArrayOf(-24f, -8f, 0f, 2f), floatArrayOf(24f, -8f, 0f, 2f), floatArrayOf(0f, 2f, 0f, 24f), floatArrayOf(-12f, -24f, 0f, 2f), floatArrayOf(12f, -24f, 0f, 2f), floatArrayOf(-24f, -8f, -12f, -24f), floatArrayOf(24f, -8f, 12f, -24f))) { x.beginPath()
        x.moveTo(a, b); x.lineTo(c, d); x.stroke() }; x.restore(); x.restore(); burst(x, (u - 580f) / 420f, "#e6fbff", 12f) } }
    override fun back(x: Easel, v: Float) { shards(x, 1f, v) }
    override fun front(x: Easel, v: Float) { for (i in 0 until 5) { val p = P[i + 4]; val u = (v / 820f + p.r) % 1f; val z = sin(u * PIF) * 6f; sparkle(x, cos(p.a) * 31f, sin(p.a) * 29f - 3f, z) } }
}

/** A rocket. From 5,000 taps on: a turn in the air with fireworks. */
private object Rocket : Stunt("#ffd1a6", "#ff5a4d", "#c21d2a", bob = 2.5f) {
    override fun act(x: Easel, u: Float) { val f = cl(u / 680f); val e = out(f); val X = mix(74f, 0f, e); val Yy = mix(170f, 0f, e) - sin(cl((u - 420f) / 480f) * PIF) * 16f; val q0 = if (lv != 0) io(cl((u - 240f) / 600f)) else 0f
        if (lv != 0) { for ((a, A, B) in arrayOf(floatArrayOf(620f, -34f, -16f), floatArrayOf(760f, 74f, -20f), floatArrayOf(900f, 128f, 6f))) { x.save(); x.translate(A, B); x.scale(0.62f, 0.62f)
        burst(x, (u - a) / 420f, TC[lv][1], 12f, 40f); burst(x, (u - a - 60f) / 420f, "#fff", 8f, 20f); x.restore() } }; for (i in 0 until 9) { val a = u - 90f - i * 62; val q = a / 620f; if (q <= 0f || q >= 1f) continue
        val g = out(cl((90 + i * 62) / 680f)); x.save(); x.globalAlpha *= 0.62f * (1f - q); x.fillStyle = if (i % 2 != 0) "#fff" else "#e9edf6"; x.beginPath()
        x.arc(mix(74f, 0f, g) + P[i].x * 13f, mix(170f, 0f, g) + 34f + q * 13f, 6f + q * 9f, 0f, TAU); x.fill(); x.restore() }
        x.translate(X + sin(q0 * TAU) * 46f * (if (lv != 0) 1f else 0f), Yy + (1f - cos(q0 * TAU)) * (if (lv != 0) 17f else 0f)); x.rotate(0.38f * (1f - e) * (-1f) + q0 * TAU); jet(x, u, mix(1.35f, 0.8f, f)); body(x, Z, pal(c)) }
    override fun back(x: Easel, v: Float) { jet(x, v, 0.72f) }
}

/** It slides down a rainbow. From 5,000 taps on: a lap around the pop-up. */
private object Rainbow : Stunt("#ffe14d", "#ff5fa2", "#7a5cff", cycle = true) {
    /** Where it is on its way around the pop-up. */
    private fun lap(e: Float): FloatArray { val p = arrayOf(floatArrayOf(256f, 38f), floatArrayOf(512f, 38f), floatArrayOf(530f, 60f), floatArrayOf(512f, 82f), floatArrayOf(252f, 82f), floatArrayOf(272f, 60f)); val l = floatArrayOf(256f, 29f, 29f, 260f, 30f); var d = e * 604; var i = 0
        while (i < 4 && d > l[i]) d -= l[i++]
        val q = min(1f, d / l[i]); return floatArrayOf((mix(p[i][0], p[i + 1][0], q) - AX) / 1.32f, (mix(p[i][1], p[i + 1][1], q) - AY) / 1.32f) }
    override fun act(x: Easel, u: Float) { if (lv != 0) { val e = io(cl(u / 900f)); val n = 46f; x.save(); x.lineCap = "round"; for (m in 0 until 46) { val j = n - m; val a = e - j * 0.0085f; val b = a + 0.0092f
        if (a < 0f || cl((u - 900f) / 180f) > 0.99f) continue; val (A, B) = lap(a); val (C, E) = lap(min(1f, b)); x.globalAlpha = (1f - j / n) * (1f - cl((u - 900f) / 180f)); x.lineWidth = 1.5f + 6.5f * (1f - j / n)
        x.strokeStyle = BOW[(j / n * BOW.size).toInt() % BOW.size]; x.beginPath(); x.moveTo(A, B); x.lineTo(C, E); x.stroke() }; x.restore(); val (X, Y) = lap(e); x.translate(X, Y)
        x.rotate(sin(u / 90f) * 0.16f * (1f - cl(u / 900f))); val z = mix(0.5f, 1f, cl((u - 820f) / 200f)); x.scale(z, z); body(x, Z, pal(c)); return }; bow(x, cl(u / 640f), 1f); val f = cl((u - 130f) / 650f); val e = io(f)
        val (X, Yy) = bowAt(e); x.translate(X, Yy + 4f * sin(e * PIF)); x.rotate((1f - e) * (-1.1f) * (if (f < 1f) 1f else 0f)); x.scale(pop(u, 200f), pop(u, 200f)); body(x, Z * mix(0.5f, 1f, f * f * f), c) }
    private fun bow(x: Easel, k: Float, a: Float) { if (a <= 0f) return; x.save(); x.globalAlpha *= a; x.lineCap = "butt"; BOW.forEachIndexed { i, c -> x.lineWidth = 3.6f; x.strokeStyle = c; x.beginPath(); var j = 0
        while (j <= 26f * k) { val u = j / 26f; x.lineTo(mix(128f - i * 3.1f, i * 3.1f, u), -sin(u * PIF) * (42f - i * 3.2f) + mix(14f, 6f, u)); j++ }; x.stroke() }; x.restore() }
    override fun back(x: Easel, v: Float) { if (lv == 0) bow(x, 1f, 1f - v / 520f) }
    override fun front(x: Easel, v: Float) { for (i in 0 until 6) { val a = i / 6f * TAU + v / 700f; val r = Z * 1.42f; sparkle(x, cos(a) * r, sin(a) * r * 0.92f - 2f, 3.4f + sin(v / 130f + i) * 1.5f, BOW[i]) } }
}

private val SCENES = listOf(Fill, Merge, Arrow, Wings, Fire, Lightning, Crystal, Rocket, Rainbow)

internal class StepFilm(step: Step) : Film(step.length.toFloat(), HEIGHT, 38f, 2_200f, listOf(step.who), BOX) {
    private val who = step.who; private val taps = step.taps; private val n = taps.toFloat(); private val tier = step.tier; private val s = SCENES[((taps % 5_000) / 500 - 1).toInt().coerceIn(0, 8)]; private val LEN = len
    private fun wide(x: Easel): Float { x.font = "800 22px"; return x.measureText(fmt(n)).width }
    private fun mixc(rim: String) = when (rim) { "#ff6e8e" -> "#ffb3c4"; "#b98bff" -> "#d6bfff"; "#ff8a4d" -> "#ffc08a"; else -> rim }
    override fun draw(x: Easel, t: Float) { lv = tier; val rim = RIMS[tier]; val seen = cl(t / IN) * cl((LEN - t) / 220f); if (seen <= 0f) return; x.save(); x.globalAlpha = seen; val u = t - IN; val v = u - ACT
        val down = io(cl((v - 720f) / 320f)); val m = CARD.y + CARD.h / 2f; run { x.save(); x.globalAlpha *= 1f - down; x.shade(AX, AY, 78f, "20,6,14", 0.42f); x.restore() }; x.glass(CARD.x, CARD.y, CARD.w, CARD.h, 16f, rim); if (tier != 0) { x.save(); x.beginPath()
        x.roundRect(CARD.x, CARD.y, CARD.w, CARD.h, 16f); x.clip(); val g = x.createLinearGradient(CARD.x, 0f, CARD.x + CARD.w, 0f); g.addColorStop(0f, TC[tier][1] + "66"); g.addColorStop(0.55f, TC[tier][2] + "33")
        g.addColorStop(1f, TC[tier][1] + "55"); x.fillStyle = g; x.fillRect(CARD.x, CARD.y, CARD.w, CARD.h); dust(x, t, CARD.x + 60f, CARD.y - 6f, CARD.w - 70f, CARD.h + 8f, 14f); x.restore(); runner(x, t, CARD, 15f) }
        if (v > 0f && v < 620f) { x.save(); x.beginPath(); x.roundRect(CARD.x, CARD.y, CARD.w, CARD.h, 16f); x.clip(); val X = CARD.x - 60f + (CARD.w + 120f) * (v / 620f); val g = x.createLinearGradient(X - 34f, 0f, X + 34f, 0f)
        g.addColorStop(0f, "rgba(255,255,255,0)"); g.addColorStop(0.5f, "rgba(255,255,255,.55)"); g.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = g; x.fillRect(X - 34f, CARD.y, 68f, CARD.h); x.restore() }
        val left = mix(if (tier != 0) 342f else 332f, if (tier != 0) 302f else 296f, down); val num = mix(n - 120f, n, cl(u / ACT)); val j = if (v > 0f) 1f + 0.38f * (1f - cl(v / 220f)) else 1f
        word(x, who.name, left, m, "700 15px", "#fff", "left", CARD.x + CARD.w - 44f - wide(x) - left); x.save(); x.translate(CARD.x + CARD.w - 14f, m); x.scale(j, j); x.rotate((j - 1f) * (-0.16f))
        val w = word(x, fmt(num), 0f, 0f, "800 22px", if (v > 0f) mixc(rim) else "#fff", "right"); heart(x, -w - 13f, 0f, 7.5f, "#fff"); heart(x, -w - 13f, 0f, 6f, "#fe2c55"); x.restore(); val z = mix(1.32f, 0.74f, down)
        x.translate(mix(AX, 257f, down), mix(AY, m + 1f, down)); x.scale(z, z); if (v <= 0f) { if (u > 0f) { x.save(); s.act(x, u)
        x.restore() } } else { val p = if (v < 260f) 1f + 0.2f * sin(v / 260f * PIF) else 1f + 0.035f * max(0f, sin(v / 160f)); x.translate(0f, if (s.bob != 0f) sin(v / 190f) * s.bob else 0f); x.scale(p, p)
        if (tier != 0) { rays(x, v, 0.6f * (1f - down)); ring(x, v, false) }; x.save(); s.back(x, v); x.restore(); person(x, who, Z, if (s.cycle) hue(v) else pal(s.c)[1]); if (tier != 0) ring(x, v, true); x.save(); s.front(x, v)
        x.restore(); if (v < 150f) { x.save(); x.globalAlpha *= 1f - v / 150f; hp(x, Z * 1.1f); x.fillStyle = "#fff"; x.fill(); x.restore() }; burst(x, v / 420f, pal(s.c)[0], 14f, 30f)
        if (tier != 0) burst(x, (v - 90f) / 480f, TC[tier][1], 20f, 48f) }; x.restore() }
    companion object { /** A rocket comes from far below. */ const val HEIGHT = 170f; const val BOX = 92f }
}
