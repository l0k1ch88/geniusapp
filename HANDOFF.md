# Handoff: Verse Cards (lyric cards → lyric video)

_Last updated: 2026-12-01, handed over to Codex. Update the status table whenever a step lands._

## Goal

The user posts lyric videos on TikTok (https://www.tiktok.com/@l0k1.music). Today they use the Genius app's "Lyrics Card" generator, which makes **one square card at a time**. They then assemble the cards into a video in a separate editor. This app makes that faster:

1. Paste lyrics → split them into many cards at once (**done, v1.0.0**).
2. Style the cards like the Genius look, but original (**in progress: Band template**).
3. Combine the cards with the song into a music video, with timing synced to the audio (**in progress**).

## Where things are

| What | Where |
|---|---|
| Repo (private) | https://github.com/l0k1ch88/geniusapp, branch `main`, commit `b05317d` = v1.0.0 |
| Release v1.0.0 (debug APK) | https://github.com/l0k1ch88/geniusapp/releases/tag/v1.0.0 |
| Local checkout | `D:\GeniusApp` |
| Android SDK / Gradle / emulator | `D:\Android\Sdk`, `D:\Android\gradle-9.9.3`, AVDs in `D:\Android\avd` (C: is almost full, keep everything on D:) |
| Docs | `README.md`, `docs/VERIFICATION.md` (acceptance checklist), `docs/qa/` (dogfood report and screenshots) |

## Build and test commands (PowerShell)

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17'; $env:GRADLE_USER_HOME='D:\Android\gradle-home'; $env:ANDROID_HOME='D:\Android\Sdk'
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
# Emulator tests. A real phone (28311FDH200F5M) is often plugged in: ALWAYS pin the emulator.
$env:ANDROID_SERIAL='emulator-5554'; .\gradlew.bat connectedDebugAndroidTest
```

- Boot the emulator: `$env:ANDROID_AVD_HOME='D:\Android\avd'; D:\Android\Sdk\emulator\emulator.exe -avd verse_api37 -no-snapshot-save -no-boot-anim`
- SDK packages: `D:\Android\Sdk\cmdline-tools\latest\bin\android.exe --no-metrics --sdk=D:\Android\Sdk sdk install platforms/android-37.2`. Package names use `/`; the old `sdkmanager` wrapper breaks on `;`.
- Push: `git -c credential.helper= -c "credential.helper=!gh auth git-credential" push`. The default credential manager hangs waiting for a GUI.
- UI driving and QA: `agent-device ... --serial emulator-5554` (dogfood skill).
- Note: `connectedDebugAndroidTest` uninstalls the app afterwards, which wipes its data.

## Architecture (v1.0.0)

Kotlin, Compose (Material 3), single activity, manual DI in `AppContainer.kt`. minSdk 29, compileSdk 37.2, targetSdk 37.

- `model/Project.kt`: serializable `Project`, `Card`, `CardStyle`, `Background`, `SplitSettings`, `GuideSettings`, `AspectRatio`.
- `lyrics/`: `LyricsParser`, `CardGenerator`, `CardOperations` (pure, unit tested); `LyricsProvider` interface (no implementation, by design; see README).
- `render/`: `CardLayoutCalculator` (pure geometry and overflow against a `TextMeasurer`), `AndroidTextEngine` (StaticLayout), `CardRenderer`, `BackgroundPainter`, `CardAnalyzer`. The preview and the PNG export use the same renderer.
- `data/`: `FileProjectRepository` (atomic JSON), `ProjectSession` (shared working copy, debounced autosave, field-level safe undo via `UndoMerge`), `BackgroundImageStore`.
- `export/`: `ExportNaming`, `ExportManager` (folder via SAF / ZIP / share sheet).
- `ui/`: projects list; editor tabs Song / Cards / Design / Export; card editor; sequence preview; manual breaks screen.

## What the Genius generator does (from the user's screen recording)

- Background carousel: artist photo, cover art, or "Add a photo" from the gallery.
- The user selects **any span** of lyrics (even part of a line) with text-selection handles, and the card updates live.
- The card is square, 1080×1080. Lyrics are **regular weight**, dark text on **white per-line highlight bars** with small gaps, left-aligned, **anchored at the bottom just above a black band**, and grow upward. The band has a thin white rule on top, `ARTIST (TRANSLIT), "TITLE (ENGLISH)"` in capitals on the left, and the GENIUS wordmark on the right.
- Then "Save or Share" saves one PNG. The user ends up with dozens of single cards in Photos.
- **Do not copy the Genius wordmark or logo.** The band's right side shows an optional user-supplied tag (e.g. their handle) instead.

## What the user's TikTok videos look like (@l0k1.music, checked 2026-12-01)

The goal is to automate this exact format, which the user currently makes in Genius and then CapCut:
- **Vertical 9:16 video**, a **square 1:1 Genius-style card centred** on a black frame (letterboxed top and bottom).
- **One lyric line per card.** A long line wraps to 2 rows, anchored just above the band.
- The **same background photo** for the whole clip (usually their cat). Only the lyric text changes, with **hard cuts** about every 3–4 s.
- A small **"loki" watermark** in the middle of the image, from the user's handle.
- The band shows `ARTIST (TRANSLIT), "TITLE (ENGLISH)"` in capitals. Their posts show the Genius wordmark; **we show the user's own tag instead**.
- The clip is a **~20–30 s excerpt** of the song with the original audio ("original sound"), hashtags like #rap #cat.

Spec consequences:
- Video layout setting: **"Square card in vertical video"** (the default for Band) vs "Full-frame card". The output is always 1080×1920 for TikTok.
- `watermark` text (optional, small, white about 70 % opacity, centred on the image area above the band).
- Default transition **Cut** (crossfade optional). Audio **excerpt start/end** is required in the UI.
- The Band preset also sets **1 line per card**.

## The three features approved (in progress)

### 1. Band template
- Add `template: CardTemplate { CLASSIC, BAND }` to `CardStyle`, and `bandTag: String` (optional right-hand text) to `Project`.
- BAND: a black band across the canvas bottom (about 150 px at a 1080 short side) with a 2 px white rule on top. The metadata is `ARTIST, "TITLE"` in locale-aware uppercase, 2 lines max, ellipsized, white, about 30 px. The tag sits right-aligned.
- The lyrics area's bottom is the band top minus a gap. The song label is not drawn in BAND mode.
- `CardLayoutCalculator` reserves the band; `CardRenderer` draws it. Split the renderer into `drawBackground` and `drawForeground`; the video's slow zoom needs that.
- Add a "Band (square)" preset button in Design. It sets template BAND, REGULAR weight, HIGHLIGHT, black text on white, bottom placement, left aligned, font about 52, line spacing about 1.35, and suggests 1:1.

### 2. Card from selection (Song tab)
- The lyrics field uses a `TextFieldValue` with a selection. Add a button "Make card from selection", enabled when the selection is non-empty.
- Split the selected text into lines, clean each line's ends, and drop empty lines.
- Insert position: count the lyric lines before the selection start, then walk the cards accumulating line counts and insert where the running count reaches that index.
- Mark the cards as edited, and show a snackbar with undo.

### 3. Video export
- **Model:** `VideoSettings` in `Project`:
  - the audio file copied into `files/audio`, plus its display name and duration;
  - `startMs` / `endMs` (the song range used);
  - `cardTimings: Map<cardId, songMs>`;
  - `transition` (NONE / CROSSFADE) and `transitionMs`, `kenBurns: Boolean`, `fps = 30`.
- **Timeline (pure, unit tested):**
  - Cards keep song order. A card without a timing is interpolated evenly between its timed neighbours; after the last timed card, 3 s each.
  - Each card holds until the next card starts. Before the first card's time, show the background with no lyrics.
  - Flag out-of-order times.
  - Helpers: "space evenly", and LRC import (`[mm:ss.xx] text` lines matched to cards in order by normalized first line).
- **Tap-sync screen:** ExoPlayer plays the audio; one tap per card records the position. Controls: undo tap, back 5 s, play/pause, restart.
- **Preview player:** audio plus the card shown at the current position.
- **Timeline list:** time per card with ±0.1 s nudges; start/end range.
- **Encoder:**
  - `MediaCodec` H.264 in ByteBuffer/Image mode, with ARGB→YUV420 conversion done by us, so presentation timestamps are exact.
  - Frames are composed from cached layers: background plus a foreground per card (LRU of about 3). Crossfade uses alpha; slow zoom scales the background about 1.0→1.08 per segment.
  - The YUV of unchanged frames is reused.
  - Use the project canvas size. Check `isSizeSupported` and fall back to 720p.
- **Audio:** Media3 Transformer 1.11.1 combines the silent MP4 with the audio clipped to start/end, transcoding to AAC.
  - Dependencies: `androidx.media3:media3-transformer`, `media3-exoplayer`, `media3-common`, `media3-effect`.
  - With no audio, export a silent video.
- **Save:** MediaStore `Movies/VerseCards` (no permission needed on API 29+) or share via FileProvider (`cache/video`).
- **UI:** a new **Video** tab between Design and Export.
- **Tests:**
  - Unit: timeline, LRC, spacing, selection insert, band layout.
  - Instrumented: render a 3-card silent MP4 and check its size and duration with `MediaExtractor`; render with a generated WAV and check the output has an audio track.

## Status (branch `feature/lyric-video`)

> **The branch does not compile yet.** `VideoExportManager.kt` and `AppContainer.kt` reference four engine classes that don't exist: `H264VideoEncoder`, `VideoEncodingException`, `AudioMuxer`, `VideoSaver`, plus `data/AudioStore`. Their exact APIs are in `CODEX_PROMPT.md`, task 1. `main` (v1.0.0) is untouched and builds.

| Step | Status |
|---|---|
| v1.0.0 cards app, tests, release | ✅ done (`main`) |
| Investigate the Genius generator (screen recording) | ✅ done |
| Study the user's TikTok format | ✅ done |
| Model: band, watermark, `VideoSettings`, `Project.video` | ✅ written, not compiled |
| Band template: layout and renderer (band, tag, watermark, bg/fg split) | ✅ written, not compiled or tested |
| Card from selection: ViewModel and `SelectionPlacement` | ✅ written; **UI button not added** |
| Video: `VideoTimeline`, `LrcParser`, `VideoFrameSource`, `VideoFrameComposer`, `VideoExportManager`, ViewModel actions, DI, FileProvider path | ✅ written, not compiled |
| Video engine: `H264VideoEncoder`, `AudioMuxer`, `VideoSaver`, `AudioStore` | ⬜ **not started** (the implementer was stopped before writing any file) |
| UI: Design (band preset, tag, watermark, template switch), Song (selection button), Video tab, Tap-sync screen, Preview screen, nav routes | ⬜ not started |
| Clearing timings on regenerate; cleanup of unused audio | ⬜ not started |
| Unit tests for timeline, LRC, selection, band; instrumented engine tests | ⬜ not started |
| Emulator verification, docs, version 1.1.0, release | ⬜ not started |

**Next agent:** follow `CODEX_PROMPT.md`.

## Gotchas learned

- Python heredocs on this machine mangle `\u` and `\b` escapes in written files. Use `chr(92)`, or check for raw control characters afterwards.
- Navigation must run on the main thread. Compose test dispatchers can resume coroutines off it.
- In the Compose UI test, the `ExtendedFloatingActionButton` text isn't in the merged tree. The FAB has an explicit `contentDescription`.
- AGP 9 has built-in Kotlin (don't apply `kotlin-android` in the module). Compose BOM 2026.11.01 needs compileSdk 37.1+.
