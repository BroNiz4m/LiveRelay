package app.liverelay.ui

import androidx.compose.ui.graphics.ImageBitmap
import app.liverelay.core.alerts.*
import kotlin.math.*

/*
 * Every 5,000 taps of anybody: a large scene which opens the next level. The one of 20,000 comes again for each 5,000 after
 * it. Nothing else is on the screen meanwhile.
 */

private const val CX = 380f; private const val CY = 60f; private const val Z = 36f; private val CARD = Box4(230f, 106f, 300f, 46f)
private val RIB = listOf(emptyList(), listOf("#fff0a8", "#ffc21f", "#e09a00", "#9a5a00", "#4d2f00"), listOf("#d9b8ff", "#8f4dff", "#6a26d9", "#3c0f94", "#fff"), listOf("#e6fbff", "#7fdcff", "#38b2ee", "#0f6bbb", "#063a66"), listOf("#ffc56b", "#ff4a2b", "#c81a2e", "#7c0a20", "#fff"))
/** The person in a heavy frame of the metal of the level. */
private fun framed(x: Easel, who: Place, z: Float, c: List<String>) { x.save(); x.lineJoin = "round"; x.save(); x.shadowColor = "rgba(0,0,0,.45)"; x.shadowBlur = 10f; x.shadowOffsetY = 3f; hp(x, z); x.lineWidth = 14f
    x.strokeStyle = "#fff"; x.stroke(); x.restore(); val g = x.createLinearGradient(-z, -z, z, z); g.addColorStop(0f, c[0]); g.addColorStop(0.35f, c[1]); g.addColorStop(0.6f, c[2]); g.addColorStop(0.8f, c[1])
    g.addColorStop(1f, c[0]); hp(x, z); x.lineWidth = 10f; x.strokeStyle = g; x.stroke(); x.save(); hp(x, z); x.clip(); x.face(who, 0f, -3f, z * 1.12f, "#fff"); x.restore(); hp(x, z); x.lineWidth = 1.5f
    x.strokeStyle = "rgba(255,255,255,.9)"; x.stroke(); x.restore() }
private fun half(x: Easel, z: Float, side: Float, f: () -> Unit) { x.save(); x.beginPath(); x.rect(if (side < 0f) -z * 1.6f else 0f, -z * 1.6f, z * 1.6f, z * 3.2f); x.clip(); f(); x.restore() }
private fun leaf(x: Easel, z: Float, c: String) { x.beginPath(); x.moveTo(0f, 0f); x.quadraticCurveTo(z * 0.55f, -z * 0.42f, z, 0f); x.quadraticCurveTo(z * 0.55f, z * 0.42f, 0f, 0f); x.lineJoin = "round"; x.lineWidth = 2.6f
    x.strokeStyle = "#fff"; x.stroke(); x.fillStyle = c; x.fill() }
private fun laurel(x: Easel, k: Float) { for (d in floatArrayOf(-1f, 1f)) for (i in 0 until 7) { val q = cl(k * 7f - i); if (q <= 0f) continue; val a = PIF / 2f - (0.32f + i * 0.33f); val r = 54f; x.save(); x.scale(d, 1f)
    x.translate(cos(a) * r, sin(a) * r * 0.92f - 2f); x.rotate(a - PIF / 2f - 0.55f + (if (i % 2 != 0) 0.75f else 0f)); x.scale(back(q), back(q)); leaf(x, 17f, if (i % 2 != 0) "#ffd75a" else "#e8a200"); x.restore() } }
/** One feather, from its root outwards. */
private fun feather(x: Easel, a: Float, l: Float, w: Float, cs: List<String>) { x.save(); x.rotate(a); val g = x.createLinearGradient(0f, 0f, l, 0f); cs.forEachIndexed { i, c -> g.addColorStop(i.toFloat() / (cs.size - 1), c) }
    x.beginPath(); x.moveTo(0f, 0f); x.bezierCurveTo(l * 0.3f, -w, l * 0.75f, -w * 1.05f, l, 0f); x.bezierCurveTo(l * 0.72f, w * 0.55f, l * 0.3f, w * 0.8f, 0f, 0f); x.lineJoin = "round"; x.lineWidth = 2f
    x.strokeStyle = "rgba(90,6,20,.6)"; x.stroke(); x.fillStyle = g; x.fill(); x.lineWidth = 0.9f; x.strokeStyle = "rgba(255,255,255,.6)"; x.beginPath(); x.moveTo(l * 0.1f, 0f); x.lineTo(l * 0.88f, -w * 0.05f); x.stroke()
    x.restore() }
