package app.liverelay.ui

import androidx.compose.ui.graphics.ImageBitmap
import app.liverelay.core.alerts.*
import kotlin.math.*

/*
 * The heart of the taps. It fills with every tap; a white line is the record of the one before; when the heart is full it
 * bursts, and whoever tapped the most looks out of it. All times are milliseconds.
 */

/** A race for the place of the top tapper. Without [rival] it is the first one of the LIVE. */
internal class Race(s: Lead) {
    val who = s.who; val rival = s.rival; val from = s.from.toFloat(); val to = s.who.value.toFloat(); val a = "${short(s.who.name)} has ${taps(s.who.value)}"; val b = s.rival?.let { "${short(it.name)} needs ${taps(s.needs)} to win it back" } ?: "Can you tap more?"
    val line = rival?.value?.toFloat() ?: 0f; /** The record of the one before is reached. */ val pass = if (rival == null) 0f else 2_350f; /** The heart is full. */ val burst = if (rival == null) 2_150f else 2_850f; val len = s.length.toFloat()
    val during = if (rival == null) "TAP TAP TAP" else "TOP TAPPER BATTLE"; val after = if (s.first) "FIRST TOP TAPPER" else "NEW TOP TAPPER"
    /** When the finger comes down: faster and faster. */ val at: FloatArray = ArrayList<Float>().apply { var t = 520f; var d = 235f; while (t < burst - 60) { add(t); t += d; d = max(92f, d * 0.9f) } }.toFloatArray()
}
private fun taps(n: Long) = if (n == 1L) "1 tap" else "${Fmt.n(n)} taps"; /** Of a long name the beginning is enough: what follows says more. */ private fun short(n: String) = if (n.length <= 15) n else n.take(14).trimEnd() + "…"
private const val CX = 380f; private const val CY = 58f; private const val Z = 37f; private val CARD = Box4(230f, 104f, 300f, 46f); private const val ROSE = "#ff6e8e"
private val DICE = Dice(41); private val FLY = List(34) { Dot(a = DICE.roll() * TAU, v = 70 + DICE.roll() * 95, z = 3.5f + DICE.roll() * 6, w = DICE.roll() * 7, c = listOf("#fe2c55", "#ff6e8e", "#ffb3c2", "#fff")[(DICE.roll() * 4).toInt()]) }
private val UP = List(40) { Dot(x = (DICE.roll() - 0.5f) * 56, s = (DICE.roll() - 0.5f) * 34, z = 4 + DICE.roll() * 4, w = DICE.roll() * 7) }; private val BUB = List(9) { Dot(x = (DICE.roll() - 0.5f) * 1.5f, at = DICE.roll(), z = 1 + DICE.roll() * 2.2f) }

/** How full it is, 0 to 1. The line of the one before stands at 0.7. */
private const val LINE = 0.7f
private fun level(s: Race, t: Float): Float { val u = cl((t - 520f) / ((if (s.pass != 0f) s.pass else s.burst) - 520f)); if (s.pass == 0f) return mix(0.03f, 1f, u * u * 0.35f + u * 0.65f)
    return if (t < s.pass) mix(0.16f, LINE, u * u * 0.3f + u * 0.7f) else mix(LINE, 1f, cl((t - s.pass) / (s.burst - s.pass))) }
private fun taps(s: Race, t: Float): Float { if (t >= s.burst) return s.to; val u = cl((t - 520f) / ((if (s.pass != 0f) s.pass else s.burst) - 520f))
    return if (s.pass != 0f) if (t < s.pass) mix(s.from, s.line, u) else mix(s.line, s.to, cl((t - s.pass) / (s.burst - s.pass))) else mix(s.from, s.to, u) }
