package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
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
    var adding by remember { mutableStateOf(false) }; var setup by remember { mutableStateOf(false) }; var open by remember { mutableStateOf<Player?>(null) }
    val here = ignored.filter { it.sessionId == list.sessionId }; val refused = here.filter { it.why == IgnoredCommand.Why.NOT_ALLOWED }; val problem = here.firstOrNull { it.why != IgnoredCommand.Why.NOT_ALLOWED }
    if (adding) AddPlayers(list) { adding = false }; if (setup) PlayerSetup(refused) { setup = false }
    open?.let { p -> PlayerDetails(p, { open = null }) { app.setPlayer(p.game_id, PlayerState.REMOVED); open = null } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth >= 840.dp && list.done.isNotEmpty(); val inner = if (wide) 12.dp else side - 8.dp
        Column(Modifier.fillMaxSize()) {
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
                    itemsIndexed(list.waiting, key = { _, p -> "w" + p.game_id }) { i, p -> PlayerRow("${i + 1}", p, inner, i == 0, { open = p }) { Btn("Done", { app.setPlayer(p.game_id, PlayerState.DONE) }, primary = i == 0) } }
                    if (!wide) played(list.done, side, inner, { open = it }) { app.setPlayer(it.game_id, PlayerState.WAITING) } } }
                if (!wide) waiting(Modifier.fillMaxSize()) else { val card = MaterialTheme.shapes.large
                    waiting(Modifier.weight(3f).fillMaxHeight().clip(card).border(1.dp, C.border, card)); Listing(Modifier.weight(2f).fillMaxHeight().clip(card).background(C.surface), padding = PaddingValues(bottom = 12.dp)) { played(list.done, 20.dp, inner, { open = it }) { app.setPlayer(it.game_id, PlayerState.WAITING) } } }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.played(done: List<Player>, side: Dp, inner: Dp, open: (Player) -> Unit, undo: (Player) -> Unit) {
    if (done.isEmpty()) return
    item { Section("Already played · ${Fmt.n(done.size)}", Modifier.padding(start = side, end = side, top = 14.dp)) {} }
    itemsIndexed(done, key = { _, p -> "d" + p.game_id }) { _, p -> PlayerRow(null, p, inner, false, { open(p) }) { TextBtn("Undo", { undo(p) }) } }
}

/** [next]: whose turn it is, which has to be found at a glance. */
@Composable private fun PlayerRow(number: String?, p: Player, side: Dp, next: Boolean, open: () -> Unit, action: @Composable () -> Unit) = Column(Modifier.padding(horizontal = side)) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(if (next) C.surface2 else androidx.compose.ui.graphics.Color.Transparent).clickable(onClickLabel = "Details", onClick = open).padding(start = 8.dp, end = 8.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (number != null) Text(number, Modifier.widthIn(min = 22.dp).padding(end = 9.dp), color = if (next) C.link else C.muted, style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Column(Modifier.weight(1f)) {
            Text(p.displayName, color = if (number == null || p.name.isEmpty()) C.muted else C.text, style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (number == null) FontWeight.Medium else FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // On a narrow screen with large letters the server goes to a second line: an ID that is cut off is useless.
            Text(buildAnnotatedString { append(p.game_id); p.server?.let { withStyle(SpanStyle(C.muted, fontWeight = FontWeight.Normal)) { append(" ($it)") } } }, color = if (number == null) C.muted else C.link, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        CopyButton(p.game_id); action()
    }
    if (!next) Line(Modifier.padding(horizontal = 8.dp)) else Spacer(Modifier.height(4.dp))
}

/** Says for a moment that it worked: not every phone shows that by itself. */
@Composable private fun CopyButton(text: String) { val host = LocalHost.current; var done by remember { mutableIntStateOf(0) }; LaunchedEffect(done) { if (done > 0) { delay(1_500); done = 0 } }
    IconButton({ host.copy(text); done++ }) { if (done > 0) Icon(Icons.CheckCircle, "Copied", Modifier.size(22.dp), tint = C.link) else Icon(Icons.ContentCopy, "Copy the ID", Modifier.size(19.dp), tint = C.muted) } }

private fun who(u: EventUser) = u.nickname?.takeIf { it.isNotBlank() } ?: u.handle?.let { "@$it" } ?: "Someone"
private fun problem(c: IgnoredCommand) = "“${c.text.trim().take(60)}” from ${who(c.user)}: " + if (c.why == IgnoredCommand.Why.NO_ID) "the ID is missing." else "nobody on the list has this ID or name."

@Composable private fun PlayerDetails(p: Player, close: () -> Unit, remove: () -> Unit) = Sheet(p.displayName, close, { Btn("Close", close) }, { Btn("Remove from the list", remove, danger = true, icon = Icons.Delete) }) { Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 5.dp)) {
    KeyValue("ID", p.game_id); p.server?.let { KeyValue("Server", it) }; KeyValue("Added by", p.added_by ?: "hand, in LiveRelay"); KeyValue("Added at", Fmt.time(p.added_at), line = p.done_at != null); p.done_at?.let { KeyValue("Played", Fmt.time(it), line = false) } } }

@Composable private fun AddPlayers(list: PlayerList, close: () -> Unit) { val app = LocalApp.current; var text by remember { mutableStateOf("") }; val new = remember(text) { PlayerCommands.parse(text).filterIsInstance<PlayerCommand.Add>().ifEmpty { PlayerCommands.read(text) } }; val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { focus.requestFocus() }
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
