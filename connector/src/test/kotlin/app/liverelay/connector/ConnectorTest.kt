package app.liverelay.connector

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.proto.*
import app.liverelay.core.sim.SimFactory
import app.liverelay.jdbc.JdbcStores
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.mockwebserver.*
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.*

/** Decodes bytes produced by the real tiktok-live-proto package (tools/make-golden.mjs). */
class ConnectorFixtureTest {
    private val golden = javaClass.getResource("/golden.txt")!!.readText().trim().lines().associate { it.substringBefore('=') to it.substringAfter('=').chunked(2).map { h -> h.toInt(16).toByte() }.toByteArray() }
    private val room = "7412345678901234567"
    private fun ev(name: String, method: String) = (Normalizer("d").normalize(RawMessage(method, golden.getValue(name), 5), room) as Normalizer.Result.Event).event

    @Test fun gift() {
        val e = ev("gift", "WebcastGiftMessage")
        assertEquals("m:7412345678901234999", e.key); assertEquals(1790000000123, e.serverTime); assertEquals(EventUser("6987654321098765432", "aisyah.live", "Aisyah 小雨"), e.user)
        assertEquals(GiftData("5655", "Rose", 1, 1, 17, true, "1790000000001", 1), e.gift); assertEquals("$room|6987654321098765432|5655|1790000000001", e.streakKey)
    }
    @Test fun others() {
        assertEquals("FOLLOW", ev("follow", "WebcastSocialMessage").type); assertEquals("SHARE", ev("share", "WebcastSocialMessage").type)
        ev("like", "WebcastLikeMessage").let { assertEquals(15, it.likes); assertEquals(123456, it.likeTotal) }
        ev("viewers", "WebcastRoomUserSeqMessage").let { assertEquals(321, it.viewers); assertEquals(9876, it.viewersTotal) }
        assertEquals(3, ev("subscribe", "WebcastSubNotifyMessage").subMonths); assertEquals(3, ev("control", "WebcastControlMessage").action)
        assertEquals("Hai!", ev("chat", "WebcastChatMessage").text); assertEquals("JOIN", ev("member", "WebcastMemberMessage").type)
    }
    @Test fun `badges and gift pictures`() {
        val g = ev("giftfan", "WebcastGiftMessage"); assertEquals(Badges(superFan = true, moderator = true, fanLevel = 12), g.user!!.badges); assertEquals("https://p16-webcast.tiktokcdn.com/img/maliva/webcast-va/rose~tplv-obj.webp", g.gift!!.icon)
        assertEquals(Badges(subscriber = true), ev("chatsub", "WebcastChatMessage").user!!.badges); assertEquals(Badges(subscriber = true), ev("chatidentity", "WebcastChatMessage").user!!.badges)
        assertEquals(Badges(), ev("chat", "WebcastChatMessage").user!!.badges); assertNull(ev("gift", "WebcastGiftMessage").gift!!.icon)
    }
    /** TikTok has two ways to say that the writer of a comment is a moderator: a yes/no list beside the comment, and the badge. */
    @Test fun `a moderator is recognised by either mark, not by a name`() {
        fun chat(name: String, identity: Boolean, badge: Boolean) = (Normalizer("d").normalize(RawMessage("WebcastChatMessage", app.liverelay.core.proto.PbWriter().apply { msg(1) { long(2, 5) }; msg(2) { long(1, 77); str(3, name); if (badge) msg(64) { int(3, 1) } }; str(3, "!main Akim 737373737"); if (identity) msg(18) { bool(5, true) } }.toByteArray(), 5), room) as Normalizer.Result.Event).event.user!!.moderator
        assertTrue(chat("Siti", true, false)); assertTrue(chat("Siti", false, true)); assertFalse(chat("Moderator", false, false))
    }
    @Test fun `only the banner for a new Super Fan counts`() {
        for (n in listOf("superfan", "superfantext")) ev(n, "WebcastBarrageMessage").let { assertEquals("SUPER_FAN", it.type); assertEquals("6987654321098765432", it.user?.id); assertTrue(it.user!!.superFan) }
        assertEquals(Normalizer.Result.Ignored, Normalizer("d").normalize(RawMessage("WebcastBarrageMessage", golden.getValue("barrage"), 5), room))
    }
    @Test fun envelopes() {
        val push = Pb.parse(golden.getValue("push")); assertEquals("msg", push.str(7)); assertEquals(7412345678901235999, push.long(2))
        val r = Pb.parse(push.bytes(8)!!); assertEquals("cur-1", r.str(2)); assertEquals("ext-1", r.str(5)); assertTrue(r.bool(9)); assertEquals("wss://example.invalid/ws", r.str(10)); assertEquals(1790000000999, r.long(4))
        assertEquals(mapOf<String?, String?>("a" to "1", "imprp" to "x y"), r.all(7).map { Pb.parse(it) }.associate { it.str(1) to it.str(2) })
        val m = Pb.parse(r.all(1).single()); assertEquals("WebcastChatMessage", m.str(1)); assertContentEquals(golden.getValue("chat"), m.bytes(2)); assertTrue(m.bool(6))
    }
    @Test fun `what we send is byte-identical to the library`() {
        assertContentEquals(golden.getValue("hb"), PbWriter().long(1, room.toLong()).long(2, 2).toByteArray())
        assertContentEquals(golden.getValue("enter"), PbWriter().long(1, room.toLong()).long(4, 12).str(5, "audience").long(8, 55).str(9, "0").toByteArray())
    }
}

