# Verse Cards

Verse Cards is a native Android app that turns a song's lyrics into a numbered sequence of lyric cards: short passages set over a background, exported as PNG images you import, in order, into CapCut, TikTok, Instagram or any other video editor.

The cards are styled in the spirit of the familiar "lyric card": bold type on per-line highlight bars and a small song and artist label. The design, name and icon are original. **This app is not affiliated with, endorsed by or connected to Genius Media Group** and uses none of its logos or assets.

Everything runs on the device. There is no account, no backend and no analytics, and the app requests no network, storage or media permissions.

## Features

- **Projects** are saved automatically to app-private storage. Each one keeps its title, artist, lyrics, cards (including manual edits and order), split settings, style, aspect ratio and background, and survives restarts and screen rotation.
- **Lyrics.** Paste or type them. Ukrainian, English, any other Unicode script and emoji (including ZWJ sequences and flags) are kept exactly as entered.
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

## Requirements

- **Android 10 (API 29) or newer** on the device (`minSdk 29`, `targetSdk 37`).
- To build: **JDK 17**, the **Android SDK** with platform `android-37.2` (Compose 1.13 requires compileSdk 37.1+) and build-tools. Gradle 9.9.3 is fetched by the wrapper.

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

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk` (about 65 MB, because debug builds aren't shrunk). It isn't committed to the repository. Install it on a device or emulator with:

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Tests

```powershell
.\gradlew.bat testDebugUnitTest          # JVM unit tests (no device needed)
.\gradlew.bat connectedDebugAndroidTest  # instrumented tests (needs a running emulator/device)
.\gradlew.bat lintDebug
```

- **Unit tests** (`app/src/test`): lyric parsing and splitting rules (stanza boundaries, blank lines, section labels, repeated lines, Unicode/emoji, long lines, the 1–4 line limits); card ordering and every edit operation; change detection for "Regenerate"; JSON persistence (round trip, overwrite, delete, corrupt files, unknown keys); overflow detection and text-area geometry for all aspect ratios; export file naming and zero-padding.
- **Instrumented tests** (`app/src/androidTest`): overflow detection with Android's real text layout; export of numbered PNGs at the exact size for every aspect ratio; ZIP entry order; preview-vs-export pixel comparison; a missing-background error; and a UI test that creates a project, enters Unicode lyrics, generates cards and checks they were saved.

## Using the app

1. **New project** → **Song** tab: enter the title, artist and lyrics. Put each lyric line on its own line and leave an empty line between stanzas.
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
| `data` | `FileProjectRepository` (one JSON file per project, atomic writes), `ProjectSession` (shared working copy, debounced autosave, undo, overflow analysis), `BackgroundImageStore` (image import and decoding). |
| `export` | `ExportNaming`, `ExportManager` (render → PNG → folder / ZIP / share; progress, cancellation, errors). |
| `ui` | Compose screens: projects, editor tabs (Song, Cards, Design, Export), card editor, sequence preview, manual breaks. |

**Preview matches export by construction.** The preview runs the same `CardRenderer` on a canvas scaled from export pixels to screen size, so line breaking, overflow and placement are identical. Blur runs on a working bitmap sized from the export canvas, so it matches too. Guides and the red overflow outline are separate overlays and never reach the exported bitmap.

**Large images.** A chosen image is decoded once with EXIF rotation applied, downscaled to at most 3840 px on its long side, and stored as a JPEG in app-private storage. Previews decode at most 1440 px. Export reuses a single output bitmap, so memory use stays flat with any number of cards.

## Lyrics providers: why there is no import

The manual workflow is the complete feature. Before shipping, these providers were checked (December 2026):

- **Genius API.** The public API returns song metadata, URLs and annotations, not lyric text. Lyrics appear only on genius.com pages, and scraping them is against the spirit of the restriction (and reportedly blocked). Not used.
- **Musixmatch.** The free tier reportedly returns only part of the lyrics for non-commercial use. Full lyrics need a commercial agreement, and the API key would have to ship inside the APK. Not used.
- **LRCLIB.** A free, keyless API that does return full lyrics, but it publishes no terms of use or licensing for the community-submitted lyrics it serves, so we can't confirm the app would have the right to use them. Not used.
- **LyricFind and other licensed catalogues.** Available only through sales-led commercial agreements.

The Genius and Musixmatch details come from secondary sources, because their developer sites could not be fetched during research. Re-check them before adding an integration.

The **Import lyrics** button in the app explains this. `lyrics/LyricsProvider.kt` defines the interface a future provider would implement. A real integration should use an officially licensed API, keep any secret on a server rather than in the app, and send queries only after an explicit user action. Users are responsible for having the right to use the lyrics they paste.

## Privacy

- Projects and background images stay in app-private storage (`files/projects`, `files/backgrounds`). Nothing is uploaded.
- Images leave the app only when you export or share them, through the system picker or share sheet.
- Background images are chosen with the system Photo Picker, which needs no storage permission. The app keeps its own copy, so a later revocation of the picker's access doesn't break the project. If that copy goes missing (for example after restoring a backup without it), the app says so and asks you to choose the image again.

## Limitations and known gaps

- **No lyric import** (see above). There is also no video generation, audio or timing, by design.
- **Approximate guides.** Safe-area guides are approximations. TikTok and Instagram change their overlays and don't publish exact specifications.
- **Long exports.** An export runs in the app process. If Android kills the app in the background during a very long export, run it again. The status panel shows how far it got.
- **Fonts.** The app uses the device's system fonts (sans, condensed, serif, mono). Glyph shapes and emoji artwork can differ slightly between devices and Android versions. The preview and the export on the same device always match.
- **Folder exports.** Some storage providers (certain cloud drives) may rename files they create. The exporter detects a renamed file and stops with an error instead of producing an out-of-order sequence.
- **Undo.** Undo covers card operations and regeneration in the current session only. Ordinary text edits are not undoable.
- **Tested environment.** Behaviour was verified on an Android 17 (API 37) emulator only. Older Android versions (down to the minimum, API 29) and real devices were not tested. See [`docs/VERIFICATION.md`](docs/VERIFICATION.md) for the full checklist and [`docs/qa/`](docs/qa/) for the exploratory-test report and screenshots.
