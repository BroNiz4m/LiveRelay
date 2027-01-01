package app.liverelay.core.proto

import app.liverelay.core.model.*

/**
 * Turns TikTok "Webcast" messages into [CanonicalEvent]s. Field numbers follow message schema v3, the one used by
 * tiktok-live-connector 2.6.0; ConnectorFixtureTest checks them against bytes produced by that library.
 */
class Normalizer(private val deviceId: String) {
    sealed interface Result {
        data class Event(val event: CanonicalEvent) : Result
        /** A message type we do not use. Kept raw and counted, never guessed. */
        data object Ignored : Result
        data class Failed(val error: String) : Result
    }

    fun normalize(raw: RawMessage, roomId: String): Result = try {
        decode(raw, roomId)?.let { Result.Event(it) } ?: Result.Ignored
    } catch (e: Exception) {
        Result.Failed("${raw.method}: ${e.message}")
    }

    private fun decode(raw: RawMessage, roomId: String): CanonicalEvent? {
        val parse = { Pb.parse(raw.payload) }
        return when (raw.method) {
            "WebcastGiftMessage" -> parse().let { m ->
                val giftId = m.id(2) ?: m.msg(15)?.id(5) ?: return null
                val g = m.msg(15)
                build(raw, m, roomId, EventType.GIFT, user(m.msg(7), m.msg(32)), GiftData(
                    id = giftId,
                    name = g?.str(16),
                    type = g?.int(11),
                    coins = g?.int(12)?.takeIf { it > 0 },
                    repeatCount = maxOf(1, m.int(5) ?: 1),
                    repeatEnd = m.bool(9),
                    groupId = m.id(11),
                    groupCount = maxOf(1, m.int(4) ?: 1),
                    toUserId = m.msg(8)?.id(1),
                    icon = image(g?.msg(1)) ?: image(g?.msg(21)),
                    // The number of the animation. A gift that is only a picture has none.
                    animated = (g?.long(14) ?: 0L) > 0L,
                ))
            }
            // Follow and share arrive in one message type; the display key is the only thing that tells them apart.
            "WebcastSocialMessage" -> parse().let { m ->
                val key = m.msg(1)?.msg(8)?.str(1).orEmpty()
                val type = when {
                    "follow" in key -> EventType.FOLLOW
                    "share" in key -> EventType.SHARE
                    else -> return null
                }
                // A follow message still says what was true before it.
                build(raw, m, roomId, type, user(m.msg(2), follows = type == EventType.SHARE))
            }
            "WebcastLikeMessage" -> parse().let { m ->
                build(raw, m, roomId, EventType.LIKE, user(m.msg(5), follows = true)).copy(likes = m.int(2) ?: 0, likeTotal = m.long(3))
            }
            "WebcastRoomUserSeqMessage" -> parse().let { m ->
                build(raw, m, roomId, EventType.VIEWERS, null).copy(viewers = m.long(3) ?: 0, viewersTotal = m.long(7))
            }
            "WebcastSubNotifyMessage" -> parse().let { m ->
                build(raw, m, roomId, EventType.SUBSCRIBE, user(m.msg(2))).copy(subMonths = m.int(4))
            }
            // Many kinds of banner share this type. Only the one that says "became a Super Fan" is used.
            "WebcastBarrageMessage" -> parse().let { m ->
                val texts = listOfNotNull(m.msg(5), m.msg(24))
                if (texts.none { it.str(1).orEmpty().contains(SUPER_FAN_JOINED, ignoreCase = true) }) return null
                val who = user(m.msg(50)) ?: texts.firstNotNullOfOrNull { t -> t.all(4).firstNotNullOfOrNull { user(Pb.parse(it).msg(21)?.msg(1)) } }
                build(raw, m, roomId, EventType.SUPER_FAN, who?.copy(superFan = true))
            }
            "WebcastControlMessage" -> parse().let { m ->
                build(raw, m, roomId, EventType.CONTROL, null).copy(action = m.int(2) ?: 0)
            }
            "WebcastMemberMessage" -> parse().let { m -> build(raw, m, roomId, EventType.JOIN, user(m.msg(2), follows = true)) }
            "WebcastEmoteChatMessage" -> parse().let { m ->
                val pictures = m.all(3).take(MAX_STICKERS).mapNotNull { bytes ->
                    runCatching {
                        val emote = Pb.parse(bytes)
                        val id = emote.str(1) ?: emote.id(1) ?: return@runCatching null
                        Sticker(id.take(40), image(emote.msg(2)))
                    }.getOrNull()
                }
                if (pictures.isEmpty()) null else build(raw, m, roomId, EventType.CHAT, user(m.msg(2), follows = true)).copy(stickers = pictures)
            }
            "WebcastChatMessage" -> parse().let { m ->
                build(raw, m, roomId, EventType.CHAT, user(m.msg(2), m.msg(18), true)).copy(text = m.str(3), stickers = m.all(13).mapNotNull { x -> val s = runCatching { Pb.parse(x).msg(2) }.getOrNull(); (s?.str(1) ?: s?.id(1))?.let { Sticker(it.take(40), image(s!!.msg(2))) } }.take(MAX_STICKERS).ifEmpty { null })
            }
            else -> null
        }
    }

