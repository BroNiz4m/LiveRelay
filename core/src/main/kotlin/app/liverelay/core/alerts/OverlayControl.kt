package app.liverelay.core.alerts

import kotlinx.serialization.Serializable

enum class Layer(val label: String) {
    CHAT("Comments"), NOTICE("Announcement 1"), NOTICE2("Announcement 2"), HIGHLIGHT("Highlight"), QUEUE("Player queue"), ALERTS("Pop-ups"), DONATION("Sociabuzz")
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
    val permitted: Boolean = true, val recording: Boolean = false,
    // Optional fields keep unknown enum keys out of the original wire map on older clients.
    val second: LayerConfig? = null, val highlight: LayerConfig? = null,
    val secondWidth: Int = 0, val secondHeight: Int = 0
) {
    val wide get() = width > height
    fun expanded(): OverlayLayout {
        if (second == null && highlight == null) return this
        return copy(layers = layers + listOfNotNull(second?.let { Layer.NOTICE2 to it },
            highlight?.let { Layer.HIGHLIGHT to it }), second = null, highlight = null)
    }
}

@Serializable data class OverlayEdit(
    val layer: Layer, val wide: Boolean = false, val position: PopupPlace? = null,
    val size: PopupSize? = null, val opacity: Int? = null, val locked: Boolean? = null, val shown: Boolean? = null, val reset: Boolean = false
) {
    fun valid() = listOfNotNull(position, size, opacity, locked, shown).size == (if (reset) 0 else 1) &&
        (position == null || position.x in 0f..1f && position.y in 0f..1f) &&
        (opacity == null || opacity in 20..80)
}

@Serializable data class OverlayOptions(
    val queue: LayerConfig = LayerConfig(PopupPlace(1f, .25f), PopupPlace(.98f, .2f)),
    val donation: LayerConfig? = null,
    val chatLocked: Boolean = false, val alertsLocked: Boolean = false,
    val chatOpacity: Int = 80, val noticeOpacity: Int = 80,
    val secondOpacity: Int = 80, val highlight: LayerConfig? = null,
    val detachedPortrait: Boolean = false, val detachedLandscape: Boolean = false
) {
    fun detached(wide: Boolean) = if (wide) detachedLandscape else detachedPortrait
    fun card(chat: ChatConfig): LayerConfig {
        val base = highlight ?: LayerConfig(size = chat.size, opacity = chatOpacity)
        return base.copy(portrait = if (detachedPortrait) base.portrait else chat.upright,
            landscape = if (detachedLandscape) base.landscape else chat.sideways)
    }
}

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
