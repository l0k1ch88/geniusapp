@AGENTS.md

## Claude Code specifics
- `AGENTS.md` above is the source of truth. This file only adds what is specific to Claude Code.
- In agent-loop mode (a `.agent/TASK.json` exists in this worktree) this file overrides any personal or global
  orchestration rules: no extra architect/reviewer/verifier ceremony. The board, the gate, the merge bot and
  the human reviewer already provide those. Use subagents only as described in AGENTS.md section 6.
- Project subagents (`.claude/agents/`): `scout` (Haiku, read-only), `test-writer` (Sonnet, test files only),
  `diff-reviewer` (read-only). Use these names rather than general-purpose agents.
