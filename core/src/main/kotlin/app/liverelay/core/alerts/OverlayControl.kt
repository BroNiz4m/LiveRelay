package app.liverelay.core.alerts

import kotlinx.serialization.Serializable

enum class Layer(val label: String) {
    CHAT("Comments"), NOTICE("Announcement"), QUEUE("Player queue"), ALERTS("Pop-ups"), DONATION("Sociabuzz")
}

@Serializable data class LayerConfig(
    val portrait: PopupPlace = PopupPlace(), val landscape: PopupPlace = PopupPlace(),
    val size: PopupSize = PopupSize.MEDIUM, val opacity: Int = 80,
    val locked: Boolean = false, val shown: Boolean = true
) {
    fun at(wide: Boolean) = if (wide) landscape else portrait
    fun edit(e: OverlayEdit): LayerConfig {
        if (locked && e.position != null) return this
        return copy(portrait = e.position?.takeUnless { e.wide } ?: portrait,
            landscape = e.position?.takeIf { e.wide } ?: landscape,
            size = e.size ?: size, opacity = e.opacity ?: opacity,
            locked = e.locked ?: locked, shown = e.shown ?: shown)
    }
}

// Only layout information travels with a heartbeat. No screenshot, text or local file paths.
@Serializable data class OverlayLayout(
    val width: Int, val height: Int, val layers: Map<Layer, LayerConfig>,
    val count: Int = 0, val noticeWidth: Int = 0, val noticeHeight: Int = 0,
    val permitted: Boolean = true, val recording: Boolean = false
) { val wide get() = width > height }

@Serializable data class OverlayEdit(
    val layer: Layer, val wide: Boolean = false, val position: PopupPlace? = null,
    val size: PopupSize? = null, val opacity: Int? = null, val locked: Boolean? = null, val shown: Boolean? = null
) {
    fun valid() = listOfNotNull(position, size, opacity, locked, shown).size == 1 &&
        (position == null || position.x in 0f..1f && position.y in 0f..1f) &&
        (opacity == null || opacity in 20..80)
}

@Serializable data class OverlayOptions(
    val queue: LayerConfig = LayerConfig(PopupPlace(1f, .25f), PopupPlace(.98f, .2f)),
    val donation: LayerConfig? = null,
    val chatLocked: Boolean = false, val alertsLocked: Boolean = false,
    val chatOpacity: Int = 80, val noticeOpacity: Int = 80
)

enum class QueueRequest {
    TIMED, PIN, HIDE;
    companion object {
        fun parse(text: String?): QueueRequest? = when (text?.trim()?.lowercase()) {
            "!queue" -> TIMED
            "!showqueue" -> PIN
            "!hidequeue" -> HIDE
            else -> null
        }
    }
}
