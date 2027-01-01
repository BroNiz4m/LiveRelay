package app.liverelay.ui

import app.liverelay.core.monitor.Monitor
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.liverelay.core.model.EventUser
import app.liverelay.core.players.*
import app.liverelay.db.Player
import kotlinx.coroutines.delay

/** People a moderator chose in the LIVE chat, in the order they were chosen. */
@Composable fun PlayersScreen() {
    val app = LocalApp.current; val list by app.players.collectAsState(); val lane by app.lane.collectAsState(); val ignored by lane.store.ignoredCommands.collectAsState(); val side = edge
    var adding by remember { mutableStateOf(false) }; var setup by remember { mutableStateOf(false) }; var open by remember { mutableStateOf<Player?>(null) }; var part by rememberSaveable { mutableIntStateOf(0) }; var newVip by remember { mutableStateOf(false) }; val vips by app.vips.collectAsState()
    val here = ignored.filter { it.sessionId == list.sessionId }; val refused = here.filter { it.why == IgnoredCommand.Why.NOT_ALLOWED }; val problem = here.firstOrNull { it.why != IgnoredCommand.Why.NOT_ALLOWED }
    if (adding) AddPlayers(list) { adding = false }; if (setup) PlayerSetup(refused) { setup = false }
    open?.let { p -> PlayerDetails(p, list.vip(p), { open = null }) { app.setPlayer(p.game_id, PlayerState.REMOVED); open = null } }
    val active = vips.count { it.active(list.since ?: System.currentTimeMillis()) }; val phone = LocalHead.current == null; val tabs = listOf(0 to if (list.waiting.isEmpty()) "Players" else "Players · ${Fmt.n(list.waiting.size)}", 1 to if (active == 0) "VIP" else "VIP · ${Fmt.n(active)}")
    val tools: @Composable RowScope.() -> Unit = { if (part == 0) { Btn("Add", { adding = true }, primary = true, enabled = list.sessionId != null, icon = Icons.Add); IconBtn(Icons.Settings, "Commands and who can use them") { setup = true } } else { val closed by app.listsClosed.collectAsState(); if (!closed) Btn("Add a VIP", { newVip = true }, primary = true, icon = Icons.Add) } }
    if (!phone) Top({ m -> Segments(part, tabs, m.widthIn(max = 280.dp)) { part = it } }) { tools() }
    val next = list.waiting.firstOrNull(); val after = list.waiting.drop(1); val done: (Player) -> Unit = { app.setPlayer(it.game_id, PlayerState.DONE) }; val back: (Player) -> Unit = { app.setPlayer(it.game_id, PlayerState.WAITING) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val width = maxWidth; val wide = width >= 860.dp; val high = maxHeight
        Column(Modifier.fillMaxSize()) {
            if (phone) Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 2.dp, bottom = 11.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { if (!largeText && width >= 340.dp) { Segments(part, tabs, Modifier.weight(1f).widthIn(max = 560.dp)) { part = it }; tools() } else Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { Segments(part, tabs) { part = it }; Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { tools() } } }
            if (part == 1) { VipPage(vips, list.since, Modifier.weight(1f), newVip) { newVip = false }; return@Column }
            Column(Modifier.padding(horizontal = side)) { val gap = Modifier.padding(bottom = 10.dp); ListsClosed(gap)
                if (problem != null) Banner(problem(problem), Tone.WARN, gap, Icons.Warning, "Close", true, { lane.store.forgetIgnored(problem.user.id) })
                if (list.earlier.isNotEmpty()) Banner(if (list.earlier.size == 1) "${list.earlier[0].displayName} was still waiting when the last LIVE stopped." else "${list.earlier.size} players were still waiting when the last LIVE stopped.", Tone.INFO, gap, Icons.History, "Bring here", true, { app.bringPlayers() })
                if (refused.isNotEmpty() && list.waiting.isEmpty() && list.done.isEmpty()) Banner((if (refused.size == 1) "${who(refused[0].user)} wrote a command, but has no moderator mark." else "${refused.size} people without a moderator mark wrote a command."), Tone.INFO, gap, Icons.Info, "Choose", true, { setup = true }) }
            val nobody: @Composable (Modifier) -> Unit = { m -> Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Empty(if (list.sessionId == null) "No LIVE right now" else "Nobody is waiting", "When a moderator or the owner of the LIVE writes this in the chat, the player appears here:", icon = Icons.SportsEsports)
                Text("${PlayerCommands.ADD} Akim 737373737", Modifier.background(C.tonal, MaterialTheme.shapes.small).padding(horizontal = 16.dp, vertical = 11.dp), color = C.link, style = MaterialTheme.typography.titleSmall); Spacer(Modifier.height(24.dp)) } }
            // The others: two beside each other where there is room.
            val others: androidx.compose.foundation.lazy.LazyListScope.(Int, Dp) -> Unit = { n, s -> val m = Modifier.padding(horizontal = s, vertical = 5.dp); val gap = Arrangement.spacedBy(11.dp)
                if (after.isNotEmpty()) item(key = "next") { Head("Next", null, modifier = Modifier.padding(horizontal = s)) { Muted("${Fmt.n(after.size)} waiting") } }
                val rows = after.withIndex().chunked(n); items(rows.size, key = { "w" + rows[it][0].value.game_id }) { r -> Row(m.height(IntrinsicSize.Max), gap) { rows[r].forEach { (i, p) -> PlayerCard(i + 2, p, list.vip(p), Modifier.weight(1f).fillMaxHeight(), { open = p }) { IconBtn(Icons.Check, "Done") { done(p) } } }; repeat(n - rows[r].size) { Spacer(Modifier.weight(1f)) } } }
                if (list.done.isNotEmpty()) item(key = "played") { Head("Already played", null, modifier = Modifier.padding(start = s, end = s, top = 10.dp)) { Muted(Fmt.n(list.done.size)) } }
                val old = list.done.chunked(n); items(old.size, key = { "d" + old[it][0].game_id }) { r -> Row(m.height(IntrinsicSize.Max), gap) { old[r].forEach { p -> PlayerCard(null, p, list.vip(p), Modifier.weight(1f).fillMaxHeight(), { open = p }) { TextBtn("Undo", { back(p) }) } }; repeat(n - old[r].size) { Spacer(Modifier.weight(1f)) } } }
                if (next != null || list.done.isNotEmpty()) item(key = "same") { SharedState(Modifier.padding(horizontal = s, vertical = 12.dp)) } }
            if (next == null && list.done.isEmpty()) { Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = LocalNavSpace.current)) { nobody(Modifier.fillMaxWidth()) }; return@Column }
            if (wide) Row(Modifier.weight(1f).padding(start = side, end = side, bottom = 16.dp), Arrangement.spacedBy(16.dp)) { Box(Modifier.weight(5f).fillMaxHeight()) { if (next == null) nobody(Modifier.fillMaxSize().glass(cardRadius)) else NowPlaying(next, list.vip(next), Modifier.fillMaxSize(), if (high < 460.dp) 1 else 2, { open = next }) { done(next) } }; Listing(Modifier.weight(7f).fillMaxHeight(), padding = PaddingValues(end = 14.dp, bottom = 8.dp)) { others(if (width >= 1280.dp) 2 else 1, 0.dp) } }
            else Listing(Modifier.weight(1f)) { item(key = "now") { if (next == null) nobody(Modifier.fillMaxWidth()) else NowPlaying(next, list.vip(next), Modifier.padding(start = side, end = side, bottom = 8.dp).fillMaxWidth(), if (width >= 560.dp) 0 else 1, { open = next }) { done(next) } }; others(if (width >= 760.dp) 2 else 1, side) } }
    }
}