/** A local stand-in for TikTok and the signing service, speaking the real wire format. */
class FakeTikTok : AutoCloseable {
    val server = MockWebServer()
    val sim = SimFactory(11, 7412345678901234567)
    val received = CopyOnWriteArrayList<Pb>()
    var userBody = """{"statusCode":0,"message":"","data":{"user":{"id":"999","nickname":"The Streamer","roomId":"7412345678901234567"},"liveRoom":{"status":2,"title":"Hello","startTime":1790000000}}}"""
    var pageBody = "<html>nothing here</html>"; var userCode = 200
    var signStatus = 200; var signHeaders = mapOf<String, String>(); var signCount = 0
    var initial = listOf<RawMessage>(); var onSocket: (WebSocket) -> Unit = {}
    lateinit var socketRequest: RecordedRequest

    init {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api-live") -> MockResponse().setResponseCode(userCode).setBody(userBody)
                request.path!!.startsWith("/@") -> MockResponse().setBody(pageBody)
                request.path!!.startsWith("/webcast/rooms") -> { signCount++; MockResponse().setResponseCode(signStatus).apply { signHeaders.forEach { (k, v) -> addHeader(k, v) } }
                    .addHeader("x-set-tt-cookie", "ttwid=test-cookie").setBody(Buffer().write(result(initial, ack = false, push = "ws://${server.hostName}:${server.port}/ws"))) }
                request.path!!.startsWith("/ws") -> { socketRequest = request; MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) = onSocket(webSocket)
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) { received += Pb.parse(bytes.toByteArray()) }
                }) }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }
    val base get() = "http://${server.hostName}:${server.port}/"
    fun connector(silence: Long = 5_000, heartbeat: Long = 50, key: String? = null) = TikTokConnector(Endpoints(base, base), { key }, silenceMs = silence, heartbeatMs = heartbeat)
    fun result(m: List<RawMessage>, ack: Boolean, push: String? = null) = PbWriter().apply {
        m.forEach { r -> msg(1) { str(1, r.method); bytes(2, r.payload) } }; str(2, "cursor-9"); long(4, System.currentTimeMillis() + 60_000); str(5, "ext-9"); msg(7) { str(1, "routed"); str(2, "yes") }; bool(9, ack); str(10, push)
    }.toByteArray()
    fun frame(m: List<RawMessage>, ack: Boolean = true, gzip: Boolean = true, logId: Long = 77): ByteString {
        val body = result(m, ack)
        val payload = if (!gzip) body else ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(body) } }.toByteArray()
        return PbWriter().long(1, 1).long(2, logId).str(6, "pb").str(7, "msg").bytes(8, payload).toByteArray().toByteString()
    }
    override fun close() = server.shutdown()
}

class ConnectorTest {
    private fun fake(block: suspend CoroutineScope.(FakeTikTok) -> Unit) = FakeTikTok().use { f -> runBlocking<Unit> { withTimeout(20_000) { block(f) } } }

