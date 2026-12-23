package dev.lai.runtime.ui.theme

import kotlinx.serialization.Serializable

/** Where the colour scheme comes from. */
@Serializable
enum class PaletteSource {
    /** LAI's own teal palette. */
    LAI,

    /** Android 12+ colours taken from the phone's wallpaper; falls back to LAI on older phones. */
    WALLPAPER,

    /** A full scheme generated from one colour the user picked. */
    CUSTOM,
}

/** How the user's own chat bubbles are filled. */
@Serializable
enum class BubbleStyle { STRONG, SOFT, NEUTRAL }

/** Plain neutral surfaces, or surfaces lightly tinted with the accent colour. */
@Serializable
enum class BackgroundStyle { PLAIN, TINTED }

/** Corner roundness used for cards, bubbles, sheets and buttons. */
@Serializable
enum class CornerStyle { COMPACT, STANDARD, ROUND }

/**
 * The complete, user-editable look of LAI. Every field has a safe default, so a stored or
 * imported value that is missing a field still produces a valid theme. Values are clamped by
 * [sanitized] before use, so a hand-edited theme file cannot produce unreadable text sizes.
 *
 * [chatBackground] is the file name of an image inside LAI's private theme folder, never a path
 * or a link: the theme engine resolves it against its own folder only.
 */
@Serializable
data class Appearance(
    val palette: PaletteSource = PaletteSource.LAI,
    val seedArgb: Long = DEFAULT_SEED,
    val bubbles: BubbleStyle = BubbleStyle.STRONG,
    val background: BackgroundStyle = BackgroundStyle.PLAIN,
    val corners: CornerStyle = CornerStyle.STANDARD,
    val textScale: Float = 1f,
    val chatBackground: String? = null,
    /** How strongly the chat background image is dimmed behind messages, 0.2..0.9. */
    val chatBackgroundDim: Float = 0.55f,
) {
    fun sanitized(): Appearance = copy(
        seedArgb = (seedArgb and 0xFFFFFFL) or 0xFF000000L,
        textScale = textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE).takeIf { !it.isNaN() } ?: 1f,
        chatBackgroundDim = chatBackgroundDim.coerceIn(MIN_DIM, MAX_DIM).takeIf { !it.isNaN() } ?: 0.55f,
        chatBackground = chatBackground?.takeIf { ThemeAssets.isValidAssetName(it) },
    )

    companion object {
        const val DEFAULT_SEED: Long = 0xFF0B6B63L
        const val MIN_TEXT_SCALE = 0.85f
        const val MAX_TEXT_SCALE = 1.4f
        const val MIN_DIM = 0.2f
        const val MAX_DIM = 0.9f

        /** Ready-made accent colours offered as one-tap swatches. */
        val SWATCHES: List<Long> = listOf(
            0xFF0B6B63L, // teal (LAI)
            0xFF1E5BB8L, // blue
            0xFF4A3FB0L, // indigo
            0xFF7B3FA6L, // purple
            0xFFB0306BL, // rose
            0xFFC0392BL, // red
            0xFFC56A12L, // orange
            0xFF8A7300L, // mustard
            0xFF2E7D32L, // green
            0xFF455A64L, // slate
        )
    }
}

/** A theme as written to an exported file: the look plus the chat image, if any, inline. */
@Serializable
data class ThemeFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val appearance: Appearance = Appearance(),
    /** WEBP or JPEG bytes of the chat background, Base64 encoded, or null. */
    val chatBackgroundImage: String? = null,
) {
    companion object {
        const val FORMAT = "lai-theme"
        const val VERSION = 1
    }
}