/** Whose turn it is: it has to be found at a glance, and the ID is typed into the game from here. [size]: 0 is one line, 2 fills a large card. */
@Composable private fun NowPlaying(p: Player, vip: Vip?, modifier: Modifier, size: Int, open: () -> Unit, done: () -> Unit) { val shape = RoundedCornerShape(cardRadius); val gold = vip != null
    val frame = modifier.glass(cardRadius).clip(shape).background(Brush.linearGradient(listOf((if (gold) C.gold else C.accent).copy(alpha = if (C.dark) 0.34f else 0.26f), Color.Transparent), Offset.Zero, Offset(700f, 900f))).clickable(onClickLabel = "Details", onClick = open)
    val name: @Composable (Boolean) -> Unit = { mid -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp, if (mid) Alignment.CenterHorizontally else Alignment.Start)) { Text(p.displayName, Modifier.weight(1f, false), style = MaterialTheme.typography.headlineSmall.copy(fontSize = if (size == 2) 28.sp else 22.sp, lineHeight = if (size == 2) 34.sp else 28.sp), maxLines = 1, overflow = TextOverflow.Ellipsis); if (gold) Icon(Icons.Crown, "VIP", Modifier.size(24.dp), tint = C.gold) } }
    val id: @Composable (Modifier, TextAlign, Int) -> Unit = { m, a, n -> Column(m) { Number(p.game_id, n, Modifier.fillMaxWidth(), C.text, a); p.server?.let { Text("Server $it", Modifier.fillMaxWidth(), color = C.muted, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = if (size == 2) 18.sp else 15.sp), textAlign = a) } } }
    if (size == 0) Row(frame.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { UiAvatar(p.displayName, null, 60); Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Pill("Playing now", Hue.BLUE); name(false); if (vip != null) VipLeft(vip) }; id(Modifier.width(210.dp), TextAlign.End, 32); CopyBtn(p.game_id); Btn("Done", done, primary = true, icon = Icons.Check) }
    else Column(frame.padding(if (size == 2) 20.dp else 16.dp), Arrangement.spacedBy(if (size == 2) 12.dp else 9.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Pill("Playing now", Hue.BLUE)
        Box(if (gold) Modifier.border(3.dp, C.gold, androidx.compose.foundation.shape.CircleShape).padding(5.dp) else Modifier) { UiAvatar(p.displayName, null, if (size == 2) 92 else 68) }; name(true); id(Modifier.fillMaxWidth(), TextAlign.Center, if (size == 2) 46 else 38); if (vip != null) VipLeft(vip)
        Row(Modifier.padding(top = if (size == 2) 8.dp else 3.dp), Arrangement.spacedBy(10.dp)) { CopyBtn(p.game_id); Btn("Done", done, primary = true, icon = Icons.Check) } } }
