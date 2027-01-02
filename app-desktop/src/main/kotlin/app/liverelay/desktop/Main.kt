package app.liverelay.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.liverelay.core.app.AppCore
import app.liverelay.core.app.Platform
import app.liverelay.core.monitor.Monitor
import app.liverelay.core.monitor.Phase
import app.liverelay.core.recovery.PeerManager
import app.liverelay.core.store.*
import app.liverelay.jdbc.DatabaseTooNewException
import app.liverelay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.awt.Dimension
import java.awt.Frame
import java.io.File
import java.io.RandomAccessFile
import javax.swing.JOptionPane
import kotlin.system.exitProcess

/** Pages that belong together have one colour and stand together: the LIVE, the people, what was recorded, and LiveRelay itself. */
enum class Tab(val label: String, val icon: ImageVector, val hue: Int) {
    Dashboard("Dashboard", Icons.Dashboard, Hue.BLUE), Players("Players", Icons.SportsEsports, Hue.BLUE), Activity("Activity", Icons.ListAlt, Hue.BLUE),
    Viewers("Viewers", Icons.Groups, Hue.PINK), Top("Top 10", Icons.Leaderboard, Hue.PINK), Guests("Special guests", Icons.Confetti, Hue.PINK), Sociabuzz("Sociabuzz", Icons.Heart, Hue.PINK),
    Sessions("Sessions", Icons.History, Hue.GREEN), Analytics("Analytics", Icons.ShowChart, Hue.GREEN),
    Recovery("Pairing", Icons.Link, Hue.VIOLET), Settings("Settings", Icons.Settings, Hue.VIOLET), Updates("Updates", Icons.SystemUpdate, Hue.VIOLET), Testing("Testing", Icons.Science, Hue.VIOLET), Diagnostics("Diagnostics", Icons.MonitorHeart, Hue.VIOLET)
}

fun dataFolder() = File(System.getenv("LIVERELAY_HOME")?.takeIf { it.isNotBlank() } ?: ((System.getenv("APPDATA") ?: System.getProperty("user.home")) + File.separator + "LiveRelay"))

fun main() = launchApp { dir, exit -> DesktopPlatform(dir, exit) }

fun launchApp(ready: (AppCore) -> Unit = {}, platform: (File, () -> Unit) -> Platform) {
    val dir = dataFolder().apply { mkdirs() }
    // Two copies writing one database would each believe they record the LIVE.
    val lock = RandomAccessFile(File(dir, "running.lock"), "rw").channel.tryLock()
    if (lock == null) { JOptionPane.showMessageDialog(null, "LiveRelay is already running.", "LiveRelay", JOptionPane.INFORMATION_MESSAGE); return }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val app = try { AppCore(platform(dir) { scope.launch { delay(300); exitProcess(0) } }, scope) } catch (e: Exception) {
        val why = if (e is DatabaseTooNewException) "Your data was saved by a newer version of LiveRelay. Install the newest version to open it. Nothing was changed." else "LiveRelay could not open its data in $dir.\n${e.message}"
        JOptionPane.showMessageDialog(null, why, "LiveRelay", JOptionPane.ERROR_MESSAGE); exitProcess(1)
    }
    Thread.setDefaultUncaughtExceptionHandler { _, e -> app.diag.error("app", "Unexpected: ${e.stackTraceToString().take(2000)}") }
    app.start(); ready(app)
    scope.launch { app.production.monitor.state.map { it.phase.active }.distinctUntilChanged().collect { Awake.set(it) } }
    scope.launch(Dispatchers.IO) { var old = PeerManager.localAddresses().toSet(); while (true) { delay(2_000); val now = PeerManager.localAddresses().toSet(); if ((now - old).isNotEmpty()) app.networkBack(); old = now } }
    application(exitProcessOnExit = true) {
        PopupWindow(app); DonationWindow(app); CommentWindow(app)
        var closing by remember { mutableStateOf(false) }; val state by app.production.monitor.state.collectAsState(); var palette by remember { mutableStateOf(false) }
        val win = rememberWindowState(size = DpSize(1280.dp, 780.dp), position = WindowPosition(Alignment.Center)); val darkIcon = C.dark
        val icon = remember(darkIcon) { Tab::class.java.getResourceAsStream(if (darkIcon) "/icon-dark.png" else "/icon.png")?.use { BitmapPainter(loadImageBitmap(it)) } }
        fun quit() { runBlocking { withTimeoutOrNull(4000) { app.production.monitor.stop() } }; app.peers.stop(); exitApplication() }
        Window({ if (state.phase.active) closing = true else quit() }, win, title = if (state.phase == Phase.CONNECTED) "LiveRelay · recording @${state.username}" else "LiveRelay", icon = icon, onPreviewKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.K) { palette = !palette; true } else false }) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(900, 540); window.background = java.awt.Color(C.bg.toArgb()) }
            val host = remember { DesktopHost({ window as Frame }, dir) }
            // Known for sure only once the window has been drawn.
            LaunchedEffect(Unit) { for (wait in listOf(0L, 1_000L, 5_000L)) { delay(wait); host.painted = window.renderApi.name.startsWith("SOFTWARE") }; app.diag.info("app", "Drawn with ${window.renderApi}") }
            LrTheme(app, host) {
                val dark = C.dark; LaunchedEffect(dark) { window.background = java.awt.Color(C.bg.toArgb()); TitleBar.apply(window, dark, C.bg.toArgb(), C.text.toArgb()) }
                DesktopUi(palette) { palette = it }
                LaunchedEffect(state.phase.active) { if (!state.phase.active) closing = false }
                val goal by app.goTo.collectAsState(); LaunchedEffect(goal) { if (goal != null) { win.isMinimized = false; window.toFront(); window.requestFocus() } }
                if (closing) Sheet("@${state.username} is being recorded", { closing = false }, { Btn("Stop recording and close", { quit() }, danger = true) }, { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextBtn("Cancel", { closing = false }); Btn("Minimise", { closing = false; win.isMinimized = true }, primary = true) } }) { Text("Closing LiveRelay stops the recording. Minimise it to keep recording.", color = C.muted) }
            }
        }
    }
}

