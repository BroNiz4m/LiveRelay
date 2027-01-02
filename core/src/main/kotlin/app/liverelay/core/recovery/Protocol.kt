package app.liverelay.core.recovery

import app.liverelay.core.model.LiveJson
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@Serializable data class Hello(
    val deviceId: String, val name: String, val platform: String, val appVersion: String,
    val protocol: List<Int>, val schemaRead: List<Int>, val dbEpoch: String,
    /** 1: shares players, VIPs and special guests (version 1.10 and later). */
    val team: Int = 0,
    /** 1: exchanges older LIVEs, and who was seen in them (version 1.11 and later). */
    val lives: Int = 0,
    /** Real-time comment feed and announcement support, 1.20+. */ val overlay: Boolean = false, val remote: Boolean = false, val hasScreen: Boolean = false,
    val supportsUnpair: Boolean = false, val archive: Boolean = false, val motion: Boolean = false,
)
@Serializable data class Beat(
    val phase: String, val roomId: String? = null, val connected: Boolean = false, val lastServerTime: Long? = null,
    /** Milliseconds since the last event, by the sender's own clock, so the two clocks need not agree. */
    val quietFor: Long? = null, val updating: Boolean = false,
    /** Technical numbers for the other app's Diagnostics screen. Only sent when the user has switched that on. */
    val report: Map<String, String>? = null,
    /** The donation that is on the screen of this device right now. */
    val donation: String? = null,
    /** Where the comments for the streamer's screen are: one of [ChatState]. Only a phone says it, since version 1.17. */
    val chat: String? = null,
    val layout: app.liverelay.core.alerts.OverlayLayout? = null,
    val screens: List<ScreenRoute> = emptyList(), val overlayIssue: String? = null,
    val lastComment: String? = null,
    val phones: List<app.liverelay.core.team.ScreenTarget> = emptyList(),
) {
    /** A LIVE is being recorded, or was until a moment ago. */
    val recording get() = phase in setOf("CONNECTING", "CONNECTED", "RECONNECTING")
}
/** SHOWN and FOLDED: on the screen. WAITING: no LIVE is recorded. FORBIDDEN: Android does not allow it yet. */
enum class ChatState { SHOWN, FOLDED, WAITING, OFF, FORBIDDEN }
@Serializable data class Span(val from: Long, val to: Long, val open: Boolean = false)
@Serializable data class Digest(val bucket: Long, val count: Int, val xor: String)
@Serializable data class Summary(
    val roomId: String, val handle: String, val streamerId: String? = null, val title: String? = null, val startedAt: Long? = null,
    val status: String, val endedAt: Long? = null, val spans: List<Span>, val maxSeq: Long, val digests: List<Digest>,
)
@Serializable data class Wire(val seq: Long, val body: String)
@Serializable data class LeaseMsg(val op: String, val id: String = "", val roomId: String? = null, val ttlMs: Long = 0, val granted: Boolean = false, val reason: String? = null)

/** A comment that the other app is to show on its screen now. [key] is TikTok's number of it; the rest is for an app that did not receive it. */
@Serializable data class CommentAsk(val roomId: String, val key: String, val name: String? = null, val avatar: String? = null, val text: String = "", val stickers: List<String> = emptyList())

/** A donation that the other app is to show on its screen once more, to play its [video], or to take away again ([stop]). */
@Serializable data class DonationAsk(val key: String, val name: String, val cents: Long, val currency: String, val message: String = "", val test: Boolean = false,
    val media: List<app.liverelay.core.donations.DonationMedia> = emptyList(), val video: Boolean = false, val stop: Boolean = false)

/** Shows the pop-up for special guests once, as a test. */
@Serializable data class GuestAsk(val name: String, val avatar: String? = null, /** One of the other kinds of special people, since version 1.11. */ val kind: String? = null, val level: Int? = null)

/** Every message between the two apps. Unknown fields and unknown [t] values are ignored, so versions can differ. */
@Serializable data class Msg(
    val t: String, val id: Long = 0, val re: Long = 0, val hello: Hello? = null, val beat: Beat? = null, val room: String? = null, val mode: String? = null,
    val after: Long = 0, val upTo: Long = 0, val bucket: Long = 0, val summary: Summary? = null, val events: List<Wire>? = null, val more: Boolean = false,
    val lease: LeaseMsg? = null, val error: String? = null, val secret: String? = null, val comment: CommentAsk? = null, val donation: DonationAsk? = null, val sociabuzz: app.liverelay.core.donations.DonationSetup? = null, val team: app.liverelay.core.team.TeamMsg? = null, val guest: GuestAsk? = null,
    val layoutEdit: app.liverelay.core.alerts.OverlayEdit? = null, val control: Control? = null,
    val donationKeys: List<String>? = null, val donations: List<ArchiveDonation>? = null, val lives: List<Past>? = null, val seen: List<SeenRow>? = null,
)

/** A LIVE that is over. [mark] changes when there is more to fetch from it than before. */
@Serializable data class Past(val room: String, val mark: String)
/** When somebody was in a LIVE, and the newest that is known about them. */
@Serializable data class SeenRow(val id: String, val from: Long, val to: Long, val handle: String? = null, val name: String? = null, val avatar: String? = null, val badges: String? = null, val level: Long = 0, val stamp: Long = 0,
    /** First and last time they were seen following the streamer, and last time they were seen not following. Since 1.12.0. */
    val yes: Long? = null, val yesTo: Long? = null, val no: Long? = null)

class PeerError(message: String) : Exception(message)

/** Requests and answers in both directions over one connection. */
class PeerSession(private val link: SecureLink, private val handle: suspend (Msg) -> Msg?) {
    val transport get() = link.transport
    private val ids = AtomicLong(1)
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Msg>>()

    suspend fun send(m: Msg) {
        val plain = LiveJson.encodeToString(Msg.serializer(), m).toByteArray()
        link.send(if (plain.size > 1024) byteArrayOf(1) + Crypto.gzip(plain) else byteArrayOf(0) + plain)
    }

    suspend fun request(m: Msg, timeoutMs: Long = 30_000): Msg {
        val id = ids.getAndIncrement(); val answer = CompletableDeferred<Msg>()
        waiting[id] = answer
        try {
            send(m.copy(id = id))
            val r = withTimeoutOrNull(timeoutMs) { answer.await() } ?: throw PeerError(NO_ANSWER)
            r.error?.let { throw PeerError(it) }
            return r
        } finally { waiting.remove(id) }
    }

    /** Runs until the connection ends. */
    suspend fun run() = try {
        coroutineScope {
            while (true) {
                val frame = link.receive() ?: break
                val plain = if (frame[0] == 1.toByte()) Crypto.gunzip(frame.copyOfRange(1, frame.size), 2 * MAX_FRAME) else frame.copyOfRange(1, frame.size)
                val m = LiveJson.decodeFromString(Msg.serializer(), plain.toString(Charsets.UTF_8))
                if (m.re != 0L) waiting[m.re]?.complete(m)
                else launch {
                    val answer = try { handle(m) } catch (e: CancellationException) { throw e } catch (e: Exception) { Msg("ERROR", error = e.message ?: e.javaClass.simpleName) }
                    if (m.id != 0L) runCatching { send((answer ?: Msg("ERROR", error = "UNSUPPORTED")).copy(re = m.id, id = 0)) }
                }
            }
            coroutineContext.cancelChildren()
        }
    } finally {
        link.close()
        waiting.values.forEach { it.completeExceptionally(PeerError("Connection to the other app was lost")) }
    }

    fun close() = link.close()
    companion object { const val NO_ANSWER = "The other app did not answer" }
}
