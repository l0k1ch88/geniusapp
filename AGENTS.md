# AGENTS.md

Canonical instructions for every coding agent in this repo (Codex reads this file; `CLAUDE.md` imports it).
Humans edit this file; agents never do (the gate rejects agent branches that touch it).
Keep it under 32 KiB: Codex stops reading project docs past its size limit (`project_doc_max_bytes`).

## 1. Project facts
- **Verse Cards** (`app.versecards`): a native Android app that turns song lyrics into numbered lyric cards and,
  in progress, lyric videos. Product goal, the user's TikTok format and the current status are in `HANDOFF.md`;
  read it before any feature work.
- One Gradle module, `:app`. Kotlin, Jetpack Compose (Material 3), single activity, **manual DI in `AppContainer.kt`**
  (no Hilt). kotlinx.serialization for the project JSON. Coroutines + Flow.
- minSdk 29, compileSdk 37.2, targetSdk 37. AGP 9.5.3 with built-in Kotlin 2.4.21, Gradle 9.9.3 (wrapper), JDK 17.
- Packages under `app/src/main/java/app/versecards/`: `model/` (serializable `Project`, `Card`, `CardStyle`...),
  `lyrics/` (pure parser/generator/operations), `render/` (layout + overflow, renderer shared by preview and export),
  `data/` (atomic JSON repository, `ProjectSession`, undo), `export/` (naming, SAF/ZIP/share), `ui/` (screens).
- The app has **no storage or media permissions** and no account. It has `INTERNET` for exactly two hosts: `lrclib.net` (lyrics search and synced lyrics) and the alignment server set by `versecards.alignUrl`. Requests are made only after an explicit user action, never in the background, and send no analytics. Uploading audio always needs a confirmation that names the host. Add no other host unless a task says so.
- **Never draw the Genius logo or wordmark** or copy Genius assets. The style is "in the spirit of", original.
- `main` is protected. All changes land through pull requests that a human approves.

## 2. Commands
Run from the worktree root. The loop scripts set `JAVA_HOME`, `ANDROID_HOME`, `GRADLE_USER_HOME` and
`ANDROID_SERIAL` from `scripts/agents/env.sh`. In PowerShell use `.\gradlew.bat` and set them yourself (see HANDOFF.md).
| Purpose | Command |
|---|---|
| Self-check before hand-off (required) | `bash scripts/gate.sh --fast --owns .agent/owns.txt` |
| Unit tests | `./gradlew testDebugUnitTest` |
| One test class | `./gradlew testDebugUnitTest --tests "app.versecards.lyrics.CardGeneratorTest"` |
| Lint | `./gradlew lintDebug` |
| Build | `./gradlew assembleDebug` |
| Instrumented (emulator only, under the emulator lock) | `bash "$(git rev-parse --git-common-dir)/agent-board/bin/with-emulator.sh" bash -c '<adb install ... && adb shell am instrument ...>'` |

- A real phone is often plugged in. **Never** run instrumented tests or `adb` commands without `ANDROID_SERIAL=emulator-5554`.
- `connectedDebugAndroidTest` uninstalls the app afterwards, which wipes its data. Prefer `adb -s emulator-5554 install -r`
  (`-t` for the test APK) plus `adb -s emulator-5554 shell am instrument -w -e class <Class> app.versecards.test/androidx.test.runner.AndroidJUnitRunner`.
- **One emulator is shared** by every agent and the merge bot. Run every install and instrumented run inside
  `with-emulator.sh` (one call for the whole install + instrument sequence). It waits while another run holds the
  emulator; exit 75 means it stayed busy for 45 min, 69 means the emulator is not running. The gate takes the same lock.
- Run single test classes while iterating; run the gate once at the end.
- **Windows / PowerShell (Codex):** plain `bash` may resolve to WSL. Run the gate with Git Bash explicitly:
  `& "$env:ProgramFiles\Git\bin\bash.exe" scripts/gate.sh --fast --owns .agent/owns.txt`.
  If your sandbox still cannot start it, do not spend turns on it: run the task's `accept` command plus
  `.\gradlew.bat testDebugUnitTest lintDebug`, say so under "Verification", and write `STATUS: done` if those pass.
  The runner always re-runs the real gate and the accept command after your session, so nothing is skipped.

## 3. Finding your way: Graphify first
This repo is indexed by Graphify (repository `l0k1ch88/geniusapp`), a graph of its calls, dependencies and tests.
Use the Graphify tools before grep or opening files at random:
| Question | Tool |
|---|---|
| Where is X defined? | `graphify_find` |
| How does X work / where is behaviour Y handled? | `query_graph` |
| Who calls X / what does X call? | `graphify_callers`, `graphify_node` |
| What does changing X affect? | `graphify_impact` (with `include_risk=true`) |
| Which tests cover X? | `graphify_tests_for` |
| A file's dependencies and dependents | `graphify_file_neighbors` |
- Start every task with `graphify_impact` on the symbols you will change and `graphify_tests_for` on them, and list
  the result under "For the reviewer" in `RESULT.md` (blast radius + the tests that cover it).