    private fun image(i: Pb?): String? = i?.all(1)?.firstOrNull()?.toString(Charsets.UTF_8)?.takeIf { it.startsWith("https://") && it.length < 1000 }

    /** [identity] is the short yes/no list TikTok adds to gifts and comments; the badges are on the user in every message.
     * [follows]: whether this kind of message can be asked if they follow the streamer. In gifts the field says something else. */
    private fun user(u: Pb?, identity: Pb? = null, follows: Boolean = false): EventUser? = u?.id(1)?.let { id ->
        val raw = u.all(64)
        val badges = raw.mapNotNull { b -> runCatching { Pb.parse(b) }.getOrNull() }
        val scenes = badges.mapNotNullTo(HashSet()) { it.int(3) }
        EventUser(
            id, u.str(38), u.str(3), u.msg(9)?.all(1)?.firstOrNull()?.toString(Charsets.UTF_8),
            // TikTok has no field for this: the badge is recognised by the name of its picture or text.
            superFan = raw.any { b -> b.toString(Charsets.ISO_8859_1).let { s -> SUPER_FAN_BADGE.containsMatchIn(s) } },
            subscriber = identity?.bool(2) == true || SCENE_SUBSCRIBER in scenes || SCENE_NEW_SUBSCRIBER in scenes || u.msg(63)?.bool(7) == true,
            moderator = identity?.bool(5) == true || SCENE_MODERATOR in scenes,
            fanLevel = badges.filter { it.int(3) == SCENE_FAN_CLUB }.firstNotNullOfOrNull { b -> b.msg(12)?.str(5)?.toIntOrNull()?.takeIf { it > 0 } },
            // 0 or nothing: no, 1: yes, 2: they follow each other.
            follows = if (follows) u.msg(22)?.let { (it.int(3) ?: 0) > 0 } else null,
        )
    }

    private fun build(raw: RawMessage, m: Pb, roomId: String, type: String, user: EventUser?, gift: GiftData? = null): CanonicalEvent {
        val common = m.msg(1)
        // createTime is documented as milliseconds; tolerate seconds rather than store a date in 1970.
        val time = common?.long(4)?.takeIf { it > 0 }?.let { if (it < 100_000_000_000L) it * 1000 else it } ?: raw.receivedAt
        val msgId = common?.id(2)
        return CanonicalEvent(
            key = if (msgId != null) "m:$msgId" else CanonicalEvent.fingerprint(roomId, type, time, user?.id, gift),
            keyKind = if (msgId != null) CanonicalEvent.MSG_ID else CanonicalEvent.FINGERPRINT,
            roomId = roomId, type = type, serverTime = time, receivedAt = raw.receivedAt, receivedBy = deviceId,
            user = user, gift = gift,
        )
    }

    private companion object {
        const val SUPER_FAN_JOINED = "ttlive_superfan_commentnotif_superfanjoined"
        val SUPER_FAN_BADGE = Regex("super[_-]?fan", RegexOption.IGNORE_CASE)
        private const val MAX_STICKERS = 10
        const val SCENE_MODERATOR = 1; const val SCENE_SUBSCRIBER = 4; const val SCENE_NEW_SUBSCRIBER = 7; const val SCENE_FAN_CLUB = 10
    }
}
