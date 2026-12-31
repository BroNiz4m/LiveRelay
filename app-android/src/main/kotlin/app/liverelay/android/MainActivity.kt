package app.liverelay.android

import android.app.ApplicationExitInfo
import android.app.ActivityManager
import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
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

enum class Page(val title: String, val icon: ImageVector) {
    Dashboard("Dashboard", Icons.Dashboard), Players("Players", Icons.SportsEsports), Viewers("Viewers", Icons.Groups), Testing("Testing", Icons.Science), Settings("Settings", Icons.Settings),
    Sociabuzz("Sociabuzz", Icons.Heart), Sessions("Sessions", Icons.History), Activity("Activity", Icons.ListAlt), Analytics("Analytics", Icons.ShowChart), Guests("Special guests", Icons.Confetti), Alerts("Sounds and pop-ups", Icons.VolumeUp), Background("Background recording", Icons.Shield), Recovery("Pairing", Icons.Sync), Updates("Updates", Icons.SystemUpdate), Diagnostics("Diagnostics", Icons.MonitorHeart), Data("Connection and data", Icons.Data)
}
private val roots = listOf(Page.Dashboard, Page.Players, Page.Sociabuzz, Page.Viewers, Page.Settings)

@OptIn(ExperimentalMaterial3Api::class) @Composable fun PhoneUi(first: Page = Page.Dashboard) {
    var stack by rememberSaveable { mutableStateOf(listOf(first.name)) }; val page = Page.valueOf(stack.last()); var view by rememberSaveable { mutableStateOf(PeopleView.ALL) }; var gifters by rememberSaveable { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }; var mods by rememberSaveable { mutableStateOf(false) }
    val app = LocalApp.current; val state by app.production.monitor.state.collectAsState(); val activity = LocalActivity.current as? MainActivity; val players by app.players.collectAsState(); val waiting = players.waiting.size
    fun back() { stack = stack.dropLast(1) }
    fun go(p: Page) { gifters = false; stack = if (p in roots) (if (p == Page.Dashboard) listOf(p.name) else listOf(Page.Dashboard.name, p.name)) else stack + p.name }
    BackHandler(stack.size > 1) { back() }
    LaunchedEffect(state.phase.active) { if (state.phase.active) activity?.allowNotifications() }
    val goal by app.goTo.collectAsState(); LaunchedEffect(goal) { if (goal == AppCore.UPDATES && page != Page.Updates) { go(Page.Settings); go(Page.Updates) }; if (goal == AppCore.PAIRING && page != Page.Recovery) { go(Page.Settings); go(Page.Recovery) }; if (goal != null) app.goTo.value = null }; val new by app.newVersion.collectAsState(); val gift by app.unseenDonation.collectAsState()
    LifecycleResumeEffect(page) { app.popupsInTheWay.value = page == Page.Players; app.inFront.value = page != Page.Alerts; onPauseOrDispose { app.popupsInTheWay.value = false; app.inFront.value = false } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val rail = maxWidth >= 600.dp; val low = maxHeight < 480.dp; val child = page !in roots
        Scaffold(containerColor = Color.Transparent, contentColor = C.text, topBar = {
            TopAppBar({ Row(verticalAlignment = Alignment.CenterVertically) { if (page == Page.Dashboard) Image(rememberVectorPainter(Icons.Mark), null, Modifier.padding(end = 9.dp).size(36.dp)); Text(if (page == Page.Dashboard) "LiveRelay" else page.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent, navigationIconContentColor = C.link, actionIconContentColor = C.link), expandedHeight = if (low) 50.dp else 64.dp,
                navigationIcon = { if (child) IconButton(::back) { Icon(Icons.ArrowBack, "Back") } },
                actions = { if (!child) Box { IconButton({ menu = true }) { Icon(Icons.MoreVert, "More") }; Menu(menu, { menu = false }) { listOf(Page.Guests, Page.Sessions, Page.Activity, Page.Analytics).forEachIndexed { i, p -> if (i > 0) Line(Modifier.padding(horizontal = 14.dp)); DropdownMenuItem({ Text(p.title, Modifier.padding(end = 20.dp), style = MaterialTheme.typography.titleSmall) }, { menu = false; mods = false; go(p) }, leadingIcon = { Tile(p.icon, 34) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) } } } })
        }, bottomBar = { if (!rail) Row(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp).fillMaxWidth().glass(33.dp).height(66.dp).padding(horizontal = 5.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) { roots.forEach { p -> NavDrop(p, p == root(stack), Modifier.weight(1f), waiting, new != null, gift) { go(p) } } } }) { pad ->
            Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                if (rail) Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 10.dp).width(84.dp).fillMaxHeight().glass(26.dp).verticalScroll(rememberScrollState()).padding(5.dp).selectableGroup()) { roots.forEach { p -> NavDrop(p, p == root(stack), Modifier.fillMaxWidth(), waiting, new != null, gift) { go(p) } } }
                Column(Modifier.weight(1f)) { ModeBanner(); EndedBar { go(Page.Dashboard) }; NoticeBar(); InviteAsk(); ViewerCardHost(); if (page in roots) PopupHint(); Box(Modifier.weight(1f).melt(8.dp, 18.dp)) { when (page) {
                    Page.Dashboard -> DashboardScreen({ view = PeopleView.ALL; go(Page.Viewers); gifters = true }, { view = PeopleView.GIFTS; go(Page.Viewers) }, { mods = false; go(Page.Activity) }, { mods = true; go(Page.Activity) }, { go(Page.Sessions) })
                    Page.Viewers -> ViewersScreen(view, PeopleView.entries, gifters) { view = it }; Page.Players -> PlayersScreen(); Page.Testing -> TestingScreen(); Page.Settings -> SettingsList(::go); Page.Sessions -> SessionsScreen { go(Page.Dashboard) }; Page.Activity -> ActivityScreen(mods); Page.Analytics -> AnalyticsScreen()
                    Page.Guests -> GuestsScreen(); Page.Sociabuzz -> SociabuzzScreen(); Page.Alerts -> AlertsScreen(); Page.Background -> BackgroundScreen(); Page.Recovery -> RecoveryScreen(); Page.Updates -> UpdatesScreen(); Page.Diagnostics -> DiagnosticsScreen()
                    Page.Data -> Scrolling(gap = 20.dp) { DataSettings() }
                } } }
            }
        }
    }
}
/** One place in the bar. Where you are lies in a drop of its own. */
@Composable private fun NavDrop(p: Page, on: Boolean, modifier: Modifier, waiting: Int, new: Boolean, gift: Boolean, go: () -> Unit) { val ink = if (on) C.link else C.muted
    Column(modifier.height(56.dp).then(if (on) Modifier.drop(28.dp, C.selected.copy(alpha = 0.85f), false, false) else Modifier).clip(CircleShape).selectable(on, role = Role.Tab, onClick = go), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        CompositionLocalProvider(LocalContentColor provides ink) { NavIcon(p, waiting, new, gift); NavLabel(p.title) } } }
