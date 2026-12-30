package app.liverelay.core.players

import app.liverelay.core.model.EventUser
import app.liverelay.db.Player

object PlayerState { const val WAITING = "WAITING"; const val DONE = "DONE"; const val REMOVED = "REMOVED" }

val Player.displayName: String get() = name.ifEmpty { "No name" }

/**
 * Everything the Players page shows about one LIVE. [earlier]: who was still waiting when the LIVE before this one stopped.
 * [vips]: the players in it who are VIPs with something left, by their game ID. [since]: when the LIVE being recorded was joined; a VIP whose last day ends during it stays one until it is over.
 */
data class PlayerList(val sessionId: String? = null, val waiting: List<Player> = emptyList(), val done: List<Player> = emptyList(), val earlier: List<Player> = emptyList(),
    val vips: Map<String, Vip> = emptyMap(), val since: Long? = null) {
    fun vip(p: Player): Vip? = vips[p.game_id]
}

/** A comment with a command that changed nothing. Kept in memory only, to be shown on the Players page. */
data class IgnoredCommand(val sessionId: String, val user: EventUser, val text: String, val at: Long, val why: Why) {
    enum class Why { NOT_ALLOWED, NO_ID, NOT_ON_LIST }
}
