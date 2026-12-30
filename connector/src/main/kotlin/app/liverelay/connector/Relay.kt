package app.liverelay.connector

import app.liverelay.core.recovery.MAX_FRAME
import app.liverelay.core.recovery.PeerLink
import app.liverelay.core.recovery.RelayDialer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * Meets the paired app at a small relay (see relay-worker/) when the two are on different networks. The relay only
 * passes encrypted frames between the two sockets of one mailbox and stores nothing.
 */
class WebSocketRelay(http: OkHttpClient = OkHttpClient(), /** Waiting costs nothing: the relay sleeps meanwhile, and the ping notices a lost connection. */ private val waitMs: Long = 600_000) : RelayDialer {
    private val http = http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS).build()

    override suspend fun connect(relayUrl: String, mailbox: String): PeerLink {
        val ready = Channel<Unit>(1); val frames = Channel<ByteArray>(64)
        val url = relayUrl.trim().trimEnd('/').replaceFirst("wss://", "https://").replaceFirst("ws://", "http://") + "/v1/" + mailbox
        val socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { if (text == "ready") ready.trySend(Unit) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (bytes.size > MAX_FRAME || frames.trySend(bytes.toByteArray()).isFailure) webSocket.cancel() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); end(null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(null)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(t)
            private fun end(t: Throwable?) { ready.close(t ?: java.io.IOException("relay closed")); frames.close() }
        })
        try { withTimeout(waitMs) { ready.receive() } } catch (e: Throwable) { socket.cancel(); throw if (e is kotlinx.coroutines.TimeoutCancellationException) java.io.IOException("the other app is not at the relay") else e }
        return object : PeerLink {
            override val name = "Relay"
            override suspend fun send(frame: ByteArray) { if (!socket.send(frame.toByteString())) throw java.io.IOException("relay connection lost") }
            override suspend fun receive(): ByteArray? = frames.receiveCatching().getOrNull()
            // What was sent still leaves. Nobody has to wait until the relay has answered, which may take a minute.
            override fun close() { socket.close(1000, null); frames.close() }
        }
    }
}
