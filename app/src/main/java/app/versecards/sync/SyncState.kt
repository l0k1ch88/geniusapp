package app.versecards.sync

import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource

enum class SyncMode { AUTO, ALIGN_NOW }
enum class SyncStep { CHECKING_CACHE, SEARCHING_LRCLIB, UPLOADING }

enum class UnavailableReason {
    NO_LYRICS, NO_CARDS, NO_TITLE_ARTIST, INSTRUMENTAL, NOT_FOUND, LYRICS_MISMATCH,
    NO_AUDIO, ALIGNMENT_DISABLED, ALIGNMENT_DECLINED, OFFLINE, SERVER_BUSY, FAILED, LYRICS_CHANGED_DURING_SYNC,
}

enum class SyncWarning { DURATION_MISMATCH, LOW_COVERAGE, OUT_OF_ORDER, LRC_PAST_AUDIO_END }

sealed interface SyncState {
    data object Idle : SyncState
    data class Fetching(val step: SyncStep) : SyncState
    data class AwaitingConsent(val host: String, val audioBytes: Long, val audioName: String) : SyncState
    data class Aligning(val elapsedMs: Long, val progress: Float?) : SyncState
    data class Synced(
        val source: TimingSource,
        val timedCards: Int,
        val totalCards: Int,
        val warnings: Set<SyncWarning>,
    ) : SyncState
    data class Unavailable(val reason: UnavailableReason, val detail: String? = null) : SyncState
}

sealed interface SyncProgress {
    data class State(val state: SyncState) : SyncProgress
    data class Result(val outcome: SyncOutcome) : SyncProgress
}

data class SyncOutcome(
    val timings: Map<String, Long>,
    val source: TimingSource,
    val syncedLyrics: SyncedLyrics,
    val lyricsSignature: String,
    val cardIds: List<String>,
    val state: SyncState.Synced,
)
