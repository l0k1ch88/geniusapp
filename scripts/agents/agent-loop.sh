#!/usr/bin/env bash
# agent-loop.sh - continuous claim -> work -> hand-off loop for ONE agent in ONE worktree.
#
#   cd ../myapp-wt/claude-1 && bash "$(git rev-parse --git-common-dir)/agent-board/bin/agent-loop.sh" claude-1 claude
#   cd ../myapp-wt/codex-1  && bash "$(git rev-parse --git-common-dir)/agent-board/bin/agent-loop.sh" codex-1 codex
#
# Single-task mode (the dashboard's Start button): ONLY_TASK=T-016 MAX_TASKS=1 claims that task or nothing,
# and exits instead of idling when it cannot be claimed. One loop per agent id: $BOARD_DIR/loops/<agent>.alive
# is touched every 20 s while a loop runs, and a second loop for the same agent refuses to start.
#
# Division of labour: this script owns the board, git branches, commits and hand-off.
# The LLM only reads .agent/TASK.json, edits owned files, runs Gradle, and writes .agent/RESULT.md.
# It never pushes, never merges, never touches the board. The merge bot does integration.
set -uo pipefail
AGENT=${1:?usage: agent-loop.sh <agent-id> <claude|codex>}
KIND=${2:?usage: agent-loop.sh <agent-id> <claude|codex>}
HERE=$(cd "$(dirname "$0")" && pwd); source "$HERE/common.sh"; WHO=$AGENT

MAX_TASKS=${MAX_TASKS:-6}              # exit after N tasks; restart deliberately (runaway guard)
ONLY_TASK=${ONLY_TASK:-}               # claim only this task id (dashboard Start); empty = any eligible task
TASK_TIMEOUT=${TASK_TIMEOUT:-75m}
IDLE_SLEEP=${IDLE_SLEEP:-120}
LIMIT_SLEEP=${LIMIT_SLEEP:-1800}       # back-off after a subscription usage-limit message
CLAUDE_MODEL=${CLAUDE_MODEL:-sonnet}   # opus for planning/contract tasks: CLAUDE_MODEL=opus
CLAUDE_ARGS=${CLAUDE_ARGS:-}           # extra flags, e.g. "--max-turns 80" if `claude --help` on your version lists it
CODEX_PROFILE=${CODEX_PROFILE:-agent}  # see codex-config.example.toml
# Wording of limit messages changes between CLI versions; check your logs and adjust.
LIMIT_RE=${LIMIT_RE:-'usage limit|rate limit|limit reached|limit will reset|try again (at|in)'}

mkdir -p .agent

run_agent() {  # $1 = rw|ro, $2 = prompt. Final message -> .agent/out.md, transcript -> .agent/run.log
  local mode=$1 prompt=$2
  rm -f .agent/out.md
  case $KIND in
    claude)
      local perm=(--permission-mode acceptEdits)
      [[ $mode == ro ]] && perm=(--permission-mode default --disallowedTools Edit Write NotebookEdit)
      # shellcheck disable=SC2086  # CLAUDE_ARGS is intentionally word-split
      timeout "$TASK_TIMEOUT" claude -p "$prompt" --model "$CLAUDE_MODEL" $CLAUDE_ARGS \
        --output-format text "${perm[@]}" < /dev/null > .agent/out.md 2> .agent/run.log ;;
    codex)
      local sb=(); [[ $mode == ro ]] && sb=(--sandbox read-only)
      timeout "$TASK_TIMEOUT" codex exec --profile "$CODEX_PROFILE" "${sb[@]}" \
        --output-last-message .agent/out.md "$prompt" < /dev/null > .agent/run.log 2>&1 ;;
  esac
}

# One activity line on the dashboard (board.py progress). Best effort: never fails the run.
act() { board progress "$1" --agent "$AGENT" --action "$2" >/dev/null 2>&1 || true; }

# A usage limit is the CLI's own error, printed at the very end of the run. Look only there: Codex's run.log is
# the whole transcript, so text from files the agent read (an API doc's HTTP 429 "rate limit" row) used to match.
LIMIT_TAIL=${LIMIT_TAIL:-25}
limit_line() { { tail -n "$LIMIT_TAIL" .agent/run.log; cat .agent/out.md; } 2>/dev/null | grep -m1 -iE "$LIMIT_RE"; }
hit_limit() { [[ -n $(limit_line) ]]; }

checkout_task_branch() {  # $1 = branch. Reuse bot-rebased remote, else local, else new from main.
  local br=$1
  if git show-ref -q --verify "refs/remotes/origin/$br" &&
     ! git merge-base --is-ancestor "origin/$br" "refs/heads/$br" 2>/dev/null; then
    git switch -q -C "$br" "origin/$br"
  elif git show-ref -q --verify "refs/heads/$br"; then
    git switch -q "$br"
  else
    git switch -q -c "$br" origin/main
  fi
}

