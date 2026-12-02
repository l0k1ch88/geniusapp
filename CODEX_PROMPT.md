# Codex: how to pick up work on Verse Cards

The 1.1.0 continuation steps that used to be here are done (see `HANDOFF.md` and `docs/VERIFICATION.md`).
Work now comes from the shared task board, not from this file.

1. Read `AGENTS.md` (on `main`) and `HANDOFF.md`.
2. Run the agent loop for Codex from your own worktree (`scripts/agents/agent-loop.sh`); it claims the next
   eligible `codex` task, writes `.agent/TASK.json`, and hands the result to the gate and the merge bot.
3. Task specs are in `docs/tasks/T-*.md`. Tasks that depend on T-002 (1.1.0 on `main`) stay unclaimable until a
   human marks T-002 merged.
4. Use only `emulator-5554` for instrumented checks, through `adb -s emulator-5554 shell am instrument`.
   Never run `connectedDebugAndroidTest`: it uninstalls the app and wipes the QA project.