private fun Y(l: Float) = Z * (0.94f - 1.92f * l)
private fun hand(x: Easel, X: Float, Y0: Float, press: Float, cuff: String) { x.save(); x.translate(X + press * (-3f), Y0 + press * (-4f)); x.rotate(-0.5f); x.scale(1.02f - 0.05f * press, 1.02f - 0.05f * press)
    fun shape() { x.beginPath(); x.moveTo(-4.6f, 4.6f); x.arc(0f, 4.6f, 4.6f, PIF, 0f); x.lineTo(4.6f, 17.5f); x.quadraticCurveTo(8f, 15.4f, 10.6f, 17.8f); x.quadraticCurveTo(14f, 16.6f, 16f, 19.6f)
    x.quadraticCurveTo(20.2f, 18.8f, 20.6f, 23.6f); x.lineTo(20.6f, 30f); x.quadraticCurveTo(20.6f, 39f, 13f, 40.6f); x.lineTo(1.5f, 40.6f); x.quadraticCurveTo(-3.6f, 39f, -7f, 33f); x.lineTo(-12.4f, 25.4f)
    x.quadraticCurveTo(-13.6f, 20.8f, -9f, 21.2f); x.lineTo(-4.6f, 25f); x.closePath() }
    fun sleeve() { x.beginPath(); x.roundRect(-3.5f, 39.5f, 20f, 8.5f, 3.2f) }
    x.lineJoin = "round"; x.save(); x.shadowColor = "rgba(0,0,0,.4)"; x.shadowBlur = 6f; x.shadowOffsetY = 2f; x.lineWidth = 6f; x.strokeStyle = "#fff"; sleeve(); x.stroke(); shape(); x.stroke(); x.restore(); x.lineWidth = 2.4f
    x.strokeStyle = "#1d2340"; sleeve(); x.stroke(); x.fillStyle = cuff; x.fill(); shape(); x.stroke(); val g = x.createLinearGradient(0f, 0f, 0f, 41f); g.addColorStop(0f, "#ffe2c6"); g.addColorStop(1f, "#f3b98c"); x.fillStyle = g
    x.fill(); x.lineWidth = 1.6f; x.lineCap = "round"; for ((a, b) in arrayOf(floatArrayOf(4.8f, 18.5f), floatArrayOf(10.6f, 18.8f), floatArrayOf(16f, 20.4f))) { x.beginPath(); x.moveTo(a, b); x.lineTo(a, b + 5f); x.stroke() }
    x.restore() }
/** What it is about, on a ribbon below the pop-up. */
internal fun ribbon(x: Easel, s: String, pop: Float, c: List<String> = listOf("#ff8aa5", "#fe2c55", "#e31748", "#a5123a", "#fff")) { x.save(); x.translate(CX, CARD.y + CARD.h + 3f); x.scale(pop, pop); x.font = "800 11.5px"
    x.letterSpacing = 0.6f; val w = x.measureText(s).width / 2f + 13f; val h = 18f; val e = 11f; x.shadowColor = "rgba(8,18,45,.45)"; x.shadowBlur = 8f; x.shadowOffsetY = 2f; for (d in floatArrayOf(-1f, 1f)) { x.beginPath()
    x.moveTo(d * (w - 4f), -h / 2f + 4f); x.lineTo(d * (w + e), -h / 2f + 4f); x.lineTo(d * (w + e * 0.55f), 4f); x.lineTo(d * (w + e), h / 2f + 4f); x.lineTo(d * (w - 4f), h / 2f + 4f); x.closePath(); x.fillStyle = c[3]; x.fill() }
    val g = x.createLinearGradient(0f, -h / 2f, 0f, h / 2f); g.addColorStop(0f, c[0]); g.addColorStop(0.5f, c[1]); g.addColorStop(1f, c[2]); x.beginPath(); x.roundRect(-w, -h / 2f, w * 2f, h, 4f); x.fillStyle = g; x.fill()
    x.shadowBlur = 0f; x.lineWidth = 1.4f; x.strokeStyle = "rgba(255,255,255,.9)"; x.stroke(); x.fillStyle = c[4]; x.textAlign = "center"; x.fillText(s, 0.4f, 0.8f); x.restore() }
