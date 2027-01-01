package app.liverelay.android

import android.app.ApplicationExitInfo
import android.app.ActivityManager
import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import kotlin.math.roundToInt
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.liverelay.core.app.AppCore
import app.liverelay.core.app.Notice
import app.liverelay.core.donations.DonationMedia
import app.liverelay.ui.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*
import java.io.File

class MainActivity : ComponentActivity() {
    private var answer: CompletableDeferred<Any?>? = null
    private fun give(v: Any?) { answer?.complete(v); answer = null }
    private val open = registerForActivityResult(ActivityResultContracts.OpenDocument()) { give(it) }
    private val save = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { give(it) }
    private val scan = registerForActivityResult(ScanContract()) { give(it.contents) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { give(it) }
    @Suppress("UNCHECKED_CAST") private suspend fun <T> ask(start: () -> Unit): T? { give(null); val d = CompletableDeferred<Any?>(); answer = d; start(); return d.await() as T? }

    private val host = object : UiHost {
        override val isPhone = true
        override val popups by lazy { PhonePopups(applicationContext) }
        private fun nameOf(u: Uri) = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
        private fun read(u: Uri, max: Int): ByteArray = contentResolver.openInputStream(u)!!.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); require(o.size() <= max) { "The file is larger than ${max / 1048576} MB" } }; o.toByteArray() }
        override suspend fun openFile(title: String): Pair<String, ByteArray>? = ask<Uri> { open.launch(arrayOf("*/*")) }?.let { u -> withContext(Dispatchers.IO) { nameOf(u) to read(u, 100 * 1024 * 1024) } }
        override suspend fun saveFile(name: String, bytes: ByteArray): String? = ask<Uri> { save.launch(name) }?.let { u -> withContext(Dispatchers.IO) { contentResolver.openOutputStream(u, "wt")!!.use { it.write(bytes) }; nameOf(u) } }
        override suspend fun pickSound(): Pair<String, File>? = ask<Uri> { open.launch(arrayOf("audio/*", "video/*", "application/ogg")) }?.let { u -> withContext(Dispatchers.IO) {
            val f = File(cacheDir, "sound"); contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> val b = ByteArray(65536); var n = 0L; while (true) { val r = i.read(b); if (r < 0) break; n += r; require(n <= 20L * 1024 * 1024) { "The file is larger than 20 MB" }; o.write(b, 0, r) } } }; nameOf(u) to f } }
        override fun openLink(url: String) { if (url.startsWith("https://")) runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }.onFailure { app.core?.notice?.value = Notice("No browser was found on this phone", true) } }
        override suspend fun pickPicture(): Pair<String, File>? = ask<Uri> { open.launch(arrayOf("image/*")) }?.let { u -> withContext(Dispatchers.IO) { val f = File(cacheDir, "picture"); f.writeBytes(read(u, 10 * 1024 * 1024)); nameOf(u) to f } }
        @Composable override fun Moving(name: String, load: () -> ByteArray?, modifier: Modifier) = MovingImage(name, load, modifier)
        @Composable override fun Video(media: DonationMedia, volume: Int, ended: (String?) -> Unit, modifier: Modifier) = DonationVideo(media, volume, ended, modifier)
        override suspend fun scanCode(): String? = ask { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).setPrompt("Scan the code shown on the computer")) }
        override fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("LiveRelay", text))
        private val lenses = HashMap<String, Lens?>()
        override fun lens(program: String): Lens? = if (Build.VERSION.SDK_INT < 33 || crashed) null else lenses.getOrPut(program) { runCatching { AndroidLens(program) }.onFailure { app.core?.diag?.warn("app", "Glass is painted: ${it.message?.take(300)}") }.getOrNull() }
        override fun decodeImage(bytes: ByteArray) = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        override fun qr(text: String) = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1)).let { m -> Array(m.height) { y -> BooleanArray(m.width) { x -> m[x, y] } } }
    }
    /** On a phone whose graphics cannot cope, this version of the app has died below Kotlin before. Then the glass is painted, as on older phones, so that it cannot happen again and again. */
    private val crashed by lazy { Build.VERSION.SDK_INT >= 30 && runCatching { val since = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).any { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && it.timestamp > since } }.getOrDefault(false).also { if (it) app.core?.diag?.warn("app", "Glass is painted: this version has crashed before") } }
    suspend fun allowNotifications() { if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask<Boolean> { permission.launch(Manifest.permission.POST_NOTIFICATIONS) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bars(false); val core = app.core
        if (core == null) { setContent { MaterialTheme(lightColorScheme()) { Surface(Modifier.fillMaxSize()) { Column(Modifier.safeDrawingPadding().padding(24.dp)) { Text("LiveRelay cannot open its data", style = MaterialTheme.typography.titleLarge); Spacer(Modifier.height(12.dp)); Text("${app.openProblem}\n\nNothing was deleted.") } } } }; return }
        app.begin(); if (savedInstanceState == null) goTo(intent)
        // Before Android 9 the system focuses the first field by itself, which would open the keyboard on every start.
        if (Build.VERSION.SDK_INT < 28) window.decorView.apply { isFocusableInTouchMode = true; requestFocus() }
        setContent { LrTheme(core, host) { val dark = C.dark; LaunchedEffect(dark) { bars(dark); window.setBackgroundDrawable(ColorDrawable(C.bg.toArgb())) }; Box { PhoneUi(); InAppPopups() } } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); goTo(i) }
    private fun goTo(i: Intent?) { i?.getStringExtra(App.PAGE)?.let { app.core?.goTo?.value = it }
        // From the page behind an invite link. It can come from anywhere, so all it does is ask.
        if (i?.action == Intent.ACTION_VIEW && i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) i.data?.takeIf { it.scheme == "liverelay" && it.host == "invite" }?.let { app.core?.openInvite(it.toString()) } }
    override fun onStart() { super.onStart(); app.onScreen = true; app.core?.let { c -> c.look(); app.scope.launch { c.installDue() } } }
    override fun onStop() { app.onScreen = false; super.onStop() }
    /** Clock and battery have to be readable on the colour LiveRelay draws behind them. */
    private fun bars(dark: Boolean) { val clear = android.graphics.Color.TRANSPARENT; val s = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)); enableEdgeToEdge(s, s) }
}

