package app.liverelay.core.alerts

/** One line of a ranking: coins or taps. */
data class Place(val id: String, val name: String, val value: Long, val avatar: String? = null)

/** Something that is shown as a short film, which the app draws itself. */
sealed interface Show {
    val kind: AlertKind; /** A new one for every time. */ val id: Long
    /** Whose it is. */ val who: Place?
    /** Two of the same place are never up together: the new one takes over. */ val slot: String
    /** How long it is, in milliseconds. */ val length: Long
    /** Nothing else is on the screen meanwhile. */ val alone: Boolean
    companion object { /** The screen says when it is over. If it does not, for example because nothing can be shown, the others wait no longer than this. */ const val SLACK = 2_500L; /** After one that was alone the other pop-ups have their turn. */ const val REST = 5_000L
        /** The gift that led to it can be read first. */ const val GIFT_FIRST = 1_500L; /** It may have to wait for its turn, but not for ever. */ const val GIFT_WAITS = 8_000L }
}

/**
 * Somebody has taken the place [rank] (1 to 3) among the gifters of this LIVE. [loser] had it before; nobody had an empty
 * one. The coins of the winner rose from [before] through a gift with the picture [gift].
 */
data class Duel(val rank: Int, val winner: Place, val loser: Place?, val before: Long, val gift: String? = null,
    /** The same two again, the other way round. */ val back: Boolean = false, /** The first gift of the LIVE. */ val first: Boolean = false,
    /** What the loser has to give to win it back; for an empty place, what the winner needs for the next one up. */ val needs: Long = 0, override val id: Long = 0) : Show {
    override val kind get() = AlertKind.TOP; override val who get() = winner; override val slot get() = "duel"; override val alone get() = true
    override val length get() = when { loser == null -> 2_000L; back || rank == 3 -> 3_500L; rank == 2 -> 4_500L; else -> 6_000L }
}

/** [who] has tapped the most now. [rival] was first before; nobody was when it is the [first] one of the LIVE. [from]: how many taps it was when they started to tap. */
data class Lead(override val who: Place, val rival: Place?, val from: Long, val first: Boolean = false, /** Taps the rival needs to win it back. */ val needs: Long = 0, override val id: Long = 0) : Show {
    override val kind get() = AlertKind.TAPPER; override val slot get() = "lead"; override val alone get() = true; override val length get() = if (rival == null) 5_000L else 6_000L
}

/** [who] has reached another [EVERY] taps. Each [LARGE] taps have a large film of their own, which needs the screen for itself. */
data class Step(override val who: Place, val taps: Long, override val id: Long = 0) : Show {
    val large get() = taps % LARGE == 0L; /** 0 is pink, then gold (5,000), violet, ice, and the legend from 20,000 on. */ val tier get() = (taps / LARGE).toInt().coerceIn(0, 4)
    override val kind get() = AlertKind.TAPS; override val slot get() = if (large) "large" else "t:${who.id}"; override val alone get() = large
    override val length get() = if (large) longArrayOf(5_800, 5_900, 5_900, 6_100)[tier - 1] else if (tier > 0) 3_900L else 3_400L
    companion object { const val EVERY = 500L; const val LARGE = 5_000L }
}

/** The likes come close to the [goal], or have reached it. [size]: from the goal before to this one. [faces]: those who tapped the most, and how many [others] did. */
data class GoalShow(val likes: Long, val goal: Long, val next: Long, val size: Long, val faces: List<Place> = emptyList(), val others: Int = 0, override val id: Long = 0) : Show {
    val reached get() = likes >= goal; override val kind get() = AlertKind.GOAL; override val who get() = null; override val slot get() = "goal"; override val alone get() = reached; override val length get() = if (reached) 6_900L else 6_000L
}

/** The gifts that are sent the most have an animation of their own, [ms] long. */
enum class GiftAct(val giftId: String, val label: String, val ms: Long) { ROSE("5655", "Rose", 1_250), TWINKLE("1499230", "Happy Twinkle", 1_350), VOTE("13651", "Popular Vote", 1_300), ROSA("8913", "Rosa", 1_500);
    companion object { fun of(id: String, name: String?) = entries.firstOrNull { it.giftId == id } ?: entries.firstOrNull { it.label.equals(name, true) } } }

/** What the pop-ups say to somebody who wants to show something. */
interface Screen {
    /** Whether this kind is shown at all. */ fun shows(kind: AlertKind): Boolean
    /** Whether there is room for something that has to be alone, now. */ fun free(kind: AlertKind, who: String?): Boolean
    companion object { val OPEN = object : Screen { override fun shows(kind: AlertKind) = true; override fun free(kind: AlertKind, who: String?) = true } }
}