/** Five labels share the width of a small phone, so they grow less than other text; the icon and the page title still tell where you are. */
@Composable private fun NavLabel(t: String) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(if (LocalConfiguration.current.screenWidthDp in 600..9_999) 1.2f else if (LocalConfiguration.current.screenWidthDp < 350) 0.95f else 1.05f))) { Text(t, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)) } }
/** How many players wait can be seen from every page, that a donation has not been looked at, and that a new version is out. */
@Composable private fun NavIcon(p: Page, waiting: Int, new: Boolean, gift: Boolean) = if (p == Page.Settings && new || p == Page.Sociabuzz && gift) BadgedBox({ androidx.compose.material3.Badge(Modifier.semantics { contentDescription = if (p == Page.Settings) "New version" else "New donation" }, containerColor = C.accent) }) { Icon(p.icon, null) } else if (p != Page.Players || waiting == 0) Icon(p.icon, null) else BadgedBox({ androidx.compose.material3.Badge(Modifier.offset(6.dp, (-4).dp).border(2.dp, C.raised, CircleShape).padding(2.dp), containerColor = C.accent, contentColor = C.onAccent) { Text(if (waiting > 99) "99+" else "$waiting", fontWeight = FontWeight.Bold) } }) { Icon(p.icon, null) }
private fun root(stack: List<String>) = stack.map { Page.valueOf(it) }.last { it in roots }

