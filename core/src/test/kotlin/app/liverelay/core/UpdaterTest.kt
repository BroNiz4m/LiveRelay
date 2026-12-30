package app.liverelay.core

import app.liverelay.core.model.LiveJson
import app.liverelay.core.update.*
import app.liverelay.jdbc.*
import app.liverelay.core.model.Mode
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.*

class UpdaterTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pub = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val app = ByteArray(300_000) { (it * 7).toByte() }
    private val files = HashMap<String, ByteArray>(); private var ranges = 0; private var serve = app
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val b = if (x.requestURI.path == "/app.msi") serve else files[x.requestURI.path]
            if (b == null) x.sendResponseHeaders(404, -1) else { val from = x.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                if (from != null) { ranges++; x.sendResponseHeaders(206, (b.size - from).toLong()); x.responseBody.write(b, from, b.size - from) } else { x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) } }
            x.close()
        }; start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val dir = Files.createTempDirectory("lr-up").toFile()
    private fun sha(b: ByteArray) = File(dir, "h").run { writeBytes(b); Updater.hash(this) }
    private fun publish(m: Manifest, key: PrivateKey = keys.private) { val body = LiveJson.encodeToString(Manifest.serializer(), m).toByteArray(); files["/m.json"] = body; files["/m.json.sig"] = Base64.getEncoder().encode(Signature.getInstance("SHA256withECDSA").run { initSign(key); update(body); sign() }) }
    private fun manifest(v: String = "1.0.1") = Manifest(v, desktop = Asset("$base/app.msi", sha(app), app.size.toLong()), severity = "critical")
    private fun updater(current: String = "1.0.0", http: Boolean = true) = Updater("$base/m.json", pub, current, dir, { it.desktop }, http)
    private fun Updater.reason() = (state.value as UpdateState.Failed).reason
    @AfterTest fun stop() = server.stop(0)

    @Test fun `finds, downloads and verifies`() = runBlocking {
        publish(manifest()); val u = updater(); val m = u.check()!!; assertTrue(m.critical); val f = u.download(m)!!; assertContentEquals(app, f.readBytes()); assertTrue(u.state.value is UpdateState.Ready); assertTrue(u.stillValid(m, f)); f.appendText("x"); assertFalse(u.stillValid(m, f))
        assertNull(updater("1.0.1").check()); assertNull(updater("1.1.0").check())
    }
    @Test fun `S14 a damaged download is deleted, an interrupted one continues`() = runBlocking {
        publish(manifest()); serve = app.clone().also { it[1000] = 0 }; val u = updater(); val m = u.check()!!; assertNull(u.download(m)); assertTrue("deleted" in u.reason()); assertTrue(dir.listFiles()!!.none { it.name.startsWith("LiveRelay") })
        serve = app; File(dir, "LiveRelay-1.0.1.msi.part").writeBytes(app.copyOf(100_000)); assertNotNull(u.download(m)); assertEquals(1, ranges)
    }
    @Test fun `unsigned, foreign and plain http updates are refused`() = runBlocking {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        publish(manifest(), other.private); updater().let { assertNull(it.check()); assertTrue("not signed" in it.reason()) }
        publish(manifest()); files["/m.json"] = String(files["/m.json"]!!).replace("1.0.1", "9.0.1").toByteArray(); updater().let { assertNull(it.check()); assertTrue("not signed" in it.reason()) }
        updater(http = false).let { assertNull(it.check()); assertTrue("HTTPS" in it.reason()) }
        files.clear(); updater().let { assertNull(it.check()); assertTrue("No release" in it.reason()) }
        assertEquals(UpdateState.NotConfigured, Updater("", "", "1", dir, { null }).state.value)
    }
    @Test fun `versions compare as numbers`() { assertTrue(Updater.compare("1.0.10", "1.0.9") > 0); assertEquals(0, Updater.compare("1.0", "1.0.0")); assertTrue(Updater.compare("1.0.0", "1.0.1") < 0) }

    @Test fun `S10 S11 S14 the next start knows whether the update worked`() {
        val db = File(dir, "a.db"); JdbcStores.open(db, Mode.PRODUCTION, "d", "1.0.0").run { Updater.checkpoint(this, manifest(), "lease-1"); close() }
        JdbcStores.open(db, Mode.PRODUCTION, "d", "1.0.0").run { val (p, ok) = Updater.afterRestart(this)!!; assertFalse(ok); assertEquals("lease-1", p.leaseId); assertNull(Updater.afterRestart(this)); Updater.checkpoint(this, manifest(), null); close() }
        JdbcStores.open(db, Mode.PRODUCTION, "d", "1.0.1").run { assertTrue(Updater.afterRestart(this)!!.second); close() }
    }
    @Test fun `S18 a database from a newer version is refused and left alone`() {
        val db = File(dir, "b.db"); JdbcStores.open(db, Mode.PRODUCTION, "d", "1").run { open(); close() }
        SingleConnectionDriver("jdbc:sqlite:${db.path}").run { pragma("user_version", "99"); close() }; val before = db.readBytes()
        assertFailsWith<DatabaseTooNewException> { JdbcStores.open(db, Mode.PRODUCTION, "d", "1") }; assertContentEquals(before, db.readBytes())
    }
}
