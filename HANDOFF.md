# Handoff: Verse Cards (lyric cards → lyric video)

Updated 2026-12-02. Version 1.1.0 is finished and verified on branch `claude/lyric-video-1.1.0`
(worktree `D:\GeniusApp\.claude\worktrees\codex-handoff-prompt-10700a`). Next work is on the agent task board.

## Status

| Area | Status |
|---|---|
| Feature | Band preset, card from a lyric selection with undo, audio import, LRC import, excerpt handles, tap sync, preview, H.264/AAC export, gallery save and share. App version 1.1.0 (code 2). |
| Fixes on 2026-12-02 | Each video render gets its own share-cache directory (`VideoShareCache`, 24 h retention), so earlier share links keep working when file names match. Only a failed or cancelled render is cleaned up. The song excerpt is cut at the exact sample (`DurationLimitAudioProcessor`); Media3 clipping used to overrun by about 100 ms. Codex reviewed the cache fix and its three P2 findings were fixed. |
| Verification | 151 JVM tests, 10 instrumented tests, lint 0 errors / 10 warnings, UI QA and exported-MP4 checks on emulator-5554. Details: [docs/VERIFICATION.md](docs/VERIFICATION.md). Evidence: `build/qa-1.1.0/` in the worktree. |
| APK | `dist/VerseCards-1.1.0-debug.apk` in the worktree, SHA-256 `8CDB43C8559A3C128C34DF7011560F28B3E57727EBB9556CAEF9FEE7B99EED89`. |
| Not on main yet | `main` has the agent workflow (board, gate, loops, merge bot) but not 1.1.0. Board task **T-002** is the gate: land 1.1.0 on `main` through a PR, then `board set T-002 merged --by human`. `D:\GeniusApp` still holds an uncommitted duplicate of the 1.1.0 work on `feature/lyric-video`; discard it there once this branch is merged. |

## Task board (2026-12-02)

Specs are in `docs/tasks/`. They reach `main` with the 1.1.0 PR, which is what agents read.

| Task | Agent | Depends on | What |
|---|---|---|---|
| T-001 | codex | - | Pilot: CardAnalyzer unit tests. PR #3 open, waiting for a human. |
| R-T-001 | claude | - | AI review of PR #3. `needs_human`: the review runner could not start Claude ("native binary not installed"). |
| T-002 | human | - | Land 1.1.0 on main (held as `needs_human`, never claimed by agents). |
| T-003 | codex | T-002 | Export managers: fix the race between "finished" and the next export (flaky PNG share test). |
| T-004 | codex | T-002 | JVM tests for `ProjectSession` (autosave debounce, undo, save errors). |
| T-005 | claude | T-002 | Instrumented tests for `VideoFrameComposer` layout and timing. |
| T-006 | codex | T-002, T-003 | Clear the 10 lint warnings. |

T-003, T-004 and T-005 own disjoint files and can run in parallel. Agents and the merge bot share emulator-5554:
every install and instrumented run goes through `scripts/agents/with-emulator.sh`, a lock kept on the emulator itself
(`/data/local/tmp/agent-emulator.lock`; a lock older than 1 h is treated as stale). Use `am instrument`, not
`connectedDebugAndroidTest`, by hand: the latter uninstalls the app and wipes the QA project.

