package app.liverelay.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.app.AppCore
import app.liverelay.core.app.Look
import app.liverelay.core.donations.DonationMedia

/** Colours from docs/UI_UX_SPEC.md §1: the light "Frost" design, and a dark version of it for a dark room. */
object C {
    /** Set by [LrTheme] from the user's setting. */
    var dark by mutableStateOf(false)
    private fun c(light: Long, night: Long) = Color(if (dark) night else light)
    /** About the colour of the ice, for what cannot be glass: the frame of a window. */ val bg get() = c(0xFFF1F6FF, 0xFF0B1220); /** What cannot be glass on it. */ val surface get() = c(0xFFF6F9FF, 0xFF141C2E); /** Squares behind icons, the track of a segmented control. */ val surface2 get() = c(0xFFDFEAFF, 0xFF24304E)
    /** Windows and menus above a page. */ val raised get() = c(0xFFFAFCFF, 0xFF18213A); val border get() = c(0xFFCBDBF8, 0xFF33415F); val field get() = c(0xFFC4D3EC, 0xFF3A4A70); val line get() = c(0xFFD5E1F6, 0xFF2A3653)
    val text get() = c(0xFF0A1738, 0xFFF1F5FF); val muted get() = c(0xFF4B5D7B, 0xFFA3B1CC)
    /** Filled buttons and marks; [link] is the same blue for words and icons. */ val accent get() = c(0xFF1056EE, 0xFF2D68EE); val onAccent get() = Color.White; val link get() = c(0xFF064BDA, 0xFF8FB6FF)
    /** Ordinary buttons. */ val tonal get() = c(0xFFE4EDFF, 0xFF263657); /** Where you are, and the player whose turn it is. */ val selected get() = c(0xFFDDE9FF, 0xFF22345C)
    val off get() = c(0xFFEDF0F7, 0xFF1A2236); val offText get() = c(0xFF6B7A94, 0xFF74819C); val switchOff get() = c(0xFFAAB6CB, 0xFF46546F)
    val warn get() = c(0xFF86490C, 0xFFF3C46F); val warnBg get() = c(0xFFFFF3D9, 0xFF362A16); val error get() = c(0xFFB01B3A, 0xFFFF9DAB); val errorBg get() = c(0xFFFFE6EC, 0xFF43202B)
    val info get() = c(0xFF3F51B2, 0xFFB3BFFF); val infoBg get() = c(0xFFE9F2FF, 0xFF172544); val gold get() = c(0xFFE3A92B, 0xFFE8B64A)
    // Marks in charts, checked for colour blindness; a legend always says the same in words.
    val local get() = c(0xFF1459FA, 0xFF2B62E8); val peer get() = c(0xFF859FFF, 0xFF8C94EB); val gap get() = c(0xFFF0475A, 0xFFEC4C5C); val lifted get() = c(0xFF6E9BFF, 0xFF8FB6FF)
    val heroFrom get() = c(0xFFEDF4FF, 0xFF182542); val heroTo get() = c(0xFFE2ECFF, 0xFF1C2C52); val heroLine get() = c(0xFFC8D9F5, 0xFF33456F); val ring get() = Color.White.copy(alpha = if (dark) 0.05f else 0.62f)
    /** Background and letter of a person without a picture. */
    fun person(name: String): Pair<Color, Color> { val i = (name.hashCode() and 0x7FFFFFFF) % 6; return if (dark) NIGHT[i] else DAY[i] }
    private val DAY = listOf(0xFFD7E8FF to 0xFF1344AA, 0xFFB4CCFF to 0xFF123C99, 0xFFFFD29F to 0xFF5B3A0C, 0xFFF8DBEC to 0xFF7A2354, 0xFFD9E2FF to 0xFF2C3F9E, 0xFFE4DAFF to 0xFF4B2E91).map { Color(it.first) to Color(it.second) }
    private val NIGHT = listOf(0xFF1D3A66 to 0xFFCFE2FF, 0xFF27468A to 0xFFDCE7FF, 0xFF5E4220 to 0xFFFFE0B8, 0xFF5B2A47 to 0xFFFFD7EC, 0xFF2D3A78 to 0xFFDDE4FF, 0xFF43326E to 0xFFE9E0FF).map { Color(it.first) to Color(it.second) }
}

/** What only the platform can do for a screen. */
interface UiHost {
    val isPhone: Boolean
    suspend fun openFile(title: String): Pair<String, ByteArray>?
    /** Returns where the file went, or null when the user cancelled. */
    suspend fun saveFile(name: String, bytes: ByteArray): String?
    /** Lets the user choose a sound file. Returns its name and a file the app can read, or null when cancelled. */
    suspend fun pickSound(): Pair<String, java.io.File>?
    /** Opens an address in the browser of this device. Only https. */
    fun openLink(url: String) {}
    /** Lets the user choose a picture or an animated GIF. */
    suspend fun pickPicture(): Pair<String, java.io.File>? = null
    /** Draws a picture that may move. [name] stands for what [load] reads, which happens once and not on the thread that draws. */
    @Composable fun Moving(name: String, load: () -> ByteArray?, modifier: Modifier)
    /** Plays a video and says when it is over, with a reason when it could not be played. */
    @Composable fun Video(media: DonationMedia, volume: Int, ended: (String?) -> Unit, modifier: Modifier) { LaunchedEffect(media) { ended("not possible on this device") } }
    val popups: PopupHost
    /** A program for the graphics chip, written in the language that Android and Skia share. Null: not on this device, so the glass is painted. */
    fun lens(program: String): Lens? = null
    /** Reads a QR code with the camera; null on platforms without one or when cancelled. */
    suspend fun scanCode(): String?
    fun copy(text: String)
    fun decodeImage(bytes: ByteArray): ImageBitmap?
    /** QR code as rows of dark modules. */
    fun qr(text: String): Array<BooleanArray>
}