/** The empty heart of clear glass and what is in it. */
private fun vessel(x: Easel, s: Race, t: Float, z: Float) { val l = level(s, t); val top = Y(l) * z / Z; x.save(); x.save(); x.shadowColor = "rgba(0,0,0,.4)"; x.shadowBlur = 12f; x.shadowOffsetY = 4f; hp(x, z)
    x.fillStyle = "rgba(28,8,16,.36)"; x.fill(); x.restore(); x.save(); hp(x, z); x.clip()
    fun w(o: Float, h: Float, c: Any) { x.beginPath(); x.moveTo(-z * 1.2f, z * 1.1f); var i = -z * 1.2f; while (i <= z * 1.2f) { x.lineTo(i, top + h + sin(i / 11f + t / 150f + o) * 2.6f * (if (l < 0.98f) 1f else 0f)); i += 3f }
    x.lineTo(z * 1.2f, z * 1.1f); x.closePath(); x.fillStyle = c; x.fill() }
    w(2f, -3f, "rgba(255,170,190,.75)"); val g = x.createLinearGradient(0f, top, 0f, z); g.addColorStop(0f, "#ff5c80"); g.addColorStop(1f, "#d9103f"); w(0f, 0f, g); x.fillStyle = "rgba(255,255,255,.55)"
    for (b in BUB) { val u = (t / 900f + b.at) % 1f; val y = mix(z * 0.9f, top + 4f, u); if (y > top + 3f) { x.beginPath(); x.arc(b.x * z * 0.5f, y, b.z, 0f, TAU); x.fill() } }; x.restore(); x.save(); hp(x, z); x.clip()
    val q = x.createLinearGradient(0f, -z, 0f, z); q.addColorStop(0f, "rgba(255,255,255,.42)"); q.addColorStop(0.36f, "rgba(255,255,255,.05)"); q.addColorStop(1f, "rgba(255,255,255,.14)"); x.fillStyle = q
    x.fillRect(-z * 1.2f, -z * 1.2f, z * 2.4f, z * 2.4f); x.restore(); x.lineJoin = "round"; hp(x, z); x.lineWidth = 4.6f; x.strokeStyle = "#fff"; x.stroke(); x.lineWidth = 2f; x.strokeStyle = ROSE; x.stroke(); x.beginPath()
    x.ellipse(-z * 0.52f, -z * 0.55f, z * 0.2f, z * 0.11f, -0.7f, 0f, TAU); x.fillStyle = "rgba(255,255,255,.85)"; x.fill(); x.restore() }
/** The record of the one before: a line that breaks when it is passed. */
private fun mark(x: Easel, s: Race, t: Float) { if (s.rival == null) return; val y = Y(LINE); val a = t - s.pass; val seen = cl((t - 250f) / 200f); if (a < 0f) { x.save(); x.globalAlpha *= seen; x.setLineDash(5f, 3.5f)
    x.lineWidth = 2.2f; x.strokeStyle = "#fff"; x.beginPath(); x.moveTo(-Z * 1.02f, y); x.lineTo(Z * 1.12f, y); x.stroke(); x.restore(); x.save(); x.globalAlpha *= seen; x.face(s.rival, Z * 1.12f + 11f, y, 8.5f, "#fff"); x.restore()
    return }; val u = a / 620f; if (u >= 1f) return; x.save(); x.globalAlpha *= 1f - u * u; x.lineWidth = 2.2f; x.strokeStyle = "#fff"; for (d in floatArrayOf(-1f, 1f)) { x.save()
    x.translate(d * (Z * 0.55f + u * 16f), y + u * u * 44f - u * 8f); x.rotate(d * u * 1.3f); x.setLineDash(5f, 3.5f); x.beginPath(); x.moveTo(-Z * 0.5f, 0f); x.lineTo(Z * 0.5f, 0f); x.stroke(); x.restore() }; x.save()
    x.translate(Z * 1.12f + 11f + u * 26f, y + u * u * 54f - u * 14f); x.rotate(u * 2.4f); x.face(s.rival, 0f, 0f, 8.5f, "#b9bcc6", 1f); x.restore(); x.restore() }
internal fun wing(x: Easel, d: Float, flap: Float, c: List<String> = listOf("#ff9db3", "#ffd7e0", "#fff")) { x.save(); x.scale(d, 1f); x.translate(Z * 0.78f, -2f); x.rotate(-0.18f + flap); x.lineJoin = "round"
    for ((r, l, w) in arrayOf(floatArrayOf(0.55f, 20f, 6.5f), floatArrayOf(0.16f, 25f, 7f), floatArrayOf(-0.22f, 29f, 7.5f))) { x.save(); x.rotate(r); x.beginPath(); x.ellipse(l * 0.62f, 0f, l * 0.62f, w, 0f, 0f, TAU)
    x.lineWidth = 3.4f; x.strokeStyle = c[0]; x.stroke(); val g = x.createLinearGradient(0f, 0f, l * 1.2f, 0f); g.addColorStop(0f, c[1]); g.addColorStop(1f, c[2]); x.fillStyle = g; x.fill(); x.restore() }; x.restore() }