run_code() {
  local id=$1 br attempts prompt rc status summary grc
  br=$(board get "$id" --field branch); attempts=$(board get "$id" --field attempts)
  if ! checkout_task_branch "$br"; then
    board set "$id" needs_human --agent "$AGENT" --note "runner: cannot switch to $br" >/dev/null; return; fi
  act "$id" "rebasing $br on origin/main"
  if ! git rebase -q origin/main >/dev/null 2>&1; then
    local files; files=$(git diff --name-only --diff-filter=U | tr '\n' ' '); git rebase --abort
    board set "$id" needs_human --agent "$AGENT" --note "runner: $br conflicts with origin/main in: $files" >/dev/null; return
  fi
  board get "$id" --field owns > .agent/owns.txt
  local extra=""
  (( attempts > 0 )) && extra="This is attempt $((attempts + 1)). The latest notes in .agent/TASK.json say why the previous attempt was sent back; fix that first."
  prompt="You are $AGENT, an autonomous coding agent working task $id in this git worktree (branch $br).
1. Read .agent/TASK.json (task, owned paths, acceptance command, notes) and the spec file it names.
2. Follow AGENTS.md, especially section 3 (Graphify first) and section 6 'Agent task protocol'.
3. Change only files matching the globs in .agent/owns.txt. Do not commit, push, switch branches or touch the board.
4. Done means: the task's accept command passes AND 'bash scripts/gate.sh --fast --owns .agent/owns.txt' exits 0. If Git Bash cannot start in your sandbox, use the fallback in AGENTS.md section 2 instead of the gate: that still counts as done, because this runner re-runs the real gate and the accept command after your session. Write 'STATUS: blocked' only for something a human must decide (a path you do not own, a wrong or impossible spec).
5. Finish by writing .agent/RESULT.md. First line exactly 'STATUS: done' or 'STATUS: blocked'. Then: what changed, tests added, commands run with results, open questions for the human reviewer.
6. After each milestone, overwrite .agent/PROGRESS with exactly two lines: 'done: <your estimate, 0-100, of how much of this task is complete>' and 'left: <one line: what is still left>'. It only feeds the progress dashboard.
$extra"
  log "working $id on $br (attempt $((attempts + 1)))"
  act "$id" "$KIND session started (attempt $((attempts + 1)))"
  run_agent rw "$prompt"; rc=$?
  cp .agent/run.log ".agent/$id.run.log" 2>/dev/null

  status=$(sed -n '1s/^STATUS: *//p' .agent/RESULT.md 2>/dev/null | tr -d '\r ')
  summary=$(sed -n '2,80p' .agent/RESULT.md 2>/dev/null)
  act "$id" "$KIND session ended: exit=$rc STATUS=${status:-none}"
  if [[ -n $(git status --porcelain) ]]; then
    git add -A && git commit -q -m "$id: $(board get "$id" --field title)" -m "Agent: $AGENT"
  fi
  local commits; commits=$(git rev-list --count origin/main..HEAD)

  # The agent's own verdict wins: only a run that wrote no STATUS can have been cut off by a limit.
  if [[ -z $status ]] && hit_limit; then
    board set "$id" paused --agent "$AGENT" --note "runner: usage limit hit (matched: $(limit_line | cut -c1-200)); work so far is committed on $br" >/dev/null
    log "usage limit; sleeping ${LIMIT_SLEEP}s"; sleep "$LIMIT_SLEEP"; return
  fi
  if [[ $status == blocked ]]; then
    board set "$id" needs_human --agent "$AGENT" --note "agent blocked: $summary" >/dev/null; return; fi
  if [[ $status != done || $commits == 0 ]]; then
    board set "$id" rework --agent "$AGENT" --note "runner: agent exit=$rc status='${status:-none}' commits=$commits. $(tail -n 20 .agent/run.log 2>/dev/null)" >/dev/null
    return
  fi
  act "$id" "running gate"
  gate --fast --branch "$br" --owns .agent/owns.txt > ".agent/$id.gate.log" 2>&1; grc=$?
  local accept; accept=$(board get "$id" --field accept)
  if (( grc == 0 )) && [[ -n $accept ]]; then   # the agent's "it passes" is a claim: run the task's own check
    { echo; echo "== accept: $accept"; } >> ".agent/$id.gate.log"
    act "$id" "running accept: $accept"
    ( source "$BIN/env.sh" 2>/dev/null; bash -c "$accept" ) >> ".agent/$id.gate.log" 2>&1 || grc=1
  fi
  case $grc in
    0) board set "$id" ready --agent "$AGENT" --note "$summary" >/dev/null; log "$id ready for the bot" ;;
    2) board set "$id" needs_human --agent "$AGENT" --note "runner: $(grep -m3 POLICY ".agent/$id.gate.log")" >/dev/null ;;
    *) board set "$id" rework --agent "$AGENT" --note "runner: self-gate failed:
$(tail -n 60 ".agent/$id.gate.log")" >/dev/null ;;
  esac
}

