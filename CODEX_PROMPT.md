# Prompt for Codex: continue Verse Cards (lyric-video feature)

Paste everything below the line into Codex. Run it with the working directory set to `D:\GeniusApp`, on branch `feature/lyric-video`.

---

You are continuing an Android app called **Verse Cards** in `D:\GeniusApp` (Kotlin, Jetpack Compose, Material 3; minSdk 29, compileSdk 37.2; AGP 9.5.3 with built-in Kotlin 2.4.21; Gradle 9.9.3). It turns song lyrics into lyric-card images (v1.0.0 is released). You are adding **lyric-video export** plus two smaller features.

**Read `HANDOFF.md` first.** It has the product goal, the user's TikTok format, the architecture, the build/test commands, the environment gotchas, and the exact status of every piece. Work on the branch `feature/lyric-video`. The previous agent stopped mid-feature, and **the branch does not compile yet**. Your first job is to make it compile.

## The user's goal, in one paragraph

The user (TikTok @l0k1.music) makes vertical lyric videos. A **square lyric card** (lyrics in regular-weight dark text on white per-line highlight bars, anchored above a **black bottom band** with `ARTIST, "TITLE"` in capitals) sits **centred in a 9:16 black frame**. The background photo stays fixed, **one lyric line per card**, hard cuts every ~3–4 s, over a **20–30 s excerpt** of the song, with a small watermark (e.g. "loki") in the image centre. Today they build each card by hand in the Genius app and assemble them in CapCut. The app must do the whole thing. **Never draw the Genius logo or wordmark**: the band's right side shows an optional user tag (`Project.bandTag`).

## Already done on this branch (verify, don't redo)

- `model/Project.kt`: `CardTemplate {CLASSIC, BAND}`, `CardStyle.template/bandColor/bandTextColor`, `CardStyle.BAND_PRESET`, `Project.bandTag`, `Project.watermark`, `Project.bandText`, `VideoSettings` (audio file, excerpt `startMs`/`endMs`, `cardTimings: Map<cardId, songMs>`, `layout: VideoLayout {FULL_FRAME, SQUARE_IN_VERTICAL}`, `transition: VideoTransition {CUT, CROSSFADE}`, `slowZoom`, `fps`, `defaultCardMs`), `Project.video`.
- `render/CardLayout.kt`: reserves the band (`bandBox`, `bandFontPx`) in BAND mode; the label is off in BAND mode.
- `render/CardRenderer.kt`: `draw` = `drawBackground(…, extraZoom)` + `drawForeground` (watermark, lyrics, label, band).
- `video/VideoTimeline.kt` (pure): `resolveCardTimes`, `build` → `Timeline(segments, durationMs, songStartMs, outOfOrder)`, `spaceEvenly`, `formatTime`.
- `video/LrcParser.kt` (pure): `parse`, `normalize`, `matchToCards`.
- `lyrics/SelectionPlacement.kt` (pure): `insertIndex(lyrics, selectionStart, cards)`.
- `video/VideoFrameSource.kt` (interface), `video/VideoFrameComposer.kt` (frames from cards: cached layers, square-in-vertical letterbox, crossfade, slow zoom).
- `video/VideoExportManager.kt`: render → encode → mux audio → save to gallery; `VideoStatus` flow; cancellation.
- `AppContainer.kt`: wires `audio: AudioStore` and `videoExportManager`; `res/xml/file_paths.xml` exposes `cache/video/`.
- `ui/ProjectViewModel.kt`:
  - `applyBandPreset`, `setBandTag`, `setWatermark`;
  - `addCardFromSelection(selected, selectionStart)`;
  - video actions: `updateVideo`, `importAudio`, `removeAudio`, `audioFile`, `setCardTime`, `clearCardTime`, `nudgeCardTime`, `clearAllTimings`, `spaceEvenly`, `importLrc`, `renderVideo`, `cancelVideo`, `dismissVideoStatus`, `markVideoShareShown`, `videoStatus`.

## Your tasks, in order