private fun winner(x: Easel, s: Race, u: Float, t: Float) { val p = back(cl(u / 340f)); val beat = 1f + 0.05f * max(0f, sin(t / 150f)) * cl((u - 400f) / 200f); val z = Z * 0.95f * p * beat; if (p <= 0f) return; x.save()
    x.translate(CX, CY); val open = back(cl((u - 160f) / 320f)); if (open > 0f) { x.save(); x.scale(open, open); for (d in floatArrayOf(-1f, 1f)) wing(x, d, sin(t / 130f) * 0.13f); x.restore() }; x.save()
    x.shadowColor = "rgba(0,0,0,.42)"; x.shadowBlur = 10f; x.shadowOffsetY = 3f; x.lineJoin = "round"; hp(x, z); x.lineWidth = 11f; x.strokeStyle = "#fff"; x.stroke(); x.restore(); hp(x, z); x.lineWidth = 7f
    x.strokeStyle = "#fe2c55"; x.stroke(); x.save(); hp(x, z); x.clip(); x.scale(p * beat, p * beat); x.face(s.who, 0f, -3f, Z * 1.12f, "#ffd1dc"); x.restore(); hp(x, z); x.lineWidth = 1.6f; x.strokeStyle = "rgba(255,255,255,.85)"
    x.stroke(); x.restore() }

