# Plan: LRCLIB import, automatic card sync, cross-tab playback and beat cuts (target 1.2.0)

Status: **D1–D3 accepted (2026-12-02). Specs written: [T-007](../tasks/T-007.md) to [T-023](../tasks/T-023.md).**
D4 and D5 decided 2026-12-02 (Oracle Cloud Ampere A1, CPU-only, DuckDNS + Caddy; User-Agent with the TikTok link). Written against `main` at `9f68049`. No app code has changed yet.

## 1. What changes for the user

1. **Song tab → "Import lyrics from a service…"** opens a search dialog pre-filled with the title and artist. The
   user taps **Search**, picks a result, and the lyrics field fills in. Cards are generated (or the usual "Replace
   cards" confirmation appears). If the result has synced lyrics, the cards are timed at once.
2. **Video tab → "Sync automatically"** times every card without tapping:
   - **Tier 1 (LRCLIB):** use the `.lrc` cached at import, or look up LRCLIB's `syncedLyrics`.
   - **Tier 2 (forced alignment):** if LRCLIB has nothing usable, upload the song and the lyric lines to our
     alignment server (FastAPI + the MMS forced aligner on a CPU-only Oracle Cloud ARM machine), which returns
     line times.
3. **A play bar on the Song, Video and Export tabs.** One shared player sits above the tab bar and keeps playing
   when you switch tabs. While it plays:
   - **Song:** the lyric lines of the active card are highlighted in the lyrics field.
   - **Video:** the active card's row is highlighted in the timing list, and tapping a row seeks there.
   - **Export:** the active card's file (`007.png`) is highlighted, with its start and end time.
4. **Cuts on the beat.** The app finds the song's beats on the device (no upload). With **Cut on the beat** set to
   *Beat* or *Bar*, each card change snaps to the nearest beat or bar line within a small window. Snapping is
   non-destructive: the stored timings don't change, and nudged cards stay where the user put them. An optional
   **Beat pulse** gives the background a slight zoom pulse on every beat, in both the preview and the MP4.
5. **PNG export gets a timing sheet.** When cards are timed, folder and ZIP exports add `timings.csv` and
   `timings.lrc` next to the PNGs, so a video editor such as CapCut can place the cards at the right times.

## 2. Decisions

| # | Decision | Status |
|---|---|---|
| D1 | Use LRCLIB as a lyrics source. Its docs (checked 2026-12-02) state no terms and no licence for the community-submitted lyrics. The picker says "Lyrics from LRCLIB (community-submitted). Make sure you have the right to use them." | **Accepted 2026-12-02** |
| D2 | Add the `INTERNET` permission. Network calls happen only after an explicit tap (Search, Sync automatically, the alignment upload). No background traffic, no analytics. | **Accepted 2026-12-02** |
| D3 | Upload the song to the alignment server, after a confirmation each time that names the host and the file size. The server deletes the audio when the job ends. | **Accepted 2026-12-02** |
| D4 | The alignment server runs on the owner's Oracle Cloud Always Free Ampere A1 instance (aarch64, resized to 2 OCPU / 12 GB, the account's A1 limit, fresh Ubuntu 24.04), CPU only. HTTPS through a free DuckDNS name (`<name>.duckdns.org`) and Caddy with an automatic Let's Encrypt certificate. `versecards.alignUrl = https://versalyrics.duckdns.org` (live since 2026-12-02; a 3-min song aligns in about 2.5 min). Tier 2 stays hidden while the property is empty. | **Decided 2026-12-02** |
| D5 | The User-Agent string `VerseCards/1.2.0 (+https://www.tiktok.com/@l0k1.music)` (version from `versionName`). LRCLIB asks for a homepage or contact; the repo is private, so the public TikTok is the contact. | **Decided 2026-12-02** |

Not decided by D1–D3: beat analysis. It runs entirely on the device and needs no new permission.