1. **Write the missing engine files** with exactly these APIs. Other code already calls them.
   ```kotlin
   // video/H264VideoEncoder.kt
   class H264VideoEncoder { suspend fun encode(source: VideoFrameSource, fps: Int, output: java.io.File, onProgress: (Float) -> Unit) }
   class VideoEncodingException(message: String, cause: Throwable? = null) : Exception(message, cause)
   // video/AudioMuxer.kt
   object AudioMuxer { suspend fun mux(context: Context, videoFile: File, audioFile: File, audioStartMs: Long, durationMs: Long, output: File, onProgress: (Float) -> Unit) }
   // video/VideoSaver.kt
   object VideoSaver { suspend fun saveToGallery(context: Context, file: File, displayName: String): android.net.Uri }
   // data/AudioStore.kt
   class AudioStore(directory: File, resolver: ContentResolver) {
       data class ImportedAudio(val fileName: String, val displayName: String, val durationMs: Long)
       suspend fun import(uri: Uri): Result<ImportedAudio>; fun fileFor(fileName: String): File; fun exists(fileName: String): Boolean; fun delete(fileName: String)
   }
   class AudioAccessException(message: String, cause: Throwable?) : Exception(message, cause)
   ```
   - **Encoder:**
     - MediaCodec `video/avc` in **ByteBuffer/Image input mode** (`COLOR_FormatYUV420Flexible`), not surface input, so frame i has PTS = `i*1_000_000/fps` exactly.
     - Frame count = `ceil(durationMs*fps/1000)`.
     - One reusable ARGB bitmap and canvas. Call `source.drawFrame` and convert to YUV only when `source.frameKey(t)` changes; otherwise resubmit the previous I420 arrays.
     - Write planes honouring rowStride/pixelStride, using BT.601 limited range.
     - About 8 Mbps, I-frame interval 1 s. Check `isSizeSupported`.
     - MediaMuxer MP4. Handle format-changed, codec-config and EOS. Release in `finally`.
     - Honour cancellation and delete partial output. No per-frame allocation.
   - **AudioMuxer:**
     - Media3 Transformer 1.11.1 (already a dependency). A Composition of two sequences: the video item with `setRemoveAudio(true)`, and the audio item with a `ClippingConfiguration` for `[audioStartMs, audioStartMs+durationMs)` and `setRemoveVideo(true)`. Output AAC; pass the video through if possible.
     - Start the Transformer on the main looper inside `suspendCancellableCoroutine`; cancel it on coroutine cancel. Report progress via `getProgress`.
     - **Check the real 1.11 API in the jars** under `D:\Android\gradle-home` (javap). Don't guess.
   - **VideoSaver:** MediaStore.Video under `Movies/VerseCards` with `IS_PENDING` (no permission on API 29+).
   - **AudioStore:** copy into `files/audio`, read the duration with MediaMetadataRetriever, and return readable failures.