@Composable private fun CopyBtn(text: String) { val host = LocalHost.current; var done by remember { mutableIntStateOf(0) }; LaunchedEffect(done) { if (done > 0) { delay(1_500); done = 0 } }; Btn(if (done > 0) "Copied" else "Copy ID", { host.copy(text); done++ }, icon = if (done > 0) Icons.CheckCircle else Icons.ContentCopy, color = C.raised) }

/** Somebody who waits, with their place in the queue, or without a number somebody who has played. */
@Composable private fun PlayerCard(number: Int?, p: Player, vip: Vip?, modifier: Modifier, open: () -> Unit, action: @Composable () -> Unit) { val old = number == null; val shape = RoundedCornerShape(cardRadius); val slim = LocalHost.current.isPhone && !old
    val frame = modifier.glass(cardRadius).clip(shape).then(if (vip != null && !old) Modifier.background(C.gold.copy(alpha = 0.12f)).border(1.5.dp, C.gold.copy(alpha = 0.7f), shape) else Modifier).clickable(onClickLabel = "Details", onClick = open).padding(start = 13.dp, end = 9.dp, top = 11.dp, bottom = 11.dp)
    val line: @Composable (Modifier) -> Unit = { m -> Row(m, Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
        if (number != null && !slim) Fixed { Text("$number", Modifier.widthIn(min = 22.dp), color = if (number == 2) C.link else C.muted, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.Center) }; Box(Modifier.graphicsLayer { alpha = if (old) 0.6f else 1f }) { UiAvatar(p.displayName, null, if (old) 36 else if (slim) 48 else 44); if (slim) Fixed { Box(Modifier.align(Alignment.BottomStart).offset((-6).dp, 5.dp).heightIn(min = 23.dp).widthIn(min = 23.dp).background(if (number == 2) C.accent else C.raised, CircleShape).border(1.5.dp, if (number == 2) C.raised else C.line, CircleShape).padding(horizontal = 5.dp), Alignment.Center) { Text("$number", color = if (number == 2) C.onAccent else C.text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), maxLines = 1) } } }
        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(p.displayName, Modifier.weight(1f, false), color = if (old) C.muted else C.text, style = MaterialTheme.typography.titleSmall.copy(fontSize = if (old) 15.sp else 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis); if (vip != null) Icon(Icons.Crown, "VIP", Modifier.size(17.dp), tint = C.gold) }
            // An ID that is cut off or broken in two is useless, so it is written smaller where it does not fit, and the server goes below it.
            val below = slim && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.12f; val server = p.server; val size = MaterialTheme.typography.bodyLarge
            BasicText(buildAnnotatedString { append(p.game_id); if (server != null && !below) withStyle(SpanStyle(C.muted, fontWeight = FontWeight.Normal)) { append(" ($server)") } }, Modifier.fillMaxWidth(), size.copy(color = if (old) C.muted else C.link, fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(10.sp, 15.5.sp, 0.5.sp))
            if (server != null && below) Muted("Server $server")
            if (vip != null && !slim) VipLeft(vip) }
        if (slim) Row { CopyButton(p.game_id); action() } else { CopyButton(p.game_id); action() } } }
    if (slim && vip != null) Column(frame) { line(Modifier.fillMaxWidth()); val app = LocalApp.current; Row(Modifier.fillMaxWidth().padding(start = 59.dp, end = 6.dp, top = if (vip.matches != null) 0.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) { Text(vipStatus(vip, true), Modifier.weight(1f), color = if (vipEndsSoon(vip)) C.warn else C.muted, style = MaterialTheme.typography.bodySmall); if (vip.matches != null) TextBtn("−1 match", { app.useVipMatch(vip.id) }) } } else line(frame) }

