# Verse Cards

Verse Cards is an Android app that turns lyrics and a background into numbered PNG cards or a lyric video with a timed song excerpt.

The cards are styled in the spirit of the familiar "lyric card": bold type on per-line highlight bars and a small song and artist label. The design, name and icon are original. **This app is not affiliated with, endorsed by or connected to Genius Media Group** and uses none of its logos or assets.

Projects, editing, beat analysis and rendering run on your device. Verse Cards uses the network when you request lyrics or automatic timing. There is no account or analytics, and the app requests no storage or media permissions.

## Make a lyric video

1. Enter the song and lyrics on **Song**. In **Design**, choose **Apply band look**, then generate cards on **Song** for one lyric line per card. Select any text in the lyrics field and choose **Make card from selection** to add a custom passage.
2. Choose a background photo, band tag, and watermark in **Design**. In **Video**, choose the song file and drag the excerpt handles to select the part to export. You supply the recording and are responsible for the destination platform’s music rules.
3. Choose **Sync automatically** to look up synced lyrics. If the app offers to align the lyrics to your recording, review the upload prompt before continuing. You can also choose **Tap to sync**, space cards evenly, import matching LRC timestamps, or adjust a cut by 0.1 seconds. Use **Show cards early** to give the reader a head start. **Cut on the beat** moves eligible cuts to a nearby beat or bar.
4. Play the preview, then choose **Create video**. The square-in-vertical layout centres the card in a black portrait frame. If the excerpt leaves out cards, the app asks for confirmation before exporting. The MP4 goes to `Movies/VerseCards`, and the app opens the share sheet. Leaving audio empty creates a silent video.

## Features

- **Projects** are saved automatically to app-private storage. Each one keeps its title, artist, lyrics, cards (including manual edits and order), split settings, style, aspect ratio and background, and survives restarts and screen rotation.
- **Lyrics.** Paste, type or import them from LRCLIB. The app preserves Ukrainian, English, other Unicode scripts and emoji, including ZWJ sequences and flags.
- **Shared play bar.** Playback continues when you switch between Song, Video and Export. The app highlights the current lyrics on Song, the current card on Video, and its numbered image on Export.
- **Splitting.** Choose 1 to 4 lines per card (2 is the default), one card per stanza, or Manual mode where you tap between lines to choose every break. Section labels like `[Chorus]` start a new section and are hidden unless you choose to show them.
- **Card editing.** You can edit text, split at the cursor, merge with the next or previous card, move the first or last line to the neighbouring card, and add, delete (with undo), duplicate or reorder cards. A full-screen preview plays the sequence in order and can auto-advance.
- **Regenerating.** Changing the lyrics or split settings never overwrites your cards. A banner offers "Regenerate cards", explains that manual edits will be replaced, asks for confirmation and can be undone afterwards.
- **Design.**
  - Canvas sizes: 9:16 (1080×1920, the default), 1:1 (1080×1080) and 16:9 (1920×1080).
  - Backgrounds: an image (drag to pan, pinch or slider to zoom), a solid colour or a gradient, with adjustable darkening and blur.
  - Text: font family, weight, size, line spacing, colour, alignment and placement.
  - Readability: shadow, per-line highlight or a translucent panel.
  - Text area: adjustable margins.
  - An optional song and artist label.
- **Global and per-card style.** Each card follows the project style until you give it a custom style. "Reset to project style" returns it, and "Use for all cards" promotes a card's style to the project style.
- **Safe-area guides.** Approximate overlays (TikTok-like, Reels-like or custom) that show where an app's buttons and captions may cover the video. They are guides only, not platform specifications, and never appear in exports.
- **Overflow detection.** Every card is measured with the same text layout used to draw it. Cards whose text doesn't fit are marked in the list, the editor and the Export tab, with quick fixes: smaller font, move a line, split the card, or adjust margins. Text is **never** shrunk or cropped automatically. Exporting with overflowing cards requires an explicit "Export anyway".
- **Export** PNGs named `001.png`, `002.png`, … in playback order. Padding grows past 999 cards (`0001.png`), so names always sort correctly. You can:
  - save to a folder you pick with the system file picker (a new sub-folder is created inside it),
  - save one ZIP file,
  - share the images or the ZIP through the Android share sheet.

  Export shows progress, can be cancelled, and reports exactly where and why it stopped, with a Retry button.
  When you have card timings, folder and ZIP exports also include `timings.csv` and `timings.lrc` for placing those images in a video editor.