    @Test fun `lookup answers`() = fake { f ->
        val live = f.connector().lookup("streamer") as Lookup.Live
        assertEquals(Room("7412345678901234567", "streamer", "999", "The Streamer", "Hello", 1_790_000_000_000), live.room)
        f.userBody = f.userBody.replace("\"status\":2", "\"status\":4"); assertEquals(Lookup.NotLive, f.connector().lookup("streamer"))
        f.userBody = """{"statusCode":19881007,"message":"user_not_found","data":null}"""; assertEquals(Lookup.NoSuchUser, f.connector().lookup("streamer"))
    }
    @Test fun `lookup falls back to the page, and says so when both fail`() = fake { f ->
        f.userCode = 403
        f.pageBody = """<script id="SIGI_STATE" type="application/json">{"LiveRoom":{"liveRoomUserInfo":{"user":{"roomId":"42","id":"9"},"liveRoom":{"status":2}}}}</script>"""
        assertEquals("42", (f.connector().lookup("streamer") as Lookup.Live).room.roomId)
        f.pageBody = "<html>captcha</html>"; assertEquals(ConnectorException.Kind.PROTOCOL, assertFailsWith<ConnectorException> { f.connector().lookup("streamer") }.kind)
    }
    @Test fun `rate limit, bad key and offline are told apart`() = fake { f ->
        suspend fun kind(c: TikTokConnector) = assertFailsWith<ConnectorException> { c.stream(Room("1", "s"), null, NullSink) }
        f.signStatus = 429; f.signHeaders = mapOf("Retry-After" to "90"); kind(f.connector()).let { assertEquals(ConnectorException.Kind.RATE_LIMITED, it.kind); assertEquals(90_000, it.retryAfterMs) }
        f.signStatus = 401; kind(f.connector(key = "bad")).let { assertEquals(ConnectorException.Kind.SIGNING, it.kind); assertFalse("bad" in it.message!!) }
        f.close(); assertEquals(ConnectorException.Kind.NETWORK, assertFailsWith<ConnectorException> { f.connector().lookup("x") }.kind)
    }
    @Test fun `silent connection is given up`() = fake { f ->
        assertEquals(ConnectorException.Kind.NETWORK, assertFailsWith<ConnectorException> { f.connector(silence = 300).stream(Room("1", "s"), null, NullSink) }.kind)
    }

    @Test fun `end to end from username to stored gifters, across a disconnect`() = fake { f ->
        val u = f.sim.users; var connection = 0
        val streak = f.sim.streak(u[0], SimFactory.ROSE, 5); val lion = f.sim.gift(u[1], SimFactory.LION)
        f.initial = listOf(f.sim.follow(u[2]))
        f.onSocket = { ws -> connection++
            if (connection == 1) { ws.send(f.frame(streak.take(3))); ws.send(f.frame(streak.take(3))); ws.send("not protobuf".toByteArray().toByteString()); ws.close(1001, "bye") }
            else { ws.send(f.frame(streak, gzip = false)); ws.send(f.frame(listOf(lion, f.sim.control(3)))) } }
        val store = JdbcStores.open(Files.createTempFile("lr-e2e", ".db").toFile().also { it.delete() }, Mode.PRODUCTION, "dev", "t")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val diag = Diagnostics(null)
        val m = Monitor(store, f.connector(), scope, diag, MonitorConfig(backoffMs = listOf(100), batchMs = 10))
        m.start("https://www.tiktok.com/@streamer/live")
        m.state.first { it.phase == Phase.ENDED }
        val id = store.sessions().single().id
        assertEquals("tt:7412345678901234567", id); assertEquals(listOf(1L to 29999L, 5L to 5L), store.gifters(id).map { it.gift_count to it.total_coins })
        assertEquals(1, store.stats(id).follows); assertEquals(2, connection); assertEquals(2, diag.signRequests.get()); assertEquals(0, diag.decodeErrors.get())
        assertEquals(1_790_000_000_000, store.session(id)!!.live_started_at)
        assertTrue(m.state.value.serverOffset in 0..61_000 )
        val q = f.socketRequest.requestUrl!!
        assertEquals("ttwid=test-cookie", f.socketRequest.getHeader("Cookie")); assertEquals("yes", q.queryParameter("routed")); assertEquals("270000", q.queryParameter("version_code")); assertEquals("cursor-9", q.queryParameter("cursor"))
        scope.cancel(); store.close()
    }
    @Test fun `heartbeats, room entry and acknowledgements are sent`() = fake { f ->
        f.onSocket = { ws -> ws.send(f.frame(listOf(f.sim.viewers(5)), logId = 4242)) }
        val job = launch { f.connector().stream(Room("7412345678901234567", "s"), null, NullSink) }
        while (f.received.count { it.str(7) == "hb" } < 3 || f.received.none { it.str(7) == "ack" }) delay(20)
        job.cancelAndJoin()
        assertEquals("im_enter_room", f.received.first().str(7)); assertEquals(listOf(1L, 2L, 3L), f.received.filter { it.str(7) == "hb" }.take(3).map { Pb.parse(it.bytes(8)!!).long(2) })
        f.received.first { it.str(7) == "ack" }.let { assertEquals(4242, it.long(2)); assertEquals("ext-9", it.str(8)) }
    }
    private object NullSink : LiveConnector.Sink { override suspend fun opened(serverNow: Long?) {}; override suspend fun messages(batch: List<RawMessage>, cursor: String?) {}; override fun signRequest() {} }
}
