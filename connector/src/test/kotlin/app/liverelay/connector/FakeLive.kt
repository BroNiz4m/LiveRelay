package app.liverelay.connector

import app.liverelay.core.model.RawMessage
import app.liverelay.core.proto.PbWriter
import app.liverelay.core.sim.SimFactory
import okhttp3.*
import okhttp3.mockwebserver.*
import okio.Buffer
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch

/**
 * A pretend LIVE that keeps running, for testing the real apps by hand: `FakeLive <port> <events per second> [wait]`.
 * With `wait` it is not live until /ctl/live and silent until /ctl/go, so that every app can be present from the first event.
 * /ctl/chat?u=7&t=text writes a comment as user 7 (the moderator), or as the owner of the LIVE without u.
 * Control: /ctl/drop closes every connection, /ctl/down?s=20 also refuses new ones, /ctl/rate?n=50, /ctl/end, /ctl/stats.
 * /ctl/stats counts independently of LiveRelay's own code, so its numbers can be compared with what the apps show.
 */
fun main(args: Array<String>) {
    val room = System.currentTimeMillis() / 1000 * 4_000_000_000L; val sim = SimFactory(room and 0xffff, room); val started = System.currentTimeMillis()
    val sockets = CopyOnWriteArraySet<WebSocket>(); val recent = ArrayDeque<RawMessage>(); var downUntil = 0L; var rate = args[1].toDouble(); var ended = args.getOrNull(2) == "wait"; var silent = ended; var logId = 1L; var connections = 0; var signs = 0
    var gifts = 0L; var coins = 0L; var follows = 0L; val people = HashSet<Long>(); var likes = 0L
    fun body(m: List<RawMessage>, push: String?) = PbWriter().apply { m.forEach { r -> msg(1) { str(1, r.method); bytes(2, r.payload) } }; str(2, "c"); long(4, System.currentTimeMillis()); str(5, "e"); bool(9, false); str(10, push) }.toByteArray()
    fun send(m: List<RawMessage>) = synchronized(sockets) { val f = PbWriter().long(1, 1).long(2, logId++).str(6, "pb").str(7, "msg").bytes(8, body(m, null)).toByteArray().toByteString(); sockets.forEach { it.send(f) }; recent.addAll(m); while (recent.size > 20) recent.removeFirst() }
    val s = MockWebServer()
    s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(q: RecordedRequest): MockResponse { val p = q.path!!; fun n(k: String) = q.requestUrl!!.queryParameter(k)!!.toDouble()
        fun closeAll() { sockets.forEach { it.close(1001, "bye") }; sockets.clear() }
        return when {
            p.startsWith("/ctl/stats") -> MockResponse().setBody("gifts=$gifts coins=$coins gifters=${people.size} follows=$follows connections=$connections open=${sockets.size} signs=$signs room=$room ended=$ended")
            p.startsWith("/ctl/chat") -> { val u = q.requestUrl!!.queryParameter("u")?.toInt(); send(listOf(sim.chat(if (u == null) app.liverelay.core.sim.SimUser(999, "fake.streamer", "Fake Streamer") else sim.users[u], q.requestUrl!!.queryParameter("t")!!))); MockResponse().setBody("ok") }
            p.startsWith("/ctl/drop") -> { closeAll(); MockResponse().setBody("ok") }
            p.startsWith("/ctl/down") -> { downUntil = System.currentTimeMillis() + (n("s") * 1000).toLong(); closeAll(); MockResponse().setBody("ok") }
            p.startsWith("/ctl/rate") -> { rate = n("n"); MockResponse().setBody("ok") }
            p.startsWith("/ctl/live") -> { ended = false; MockResponse().setBody("ok") }
            p.startsWith("/ctl/go") -> { silent = false; MockResponse().setBody("ok") }
            p.startsWith("/ctl/end") -> { send(listOf(sim.control(3))); ended = true; MockResponse().setBody("ok") }
            System.currentTimeMillis() < downUntil -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
            p.startsWith("/api-live") -> MockResponse().setBody("""{"statusCode":0,"message":"","data":{"user":{"id":"999","nickname":"Fake Streamer","roomId":"$room"},"liveRoom":{"status":${if (ended) 4 else 2},"title":"Fake LIVE","startTime":${started / 1000}}}}""")
            p.startsWith("/webcast/rooms") -> { signs++; MockResponse().addHeader("x-set-tt-cookie", "ttwid=fake").setBody(Buffer().write(body(synchronized(sockets) { recent.toList() }, "ws://${q.getHeader("Host")}/ws"))) }
            p.startsWith("/ws") -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { connections++; sockets += webSocket }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { sockets -= webSocket; webSocket.close(1000, null) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { sockets -= webSocket } })
            else -> MockResponse().setResponseCode(404) } } }
    s.start(InetAddress.getByName("127.0.0.1"), args[0].toInt()); println("fake LIVE on ${s.port}, room $room")
    Thread { val r = sim.rnd; while (true) { val from = System.nanoTime()
        if (!ended && !silent) { val u = sim.users[(r.nextDouble() * r.nextDouble() * 2000).toInt()]
            fun gift(g: app.liverelay.core.sim.SimGift, n: Int) { gifts += n; coins += n * g.coins.toLong(); people += u.id }
            when (r.nextInt(10)) { 0, 1 -> { val n = 1 + r.nextInt(8); gift(SimFactory.ROSE, n); send(sim.streak(u, SimFactory.ROSE, n, stepMs = 1)) }; 2 -> { gift(SimFactory.HAT, 1); send(listOf(sim.gift(u, SimFactory.HAT))) }; 3 -> { gift(SimFactory.GALAXY, 1); send(listOf(sim.gift(u, SimFactory.GALAXY))) }
                4 -> { follows++; send(listOf(sim.follow(u))) }; 5 -> send(listOf(sim.viewers(1000L + r.nextInt(300)))); else -> { val n = 1 + r.nextInt(15); likes += n; send(listOf(sim.like(u, n, likes))) } } }
        Thread.sleep(((1000 / rate).toLong() - (System.nanoTime() - from) / 1_000_000).coerceAtLeast(1)) } }.apply { isDaemon = true }.start()
    CountDownLatch(1).await()
}
