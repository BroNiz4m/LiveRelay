package app.liverelay.connector

import app.liverelay.core.model.RawMessage
import app.liverelay.core.monitor.*
import app.liverelay.core.monitor.ConnectorException.Kind
import app.liverelay.core.proto.Pb
import app.liverelay.core.proto.PbWriter
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/** Addresses, replaceable so tests can run against a local server. */
data class Endpoints(val web: String = "https://www.tiktok.com/", val sign: String = "https://api.eulerstream.com/")

/**
 * Read-only access to the public message stream of a LIVE, the same one the web page uses. There is no TikTok login.
 * The WebSocket address must be signed; Euler Stream (a third party) does that and has a daily free quota, so every
 * request is reported through [LiveConnector.Sink.signRequest]. The user may supply their own key.
 */
class TikTokConnector(
    private val endpoints: Endpoints = Endpoints(),
    private val apiKey: () -> String? = { null },
    http: OkHttpClient = OkHttpClient(),
    private val silenceMs: Long = 35_000,
    private val heartbeatMs: Long = 10_000,
    private val clock: () -> Long = System::currentTimeMillis,
) : LiveConnector {
    private val http = http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).pingInterval(0, TimeUnit.SECONDS).build()

    // ------------------------------------------------------------------ is the user live?

    override suspend fun lookup(username: String): Lookup {
        val first = try { fromApi(username) } catch (e: ConnectorException) {
            if (e.kind == Kind.NETWORK) throw e
            null
        }
        return first ?: fromPage(username)
    }

    private suspend fun fromApi(username: String): Lookup? {
        val url = (endpoints.web + "api-live/user/room/").toHttpUrl().newBuilder().apply {
            webParams().forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("uniqueId", username); addQueryParameter("sourceType", "54")
        }.build()
        val json = parse(get(url)) ?: return null
        val message = json["message"].text().orEmpty()
        if ("user_not_found" in message || "user not found" in message.lowercase()) return Lookup.NoSuchUser
        return room(json.at("data", "user"), json.at("data", "liveRoom"), username)
    }

    private suspend fun fromPage(username: String): Lookup {
        val body = get((endpoints.web + "@$username/live").toHttpUrl())
        val state = Regex("""<script id="SIGI_STATE" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(body)
            ?: throw ConnectorException(Kind.PROTOCOL, "The LIVE page did not contain room data")
        val info = parse(state.groupValues[1])?.at("LiveRoom", "liveRoomUserInfo") ?: return Lookup.NotLive
        return room(info.at("user"), info.at("liveRoom"), username) ?: Lookup.NotLive
    }

    private fun room(user: JsonObject?, live: JsonObject?, username: String): Lookup? {
        if (user == null) return null
        val id = user["roomId"].text()?.takeIf { it.isNotEmpty() && it != "0" } ?: return Lookup.NotLive
        val status = live?.get("status").text()?.toIntOrNull()
        if (status == null || status == OFFLINE) return Lookup.NotLive
        val started = live?.get("startTime").text()?.toLongOrNull()?.takeIf { it > 0 }?.let { if (it < 100_000_000_000L) it * 1000 else it }
        return Lookup.Live(Room(id, username, user["id"].text(), user["nickname"].text(), live?.get("title").text(), started))
    }

    // ------------------------------------------------------------------ connection

    private class Signed(val cookie: String, val result: Pb, val at: Long)

    override suspend fun stream(room: Room, cursor: String?, sink: LiveConnector.Sink) {
        sink.signRequest()
        val signed = sign(room.roomId)
        val first = signed.result
        val push = first.str(10) ?: throw ConnectorException(Kind.SIGNING, "No WebSocket address in the signed answer")
        val frames = Channel<Any>(64)
        val socket = http.newWebSocket(
            Request.Builder().url(socketUrl(push, room.roomId, first)).header("User-Agent", USER_AGENT).header("Cookie", signed.cookie)
                .header("Origin", "https://www.tiktok.com").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { frames.trySend(Opened) }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { frames.trySendBlocking(bytes) }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); frames.close() }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    frames.close(ConnectorException(if (response != null && response.code in 400..499) Kind.BLOCKED else Kind.NETWORK,
                        response?.let { "WebSocket answered ${it.code} ${it.header("handshake-msg").orEmpty()}".trim() } ?: "${t.javaClass.simpleName}: ${t.message}", cause = t))
                }
            },
        )
        try {
            coroutineScope {
                val heartbeat = launch(start = CoroutineStart.LAZY) {
                    var n = 1L
                    while (true) {
                        delay(heartbeatMs)
                        send(socket, "hb", PbWriter().long(1, room.roomId.toLong()).long(2, n++).toByteArray())
                    }
                }
                try {
                    while (true) {
                        val item = withTimeoutOrNull(silenceMs) { frames.receiveCatching() }
                            ?: throw ConnectorException(Kind.NETWORK, "Nothing received for ${silenceMs / 1000} s")
                        if (item.isClosed) { item.exceptionOrNull()?.let { throw it }; break }
                        when (val frame = item.getOrThrow()) {
                            Opened -> {
                                val now = first.long(4)?.takeIf { it > 1_000_000_000_000L }?.plus(clock() - signed.at)
                                sink.opened(now)
                                send(socket, "im_enter_room", PbWriter().long(1, room.roomId.toLong()).long(4, 12).str(5, "audience")
                                    .long(8, Random.nextLong(1, Long.MAX_VALUE)).str(9, "0").toByteArray())
                                heartbeat.start()
                                sink.messages(unpack(first), first.str(2))
                            }
                            is ByteString -> receive(socket, frame.toByteArray(), sink)
                        }
                    }
                } finally { heartbeat.cancel() }
            }
        } finally { frames.cancel(); socket.cancel() }
    }

    private suspend fun receive(socket: WebSocket, bytes: ByteArray, sink: LiveConnector.Sink) {
        val frame = try { Pb.parse(bytes) } catch (_: IllegalArgumentException) { return }
        val payload = frame.bytes(8)?.let(::gunzip) ?: return
        if (frame.str(7) != "msg") return
        val result = try { Pb.parse(payload) } catch (_: IllegalArgumentException) { return }
        val logId = frame.long(2)
        sink.messages(unpack(result), result.str(2))
        // Acknowledged after the messages were handed over, so an unacknowledged batch can be sent again.
        if (result.bool(9) && logId != null) {
            socket.send(PbWriter().long(2, logId).str(6, "pb").str(7, "ack").bytes(8, result.str(5).orEmpty().toByteArray()).toByteArray().toByteString())
        }
    }

    private fun send(socket: WebSocket, type: String, payload: ByteArray) =
        socket.send(PbWriter().str(6, "pb").str(7, type).bytes(8, payload).toByteArray().toByteString())

    private fun unpack(result: Pb): List<RawMessage> {
        val now = clock()
        return result.all(1).mapNotNull {
            val m = try { Pb.parse(it) } catch (_: IllegalArgumentException) { return@mapNotNull null }
            RawMessage(m.str(1) ?: return@mapNotNull null, m.bytes(2) ?: ByteArray(0), now)
        }
    }

    private suspend fun sign(roomId: String): Signed {
        val key = apiKey()?.trim()?.takeIf { it.isNotEmpty() }
        val url = (endpoints.sign + "webcast/rooms/$roomId/connect").toHttpUrl().newBuilder()
            .addQueryParameter("client", "liverelay").addQueryParameter("cursor", "").addQueryParameter("user_agent", USER_AGENT)
            .addQueryParameter("client_enter", "true").addQueryParameter("platform", "web").build()
        val request = Request.Builder().url(url).header("Accept", "application/protobuf,application/json").header("User-Agent", "LiveRelay")
        if (key != null) request.header("x-api-key", key)
        return call(request.build()) { r ->
            val body = r.body?.bytes() ?: ByteArray(0)
            when {
                r.code == 429 -> {
                    val seconds = (r.header("Retry-After") ?: r.header("RateLimit-Reset"))?.toLongOrNull()?.coerceIn(1, 86_400)
                    throw ConnectorException(Kind.RATE_LIMITED, "The signing service's request limit is reached" + if (key == null) " (no personal key set)" else "", seconds?.times(1000))
                }
                r.code == 401 || r.code == 403 -> throw ConnectorException(Kind.SIGNING, "The signing service rejected the ${if (key == null) "request" else "API key"} (${r.code})")
                r.code != 200 -> throw ConnectorException(Kind.SIGNING, "The signing service answered ${r.code}")
            }
            val cookie = r.header("x-set-tt-cookie") ?: throw ConnectorException(Kind.SIGNING, "The signing service sent no session cookie")
            try { Signed(cookie, Pb.parse(body), clock()) } catch (e: IllegalArgumentException) { throw ConnectorException(Kind.PROTOCOL, "Unreadable signed answer", cause = e) }
        }
    }

    private fun socketUrl(push: String, roomId: String, first: Pb): HttpUrl {
        val b = push.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://").toHttpUrl().newBuilder()
        val params = LinkedHashMap<String, String>()
        browserParams().forEach { (k, v) -> params[k] = v }
        params += mapOf(
            "version_code" to "270000", "aid" to "1988", "app_name" to "tiktok_web", "device_platform" to "web", "identity" to "audience", "live_id" to "12",
            "ws_direct" to "0", "sup_ws_ds_opt" to "1", "update_version_code" to "2.0.0", "did_rule" to "3", "heartbeat_duration" to "0",
            "resp_content_type" to "protobuf", "history_comment_count" to "6", "client_enter" to "1", "last_rtt" to Random.nextInt(100, 200).toString(),
            "compress" to "gzip", "room_id" to roomId, "internal_ext" to first.str(5).orEmpty(), "cursor" to first.str(2).orEmpty(),
        )
        first.all(7).map { Pb.parse(it) }.forEach { e -> val v = e.str(2); if (v != null) params[e.str(1).orEmpty()] = v }
        params.filterKeys { it.isNotEmpty() }.forEach { (k, v) -> b.setQueryParameter(k, v) }
        return b.build()
    }

    // ------------------------------------------------------------------ helpers

    private fun browserParams(): Map<String, String> {
        val lang = Locale.getDefault().language.ifEmpty { "en" }
        return mapOf(
            "app_language" to lang, "webcast_language" to lang, "browser_language" to "$lang-${Locale.getDefault().country.ifEmpty { "US" }}",
            "browser_name" to "Mozilla", "browser_online" to "true", "browser_platform" to "Win32", "browser_version" to USER_AGENT.removePrefix("Mozilla/"),
            "cookie_enabled" to "true", "tz_name" to TimeZone.getDefault().id, "screen_height" to "1080", "screen_width" to "1920",
        )
    }

    private fun webParams() = browserParams() + mapOf(
        "aid" to "1988", "app_name" to "tiktok_web", "device_platform" to "web_pc", "focus_state" to "true", "from_page" to "user", "history_len" to "10",
        "is_fullscreen" to "false", "is_page_visible" to "true", "referer" to "https://www.tiktok.com/", "root_referer" to "https://www.tiktok.com/",
        "channel" to "tiktok_web", "data_collection_enabled" to "true", "os" to "windows", "priority_region" to "", "region" to Locale.getDefault().country, "user_is_login" to "false",
        "device_id" to deviceId,
    )
    private val deviceId = Random.nextLong(7_200_000_000_000_000_000L, 7_399_999_999_999_999_999L).toString()

    private suspend fun get(url: HttpUrl): String = call(
        Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Referer", "https://www.tiktok.com/").header("Accept-Language", "en-US,en;q=0.9").build()
    ) { r ->
        if (r.code == 429) throw ConnectorException(Kind.BLOCKED, "TikTok is limiting requests from this network", 120_000)
        if (r.code !in 200..299) throw ConnectorException(if (r.code >= 500) Kind.NETWORK else Kind.BLOCKED, "TikTok answered ${r.code}")
        r.body?.string().orEmpty()
    }

    private suspend fun <T> call(request: Request, read: (Response) -> T): T {
        val call = http.newCall(request)
        return suspendCancellableCoroutine { c ->
            c.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { c.resumeWithException(ConnectorException(Kind.NETWORK, "${e.javaClass.simpleName}: ${e.message}", cause = e)) }
                override fun onResponse(call: Call, response: Response) {
                    val r = runCatching { response.use(read) }
                    r.fold({ c.resume(it) }, { c.resumeWithException(if (it is IOException) ConnectorException(Kind.NETWORK, "${it.message}", cause = it) else it) })
                }
            })
        }
    }

    private fun parse(s: String): JsonObject? = try { Json.parseToJsonElement(s) as? JsonObject } catch (_: Exception) { null }
    private fun JsonObject.at(vararg path: String): JsonObject? = path.fold(this as JsonObject?) { o, k -> o?.get(k) as? JsonObject }
    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

    private object Opened

    companion object {
        private const val OFFLINE = 4
        private const val MAX_FRAME = 32 * 1024 * 1024
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

        internal fun gunzip(b: ByteArray): ByteArray? {
            if (b.size < 3 || b[0] != 0x1f.toByte() || b[1] != 0x8b.toByte()) return b
            return try {
                GZIPInputStream(ByteArrayInputStream(b)).use { input ->
                    val out = ByteArrayOutputStream(b.size * 4); val buf = ByteArray(16_384)
                    while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_FRAME) return null }
                    out.toByteArray()
                }
            } catch (_: IOException) { null }
        }
    }
}
