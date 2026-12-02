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
 * CLASSIC: lyrics anywhere in the text area with an optional small song label.
 * BAND: lyrics anchored above a solid band along the bottom edge that carries the artist and title
 * in capitals and an optional user tag (the familiar lyric-card look; no third-party branding).
 */
@Serializable
enum class CardTemplate { CLASSIC, BAND }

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
    val template: CardTemplate = CardTemplate.CLASSIC,
    val bandColor: Long = 0xFF000000,
    val bandTextColor: Long = 0xFFFFFFFF,
) {
    companion object {
        const val MIN_FONT_SIZE = 24f
        const val MAX_FONT_SIZE = 160f
        const val MAX_MARGIN = 0.4f

        /** Square lyric card with a bottom band: regular-weight dark text on white bars, bottom-left. */
        val BAND_PRESET = CardStyle(
            fontSizePx = 50f,
            lineSpacing = 1.4f,
            fontWeight = FontWeightOption.REGULAR,
            textColor = 0xFF111111,
            textAlignment = TextAlignment.START,
            verticalPlacement = VerticalPlacement.BOTTOM,
            marginLeft = 0.06f,
            marginRight = 0.06f,
            marginTop = 0.08f,
            marginBottom = 0.0f,
            textEffect = TextEffect.HIGHLIGHT,
            effectColor = 0xFFFFFFFF,
            backgroundDim = 0.1f,
            showLabel = false,
            template = CardTemplate.BAND,
        )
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
enum class VideoLayout {
    /** The card fills the whole frame (canvas = video size). */
    FULL_FRAME,
    /** A square 1:1 card centred in a vertical 9:16 frame on black, as on TikTok/Reels. */
    SQUARE_IN_VERTICAL,
}

@Serializable
enum class VideoTransition { CUT, CROSSFADE }

/** Where the card timings of a video came from. */
@Serializable
enum class TimingSource { NONE, MANUAL, LRC_FILE, LRCLIB, ALIGNMENT }

/** Whether card starts snap to the nearest beat, the nearest bar start, or not at all. */
@Serializable
enum class BeatSnapMode { OFF, BEAT, BAR }

/** The LRCLIB record the lyrics were imported from. */
@Serializable
data class LyricsOrigin(
    val provider: String,
    val recordId: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String = "",
    val durationSec: Double = 0.0,
    val instrumental: Boolean = false,
)

/** Line-synced lyrics paired with the project's lyrics. */
@Serializable
data class SyncedLyrics(
    /** Raw LRC as received, capped at 256 KB by the caller. */
    val lrc: String,
    /** LRCLIB or ALIGNMENT. */
    val source: TimingSource,
    /** LyricsSignature.of(lyrics) at the moment the LRC was paired. */
    val lyricsSignature: String,
    /** ALIGNMENT only: the audio file the alignment was made for. */
    val audioFileName: String? = null,
    val createdAt: Long = 0L,
)

/** Beats found on the device for one audio file. Times are song positions in ms. */
@Serializable
data class BeatGrid(
    val audioFileName: String,
    val bpm: Double,
    val beatsMs: List<Long>,
    /** 4/4 bar starts (heuristic). */
    val downbeatsMs: List<Long> = emptyList(),
    /** 0..1; under 0.3 the UI warns. */
    val confidence: Float = 0f,
    val analyzerVersion: Int = 1,
)

/**
 * Lyric-video settings. Times are positions in the song (ms). [cardTimings] maps card ids to the
 * moment that card appears; cards without a timing are spaced automatically (see VideoTimeline).
 */
@Serializable
data class VideoSettings(
    /** Audio copied into app storage (files/audio); null = silent video. */
    val audioFileName: String? = null,
    val audioDisplayName: String? = null,
    val audioDurationMs: Long = 0L,
    /** Excerpt of the song used for the video. */
    val startMs: Long = 0L,
    val endMs: Long? = null,
    val cardTimings: Map<String, Long> = emptyMap(),
    val layout: VideoLayout = VideoLayout.SQUARE_IN_VERTICAL,
    val transition: VideoTransition = VideoTransition.CUT,
    val transitionMs: Int = 250,
    /** Slow zoom on the background image during each card. */
    val slowZoom: Boolean = false,
    val fps: Int = 30,
    /** Seconds per card when no timings exist and no audio is set. */
    val defaultCardMs: Long = 3500L,
    /** Where [cardTimings] came from. */
    val timingSource: TimingSource = TimingSource.NONE,
    /** Show each card this many ms before its line starts. Range 0..500; callers clamp, the model does not. */
    val syncLeadMs: Long = 0L,
    /** Beats of the current audio file; null until analysed. */
    val beatGrid: BeatGrid? = null,
    val beatSnap: BeatSnapMode = BeatSnapMode.OFF,
    /** Maximum distance from a beat for a card start to snap. Range 50..400; callers clamp, the model does not. */
    val beatSnapWindowMs: Int = 200,
    /** Cards nudged by hand; they are never snapped. */
    val unsnappedCardIds: Set<String> = emptySet(),
    /** Pulse the card on each beat. */
    val beatPulse: Boolean = false,
) {
    companion object {
        const val VIDEO_WIDTH = 1080
        const val VIDEO_HEIGHT = 1920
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
    /** Optional user text on the right of the band (e.g. a channel handle). */
    val bandTag: String = "",
    /** Optional small watermark drawn at the centre of the image area (e.g. "loki"). */
    val watermark: String = "",
    val video: VideoSettings = VideoSettings(),
    /** Set when the lyrics were imported from LRCLIB. */
    val lyricsOrigin: LyricsOrigin? = null,
    /** Line-synced lyrics (LRCLIB or alignment) paired with [lyrics]. */
    val syncedLyrics: SyncedLyrics? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun styleFor(card: Card): CardStyle = card.styleOverride ?: globalStyle

    /** Text for the optional small song/artist label; null when both are blank. */
    /** Band metadata line: ARTIST, "TITLE" in the device locale's capitals. */
    val bandText: String
        get() {
            val t = title.trim()
            val a = artist.trim()
            return when {
                t.isEmpty() && a.isEmpty() -> ""
                t.isEmpty() -> a.uppercase()
                a.isEmpty() -> "\"${t.uppercase()}\""
                else -> "${a.uppercase()}, \"${t.uppercase()}\""
            }
        }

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
