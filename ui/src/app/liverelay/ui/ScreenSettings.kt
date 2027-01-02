package app.liverelay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.*
import app.liverelay.core.app.*
import app.liverelay.core.sim.SimFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val chips = Arrangement.spacedBy(8.dp)
private val gap = Arrangement.spacedBy(12.dp)

/** The settings by subject. On the PC they stand at the left; on the phone the last one has a page of its own. */
enum class SetPart(val label: String, val icon: ImageVector, val hue: Int) { SOUNDS("Sounds", Icons.VolumeUp, Hue.BLUE), MOMENTS("Special moments", Icons.Bolt, Hue.GOLD), POPUPS("Pop-ups", Icons.OpenWith, Hue.PINK), COMMENTS("Comments", Icons.Chat, Hue.SKY), LOOK("Appearance and data", Icons.Moon, Hue.VIOLET) }

/** Settings on the PC. */
@Composable fun SettingsScreen(start: SetPart = SetPart.SOUNDS) { var part by rememberSaveable { mutableStateOf(start) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val names = maxWidth >= 860.dp
        Row(Modifier.fillMaxSize().padding(start = edge), Arrangement.spacedBy(4.dp)) {
            Column(Modifier.padding(bottom = 14.dp).width(if (names) 226.dp else 62.dp).glass(cardRadius).padding(9.dp).selectableGroup(), Arrangement.spacedBy(4.dp)) {
                SetPart.entries.forEach { p -> val on = p == part; Row(Modifier.fillMaxWidth().then(if (on) Modifier.glassSelection(13.dp) else Modifier).clip(RoundedCornerShape(13.dp)).hand().selectable(on, role = Role.Tab) { part = p }.semantics { if (!names) contentDescription = p.label }.padding(6.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) { HueTile(p.icon, p.hue, 32); if (names) Text(p.label, color = if (on) C.link else C.text, style = MaterialTheme.typography.labelLarge, maxLines = 1) } }
                Line(Modifier.padding(vertical = 5.dp)); AboutSection(Modifier.padding(6.dp), names) }
            key(part) { Scrolling(Modifier.weight(1f), PaddingValues(start = 10.dp, end = edge, top = 2.dp, bottom = 18.dp), 12.dp) { SettingsPart(part) } } } } }

/** Sounds and pop-ups on the phone. */
@Composable fun AlertsScreen(start: SetPart = SetPart.SOUNDS) { var part by rememberSaveable { mutableStateOf(start) }
    Column(Modifier.fillMaxSize()) { Picks(part, SetPart.entries.filter { it != SetPart.LOOK }.map { Pick(it, it.label, it.icon, it.hue) }, Modifier.padding(top = 2.dp, bottom = 6.dp), edge) { part = it }
        key(part) { Scrolling(padding = PaddingValues(start = edge, end = edge, top = 4.dp, bottom = 24.dp), gap = 12.dp) { SettingsPart(part) } } } }

@Composable private fun SettingsPart(p: SetPart) = when (p) { SetPart.SOUNDS -> Sounds(); SetPart.MOMENTS -> Moments(); SetPart.POPUPS -> PopupSettings(); SetPart.COMMENTS -> CommentSettings(); SetPart.LOOK -> { LookSection(); DataSettings() } }

/** Cards beside each other, as many as have room, all of a row equally high. */
@Composable internal fun Grid(all: List<@Composable (Modifier) -> Unit>, least: Dp) = BoxWithConstraints(Modifier.fillMaxWidth()) { val n = ((maxWidth + 12.dp) / (least + 12.dp)).toInt().coerceIn(1, 4).coerceAtMost(all.size.coerceAtLeast(1))
    Column(verticalArrangement = gap) { all.chunked(n).forEach { l -> Row(Modifier.height(IntrinsicSize.Max), gap) { l.forEach { it(Modifier.weight(1f).fillMaxHeight()) }; repeat(n - l.size) { Spacer(Modifier.weight(1f)) } } } } }

// -------------------------------------------------------------------- one kind of alert

/** What happens, how it looks, and whether it is on. The picture plays it; the words lead to its sound. */
@Composable private fun KindOption(k: AlertKind, about: String, r: AlertRule, on: Boolean, testing: Boolean, modifier: Modifier, play: Boolean, edit: () -> Unit, add: () -> Unit, change: (Boolean) -> Unit) { val app = LocalApp.current; val phone = LocalHost.current.isPhone; val quiet = k == AlertKind.PLAYER
    val sign: @Composable (Modifier) -> Unit = { m -> PlayPicture(k, "Try ${k.label}", play && !testing, m, !on) { app.previewAlert(k) } }
    val words: @Composable (Modifier) -> Unit = { m -> Column(m, Arrangement.spacedBy(1.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
            Text(k.label, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!quiet) DetailsArrow(true)
        }; Muted(about) } }
    val sound: @Composable () -> Unit = { if (!quiet) Row(Modifier.clip(CircleShape).background(C.soft).actionable(onClickLabel = "Sound of ${k.label}") { if (r.sound.isEmpty()) add() else edit() }.heightIn(min = if (phone) 36.dp else 30.dp).padding(horizontal = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Icon(if (r.sound.isEmpty()) Icons.Add else Icons.VolumeUp, null, Modifier.size(15.dp), tint = C.link); Text(if (r.sound.isEmpty()) (if (k.needsSound) "Needs a sound" else "Add a sound") else SoundLibrary.name(r.sound), color = C.link, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    val card = modifier.glass(cardRadius).clip(RoundedCornerShape(cardRadius)).then(if (quiet) Modifier else Modifier.actionable(onClickLabel = "Change ${k.label}", onClick = edit))
    if (phone) Column(card.padding(10.dp), Arrangement.spacedBy(9.dp)) { /* These two are high: in a low picture nobody could see who fights. */ sign(Modifier.fillMaxWidth().height(if (k == AlertKind.TOP || k == AlertKind.TAPPER) 146.dp else 88.dp)); Row(Modifier.padding(start = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Column(Modifier.weight(1f)) { words(Modifier); if (r.sound.isNotEmpty()) Text(SoundLibrary.name(r.sound), color = C.link, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (!quiet) IconBtn(if (r.sound.isEmpty()) Icons.Add else Icons.VolumeUp, if (r.sound.isEmpty()) "Add a sound to ${k.label}" else "Sound of ${k.label}") { if (r.sound.isEmpty()) add() else edit() }; Sw(on, change, about = k.label) } }
    else Column(card.padding(11.dp), Arrangement.spacedBy(9.dp)) { sign(Modifier.fillMaxWidth().height(92.dp)); Row(verticalAlignment = Alignment.Top) { words(Modifier.weight(1f)); Sw(on, change, Modifier.padding(start = 6.dp), about = k.label) }; if (!quiet) { Spacer(Modifier.weight(1f)); sound() } } }

private val PLAIN = listOf(AlertKind.FOLLOW to "Somebody follows", AlertKind.GIFT to "Every gift", AlertKind.BIG_GIFT to "", AlertKind.SUBSCRIBE to "Somebody subscribes", AlertKind.SUPER_FAN to "A new Super Fan")
private val SPECIAL = listOf(AlertKind.COMBO to "5 of the same gift from one viewer", AlertKind.TOP to "Two knights fight for Top 1, 2 and 3", AlertKind.TAPPER to "A new first place, from 500 taps", AlertKind.TAPS to "Each viewer, from 500 taps on", AlertKind.GOAL to "Almost there, and reached",
    AlertKind.GUEST to "Your own list, with confetti", AlertKind.SUPER_HERE to "Every time they come", AlertKind.MOD_HERE to "With a shield", AlertKind.FAN_HERE to "With their level", AlertKind.PLAYER to "Who plays next")

/** The cards of [all], and the window in which the sound of one of them is chosen. */
@Composable private fun Kinds(all: List<Pair<AlertKind, String>>, busy: Boolean, setBusy: (Boolean) -> Unit, more: List<@Composable (Modifier) -> Unit> = emptyList()) { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val a = s.alerts; val sounds by app.sounds.collectAsState(); val scope = rememberCoroutineScope(); val testing by app.testing.collectAsState(); var edit by remember { mutableStateOf<AlertKind?>(null) }
    fun set(k: AlertKind, sound: String) { app.saveAlerts { it.withSound(k, sound) }; if (sound.isNotEmpty()) app.previewAlert(k, instead = true) }
    fun pick(k: AlertKind) { scope.launch { pickSound(app, host, setBusy) { set(k, it) } } }
    fun add(k: AlertKind) { if (sounds.isEmpty()) pick(k) else edit = k }
    edit?.let { k -> val r = a.rule(k); AlertDialogBox(k.label, r, sounds, busy, { edit = null }, { app.previewAlert(k) }, { set(k, it) }, { pick(k) }, { n -> app.saveAlerts { it.with(k, n) } }) {
        if (k == AlertKind.GIFT) Choice("Leave out gifts below", a.minGiftCoins, listOf(0, 5, 10, 50, 100, 500), { if (it == 0) "none" else "${Fmt.n(it)} coins" }, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> app.saveAlerts { it.copy(minGiftCoins = v) } }
        if (k == AlertKind.BIG_GIFT) Choice("From", a.bigGiftCoins, listOf(100, 500, 1_000, 5_000, 10_000, a.bigGiftCoins).distinct().sorted(), { "${Fmt.n(it)} coins" }, Modifier.padding(top = 10.dp).fillMaxWidth()) { v -> app.saveAlerts { it.copy(bigGiftCoins = v) } } } }
    Grid(all.map<Pair<AlertKind, String>, @Composable (Modifier) -> Unit> { (k, about) -> { m -> val r = a.rule(k); KindOption(k, if (k == AlertKind.BIG_GIFT) "From ${Fmt.n(a.bigGiftCoins)} coins" else about, r, a.isOn(k), testing, m, r.sound.isNotEmpty() || !k.needsSound, { edit = k }, { add(k) }) { v -> if (v && k.needsSound && r.sound.isEmpty()) add(k) else app.saveAlerts { it.with(k, r.copy(enabled = v)) } } } } + more, if (host.isPhone) 330.dp else 232.dp)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) }

private suspend fun pickSound(app: AppCore, host: UiHost, busy: (Boolean) -> Unit, set: (String) -> Unit) { try { host.pickSound()?.let { (name, file) -> busy(true); set(app.addSound(name, file)) } } catch (e: CancellationException) { throw e } catch (e: Exception) { app.notice.value = Notice("Sound not added: ${e.message}", true) } finally { busy(false) } }

/** A switch for everything on the page, large and first. */
@Composable private fun Master(icon: ImageVector, hue: Int, title: String, about: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().glass(cardRadius).clip(RoundedCornerShape(cardRadius)).actionable(role = Role.Switch) { change(!on) }.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
    HueTile(icon, hue, 42); Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.5.sp)); Muted(about) }; Sw(on, null) }

@Composable private fun AlertsOff() { val app = LocalApp.current; val s by app.settings.collectAsState(); if (!s.alertsOnThisDevice && LocalHost.current.isPhone) Banner("Alerts are switched off on this phone.", Tone.INFO, icon = Icons.Info, action = "Switch on", button = true, onAction = { app.saveSettings { it.copy(alertsOnThisDevice = true) } }) }

@Composable private fun Sounds() { val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val a = s.alerts; val sounds by app.sounds.collectAsState(); val scope = rememberCoroutineScope(); var gift by remember { mutableStateOf<Int?>(null) }; var adding by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    fun change(i: Int, f: (GiftRule) -> GiftRule) = app.saveAlerts { it.copy(giftRules = it.giftRules.mapIndexed { j, o -> if (j == i) f(o) else o }) }
    fun new(n: String) { val name = n.trim(); if (name.isEmpty()) return; val had = a.giftRules.indexOfFirst { it.giftName.equals(name, true) }; if (had >= 0) { gift = had; return }; val at = a.giftRules.size; app.saveAlerts { it.copy(giftRules = it.giftRules + GiftRule(name, it.gift.copy(enabled = true))) }; gift = at }
    gift?.let { i -> a.giftRules.getOrNull(i)?.let { g -> fun sound(v: String) { change(i) { it.copy(rule = it.rule.copy(sound = v)) }; if (v.isNotEmpty()) app.previewAlert(AlertKind.GIFT, g.rule.copy(sound = v), g.giftName, true) }
        AlertDialogBox(g.giftName, g.rule, sounds, busy, { gift = null }, { app.previewAlert(AlertKind.GIFT, g.rule, g.giftName) }, ::sound, { scope.launch { pickSound(app, host, { busy = it }, ::sound) } }, { r -> change(i) { it.copy(rule = r) } }, { app.saveAlerts { it.copy(giftRules = it.giftRules.filterIndexed { j, _ -> j != i }) }; gift = null }) {} } }
    if (adding) GiftChoice(a.giftRules.map { it.giftName }, { adding = false }) { adding = false; new(it) }
    RemoteSoundPanel()
    Master(Icons.VolumeUp, Hue.BLUE, "Alerts on this ${if (host.isPhone) "phone" else "computer"}", if (host.isPhone) "Sounds and pop-ups during your LIVE" else "Normally off: only the phone makes a sound", s.alertsOnThisDevice) { v -> app.saveSettings { it.copy(alertsOnThisDevice = v) } }
    val icons = rememberGifts()
    val own = a.giftRules.mapIndexed<GiftRule, @Composable (Modifier) -> Unit> { i, g -> { m -> Row(m.glass(cardRadius).clip(RoundedCornerShape(cardRadius)).actionable(onClickLabel = "Change ${g.giftName}") { gift = i }.padding(13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.size(58.dp).background(Hue.back(Hue.PINK), RoundedCornerShape(17.dp)), Alignment.Center) { GiftPicture(icons[g.giftName.lowercase()], 44) }
        Column(Modifier.weight(1f)) { Text(g.giftName, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); Muted(if (g.rule.sound.isEmpty()) "No sound" else SoundLibrary.name(g.rule.sound)) }; Icon(Icons.ChevronRight, null, Modifier.size(18.dp), tint = C.link) } } }
    val more: @Composable (Modifier) -> Unit = { m -> val line = C.link.copy(alpha = 0.5f); Column(m.clip(RoundedCornerShape(cardRadius)).drawBehind { drawRoundRect(line, cornerRadius = CornerRadius(20.dp.toPx()), style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())))) }.actionable(role = Role.Button) { adding = true }.padding(15.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { listOf(SimFactory.ROSE, SimFactory.FINGER_HEART, SimFactory.HAT, SimFactory.GALAXY, SimFactory.LION).forEach { GiftPicture(SimFactory.picture(it), 32) } }; Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { Icon(Icons.Add, null, Modifier.size(18.dp), tint = C.link); Text("One gift, own sound", color = C.link, style = MaterialTheme.typography.titleSmall) } } }
    Kinds(PLAIN, busy, { busy = it }, own + more)
    Muted(if (host.isPhone) "Viewers hear the sounds only if your LIVE picks them up. If you share your screen, they may see the pop-ups too." else "The sounds come from this computer only.") }

/** The pictures of the gifts by their name: of those in this LIVE, and of a few well-known ones. */
@Composable private fun rememberGifts(): Map<String, String?> { val snap by LocalApp.current.snapshot.collectAsState(); return remember(snap.giftTypes) { SimFactory.KNOWN.associate { it.name.lowercase() to SimFactory.picture(it) } + snap.giftTypes.filter { it.gift_name != null && it.gift_icon != null }.associate { it.gift_name!!.lowercase() to it.gift_icon } } }

@OptIn(ExperimentalLayoutApi::class) @Composable private fun GiftChoice(had: List<String>, close: () -> Unit, take: (String) -> Unit) { val snap by LocalApp.current.snapshot.collectAsState(); val icons = rememberGifts(); var name by remember { mutableStateOf("") }
    val all = remember(snap.giftTypes, had) { (snap.giftTypes.mapNotNull { it.gift_name } + SimFactory.KNOWN.map { it.name }).distinctBy { it.lowercase() }.filter { n -> had.none { it.equals(n, true) } }.take(12) }
    Sheet("Which gift?", close, { Btn("Next", { take(name) }, primary = true, enabled = name.isNotBlank()) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) {
        FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { all.forEach { n -> Column(Modifier.width(92.dp).clip(RoundedCornerShape(16.dp)).background(C.soft).actionable(role = Role.Button) { take(n) }.padding(8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) { GiftPicture(icons[n.lowercase()], 40); Text(n, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis) } } }
        Field(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = "Another gift", hint = "Its name on TikTok") } } }

@Composable private fun Moments() { var busy by remember { mutableStateOf(false) }; AlertsOff(); Kinds(SPECIAL, busy, { busy = it }) }

// -------------------------------------------------------------------- pop-ups

@Composable internal fun Size(value: PopupSize, change: (PopupSize) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { Text("Size", style = MaterialTheme.typography.titleSmall); Segments(value, PopupSize.entries.map { it to it.label }, change = change) }
@Composable private fun Dial(name: String, shown: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, change: (Float) -> Unit) = Column { Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Text(shown, color = C.link, style = MaterialTheme.typography.titleSmall) }; Slide(value, change, range, steps = steps, about = name) }

@OptIn(ExperimentalLayoutApi::class) @Composable private fun PopupSettings() {
    val app = LocalApp.current; val host = LocalHost.current; val s by app.settings.collectAsState(); val p = s.alerts.popup; val now by rememberTick(); val allowed = remember(now) { host.popups.allowed }; val placing by app.placing.collectAsState(); val testing by app.testing.collectAsState(); var guide by remember { mutableStateOf(false) }
    fun set(f: (PopupConfig) -> PopupConfig) = app.saveAlerts { it.copy(popup = f(it.popup)) }
    if (guide && !allowed) PopupGuide { guide = false }; AlertsOff()
    Master(Icons.OpenWith, Hue.PINK, "Show pop-ups", if (host.isPhone) "Above the TikTok app" else "Above your other windows", p.enabled) { v -> set { it.copy(enabled = v) } }
    if (!p.enabled) return
    if (!allowed) Banner("Not allowed above TikTok yet. Until then pop-ups appear only inside LiveRelay.", Tone.WARN, icon = Icons.Warning, action = "Show me how", button = true, onAction = { guide = true })
    Panel(gap = 12.dp) { Head(if (host.isPhone) "Tap the place" else "Click the place", Icons.Target, Hue.GREEN)
        if (host.popups.turns) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { PlaceScreen(360f to 700f, false, p.upright, p.size, Modifier.weight(0.62f, false).widthIn(max = 170.dp)) { v -> set { it.with(false, v) } }; PlaceScreen(760f to 360f, true, p.sideways, p.size, Modifier.weight(1.2f, false).widthIn(max = 380.dp)) { v -> set { it.with(true, v) } } }
        else PlaceScreen(1120f to 520f, false, p.upright, p.size, Modifier.fillMaxWidth()) { v -> set { it.with(false, v) } }
        FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Show an example", { app.previewRush() }, enabled = !testing, primary = true, icon = Icons.PlayArrow); if (allowed && !s.overlays.alertsLocked) Btn(if (placing) "Stop moving" else "Move it with ${if (host.isPhone) "a finger" else "the mouse"}", { app.placing.value = !placing }, icon = Icons.OpenWith) }
        if (placing) Banner(if (host.isPhone) "Open TikTok now if you like, drag the pop-up to its place and tap Done. Turn the phone to set the other way of holding it." else "Drag the pop-up to its place and click Done.", Tone.INFO) }
    val clear = 100 - p.opacity.coerceAtMost(host.popups.maxOpacity)
    Grid(listOf({ m -> Panel(m, gap = 12.dp) { Dial("Stays", "${p.seconds} s", p.seconds.toFloat(), 2f..10f, 7) { v -> set { it.copy(seconds = Math.round(v)) } }; Dial("See-through", "$clear%", clear.toFloat(), (100 - host.popups.maxOpacity).toFloat()..60f) { v -> set { it.copy(opacity = 100 - Math.round(v / 5) * 5) } } } },
        { m -> Panel(m, gap = 12.dp) { Size(p.size) { v -> set { it.copy(size = v) } }; Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Box(Modifier.weight(1f)) { Toggle("Gift animation", "Every gift comes up large first", p.animate) { v -> set { it.copy(animate = v) } } }; if (p.animate) Play("Try the gift animation", !testing) { app.previewAnimation() } }
            if (p != PopupConfig()) TextBtn("Back to default", { set { PopupConfig() } }) } }), if (host.isPhone) 320.dp else 300.dp) }

// -------------------------------------------------------------------- comments

/** The newest comments above the game, and the one a moderator highlighted. Whether the comments are there is the same on both devices; how they look is for the phone alone. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun CommentSettings() { val app = LocalApp.current; val host = LocalHost.current; val phone = host.isPhone; val s by app.settings.collectAsState(); val c = s.chat; val on by app.chatOn.collectAsState(); val testing by app.testing.collectAsState(); val now by rememberTick(); val allowed = remember(now) { host.popups.allowed }; val h = s.alerts.comment; var guide by remember { mutableStateOf(false) }
    if (guide && !allowed) PopupGuide { guide = false }
    fun set(f: (CommentConfig) -> CommentConfig) = app.saveAlerts { it.copy(comment = f(it.comment)) }
    val chat: @Composable (Modifier) -> Unit = { m -> Panel(m, gap = 12.dp) { Option(Icons.Chat, Hue.SKY, "Comments on screen", chatNote(), on) { app.setChat(it) }
        CommentsScreen(c, true, false, Modifier.fillMaxWidth().graphicsLayer { alpha = if (on) 1f else 0.55f })
        if (phone) { if (!allowed) Btn("Allow above other apps", { guide = true }, primary = true)
            FlowRow(horizontalArrangement = chips, verticalArrangement = chips) { Btn("Show an example", { app.previewChat() }, enabled = !testing, icon = Icons.PlayArrow); if (host.popups.mayAddTile) Btn("Add to quick settings", { host.popups.addTile() }, icon = Icons.Add) }
            Size(c.size) { v -> app.saveChat { it.copy(size = v) } }; Dial(if (c.smoke <= 25) "Clear glass" else "Darker glass", "${c.smoke}%", c.smoke.toFloat(), 0f..60f) { v -> app.saveChat { it.copy(smoke = Math.round(v)) } }
            Muted("Tap the chat icon or a comment for history. Drag the LIVE bar to move it or tap the arrow to fold.") } else Muted("Use Remote overlay preview below to adjust the phone layout.") } }
    val one: @Composable (Modifier) -> Unit = { m -> Panel(m, gap = 12.dp) { Option(Icons.Highlight, Hue.GOLD, "Highlighted comment", "A moderator answers a comment with !\u2060show", h.enabled, s.alerts.popup.enabled) { v -> set { it.copy(enabled = v) }; if (!v) app.comments.clear() }
        val style = s.overlays.card(c)
        CommentsScreen(c.copy(size = style.size, upright = style.portrait, sideways = style.landscape), phone, true,
            Modifier.fillMaxWidth().graphicsLayer { alpha = if (h.enabled && s.alerts.popup.enabled) 1f else 0.55f },
            if (phone || style.locked) null else { y ->
                app.saveSettings { old ->
                    val current = old.overlays.card(old.chat)
                    old.copy(overlays = old.overlays.copy(detachedPortrait = true,
                        highlight = current.copy(portrait = current.portrait.copy(y = y))))
                }
            })
        if (h.enabled && s.alerts.popup.enabled) { Dial("Stays", "${h.seconds} s", h.seconds.toFloat(), 4f..20f, 15) { v -> set { it.copy(seconds = Math.round(v)) } }; Btn("Show an example", { app.previewComment() }, enabled = !testing, icon = Icons.PlayArrow) }
        Muted("Use Highlight in the overlay layout to move or lock it. " + "!\u2060hide takes it away.") } }
    Grid(listOf(chat, one), 350.dp)
    AnnouncementSettings()
    OverlayControls()
}

private val noticeColours = listOf(Color.White, Color(0xFFFFDA85), Color(0xFF85D4FF), Color(0xFF88F3BF), Color(0xFFFFA7CF))

@Composable fun AnnouncementBubble(value: Announcement, modifier: Modifier = Modifier) {
    val scale = value.size.scale
    Clearly(value.text, modifier.widthIn(max = 320.dp).padding(4.dp)
        .clear(17.dp, value.smoke / 100f).gleam(17.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        color = noticeColours[value.colour], style = MaterialTheme.typography.titleSmall.copy(
            fontSize = (15 * scale).sp, lineHeight = (20 * scale).sp), lines = 12, align = TextAlign.Center)
}

@Composable private fun AnnouncementSettings() {
    var second by rememberSaveable { mutableStateOf(false) }
    Segments(second, listOf(false to "Announcement 1", true to "Announcement 2")) { second = it }
    key(second) { AnnouncementEditor(second) }
}

@Composable private fun AnnouncementEditor(second: Boolean) {
    val app = LocalApp.current
    val source = if (second) app.secondAnnouncement else app.announcement
    val layer = if (second) Layer.NOTICE2 else Layer.NOTICE
    val saved by source.collectAsState()
    val defaults = if (second) Announcement.second() else Announcement()
    fun update(f: (Announcement) -> Announcement) = app.announce(f(source.value), second)
    var draft by rememberSaveable(saved.text) { mutableStateOf(saved.text) }
    var wide by rememberSaveable { mutableStateOf(false) }
    val pending = saved.copy(text = draft)
    fun flush() {
        if (draft != saved.text && pending.valid() && source.value.text == saved.text)
            update { it.copy(text = draft) }
    }
    LaunchedEffect(draft) { kotlinx.coroutines.delay(350); flush() }
    val latestFlush by rememberUpdatedState(::flush)
    DisposableEffect(Unit) { onDispose { latestFlush() } }
    val edit: @Composable (Modifier) -> Unit = { m ->
        Panel(m, gap = 12.dp) {
            Option(Icons.Chat, Hue.GOLD, layer.label,
                "Edits appear on the streaming phone during LIVE. Turn off to hide while editing.", saved.enabled) {
                update { old -> old.copy(enabled = it) }
            }
            Field(draft, { if (it.length <= Announcement.LIMIT) draft = it }, Modifier.fillMaxWidth(),
                label = "Message · ${draft.length}/${Announcement.LIMIT}", hint = "Type an announcement", lines = 4, wrong = !pending.valid())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) {
                Muted(if (!pending.valid()) "Use up to four lines" else if (draft != saved.text) "Updating…" else
                    if (saved.visible) "On during LIVE" else "Hidden", Modifier.weight(1f))
                Btn("Clear", { draft = ""; update { it.copy(text = "") } }, enabled = saved.text.isNotEmpty() || draft.isNotEmpty())
            }
            Toggle("Stay", "Lock the announcement in place during LIVE", saved.stay) {
                update { old -> old.copy(stay = it) }
            }
            Size(saved.size) { update { old -> old.copy(size = it) } }
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                noticeColours.forEachIndexed { i, color ->
                    val label = listOf("White", "Gold", "Blue", "Mint", "Pink")[i]
                    Box(Modifier.size(44.dp).hand().selectable(saved.colour == i, role = Role.RadioButton) {
                        update { it.copy(colour = i) }
                    }.semantics { contentDescription = label }.padding(3.dp)
                        .border(if (saved.colour == i) 3.dp else 1.dp, if (saved.colour == i) C.link else Color.Gray, CircleShape)
                        .padding(5.dp).background(color, CircleShape))
                }
            }
            Dial("Glass shade", "${saved.smoke}%", saved.smoke.toFloat(), 0f..90f, 17) {
                update { old -> old.copy(smoke = Math.round(it)) }
            }
        }
    }
    val place: @Composable (Modifier) -> Unit = { m ->
        Panel(m, gap = 12.dp) {
            Text("Preview and position", style = MaterialTheme.typography.titleSmall)
            Segments(wide, listOf(false to "Portrait", true to "Landscape")) { wide = it }
            AnnouncementPreview(pending, wide, Modifier.align(Alignment.CenterHorizontally), layer) { position ->
                if (!source.value.stay) update { it.moved(wide, position) }
            }
            Muted(if (saved.stay) "Turn off Stay to move the announcement." else "Tap or drag to move. Portrait and landscape keep separate positions.")
            Btn("Reset position", { update { it.moved(wide, defaults.place(wide)) } }, enabled = !saved.stay)
        }
    }
    Grid(listOf(edit, place), 350.dp)
}
@Composable private fun Option(icon: ImageVector, hue: Int, title: String, about: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { HueTile(icon, hue, 40); Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp)); Muted(about) }; Sw(on, change, enabled = enabled, about = title) }

// -------------------------------------------------------------------- appearance and data

/** Light is the design LiveRelay was made for; dark is easier on the eyes in a dark room. A small page shows each. */
@Composable fun LookSection() { val app = LocalApp.current; val s by app.settings.collectAsState(); val phone = LocalHost.current.isPhone; val light = listOf(Color(0xFFF1F8FF), Color(0xFFBDDDF9), Color.White, Color(0xFF2364D7)); val dark = listOf(Color(0xFF101216), Color(0xFF294A76), Color(0xFF25282D), Color(0xFF89B9FF))
    Row(Modifier.selectableGroup(), Arrangement.spacedBy(if (phone) 10.dp else 12.dp)) { Look.entries.forEach { l -> val on = s.look == l; val shape = RoundedCornerShape(cardRadius)
        Column(Modifier.weight(1f).glass(cardRadius).clip(shape).border(if (on) 2.5.dp else 0.dp, if (on) C.accent else Color.Transparent, shape).selectable(on, role = Role.RadioButton) { app.saveSettings { it.copy(look = l) } }) {
            Row(Modifier.fillMaxWidth().height(if (phone) 74.dp else 112.dp)) { (if (l == Look.LIGHT) listOf(light) else if (l == Look.DARK) listOf(dark) else listOf(light, dark)).forEach { c -> Row(Modifier.weight(1f).fillMaxHeight().background(Brush.linearGradient(listOf(c[0], c[1]))).padding(if (phone) 8.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
                val piece = RoundedCornerShape(5.dp); Box(Modifier.weight(0.3f).fillMaxHeight().background(c[2], piece)); Column(Modifier.weight(0.7f), Arrangement.spacedBy(6.dp)) { Box(Modifier.fillMaxWidth().weight(0.7f).background(c[2], piece)); Box(Modifier.fillMaxWidth(0.6f).weight(0.5f).background(c[3], piece)); Box(Modifier.fillMaxWidth().weight(1f).background(c[2], piece)) } } } }
            Text(if (l == Look.AUTO) (if (phone) "Like phone" else "Like Windows") else l.label, Modifier.fillMaxWidth().padding(if (phone) 9.dp else 11.dp), color = if (on) C.link else C.text, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge, maxLines = 1) } } } }

@Composable fun DataSettings() {
    val app = LocalApp.current; val s by app.settings.collectAsState(); var key by remember(s.apiKey) { mutableStateOf(s.apiKey) }; var show by remember { mutableStateOf(false) }; var wipe by remember { mutableStateOf(false) }; val st by app.production.monitor.state.collectAsState(); val now by rememberTick()
    val size by produceState<Pair<Long, Int>?>(null, now / 10_000) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.databaseBytes() to app.production.store.sessions().size } }
    if (wipe) Ask("Delete every recorded LIVE?", "All sessions, gifters and events on this device are removed. This cannot be undone.", "Delete everything", true, { wipe = false }) { app.viewing.value = null; app.production.store.deleteAllSessions(); app.notice.value = Notice("All recorded LIVEs were deleted") }
    Grid(listOf({ m -> Panel(m, gap = 11.dp) { Head("Connection key", Icons.Key, Hue.GOLD) { Muted("Optional") }; Muted("The free service Euler Stream has a daily limit. With your own free key from eulerstream.com the limit is yours alone.")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = chips) { Field(key, { key = it.trim() }, Modifier.weight(1f), label = "Key", secret = !show, trailing = { IconButton({ show = !show }) { Icon(Icons.Visibility, if (show) "Hide" else "Show", Modifier.size(20.dp), tint = if (show) C.link else C.muted) } }); Btn("Save", { app.saveSettings { it.copy(apiKey = key) }; app.notice.value = Notice("Key saved") }, Modifier.heightIn(min = 54.dp), enabled = key != s.apiKey) } } },
        { m -> Panel(m, gap = 11.dp) { Head("Stored on this ${if (LocalHost.current.isPhone) "phone" else "computer"}", Icons.Data, Hue.SKY); size?.let { (b, n) -> Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Number(Fmt.bytes(b), 28, Modifier.weight(1f, false)); Muted(if (n == 1) "1 LIVE" else "${Fmt.n(n)} LIVEs", Modifier.padding(bottom = 4.dp)) } }
            Choice("Keep raw messages", s.rawDays, listOf(1, 3, 7, 14, 30), { if (it == 1) "1 day" else "$it days" }, Modifier.fillMaxWidth()) { v -> app.saveSettings { it.copy(rawDays = v) } }; Btn("Delete all recorded LIVEs", { wipe = true }, danger = true, enabled = !st.phase.active, icon = Icons.Delete) } }), 320.dp) }

