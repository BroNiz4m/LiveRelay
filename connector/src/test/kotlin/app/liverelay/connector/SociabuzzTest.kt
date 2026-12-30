package app.liverelay.connector

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.donations.*
import app.liverelay.core.model.Mode
import app.liverelay.db.Donation
import app.liverelay.jdbc.JdbcStores
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** From Sociabuzz's call to the stored donation, through the real receiver in Cloudflare's local runtime: `npx wrangler dev --port 8799` in relay-worker/. */
@EnabledIfEnvironmentVariable(named = "LIVERELAY_RELAY", matches = ".+")
class SociabuzzTest {
    private val http = OkHttpClient()
    private fun call(address: String, body: String, token: String) = http.newCall(Request.Builder().url(address).header("sb-webhook-token", token).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code }
    private fun body(n: Int, more: String = "") = """{"id":"T$n","amount":${5 + n},"currency":"MYR","amount_settled":1,"currency_settled":"MYR","supporter":"Donor $n","email_supporter":"d$n@mail.test","message":"hai $n","created_at":"2026-12-31 10:00:$n"$more}"""

    @Test fun `a donation reaches both apps once, also after an interruption`() = runBlocking<Unit> { withTimeout(40_000) {
        val url = System.getenv("LIVERELAY_RELAY"); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val setup = DonationSetup(url, Donations.newKey(), "streamer")
        class Node(n: String) { val store = JdbcStores.open(Files.createTempDirectory("lr-sb").resolve("$n.db").toFile(), Mode.PRODUCTION, n, "1.0.0"); val box = DonationBox(store, SociabuzzFeed(), Diagnostics(null), scope, listOf(200)); val fresh = CopyOnWriteArrayList<Donation>(); init { scope.launch(start = CoroutineStart.UNDISPATCHED) { box.fresh.collect { fresh += it } } }
            suspend fun has(n: Int) { while (store.donations().size < n) delay(20); delay(150); assertEquals(n, store.donations().size) } }
        val phone = Node("phone"); phone.box.save(setup); phone.box.state.first { it.online }; assertEquals(401, call(setup.webhook, body(1), "tok")); phone.box.state.first { it.last?.result == "no-token" }
        assertNull(phone.box.setToken("tok")); assertEquals(401, call(setup.webhook, body(1), "wrong")); phone.box.state.first { it.last?.result == "token" }; val began = System.nanoTime(); assertEquals(200, call(setup.webhook, body(1), "tok")); phone.has(1); println("SOCIABUZZ stored ${(System.nanoTime() - began) / 1_000_000 - 150} ms after the call")
        assertEquals(200, call(setup.webhook, body(1), "tok")); phone.box.state.first { it.last?.result == "twice" }; phone.has(1); val d = phone.store.donations().single(); assertEquals(listOf("Donor 1", "hai 1", 600L, "MYR", 0L), listOf(d.name, d.message, d.cents, d.currency, d.test)); assertTrue(Math.abs(System.currentTimeMillis() - d.at) < 5_000)
        call(setup.webhook, """{"id":"same","amount":50000,"currency":"IDR","supporter":"Jessica","email_supporter":"jessica@example.com","message":"Ini hanya test notifikasi","created_at":"x"}""", "tok"); phone.has(2); assertEquals(1, phone.store.donations().first { it.name == "Jessica" }.test)
        // The computer gets the connection as a code and catches up. The phone is away for two donations.
        val pc = Node("pc"); pc.box.save(LiveCode.through(setup)); pc.has(2); phone.box.save(DonationSetup()); call(setup.webhook, body(2), "tok"); call(setup.webhook, body(3), "tok"); pc.has(4); phone.box.save(setup); phone.has(4); assertEquals(phone.store.donations(), pc.store.donations()); assertEquals(4, phone.fresh.size); assertEquals(phone.fresh.map { it.key }.toSet().size, 4)
        // What comes with a donation reaches both apps as well.
        call(setup.webhook, body(5, ""","media":{"type":"youtube","url":"https://www.youtube.com/watch?v=dQw4w9WgXcQ"}"""), "tok"); phone.has(5); pc.has(5); for (n in listOf(phone, pc)) assertEquals("dQw4w9WgXcQ", n.store.donations().first { it.name == "Donor 5" }.sent.single().youTube); assertTrue(phone.store.donations().filter { it.name != "Donor 5" }.all { it.sent.isEmpty() })
        // Somebody with another key gets nothing.
        val thief = Node("thief"); val e = assertFailsWith<DonationRefused> { SociabuzzFeed().listen(setup.webhook, Donations.newKey()) { fail("nothing may arrive") } }; assertEquals(403, e.code); assertEquals(403, assertFailsWith<DonationRefused> { SociabuzzFeed().forget(setup.webhook, Donations.newKey()) }.code); assertTrue(thief.store.donations().isEmpty())
        thief.box.save(setup.copy(url = "$url/nothing")); assertTrue(thief.box.state.first { it.problem != null }.problem!!.contains("out of date"))
        assertNull(phone.box.disconnect(true)); assertEquals(404, call(setup.webhook, body(9), "tok")); assertEquals(5, phone.store.donations().size); println("SOCIABUZZ ok"); scope.cancel()
    } }
    private object LiveCode { fun through(s: DonationSetup): DonationSetup { val c = Donations.fromCode(Donations.code(s.copy(url = "https://relay.example.dev")))!!; assertEquals(s.key, c.key); return c.copy(url = s.url) } }
}