/** One program for all cards: what was drawn with earlier numbers keeps them. */
@androidx.annotation.RequiresApi(33) private class AndroidLens(program: String) : (FloatArray) -> android.graphics.Shader { private val shader = android.graphics.RuntimeShader(program); override fun invoke(v: FloatArray): android.graphics.Shader { shader.setFloatUniform("v", v); return shader } }

/** Every page has a colour of its own, so that it is found without reading. */
enum class Page(val title: String, val icon: ImageVector, val hue: Int) {
    Dashboard("Dashboard", Icons.Dashboard, Hue.BLUE), Players("Players", Icons.SportsEsports, Hue.GREEN), Viewers("Viewers", Icons.Groups, Hue.VIOLET), Testing("Testing", Icons.Science, Hue.VIOLET), Settings("Settings", Icons.Settings, Hue.SKY),
    Sociabuzz("Sociabuzz", Icons.Heart, Hue.PINK), Sessions("Sessions", Icons.History, Hue.GREEN), Activity("Activity", Icons.ListAlt, Hue.BLUE), Analytics("Analytics", Icons.ShowChart, Hue.SKY), Guests("Special guests", Icons.Confetti, Hue.GOLD), Alerts("Sounds and pop-ups", Icons.VolumeUp, Hue.PINK), Background("Background recording", Icons.Shield, Hue.GREEN), Recovery("Pairing", Icons.Link, Hue.BLUE), Updates("Updates", Icons.SystemUpdate, Hue.VIOLET), Diagnostics("Diagnostics", Icons.MonitorHeart, Hue.RED), Data("Connection and data", Icons.Data, Hue.GOLD)
}
private val roots = listOf(Page.Dashboard, Page.Players, Page.Sociabuzz, Page.Viewers, Page.Settings)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class) @Composable fun PhoneUi(first: Page = Page.Dashboard) {
    var stack by rememberSaveable { mutableStateOf(listOf(first.name)) }; val page = Page.valueOf(stack.last()); var view by rememberSaveable { mutableStateOf(PeopleView.ALL) }; var gifters by rememberSaveable { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }; var mods by rememberSaveable { mutableStateOf(false) }
    val app = LocalApp.current; val state by app.production.monitor.state.collectAsState(); val activity = LocalActivity.current as? MainActivity; val players by app.players.collectAsState(); val waiting = players.waiting.size
    fun back() { stack = stack.dropLast(1) }
    fun go(p: Page) { gifters = false; stack = if (p in roots) (if (p == Page.Dashboard) listOf(p.name) else listOf(Page.Dashboard.name, p.name)) else stack + p.name }
    BackHandler(stack.size > 1) { back() }
    LaunchedEffect(state.phase.active) { if (state.phase.active) activity?.allowNotifications() }
    val goal by app.goTo.collectAsState(); LaunchedEffect(goal) { if (goal == AppCore.UPDATES && page != Page.Updates) { go(Page.Settings); go(Page.Updates) }; if (goal == AppCore.PAIRING && page != Page.Recovery) { go(Page.Settings); go(Page.Recovery) }; if (goal != null) app.goTo.value = null }; val new by app.newVersion.collectAsState(); val gift by app.unseenDonation.collectAsState()
    LifecycleResumeEffect(page) { app.popupsInTheWay.value = page == Page.Players; app.inFront.value = page != Page.Alerts; onPauseOrDispose { app.popupsInTheWay.value = false; app.inFront.value = false } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val rail = maxWidth >= 600.dp; val low = maxHeight < 480.dp; val child = page !in roots
        val overlap = !rail && Build.VERSION.SDK_INT >= 31 && !WindowInsets.isImeVisible
        val layer = if (overlap) rememberGraphicsLayer() else null
        Scaffold(containerColor = Color.Transparent, contentColor = C.text, topBar = {
            TopAppBar({ Row(verticalAlignment = Alignment.CenterVertically) { if (page == Page.Dashboard) Image(rememberVectorPainter(Icons.Mark), null, Modifier.padding(end = 9.dp).size(36.dp)); Text(if (page == Page.Dashboard) "LiveRelay" else page.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent, navigationIconContentColor = C.link, actionIconContentColor = C.link), expandedHeight = if (low) 50.dp else 64.dp,
                navigationIcon = { if (child) IconButton(::back) { Icon(Icons.ArrowBack, "Back") } },
                actions = { if (!child) Box { IconButton({ menu = true }) { Icon(Icons.MoreVert, "More") }; Menu(menu, { menu = false }) { listOf(Page.Guests, Page.Sessions, Page.Activity, Page.Analytics).forEachIndexed { i, p -> if (i > 0) Line(Modifier.padding(horizontal = 14.dp)); DropdownMenuItem({ Text(p.title, Modifier.padding(end = 20.dp), style = MaterialTheme.typography.titleSmall) }, { menu = false; mods = false; go(p) }, leadingIcon = { HueTile(p.icon, p.hue, 36) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) } } } })
        }, bottomBar = { if (!rail) FloatingNav(root(stack), layer, waiting, new != null, gift, ::go) }) { pad ->
            val space = if (overlap) 78.dp else 0.dp
            val insets = object : PaddingValues by pad {
                override fun calculateBottomPadding() = (pad.calculateBottomPadding() - space).coerceAtLeast(0.dp)
            }
            val record = if (layer == null) Modifier else Modifier.drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
            Row(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding().then(record)) {
                if (rail) Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 10.dp).width(84.dp).fillMaxHeight().glass(26.dp).verticalScroll(rememberScrollState()).padding(5.dp).selectableGroup()) { roots.forEach { p -> NavDrop(p, p == root(stack), Modifier.fillMaxWidth().then(if (p == root(stack)) Modifier.glassSelection(28.dp) else Modifier), waiting, new != null, gift) { go(p) } } }
                Column(Modifier.weight(1f)) { ModeBanner(); EndedBar { go(Page.Dashboard) }; NoticeBar(); InviteAsk(); ViewerCardHost(); if (page in roots) PopupHint(); CompositionLocalProvider(LocalNavSpace provides space) { Box(Modifier.weight(1f).melt(8.dp, 18.dp)) { when (page) {
                    Page.Dashboard -> DashboardScreen({ view = PeopleView.ALL; go(Page.Viewers); gifters = true }, { view = PeopleView.GIFTS; go(Page.Viewers) }, { mods = false; go(Page.Activity) }, { mods = true; go(Page.Activity) }, { go(Page.Sessions) })
                    Page.Viewers -> ViewersScreen(view, PeopleView.entries, gifters) { view = it }; Page.Players -> PlayersScreen(); Page.Testing -> TestingScreen(); Page.Settings -> SettingsList(::go); Page.Sessions -> SessionsScreen { go(Page.Dashboard) }; Page.Activity -> ActivityScreen(mods); Page.Analytics -> AnalyticsScreen()
                    Page.Guests -> GuestsScreen { peopleAsked.value = it; view = PeopleView.ALL; go(Page.Viewers) }; Page.Sociabuzz -> SociabuzzScreen(); Page.Alerts -> AlertsScreen(); Page.Background -> BackgroundScreen(); Page.Recovery -> RecoveryScreen(); Page.Updates -> UpdatesScreen(); Page.Diagnostics -> DiagnosticsScreen()
                    Page.Data -> Scrolling(gap = 20.dp) { DataSettings() }
                }
                } } }
            }
        }
    }
}
/** Only the page is captured. Replaying the same layer in the bar follows
 * scrolling without reading back a bitmap or recording the bar itself. */
@Composable
private fun FloatingNav(page: Page, layer: GraphicsLayer?, waiting: Int, new: Boolean, gift: Boolean, go: (Page) -> Unit) {
    val selected by androidx.compose.animation.core.animateFloatAsState(
        roots.indexOf(page).toFloat(), androidx.compose.animation.core.tween(260), label = "Current tab")
    val dark = C.dark
    val tint = if (dark) Color(0xFF141A21) else Color(0xFFF6F8FA)
    val shape = CircleShape
    Box(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp)
        .fillMaxWidth().height(66.dp).shadow(7.dp, shape).clip(shape)) {
        if (layer != null && Build.VERSION.SDK_INT >= 31) {
            Box(Modifier.matchParentSize().graphicsLayer {
                renderEffect = navEffect(size.width, size.height, density)
            }.drawWithContent {
                val left = (size.width - layer.size.width) / 2f
                val top = size.height + 10.dp.toPx() - layer.size.height
                translate(left, top) { drawLayer(layer) }
            })
        }
        Box(Modifier.matchParentSize().background(tint.copy(alpha = when {
            layer == null -> 0.9f
            dark -> 0.63f
            else -> 0.56f
        })).drawBehind { rim(size.height / 2, if (dark) 0.52f else 1f) })
        BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
            val slot = maxWidth / roots.size
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((slot.toPx() * selected).roundToInt(), 0) }
                .width(slot).fillMaxHeight().glassSelection(28.dp))
            Row(Modifier.fillMaxSize().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                roots.forEach { p -> NavDrop(p, p == page, Modifier.weight(1f), waiting, new, gift) { go(p) } }
            }
        }
    }
}

