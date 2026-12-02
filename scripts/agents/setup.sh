#!/usr/bin/env bash
# setup.sh - idempotent one-time setup. Run from the main checkout (re-run after changing these scripts):
#   bash scripts/agents/setup.sh claude-1 codex-1          # creates worktrees: bot, claude-1, codex-1
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel); cd "$ROOT"
source scripts/agents/common.sh
# Agent worktrees sit next to the MAIN checkout (the one that owns .git), even when this runs from a linked worktree.
MAIN_CHECKOUT=$(dirname "$COMMON")
WT_ROOT=${WT_ROOT:-$(dirname "$MAIN_CHECKOUT")/$(basename "$MAIN_CHECKOUT")-wt}
COPY_FILES=${COPY_FILES:-"local.properties"}   # untracked files every worktree needs

mkdir -p "$BIN" "$BOARD_DIR/logs" "$COMMON/hooks" "$COMMON/info"
cp scripts/agents/board.py scripts/agents/common.sh scripts/agents/env.sh scripts/agents/agent-loop.sh scripts/agents/merge-bot.sh scripts/agents/with-emulator.sh "$BIN/"
cp .githooks/pre-push "$COMMON/hooks/pre-push"          # default hooks dir is shared by all worktrees
for pat in '.agent/' '.claude/settings.local.json'; do
  grep -qxF "$pat" "$COMMON/info/exclude" 2>/dev/null || echo "$pat" >> "$COMMON/info/exclude"
done
git config core.longpaths true                          # Windows + deep Gradle paths
git fetch -q origin
board init >/dev/null

for name in bot "$@"; do
  wt=$WT_ROOT/$name
  [[ -d $wt ]] || git worktree add -q --detach "$wt" origin/main
  for f in $COPY_FILES; do [[ -f $f && ! -f $wt/$f ]] && mkdir -p "$wt/$(dirname "$f")" && cp "$f" "$wt/$f"; done
  if [[ $name != bot ]]; then                           # agent-only permissions, never committed
    mkdir -p "$wt/.claude"; cp scripts/agents/claude-agent-settings.json "$wt/.claude/settings.local.json"
  fi
  echo "worktree ready: $wt"
done

if [[ ${CREATE_LABELS:-0} == 1 ]] && command -v gh >/dev/null; then   # the bot's PRs need these labels on GitHub
  for l in agent:claude agent:codex; do gh label create "$l" --force >/dev/null 2>&1 || true; done
fi
echo "board: $BOARD_DIR/tasks.json"
echo "next:  add tasks (see docs/tasks/), then start the bot and one loop per agent worktree."
