package app.liverelay.core.recovery

import app.liverelay.core.model.Versions

/** What we know about the other app's monitoring, from its last heartbeat. */
data class PeerHealth(val beat: Beat, val receivedAt: Long) {
    /** "Healthy backup" is about proof, not about being online (docs/RECOVERY_PROTOCOL.md §6). */
    fun backupFor(roomId: String?, now: Long): Boolean =
        roomId != null && now - receivedAt <= 15_000 && beat.connected && beat.roomId == roomId && !beat.updating && (beat.quietFor ?: Long.MAX_VALUE) + (now - receivedAt) <= 60_000
}

/**
 * Makes sure two paired apps do not install updates at the same time. Best effort, not atomic: when the connection
 * between them breaks at the wrong moment, both can be out for a short time.
 */
class LeaseBook(private val clock: () -> Long = System::currentTimeMillis) {
    data class Held(val id: String, val until: Long)
    private var granted: Held? = null
    private var mine: Held? = null
    private var asking = false
    var expiredUnreturned = false; private set

    @Synchronized private fun expire() { val now = clock(); granted?.let { if (now >= it.until) { granted = null; expiredUnreturned = true } }; mine?.let { if (now >= it.until) mine = null } }

    @Synchronized fun answer(m: LeaseMsg, iAmHealthyInRoom: String?): LeaseMsg {
        expire()
        return when (m.op) {
            "REQUEST" -> {
                val why = when {
                    mine != null || asking -> "UPDATING_MYSELF"
                    granted != null && granted!!.id != m.id -> "ALREADY_GRANTED"
                    iAmHealthyInRoom == null || iAmHealthyInRoom != m.roomId -> "NOT_MONITORING_THIS_LIVE"
                    else -> null
                }
                if (why == null) { granted = Held(m.id, clock() + m.ttlMs.coerceIn(60_000, MAX_TTL)); expiredUnreturned = false }
                m.copy(granted = why == null, reason = why)
            }
            // Accepted at any time and any number of times.
            "RESUMED", "RELEASE" -> { if (granted?.id == m.id) granted = null; expiredUnreturned = false; m.copy(granted = true) }
            else -> m.copy(granted = false, reason = "UNSUPPORTED")
        }
    }

    /** Null while the other app is updating: we are its backup and must keep running. */
    @Synchronized fun begin(): LeaseMsg? { expire(); if (granted != null || mine != null || asking) return null; asking = true; return LeaseMsg("REQUEST", java.util.UUID.randomUUID().toString(), ttlMs = MAX_TTL) }
    @Synchronized fun finish(answer: LeaseMsg?) { asking = false; if (answer?.granted == true) mine = Held(answer.id, clock() + MAX_TTL) }
    @Synchronized fun endMine() { mine = null; asking = false }
    val isGuarding: Boolean @Synchronized get() { expire(); return granted != null }
    val isUpdating: Boolean @Synchronized get() { expire(); return mine != null || asking }

    companion object { const val MAX_TTL = 600_000L }
}

object Negotiation {
    /** The protocol version both sides speak, or null. */
    fun choose(peer: Hello, min: Int = Versions.RECOVERY_PROTOCOL_MIN, max: Int = Versions.RECOVERY_PROTOCOL): Int? {
        val (pMin, pMax) = peer.protocol.takeIf { it.size == 2 } ?: return null
        return minOf(max, pMax).takeIf { it >= maxOf(min, pMin) }
    }
}