@androidx.annotation.RequiresApi(31)
private fun navEffect(width: Float, height: Float, density: Float): androidx.compose.ui.graphics.RenderEffect {
    val radius = density * 7f
    val blur = android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < 33) return blur.asComposeRenderEffect()
    return runCatching { refractNav(width, height, density, blur) }.getOrDefault(blur).asComposeRenderEffect()
}

/** Bend samples inward near the capsule edge while keeping labels sharp. */
@androidx.annotation.RequiresApi(33)
private fun refractNav(w: Float, h: Float, dp: Float, blur: android.graphics.RenderEffect): android.graphics.RenderEffect {
    val lens = android.graphics.RuntimeShader("""
        uniform shader page;
        uniform float2 halfSize;
        uniform float unit;
        half4 main(float2 p) {
            float2 v = p - halfSize;
            float extent = max(halfSize.x - halfSize.y, 0.0);
            v.x -= clamp(v.x, -extent, extent);
            float edge = max(halfSize.y - length(v), 0.0);
            float bend = 1.0 - smoothstep(0.0, 11.0 * unit, edge);
            return page.eval(p - v * (0.28 * bend * bend));
        }
    """)
    lens.setFloatUniform("halfSize", w / 2, h / 2)
    lens.setFloatUniform("unit", dp)
    return android.graphics.RenderEffect.createChainEffect(
        android.graphics.RenderEffect.createRuntimeShaderEffect(lens, "page"), blur)
}