private fun bigWing(x: Easel, d: Float, open: Float, flap: Float) { if (open <= 0f) return; x.save(); x.scale(d, 1f); x.translate(20f, 2f); x.rotate(flap); val long = listOf("#ffd45e", "#ff7a1f", "#e0204a", "#8a1f8f")
    val mid = listOf("#fff3b8", "#ffb52e", "#ff5a2b"); for (i in 8 downTo 0) feather(x, mix(0.9f, mix(0.62f, -0.5f, i / 8f), open), mix(20f, mix(54f, 112f, sin((i + 1.5f) / 10f * PIF * 0.62f)), open), 8.5f, long)
    for (i in 6 downTo 0) feather(x, mix(0.8f, mix(0.5f, -0.42f, i / 6f), open), mix(14f, mix(38f, 72f, i / 6f), open), 7f, mid); x.restore() }

/** 5,000: two halves of a golden locket lock together, it spins like a coin and opens. */
private fun locket(x: Easel, u: Float, v: Float, who: Place) { val c = TC[1]; for (d in floatArrayOf(-1f, 1f)) { val k = cl(u / 300f) * (1f - cl((v - 1500f) / 900f))
    val a = mix(0.95f, 0.16f, io(cl((u - 150f) / 900f))) * d + sin(u / 420f) * 0.05f; x.save(); x.translate(d * 146f, 58f); x.rotate(-a); x.globalAlpha *= k * 0.62f; val g = x.createLinearGradient(0f, 0f, 0f, -150f)
    g.addColorStop(0f, "#fff3b8"); g.addColorStop(1f, "rgba(255,214,90,0)"); x.fillStyle = g; x.beginPath(); x.moveTo(-5f, 0f); x.lineTo(-34f, -150f); x.lineTo(34f, -150f); x.lineTo(5f, 0f); x.closePath(); x.fill(); x.restore() }
    if (v > 0f) rays(x, v, 0.75f * cl(v / 250f) * (1f - cl((v - 2300f) / 600f))); laurel(x, cl((v - 60f) / 620f))
    fun engrave() { x.save(); hp(x, Z * 0.74f); x.lineWidth = 1.6f; x.strokeStyle = "rgba(120,64,0,.75)"; x.stroke(); x.font = "900 21px"; x.textAlign = "center"; x.fillStyle = "#7a4300"; x.fillText("5K", 0f, -3.4f)
    x.fillStyle = "#fff6c2"; x.fillText("5K", 0f, -4.6f); x.restore() }
    if (u < 820f) { val q = cl((u - 120f) / 700f); val d = mix(150f, 0f, q * q * q); for (s in floatArrayOf(-1f, 1f)) { x.save(); x.translate(s * d, 0f); x.rotate(s * (1f - q) * 1.5f); x.globalAlpha *= cl(q * 5f)
    half(x, Z, s, { body(x, Z, c); engrave() }); x.restore() }; return }; if (u < 920f) { x.save(); x.globalAlpha *= 1f - (u - 820f) / 100f; burst(x, 0.25f, "#fff", 14f, 30f); x.restore() }
    burst(x, (u - 820f) / 420f, c[0], 16f, 40f); val s = cl((u - 900f) / 1500f); val a = (1f - (1f - s).pow(2.2f)) * TAU * 3f; val w = cos(a); val bob = -sin(cl((u - 820f) / 1700f) * PIF) * 7f; val open = cl((u - 2400f) / 420f)
    x.translate(0f, bob); if (open > 0f) { framed(x, who, Z * mix(0.96f, 1f + 0.03f * max(0f, sin(v / 160f)), open), c); val o = cos(io(open) * PIF * 0.98f); val al = 1f - cl((open - 0.62f) / 0.38f); if (al > 0f) { x.save()
    x.globalAlpha *= al; x.translate(-Z, 0f); x.scale(o, 1f); x.translate(Z, 0f); body(x, Z, c); if (o > 0f) engrave(); x.restore() }; if (v > 0f) dust(x, v, -150f, -58f, 300f, 140f, 26f); return }; if (abs(w) < 0.13f) { x.save()
    x.lineCap = "round"; x.lineWidth = 11f; x.strokeStyle = "#fff"; x.beginPath(); x.moveTo(0f, -Z * 0.82f); x.lineTo(0f, Z * 0.82f); x.stroke(); x.lineWidth = 7f; x.strokeStyle = c[1]; x.stroke(); x.restore() } else { x.save()
    x.scale(w, 1f); body(x, Z, c); if (w < 0f) x.scale(-1f, 1f); engrave(); x.save(); hp(x, Z); x.clip(); val g = x.createLinearGradient(-Z, -Z, Z, Z); val m = a / TAU * 2f % 1f
    g.addColorStop(max(0f, m - 0.18f), "rgba(255,255,255,0)"); g.addColorStop(m, "rgba(255,255,255,.8)"); g.addColorStop(min(1f, m + 0.18f), "rgba(255,255,255,0)"); x.fillStyle = g
    x.fillRect(-Z * 1.2f, -Z * 1.2f, Z * 2.4f, Z * 2.4f); x.restore(); x.restore() } }

