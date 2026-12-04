# Codex: build Verse Cards 1.2.0

Updated 2026-12-04. Your job is to finish the next version, **1.2.0**: lyrics import from LRCLIB, automatic card
sync, cut on the beat, and the shared play bar on the Song, Video and Export tabs. Most of the engine is already on
`main`; what's left is the UI that exposes it, one small fix, QA and the release.

Read first: `AGENTS.md` (the rules), `HANDOFF.md` (product and setup; its status table is from 1.1.0 and gets
updated in T-022), and the plan `docs/plans/lrclib-import-and-auto-sync.md` (§9-§12 cover the remaining UI).

## Where 1.2.0 stands

| Done on `main` | What it gives |
|---|---|
| T-008, T-009, T-023 | LRC parser v2, lyrics signature, mapping synced lines onto split cards (also for edited cards) |
| T-010 | Persisted fields (`lyricsOrigin`, `syncedLyrics`; in `VideoSettings`: `timingSource`, `syncLeadMs`, `beatGrid`, `beatSnap`, `beatSnapWindowMs`, `unsnappedCardIds`, `beatPulse`), `INTERNET`, `versecards.alignUrl` |
| T-011, T-015 | On-device beat tracking, `BeatAnalysisManager`, beat snapping inside `VideoTimeline.build` |
| T-012, T-013 | `HttpTransport` seam, LRCLIB client and provider, forced-alignment client (API v1) |
| T-016 | `SyncRepository` + `SyncManager` (tier 1 LRCLIB, tier 2 alignment, consent state) |
| T-017 | One `PlaybackController` and play bar shared by the Song, Video and Export tabs |
| T-014 (outside this repo) | Alignment server at `https://versalyrics.duckdns.org`, repo `l0k1ch88/versecards-align` |

**In flight:** T-018 (LRCLIB picker + wiring everything into `AppContainer` and `ProjectViewModel`), done by
`codex-1` on `agent/codex/T-018`. The merge bot is gating it, then opens its PR; a human merges it. Its instrumented
tests (`LyricsImportUiTest`, `CoreWorkflowUiTest`) never ran in the agent sandbox, so the bot's gate is their first
real run. If the gate sends T-018 back as `rework`, that rework comes first.

## What's left, in order

| Task | Depends on | What | Board |
|---|---|---|---|
| [T-019](docs/tasks/T-019.md) | T-018 | Video tab: Sync automatically, consent dialog, Show cards early, Cut on the beat, active-card highlight | on the board, prio 2 |
| [T-020](docs/tasks/T-020.md) | T-018 | Song/Export tabs: follow-along highlight, sync status, `timings.csv` timing sheet in PNG exports | on the board, prio 2 |
| [T-034](docs/tasks/T-034.md) | T-018 | Undo of an import also restores `lyricsOrigin` and `syncedLyrics` (`UndoMerge`) | add once this file's PR is merged |
| [T-021](docs/tasks/T-021.md) | T-019 | Optional beat pulse on the background. Can slip to 1.2.1 | add after T-019 |
| [T-022](docs/tasks/T-022.md) | T-019, T-020 (T-021 if it ships) | QA on emulator-5554 against real LRCLIB and the alignment server, README, VERIFICATION, HANDOFF | human + agent, interactive |
| Release | T-022 | APK, tag, GitHub release (below) | human |

T-019, T-020 and T-034 own disjoint files, so they run in parallel once T-018 is merged. T-019 and T-021 both own
`VideoTab.kt`, which is why T-021 waits for T-019. The full-suite test tasks T-025 to T-033 (prio 4-6) can run
beside all of this; they only own test files. T-026 tests `ProjectViewModel` against the real `AppContainer`, so if
it lands before T-018/T-019 it may need a rework.

The `board add` command for each task is in an HTML comment at the bottom of its spec. Add a task only after its
spec is on `main`. Tasks whose `agent` is `claude` can be switched to Codex from the dashboard (Assign) or with
`board assign <id> codex`.

## How to run it

1. Make sure `emulator-5554` is running (`adb devices`) before you start a loop. The T-018 run could not see it.
2. Start the dashboard if it isn't up: `python scripts/agents/dashboard.py` from any checkout of `main`, then open
   `http://127.0.0.1:8765/`. Its PR watcher switch runs `merge-bot.sh`.
3. Start a Codex loop from your worktree (`D:\GeniusApp-wt\codex-1` or `codex-2`):
   `bash "$(git rev-parse --git-common-dir)/agent-board/bin/agent-loop.sh" codex-1 codex`, or press Start on a task
   in the dashboard. One loop per agent id.
4. Per task, follow `AGENTS.md` §6: read `.agent/TASK.json` and the spec, map the change with Graphify, write a test
   for every acceptance item, iterate with single test classes, run the gate, write `.agent/RESULT.md`.
   Don't commit, push, rebase or run `gh`: the loop and the merge bot do that.
5. If Git Bash fails to start in the sandbox (`CreateFileMapping` access denied, seen on T-018), use the fallback in
   `AGENTS.md` §2 and say so under "Verification". Instrumented classes then stay unverified until the bot's gate.

Rules that matter most for these tasks:
- Preview and export share one renderer (`VideoFrameComposer`, `VideoTimeline`). Beat snapping and the beat pulse
  are derived there, never in the UI, so the preview, the play bar and the MP4 agree.
- Automatic sync only writes `VideoSettings.cardTimings`. Network requests happen only after a tap, and audio is
  uploaded only after the consent dialog that names the host.
- Every user-facing string goes in the file the spec names; reason texts must say what to do next.
- Cyrillic and emoji must survive every path. Add a case whenever you touch text.

## T-022 and the release (with a human)

T-022 is interactive: run it in a Codex session with the user, not in the loop. It needs the real network and the
alignment server, so build the QA APK with `-Pversecards.alignUrl=https://versalyrics.duckdns.org` (without it the
alignment tier is hidden). Collect evidence in `docs/qa/1.2.0/` as the spec lists.

The release itself, after the T-022 PR is merged (the human runs the `gh`/tag steps):
- `versionName` is already `"1.2.0"` and `versionCode` 3 in `app/build.gradle.kts`; don't bump again.
- Build from a clean `main`: `./gradlew assembleDebug -Pversecards.alignUrl=https://versalyrics.duckdns.org`.
  Copy the APK to `dist/VerseCards-1.2.0-debug.apk` and record its SHA-256 in `HANDOFF.md`.
- Tag `v1.2.0` on that commit and publish "Verse Cards 1.2.0" with the APK attached. Follow the 1.1.0 notes:
  install line, "debug build" note, **New in 1.2.0**, fixes, **Verified on** with test counts and a link to
  `docs/VERIFICATION.md`, and "Not affiliated with Genius."
- New in 1.2.0, for the notes: import lyrics from LRCLIB, Sync automatically (LRCLIB, then alignment after
  consent), Show cards early, Cut on the beat (+ Beat pulse if T-021 shipped), the play bar on every tab with
  follow-along highlights, `timings.csv` in PNG exports, more tolerant `.lrc` import. Also say plainly that the
  app now uses the network, only after a tap, for lrclib.net and the alignment server.