/** Says for a moment that it worked: not every phone shows that by itself. */
@Composable private fun CopyButton(text: String) { val host = LocalHost.current; var done by remember { mutableIntStateOf(0) }; LaunchedEffect(done) { if (done > 0) { delay(1_500); done = 0 } }
    IconButton({ host.copy(text); done++ }) { if (done > 0) Icon(Icons.CheckCircle, "Copied", Modifier.size(22.dp), tint = C.link) else Icon(Icons.ContentCopy, "Copy the ID", Modifier.size(19.dp), tint = C.muted) } }

private fun who(u: EventUser) = u.nickname?.takeIf { it.isNotBlank() } ?: u.handle?.let { "@$it" } ?: "Someone"
private fun problem(c: IgnoredCommand) = "“${c.text.trim().take(60)}” from ${who(c.user)}: " + if (c.why == IgnoredCommand.Why.NO_ID) "the ID is missing." else "nobody on the list has this ID or name."

@Composable private fun PlayerDetails(p: Player, vip: Vip?, close: () -> Unit, remove: () -> Unit) { val all by LocalApp.current.vips.collectAsState(); val known = vip ?: Vips.find(all, p.game_id, p.name); var form by remember { mutableStateOf(false) }
    if (form) return VipForm(known, close, p.name, p.game_id)
    Sheet(p.displayName, close, { Btn("Close", close) }, { Btn("Remove from the list", remove, danger = true, icon = Icons.Delete) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) {
    KeyValue("ID", p.game_id); p.server?.let { KeyValue("Server", it) }; KeyValue("Added by", p.added_by ?: "hand, in LiveRelay"); KeyValue("Added at", Fmt.time(p.added_at), line = p.done_at != null); p.done_at?.let { KeyValue("Played", Fmt.time(it), line = false) } }
        if (known != null) Muted("VIP: " + vipStatus(known, known === vip)); Btn(if (known != null) "Change the VIP" else "Make VIP", { form = true }, icon = Icons.Star) } } }