/** One place in the bar. Where you are lies in a drop of its own. */
@Composable private fun NavDrop(p: Page, on: Boolean, modifier: Modifier, waiting: Int, new: Boolean, gift: Boolean, go: () -> Unit) { val ink = if (on) Hue.ink(p.hue) else C.muted
    Column(modifier.height(56.dp).clip(CircleShape).selectable(on, role = Role.Tab, onClick = go), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        CompositionLocalProvider(LocalContentColor provides ink) { NavIcon(p, waiting, new, gift) }; CompositionLocalProvider(LocalContentColor provides (if (on) C.text else C.muted)) { NavLabel(p.title) } } }
/** Five labels share the width of a small phone, so they grow less than other text; the icon and the page title still tell where you are. */
@Composable private fun NavLabel(t: String) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(if (LocalConfiguration.current.screenWidthDp in 600..9_999) 1.2f else if (LocalConfiguration.current.screenWidthDp < 350) 0.95f else 1.05f))) { Text(t, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)) } }
/** How many players wait can be seen from every page, that a donation has not been looked at, and that a new version is out. */
@Composable private fun NavIcon(p: Page, waiting: Int, new: Boolean, gift: Boolean) = if (p == Page.Settings && new || p == Page.Sociabuzz && gift) BadgedBox({ androidx.compose.material3.Badge(Modifier.semantics { contentDescription = if (p == Page.Settings) "New version" else "New donation" }, containerColor = C.accent) }) { Icon(p.icon, null) } else if (p != Page.Players || waiting == 0) Icon(p.icon, null) else BadgedBox({ androidx.compose.material3.Badge(Modifier.offset(6.dp, (-4).dp).border(2.dp, C.raised, CircleShape).padding(2.dp), containerColor = C.accent, contentColor = C.onAccent) { Text(if (waiting > 99) "99+" else "$waiting", fontWeight = FontWeight.Bold) } }) { Icon(p.icon, null) }
private fun root(stack: List<String>) = stack.map { Page.valueOf(it) }.last { it in roots }