@Composable fun DesktopUi(palette: Boolean = false, start: Tab = Tab.Dashboard, setPalette: (Boolean) -> Unit = {}) = CompositionLocalProvider(LocalBar provides { s, m -> ScrollBar(s, m) }) {
    var tab by remember { mutableStateOf(start) }; var mods by remember { mutableStateOf(false) }; var view by remember { mutableStateOf(PeopleView.GIFTS) }; var gifters by remember { mutableStateOf(false) }; val app = LocalApp.current; val state by app.production.monitor.state.collectAsState(); val peers by app.peers.peers.collectAsState(); val players by app.players.collectAsState()
    val lane by app.lane.collectAsState()
    val backup = remember(app, state.roomId, state.recording, lane) { ChatBackup() }
    if (state.recording && lane === app.production) backup.Run(app, state)
    val goal by app.goTo.collectAsState(); LaunchedEffect(goal) { if (goal == AppCore.UPDATES) tab = Tab.Updates else if (goal == AppCore.PAIRING) tab = Tab.Recovery; if (goal != null) { delay(50); app.goTo.value = null } }; val new by app.newVersion.collectAsState()
    // In Settings the pop-up is as see-through as it is set, or the slider would seem to do nothing.
    val front = LocalWindowInfo.current.isWindowFocused && tab != Tab.Settings; DisposableEffect(front) { app.inFront.value = front; onDispose { app.inFront.value = false } }
    val slot = remember { HeadSlot() }; CompositionLocalProvider(LocalHead provides slot) { BoxWithConstraints(Modifier.fillMaxSize()) {
        // The usual window is 1280 wide including its frame, and has room for the names beside the icons.
        val full = maxWidth >= 1160.dp; val low = maxHeight < 620.dp
        // All entries are to be seen without scrolling, in the usual window and in the smallest one.
        val air = if (maxHeight >= 740.dp) 5.dp else if (maxHeight >= 680.dp) 4.dp else if (!low) 2.5.dp else if (maxHeight >= 590.dp) 2.dp else 0.5.dp
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 12.dp, top = 2.dp, bottom = 12.dp).width(if (full) 206.dp else 66.dp).fillMaxHeight().glass(24.dp)) {
                Row(Modifier.padding(start = if (full) 20.dp else 17.dp, top = if (low) 12.dp else 18.dp, bottom = if (low) 6.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) { Image(rememberVectorPainter(Icons.Mark), if (full) null else "LiveRelay", Modifier.size(34.dp)); if (full) Text("LiveRelay", Modifier.padding(start = 9.dp), style = MaterialTheme.typography.titleLarge) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Tab.entries.forEach { t -> if (t.ordinal > 0 && Tab.entries[t.ordinal - 1].hue != t.hue) Line(Modifier.padding(horizontal = 18.dp, vertical = if (low) 2.dp else 5.dp)); NavItem(t, t == tab, full, air, if (t == Tab.Players) players.waiting.size else 0, t == Tab.Updates && new != null) { tab = t; mods = false; gifters = false } } }
                if (full) Column(Modifier.padding(10.dp).fillMaxWidth().background(C.surface2.copy(alpha = 0.55f), RoundedCornerShape(16.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { StateBadge(state); BackupBadge(peers, state.roomId) }
                else Box(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = state.phase.label }, contentAlignment = Alignment.Center) { val c = when (state.phase) { Phase.CONNECTED -> C.accent; Phase.RECONNECTING -> C.warn; Phase.FAILED -> C.error; else -> C.offText }; Box(Modifier.size(22.dp).background(c.copy(alpha = 0.18f), CircleShape), Alignment.Center) { Box(Modifier.size(11.dp).background(c, CircleShape)) } }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = if (low) 8.dp else 14.dp, bottom = if (low) 6.dp else 10.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { Text(tab.label, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 1); Box(Modifier.weight(1f)) { slot.middle?.invoke() }; slot.end?.invoke(); val showBackup = tab == Tab.Dashboard && state.recording && lane === app.production
                    if (showBackup) backup.Button()
                    val roomy = slot.end == null && !showBackup
                    Row(Modifier.drop(18.dp, C.raised.copy(alpha = 0.7f), false).clip(CircleShape).actionable(onClickLabel = "Search") { setPalette(true) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.ArrowForward, if (roomy) null else "Go to…", Modifier.size(16.dp), tint = C.muted); if (roomy) Text("Go to…", Modifier.padding(start = 8.dp, end = 18.dp), color = C.muted, style = MaterialTheme.typography.bodySmall) else Spacer(Modifier.width(7.dp)); Text("Ctrl K", color = C.muted, style = MaterialTheme.typography.labelSmall) } }
                ModeBanner(); EndedBar { tab = Tab.Dashboard }; NoticeBar()
                Box(Modifier.weight(1f).melt(6.dp, 14.dp)) { when (tab) {
                    Tab.Dashboard -> DashboardScreen({ gifters = true; tab = Tab.Viewers }, { view = PeopleView.GIFTS; tab = Tab.Top }, { mods = false; tab = Tab.Activity }, { mods = true; tab = Tab.Activity }, { tab = Tab.Sessions })
                    Tab.Viewers -> ViewersScreen(PeopleView.ALL, listOf(PeopleView.ALL), gifters) {}; Tab.Players -> PlayersScreen(); Tab.Top -> ViewersScreen(view, listOf(PeopleView.GIFTS, PeopleView.TAPS)) { view = it }
                    Tab.Guests -> GuestsScreen { peopleAsked.value = it; tab = Tab.Viewers }; Tab.Sociabuzz -> SociabuzzScreen(); Tab.Sessions -> SessionsScreen { tab = Tab.Dashboard }; Tab.Activity -> ActivityScreen(mods); Tab.Analytics -> AnalyticsScreen(); Tab.Diagnostics -> DiagnosticsScreen(); Tab.Testing -> TestingScreen(); Tab.Recovery -> RecoveryScreen(); Tab.Updates -> UpdatesScreen(); Tab.Settings -> SettingsScreen()
                } } }
        }
    } }
    if (palette) Palette({ setPalette(false) }) { t, p -> if (t != null) tab = t; app.showPerson(p); setPalette(false) }; ViewerCardHost()
}

