package app.liverelay.core.alerts

import kotlinx.serialization.Serializable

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
) {
    fun place(wide: Boolean) = if (wide) sideways else upright
    fun moved(wide: Boolean, position: PopupPlace) = if (wide) copy(sideways = position) else copy(upright = position)
    val visible get() = enabled && text.isNotBlank()
    fun valid() = text.length <= LIMIT && text.count { it == '\n' } <= 3 && text.none { it.isISOControl() && it != '\n' } &&
        colour in 0..4 && smoke in 0..90 && listOf(upright, sideways).all { it.x in 0f..1f && it.y in 0f..1f }
    companion object { const val LIMIT = 160 }
}
