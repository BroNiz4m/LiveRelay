package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalDensity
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
    var adding by remember { mutableStateOf(false) }; var setup by remember { mutableStateOf(false) }; var open by remember { mutableStateOf<Player?>(null) }; var part by rememberSaveable { mutableIntStateOf(0) }; val vips by app.vips.collectAsState()
    val here = ignored.filter { it.sessionId == list.sessionId }; val refused = here.filter { it.why == IgnoredCommand.Why.NOT_ALLOWED }; val problem = here.firstOrNull { it.why != IgnoredCommand.Why.NOT_ALLOWED }
    if (adding) AddPlayers(list) { adding = false }; if (setup) PlayerSetup(refused) { setup = false }
    open?.let { p -> PlayerDetails(p, list.vip(p), { open = null }) { app.setPlayer(p.game_id, PlayerState.REMOVED); open = null } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 840.dp && list.done.isNotEmpty(); val inner = if (wide) 12.dp else side - 8.dp
        Column(Modifier.fillMaxSize()) {
            Segments(part, listOf(0 to "Players", 1 to (if (LocalDensity.current.fontScale > 1.15f && LocalHost.current.isPhone) "IDs" else "IDs in chat"), 2 to vips.count { it.active(list.since ?: System.currentTimeMillis()) }.let { if (it == 0) "VIP" else "VIP · ${Fmt.n(it)}" }), Modifier.padding(start = side, end = side, top = 2.dp, bottom = 8.dp).widthIn(max = 560.dp)) { part = it }
            if (part == 1) IdsInChat(list, vips, Modifier.weight(1f)) else if (part == 2) VipPage(vips, list.since, Modifier.weight(1f)) else {
            Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("${Fmt.n(list.waiting.size)} waiting", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Btn("Add", { adding = true }, primary = true, enabled = list.sessionId != null, icon = Icons.Add); IconBtn(Icons.Settings, "Commands and who can use them") { setup = true } }
            Column(Modifier.padding(horizontal = side)) { val gap = Modifier.padding(bottom = 10.dp)
                if (problem != null) Banner(problem(problem), Tone.WARN, gap, Icons.Warning, "Close", true, { lane.store.forgetIgnored(problem.user.id) })
                if (list.earlier.isNotEmpty()) Banner(if (list.earlier.size == 1) "${list.earlier[0].displayName} was still waiting when the last LIVE stopped." else "${list.earlier.size} players were still waiting when the last LIVE stopped.", Tone.INFO, gap, Icons.History, "Bring here", true, { app.bringPlayers() })
                if (refused.isNotEmpty() && list.waiting.isEmpty() && list.done.isEmpty()) Banner((if (refused.size == 1) "${who(refused[0].user)} wrote a command, but has no moderator mark." else "${refused.size} people without a moderator mark wrote a command."), Tone.INFO, gap, Icons.Info, "Choose", true, { setup = true }) }
            Row(Modifier.weight(1f).padding(start = if (wide) side else 0.dp, end = if (wide) side else 0.dp, bottom = if (wide) 18.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val waiting: @Composable (Modifier) -> Unit = { m -> Listing(m, padding = PaddingValues(top = if (wide) 8.dp else 0.dp, bottom = 20.dp)) {
                    if (list.waiting.isEmpty()) item { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) { Empty(if (list.sessionId == null) "No LIVE yet" else "Nobody is waiting", (if (list.sessionId == null) "Connect to a LIVE first. " else "") + "When a moderator or the owner of the LIVE writes this in the chat, the player appears here:", icon = Icons.SportsEsports)
                        Text("${PlayerCommands.ADD} Akim 737373737", Modifier.background(C.tonal, MaterialTheme.shapes.small).padding(horizontal = 16.dp, vertical = 11.dp), color = C.link, style = MaterialTheme.typography.titleSmall); Spacer(Modifier.height(24.dp)) } }
                    itemsIndexed(list.waiting, key = { _, p -> "w" + p.game_id }) { i, p -> PlayerRow("${i + 1}", p, list.vip(p), inner, i == 0, { open = p }) { Btn("Done", { app.setPlayer(p.game_id, PlayerState.DONE) }, primary = i == 0) } }
                    if (!wide) played(list, side, inner, { open = it }) { app.setPlayer(it.game_id, PlayerState.WAITING) } } }
                if (!wide) waiting(Modifier.fillMaxSize()) else { val card = MaterialTheme.shapes.large
                    waiting(Modifier.weight(3f).fillMaxHeight().clip(card).border(1.dp, C.border, card)); Listing(Modifier.weight(2f).fillMaxHeight().clip(card).background(C.surface), padding = PaddingValues(bottom = 12.dp)) { played(list, 20.dp, inner, { open = it }) { app.setPlayer(it.game_id, PlayerState.WAITING) } } }
            }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.played(list: PlayerList, side: Dp, inner: Dp, open: (Player) -> Unit, undo: (Player) -> Unit) {
    val done = list.done; if (done.isEmpty()) return
    item { Section("Already played · ${Fmt.n(done.size)}", Modifier.padding(start = side, end = side, top = 14.dp)) {} }
    itemsIndexed(done, key = { _, p -> "d" + p.game_id }) { _, p -> PlayerRow(null, p, list.vip(p), inner, false, { open(p) }) { TextBtn("Undo", { undo(p) }) } }
}

/** [next]: whose turn it is, which has to be found at a glance. */
@Composable private fun PlayerRow(number: String?, p: Player, vip: Vip?, side: Dp, next: Boolean, open: () -> Unit, action: @Composable () -> Unit) = Column(Modifier.padding(horizontal = side)) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(if (next) C.surface2 else androidx.compose.ui.graphics.Color.Transparent).clickable(onClickLabel = "Details", onClick = open).padding(start = 8.dp, end = 8.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (number != null) Text(number, Modifier.widthIn(min = 22.dp).padding(end = 9.dp), color = if (next) C.link else C.muted, style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Column(Modifier.weight(1f)) {
            NameLine(p.displayName, vip != null, if (number == null || p.name.isEmpty()) C.muted else C.text, if (number == null) FontWeight.Medium else FontWeight.SemiBold)
            // On a narrow screen with large letters the server goes to a second line: an ID that is cut off is useless.
            Text(buildAnnotatedString { append(p.game_id); p.server?.let { withStyle(SpanStyle(C.muted, fontWeight = FontWeight.Normal)) { append(" ($it)") } } }, color = if (number == null) C.muted else C.link, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (vip != null) VipLeft(vip)
        }
        CopyButton(p.game_id); action()
    }
    if (!next) Line(Modifier.padding(horizontal = 8.dp)) else Spacer(Modifier.height(4.dp))
}

/** Viewers who wrote their game ID. The moderator copies the command and sends it: only the chat reaches the list on every device. */
@Composable private fun IdsInChat(list: PlayerList, vips: List<Vip>, modifier: Modifier) { val app = LocalApp.current; val ids by app.idsInChat.collectAsState(); val side = edge; var find by remember { mutableStateOf("") }; val device = if (LocalHost.current.isPhone) "phone" else "computer"
    val waiting = remember(list) { list.waiting.mapTo(HashSet()) { Vips.key(it.game_id) } }; val played = remember(list) { list.done.mapTo(HashSet()) { Vips.key(it.game_id) } }; val active = remember(vips, list.since) { vips.filter { it.active(list.since ?: System.currentTimeMillis()) } }
    val n = find.trim(); val shown = if (n.isEmpty()) ids else ids.filter { n in it.gameId || it.name.contains(n, true) || it.text.contains(n, true) }
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = side, end = side, top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("${Fmt.n(ids.size)} ${if (ids.size == 1) "ID" else "IDs"} from viewers", style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ids.isNotEmpty()) Muted("Copy gives you “${PlayerCommands.ADD} name ID” to send in the chat: then every LiveRelay on this LIVE adds the player. Add changes only the list on this $device."); if (ids.size > 8) SearchField(find, "Name or ID", Modifier.fillMaxWidth()) { find = it } }
        Listing(Modifier.fillMaxWidth().weight(1f), feedState(shown.firstOrNull()?.at)) {
            if (ids.isEmpty()) item { Empty("No IDs yet", (if (list.sessionId == null) "Connect to a LIVE first. " else "") + "When a viewer writes a game ID of seven digits or more in the chat, it appears here. Phone numbers are left out.", icon = Icons.Chat) } else if (shown.isEmpty()) item { Empty("Nobody found", "No viewer with this name or ID.", icon = Icons.Search) }
            items(shown.size, key = { shown[it].gameId }) { i -> val c = shown[i]; val k = Vips.key(c.gameId); Column(Modifier.padding(horizontal = side)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { NameLine(c.name.ifEmpty { "No name" }, Vips.find(active, c.gameId, c.name) != null, C.text, FontWeight.SemiBold)
                        Text(buildAnnotatedString { append(c.gameId); c.server?.let { withStyle(SpanStyle(C.muted, fontWeight = FontWeight.Normal)) { append(" ($it)") } } }, color = C.link, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${Fmt.time(c.at)} · ${c.text.take(120)}", color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    CopyButton(c.command, "Copy ${c.command}"); if (k in waiting) Badge(Icons.Check, "Waiting", C.link) else if (k in played) TextBtn("Again", { app.addPlayers(listOf(c.asPlayer)) }) else Btn("Add", { app.addPlayers(listOf(c.asPlayer)) }) }
                Line() } }
        }
    }
}

/** Says for a moment that it worked: not every phone shows that by itself. */
@Composable private fun CopyButton(text: String, label: String = "Copy the ID") { val host = LocalHost.current; var done by remember { mutableIntStateOf(0) }; LaunchedEffect(done) { if (done > 0) { delay(1_500); done = 0 } }
    IconButton({ host.copy(text); done++ }) { if (done > 0) Icon(Icons.CheckCircle, "Copied", Modifier.size(22.dp), tint = C.link) else Icon(Icons.ContentCopy, label, Modifier.size(19.dp), tint = C.muted) } }

private fun who(u: EventUser) = u.nickname?.takeIf { it.isNotBlank() } ?: u.handle?.let { "@$it" } ?: "Someone"
private fun problem(c: IgnoredCommand) = "“${c.text.trim().take(60)}” from ${who(c.user)}: " + if (c.why == IgnoredCommand.Why.NO_ID) "the ID is missing." else "nobody on the list has this ID or name."

@Composable private fun PlayerDetails(p: Player, vip: Vip?, close: () -> Unit, remove: () -> Unit) { val all by LocalApp.current.vips.collectAsState(); val known = vip ?: Vips.find(all, p.game_id, p.name); var form by remember { mutableStateOf(false) }
    if (form) return VipForm(known, close, p.name, p.game_id)
    Sheet(p.displayName, close, { Btn("Close", close) }, { Btn("Remove from the list", remove, danger = true, icon = Icons.Delete) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) {
    KeyValue("ID", p.game_id); p.server?.let { KeyValue("Server", it) }; KeyValue("Added by", p.added_by ?: "hand, in LiveRelay"); KeyValue("Added at", Fmt.time(p.added_at), line = p.done_at != null); p.done_at?.let { KeyValue("Played", Fmt.time(it), line = false) } }
        if (known != null) Muted("VIP: " + vipStatus(known, known === vip)); Btn(if (known != null) "Change the VIP" else "Make VIP", { form = true }, icon = Icons.Star) } } }

@Composable private fun AddPlayers(list: PlayerList, close: () -> Unit) { val app = LocalApp.current; var text by remember { mutableStateOf("") }; val new = remember(text) { PlayerCommands.parse(text).filterIsInstance<PlayerCommand.Add>().ifEmpty { PlayerCommands.read(text) } }; val focus = remember { FocusRequester() }
    // The window is drawn a moment after this runs, and asking for the cursor before that is an error.
    LaunchedEffect(Unit) { repeat(20) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect } }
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
        Toggle("Pop-up when somebody is added", if (s.alertsOnThisDevice && s.alerts.enabled) "Without a sound" else "Alerts are switched off on this ${if (host.isPhone) "phone" else "computer"}", s.alerts.player.enabled) { v -> app.saveAlerts { it.copy(player = it.player.copy(enabled = v)) } }
        Muted("Comments sent while LiveRelay is not connected are missed. Add those players by hand.")
    } }
}
@Composable private fun Command(text: String, about: String) = Column(Modifier.padding(vertical = 8.dp)) { Text(text, color = C.link, style = MaterialTheme.typography.titleSmall); Muted(about) }