/** Who made LiveRelay, and which version it is. */
@Composable fun AboutSection(modifier: Modifier = Modifier, words: Boolean = true) { val app = LocalApp.current; val phone = LocalHost.current.isPhone
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(if (phone) 14.dp else 11.dp), Alignment.CenterVertically) { Image(rememberVectorPainter(Icons.Mark), if (words) null else "Made by Nizam", Modifier.size(if (phone) 58.dp else 32.dp)); if (words) Column { Text("Made by Nizam", style = MaterialTheme.typography.displaySmall.copy(fontSize = if (phone) 27.sp else 17.sp, lineHeight = if (phone) 32.sp else 22.sp), maxLines = 1); Muted("LiveRelay ${app.platform.version}") } } }

// -------------------------------------------------------------------- windows

@Composable internal fun AlertDialogBox(title: String, r: AlertRule, sounds: List<String>, busy: Boolean, close: () -> Unit, test: () -> Unit, choose: (String) -> Unit, add: () -> Unit, set: (AlertRule) -> Unit, delete: (() -> Unit)? = null, more: @Composable () -> Unit) {
    val app = LocalApp.current; val host = LocalHost.current; val notice by app.notice.collectAsState(); val opened = remember { System.currentTimeMillis() }; var drop by remember { mutableStateOf<String?>(null) }; val testing by app.testing.collectAsState()
    drop?.let { d -> Ask("Delete the sound “${SoundLibrary.name(d)}”?", "It is removed from LiveRelay and from every alert that uses it. Your original file is not touched.", "Delete", true, { drop = null }) { app.deleteSound(d) } }
    Sheet(title, close, { Btn("Done", close, primary = true) }, { Row(horizontalArrangement = chips) { if (delete != null) Btn("Delete", delete, danger = true); Btn("Test", test, enabled = !testing, icon = Icons.PlayArrow) } }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            (listOf("") + (sounds + r.sound).filter { it.isNotEmpty() }.distinct()).forEach { x -> val on = x == r.sound
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { choose(x) }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).border(if (on) 6.dp else 1.5.dp, if (on) C.accent else C.muted, CircleShape)); Text(SoundLibrary.name(x), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); if (x.isNotEmpty()) IconButton({ drop = x }) { Icon(Icons.Delete, "Delete ${SoundLibrary.name(x)}", Modifier.size(20.dp), tint = C.muted) } }; Line() }
            Btn(if (busy) "Preparing the sound…" else "Add a sound", add, Modifier.padding(top = 10.dp), enabled = !busy, icon = Icons.Add)
            notice?.takeIf { it.error && it.at > opened }?.let { Banner(it.text, Tone.ERROR, Modifier.padding(top = 8.dp), Icons.Error) }
            if (r.sound.isNotEmpty()) { Text("Volume ${r.volume}%", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall); Slide(r.volume.toFloat(), { set(r.copy(volume = it.toInt())) }, 0f..100f, about = "Volume") }
            Toggle("Show a pop-up", null, r.popup) { set(r.copy(popup = it)) }; Line()
            if (host.isPhone) { Toggle("Vibrate", null, r.vibrate) { set(r.copy(vibrate = it)) }; Line() }
            more()
        } }
}