/** What the settings need to know about the pop-ups of this device. */
interface PopupHost {
    /** False while the system does not let LiveRelay draw above other apps. */
    val allowed: Boolean
    /** Opens the system setting for it. */
    fun askPermission()
    /** The system shows a list of apps instead of the switch itself. */
    val opensList: Boolean get() = false
    /** The system may refuse the switch ("App was denied access") until restricted settings are allowed in the app info. */
    val mayRefuse: Boolean get() = false
    fun openAppInfo() {}
    /** Whether the system can be asked to put the switch for comments into its quick settings. */
    val mayAddTile: Boolean get() = false
    fun addTile() {}
    /** A screen that can be turned keeps a place for each way of holding it. */
    val turns: Boolean
    /** The least see-through a pop-up may be, in percent. */
    val maxOpacity: Int
}

val LocalApp = staticCompositionLocalOf<AppCore> { error("no app") }
val LocalHost = staticCompositionLocalOf<UiHost> { error("no host") }
/** A scroll bar for long lists; a phone needs none. */
val LocalBar = staticCompositionLocalOf<@Composable (ScrollableState, Modifier) -> Unit> { { _, _ -> } }
/** The corners of a card and of a button. */
val cardRadius: Dp @Composable get() = if (LocalHost.current.isPhone) 24.dp else 20.dp
val dropRadius: Dp @Composable get() = if (LocalHost.current.isPhone) 22.dp else 19.dp
/** Room between the edge of a page and what is on it. */
val edge: Dp @Composable get() = if (LocalHost.current.isPhone) 18.dp else 24.dp

/** [background] is off for the pop-ups, which are drawn on nothing. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun LrTheme(app: AppCore, host: UiHost, background: Boolean = true, content: @Composable () -> Unit) {
    val settings by app.settings.collectAsState(); val dark = when (settings.look) { Look.LIGHT -> false; Look.DARK -> true; Look.AUTO -> isSystemInDarkTheme() }
    Snapshot.withoutReadObservation { if (C.dark != dark) C.dark = dark }
    val phone = host.isPhone; fun r(d: Int) = RoundedCornerShape(d.dp)
    fun t(size: Double, line: Int, w: FontWeight = FontWeight.Normal, tight: Double = 0.0) = TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = w, letterSpacing = tight.sp, fontFeatureSettings = "tnum")
    val bold = FontWeight.Bold; val semi = FontWeight.SemiBold; val medium = FontWeight.Medium
    val base = if (dark) darkColorScheme() else lightColorScheme(); val lens = host.lens((if (dark) Ice.NIGHT else Ice.DAY).program)
    // A mouse is more exact than a finger: rows on the PC may be closer together.
    CompositionLocalProvider(LocalApp provides app, LocalHost provides host, LocalLens provides lens, LocalMinimumInteractiveComponentSize provides if (phone) 48.dp else 36.dp) {
        MaterialTheme(
            colorScheme = base.copy(
                primary = C.accent, onPrimary = C.onAccent, primaryContainer = C.selected, onPrimaryContainer = C.text, secondary = C.accent, onSecondary = C.onAccent, secondaryContainer = C.selected, onSecondaryContainer = C.link,
                tertiary = C.info, background = C.bg, onBackground = C.text, surface = C.bg, onSurface = C.text, surfaceVariant = C.surface2, onSurfaceVariant = C.muted, surfaceContainerLowest = C.bg, surfaceContainerLow = C.surface,
                surfaceContainer = C.surface, surfaceContainerHigh = C.raised, surfaceContainerHighest = C.surface2, inverseSurface = C.text, inverseOnSurface = C.bg, outline = C.field, outlineVariant = C.border, error = C.error, onError = C.bg, errorContainer = C.errorBg, onErrorContainer = C.error,
                surfaceTint = Color.Transparent, scrim = Color(0xFF0A1738),
            ),
            shapes = if (phone) Shapes(r(12), r(16), r(20), r(24), r(30)) else Shapes(r(10), r(13), r(16), r(20), r(26)),
            typography = Typography(
                displaySmall = t(30.0, 36, bold, -0.6), headlineSmall = t(23.0, 30, bold, -0.5), titleLarge = t(21.0, 27, bold, -0.4), titleMedium = t(18.0, 24, bold, -0.3), titleSmall = t(15.0, 20, semi),
                bodyLarge = t(16.0, 22), bodyMedium = t(14.0, 20), bodySmall = t(13.0, 18), labelLarge = t(14.0, 20, semi), labelMedium = t(13.0, 18, medium), labelSmall = t(11.5, 15, medium),
            ),
        ) { if (background) Surface(Modifier.ice(lens), color = Color.Transparent, contentColor = C.text, content = content) else CompositionLocalProvider(LocalContentColor provides C.text, content = content) }
    }
}