// -------------------------------------------------------------------- VIP

@Composable private fun NameLine(name: String, vip: Boolean, color: androidx.compose.ui.graphics.Color, weight: FontWeight) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Text(name, Modifier.weight(1f, fill = false), color = color, style = MaterialTheme.typography.titleSmall.copy(fontWeight = weight), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (vip) Row(Modifier.background(C.warnBg, MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Icons.StarFull, null, Modifier.size(12.dp), tint = C.gold); Text("VIP", color = C.warn, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** [active]: still a VIP, perhaps only because the LIVE in which the last day ended is not over. */
private fun vipStatus(v: Vip, active: Boolean): String { val now = System.currentTimeMillis(); val m = v.matches; val u = v.until
    return if (m != null) (if (m > 0) "${Fmt.n(m)} ${if (m == 1) "match" else "matches"} left" else "Ended, no matches left")
        else if (u == null) "Ended" else if (now >= u) (if (active) "Last day was ${Fmt.day(u - 1)}, VIP until this LIVE is over" else "Ended on ${Fmt.day(u - 1)}")
        else if (Vips.daysLeft(u, now) == 0) "Last day today" else "Until ${Fmt.day(u - 1)}" }
private fun vipEndsSoon(v: Vip) = v.matches?.let { it <= 1 } ?: (Vips.daysLeft(v.until ?: 0, System.currentTimeMillis()) == 0)

/** What is left, under the player's ID, with the button for one match less where it is needed: beside the match just played. */
@OptIn(ExperimentalLayoutApi::class) @Composable private fun VipLeft(v: Vip) { val app = LocalApp.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Text(vipStatus(v, true), Modifier.align(Alignment.CenterVertically), color = if (vipEndsSoon(v)) C.warn else C.muted, style = MaterialTheme.typography.bodySmall); if (v.matches != null) TextBtn("−1 match", { app.useVipMatch(v.id) }) } }

/** The players the owner of the LIVE lets go first, typed in by hand. */
@Composable private fun VipPage(all: List<Vip>, since: Long?, modifier: Modifier) { val app = LocalApp.current; val side = edge; val at = since ?: System.currentTimeMillis()
    var adding by remember { mutableStateOf(false) }; var edit by remember { mutableStateOf<Vip?>(null) }; var find by remember { mutableStateOf("") }
    if (adding) VipForm(null, { adding = false }); edit?.let { v -> VipForm(v, { edit = null }) }
    val shown = if (find.isBlank()) all else all.filter { it.name.contains(find.trim(), true) || it.note.contains(find.trim(), true) || Vips.nameKey(find).let { k -> k.isNotEmpty() && k in Vips.nameKey(it.name) } }; val (active, ended) = shown.partition { it.active(at) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text(all.count { it.active(at) }.let { "${Fmt.n(it)} ${if (it == 1) "VIP" else "VIPs"}" }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1); Btn("Add a VIP", { adding = true }, primary = true, icon = Icons.Add) }
        if (all.size > 8) SearchField(find, "Name or note", Modifier.fillMaxWidth().padding(start = side, end = side, bottom = 8.dp)) { find = it }
        Listing(Modifier.fillMaxWidth().weight(1f)) {
            if (all.isEmpty()) item { Empty("No VIPs yet", "Add the players who may go first, for some days or for a number of matches. When a moderator writes ${PlayerCommands.ADD} with the same name, they move in front of the others.", icon = Icons.Star) }
            else if (shown.isEmpty()) item { Empty("Nobody found", "No VIP has this name or note.", icon = Icons.Search) }
            items(active.size, key = { "v" + active[it].id }) { i -> VipRow(active[i], true, side - 8.dp, { edit = active[i] }) { app.useVipMatch(active[i].id) } }
            if (ended.isNotEmpty()) { item { Section("Ended · ${Fmt.n(ended.size)}", Modifier.padding(start = side, end = side, top = 14.dp)) {} }; items(ended.size, key = { "e" + ended[it].id }) { i -> VipRow(ended[i], false, side - 8.dp, { edit = ended[i] }) {} } }
            if (all.isNotEmpty()) item { Muted("Kept on this ${if (LocalHost.current.isPhone) "phone" else "computer"} only. Other phones and computers do not know these VIPs.", Modifier.padding(horizontal = side, vertical = 14.dp)) }
        }
    }
}
@Composable private fun VipRow(v: Vip, active: Boolean, side: Dp, edit: () -> Unit, use: () -> Unit) = Column(Modifier.padding(horizontal = side)) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClickLabel = "Edit", onClick = edit).padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f)) { NameLine(v.displayName, active, if (active) C.text else C.muted, FontWeight.SemiBold)
            Text(vipStatus(v, active) + if (v.note.isEmpty()) "" else " · ${v.note}", color = if (active && vipEndsSoon(v)) C.warn else C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        if (active && v.matches != null) Btn("−1", use); TextBtn(if (active) "Edit" else "Renew", edit)
    }
    Line(Modifier.padding(horizontal = 8.dp))
}

