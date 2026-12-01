package app.versecards.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** Output canvas. Every ratio has a 1080 px short side, so style sizes stay comparable across ratios. */
@Serializable
enum class AspectRatio(val widthPx: Int, val heightPx: Int, val label: String) {
    PORTRAIT_9_16(1080, 1920, "9:16"),
    SQUARE_1_1(1080, 1080, "1:1"),
    LANDSCAPE_16_9(1920, 1080, "16:9");

    val ratio: Float get() = widthPx.toFloat() / heightPx
}

@Serializable
enum class SplitMode { LINES, STANZA, MANUAL }

@Serializable
data class SplitSettings(
    val mode: SplitMode = SplitMode.LINES,
    val linesPerCard: Int = DEFAULT_LINES_PER_CARD,
    val includeSectionLabels: Boolean = false,
    /**
     * MANUAL mode only: indices into the flattened lyric-line list (see CardGenerator.flattenLines)
     * after which a new card starts.
     */
    val manualBreaks: List<Int> = emptyList(),
) {
    /** Stable text form used for change detection (enum hashCodes are not stable across processes). */
    fun stableKey(): String =
        "${mode.name}|${linesPerCard.coerceIn(MIN_LINES_PER_CARD, MAX_LINES_PER_CARD)}|$includeSectionLabels|" +
            manualBreaks.sorted().joinToString(",")

    companion object {
        const val MIN_LINES_PER_CARD = 1
        const val MAX_LINES_PER_CARD = 4
        const val DEFAULT_LINES_PER_CARD = 2
    }
}

@Serializable
enum class TextAlignment { START, CENTER, END }

@Serializable
enum class VerticalPlacement { TOP, CENTER, BOTTOM }

/** Readability treatment behind the lyric text. */
@Serializable
enum class TextEffect { NONE, SHADOW, HIGHLIGHT, PANEL }

@Serializable
enum class FontFamilyOption { SANS, SANS_CONDENSED, SERIF, MONO }

@Serializable
enum class FontWeightOption(val weight: Int) { REGULAR(400), BOLD(700), BLACK(900) }

@Serializable
enum class LabelPosition { TOP, BOTTOM }

/**
 * Visual style of a card. Sizes are in pixels on a canvas whose short side is 1080 px;
 * margins are fractions of the canvas width (left/right) or height (top/bottom).
 * Colours are ARGB stored as Long to keep JSON unsigned and readable.
 */
@Serializable
data class CardStyle(
    val fontSizePx: Float = 66f,
    val lineSpacing: Float = 1.25f,
    val fontFamily: FontFamilyOption = FontFamilyOption.SANS,
    val fontWeight: FontWeightOption = FontWeightOption.BOLD,
    val textColor: Long = 0xFF111111,
    val textAlignment: TextAlignment = TextAlignment.START,
    val verticalPlacement: VerticalPlacement = VerticalPlacement.CENTER,
    val marginLeft: Float = 0.08f,
    val marginRight: Float = 0.17f,
    val marginTop: Float = 0.12f,
    val marginBottom: Float = 0.22f,
    val textEffect: TextEffect = TextEffect.HIGHLIGHT,
    val effectColor: Long = 0xFFFFFFFF,
    val panelOpacity: Float = 0.65f,
    val backgroundDim: Float = 0.25f,
    /** 0..1, mapped to a blur radius of up to 5 % of the canvas short side. */
    val backgroundBlur: Float = 0f,
    val showLabel: Boolean = true,
    val labelPosition: LabelPosition = LabelPosition.BOTTOM,
    val labelColor: Long = 0xFFFFFFFF,
) {
    companion object {
        const val MIN_FONT_SIZE = 24f
        const val MAX_FONT_SIZE = 160f
        const val MAX_MARGIN = 0.4f
    }
}

@Serializable
sealed interface Background {
    @Serializable
    @SerialName("solid")
    data class Solid(val color: Long) : Background

    @Serializable
    @SerialName("gradient")
    data class Gradient(val startColor: Long, val endColor: Long, val angleDegrees: Float = 135f) : Background

    /**
     * An image copied into app-private storage on import (so later revocation of the picker
     * grant cannot break the project). [fileName] is relative to the backgrounds directory.
     * [offsetX]/[offsetY] are -1..1 fractions of the available pan range; [zoom] >= 1.
     */
    @Serializable
    @SerialName("image")
    data class Image(
        val fileName: String,
        val zoom: Float = 1f,
        val offsetX: Float = 0f,
        val offsetY: Float = 0f,
        val fallbackColor: Long = 0xFF1B1B1F,
    ) : Background

    companion object {
        val DEFAULT: Background = Gradient(0xFF4A2A12, 0xFF0C0A09, 160f)
    }
}

@Serializable
enum class GuidePreset { SHORT_VIDEO_APPROX, REELS_APPROX, CUSTOM }

/**
 * Safe-area guides shown only while editing. They are approximations of where short-video apps
 * may overlay their UI, not platform specifications. Values are fractions of the canvas.
 */
@Serializable
data class GuideSettings(
    val enabled: Boolean = true,
    val preset: GuidePreset = GuidePreset.SHORT_VIDEO_APPROX,
    val top: Float = 0.10f,
    val bottom: Float = 0.20f,
    val left: Float = 0.04f,
    val right: Float = 0.15f,
) {
    companion object {
        fun forPreset(preset: GuidePreset, current: GuideSettings): GuideSettings = when (preset) {
            GuidePreset.SHORT_VIDEO_APPROX -> current.copy(preset = preset, top = 0.10f, bottom = 0.20f, left = 0.04f, right = 0.15f)
            GuidePreset.REELS_APPROX -> current.copy(preset = preset, top = 0.11f, bottom = 0.22f, left = 0.05f, right = 0.12f)
            GuidePreset.CUSTOM -> current.copy(preset = preset)
        }
    }
}

@Serializable
data class Card(
    val id: String,
    val lines: List<String>,
    /** When non-null this card ignores the project's global style. */
    val styleOverride: CardStyle? = null,
) {
    val text: String get() = lines.joinToString("\n")
    val isBlank: Boolean get() = lines.all { it.isBlank() }
}

@Serializable
data class Project(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val title: String = "",
    val artist: String = "",
    val lyrics: String = "",
    val splitSettings: SplitSettings = SplitSettings(),
    val cards: List<Card> = emptyList(),
    /** Signature of lyrics + split settings the current cards were generated from. */
    val generatedSignature: String? = null,
    val cardsEditedSinceGeneration: Boolean = false,
    val aspectRatio: AspectRatio = AspectRatio.PORTRAIT_9_16,
    val globalStyle: CardStyle = CardStyle(),
    val background: Background = Background.DEFAULT,
    val guides: GuideSettings = GuideSettings(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun styleFor(card: Card): CardStyle = card.styleOverride ?: globalStyle

    /** Text for the optional small song/artist label; null when both are blank. */
    val labelText: String?
        get() {
            val t = title.trim()
            val a = artist.trim()
            return when {
                t.isEmpty() && a.isEmpty() -> null
                t.isEmpty() -> a
                a.isEmpty() -> t
                else -> "$t, $a"
            }
        }

    val currentSignature: String get() = signatureOf(lyrics, splitSettings)

    /** True when cards exist but the lyrics or split settings changed after they were generated. */
    val sourceChangedSinceGeneration: Boolean
        get() = cards.isNotEmpty() && generatedSignature != null && generatedSignature != currentSignature

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1

        fun signatureOf(lyrics: String, settings: SplitSettings): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(lyrics.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(settings.stableKey().toByteArray(Charsets.UTF_8))
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