@Composable private fun ScrollBar(s: ScrollableState, m: Modifier) { val look = LocalScrollbarStyle.current.copy(thickness = 8.dp, unhoverColor = C.field.copy(alpha = 0.7f), hoverColor = C.muted.copy(alpha = 0.7f)); val at = m.padding(2.dp)
    when (s) { is LazyListState -> VerticalScrollbar(rememberScrollbarAdapter(s), at, style = look); is LazyGridState -> VerticalScrollbar(rememberScrollbarAdapter(s), at, style = look); is ScrollState -> VerticalScrollbar(rememberScrollbarAdapter(s), at, style = look) } }

@Composable private fun NavItem(t: Tab, on: Boolean, full: Boolean, air: androidx.compose.ui.unit.Dp, count: Int, news: Boolean, click: () -> Unit) {
    val number = if (count > 99) "99+" else "$count"
    val row: @Composable () -> Unit = { Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp).then(if (on) Modifier.glassSelection(16.dp) else Modifier).clip(RoundedCornerShape(16.dp)).hand().selectable(on, role = Role.Tab, onClick = click).padding(horizontal = if (full) 9.dp else 10.dp, vertical = air), verticalAlignment = Alignment.CenterVertically) {
        val icon: @Composable () -> Unit = { Box(if (full) Modifier else Modifier.semantics { contentDescription = t.label }) { Icon(t.icon, null, Modifier.size(if (air < 1.dp) 23.dp else 26.dp).padding(5.dp), tint = if (on) C.link else C.text) } }
        val pill: @Composable (Modifier) -> Unit = { m -> Badge(m, containerColor = C.accent, contentColor = C.onAccent) { Text(number, Modifier.padding(horizontal = 2.dp), fontWeight = FontWeight.Bold) } }
        // With icons only, the number has to be on the icon.
        val dot: @Composable (Modifier) -> Unit = { m -> Box(m.size(8.dp).background(C.accent, CircleShape).semantics { contentDescription = "New version" }) }
        if (full || count == 0 && !news) icon() else BadgedBox({ if (news) dot(Modifier) else pill(Modifier.offset(5.dp, (-3).dp)) }) { icon() }
        if (full) { Text(t.label, Modifier.padding(start = 11.dp).weight(1f), color = C.text, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, style = MaterialTheme.typography.labelLarge); if (count > 0) pill(Modifier); if (news) dot(Modifier.padding(end = 0.dp)) } } }
    @OptIn(ExperimentalMaterial3Api::class) if (full) row() else TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(if (count > 0) "${t.label} · $count waiting" else if (news) "${t.label} · new version" else t.label) } }, rememberTooltipState()) { row() }
}