/** [old]: the VIP to change, or null for a new one, which may start with a player's [name0] and [id0]. */
@Composable private fun VipForm(old: Vip?, close: () -> Unit, name0: String = "", id0: String = "") { val app = LocalApp.current; val all by app.vips.collectAsState(); val now = remember { System.currentTimeMillis() }
    val had = remember { old?.matches ?: old?.until?.takeIf { now < it }?.let { Vips.daysLeft(it, now) } }
    var name by remember { mutableStateOf(old?.name ?: name0) }; var byMatch by remember { mutableStateOf(old?.matches != null) }; var amount by remember { mutableStateOf(had?.takeIf { it > 0 || old?.until != null }?.toString() ?: "") }; var note by remember { mutableStateOf(old?.note ?: "") }; var ask by remember { mutableStateOf(false) }
    if (ask && old != null) return Ask("Remove this VIP?", "${old.displayName}: ${vipStatus(old, false).replaceFirstChar(Char::lowercase)}. This cannot be undone.", "Remove", true, { ask = false }) { app.removeVip(old.id); close() }
    val id = old?.gameId?.ifEmpty { null } ?: id0; val clean = name.trim(); val named = Vips.nameKey(clean).isNotEmpty() || clean.isEmpty() && old?.gameId?.isNotEmpty() == true; val n = amount.toIntOrNull(); val right = n != null && n in (if (old == null) 1 else 0)..(if (byMatch) Vips.MAX_MATCHES else Vips.MAX_DAYS); val other = all.firstOrNull { it.id != old?.id && Vips.same(it, Vip(id, clean)) }
    // The same number of days as before means that nothing was changed, not that they start again.
    val until = if (byMatch || !right) null else if (old?.until != null && n == had) old.until else Vips.endOf(n!!, now)
    fun save() { if (!named || !right) return; app.saveVip(Vip(id, clean, until, if (byMatch) n else null, note.trim(), old?.addedAt?.takeIf { it > 0 } ?: now, old?.id.orEmpty())); close() }
    Sheet(if (old == null) "Add a VIP" else "Change the VIP", close, { Btn("Save", ::save, primary = true, enabled = named && right) }, { if (old == null) TextBtn("Cancel", close) else Btn("Remove", { ask = true }, danger = true, icon = Icons.Delete) }) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Field(name, { name = it.take(PlayerCommands.MAX_NAME) }, Modifier.fillMaxWidth(), label = "Name")
        if (other != null) Banner("${other.displayName} is a VIP already. Saving replaces that one.", Tone.WARN, icon = Icons.Warning)
        else Muted("Write it as the moderator does after ${PlayerCommands.ADD}. Capital letters and emoji make no difference." + if (id.isNotEmpty()) " The game ID ${id} counts as well." else "")
        Segments(byMatch, listOf(false to "By days", true to "By matches")) { if (it != byMatch) { byMatch = it; amount = if (it == (old?.matches != null)) had?.takeIf { h -> h > 0 }?.toString() ?: "" else "" } }
        Field(amount, { v -> amount = v.filter { it in '0'..'9' }.take(4) }, Modifier.fillMaxWidth(), label = if (byMatch) "How many matches" else "How many days, from today", wrong = amount.isNotEmpty() && !right, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        Muted(if (byMatch) "Press −1 after every match. It does not count by itself." else if (until != null) "VIP until the end of ${Fmt.day(until - 1)}." else "The days pass by themselves.")
        Field(note, { note = it.take(100) }, Modifier.fillMaxWidth(), label = "Note (optional)")
    } }
}