internal class TapFilm(private val s: Race) : Film(s.len, HEIGHT, 104f, s.burst + 1_100, listOfNotNull(s.who, s.rival)) {
    companion object { const val HEIGHT = 175f }
override fun draw(x: Easel, t: Float) { val after = t - s.burst; val seen = cl(t / 200f) * cl((s.len - t) / 240f); if (seen <= 0f) return; x.save(); x.globalAlpha = seen; x.shade(CX, CY, 92f, "40,4,16", 0.55f)
        if (after > 0f && after < 2600f) { val q = cl(after / 200f) * cl((2600f - after) / 700f)
        x.save(); x.translate(CX, CY); x.rotate(after / 2600f); x.globalAlpha *= q * 0.55f; for (i in 0 until 12) { x.rotate(TAU / 12f); x.beginPath(); x.moveTo(0f, 0f); x.lineTo(-9f, -88f); x.lineTo(9f, -88f); x.closePath()
        val r = x.createLinearGradient(0f, 0f, 0f, -88f); r.addColorStop(0f, "#ffc4d2"); r.addColorStop(1f, "rgba(255,110,142,0)"); x.fillStyle = r; x.fill() }; x.restore() }; x.glass(CARD.x, CARD.y, CARD.w, CARD.h, 16f, ROSE)
        val m = CARD.y + CARD.h / 2f - 1f; val done = cl((after - 60f) / 200f); val live = 1f - cl(after / 140f); if (live > 0f) { x.save(); x.globalAlpha *= live; val n = taps(s, t); val won = !(s.rival == null) && t >= s.pass
        x.face(s.who, CARD.x + 23f, m + 1f, 14f, ROSE); word(x, s.who.name, CARD.x + 46f, m - 8f, "700 13.5px", "#fff", "left", if (s.rival != null) 96f else 230f)
        word(x, fmt(n) + " taps", CARD.x + 46f, m + 9f, "700 12px", if (won || s.rival == null) "#ff9db3" else "#ffe3e8")
        if (s.rival != null) { x.face(s.rival, CARD.x + CARD.w - 23f, m + 1f, 14f, if (won) "#9a9ca6" else "#fff", if (won) 1f else 0f)
        word(x, s.rival.name, CARD.x + CARD.w - 46f, m - 8f, "700 13.5px", if (won) "#c9ccd6" else "#fff", "right", 96f)
        word(x, fmt(s.line) + " taps", CARD.x + CARD.w - 46f, m + 9f, "700 12px", if (won) "#c9ccd6" else "#ffe3e8", "right") }; x.restore() }; if (done > 0f) { x.save(); x.globalAlpha *= done
        word(x, s.a, CX, m - 8f, "700 14.5px", "#fff", "center", 282f); word(x, s.b, CX, m + 9f, "600 12px", "#ffd9e1", "center", 282f); x.restore() }
        val pop = if (after > 60f) 0.82f + 0.18f * back(cl((after - 60f) / 240f)) else 0.82f + 0.18f * back(cl((t - 120f) / 240f)); ribbon(x, if (after > 60f) s.after else s.during, pop); var last = -1000000000f
        for (a in s.at) if (a <= t) last = a; val hit = t - last; val press = if (hit < 90f) 1f - hit / 90f else 0f; val zz = 0f; var next = 0f; for (a in s.at) if (next == 0f && a > t) next = a
        val near = if (next != 0f) cl(1f - (next - t) / 70f) else 0f; if (after < 130f) { val swell = cl((t - (s.burst - 260f)) / 260f); val d = back(cl(t / 420f))
        val z = Z * (1f - 0.1f * press + 0.16f * swell + sin(t / 22f) * 0.02f * swell) * (if (after > 0f) 1f + after / 130f * 0.4f else 1f); x.save(); x.translate(CX, CY - (1f - cl(t / 420f)) * 70f)
        x.globalAlpha *= if (after > 0f) 1f - after / 130f else 1f; x.scale((1f + 0.04f * press) * (0.5f + 0.5f * d), 0.5f + 0.5f * d); vessel(x, s, min(t, s.burst), z); mark(x, s, t); x.restore() }
        if (s.pass != 0f && t >= s.pass && t < s.pass + 260f) { x.save(); x.globalAlpha *= 1f - (t - s.pass) / 260f; x.translate(CX, CY); hp(x, Z * 1.02f); x.fillStyle = "#fff"; x.fill(); x.restore() }
        s.at.forEachIndexed { i, a -> val u = (t - a) / 780f; val p = UP[i % UP.size]
        if (u > 0f && u < 1f) heart(x, CX + p.x * 0.6f + p.s * u + sin(u * 6f + p.w) * 4f, CY - 20f - u * 62f, p.z * back(cl(u * 5f)), if (i % 3 != 0) "#ff6e8e" else "#ffc2cf", sin(u * 5f + p.w) * 0.3f, (1f - u * u) * cl(u * 8f))
        val r = (t - a) / 240f; if (r > 0f && r < 1f && t < s.burst) { x.save(); x.globalAlpha *= (1f - r) * 0.9f; x.lineWidth = 2.4f * (1f - r) + 0.4f; x.strokeStyle = "#fff"; x.beginPath()
        x.arc(CX + 13f, CY + 9f, 5f + r * 17f, 0f, TAU); x.stroke(); x.restore() } }; if (t > 330f && after < 0f) { val i = cl((t - 330f) / 190f); x.save(); x.globalAlpha *= i * cl(-after / 90f)
        hand(x, CX + 13f + (1f - i) * 50f + (1f - max(press, near)) * 7f, CY + 9f + (1f - i) * 40f + (1f - max(press, near)) * 9f, max(press, near), "#3d7bff"); x.restore() }; if (after > 0f) { val r = after / 420f
        if (r < 1f) { x.save(); x.globalAlpha *= 1f - r; x.lineWidth = 5f * (1f - r) + 0.5f; x.strokeStyle = "#ffd1dc"; x.translate(CX, CY); hp(x, Z * (1f + out(r) * 1.3f)); x.stroke(); x.restore() }; winner(x, s, after - 40f, t)
        for (f in FLY) { val u = after / 1250f; if (u >= 1f) break; val d = f.v * out(u); heart(x, CX + cos(f.a) * d * 1.25f, CY + sin(f.a) * d * 0.72f + u * u * 46f, f.z, f.c, f.w + u * 2f, 1f - u * u) }
        for (i in 0 until 14) { val a = after - 500f - i * 170; val u = a / 1100f; val p = UP[i + 12]
        if (u > 0f && u < 1f) heart(x, CX + (if (i % 2 != 0) 1f else -1f) * (46f + p.x * 0.5f) + sin(u * 6f + p.w) * 5f, CY + 30f - u * 78f, p.z * back(cl(u * 5f)), if (i % 3 != 0) "#ff6e8e" else "#ffc2cf", sin(u * 5f) * 0.3f, (1f - u * u) * cl(u * 8f)) } }
        x.restore() }
}