/** Ctrl+K: jump to a screen, a viewer, or connect to a username. */
@Composable private fun Palette(close: () -> Unit, go: (Tab?, String?) -> Unit) { val app = LocalApp.current; val snap by app.snapshot.collectAsState(); var q by remember { mutableStateOf("") }; val people by produceState(emptyList<Person>()) { value = withContext(Dispatchers.IO) { app.lane.value.store.people() } }; val focus = remember { FocusRequester() }; CursorAt(focus)
    val n = q.trim().removePrefix("@").lowercase()
    val hits = buildList<Pair<String, () -> Unit>> {
        Tab.entries.filter { n in it.label.lowercase() }.forEach { t -> add("Open ${t.label}" to { go(t, null) }) }
        if (n.length >= 2) {
            people.apply(PersonFilter(n)).take(8).forEach { p -> add("Viewer ${p.displayName}" to { go(null, p.userId) }) }
            if (!app.lane.value.monitor.state.value.phase.active) Monitor.cleanUsername(n)?.let { u -> add("Connect to @$u" to { app.connect(u); go(Tab.Dashboard, null) }) }
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = close) { Surface(Modifier.width(520.dp).heightIn(max = 420.dp), color = C.raised, shape = MaterialTheme.shapes.extraLarge) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { hits.firstOrNull()?.second?.invoke(); true } else if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { close(); true } else false }, hint = "Go to a screen, a viewer or a username", leading = Icons.Search)
        LazyColumn { itemsIndexed(hits) { i, (l, a) -> Text(l, Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(if (i == 0 && n.isNotEmpty()) C.selected else Color.Transparent).actionable(onClick = a).padding(horizontal = 12.dp, vertical = 10.dp), color = if (i == 0 && n.isNotEmpty()) C.link else C.text, style = MaterialTheme.typography.labelLarge) } } } } } }
