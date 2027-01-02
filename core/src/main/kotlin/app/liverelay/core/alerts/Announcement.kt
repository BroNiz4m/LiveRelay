package app.liverelay.core.alerts

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Shared plain text, independent of the comment switch and notification queue. */
@Serializable
data class Announcement(
    val text: String = "",
    val enabled: Boolean = true,
    val size: PopupSize = PopupSize.MEDIUM,
    val colour: Int = 0,
    val smoke: Int = 45,
    val upright: PopupPlace = PopupPlace(.5f, .14f),
    val sideways: PopupPlace = PopupPlace(.5f, .08f),
    val stay: Boolean = false,
) {
    fun place(wide: Boolean) = if (wide) sideways else upright
    fun moved(wide: Boolean, position: PopupPlace) = if (wide) copy(sideways = position) else copy(upright = position)
    val visible get() = enabled && text.isNotBlank()
    fun valid() = text.length <= LIMIT && text.count { it == '\n' } <= 3 && text.none { it.isISOControl() && it != '\n' } &&
        colour in 0..4 && smoke in 0..90 && listOf(upright, sideways).all { it.x in 0f..1f && it.y in 0f..1f }
    companion object {
        const val LIMIT = 160
        fun second() = Announcement(enabled = false, upright = PopupPlace(.5f, .32f), sideways = PopupPlace(.5f, .38f))
    }
}

/** A single drag in raw screen coordinates. Never persist a tap or a cancelled gesture. */
class AnnouncementDrag(
    val wide: Boolean, private val origin: PopupPlace,
    private val downX: Float, private val downY: Float, private val slop: Int
) {
    var preview: PopupPlace? = null
        private set

    fun move(x: Float, y: Float, availableX: Int, availableY: Int) {
        val dx = x - downX
        val dy = y - downY
        if (!dx.isFinite() || !dy.isFinite()) return
        if (preview == null && abs(dx) < slop && abs(dy) < slop) return
        fun axis(from: Float, delta: Float, space: Int) =
            if (space <= 0) from else (from + delta / space).coerceIn(0f, 1f)
        preview = PopupPlace(axis(origin.x, dx, availableX), axis(origin.y, dy, availableY))
    }

    fun released(current: Announcement): Announcement {
        val at = preview ?: return current
        return if (current.visible && !current.stay) current.moved(wide, at) else current
    }
}