/** 10,000: a heart as a planet, struck by a meteor, with a ring and moons. */
private fun planet(x: Easel, u: Float, v: Float, who: Place) { val c = TC[2]; val n = cl(u / 420f); x.save(); x.globalAlpha *= n; x.scale(1.75f, 1f)
    for ((r, k, a) in listOf(Triple(88f, "#1a0745", 0.95f), Triple(62f, "#5a1fc2", 0.5f))) { val g = x.createRadialGradient(0f, 0f, 4f, 0f, 0f, r); g.addColorStop(0f, k); g.addColorStop(0.55f, k + "b0"); g.addColorStop(1f, k + "00")
    x.save(); x.globalAlpha *= a; x.fillStyle = g; x.fillRect(-r, -r, 2f * r, 2f * r); x.restore() }; x.restore(); P.forEachIndexed { i, p -> val X = p.x * 270f; val Y = p.y * 104f
    val w = cl((u - 250f) / 200f) * (1f - cl((u - 950f) / 250f)); val r = max(0.01f, hypot(X, Y)); x.save(); x.globalAlpha *= n * (0.45f + 0.55f * abs(sin(u / 300f + p.w))) * (1f - cl((abs(Y) - 40f) / 14f))
    if (w > 0f) { x.lineWidth = 1.2f; x.strokeStyle = if (i % 3 != 0) "#fff" else "#d9b8ff"; x.beginPath(); x.moveTo(X, Y); x.lineTo(X + X / r * 26f * w, Y + Y / r * 26f * w)
    x.stroke() } else sparkle(x, X, Y, 1.4f + p.z * 2.4f, if (i % 3 != 0) "#fff" else "#d9b8ff"); x.restore() }; for (i in 0 until 2) { val q = ((if (v > 0f) v else 0f) / 1500f + i * 0.5f) % 1f; if (v > 500f) { x.save()
    x.globalAlpha *= sin(q * PIF); x.lineWidth = 1.6f; x.strokeStyle = "#fff"; x.lineCap = "round"; val X = mix((110 - i * 200).toFloat(), (60 - i * 200).toFloat(), q); val Y = mix(-46f, -22f, q); x.beginPath(); x.moveTo(X, Y)
    x.lineTo(X + 15f, Y - 7f); x.stroke(); x.restore() } }; val hit = 1560f; val f = cl((u - 1120f) / (hit - 1120f)); val after = u - hit; val sh = if (after > 0f) exp(-after / 190f) * sin(after / 24f) else 0f
    val ringUp = back(cl((u - 1760f) / 420f))
    fun front(s: Boolean) { if (ringUp <= 0f) return; x.save(); x.rotate(-0.24f); for ((r, w, k) in listOf(Triple(63f, 7f, "#c79bff"), Triple(72f, 3f, "#ffe3ff"))) { x.lineWidth = w; x.strokeStyle = k; x.beginPath()
    x.ellipse(0f, 3f, r * ringUp, r * 0.27f * ringUp, 0f, if (s) 0f else PIF, if (s) PIF else TAU); x.stroke() }; x.restore() }
    fun moons(s: Boolean) { if (ringUp <= 0f) return; for (i in 0 until 3) { val a = u / 620f + i * TAU / 3f; val q = sin(a); if (q > 0f == s) { x.save(); x.translate(cos(a) * 92f * ringUp, q * 31f + 7f); val k = 9f + 2.5f * q
    body(x, k, if (i == 1) TC[1] else if (i != 0) TC[3] else listOf("#ffd0dc", "#ff5f8f", "#b01648")); x.restore() } } }
    moons(false); front(false); val p = back(cl((u - 420f) / 480f)); if (p > 0f) { x.save(); x.translate(sh * 5f, if (after > 0f) abs(sh) * 4f else 0f); x.rotate(sh * 0.12f); x.scale(p, p); if (v < 0f) { body(x, Z, c); x.save()
    hp(x, Z); x.clip(); x.globalAlpha *= 0.4f; for ((A, B, r) in arrayOf(floatArrayOf(-14f, -12f, 7f), floatArrayOf(13f, 4f, 5f), floatArrayOf(-4f, 14f, 4f), floatArrayOf(17f, -19f, 4f))) { x.beginPath(); x.arc(A, B, r, 0f, TAU)
    x.fillStyle = "#2f0a80"; x.fill() }; x.restore() } else framed(x, who, Z * (1f + 0.03f * max(0f, sin(v / 170f))), c); x.restore() }; if (f > 0f && f < 1f) { val X = mix(215f, 16f, f * f); val Y = mix(-92f, -14f, f * f); x.save()
    x.translate(X, Y); x.rotate(-0.37f); val g = x.createLinearGradient(0f, 0f, 96f, 0f); g.addColorStop(0f, "#fff3b8"); g.addColorStop(0.3f, "#ff9a3d"); g.addColorStop(1f, "rgba(255,80,60,0)"); x.fillStyle = g; x.beginPath()
    x.moveTo(0f, -9f); x.quadraticCurveTo(50f, -7f, 96f, 0f); x.quadraticCurveTo(50f, 7f, 0f, 9f); x.closePath(); x.fill(); x.beginPath(); x.arc(0f, 0f, 9.5f, 0f, TAU); x.fillStyle = "#fff6d8"; x.fill(); x.lineWidth = 2.5f
    x.strokeStyle = "#ff8a2b"; x.stroke(); x.restore() }; if (after > 0f) { burst(x, after / 520f, "#ffd7a0", 16f, 60f); val r = after / 620f; if (r < 1f) { x.save(); x.globalAlpha *= 1f - r; x.lineWidth = 5f * (1f - r) + 0.6f
    x.strokeStyle = "#fff"; x.beginPath(); x.ellipse(0f, 2f, 30f + out(r) * 150f, 10f + out(r) * 46f, 0f, 0f, TAU); x.stroke(); x.restore() }; if (after < 110f) { x.save(); x.globalAlpha *= 1f - after / 110f; hp(x, Z * 1.15f)
    x.fillStyle = "#fff"; x.fill(); x.restore() } }; front(true); moons(true) }