@Composable private fun AddPlayers(list: PlayerList, close: () -> Unit) { val app = LocalApp.current; var text by remember { mutableStateOf("") }; val new = remember(text) { PlayerCommands.parse(text).filterIsInstance<PlayerCommand.Add>().ifEmpty { PlayerCommands.read(text) } }; val focus = remember { FocusRequester() }
    CursorAt(focus)
    fun add() { if (new.isNotEmpty()) { app.addPlayers(new); close() } }
    Sheet("Add a player", close, { Btn(if (new.size > 1) "Add ${new.size}" else "Add", ::add, primary = true, enabled = new.isNotEmpty()) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(text, { text = it.take(2_000) }, Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed) { add(); true } else false }, label = "Name and ID", hint = "Akim 737373737 (1234)", lines = 5)
        if (new.isEmpty()) { if (text.isBlank()) Muted("The number in brackets is the server; leave it out if the game has none.") else Banner("The ID is missing.", Tone.WARN, icon = Icons.Warning) }
        if (new.isNotEmpty()) Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) { new.take(20).forEachIndexed { i, n -> if (i > 0) Line(); val there = list.waiting.any { it.game_id.equals(n.gameId, true) }; Column(Modifier.padding(vertical = 8.dp)) { Text(n.name.ifEmpty { "No name" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("ID ${n.gameId}" + (n.server?.let { " · server $it" } ?: "") + if (there) " · already waiting" else "", color = if (there) C.warn else C.muted, style = MaterialTheme.typography.bodySmall) } } }
    } }
}

/** The commands, and who may use them besides those TikTok itself marks. */
@Composable private fun PlayerSetup(refused: List<IgnoredCommand>, close: () -> Unit) { val app = LocalApp.current; val s by app.settings.collectAsState(); var name by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf(false) }; val host = LocalHost.current
    fun allow(n: String): Boolean = app.allowHelper(n).also { wrong = !it }
    Sheet("Player list", close, { Btn("Close", close) }, null) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section("Written in the LIVE chat") { Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) { Command("${PlayerCommands.ADD} Akim 737373737", "Puts Akim on the list"); Line(); Command("${PlayerCommands.ADD} Akim 737373737 (1234)", "The same, with a server number"); Line(); Command("${PlayerCommands.REMOVE} 737373737", "Takes this player off the list") }; Muted("Several players in one comment: put a comma between them. !mod works like ${PlayerCommands.ADD}.", Modifier.padding(top = 8.dp)) }
        Section("Who can use them") {
            Badge(Icons.CheckCircle, "Moderators, by TikTok's own mark", C.link, Modifier.padding(vertical = 5.dp)); Badge(Icons.CheckCircle, "The owner of the LIVE", C.link, Modifier.padding(vertical = 5.dp))
            s.playerHelpers.forEach { h -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Badge(Icons.CheckCircle, "@$h", C.link, Modifier.weight(1f)); IconButton({ app.removeHelper(h) }) { Icon(Icons.Close, "Remove @$h", Modifier.size(18.dp), tint = C.muted) } } }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(name, { name = it.take(100); wrong = false }, Modifier.weight(1f), hint = "TikTok username", wrong = wrong); Btn("Allow", { if (allow(name)) name = "" }, enabled = name.isNotBlank()) }
            Text(if (wrong) "This is not a TikTok username." else "Only needed for someone who is not a moderator. Use the @username, not the display name.", Modifier.padding(top = 6.dp), color = if (wrong) C.error else C.muted, style = MaterialTheme.typography.bodySmall) }
        refused.mapNotNull { it.user.handle?.let { h -> it.user to h } }.take(5).let { l -> if (l.isNotEmpty()) Section("Wrote a command without a moderator mark") { l.forEach { (u, h) -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(who(u), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Muted("@$h") }; Btn("Allow", { allow(h) }) } } } }
        Toggle("Show the queue as a pop-up", if (s.alertsOnThisDevice && s.alerts.enabled) "Without a sound" else "Alerts are switched off on this ${if (host.isPhone) "phone" else "computer"}", s.alerts.player.enabled) { v -> app.saveAlerts { it.copy(player = it.player.copy(enabled = v)) } }
    } }
}
@Composable private fun Command(text: String, about: String) = Column(Modifier.padding(vertical = 8.dp)) { Text(text, color = C.link, style = MaterialTheme.typography.titleSmall); Muted(about) }

