package app.liverelay.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Versions exchanged between apps. See docs/EVENT_SCHEMA.md §8 and docs/RECOVERY_PROTOCOL.md §5. */
object Versions {
    const val EVENT_SCHEMA = 1
    const val EVENT_SCHEMA_MIN_READ = 1
    const val RULES = 1
    const val RECOVERY_PROTOCOL = 1
    const val RECOVERY_PROTOCOL_MIN = 1
}

/** Event types are strings so an event type added by a newer version never breaks parsing. */
object EventType {
    const val GIFT = "GIFT"
    const val FOLLOW = "FOLLOW"
    const val SHARE = "SHARE"
    const val LIKE = "LIKE"
    const val SUBSCRIBE = "SUBSCRIBE"
    /** Someone became a Super Fan during the LIVE. Counted apart from subscribers, because TikTok may send both. */
    const val SUPER_FAN = "SUPER_FAN"
    const val VIEWERS = "VIEWERS"
    const val JOIN = "JOIN"
    const val CHAT = "CHAT"
    const val CONTROL = "CONTROL"

    /** Exchanged between paired apps. JOIN and CHAT are high volume and not counted, so they stay local. */
    val RECOVERABLE = listOf(GIFT, FOLLOW, SHARE, LIKE, SUBSCRIBE, SUPER_FAN, VIEWERS, CONTROL)
    val ACTIVITY = listOf(GIFT, FOLLOW, SHARE, SUBSCRIBE, SUPER_FAN, CONTROL, CHAT)
}

object ControlAction { const val PAUSED = 1; const val UNPAUSED = 2; const val ENDED = 3; const val SUSPENDED = 4 }

enum class Mode(val prefix: String, val file: String) {
    PRODUCTION("tt", "liverelay.db"), OBSERVER("obs", "observer.db"), SIMULATION("sim", "simulation.db")
}

enum class Provenance { LOCAL, PEER, IMPORT }

@Serializable
data class EventUser(
    val id: String, val handle: String? = null, val nickname: String? = null, val avatar: String? = null,
    /** What TikTok's badges say about this person in this LIVE. False means "no badge seen", not "certainly not". */
    val superFan: Boolean = false, val subscriber: Boolean = false, val moderator: Boolean = false,
    /** Fan club level; null when there is no fan club badge. */
    val fanLevel: Int? = null,
    /** Whether they follow the streamer at this moment, as far as this message says so. */
    val follows: Boolean? = null,
) {
    val badges: Badges get() = Badges(superFan, subscriber, moderator, fanLevel)
}

/** Stored with a gifter as text, for example "SUPER_FAN,FAN:12". */
data class Badges(val superFan: Boolean = false, val subscriber: Boolean = false, val moderator: Boolean = false, val fanLevel: Int? = null) {
    fun encode(): String? = listOfNotNull("SUPER_FAN".takeIf { superFan }, "SUBSCRIBER".takeIf { subscriber }, "MODERATOR".takeIf { moderator }, fanLevel?.let { "FAN:$it" }).joinToString(",").ifEmpty { null }
    companion object {
        fun decode(s: String?): Badges { val p = s?.split(',') ?: return Badges(); return Badges("SUPER_FAN" in p, "SUBSCRIBER" in p, "MODERATOR" in p, p.firstNotNullOfOrNull { it.removePrefix("FAN:").takeIf { x -> x != it }?.toIntOrNull() }) }
    }
}

@Serializable
data class GiftData(
    val id: String,
    val name: String? = null,
    /** TikTok gift type; 1 = streakable. */
    val type: Int? = null,
    /** Coin price of one gift. Null means unknown, never zero. */
    val coins: Int? = null,
    val repeatCount: Int = 1,
    val repeatEnd: Boolean = false,
    val groupId: String? = null,
    val groupCount: Int = 1,
    val toUserId: String? = null,
    /** Address of the gift's own picture on TikTok's image servers. */
    val icon: String? = null,
    /** TikTok plays an animation for this gift. Only pop-ups need it, so it is neither stored nor sent to the paired device. */
    @kotlinx.serialization.Transient val animated: Boolean = false,
) {
    val streakable: Boolean get() = type == 1
    val sendSize: Int get() = maxOf(1, groupCount)
}

/** A picture inside a comment, for example one of the fan club. [url] is on TikTok's image servers. */
@Serializable data class Sticker(val id: String, val url: String? = null)

/** One normalized event. Ids are strings: TikTok ids are 64-bit and must never pass through a double. */
@Serializable
data class CanonicalEvent(
    val v: Int = Versions.EVENT_SCHEMA,
    val key: String,
    val keyKind: String = MSG_ID,
    val roomId: String,
    val type: String,
    /** TikTok's clock, milliseconds. The only time used for ordering and merging. */
    val serverTime: Long,
    /** This device's clock. Diagnostics only. */
    val receivedAt: Long,
    val receivedBy: String,
    val user: EventUser? = null,
    val gift: GiftData? = null,
    val likes: Int? = null,
    val likeTotal: Long? = null,
    val viewers: Long? = null,
    val viewersTotal: Long? = null,
    val action: Int? = null,
    val text: String? = null,
    val subMonths: Int? = null,
    /** The first few pictures of a comment. Null when there are none, and for comments recorded before version 1.9.0. */
    val stickers: List<Sticker>? = null,
) {
    /** Identifies one gift streak on any device. Null for everything that is not a gift. */
    val streakKey: String?
        get() = gift?.let {
            if (it.streakable) "$roomId|${user?.id}|${it.id}|${it.groupId?.takeIf { g -> g != "0" } ?: "0"}" else key
        }

    fun sameContent(type: String, userId: String?, giftId: String?, repeat: Long?) =
        type == this.type && userId == user?.id && giftId == gift?.id && repeat == (gift?.repeatCount?.toLong() ?: likes?.toLong())

    companion object {
        const val MSG_ID = "MSG_ID"
        const val FINGERPRINT = "FINGERPRINT"

        fun fingerprint(roomId: String, type: String, serverTime: Long, userId: String?, gift: GiftData?): String =
            "f:" + sha256("$roomId|$type|$userId|${gift?.id}|${gift?.groupId}|${gift?.repeatCount}|$serverTime").toHex().take(26)
    }
}

/** One message as delivered by the connector, before decoding. */
class RawMessage(val method: String, val payload: ByteArray, val receivedAt: Long)

val LiveJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

fun sha256(s: String): ByteArray = sha256(s.toByteArray(Charsets.UTF_8))
fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
fun ByteArray.toHex(): String = joinToString("") { ((it.toInt() and 0xff) + 0x100).toString(16).substring(1) }
