package app.liverelay.core.donations

import app.liverelay.core.diag.Diagnostics
import app.liverelay.core.model.LiveJson
import app.liverelay.core.store.LiveStore
import app.liverelay.db.Donation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import java.io.IOException

/** How the app reaches the receiver on the streamer's Cloudflare account (relay-worker/src/donations.js). */
interface DonationSource {
    /** Gives every message to [take] until the connection ends. Throws [DonationRefused] when the receiver does not accept us. */
    suspend fun listen(address: String, key: String, take: (String) -> Unit)
    /** The token that Sociabuzz shows beside the webhook. The receiver keeps only its SHA-256. */
    suspend fun setToken(address: String, key: String, token: String)
    /** Deletes everything the receiver keeps for this address. */
    suspend fun forget(address: String, key: String)
}
/** 404 or 426: the relay there is older than donations. 403: another key. */
class DonationRefused(val code: Int) : IOException("HTTP $code")

/** Sociabuzz's last call, so that the page can say why nothing arrives. [fields] are names only. */
@Serializable data class LastCall(val at: Long, val result: String, val fields: List<String> = emptyList())
@Serializable private data class Given(val seq: Long, val key: String, val at: Long, val name: String = "", val message: String = "", val amount: String = "", val currency: String = "", val settled: String = "", val settledCurrency: String = "", val test: Boolean = false, val media: List<DonationMedia> = emptyList())
@Serializable private data class Message(val t: String, val now: Long = 0, val box: String? = null, val token: Boolean = false, val last: LastCall? = null, val list: List<Given> = emptyList())

data class DonationState(val setup: DonationSetup = DonationSetup(), val online: Boolean = false, val problem: String? = null, val tokenSet: Boolean? = null, val last: LastCall? = null)

/** Keeps the connection to the receiver, stores what comes, once, and says which donations have only just been made. */
class DonationBox(private val store: LiveStore, private val source: DonationSource?, private val diag: Diagnostics, private val scope: CoroutineScope, private val retryMs: List<Long> = listOf(2_000, 5_000, 15_000, 60_000)) {
    private val _state = MutableStateFlow(DonationState(store.setting(SETUP)?.let { raw -> runCatching { LiveJson.decodeFromString(DonationSetup.serializer(), raw) }.getOrNull() } ?: DonationSetup()))
    val state: StateFlow<DonationState> = _state
    private val _fresh = MutableSharedFlow<Donation>(extraBufferCapacity = 200)
    /** Donations made within the last two minutes. What was missed for longer is stored without a pop-up. */
    val fresh: SharedFlow<Donation> = _fresh
    val available get() = source != null
    private var job: Job? = null
    private val wake = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Synchronized fun start() { job?.cancel(); val s = _state.value.setup; job = if (!s.ready || source == null) null else scope.launch(Dispatchers.IO) { keep(s, source) } }
    /** A network has appeared: no reason to wait any longer. */
    fun networkBack() { wake.tryEmit(Unit) }

    fun save(s: DonationSetup) { val same = s.key == _state.value.setup.key && s.url == _state.value.setup.url; store.putSetting(SETUP, LiveJson.encodeToString(DonationSetup.serializer(), s)); _state.update { if (same) it.copy(setup = s) else DonationState(s) }; if (!same) start() }

    /** Returns why it did not work, or null. */
    suspend fun setToken(token: String): String? { val s = _state.value.setup; return try { source!!.setToken(s.webhook, s.key, token.trim()); _state.update { it.copy(tokenSet = true) }; null } catch (e: CancellationException) { throw e } catch (e: Exception) { explain(e) } }

    /** Forgets the connection. With [everywhere] the receiver deletes the address too, so Sociabuzz's calls end there. */
    suspend fun disconnect(everywhere: Boolean): String? { val s = _state.value.setup
        if (everywhere) try { source!!.forget(s.webhook, s.key) } catch (e: CancellationException) { throw e } catch (e: Exception) { return explain(e) }
        save(DonationSetup()); return null }

    private suspend fun keep(s: DonationSetup, source: DonationSource) { var n = 0
        while (currentCoroutineContext().isActive) {
            try { val at = store.setting(AT)?.split(' ')?.takeIf { it.size == 2 }
                source.listen(s.webhook + (if (at == null) "" else "?box=${at[0]}&after=${at[1]}"), s.key) { text -> if (take(text)) n = 0 }
                _state.update { it.copy(online = false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { val first = _state.value.let { it.online || it.problem == null }; _state.update { it.copy(online = false, problem = explain(e)) }; if (first) diag.info("sociabuzz", "Not connected: ${e.message}") }
            if (withTimeoutOrNull(retryMs[n.coerceAtMost(retryMs.lastIndex)]) { wake.first() } != null) { n = 0; delay(400) } else n++
        }
    }

    private fun take(text: String): Boolean { val m = runCatching { LiveJson.decodeFromString(Message.serializer(), text) }.getOrElse { diag.warn("sociabuzz", "A message could not be read"); return false }
        when (m.t) {
            "hello" -> { if (m.box != null && store.setting(AT)?.startsWith(m.box + " ") != true) store.putSetting(AT, "${m.box} 0"); _state.update { it.copy(online = true, problem = null, tokenSet = m.token, last = m.last) }; diag.info("sociabuzz", "Connected"); return true }
            "token" -> _state.update { it.copy(tokenSet = true) }; "last" -> _state.update { it.copy(last = m.last) }
            "donations" -> { val new = m.list.mapNotNull { g -> read(g)?.takeIf(store::addDonation)?.let { g to it } }
                store.setting(AT)?.substringBefore(' ')?.let { box -> m.list.lastOrNull()?.let { store.putSetting(AT, "$box ${it.seq}") } }
                for ((g, d) in new) if (m.now - g.at < FRESH_MS) _fresh.tryEmit(d) }
        }
        return false
    }
    private fun read(g: Given): Donation? { val c = Donations.currency(g.currency, g.settledCurrency); val cents = Donations.cents(g.amount, c) ?: return null.also { diag.warn("sociabuzz", "An amount could not be read") }
        return Donation(g.key.take(80), g.at, g.name.trim().take(80).ifEmpty { "Someone" }, g.message.trim().take(500), cents, c, if (g.test) 1 else 0, DonationMedia.encode(g.media.filter { it.valid }.take(4))) }

    private fun explain(e: Exception) = when ((e as? DonationRefused)?.code) { null -> "The relay cannot be reached. LiveRelay keeps trying."; 403 -> "The relay does not accept this app. Connect it again."; 404, 426 -> "This address is wrong or out of date."; else -> "The relay answers with an error (${e.code})." }

    companion object { private const val SETUP = "sociabuzz"; private const val AT = "sociabuzz_at"; private const val FRESH_MS = 120_000L }
}