/** How to let pop-ups appear above TikTok, with both system pages one press away. It stays open behind them, and the caller closes it once the permission is there. */
@Composable fun PopupGuide(close: () -> Unit) { val popups = LocalHost.current.popups
    Sheet("Show pop-ups above TikTok", close, { Btn("Open the setting", { popups.askPermission() }, primary = true) }, { TextBtn("Close", close) }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Step(1, if (popups.opensList) "Tap Open the setting. In the list, choose LiveRelay." else "Tap Open the setting.")
            Step(2, "Turn the switch on, then come back here.")
            if (popups.mayRefuse) Column(Modifier.fillMaxWidth().background(C.warnBg, MaterialTheme.shapes.medium).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("“App was denied access”, or the switch is grey?", color = C.warn, style = MaterialTheme.typography.titleSmall)
                Text("Android does this to apps that were not installed from a store. Nothing is broken.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
                Step(1, "Tap Open app info.")
                Step(2, "Tap ⋮ at the top right, then Allow restricted settings. Confirm with your PIN or fingerprint.")
                Step(3, "Come back and tap Open the setting again.")
                Btn("Open app info", { popups.openAppInfo() }, color = C.raised)
                Muted("Nothing under ⋮? Try to turn the switch on once first. The choice appears after Android has refused it.")
            }
        }
    }
}
@Composable private fun Step(n: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.size(24.dp).background(C.selected, CircleShape), contentAlignment = Alignment.Center) { Text("$n", color = C.link, style = MaterialTheme.typography.labelMedium) }
    Text(text, Modifier.weight(1f).padding(top = 2.dp), color = C.text, style = MaterialTheme.typography.bodyMedium)
}