/** 15,000: the pop-up freezes over, the heart is locked in ice and breaks out. */
private fun frozen(x: Easel, u: Float, v: Float, who: Place) { val c = TC[3]; val br = 2500f; val grow = cl((u - 150f) / 900f)
    fun spike(X: Float, h: Float, w: Float, lean: Float) { x.save(); x.translate(X, 48f); x.rotate(lean); x.beginPath(); x.moveTo(-w, 2f); x.lineTo(-w * 0.65f, -h * 0.7f); x.lineTo(0f, -h); x.lineTo(w * 0.65f, -h * 0.7f)
    x.lineTo(w, 2f); x.closePath(); val g = x.createLinearGradient(-w, 0f, w, 0f); ICE[3].forEachIndexed { i, q -> g.addColorStop(i / 2f, q) }; x.fillStyle = g; x.fill(); x.lineWidth = 1.2f; x.strokeStyle = "#fff"; x.stroke()
    x.restore() }
    val melt = 1f - cl((v - 1700f) / 900f); for (i in 0 until 26) { val X = -141f + i * 11.3f; val e = 1f - abs(X) / 145f; val k = back(cl((grow * 1.35f - e) * 3.2f)) * melt
    if (k > 0f && abs(X) > 30f) spike(X + P[i].x * 5f, (12f + P[i].z * 20f + (if (i % 3 != 0) 0f else 10f)) * k, 4.6f + P[i].r * 2.6f, P[i].x * 0.5f) }; P.forEachIndexed { i, p -> val q = (u / 1500f + p.r) % 1f
    val X = p.x * 320f + sin(q * 6f + p.w) * 16f - (if (u < br) q * 50f else 0f); val Y = mix(-62f, 96f, q); x.save(); x.globalAlpha *= sin(q * PIF) * cl(u / 400f); sparkle(x, X, Y, 1.6f + p.z * 2.6f); x.restore() }
    if (v < 0f) { val p = back(cl((u - 520f) / 360f)); val knock = floatArrayOf(1500f, 1850f, 2180f).filter { a -> u >= a }; val l = if (knock.size != 0) u - knock[knock.size - 1] else 999f
    val sh = if (l < 170f) sin(l / 13f) * 4f * (1f - l / 170f) else 0f; if (p > 0f) { x.save(); x.translate(sh, 0f); x.scale(p, p)
    body(x, Z * 0.8f, if (u < 1150f) listOf("#ff9db3", "#fe2c55", "#c40d3a") else listOf("#c9e2ff", "#6d9be0", "#345fae")); val b = back(cl((u - 1000f) / 360f)); if (b > 0f) { x.scale(b, b)
    fun o() { x.beginPath(); arrayOf(floatArrayOf(-14f, -53f), floatArrayOf(17f, -51f), floatArrayOf(43f, -27f), floatArrayOf(46f, 8f), floatArrayOf(28f, 37f), floatArrayOf(-3f, 45f), floatArrayOf(-33f, 35f), floatArrayOf(-46f, 6f), floatArrayOf(-41f, -29f)).forEachIndexed { i, (A, B) -> x.lineTo(A, B) }
    x.closePath() }
    x.lineJoin = "round"; o(); val g = x.createLinearGradient(-40f, -50f, 40f, 45f); g.addColorStop(0f, "rgba(255,255,255,.72)"); g.addColorStop(0.4f, "rgba(150,226,255,.42)"); g.addColorStop(1f, "rgba(60,160,225,.62)")
    x.fillStyle = g; x.fill(); x.lineWidth = 2.6f; x.strokeStyle = "#fff"; x.stroke(); x.lineWidth = 1.3f; x.strokeStyle = "rgba(255,255,255,.75)"
    for ((A, B, C, E) in arrayOf(floatArrayOf(-14f, -53f, -24f, -22f), floatArrayOf(-24f, -22f, -41f, -29f), floatArrayOf(-24f, -22f, -46f, 6f), floatArrayOf(17f, -51f, 26f, -20f), floatArrayOf(26f, -20f, 43f, -27f), floatArrayOf(26f, -20f, 46f, 8f), floatArrayOf(28f, 37f, 20f, 20f), floatArrayOf(-33f, 35f, -24f, 18f))) { x.beginPath()
    x.moveTo(A, B); x.lineTo(C, E); x.stroke() }; x.lineWidth = 2.2f; x.strokeStyle = "#0d5fa6"; x.lineCap = "round"
    val CR = arrayOf(arrayOf(floatArrayOf(17f, -51f), floatArrayOf(8f, -34f), floatArrayOf(14f, -20f), floatArrayOf(3f, -8f)), arrayOf(floatArrayOf(-46f, 6f), floatArrayOf(-29f, 2f), floatArrayOf(-20f, 12f), floatArrayOf(3f, -8f), floatArrayOf(22f, 2f), floatArrayOf(46f, 8f)), arrayOf(floatArrayOf(3f, -8f), floatArrayOf(-6f, 10f), floatArrayOf(2f, 24f), floatArrayOf(-3f, 45f), floatArrayOf(3f, -8f), floatArrayOf(-12f, -24f), floatArrayOf(-14f, -53f)))
    knock.forEachIndexed { i, _ -> x.beginPath(); CR[i].forEachIndexed { j, (A, B) -> x.lineTo(A, B) }; x.stroke() } }; x.restore(); for (a in knock) burst(x, (u - a) / 300f, "#e6fbff", 9f, 22f) }; return }
    rays(x, v, 0.7f * (1f - cl((v - 2200f) / 700f))); x.save(); x.scale(1.42f, 1.42f); x.globalAlpha *= 1f; shards(x, back(cl(v / 320f)), v); x.restore()
    framed(x, who, Z * back(cl((v + 120f) / 340f)) * (1f + 0.03f * max(0f, sin(v / 165f))), c); if (v < 130f) { x.save(); x.globalAlpha *= 1f - v / 130f; x.beginPath(); x.arc(0f, 0f, 58f, 0f, TAU); x.fillStyle = "#fff"; x.fill()
    x.restore() }; P.forEachIndexed { i, p -> if (i >= 26) return@forEachIndexed; val q = v / 1150f; if (q >= 1f) return@forEachIndexed; val d = 30f + out(q) * (80f + p.z * 85f); x.save()
    x.translate(cos(p.a) * d * 1.3f, sin(p.a) * d * 0.62f + q * q * 60f); x.rotate(p.w + q * 7f * (if (p.x > 0f) 1f else -1f)); x.globalAlpha *= 1f - q * q; val z = 6f + p.r * 9f; x.beginPath(); x.moveTo(0f, -z)
    x.lineTo(z * 0.75f, z * 0.4f); x.lineTo(-z * 0.5f, z * 0.7f); x.closePath(); x.fillStyle = if (i % 2 != 0) "#bdefff" else "#7fd9ff"; x.fill(); x.lineWidth = 1.2f; x.strokeStyle = "#fff"; x.stroke(); x.restore() }
    burst(x, v / 480f, "#e6fbff", 20f, 60f) }