## Requirements

- **Android 10 (API 29) or newer** on the device (`minSdk 29`, `targetSdk 37`).
- To build: **JDK 17**, the **Android SDK** with platform `android-37.2` (Compose 1.13 requires compileSdk 37.1+) and build-tools. Gradle 9.9.3 is fetched by the wrapper.

Published debug APKs are available on [GitHub Releases](https://github.com/l0k1ch88/geniusapp/releases).

## Build

```powershell
# Windows (PowerShell). Point to your JDK 17 and Android SDK.
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:ANDROID_HOME = 'D:\Android\Sdk'
.\gradlew.bat assembleDebug
```

```bash
# macOS / Linux
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk
./gradlew assembleDebug
```

Alternatively, create `local.properties` with `sdk.dir=/path/to/Android/Sdk`. Android Studio does this for you when you open the project.

To enable server alignment in a build, pass `-Pversecards.alignUrl=https://YOUR_ALIGNMENT_HOST` to Gradle with your alignment server’s base URL.

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To install it on the verification emulator, run:

```powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
```

### Tests

```powershell
.\gradlew.bat testDebugUnitTest          # JVM unit tests (no device needed)
$env:ANDROID_SERIAL = 'emulator-5554'
.\gradlew.bat connectedDebugAndroidTest  # instrumented tests on the emulator
.\gradlew.bat lintDebug
```

- **Unit tests** (`app/src/test`) cover lyric parsing, splitting, ordering and edit operations, plus regeneration, JSON persistence, overflow, layout geometry, file naming, selection placement, video timing and matching LRC timestamps.
- **Instrumented tests** (`app/src/androidTest`) cover project creation, Unicode lyric entry and saving, Android text layout, PNG sizes, ZIP order, preview and export pixel comparison, missing backgrounds, H.264 frame colours and duration, encoder cancellation, and gallery export with a clipped WAV source.

## Using the app

1. On **New project** → **Song**, enter the title and artist, then paste your lyrics or import them from LRCLIB. If entering them yourself, put each lyric line on its own line and leave an empty line between stanzas.
2. Choose how to split (lines per card, by stanza or manual), then press **Generate cards**.
3. **Design** tab: pick the canvas ratio and background (Image / Colour / Gradient), then adjust darkening, blur, text, readability treatment, margins and label. Drag the preview to position the image. Turn the safe-area guides on to check placement.
4. **Cards** tab: review the thumbnails. Cards that don't fit are marked in red. Tap a card to edit its text, split it, merge it or move lines, or to give it a custom style. Press ▶ to preview the whole sequence.
5. **Export** tab: fix anything listed under "Before you export", then save to a folder, save a ZIP or share. Import the images into your editor in file-name order.

## Architecture

Kotlin, Jetpack Compose (Material 3), single activity, manual dependency container. Packages under `app/src/main/java/app/versecards/`:

| Package | Responsibility |
|---|---|
| `model` | Serializable project data: `Project`, `Card`, `SplitSettings`, `CardStyle`, `Background`, `GuideSettings`, `AspectRatio`. |
| `lyrics` | Pure Kotlin: `LyricsParser` (stanzas and labels), `CardGenerator` (split modes), `CardOperations` (split/merge/move/reorder), `LyricsProvider` (import extension point). |
| `render` | `CardLayoutCalculator` (pure geometry and overflow against a `TextMeasurer`), `AndroidTextEngine` (StaticLayout), `CardRenderer` (draws a card), `BackgroundPainter` (cover-fit, pan/zoom, software blur). |
| `data` | `FileProjectRepository` (one JSON file per project, atomic writes), `ProjectSession` (shared working copy, debounced autosave, undo, overflow analysis), `BackgroundImageStore` and `AudioStore` (local media import). |
| `export` | `ExportNaming`, `ExportManager` (render → PNG → folder / ZIP / share; progress, cancellation, errors). |
| `video` | Timeline and LRC processing, frame composition, H.264 encoding, AAC muxing through Media3 and gallery saving. |
| `ui` | Compose screens for projects, the Song, Cards, Design, Video and Export tabs, card editing, preview, manual breaks and tap sync. |

**Preview matches export by construction.** The preview runs the same `CardRenderer` on a canvas scaled from export pixels to screen size, so line breaking, overflow and placement are identical. Blur runs on a working bitmap sized from the export canvas, so it matches too. Guides and the red overflow outline are separate overlays and never reach the exported bitmap.

**Large images.** A chosen image is decoded once with EXIF rotation applied, downscaled to at most 3840 px on its long side, and stored as a JPEG in app-private storage. Previews decode at most 1440 px. Export reuses a single output bitmap, so memory use stays flat with any number of cards.

## Importing lyrics

On **Song**, choose **Import lyrics from a service…**, enter a title or artist, and tap **Search**. Preview a match before you select **Use these lyrics**. When the match includes synced lyrics, Verse Cards can use its timestamps for your cards. Importing over existing lyrics asks for confirmation and can be undone.

Lyrics come from LRCLIB and are community-submitted. You are responsible for having the right to use the lyrics in your project. [LRCLIB](https://lrclib.net)

## Privacy

- Projects, background images and imported audio are stored in app-private storage (`files/projects`, `files/backgrounds`, `files/audio`).
- Tap **Search** to query `lrclib.net`. **Sync automatically** checks saved timings first and can look up the song on LRCLIB when it needs a match. If you tap **Upload** in the alignment confirmation, the app sends the song file and lyric lines to the host shown in the dialog. The server deletes the audio when the job ends. [Alignment server privacy and limits](https://github.com/l0k1ch88/versecards-align#privacy-and-limits)
- Beat analysis runs on your device. Verse Cards has no account and sends no analytics.
- PNGs and MP4s leave app-private storage when you export or share them. Videos saved to the gallery go to `Movies/VerseCards`.
- Background images are chosen with the system Photo Picker, which needs no storage permission. The app keeps its own copy, so a later revocation of the picker's access doesn't break the project. If that copy goes missing (for example after restoring a backup without it), the app says so and asks you to choose the image again.

## Limitations and known gaps

- **Approximate guides.** Safe-area guides are approximations. TikTok and Instagram change their overlays and don't publish exact specifications.
- **Long exports.** An export runs in the app process. If Android kills the app in the background during a very long export, run it again. The status panel shows how far it got.
- **Fonts.** The app uses the device's system fonts (sans, condensed, serif, mono). Glyph shapes and emoji artwork can differ slightly between devices and Android versions. The preview and the export on the same device always match.
- **Folder exports.** Some storage providers (certain cloud drives) may rename files they create. The exporter detects a renamed file and stops with an error instead of producing an out-of-order sequence.
- **Undo.** The current session supports undo for card operations, regeneration, lyrics imports, and supported timing changes. Ordinary text edits are saved as you type.
- **Tested environment.** Behaviour was verified on an Android 17 (API 37) emulator only. Older Android versions (down to the minimum, API 29) and real devices were not tested. See [`docs/VERIFICATION.md`](docs/VERIFICATION.md) for the full checklist and [`docs/qa/`](docs/qa/) for the exploratory-test report and screenshots.

## Licence

Copyright (c) 2026 l0k1ch88. **All rights reserved.** The source is public so that it can be read, but no
open-source licence is granted: you may not copy, modify, redistribute or reuse it without written permission.
You may install the APKs from the [Releases](https://github.com/l0k1ch88/geniusapp/releases) page for personal use.
See [`LICENSE`](LICENSE) for the full terms. Third-party libraries keep their own licences.