/** One line leads to one page. The lamp says at a glance whether it is in order. */
@Composable private fun SettingsList(go: (Page) -> Unit) = Scrolling(gap = 16.dp) { val app = LocalApp.current; val new by app.newVersion.collectAsState(); val s by app.settings.collectAsState(); val peers by app.peers.peers.collectAsState(); val c = LocalContext.current; var n by remember { mutableIntStateOf(0) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { n++ }; val free = remember(n) { unlimited(c) }
    AboutSection(Modifier.padding(top = 2.dp, bottom = 2.dp))
    val row: @Composable (Page, String, Color?, Boolean) -> Unit = { p, about, lamp, last -> Row(Modifier.fillMaxWidth().clickable { go(p) }.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) { HueTile(p.icon, p.hue, 42); Column(Modifier.weight(1f)) { Text(p.title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp)); Muted(about) }; if (lamp != null) Lamp(lamp, 9); Icon(Icons.ChevronRight, null, Modifier.size(20.dp), tint = C.link) }; if (!last) Line(Modifier.padding(start = 69.dp, end = 14.dp)) }
    val card: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { Column(Modifier.fillMaxWidth().glass(24.dp).clip(RoundedCornerShape(24.dp)).padding(vertical = 4.dp), content = it) }
    val paired = peers.isNotEmpty(); val online = peers.any { it.online }
    card { row(Page.Alerts, if (s.alertsOnThisDevice) "On" else "Off", if (s.alertsOnThisDevice) C.good else C.offText, false); row(Page.Background, if (free) "Keeps recording while you use TikTok" else "Android may stop the recording", if (free) C.good else C.warn, false)
        row(Page.Recovery, if (online) "Connected" else if (paired) "Not connected" else "Connect a computer", if (online) C.good else if (paired) C.warn else null, false); row(Page.Data, "Connection key, recorded LIVEs", null, false); row(Page.Updates, new?.let { "Version $it is ready" } ?: "Version ${app.platform.version}", if (new != null) C.accent else null, true) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Head("Appearance", Icons.Moon, Hue.VIOLET); LookSection() }
    card { row(Page.Testing, "Try it without a LIVE", null, false); row(Page.Diagnostics, "Counters, log, report", null, true) }
}
private fun unlimited(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

/** Without this permission the pop-ups stay inside LiveRelay, where a streamer never sees them. Asked once, on the main screens. */
@Composable private fun PopupHint() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); var n by remember { mutableIntStateOf(0) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { n++ }; val allowed = remember(n) { host.popups.allowed }
    if (allowed || s.popupHintOff || !s.alertsOnThisDevice || !s.alerts.popup.enabled) return
    var guide by remember { mutableStateOf(false) }; if (guide) PopupGuide { guide = false }
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).glass(24.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { HueTile(Icons.OpenWith, Hue.PINK, 38); Column(Modifier.weight(1f)) { Text("Pop-ups above TikTok", style = MaterialTheme.typography.titleSmall); Muted("Android asks for your permission once.") }; Btn("Allow", { guide = true }, primary = true); IconButton({ app.saveSettings { it.copy(popupHintOff = true) } }) { Icon(Icons.Close, "Not now", Modifier.size(18.dp), tint = C.muted) } } }

