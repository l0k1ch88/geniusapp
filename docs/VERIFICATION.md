# Verification report

Date: 2026-12-01. Environment: Windows 11, JDK 17, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, Compose BOM 2026.11.01. Device: Android Emulator `verse_api37` (Android 17, API 37, Pixel 7 profile, x86_64).

## Checks that were run

| Check | Result |
|---|---|
| `assembleDebug` | ✅ builds `app-debug.apk` |
| `testDebugUnitTest` | ✅ 131 tests, 0 failures |
| `connectedDebugAndroidTest` (emulator) | ✅ 6 tests, 0 failures |
| `lintDebug` | ✅ 0 errors, 5 warnings (KTX-style suggestions and one API-33-only manifest attribute) |
| Manual exploratory test on the emulator (agent-device "dogfood") | ✅ see [`qa/dogfood-report.md`](qa/dogfood-report.md) and its screenshots. All 8 findings were fixed and re-checked on the device. |
| Independent code review | 11 findings (2 high), all fixed. Regression tests were added for the undo fix. |

**Not run:** real physical devices, Android versions below 17 (minSdk is 29), TalkBack with a real user, release/R8 builds, exports of very long projects (100+ cards), and the ZIP *save* path through the system "create document" dialog. That path uses the same ZIP writer as the ZIP *share* path, which the instrumented tests do cover.

## Acceptance checklist

**Legend:** ✅ passed on the running app or the emulator · 🧪 passed by automated tests only · ⚠️ partially verified (see note)

### Project and lyrics
| Item | Status | How it was verified |
|---|---|---|
| Create a project and enter the title, artist and lyrics | ✅ | Dogfood (screenshot 02); UI test `CoreWorkflowUiTest` |
| Manual workflow works offline with no account | ✅ | The app has no INTERNET permission (manifest) and no account. The emulator workflow never needed the network. |
| Ukrainian, English, other Unicode and emoji preserved | ✅ | Dogfood: Cyrillic, 🕊️, the ZWJ family 👩‍👩‍👧 and 🇺🇦 round-trip through the cards and the export. Unit tests: parser, generator and persistence. |
| Metadata, lyrics, cards, order, background and settings restored after restart | ✅ | Dogfood: force-stop → relaunch restored 6 edited cards. Unit tests: repository round trip. |
| Missing or inaccessible background image handled, with re-pick | ✅ | Dogfood: deleted the stored image → message "can't be found… Choose it again" (screenshot 18). Instrumented test: export fails with a clear message. |

### Lyric splitting
| Item | Status | How it was verified |
|---|---|---|
| Default 2 lines per card; 1 to 4 selectable | ✅ | Dogfood (Song tab) and unit tests |
| Original order kept; stanzas never combined | ✅ | Dogfood (5 cards from 3 stanzas) and unit tests, including the spec's example |
| Remaining lines in a stanza get their own card | ✅ | Dogfood ("Repeat me" card) and unit tests |
| Empty lines and section labels follow the rules | ✅ | Dogfood (labels hidden, stanzas detected) and unit tests (consecutive blanks, CRLF, labels on/off, label-only sections) |
| Repeated lyrics preserved | ✅ | Dogfood and unit tests |
| Long lines wrap without becoming separate lines | ✅ | Dogfood (card 3 and exported-003.png) and unit tests |
| Regenerating requires confirmation before replacing edits | ✅ | Implemented as a confirmation dialog plus Undo. The dialog appeared on the device during dogfood, but the confirm button itself was not pressed there. |

### Card editing and design
| Item | Status | How it was verified |
|---|---|---|
| Edit, split, merge, add, delete, duplicate and reorder | ⚠️ | On the device: edit, split (overflow fix), move line and undo. Unit tests: every operation. Duplicate, reorder and merge were not tapped on the device. |
| Move lines between adjacent cards; preview the sequence in order | ✅ | Dogfood: "Last line → next card" and the sequence preview (screenshot 15) |
| Image (with positioning), solid or gradient background | ✅ | Dogfood: photo-picker import, drag to pan, gradient. Solid colour was not tapped on the device; it uses the same code path. |
| Text and readability settings; global style; per-card override and reset | ✅ | Dogfood: custom style on/off and "Reset to project style". Global style changes render in the preview. |
| 9:16, 1:1 and 16:9 canvases | ✅ | Dogfood (9:16 ↔ 16:9). The instrumented test exports all three at exact sizes. |
| Overflow identified and resolvable before export | ✅ | Dogfood: red outline, "needs 1722 px / area 1182 px", Fix cards → Split resolved it (screenshots 12, 13) |
| Export closely matches the preview, without guides or controls | ✅ | Instrumented pixel comparison of the preview and export renders (mean difference < 6/255); exported PNG inspected (exported-003.png) |

### Export
| Item | Status | How it was verified |
|---|---|---|
| PNG at default sizes (1080×1920, 1080×1080, 1920×1080) | ✅ | Instrumented test; the PNG pulled from the device is 1080×1920 |
| Zero-padded names in playback order | ✅ | Device: 001–005.png. Unit tests: padding grows past 999. |
| Choose a destination or share | ✅ | Dogfood: system folder picker → Documents/…/001–005.png; share sheet with 5 images (screenshot 09) |
| Progress and failures reported | ⚠️ | The progress UI and the failure path (missing background) are covered by tests and code. A mid-export storage failure was not simulated. |
| No silent cropping or omission | ✅ | Text is never auto-shrunk. Overflow forces a confirmation, re-measured at export time. Instrumented test: a single very long line is reported as overflow. |
| No broad storage permissions | ✅ | The manifest declares no permissions. Export uses SAF, MediaStore-free file creation and FileProvider share. |

### Build and delivery
| Item | Status |
|---|---|
| Source code and README with setup, build and usage | ✅ |
| Tests for splitting, ordering, persistence, overflow and naming | ✅ 131 unit and 6 instrumented tests |
| Build and test checks run, with results reported | ✅ (this file) |
| Provider limits, licensing and unverified behaviour documented | ✅ README, "Lyrics providers" and "Limitations" |
| Debug APK | ✅ built at `app/build/outputs/apk/debug/app-debug.apk` (also copied to `dist/`, not committed because of its size) |