2. **Make it compile** (`.\gradlew.bat :app:compileDebugKotlin`) and keep all **131 existing unit tests** passing (`testDebugUnitTest`). Some layout tests assume CLASSIC defaults; BAND must not change CLASSIC behaviour.
3. **UI** (match the existing Compose style in `ui/editor/*.kt`, `ui/components/*.kt`):
   - **Design tab** (`ui/editor/DesignTab.kt`): an "Apply band look" button (`vm.applyBandPreset()`), and text fields for the band tag and watermark. `ui/components/StyleControls.kt` gets a "Card layout: Classic / Band" segmented row (`style.template`); show band colours when BAND.
   - **Song tab** (`ui/editor/SongTab.kt`): the lyrics field already uses a local `TextFieldValue`. Add a "Make card from selection" button, enabled when `selection` isn't collapsed, calling `vm.addCardFromSelection(text.substring(sel), sel.min)`.
   - **New "Video" tab** between Design and Export (`ui/editor/ProjectEditorScreen.kt`, the `EditorTab` enum; a new `ui/editor/VideoTab.kt`):
     - Song: pick audio with `ActivityResultContracts.OpenDocument(arrayOf("audio/*"))` → `vm.importAudio`; show the name and duration, and a remove button.
     - Excerpt: a `RangeSlider` over the audio duration for `startMs`/`endMs`, with the times shown via `VideoTimeline.formatTime`.
     - Timing: "Tap to sync…" (new screen), "Space evenly", "Import .lrc…" (OpenDocument `*/*`), and "Clear timings". A list of cards with their resolved time (`VideoTimeline.resolveCardTimes`), −/+0.1 s nudges, and a warning for `outOfOrder`.
     - Options: layout (Square in vertical / Full frame), transition (Cut / Crossfade), slow zoom switch.
     - Preview: a "Play preview" screen.
     - Render: a "Create video" button with an overflow pre-check like `ExportTab.request()`. Progress from `vm.videoStatus` with Cancel. On Done, show "Saved to gallery (Movies/VerseCards)", open the share sheet once (`video/mp4`, `markVideoShareShown`), and offer "Share again". Show failures with a Retry.
   - **Tap-sync screen** (`ui/video/TapSyncScreen.kt`, a new route in `ui/AppNavigation.kt` wrapped in `dropUnlessResumed`):
     - Media3 ExoPlayer plays `vm.audioFile()` from `video.startMs`.
     - It shows the next card large (reuse `ui/components/CardCanvas`) and a big "Tap when this line starts" button → `vm.setCardTime(card.id, player.currentPosition)`, then advance.
     - Also: undo last tap, back 5 s, play/pause, restart. Release the player on dispose.
   - **Preview screen** (`ui/video/VideoPreviewScreen.kt`): ExoPlayer plus the card for the current position (poll with `withFrameNanos`, using `VideoTimeline.build(...).segmentAt(pos - songStartMs)`). Show the square card letterboxed in 9:16 when the layout is SQUARE_IN_VERTICAL.
   - Regenerating cards changes card ids, which orphans timings. Mention "timings will be cleared" in the regenerate dialogs (`SongTab`, `CardsTab`) when `video.cardTimings` is non-empty, and clear them in `ProjectViewModel.generateCards()`.
   - At startup, delete unreferenced audio files, like the background images in `AppContainer.init`.
4. **Tests:**
   - Unit (JUnit4, under `app/src/test/java/app/versecards/`): `VideoTimeline` (interpolation, lead-in intro segment, clamping out-of-order, excerpt end, no audio), `LrcParser` (stamp formats, multiple stamps, metadata lines, matching), `SelectionPlacement`, and the band layout (band reserved, label off, CLASSIC unchanged).
   - Instrumented (`app/src/androidTest/java/app/versecards/video/VideoEngineTest.kt`):
     - encode a 3 s three-colour source at 1080×1920 → MediaExtractor shows avc, 1080×1920, ~3000 ms, and the frame colours are right;
     - mux a generated 5 s WAV (excerpt 1000–3000 ms) → 2 tracks, ~2000 ms;
     - cancellation deletes the output;
     - `AudioStore.import` reads the duration;
     - an end-to-end `VideoExportManager.render` of a 3-card BAND project with audio → `Done`, with a gallery Uri.
5. **Verify on the emulator:** run the full workflow (lyrics → band look → generate 1 line/card → add audio → tap-sync → preview → create video). Pull the MP4 (`adb pull`) and check it with `ffprobe`: 1080×1920, H.264 + AAC, the expected duration. Look at a few frames (`ffmpeg -ss … -frames:v 1`) to confirm they match the cards and the square-in-vertical layout.
6. **Docs and release:**
   - Update `README.md` (video feature, audio licensing note: the user supplies the audio and is responsible for the platform's music rules), `docs/VERIFICATION.md` and `HANDOFF.md` status.
   - Bump `versionCode` to 2 and `versionName` to 1.1.0.
   - Commit on `feature/lyric-video`. Only merge to `main` and release when the user asks. For a release, build `assembleDebug` and `gh release create v1.1.0 <apk> --target main`.

## Rules

- **Always** set `ANDROID_SERIAL=emulator-5554`. A real phone (`28311FDH200F5M`) is often connected; never install or run anything on it.
- Keep everything on `D:`. `C:` is almost full.
- Don't weaken the v1 guarantees. Lyrics are never altered, reordered or dropped; text is never auto-shrunk or cropped (overflow needs confirmation); the preview must match the output; no storage permissions; nothing is uploaded.
- Report honestly what you verified on the emulator and what you didn't.