/** What decides whether Android lets the recording run for hours. Shows the real current settings. */
@SuppressLint("BatteryLife") @Composable private fun BackgroundScreen() {
    val c = LocalContext.current; var n by remember { mutableIntStateOf(0) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { n++ }; val scope = rememberCoroutineScope()
    val battery = remember(n) { unlimited(c) }; val notes = remember(n) { Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
    val brand = Build.MANUFACTURER.lowercase(); val tip = when { "xiaomi" in brand || "redmi" in brand || "poco" in brand -> "On this phone also turn on Autostart for LiveRelay and set Battery saver to No restrictions."; "oppo" in brand || "realme" in brand || "oneplus" in brand -> "On this phone also allow Auto-launch and background activity in the battery settings of LiveRelay."; "vivo" in brand || "iqoo" in brand -> "On this phone also allow High background power consumption and Autostart."; "huawei" in brand || "honor" in brand -> "On this phone open App launch, choose Manage manually for LiveRelay and allow all three options."; "samsung" in brand -> "On this phone also add LiveRelay to Never sleeping apps under Battery, Background usage limits."; else -> null }
    Scrolling(gap = 13.dp) { val ready = battery && notes
        Column(Modifier.fillMaxWidth().glass(24.dp).padding(horizontal = 18.dp, vertical = 20.dp), Arrangement.spacedBy(9.dp), Alignment.CenterHorizontally) { HueTile(if (ready) Icons.Shield else Icons.Warning, if (ready) Hue.GREEN else Hue.ORANGE, 76); Text(if (ready) "Ready to record" else "Not quite ready", style = MaterialTheme.typography.titleLarge); Text("Do not swipe LiveRelay away during a LIVE, and keep the phone charging.", color = C.muted, style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        val item: @Composable (ImageVector, String, Boolean?, String, (@Composable () -> Unit)?) -> Unit = { icon, name, ok, about, button -> Column(Modifier.fillMaxWidth().glass(24.dp).padding(14.dp), Arrangement.spacedBy(10.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) { HueTile(icon, if (ok == null) Hue.BLUE else if (ok) Hue.GREEN else Hue.ORANGE, 42); Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp)); Muted(about) }; if (ok != null) Lamp(if (ok) C.good else C.warn, 10) }; button?.invoke() } }
        item(Icons.Bolt, "Battery", battery, if (battery) "Android does not limit LiveRelay" else "Android may stop LiveRelay to save battery", if (battery) null else { { Btn("Allow background use", { runCatching { c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))) }.onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } } }, Modifier.fillMaxWidth(), primary = true) } })
        item(Icons.Bell, "Notification", notes, if (notes) "Allowed" else "Not allowed. Recording still works, but you cannot see it or stop it from the notification.", if (notes) null else { { Btn("Allow", { scope.launch { (c as? MainActivity)?.allowNotifications(); n++ } }, Modifier.fillMaxWidth(), primary = battery) } })
        item(Icons.Phone, "This phone", null, tip ?: "Everything else is in the settings of Android") { Btn("Open the app's system settings", { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }, Modifier.fillMaxWidth()) }
        Muted("Recording can still be interrupted; gaps are always shown.")
    }
}