// -------------------------------------------------------------------- VIP

/** [active]: still a VIP, perhaps only because the LIVE in which the last day ended is not over. */
private fun vipStatus(v: Vip, active: Boolean): String { val now = System.currentTimeMillis(); val m = v.matches; val u = v.until
    return if (m != null) (if (m > 0) "${Fmt.n(m)} ${if (m == 1) "match" else "matches"} left" else "Ended, no matches left")
        else if (u == null) "Ended" else if (now >= u) (if (active) "Last day was ${Fmt.day(u - 1)}, VIP until this LIVE is over" else "Ended on ${Fmt.day(u - 1)}")
        else if (Vips.daysLeft(u, now) == 0) "Last day today" else "Until ${Fmt.day(u - 1)}" }
private fun vipEndsSoon(v: Vip) = v.matches?.let { it <= 1 } ?: (Vips.daysLeft(v.until ?: 0, System.currentTimeMillis()) == 0)

/** What is left, under the player's ID, with the button for one match less where it is needed: beside the match just played. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun VipLeft(v: Vip) { val app = LocalApp.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Text(vipStatus(v, true), Modifier.align(Alignment.CenterVertically), color = if (vipEndsSoon(v)) C.warn else C.muted, style = MaterialTheme.typography.bodySmall); if (v.matches != null) TextBtn("−1 match", { app.useVipMatch(v.id) }) } }

/** The players the owner of the LIVE lets go first, typed in by hand: a card for each member. */
@Composable private fun VipPage(all: List<Vip>, since: Long?, modifier: Modifier, adding: Boolean, added: () -> Unit) { val app = LocalApp.current; val side = edge; val at = since ?: System.currentTimeMillis(); val closed by app.listsClosed.collectAsState(); var new by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Vip?>(null) }; var find by remember { mutableStateOf("") }
    if (adding || new) VipForm(null, { new = false; added() }); edit?.let { v -> VipForm(v, { edit = null }) }
    val shown = if (find.isBlank()) all else all.filter { it.name.contains(find.trim(), true) || it.note.contains(find.trim(), true) || Vips.nameKey(find).let { k -> k.isNotEmpty() && k in Vips.nameKey(it.name) } }; val (active, ended) = shown.partition { it.active(at) }; val grid = rememberLazyGridState(); val phone = LocalHost.current.isPhone
    Column(modifier.fillMaxWidth()) { ListsClosed(Modifier.padding(start = side, end = side, bottom = 10.dp))
        if (all.size > 8) SearchField(find, "Name or note", Modifier.fillMaxWidth().padding(start = side, end = side, bottom = 10.dp)) { find = it }
        Box(Modifier.fillMaxWidth().weight(1f)) { LazyVerticalGrid(GridCells.Adaptive(if (phone) 300.dp else 310.dp), Modifier.fillMaxSize(), grid, PaddingValues(start = side, end = side, top = 2.dp, bottom = 20.dp + LocalNavSpace.current), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) { val whole: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
            if (all.isEmpty()) item(span = whole) { Empty("No VIPs yet", "Players who go first, for some days or a number of matches.", icon = Icons.Crown) } else if (shown.isEmpty()) item(span = whole) { Empty("Nobody found", "No VIP has this name or note.", icon = Icons.Search) }
            items(active.size, key = { "v" + active[it].id }) { i -> VipCard(active[i], true, { edit = active[i] }) { app.useVipMatch(active[i].id) } }
            if (find.isBlank() && !closed) item(key = "new") { val c = C.gold; Row(Modifier.fillMaxWidth().heightIn(min = 92.dp).clip(RoundedCornerShape(cardRadius)).drawBehind { drawRoundRect(c.copy(alpha = 0.8f), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))), cornerRadius = CornerRadius(20.dp.toPx()), topLeft = Offset(1.dp.toPx(), 1.dp.toPx()), size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx())) }.clickable(role = Role.Button) { new = true }.padding(16.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon(Icons.Add, null, Modifier.size(22.dp), tint = C.coins); Text("Add a VIP", color = C.coins, style = MaterialTheme.typography.titleSmall) } }
            if (ended.isNotEmpty()) { item(span = whole) { Head("Ended", null, modifier = Modifier.padding(top = 6.dp)) { Muted(Fmt.n(ended.size)) } }; items(ended.size, key = { "e" + ended[it].id }) { i -> VipCard(ended[i], false, { edit = ended[i] }) {} } }
            if (all.isNotEmpty()) item(span = whole) { SharedState(Modifier.padding(vertical = 4.dp)) } }
            LocalBar.current(grid, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) } } }
