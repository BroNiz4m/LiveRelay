package app.liverelay.core.monitor

import app.liverelay.core.model.RawMessage

/** Access to a LIVE. Replaceable: nothing outside the implementation knows how TikTok is reached. */
interface LiveConnector {
    suspend fun lookup(username: String): Lookup

    /**
     * Connects and delivers messages until the connection ends. Returns normally when the server closes it and throws
     * [ConnectorException] on failure. Cancelling the coroutine closes the connection.
     */
    suspend fun stream(room: Room, cursor: String?, sink: Sink)

    interface Sink {
        /** Connection is open. [serverNow] is TikTok's clock if it told us. */
        suspend fun opened(serverNow: Long?)
        suspend fun messages(batch: List<RawMessage>, cursor: String?)
        /** Called once for every request to the signing service, which has a daily quota. */
        fun signRequest()
    }
}

data class Room(val roomId: String, val handle: String, val streamerId: String? = null, val nickname: String? = null, val title: String? = null, val startedAt: Long? = null)

sealed interface Lookup {
    data class Live(val room: Room) : Lookup
    data object NotLive : Lookup
    data object NoSuchUser : Lookup
}

class ConnectorException(val kind: Kind, message: String, val retryAfterMs: Long? = null, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind(val text: String) {
        NETWORK("No connection to TikTok"),
        RATE_LIMITED("Signing service rate-limited"),
        SIGNING("Signing service unavailable"),
        BLOCKED("TikTok refused the request"),
        PROTOCOL("Unexpected answer from TikTok"),
    }
}
