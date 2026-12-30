package app.liverelay.connector

import app.liverelay.core.donations.DonationRefused
import app.liverelay.core.donations.DonationSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** The donations that wait at the streamer's own relay, see relay-worker/src/donations.js. */
class SociabuzzFeed(http: OkHttpClient = OkHttpClient()) : DonationSource {
    private val http = http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS).build()
    private fun request(address: String, key: String) = Request.Builder().url(address.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")).header("Authorization", "LiveRelay $key")

    override suspend fun listen(address: String, key: String, take: (String) -> Unit) = coroutineScope {
        val texts = Channel<String>(Channel.UNLIMITED); val end = CompletableDeferred<Throwable?>()
        val socket = http.newWebSocket(request(address, key).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { texts.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); done(null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = done(null)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = done(response?.code?.takeIf { it != 101 }?.let(::DonationRefused) ?: t)
            private fun done(t: Throwable?) { end.complete(t); texts.close() }
        })
        try { launch(Dispatchers.IO) { for (t in texts) take(t) }.join(); end.await()?.let { throw it }; Unit } finally { socket.cancel() }
    }

    override suspend fun setToken(address: String, key: String, token: String) = call(request(address, key).put(JsonObject(mapOf("token" to JsonPrimitive(token))).toString().toRequestBody("application/json".toMediaType())).build())
    override suspend fun forget(address: String, key: String) = call(request(address, key).delete().build())
    private suspend fun call(r: Request) { val code = runInterruptible(Dispatchers.IO) { http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build().newCall(r).execute().use { it.code } }; if (code !in 200..299) throw DonationRefused(code) }
}