- Results carry `commitSha`: the graph is built from `main`. Files changed on your branch since then must be read
  directly. Use grep only for literal strings, config values, resources and files the graph does not model.
- Read-only: never call `remember`, `save_wiki_page`, `set_workspace` or `run_repository_starter_task`.
- Graphify also reviews every pull request. Its findings (P0-P2) come back to you as rework notes; fix them like a
  failing test.

## 4. Code conventions
- Kotlin only. No `!!` in production code. New dependencies go through `AppContainer.kt` (manual DI).
- Keep logic pure and unit-testable where it already is (`lyrics/`, `render/CardLayoutCalculator`, `video/VideoTimeline`,
  `export/ExportNaming`): no Android types in those files. Android-dependent code takes a seam (e.g. `TextMeasurer`).
- The preview and the PNG/video export must use the same renderer: never fork drawing code for one of them.
- Text is never shrunk or cropped automatically; overflow is reported, not hidden.
- Persisted model changes (`model/Project.kt`) need defaults so existing saved projects still load; add a test for it.
- Unicode and emoji (Cyrillic, ZWJ sequences, flags) must survive every path. Add a case when touching text handling.
- Tests: JUnit4 + `kotlinx-coroutines-test`, hand-written fakes over mocks (there is no mocking library). Test names
  describe behaviour, e.g. `regenerate_keepsManualEditsUntilConfirmed`. Every acceptance criterion in a task spec has a test.

## 5. Ownership and shared files
- A task may change only the paths in its `owns` list (`.agent/owns.txt`). The gate rejects anything else.
- Shared hot spots in this single-module app are owned by one task at a time, never edited "in passing":
  `model/Project.kt`, `ui/ProjectViewModel.kt`, `AppContainer.kt`, `ui/AppNavigation.kt`, `data/ProjectSession.kt`,
  `app/build.gradle.kts`, `gradle/libs.versions.toml`, `AndroidManifest.xml`, `res/values/strings.xml`, `res/xml/`.
  A feature that needs them gets a small "contract" task first that adds the fields/functions, then parallel tasks
  that only use them.
- If the task cannot be done without touching a path you do not own: stop, write `STATUS: blocked`, and name the
  file and the change you need. A human will split or re-scope the task.

## 6. Agent task protocol
1. Read `.agent/TASK.json` and the spec file it names. If the task has notes, the newest note says why a previous
   attempt was sent back: fix that first.
2. Map the change with Graphify (section 3): `graphify_impact` and `graphify_tests_for` on what you will touch, then
   find the existing pattern (a similar screen, operation or test) and follow it.
3. Write or update tests for every acceptance criterion. Do not delete tests, and do not add `@Ignore`.
4. Iterate with single-class Gradle commands; finish with `bash scripts/gate.sh --fast --owns .agent/owns.txt`.
5. Do not commit, push, switch branches, rebase, or run `gh`. The runner commits; the merge bot integrates.
6. Write `.agent/RESULT.md`:
   ```
   STATUS: done            <- or: STATUS: blocked
   ## Changes             files and what changed, one line each
   ## Tests               tests added/changed and what behaviour each covers
   ## Verification        each command you ran and its result (pass/fail, counts)
   ## For the reviewer    risks, assumptions, anything you were unsure about
   ```
   `done` means the task's `accept` command passed and so did the gate (or, when your sandbox cannot start Git Bash,
   the section 2 fallback). Use `blocked` only for what a human must decide: a path you do not own, a wrong spec.

## 7. Subagents
- Use subagents only when the parent task has clearly separable parts on disjoint files, or for read-only lookups.
- Good: a read-only scout to map existing patterns; a test-writer that writes tests from the spec against a frozen
  interface while you implement it; a read-only reviewer of your own diff before you write RESULT.md.
- Not worth it: tasks under ~20 minutes, single-file changes, anything touching a hot spot from section 5,
  persisted-model changes, renderer changes (preview and export must stay identical).
- At most 2 subagents at a time, one level deep. Each gets: exact files it may write (or "read-only"), the contract
  it codes against, the command that proves it is done, and a required report format (files, commands + results,
  open questions, max 20 lines).
- The parent verifies before integrating: `git diff --stat` shows only the files that subagent owns, and the parent
  re-runs the subagent's test command itself. A subagent's summary is a claim, not evidence.

## 8. Never
- Edit `AGENTS.md`, `CLAUDE.md`, `scripts/`, `.github/`, `.githooks/`, `.claude/`, `gradle/wrapper/`, lint baselines.
- Weaken a check to make it pass: no lint suppressions without a comment explaining why, no lowering test
  assertions, no `@Ignore`, no deleting tests, no `-x test`.
- Add a dependency, a Gradle plugin, or an Android permission unless the task spec says so.
- Touch signing configs or `local.properties`. Run `adb` against anything but `emulator-5554`.
