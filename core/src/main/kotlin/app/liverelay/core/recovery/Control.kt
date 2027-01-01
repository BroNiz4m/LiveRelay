package app.liverelay.core.recovery

import app.liverelay.core.alerts.*
import app.liverelay.core.team.ScreenTarget
import kotlinx.serialization.Serializable

// Paths contain only paired device IDs, starting at the next hop and ending at the phone.
// A route can disappear. Never substitute a different phone for an offline target.
@Serializable data class ScreenRoute(
    val target: ScreenTarget, val path: List<String>, val layout: OverlayLayout?,
    val phase: String, val chat: String?, val problem: String?, val syncedAt: Long?
)
@Serializable data class RemoteSound(val name: String, val volume: Int, val enabled: Boolean)
@Serializable data class Control(
    val target: String, val action: String, val path: List<String> = emptyList(),
    val edit: OverlayEdit? = null, val comment: CommentAsk? = null,
    val kind: AlertKind? = null, val value: Int = 0, val text: String = "",
    val upload: String = "", val sounds: Map<AlertKind, RemoteSound> = emptyMap(),
    val muted: Boolean = false
)
internal fun routes(here: String, peers: List<PeerStatus>): List<ScreenRoute> = peers.asSequence()
    .filter { it.online && it.hello?.remote == true }
    .flatMap { p ->
        val h = p.hello!!
        val b = p.health?.beat ?: return@flatMap emptySequence()
        sequence {
            if (h.platform == "android") yield(ScreenRoute(ScreenTarget(h.deviceId, p.name), listOf(h.deviceId),
                b.layout, b.phase, b.chat, b.overlayIssue, p.lastSyncAt))
            for (r in b.screens.take(16)) {
                if (!r.target.valid() || r.path.size !in 1..4 || r.path.last() != r.target.id || here in r.path || h.deviceId in r.path) continue
                yield(r.copy(path = listOf(h.deviceId) + r.path))
            }
        }
    }.sortedBy { it.path.size }.distinctBy { it.target.id }.take(16).toList()