/** Days left as a ring that empties, matches left as so many gamepads. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun VipCard(v: Vip, active: Boolean, edit: () -> Unit, use: () -> Unit) { val shape = RoundedCornerShape(cardRadius); val soon = active && vipEndsSoon(v); val now = System.currentTimeMillis(); val c = C.gold
    val m = v.matches
    Row(Modifier.fillMaxWidth().heightIn(min = 104.dp).glass(cardRadius).clip(shape).then(if (active) Modifier.background(Brush.linearGradient(listOf(c.copy(alpha = if (C.dark) 0.26f else 0.30f), c.copy(alpha = 0.04f)))).border(1.5.dp, c.copy(alpha = 0.65f), shape) else Modifier).clickable(onClickLabel = "Edit", onClick = edit).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.graphicsLayer { alpha = if (active) 1f else 0.55f }) { UiAvatar(v.displayName, null, 50) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { Text(v.displayName, Modifier.weight(1f, false), color = if (active) C.text else C.muted, style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis); if (active) Icon(Icons.Crown, "VIP", Modifier.size(18.dp), tint = c) }
            Text(vipStatus(v, active) + if (v.note.isEmpty()) "" else " · ${v.note}", color = if (soon) C.warn else C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (active && m != null && m in 1..6) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(m) { Icon(Icons.SportsEsports, null, Modifier.size(19.dp), tint = if (soon) C.warn else C.coins) } }
            FlowRow(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) { if (active && m != null) Btn("−1 match", use); Btn(if (active) "Edit" else "Renew", edit, primary = !active) } }
        val u = v.until; if (active && u != null) { val left = Vips.daysLeft(u, now); val whole = Vips.daysLeft(u, minOf(v.addedAt.takeIf { it > 0 } ?: now, now)).coerceAtLeast(1); Ring(left.toFloat() / whole, if (soon) Hue.RED else Hue.GOLD, "$left", if (left == 1) "day" else "days") } else if (active && m != null) Column(Modifier.width(56.dp), horizontalAlignment = Alignment.CenterHorizontally) { Fixed { Text(Fmt.n(m), style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 36.sp), color = if (soon) C.warn else C.text) }; Fixed { Text(if (m == 1) "match" else "matches", color = C.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1) } } } }

/** [old]: the VIP to change, or null for a new one, which may start with a player's [name0] and [id0]. */
@Composable private fun VipForm(old: Vip?, close: () -> Unit, name0: String = "", id0: String = "") { val app = LocalApp.current; val all by app.vips.collectAsState(); val now = remember { System.currentTimeMillis() }
    var account by remember { mutableStateOf(old?.tiktok.orEmpty()) }
    val username = Monitor.cleanUsername(account)
    val validAccount = account.isBlank() || username != null
    val had = remember { old?.matches ?: old?.until?.takeIf { now < it }?.let { Vips.daysLeft(it, now) } }
    var name by remember { mutableStateOf(old?.name ?: name0) }; var byMatch by remember { mutableStateOf(old?.matches != null) }; var amount by remember { mutableStateOf(had?.takeIf { it > 0 || old?.until != null }?.toString() ?: "") }; var note by remember { mutableStateOf(old?.note ?: "") }; var ask by remember { mutableStateOf(false) }
    if (ask && old != null) return Ask("Remove this VIP?", "${old.displayName}: ${vipStatus(old, false).replaceFirstChar(Char::lowercase)}. This cannot be undone.", "Remove", true, { ask = false }) { app.removeVip(old.id); close() }
    val id = old?.gameId?.ifEmpty { null } ?: id0; val clean = name.trim(); val named = Vips.nameKey(clean).isNotEmpty() || clean.isEmpty() && old?.gameId?.isNotEmpty() == true; val n = amount.toIntOrNull(); val right = n != null && n in (if (old == null) 1 else 0)..(if (byMatch) Vips.MAX_MATCHES else Vips.MAX_DAYS); val other = all.firstOrNull { it.id != old?.id && Vips.same(it, Vip(id, clean)) }
    // The same number of days as before means that nothing was changed, not that they start again.
    val until = if (byMatch || !right) null else if (old?.until != null && n == had) old.until else Vips.endOf(n!!, now)
    fun save() { if (!named || !right || !validAccount) return; app.saveVip(Vip(id, clean, until, if (byMatch) n else null, note.trim(), old?.addedAt?.takeIf { it > 0 } ?: now, old?.id.orEmpty(), username.orEmpty())); close() }
    Sheet(if (old == null) "Add a VIP" else "Change the VIP", close, { Btn("Save", ::save, primary = true, enabled = named && right && validAccount) }, { if (old == null) TextBtn("Cancel", close) else Btn("Remove", { ask = true }, danger = true, icon = Icons.Delete) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Field(name, { name = it.take(PlayerCommands.MAX_NAME) }, Modifier.fillMaxWidth(), label = "Name")
        if (other != null) Banner("${other.displayName} is a VIP already. Saving replaces that one.", Tone.WARN, icon = Icons.Warning)
        else Muted("Write it as the moderator does after ${PlayerCommands.ADD}." + if (id.isNotEmpty()) " The game ID ${id} counts as well." else "")
        Field(account, { account = it.take(25) }, Modifier.fillMaxWidth(), label = "TikTok @user (optional)")
        if (!validAccount) Muted("Enter a TikTok username, e.g. @player.name")
        else Muted("For the chat badge. Leave blank if the name above is your TikTok username.")
        Segments(byMatch, listOf(false to "By days", true to "By matches")) { if (it != byMatch) { byMatch = it; amount = if (it == (old?.matches != null)) had?.takeIf { h -> h > 0 }?.toString() ?: "" else "" } }
        Field(amount, { v -> amount = v.filter { it in '0'..'9' }.take(4) }, Modifier.fillMaxWidth(), label = if (byMatch) "How many matches" else "How many days, from today", wrong = amount.isNotEmpty() && !right, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        Muted(if (byMatch) "Press −1 after every match. It does not count by itself." else if (until != null) "VIP until the end of ${Fmt.day(until - 1)}." else "The days pass by themselves.")
        Field(note, { note = it.take(100) }, Modifier.fillMaxWidth(), label = "Note (optional)")
    } }
}
