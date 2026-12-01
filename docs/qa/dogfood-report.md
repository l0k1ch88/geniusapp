# Dogfood report: Verse Cards

- Date: 2026-12-01
- Platform: Android emulator, API 37 (Android 17), Pixel 7 profile (serial emulator-5554)
- Target: app.versecards debug build
- Tool: agent-device 0.21.44
- Scope: the core workflow end to end, plus overflow, rotation, process death, image background, missing image and an accessibility audit

## Coverage (observed working)
- Creating a project; Ukrainian title, artist and lyrics with emoji (🕊️, the ZWJ family 👩‍👩‍👧, the 🇺🇦 flag) are preserved. Counter: "8 lyric lines in 3 stanzas, 2 section labels" (screenshots 02).
- Generating with the default of 2 lines per card gives 5 cards. Stanzas are never combined, a remainder gets its own card, labels are hidden, the repeated "Repeat me" line is kept, and the long line wraps but stays one line (03).
- In the card editor, "Last line → next card" moves the line and Undo restores it. A custom style can be turned on, and "Reset to project style" offers Undo (04, 05).
- In Design, switching canvas 9:16 ↔ 16:9 re-renders correctly (06, 07).
- Share images opens the share sheet with 5 rendered PNGs, with no guides or outlines (09).
- Save to folder goes through the system picker (Documents, with access granted). It creates the sub-folder "Щедрик ✨ - Тестовий гурт - 2026-12-01 114521" holding 001.png–005.png, each 1080×1920 PNG (11, exported-003.png).
- Overflow: a 14-line card shows "needs 1722 px, area has 1182 px" with fix actions (12). Export then shows a "Some text doesn't fit" dialog with Export anyway / Fix cards (13). "Split card in two" resolves it (6 cards).
- Rotating to landscape keeps the card and its edits and switches to a two-pane layout (14).
- After a force-stop and relaunch, the project, its 6 cards and the split edit are restored.
- The sequence preview is full screen with a 1 / 6 counter (15).
- Image background: the photo picker imports a 4000×3000 JPEG into private storage and it fills the canvas. Dragging the preview pans it (horizontal position 0 → 100) (17).
- With the stored image deleted, the relaunched app says "The background image can't be found on this device. Choose it again in Design." (18)

## Findings
| ID | Severity | Category | Title |
|---|---|---|---|
| 001 | high | accessibility | The "New project" FAB has no accessible name. TalkBack can't name the app's primary action, and the Compose UI test can't find it in the merged tree. |
| 002 | medium | accessibility | Selected segmented buttons (lines per card, canvas, background type) have no accessible name, so they're read as an unnamed radio. |
| 003 | medium | visual | In light mode, Material's default lavender leaks into the nav indicator, the selected segment, card containers and slider tracks, which clashes with the amber palette. |
| 004 | medium | UX | The safe-area guide overlay is a strong pink tint that changes how the background and highlight colours look in the editor, so the preview stops matching the export. |
| 005 | low | content | Canvas segment labels are truncated ("9:16 1080×19…"). |
| 006 | low | UX | TikTok-style guides are drawn and checked on 16:9 and 1:1 canvases, where vertical short-video overlays don't apply. |
| 007 | low | visual | The per-line highlight bars touch each other; a small gap would read as separate lines. |
| 008 | low | accessibility (unconfirmed) | The audit flags the Song title, Artist and Lyrics fields as unnamed and segmented buttons and the slider as small targets. Compose exposes field labels and pads controls to 48dp, so these are probably heuristic false positives. Not confirmed with TalkBack. |

Repro for each: see the screenshots in `dogfood-output/screenshots/`. The audit output was captured with `agent-device audit` on Projects, Song and Design.

## Not covered
TalkBack itself, the ZIP export through the system file-creation dialog (it uses the same writer that the instrumented ZIP test covers), very long projects (100+ cards), dark mode, and real devices.