Agent worktrees live in `D:\GeniusApp-wt\` (bot, claude-1, codex-1, codex-2). `setup.sh` places them next to the main
checkout even when it runs from a linked worktree. Re-run it after changing `scripts/agents/` so the board's `bin/`
copies are refreshed.

### Emulator QA fixture

- **Emulator Excerpt QA** project: six one-line Band cards, tapped timings, gradient, band tag, watermark, and the
  32 s synthetic WAV `verse-excerpt.wav` (440 Hz section), excerpt 2.92–27.82 s.
- Reinstalling the app can wipe its data. Backups of the project JSON are in `build/qa-1.1.0/backup/`; restore them
  with `adb push` to `/data/local/tmp`, then `run-as app.versecards cp` into `files/projects` and `files/audio`
  (in Git Bash set `MSYS_NO_PATHCONV=1`, or device paths get rewritten).
- `build/qa-1.1.0/check_export.py` checks a pulled export (`verse-excerpt.mp4` + `project.json`) with ffprobe and
  writes `export-contact.png`.

## Next feature: LRCLIB import, automatic card sync, cross-tab playback, beat cuts (target 1.2.0)

Plan: [docs/plans/lrclib-import-and-auto-sync.md](docs/plans/lrclib-import-and-auto-sync.md). Specs:
`docs/tasks/T-007.md` to `T-023.md` (each has its `board add` command in a comment at the bottom).
- **Decisions D1–D3 accepted on 2026-12-02:** LRCLIB as a lyrics source, the `INTERNET` permission, and uploading
  a song to the alignment server after a confirmation.
- **T-007 is done (#12):** AGENTS.md §1 allows the two hosts. D4: the alignment server runs on Oracle Cloud Ampere A1,
  CPU-only, at `https://versalyrics.duckdns.org` (repo `l0k1ch88/versecards-align`). D5: the User-Agent is
  `VerseCards/1.2.0 (+https://www.tiktok.com/@l0k1.music)`.
- Order:
  1. T-008, T-009, T-011 and T-010 (contract) run in parallel.
  2. Then T-012, T-015 and T-017, then T-013. The alignment server, T-014, lives outside this repo.
  3. Then T-016, then T-018 (import + wiring). T-023 (better matching for edited cards) runs any time after T-009
     is merged, beside these.
  4. Then T-019 (Video tab) and T-020 (Song/Export tabs) in parallel.
  5. Then T-021 (optional beat pulse) and T-022 (QA + docs).
- Design rules:
  - Automatic sync only writes `VideoSettings.cardTimings`.
  - Beat snapping is derived inside `VideoTimeline.build`, so the preview, the play bar and the MP4 agree.
  - One `PlaybackController` in `ProjectEditorScreen` serves the Song, Video and Export tabs.
- Add specs to the board only after they're merged to `main` (agents read specs from main).

## Goal

The user posts lyric videos on TikTok (https://www.tiktok.com/@l0k1.music). Today they use the Genius app's "Lyrics Card" generator, which makes **one square card at a time**. They then assemble the cards into a video in a separate editor. This app makes that faster:

1. Paste lyrics → split them into many cards at once (**done, v1.0.0**).
2. Style the cards with the original Band template.
3. Combine the cards with a song excerpt and sync the card timing to the audio.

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
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:GRADLE_USER_HOME = 'D:\Android\gradle-home'
$env:ANDROID_HOME = 'D:\Android\Sdk'
$env:ANDROID_SERIAL = 'emulator-5554'
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest --offline --console=plain
```

- If emulator-5554 needs booting, use AVD verse_api37 from D:\Android\avd on port 5554.
- SDK packages: `D:\Android\Sdk\cmdline-tools\latest\bin\android.exe --no-metrics --sdk=D:\Android\Sdk sdk install platforms/android-37.2`. Package names use `/`; the old `sdkmanager` wrapper breaks on `;`.
- Use agent-device with --serial emulator-5554 for app installation and UI QA. Request sandbox approval where Gradle, ADB or Git needs it.
- Run the instrumentation runner through serial-pinned ADB to preserve the existing QA project. connectedDebugAndroidTest can uninstall the app afterward.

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

## Approved feature scope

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

## Gotchas learned

- Python heredocs on this machine mangle `\u` and `\b` escapes in written files. Use `chr(92)`, or check for raw control characters afterwards.
- Navigation must run on the main thread. Compose test dispatchers can resume coroutines off it.
- In the Compose UI test, the `ExtendedFloatingActionButton` text isn't in the merged tree. The FAB has an explicit `contentDescription`.
- AGP 9 has built-in Kotlin (don't apply `kotlin-android` in the module). Compose BOM 2026.11.01 needs compileSdk 37.1+.