A human applies D1–D3 to `AGENTS.md` §1 in T-007 (agents can't edit that file). The README's "Lyrics providers"
and "Privacy" sections are rewritten in T-022, when the feature ships, so the README never describes behaviour the
app doesn't have yet.

## 3. Architecture fit

Two design rules keep the existing pipeline unchanged:
- **Automatic sync only writes `VideoSettings.cardTimings`**, exactly like `ProjectViewModel.importLrc` and
  tap-sync. `VideoFrameComposer`, `VideoExportManager`, the nudges, "Clear timings" and undo work as before.
- **Beat snapping happens inside `VideoTimeline.build`.** It's derived, never stored, so the preview, the play
  bar and the MP4 all see the same snapped cuts, and turning snapping off restores the stored times.

```
SongTab ──"Import…"──▶ LyricsImportDialog ──▶ ProjectViewModel.importLyrics(match)
                                                 │ one undoable edit: lyrics + lyricsOrigin + syncedLyrics
VideoTab ──"Sync automatically"──▶ SyncManager (app-scoped) ── cache ▸ LrclibClient ▸ AlignmentClient
                                         │  LrcDocument.parse → CardTimingMapper.map
                                         ▼
                           ProjectSession.update("sync timings") → VideoSettings.cardTimings
VideoTab ──"Cut on the beat"──▶ BeatAnalysisManager ── PcmDecoder → OnsetEnvelope → BeatTracker
                                         ▼
                           ProjectSession.update(no undo) → VideoSettings.beatGrid
                                         ▼
     VideoTimeline.build(cards, video) = resolveCardTimes → BeatSnap (if on) → segments
        ├─ ProjectEditorScreen: PlaybackController + EditorPlaybackBar (Song / Video / Export)
        │     └─ LocalEditorPlayback → SongTab line highlight, VideoTab row highlight, ExportTab file highlight
        ├─ VideoPlayerScreen (same PlaybackController) → VideoFrameComposer (+ beat pulse)
        └─ VideoExportManager → VideoFrameComposer (+ beat pulse) → MP4
ExportManager (PNG) ── TimingSheet.csv / .lrc from the same timeline
```

New packages: **`sync/`** (lyrics sync), **`beat/`** (beat analysis) and **`ui/playback/`** (shared player).

| File | Kind | Task | Responsibility |
|---|---|---|---|
| `sync/LrcDocument.kt` | pure | T-008 | Full LRC parse and `toPlainLyrics()`. |
| `sync/LyricsSignature.kt` | pure | T-008 | Hash of the lyric lines only (labels and blank lines excluded). |
| `sync/TextMatch.kt` | pure | T-009 | Normalization and line similarity. |
| `sync/CardTimingMapper.kt` | pure | T-009 | Aligns LRC lines to lyric lines, and lyric lines to cards. `cardLineSpans()`. |
| `beat/Fft.kt`, `beat/OnsetEnvelope.kt`, `beat/BeatTracker.kt`, `beat/BeatSnap.kt` | pure | T-011 | FFT, spectral-flux onsets, tempo + dynamic-programming beat tracking, snapping. |
| `sync/HttpTransport.kt` | seam | T-012 | `HttpTransport` interface plus the `HttpURLConnection` implementation. |
| `sync/LrclibClient.kt`, `sync/LrclibLyricsProvider.kt` | network | T-012 | LRCLIB API and the `LyricsProvider` adapter. |
| `sync/AlignmentClient.kt`, `sync/Multipart.kt` | network | T-013 | Alignment jobs (§6). |
| `beat/PcmDecoder.kt` | Android | T-015 | `MediaExtractor` + `MediaCodec` → mono PCM at 11 025 Hz, streamed. |
| `beat/BeatAnalysisManager.kt` | app-scoped | T-015 | Runs the analysis once per audio file and stores the `BeatGrid`. |
| `sync/SyncState.kt`, `sync/SyncRepository.kt`, `sync/SyncManager.kt` | orchestration | T-016 | Tiers, states, applying results. |
| `video/PlaybackCues.kt` | pure | T-017 | Active card, card start and end, and position math for the play bar. |
| `ui/playback/PlaybackController.kt`, `EditorPlaybackBar.kt`, `LocalEditorPlayback.kt` | UI | T-017 | One clock (ExoPlayer, or the wall clock when silent), the bar, and a CompositionLocal for the tabs. |
| `ui/editor/LyricsImportDialog.kt` | UI | T-018 | Search, results, preview, confirm. |
| `sync/LyricsHighlight.kt` | pure | T-020 | Character ranges of a card's lyric lines inside the lyrics text. |
| `export/TimingSheet.kt` | pure | T-020 | `timings.csv` and `timings.lrc` contents. |

Changed files (owning task in brackets):
- **`model/Project.kt`** [T-010]: §4 fields.
- **`AndroidManifest.xml`** [T-010]: INTERNET and the `networkSecurityConfig` reference.
- **`app/build.gradle.kts`** [T-010]: BuildConfig fields, version 1.2.0 (code 3).
- **`video/LrcParser.kt`** [T-008]: `parse()` delegates to `LrcDocument`.
- **`lyrics/CardGenerator.kt`** [T-009]: `generateWithSourceLines()`.
- **`lyrics/LyricsProvider.kt`** [T-012 widen, T-018 registry]: richer `SongMatch` and `ImportedLyrics`; providers
  come from `AppContainer`.
- **`video/VideoTimeline.kt`** [T-015]: `effectiveCardTimes()` and snapping in `build()`.
- **`ui/editor/ProjectEditorScreen.kt`** [T-017]: hosts the controller and the bar, provides
  `LocalEditorPlayback`.
- **`ui/video/VideoPlayerScreen.kt`** [T-017]: uses `PlaybackController`.
- **`AppContainer.kt`** [T-018]: builds the clients and managers.
- **`ui/ProjectViewModel.kt`** [T-018, then T-019]: import in T-018; sync and beat actions in T-019.
- **`ui/editor/SongTab.kt`** [T-018, then T-020]: import dialog in T-018; highlight and status in T-020.
- **`ui/editor/VideoTab.kt`** [T-019, then T-021]: sync, beat controls and highlight in T-019; the pulse switch in
  T-021.
- **`ui/editor/ExportTab.kt`**, **`export/ExportManager.kt`** [T-020]: highlight and the timing sheet.
- **`video/VideoFrameComposer.kt`** [T-021]: beat pulse.

**No new library dependencies.** HTTP uses `java.net.HttpURLConnection` and the existing
`kotlinx-serialization-json`; multipart bodies are written by hand. Audio decoding uses the platform `MediaCodec`,
and the FFT and beat tracking are plain Kotlin. Playback uses the existing `media3-exoplayer`.

## 4. Persisted model contract (`model/Project.kt`, T-010)

Every field has a default, and `ProjectJson` already has `ignoreUnknownKeys = true, encodeDefaults = true`, so
`schemaVersion` stays 1 and 1.1.0 projects load unchanged.

```kotlin
@Serializable enum class TimingSource { NONE, MANUAL, LRC_FILE, LRCLIB, ALIGNMENT }
@Serializable enum class BeatSnapMode { OFF, BEAT, BAR }

@Serializable data class LyricsOrigin(
    val provider: String, val recordId: Long, val trackName: String, val artistName: String,
    val albumName: String = "", val durationSec: Double = 0.0, val instrumental: Boolean = false,
)

@Serializable data class SyncedLyrics(
    val lrc: String,                    // raw LRC as received, capped at 256 KB
    val source: TimingSource,           // LRCLIB or ALIGNMENT
    val lyricsSignature: String,        // LyricsSignature.of(lyrics) when it was paired
    val audioFileName: String? = null,  // ALIGNMENT only
    val createdAt: Long = 0L,
)

/** Beats found on the device for one audio file. Times are song positions in ms. */
@Serializable data class BeatGrid(
    val audioFileName: String,
    val bpm: Double,
    val beatsMs: List<Long>,
    val downbeatsMs: List<Long> = emptyList(),   // 4/4 bar starts (heuristic)
    val confidence: Float = 0f,                  // 0..1; under 0.3 the UI warns
    val analyzerVersion: Int = 1,
)

// Project:       lyricsOrigin: LyricsOrigin? = null, syncedLyrics: SyncedLyrics? = null
// VideoSettings: timingSource: TimingSource = NONE
//                syncLeadMs: Long = 0L                 // show cards this much before the line (0..500)
//                beatGrid: BeatGrid? = null
//                beatSnap: BeatSnapMode = OFF
//                beatSnapWindowMs: Int = 200           // 50..400
//                unsnappedCardIds: Set<String> = emptySet()  // nudged cards are never snapped
//                beatPulse: Boolean = false
```

A 4-minute song at 180 BPM is 720 beats, about 6 KB of JSON, which is fine inside the project file.

## 5. LRCLIB integration (T-012)

Facts from `https://lrclib.net/docs.txt` (2026-12-02):

| Endpoint | Use | Params | Notes |
|---|---|---|---|
| `GET /api/search` | Import picker | `track_name` (+ `artist_name`, `album_name`) or `q` | `q` or `track_name` is required, otherwise `[]`. Up to 20 results. |
| `GET /api/get` | Sync of typed lyrics | `track_name`, `artist_name` required; `album_name`, `duration` (s, 1–3600) optional | Matches within ±2 s of the duration. 404 `{"statusCode":404,"name":"TrackNotFound","message":…}`. |
| `GET /api/get/{id}` | Re-fetch an imported record | `id` | Same record shape. |

Fields used: `id`, `trackName`, `artistName`, `albumName`, `duration` (number of seconds, may be fractional),
`instrumental`, `plainLyrics?`, `syncedLyrics?`.

Client rules:
- Every request sends the User-Agent (D5). An identified client gets about 90 requests/min.
- Requests go out one at a time, only after an explicit tap. Search runs on the Search button, never per keystroke.
- On 429, honour `Retry-After` plus up to 30 % jitter, once, then report "busy".
- Parameters are UTF-8 URL-encoded.
- Timeouts: 10 s to connect, 20 s to read. Network failures map to `Offline`; no `ACCESS_NETWORK_STATE` permission.
- Malformed JSON → `BadResponse`. A search response over 2 MB is rejected.

## 6. Forced-alignment backend: API contract v1 (T-013 client, T-014 server)

The base URL is `BuildConfig.ALIGN_BASE_URL`, from the Gradle property `versecards.alignUrl`. When it's empty,
tier 2 is hidden. HTTPS only; a debug-only network security config allows cleartext to `10.0.2.2` and `localhost`.
The server uses jobs instead of one long request because alignment on the CPU-only server (D4) is expected to take
one to two minutes per song on the server's 2 ARM cores (an estimate, to be measured in T-014).

**`POST /v1/alignments`** (multipart/form-data):

| Part | Type | Required | Meaning |
|---|---|---|---|
| `audio` | file `audio/*` | yes | The whole song from `files/audio` (≤ 50 MB). |
| `lines` | `application/json` | yes | `{"lines":["…",…]}`: non-empty lyric lines in order, labels removed. |
| `stanzaBreaks` | `application/json` | no | Line indices after which a stanza ends. |
| `language` | text | no | ISO 639-1 or `auto` (default). |
| `granularity` | text | no | `line` (default) or `word`. |

The request sends the User-Agent and an optional `X-VerseCards-Key`, which is a revocable shared key and not a
secret. The response is `202 {"jobId":"…","status":"queued","pollAfterMs":2000}`.

**`GET /v1/alignments/{jobId}`** returns `status` (queued | running | done | failed) and optionally `progress`
(0..1) and `pollAfterMs`.
- When `done`, `result` holds `language`, `audioDurationMs`, `model`, `lrc`, and `lines`: **exactly one entry per
  submitted line, by `index`**, each `{index, startMs|null, endMs|null, confidence}`.
- When `failed`, `error` holds `{code, message}`.

**`DELETE /v1/alignments/{jobId}`** → `204`. It cancels the job and deletes the audio.

Errors are `{"error":{"code","message"}}`:

| Status | Code | Meaning |
|---|---|---|
| 400 | `bad_request` | |
| 404 | `job_not_found` | The job expired. |
| 413 | `payload_too_large` | |
| 415 | `unsupported_media` | |
| 422 | `lyrics_mismatch` or `no_vocals` | |
| 429 / 503 | `rate_limited` / `busy` | With `Retry-After`. |

Client rules: poll from 2 s, backing off ×1.5 up to 10 s. Time out after 10 min. Cancelling sends DELETE. The
upload is streamed from the file.

Server rules: delete the audio and lyrics when the job ends, or after 1 h at most. Log no lyrics. Confirm an align
model for Ukrainian (`uk`).

## 7. Sync state machine (T-016)

```kotlin
sealed interface SyncState {
    data object Idle : SyncState
    data class Fetching(val step: SyncStep) : SyncState          // CHECKING_CACHE, SEARCHING_LRCLIB
    data class AwaitingConsent(val host: String, val audioBytes: Long, val audioName: String) : SyncState
    data class Aligning(val elapsedMs: Long, val progress: Float?) : SyncState
    data class Synced(val source: TimingSource, val timedCards: Int, val totalCards: Int,
                      val warnings: Set<SyncWarning>) : SyncState
    data class Unavailable(val reason: UnavailableReason) : SyncState
}
enum class UnavailableReason { NO_LYRICS, NO_CARDS, NO_TITLE_ARTIST, INSTRUMENTAL, NOT_FOUND, LYRICS_MISMATCH,
    NO_AUDIO, ALIGNMENT_DISABLED, ALIGNMENT_DECLINED, OFFLINE, SERVER_BUSY, FAILED, LYRICS_CHANGED_DURING_SYNC }
enum class SyncWarning { DURATION_MISMATCH, LOW_COVERAGE, OUT_OF_ORDER, LRC_PAST_AUDIO_END }
```

The tiers run in order:
1. **Preconditions:** lyrics (`NO_LYRICS`) and cards (`NO_CARDS`).
2. **Cache:** a valid `syncedLyrics` is one whose signature equals the current lyrics and, for ALIGNMENT, whose
   audio file is the current one. Map it with no network.
3. **LRCLIB:**
   - Call `/api/get` with title, artist, album (from `lyricsOrigin`) and `round(audioDurationMs / 1000)`.
   - On 404, call `/api/search` and take the best record that has synced lyrics (§11 sorting).
   - `instrumental` → `INSTRUMENTAL`.
   - The LRC must cover at least 70 % of the lyric lines; otherwise go on to tier 2.
4. **Alignment:**
   - Needs audio (`NO_AUDIO`) and a configured URL (`ALIGNMENT_DISABLED`).
   - In `SyncMode.AUTO`, the flow stops at `AwaitingConsent(host, size, name)`. The UI asks the user. **Upload**
     starts `SyncMode.ALIGN_NOW`, which skips the cache and LRCLIB. **Not now** → `ALIGNMENT_DECLINED`.
   - Emits `Aligning` while it polls.
5. **Apply:**
   - Re-read the session, and stop with `LYRICS_CHANGED_DURING_SYNC` if the signature or the card ids changed.
   - Otherwise make one undoable edit, "sync timings", that sets `cardTimings`, `timingSource`, `syncedLyrics` and
     `unsnappedCardIds = emptySet()`.

`SyncManager` is app-scoped, like `VideoExportManager`. It runs one job per project, and starting a sync again
cancels the old one. Its status is `StateFlow<Map<String, SyncState>>`.

## 8. Mapping LRC onto split cards (T-008, T-009)

**Parse (`LrcDocument`):**
- Stamps `[mm:ss]`, `[mm:ss.x]`, `[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss:xx]`; 1–3-digit minutes; several stamps per
  line.
- `[offset:±N]`: a positive offset makes lyrics appear sooner, so time = stamp − N, clamped at 0.
- Metadata `[ar:] [ti:] [al:] [length:] [by:]`.
- Word tags `<mm:ss.xx>` are stripped.
- A stamped empty line is a **gap**: it separates stanzas in `toPlainLyrics()` and is never matched to a card.
- A stamped header line (`[00:12.00] [Chorus]`) is dropped.
- BOM and CRLF are handled, and the text is never altered.

**Line alignment:**
- The lyric lines are `LyricsParser.parse(lyrics).flatMap { it.lines }`, which already leaves out labels.
- They're aligned to the LRC lines with monotonic Needleman–Wunsch.
- Normalization: NFKC, lowercase, apostrophes unified, then letters and digits only (Cyrillic kept).
- Line similarity: 1.0 equal, 0.85 prefix, otherwise the Levenshtein ratio when ≥ 0.6.
- Output: `lineTimes: List<Long?>` and `coverage`.
- ALIGNMENT results skip this step, because they're indexed by line already.

**Lyric lines → cards (`cardLineSpans`):**
- **Cards are still as generated** (not edited, and the signature matches): use
  `CardGenerator.generateWithSourceLines()`.
  - *By lines:* chunks of n lines inside each stanza.
  - *By stanza:* one card per blank-line block, with or without `[Section]` tags.
  - *Manual:* the breaks index into `flattenLines(includeLabels)`. Convert those indices to lyric-line indices by
    skipping label entries; a card that starts with a shown label takes its first real line.
- **Cards were edited:** take each card's first non-label line and greedily find the next lyric line with
  similarity ≥ 0.85 (a card made from a selection matches by prefix or contains). The span covers that card's
  matched lines. T-009 ships the greedy, prefix-only version; T-023 replaces it with a monotonic assignment
  over all cards and adds "contains", so one misplaced card can't take the later cards down with it.
- **Card time** = `lineTimes[firstLine] − syncLeadMs`, clamped to ≥ 0. Untimed cards are left out of the map, and
  `VideoTimeline` interpolates them.
- **Regenerating:** `generateCards()` re-maps a valid cached LRC, so changing the split mode keeps the cards
  synced with no network.

## 9. Playback on the Song, Video and Export tabs (T-017, T-019, T-020)

**One controller per open editor.** `PlaybackController` is created in `ProjectEditorScreen`, so it survives tab
switches. It's released when the editor leaves the composition or the project's audio file changes.
- It wraps ExoPlayer when there is audio, and otherwise a wall clock over the timeline (a silent preview).
- API: `positionMs: State<Long>` (song time, updated every frame while playing), `isPlaying`, `play()`, `pause()`,
  `seekTo(songMs)`, `toggle()`, `range: LongRange` (the excerpt).
- The frame loop and seek logic are moved, unchanged, out of `VideoPlayerScreen`, which now uses the controller
  too, so there is one clock implementation.
- It pauses on `ON_STOP` and before navigating to the full-screen player, card editor or preview.

**`EditorPlaybackBar`** sits above the `NavigationBar` on SONG, VIDEO and EXPORT when the project has cards.
- It shows play/pause, the time `0:12.40 / 0:30.00`, a scrubber over the excerpt with beat ticks when a grid
  exists, and "Card 7 of 26".
- It's hidden on CARDS and DESIGN.
- Hiding the bar doesn't stop playback: the tabs stay reachable, so it keeps playing.

**`LocalEditorPlayback`** is a CompositionLocal of `EditorPlayback(positionMs, isPlaying, activeCardIndex,
timeline, seekTo)`, provided by `ProjectEditorScreen`.
- The tabs read it, so their signatures don't change and later tasks don't need to own `ProjectEditorScreen`.
- `activeCardIndex` comes from `PlaybackCues.activeCard(timeline, positionMs)`: `-1` during the intro, then the
  card whose segment contains the position, using the beat-snapped timeline.

What each tab does with it:

| Tab | Behaviour while a position is set (playing, or paused mid-song) |
|---|---|
| Song (T-020) | The active card's lyric lines get a background highlight in the lyrics field, through a `VisualTransformation` with `OffsetMapping.Identity`, so the text and cursor are untouched. Ranges come from `LyricsHighlight.charRanges(lyrics, cardLineSpans[active])`. No highlight while the field has focus. A status line shows the sync state. |
| Video (T-019) | The active card's row is highlighted and scrolled into view. Tapping a row's time seeks there. The beat-snapped time is shown, with a "♪" when it was snapped. |
| Export (T-020) | The active card's file name and thumbnail are highlighted, with "plays 0:12.40–0:15.10". The "Before you export" list says whether `timings.csv` will be included. |

## 10. Cuts on the beat (T-011, T-015, T-019, T-021)

**Analysis (on the device, no network):**
- `PcmDecoder` decodes the audio with `MediaExtractor` + `MediaCodec`, downmixes to mono, and resamples to
  11 025 Hz (linear interpolation). It streams chunks to `OnsetEnvelope`, so a 4-minute song never sits in memory
  as PCM.
- `OnsetEnvelope` runs an STFT (window 1024, hop 256, about 43 frames/s, Hann). Its output is the half-wave
  rectified log-magnitude spectral flux, high-pass filtered and normalized.
- `BeatTracker`:
  - Tempo: autocorrelation of the envelope over 60–200 BPM, weighted by a log-Gaussian centred on 120 BPM.
  - Beats: Ellis-style dynamic programming (the onset strength plus a penalty for deviating from the tempo
    period).
  - Downbeats: the phase (0–3) whose beats carry the most onset energy, assuming 4/4.
  - Confidence: the autocorrelation peak against its mean.
- `BeatAnalysisManager` (app-scoped) runs the analysis when snapping is first turned on, or after the song is
  replaced while snapping is on. It reports `Analyzing(progress)`, `Ready` or `Failed`, and stores the result as
  `beatGrid` without an undo entry (it's derived data).

**Snapping (`BeatSnap.apply`, called from `VideoTimeline.build` and `effectiveCardTimes`):**
- It applies only when `beatSnap != OFF` and `beatGrid.audioFileName == audioFileName`.
- The grid is `beatsMs` for *Beat* and `downbeatsMs` for *Bar*.
- For each card not in `unsnappedCardIds`:
  - Prefer the grid point at or before the card time, up to `beatSnapWindowMs` earlier.
  - Otherwise take a point up to `beatSnapWindowMs / 2` later.
  - Otherwise keep the time.
  - The preference is earlier because a card that appears after the singer starts reads as late.
- Order and `MIN_CARD_MS` are kept. If a snap would break either, that card keeps its unsnapped time.
- Tap-sync results **are** snapped (tap roughly, land on the beat). A ±0.1 s nudge adds the card to
  `unsnappedCardIds`, so the nudge holds. "Clear timings" and a new sync empty the set.

**Beat pulse (T-021, optional):**
- `VideoFrameComposer` scales the background by `1 + 0.03 · e^(−t/120 ms)` after each beat, multiplied with the
  slow zoom.
- It only affects the background layer; the card text stays still and readable.
- The preview and the export share the composer, so they match.

**UI (Video tab, T-019):**
- A "Cut on the beat" segmented control (Off / Beat / Bar).
- A window slider (50–400 ms).
- "≈ 92 BPM", with a warning when the confidence is under 0.3 ("The beat is unclear in this song; snapping may
  feel random").
- An analysis progress row.
- Beat ticks on the play bar.

## 11. Import flow (T-018)

**Dialog:**
- Title and Artist fields, pre-filled.
- **Search** sends `track_name` + `artist_name`, or `q` when only one field is set.
- Each result shows `trackName — artistName · albumName · m:ss`, a chip (Synced / Plain only / Instrumental), and
  a ⚠ when its duration differs from the project audio by more than 2 s.
- Order: synced first, then the closest duration, then LRCLIB's order. Instrumental rows are disabled.
- Tapping a row previews 6 lines. "Use these lyrics" confirms.
- The footer carries the D1 attribution.
- States: searching (Cancel), empty, offline, busy, error.

**`importLyrics(match)`:**
- Lyrics = `plainLyrics`, or `LrcDocument.parse(synced).toPlainLyrics()` when that's null.
- Title and artist are filled **only when blank**.
- One undoable edit, "import lyrics", sets `lyrics`, `lyricsOrigin` and `syncedLyrics` (when present).
- When the existing lyrics aren't empty, the dialog first asks "Replace your lyrics? You can undo this."
- Cards:
  - none yet → `generateCards()`, which maps the cached LRC ("Imported lyrics. Timed 24 of 26 cards.")
  - cards exist → the existing "Regenerate cards?" confirmation.

**Field re-sync:**
- `SongTab` keeps local `TextFieldValue` state keyed on `project.id`.
- The VM exposes `lyricsFieldRevision: StateFlow<Int>`, which increments on import and on undoing an import.
- `SongTab` adds it to the `rememberSaveable` keys of title, artist and lyrics. Otherwise the field shows stale text
  and the next keystroke overwrites the import.

**Placeholder:** `LyricsProviders.UNAVAILABLE_EXPLANATION` is removed. With no providers, the button is hidden.

## 12. Video tab sync UI (T-019)

- **Sync automatically** sits next to Tap to sync, Space evenly, Import .lrc and Clear timings.
- A status row shows the `SyncState`: "Checking saved timings…", "Searching LRCLIB…", "Aligning with the song…
  0:18 · Cancel", "Synced from LRCLIB: 24/26 cards", or "Couldn't sync: <reason> · Retry".
- MANUAL timings get a confirmation before they're overwritten.
- Before an alignment upload: "Upload <song> (8.4 MB) and the lyrics to <host> for alignment? The server deletes
  them when it's done."
- A "Show cards early" slider for `syncLeadMs` (0–500 ms). A change re-maps from the cached LRC.
- `timingSource` is set by every producer:
  - tap-sync → MANUAL
  - `.lrc` file → LRC_FILE (and `importLrc` switches from `LrcParser.matchToCards` to `CardTimingMapper`)
  - nudge → keeps the source and adds the card to `unsnappedCardIds`
  - clear, or replacing or removing the audio → NONE

## 13. Phases and tasks

The specs are in `docs/tasks/`. Owns lists are disjoint within each phase, and each hot spot is owned by one task
at a time.

| Phase | Task | Agent | Depends on | What |
|---|---|---|---|---|
| 0 | [T-007](../tasks/T-007.md) | human | – | Apply D1–D3 to AGENTS.md, record D4 and D5. Merged (#12). |
| 1 | [T-008](../tasks/T-008.md) | any | – | LRC parser v2, lyrics signature. |
| 1 | [T-009](../tasks/T-009.md) | claude | – | Card timing mapper, `generateWithSourceLines`, `cardLineSpans`. |
| 1 | [T-010](../tasks/T-010.md) | claude | T-007 | Contract: model, manifest, Gradle, network config. |
| 1 | [T-011](../tasks/T-011.md) | claude | – | Beat tracker and snapping (pure). |
| 2 | [T-012](../tasks/T-012.md) | codex | T-010 | HTTP seam, LRCLIB client, provider adapter. |
| 2b | [T-013](../tasks/T-013.md) | codex | T-012 | Alignment client and the contract doc. |
| 2 | [T-014](../tasks/T-014.md) | human | T-007 | Alignment server (outside this repo). |
| 2 | [T-015](../tasks/T-015.md) | claude | T-010, T-011 | On-device decode, `BeatAnalysisManager`, snapping in `VideoTimeline`. |
| 2 | [T-017](../tasks/T-017.md) | claude | T-010 | Shared editor playback: controller, bar, CompositionLocal, `VideoPlayerScreen`. |
| 3 | [T-016](../tasks/T-016.md) | claude | T-008, T-009, T-010, T-012, T-013 | `SyncRepository`, `SyncManager`. |
| 4 | [T-018](../tasks/T-018.md) | claude | T-009, T-012, T-015, T-016, T-017 | Import flow, `AppContainer` wiring, read-only sync and beat state in the VM. |
| 5 | [T-019](../tasks/T-019.md) | claude | T-018 | Video tab: sync, lead, beat controls, row highlight. |
| 5 | [T-020](../tasks/T-020.md) | claude | T-018 | Song and Export tab playback highlight, sync status, timing sheet. |
| 6 | [T-021](../tasks/T-021.md) | claude | T-019 | Optional beat pulse in `VideoFrameComposer`. |
| 3+ | [T-023](../tasks/T-023.md) | claude | T-009 | Edited-card matching: monotonic assignment, "contains" (review of #15). |
| 6 | [T-022](../tasks/T-022.md) | human + claude | T-019, T-020, T-014 | QA on emulator-5554, README, VERIFICATION, HANDOFF, release. |

What can run together:
- Phase 1: T-008, T-009 and T-011 run in parallel, plus T-010 once T-007 is done.
- Phase 2: T-012, T-015 and T-017 run in parallel (all need T-010).
- Phase 2b: T-013 (needs T-012's `HttpTransport`). T-014 runs outside the repo.
- Then T-016, then T-018. T-023 can run any time after T-009 is merged (it owns only `CardTimingMapper`,
  `TextMatch` and their tests).
- Then T-019 and T-020 in parallel (disjoint files).
- Then T-021 and T-022.

## 14. Edge cases

| Case | Handling |
|---|---|
| Importing over existing lyrics or edited cards | Confirm the lyrics replacement, then the existing regenerate confirmation. Each is undoable, and the field re-syncs on undo. |
| Instrumental | The picker row is disabled; sync stops with `INSTRUMENTAL`. Beat snapping still works. |
| Duration mismatch | `/api/get` sends the duration; ⚠ in the picker. A cached LRC past the audio end or with a `[length:]` more than 2 s off → warning. Coverage under 70 % → tier 2. |
| Song excerpt | Timings and beats are song-relative, so the excerpt can change without re-syncing. Alignment uploads the whole file. |
| Blank-line stanzas without `[Section]` tags | `LyricsParser` splits on blank lines; "By stanza" maps each block. Tested with no labels at all. |
| `[Verse]`/`[Chorus]` headers | Excluded from alignment on both sides. A card that shows a label takes its first real line's time. |
| Repeated chorus | Monotonic alignment; multi-stamp lines expand. |
| Lyrics edited after sync | The cache is stale. Re-map with the fuzzy alignment if coverage stays ≥ 70 % (with a warning), else re-fetch. |
| Audio replaced or removed | Timings, `timingSource`, `unsnappedCardIds` and the grid are cleared. An ALIGNMENT cache tied to the old file is ignored. |
| Offline | Search and LRCLIB → `OFFLINE` + Retry. A cached LRC and beat analysis still work. |
| Alignment latency | Async job, app-scoped manager, elapsed time + Cancel, 10 min timeout. Process death loses the job and the user re-taps. |
| Beat tracking on rubato, spoken-word or ambient audio | Low confidence → warning. Snapping never moves a card more than the window, and never breaks order. |
| Snap collisions (two cards on one beat) | The later card keeps its unsnapped time. |
| Unsupported codec for `MediaCodec` | Beat analysis → `Failed("This audio format can't be analysed")`. Playback and sync are unaffected. |
| Player across tabs | One controller. Pauses on stop or navigation and is released with the editor. A missing audio file → a silent clock plus the existing "Song file missing" notice. |
| Highlighting while editing lyrics | No highlight while the lyrics field has focus. Card spans are recomputed from the current lyrics. |
| Unicode | Normalization is only for matching. Tested with Cyrillic, curly apostrophes, emoji/ZWJ and flags. |
| Huge responses | LRC capped at 256 KB, search JSON at 2 MB; lines over 500 characters are skipped in matching. |

## 15. Test targets

| Test | Task | Covers |
|---|---|---|
| `sync/LrcDocumentTest` | T-008 | Stamp formats, offset sign and clamp, metadata, word tags, multi-stamp, gaps, header lines, BOM/CRLF, minutes ≥ 100, Unicode preserved, `toPlainLyrics`. |
| `sync/LyricsSignatureTest` | T-008 | Unchanged by labels, blank lines and whitespace; changed by a word. |
| `sync/CardTimingMapperTest` | T-009 | Lines 1/2/4, stanza with and without labels, manual with labels, repeated chorus, plain vs synced drift, coverage, edited-card fallback, `syncLeadMs`, ALIGNMENT index mapping, `cardLineSpans`, Cyrillic. |
| `lyrics/CardGeneratorTest` (+) | T-009 | `generateWithSourceLines` equals `generate` for every mode and flag. |
| `beat/BeatTrackerTest`, `OnsetEnvelopeTest`, `FftTest`, `BeatSnapTest` | T-011 | Synthetic click tracks at 90/120/150 BPM (±1 BPM, beats ±25 ms), downbeat phase on accented clicks, silence → empty grid, FFT against a known sine, snap preference/window/order/locks/collisions. |
| `sync/LrclibClientTest` | T-012 | Query building, UTF-8, User-Agent, parsing with nulls and fractional duration, 404, 429, malformed JSON, Offline. |
| `sync/AlignmentClientTest` | T-013 | Multipart bytes, the 202→poll→done flow, backoff, failure codes, timeout, cancel → DELETE. |
| `video/VideoTimelineBeatSnapTest` | T-015 | `build` with snap Off/Beat/Bar, grid for another audio file ignored, unsnapped ids kept, `effectiveCardTimes` matches `build`. |
| `PcmDecoderTest` (instrumented) | T-015 | A generated 120 BPM click WAV decodes and analyses to 120 ± 1 BPM. |
| `sync/SyncRepositoryTest`, `SyncManagerTest` | T-016 | The whole fallback flow and state sequence, cancellation, applying as one undoable edit, dropping when the lyrics changed. |
| `video/PlaybackCuesTest` | T-017 | Intro → -1, segment boundaries, past end, snapped timeline. |
| `model/ProjectCompatTest` | T-010 | A 1.1.0 JSON loads with defaults; the new fields round-trip. |
| `LyricsImportUiTest` (instrumented) | T-018 | Search → pick → field shows the import → cards timed; undo restores the field. |
| `VideoSyncUiTest` (instrumented) | T-019 | Sync with a fake provider times the cards; the snap toggle changes the shown times; a nudge holds. |
| `sync/LyricsHighlightTest`, `export/TimingSheetTest` | T-020 | Character ranges with labels, blank lines, CRLF and emoji; CSV and LRC contents, escaping, excerpt-relative times. |
| `VideoFrameComposerTest` (+) | T-021 | Pulse scales the background on a beat frame and leaves the text pixels unchanged. |

## 16. Risks and out of scope

- **Licensing (D1)** was accepted knowingly. LRCLIB stays behind `LyricsProvider`, so it can be removed or swapped
  without touching the sync code.
- **Alignment drift** of 0.2–1 s on rap or dense mixes. The nudges stay the fix, and word granularity can come
  later.
- **Beat tracking quality:** a simple onset + dynamic-programming tracker does well on drums-forward pop and rap and
  badly on rubato. That's why the confidence warning, the bounded window and "Off" as the default exist. If it
  disappoints, the alignment server could return `beats` from madmom or librosa (a v1.1 contract change).
- **Out of scope for 1.2.0:** word-level karaoke rendering, publishing to LRCLIB, background or notification
  alignment, persisting job ids across process death, time signatures other than 4/4.
