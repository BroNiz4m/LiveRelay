package app.liverelay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.rememberTextMeasurer
import app.liverelay.core.alerts.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A short film that belongs to a pop-up: [len] milliseconds, [height] units high from the top of the drawing. The pop-up
 * itself begins at [card], stands between 230 and 530 and is 300 units wide; what flies may leave it at both sides. The
 * other pop-ups begin [box] units below its top. [result]: a moment at which everything can be read, for whoever has switched animations off.
 */
internal abstract class Film(val len: Float, val height: Float, val card: Float, val result: Float, /** Whose pictures it needs. */ val people: List<Place>, val box: Float = height) {
    /** The picture at [t] milliseconds. */
    abstract fun draw(x: Easel, t: Float)
}
internal fun film(s: Show): Film? = when (s) { is Duel -> null; is Lead -> TapFilm(Race(s)); is Step -> if (s.large) BigFilm(s) else StepFilm(s); is GoalShow -> GoalFilm(s) }
/** How high a pop-up is that shows a film, in units, and how far down it needs the screen. */
internal fun filmHeight(s: Show): Pair<Float, Float> = when (s) { is Duel -> 0f to 0f; is Lead -> TapFilm.HEIGHT to TapFilm.HEIGHT; is Step -> if (s.large) BigFilm.HEIGHT to BigFilm.HEIGHT else StepFilm.BOX to StepFilm.HEIGHT; is GoalShow -> if (s.reached) GoalFilm.HEIGHT to GoalFilm.HEIGHT else GoalFilm.BOX to GoalFilm.BOX }

@Composable internal fun rememberEasel(faces: Map<String, ImageBitmap?> = emptyMap(), gift: ImageBitmap? = null): Easel { val pen = rememberTextMeasurer(64); val style = MaterialTheme.typography.bodyLarge; val smoke = LocalSmoke.current
    return remember(pen, style) { Easel(pen, style) }.also { it.show(faces, gift); it.smoke = smoke } }
/** In the units of the films, with the left edge of the pop-up at the left edge of this. */
internal fun DrawScope.units(e: Easel, down: Float = 0f, paint: Easel.() -> Unit) { val k = size.width / 300; withTransform({ scale(k, k, Offset.Zero); translate(-230f, down) }) { e.draw(this, paint) } }

/** So long it waits for the pictures of the people. Those that come later take the place of the first letter. */
private const val PATIENCE = 400L
/** [still]: a fixed moment from 0 to 1, for pictures. */
@Composable internal fun FilmShow(c: AlertCard, still: Float? = null, modifier: Modifier = Modifier) { val s = c.show ?: return; val app = LocalApp.current; val phone = LocalHost.current.isPhone; val film = remember(s.kind, s.id) { film(s) } ?: return
    val faces = HashMap<String, ImageBitmap?>(); for (p in film.people) key(p.id) { faces[p.id] = picture(p.avatar) }; val ready = rememberUpdatedState(film.people.all { it.avatar == null || faces[it.id] != null }); val easel = rememberEasel(faces); val ms = remember(film) { mutableFloatStateOf(if (still != null) still * film.len else 0f) }
    if (film is GoalFilm && s is GoalShow) SideEffect { film.to = (s.goal - s.likes).toFloat() }
    if (still == null) LaunchedEffect(film) { withTimeoutOrNull(PATIENCE) { snapshotFlow { ready.value }.first { it } }
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) { ms.floatValue = film.result; delay(s.length); app.over(s); return@LaunchedEffect }
        // A phone may be busy with a game and the LIVE: thirty pictures a second, as in a video, also on a screen that could show 120.
        val begin = withFrameMillis { it }; var last = -100L; while (true) { val now = withFrameMillis { it } - begin; if (now >= film.len) break; if (now - last >= if (phone) 30 else 15) { ms.floatValue = now.toFloat(); last = now } }
        ms.floatValue = film.len; app.over(s) }
    Canvas(modifier.fillMaxWidth().aspectRatio(300 / film.box)) { val t = ms.floatValue; if (t < film.len) units(easel) { film.draw(this, t); if (c.simulated) test(film.card) } } }
/** Says that it is no real one. */
private fun Easel.test(y: Float) { beginPath(); roundRect(234f, y - 17, 31f, 14f, 5f); fillStyle = "rgba(24,33,63,.75)"; fill(); font = "600 10px"; textAlign = "center"; fillStyle = "#fff"; fillText("Test", 249.5f, y - 10) }