@Composable private fun SettingsList(go: (Page) -> Unit) = Scrolling(gap = 18.dp) { val new by LocalApp.current.newVersion.collectAsState(); AboutSection(Modifier.padding(top = 2.dp, bottom = 4.dp))
    @Composable fun list(l: List<Pair<Page, String>>) = Column { l.forEach { (p, about) -> Row(Modifier.fillMaxWidth().clickable { go(p) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Tile(p.icon); Column(Modifier.weight(1f)) { Text(p.title, style = MaterialTheme.typography.titleSmall); if (p == Page.Updates && new != null) Text("Version $new is ready", color = C.link, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) else Muted(about) }; Icon(Icons.ChevronRight, null, Modifier.size(20.dp), tint = C.link) }; Line() } }
    list(listOf(Page.Alerts to "For follows, gifts, subscribers and Super Fans", Page.Background to "Keep recording while you use TikTok", Page.Recovery to "Connect a computer", Page.Data to "Connection key, stored LIVEs", Page.Updates to "Version ${LocalApp.current.platform.version}"))
    LookSection(); Section("Advanced") { list(listOf(Page.Testing to "Simulated LIVE, checks on this phone", Page.Diagnostics to "Counters, log, report")) }
}

/** Without this permission the pop-ups stay inside LiveRelay, where a streamer never sees them. Asked once, on the main screens. */
@Composable private fun PopupHint() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); var n by remember { mutableIntStateOf(0) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { n++ }; val allowed = remember(n) { host.popups.allowed }
    if (allowed || s.popupHintOff || !s.alertsOnThisDevice || !s.alerts.popup.enabled) return
    var guide by remember { mutableStateOf(false) }; if (guide) PopupGuide { guide = false }
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).glass(24.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Tile(Icons.OpenWith, 36, color = C.raised); Column(Modifier.weight(1f)) { Text("Pop-ups above TikTok", style = MaterialTheme.typography.titleSmall); Muted("Android asks for your permission once.") }; Btn("Allow", { guide = true }, primary = true); IconButton({ app.saveSettings { it.copy(popupHintOff = true) } }) { Icon(Icons.Close, "Not now", Modifier.size(18.dp), tint = C.muted) } } }

/** What decides whether Android lets the recording run for hours. Shows the real current settings. */
@SuppressLint("BatteryLife") @Composable private fun BackgroundScreen() {
    val c = LocalContext.current; var n by remember { mutableIntStateOf(0) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { n++ }; val scope = rememberCoroutineScope()
    val battery = remember(n) { c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }; val notes = remember(n) { Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
    val brand = Build.MANUFACTURER.lowercase(); val tip = when { "xiaomi" in brand || "redmi" in brand || "poco" in brand -> "On this phone also turn on Autostart for LiveRelay and set Battery saver to No restrictions."; "oppo" in brand || "realme" in brand || "oneplus" in brand -> "On this phone also allow Auto-launch and background activity in the battery settings of LiveRelay."; "vivo" in brand || "iqoo" in brand -> "On this phone also allow High background power consumption and Autostart."; "huawei" in brand || "honor" in brand -> "On this phone open App launch, choose Manage manually for LiveRelay and allow all three options."; "samsung" in brand -> "On this phone also add LiveRelay to Never sleeping apps under Battery, Background usage limits."; else -> null }
    Scrolling(gap = 18.dp) {
        Muted("Do not swipe LiveRelay away while a LIVE is recorded, and keep the phone charging.")
        Section("Battery") { if (battery) Banner("Android does not limit LiveRelay", Tone.INFO, icon = Icons.CheckCircle) else { Banner("Android may stop LiveRelay to save battery", Tone.WARN, icon = Icons.Warning); Btn("Allow background use", { runCatching { c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))) }.onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } } }, Modifier.padding(top = 10.dp), primary = true) } }
        Section("Notification") { if (notes) Banner("Allowed", Tone.INFO, icon = Icons.CheckCircle) else { Banner("Not allowed. Recording still works, but you cannot see it or stop it from the notification.", Tone.WARN, icon = Icons.Warning); Btn("Allow", { scope.launch { (c as? MainActivity)?.allowNotifications(); n++ } }, Modifier.padding(top = 10.dp)) } }
        Section("This phone") { if (tip != null) Muted(tip, Modifier.padding(bottom = 10.dp)); Btn("Open the app's system settings", { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }) }
        Muted("Recording can still be interrupted; gaps are always shown.")
    }
}