/** 20,000: embers gather, a bird of fire opens its wings. */
private fun phoenix(x: Easel, u: Float, v: Float, who: Place) { val c = TC[4]; val rise = cl((u - 200f) / 900f); for (i in 0 until 34) { val p = P[i]; val q = (u / 1100f + p.r) % 1f; val swirl = u < 1250f; x.save()
    val X = if (swirl) mix(p.x * 290f, sin(q * 7f + p.w) * 16f, q) else p.x * 280f + sin(q * 6f + p.w) * 8f; val Y = if (swirl) mix(52f, -4f, q) else mix(-54f, 70f, q); x.globalAlpha *= sin(q * PIF) * cl(u / 300f); x.beginPath()
    x.arc(X, Y, 1.3f + p.z * 2f, 0f, TAU); x.fillStyle = listOf("#ffd45e", "#ff7a1f", "#fff3a8")[i % 3]; x.shadowColor = "#ff7a1f"; x.shadowBlur = 6f; x.fill(); x.restore() }; val open = back(cl((u - 1250f) / 560f))
    val beat = if (u > 1250f) sin((u - 1250f) / (if (v > 0f) 300f else 170f)) * (if (v > 0f) 0.07f else 0.16f) else 0f; val up = if (u > 1250f) -max(0f, sin(cl((u - 1250f) / 760f) * PIF)) * 9f else 0f
    if (open > 0f) { val g = x.createRadialGradient(0f, 0f, 8f, 0f, 0f, 120f); g.addColorStop(0f, "rgba(255,150,40,.6)"); g.addColorStop(1f, "rgba(255,60,30,0)"); x.save(); x.globalAlpha *= cl(open); x.scale(1.45f, 0.85f)
    x.fillStyle = g; x.fillRect(-120f, -120f, 240f, 240f); x.restore() }; x.translate(0f, up); if (v > 0f) rays(x, v, 0.55f * (1f - cl((v - 2400f) / 700f)))
    if (open > 0f) { for ((a, l) in arrayOf(floatArrayOf(1.2f, 56f), floatArrayOf(1.94f, 56f), floatArrayOf(1.57f, 66f))) { x.save(); x.translate(0f, 20f)
    feather(x, a + sin(u / 210f) * 0.06f, l * open * mix(1f, 0.5f, cl(v / 260f)), 8f, listOf("#ffd45e", "#ff5a2b", "#8a1f8f")); x.restore() }; for (d in floatArrayOf(-1f, 1f)) bigWing(x, d, open, beat) }
    val s = back(cl((u - 420f) / 700f)); if (s <= 0f) return; x.save(); x.scale(max(0.02f, s), max(0.02f, s)); x.save(); x.scale(1.32f, 1.2f); flames(x, u, if (v > 0f) 0.72f else mix(0.6f, 1.05f, rise)); x.restore()
    if (v < 0f) { val w = cl((u - 1900f) / 400f); body(x, Z * (1f + 0.12f * w + sin(u / 24f) * 0.02f * w), c) } else framed(x, who, Z * (1f + 0.03f * max(0f, sin(v / 165f))), listOf("#fff0b0", "#ffb01f", "#d42a1f")); x.restore()
    if (v > 0f) { if (v < 140f) { x.save(); x.globalAlpha *= 1f - v / 140f; hp(x, Z * 1.2f); x.fillStyle = "#fff"; x.fill(); x.restore() }; burst(x, v / 520f, "#fff3a8", 18f, 70f); burst(x, (v - 110f) / 560f, "#ff7a1f", 22f, 95f) } }