run_review() {  # cross-model review of another agent's PR. Read-only; output becomes a PR comment.
  local id=$1 target pr spec
  target=$(board get "$id" --field target_branch); pr=$(board get "$id" --field pr); spec=$(board get "$id" --field spec)
  if ! git switch -q --detach "origin/$target" 2>/dev/null; then
    board set "$id" needs_human --agent "$AGENT" --note "runner: origin/$target not found" >/dev/null; return; fi
  git diff origin/main...HEAD > .agent/REVIEW.diff
  act "$id" "$KIND review session started for PR #$pr"
  run_agent ro "You are reviewing pull request #$pr, written by a different AI agent. The diff is in .agent/REVIEW.diff; the task spec is $spec; project rules are in AGENTS.md.
Do not modify any file. Look for: correctness bugs, missing or weak tests for the spec's acceptance criteria, coroutine/lifecycle/threading mistakes, Room/migration risks, and AGENTS.md violations. No style nits.
Reply with: first line 'VERDICT: LGTM' or 'VERDICT: CHANGES SUGGESTED' or 'VERDICT: BLOCKER'; then at most 12 findings, each as 'path:line - problem - concrete fix'."
  if [[ -s .agent/out.md ]]; then
    { echo "**AI review by \`$AGENT\`** (advisory; a human approves and merges)"; echo; cat .agent/out.md; } > .agent/review-comment.md
    gh pr comment "$pr" --body-file .agent/review-comment.md >/dev/null && board set "$id" done --agent "$AGENT" >/dev/null
  elif hit_limit; then
    board set "$id" paused --agent "$AGENT" --note "usage limit" >/dev/null; sleep "$LIMIT_SLEEP"
  else
    board set "$id" needs_human --agent "$AGENT" --note "review produced no output: $(tail -n 10 .agent/run.log)" >/dev/null
  fi
}

LOOP_ALIVE=$BOARD_DIR/loops/$AGENT.alive; mkdir -p "$BOARD_DIR/loops"
if [[ -n $(find "$LOOP_ALIVE" -mmin -1 2>/dev/null) ]]; then
  log "another loop for $AGENT is running ($(head -n 1 "$LOOP_ALIVE")); exiting"; exit 0
fi
echo "pid=$$ started=$(date -u +%FT%TZ) worktree=$(pwd) only=${ONLY_TASK:--}" > "$LOOP_ALIVE"
( while kill -0 $$ 2>/dev/null; do touch "$LOOP_ALIVE"; sleep 20; done ) & alive_pid=$!
hb=""
cleanup() { kill "$alive_pid" 2>/dev/null; [[ -n $hb ]] && kill "$hb" 2>/dev/null; rm -f "$LOOP_ALIVE"; }
trap cleanup EXIT

n=0
log "loop up (kind=$KIND, max $MAX_TASKS tasks${ONLY_TASK:+, only $ONLY_TASK}, board $BOARD_DIR)"
while (( n < MAX_TASKS )); do
  [[ -f $STOP ]] && { log "STOP file present: $(head -n 2 "$STOP" | tr '\n' ' '). Exiting."; exit 0; }
  if [[ -n $(git status --porcelain) ]]; then log "worktree is dirty; refusing to claim"; git status --short; exit 1; fi
  git fetch -q --prune origin || { log "fetch failed"; sleep "$IDLE_SLEEP"; continue; }
  id=$(board claim --agent "$AGENT" --kind "$KIND" ${ONLY_TASK:+--only "$ONLY_TASK"} 2> .agent/claim.err); rc=$?
  if (( rc == 3 )); then
    [[ -n $ONLY_TASK ]] && { log "$(sed 's/^board: //' .agent/claim.err); exiting"; exit 0; }
    sleep "$IDLE_SLEEP"; continue
  fi
  (( rc == 0 )) || { log "claim failed (rc=$rc): $(cat .agent/claim.err 2>/dev/null)"; exit 1; }
  board get "$id" > .agent/TASK.json; rm -f .agent/RESULT.md .agent/PROGRESS .agent/.progress-sent
  # Read by the PreToolUse hook in claude-agent-settings.json, which logs each command to the dashboard.
  export BOARD_TASK=$id BOARD_AGENT=$AGENT BOARD_PY=$PY
  log "claimed $id: $(board get "$id" --field title)"
  # Heartbeat every 10 min; checks every 30 s that this loop is still alive, so it never outlives a killed loop.
  # Also forwards the agent's .agent/PROGRESS estimate to the board when the file changes.
  ( loop=$$ k=0; while kill -0 "$loop" 2>/dev/null; do sleep 30; k=$((k + 1))
      if [[ -f .agent/PROGRESS && .agent/PROGRESS -nt .agent/.progress-sent ]]; then
        touch .agent/.progress-sent
        board progress "$id" --agent "$AGENT" --from-file .agent/PROGRESS >/dev/null 2>&1; fi
      (( k % 20 == 0 )) && { board heartbeat "$id" --agent "$AGENT" >/dev/null 2>&1 || exit 0; }; done ) & hb=$!
  if [[ $(board get "$id" --field type) == review ]]; then run_review "$id"; else run_code "$id"; fi
  kill "$hb" 2>/dev/null; wait "$hb" 2>/dev/null; hb=""
  git switch -q --detach 2>/dev/null   # free the branch for the bot and for whoever reworks it
  n=$((n + 1))
done
log "done $n tasks; exiting (MAX_TASKS)"