internal class BigFilm(step: Step) : Film(step.length.toFloat(), HEIGHT, 106f, AT[step.tier - 1] + 1_500, listOf(step.who)) {
    private val who = step.who; private val n = step.taps.toFloat(); private val tier = step.tier; private val LEN = len; private val AT = BigFilm.AT[tier - 1]
    private fun act(x: Easel, u: Float, v: Float) = when (tier) { 1 -> locket(x, u, v, who); 2 -> planet(x, u, v, who); 3 -> frozen(x, u, v, who); else -> phoenix(x, u, v, who) }
    private fun ribbonAt(x: Easel, s: String, p: Float, c: List<String>) { x.save(); x.translate(0f, CARD.y - 104f); ribbon(x, s, p, c); x.restore() }
    override fun draw(x: Easel, t: Float) { val seen = cl(t / 200f) * cl((LEN - t) / 260f); if (seen <= 0f) return; val u = t - 120f; val v = u - AT; val m = CARD.y + CARD.h / 2f - 1f; lv = tier; x.save(); x.globalAlpha = seen
        x.shade(CX, CY, 96f, "16,6,20", 0.5f)
        fun scene() { x.save(); x.translate(CX, CY); if (u > 0f) act(x, u, v); x.restore() }
        fun card() { x.glass(CARD.x, CARD.y, CARD.w, CARD.h, 16f, RIMS[tier]); x.save(); x.beginPath(); x.roundRect(CARD.x, CARD.y, CARD.w, CARD.h, 16f); x.clip(); val q = x.createLinearGradient(CARD.x, 0f, CARD.x + CARD.w, 0f)
        q.addColorStop(0f, TC[tier][1] + "70"); q.addColorStop(0.5f, TC[tier][2] + "44"); q.addColorStop(1f, TC[tier][1] + "70"); x.fillStyle = q; x.fillRect(CARD.x, CARD.y, CARD.w, CARD.h); x.restore(); runner(x, t, CARD, 15f) }
        fun words() { val live = 1f - cl(v / 140f); val done = cl((v - 60f) / 220f); if (live > 0f) { x.save(); x.globalAlpha *= live; x.face(who, CARD.x + 23f, m + 1f, 14f, RIMS[tier])
        word(x, who.name, CARD.x + 46f, m + 1f, "700 15px", "#fff", "left", 130f); val w = word(x, fmt(mix(n - 400f, n, cl(u / AT))), CARD.x + CARD.w - 14f, m + 1f, "800 21px", "#fff", "right")
        heart(x, CARD.x + CARD.w - 27f - w, m + 1f, 7.5f, "#fff"); heart(x, CARD.x + CARD.w - 27f - w, m + 1f, 6f, "#fe2c55"); x.restore() }; if (done > 0f) { x.save(); x.globalAlpha *= done
        word(x, who.name, CX, m - 8f, "700 15px", "#fff", "center", 282f); word(x, fmt(n) + " taps in this LIVE", CX, m + 9.5f, "600 12px", TC[tier][0], "center"); x.restore() }
        if (v > 40f) ribbonAt(x, fmt(n) + " TAPS!", 0.7f + 0.3f * back(cl((v - 40f) / 280f)), RIB[tier]) }
        card(); scene(); words(); x.restore() }
    companion object { const val HEIGHT = 182f; /** When the person can be seen. */ private val AT = floatArrayOf(2_620f, 2_350f, 2_500f, 2_300f) }
}
