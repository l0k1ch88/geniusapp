#!/usr/bin/env bash
# merge-bot.sh - deterministic integration loop. No LLM, no tokens. Runs in its own worktree:
#
#   cd ../myapp-wt/bot && bash "$(git rev-parse --git-common-dir)/agent-board/bin/merge-bot.sh"
#
# Each tick: reap dead claims -> keep main verified -> take ONE 'ready' task: rebase onto origin/main,
# run the gate (main's copy), push the agent/* branch, open or update its PR -> sync PR state back to
# the board (merged / closed / changes requested / CI gate failed / behind main).
# After a human merges a PR, every other open PR that is now behind main is rebased, re-gated and pushed.
#
# The dashboard's "PR watcher" switch controls this loop through two files in the board dir:
#   watcher.off    present = disabled: the bot exits at its next check, never in the middle of a step
#   watcher.alive  touched every 20 s while a bot runs (also stops a second bot from starting)
#
# It NEVER: merges or approves a PR, pushes to main, edits code, resolves conflicts, retries forever,
# force-pushes over a commit it did not push itself, or changes repo settings.
# It STOPS (writes the STOP file, which also stops every agent loop) when main is red or the gate keeps
# failing for unrelated tasks. Conflicts and policy violations park that one task as needs_human.
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); source "$HERE/common.sh"; WHO=bot

INTERVAL=${INTERVAL:-60}
MAX_CONSEC_FAILS=${MAX_CONSEC_FAILS:-5}
AI_REVIEW=${AI_REVIEW:-1}           # queue a cross-model review task for each new PR
GRAPHIFY_REWORK=${GRAPHIFY_REWORK:-1}          # send Graphify's PR-review findings back to the agent
GRAPHIFY_SEVERITIES=${GRAPHIFY_SEVERITIES:-P0|P1|P2}
GRAPHIFY_SETTLE=${GRAPHIFY_SETTLE:-180}        # seconds to wait after the check completes for inline comments
BASE_BRANCH=main
LOGS=$BOARD_DIR/logs; mkdir -p "$LOGS"
WATCHER_OFF=$BOARD_DIR/watcher.off
ALIVE=$BOARD_DIR/watcher.alive
last_green=""; consec=0

notify() { :; }   # hook, e.g. on Windows: powershell.exe -NoProfile -c "[console]::beep(800,400)"
halt()   { log "HALT: $*"; { date; echo "$*"; } > "$STOP"; notify "$*"; exit 1; }
human()  { board set "$1" needs_human --by bot --note "$2" >/dev/null; log "$1 -> needs_human: ${2%%$'\n'*}"; notify "$1 needs a human"; }

verify_main() {
  local sha; sha=$(git rev-parse "origin/$BASE_BRANCH")
  [[ $sha == "$last_green" ]] && return 0
  git checkout -q --detach "$sha" || halt "cannot check out origin/$BASE_BRANCH"
  log "verifying $BASE_BRANCH @ ${sha:0:9}"
  if gate --main > "$LOGS/main-${sha:0:9}.log" 2>&1; then
    last_green=$sha
  else
    halt "origin/$BASE_BRANCH is red at ${sha:0:9}; see $LOGS/main-${sha:0:9}.log. Fix main, then delete $STOP."
  fi
}

open_or_update_pr() {  # $1 id, $2 branch, $3 agent, $4 gate log
  local id=$1 br=$2 agent=$3 glog=$4 body=$LOGS/$1.pr.md num title
  title=$(board get "$id" --field title)
  {
    echo "**Task:** $id: $title"
    echo "**Spec:** \`$(board get "$id" --field spec)\` | **Agent:** \`$agent\` | **Owns:** \`$(board get "$id" --field owns | tr '\n' ' ')\`"
    echo; echo "## Agent and bot notes"; board get "$id" --notes | tail -n 80
    echo; echo "## Local gate (merge-bot)"; echo '```'; tail -n 25 "$glog"; echo '```'
    echo; echo "_Opened by merge-bot. A human must approve and merge; the bot never merges._"
  } > "$body"
  num=$(gh pr view "$br" --json number,state -q 'select(.state=="OPEN") | .number' 2>/dev/null)
  if [[ -n $num ]]; then
    gh pr edit "$num" --body-file "$body" >/dev/null
    gh pr comment "$num" --body "merge-bot: re-gated at \`$(git rev-parse --short HEAD)\` after rebase/rework. Gate green." >/dev/null
  else
    num=$(gh pr create --base "$BASE_BRANCH" --head "$br" --title "$id: $title" --body-file "$body" \
            --label "agent:${agent%%-*}" | grep -oE '[0-9]+$')
    [[ -n $num ]] || { human "$id" "bot: gh pr create failed"; return 1; }
    if [[ $AI_REVIEW == 1 ]]; then
      local other=codex; [[ $agent == codex* ]] && other=claude
      board add "R-$id" --type review --agent "$other" --prio 1 --title "AI review of PR #$num ($id)" \
        --spec "$(board get "$id" --field spec)" --target "$br" --pr "$num" >/dev/null 2>&1 || true
    fi
  fi
  board set "$id" pr_open --by bot --field "pr=$num" --note "bot: gate green; PR #$num" >/dev/null
  log "$id -> PR #$num"
}

process() {
  local id=$1 br agent glog rc sha expect
  br=$(board get "$id" --field branch); agent=$(board get "$id" --field claimed_by)
  board set "$id" verifying --by bot >/dev/null
  git checkout -q --detach "refs/heads/$br" 2>/dev/null || { human "$id" "bot: local branch $br not found"; return; }
  if ! git rebase -q "origin/$BASE_BRANCH" >/dev/null 2>&1; then
    local files; files=$(git diff --name-only --diff-filter=U | tr '\n' ' '); git rebase --abort
    human "$id" "bot: rebase onto origin/$BASE_BRANCH conflicts in: $files"; return
  fi
  board get "$id" --field owns > "$LOGS/$id.owns"
  glog=$LOGS/$id-$(date +%Y%m%d-%H%M%S).log
  log "gating $id ($br)"
  gate --full --branch "$br" --owns "$LOGS/$id.owns" --instrumented auto > "$glog" 2>&1; rc=$?
  case $rc in
    0) consec=0 ;;
    2) human "$id" "bot: $(grep -m3 POLICY "$glog")"; return ;;
    *) consec=$((consec + 1))
       board set "$id" rework --by bot --note "bot: gate failed after rebase (rc=$rc). Tail of $glog:
$(tail -n 60 "$glog")" >/dev/null
       log "$id gate failed -> rework ($consec in a row)"
       (( consec >= MAX_CONSEC_FAILS )) && halt "$consec gate failures in a row; suspect the environment, not the code"
       return ;;
  esac
  sha=$(git rev-parse HEAD); expect=$(board get "$id" --field pushed_sha)
  # Lease on the sha WE pushed last time (empty = branch must not exist yet): never clobber a human's commit.
  if ! git push -q --force-with-lease="refs/heads/$br:$expect" origin "HEAD:refs/heads/$br" 2>"$LOGS/$id.push.err"; then
    human "$id" "bot: push refused (remote $br changed outside the bot?): $(head -c 400 "$LOGS/$id.push.err")"; return
  fi
  board set "$id" verifying --by bot --field "pushed_sha=$sha" >/dev/null
  open_or_update_pr "$id" "$br" "$agent" "$glog"
}

# Graphify reviews every PR push (check run "Graphify" + inline comments from graphify-labs[bot]).
# Once its review of the commit the bot pushed has settled, findings at GRAPHIFY_SEVERITIES go back to the agent
# as a rework note, once per commit. Returns 0 if the task was sent to rework.
graphify_gate() {
  local id=$1 num=$2 sha seen run status concl age findings
  sha=$(board get "$id" --field pushed_sha); seen=$(board get "$id" --field graphify_seen)
  [[ -z $sha || $sha == "$seen" ]] && return 1
  # age = seconds since the check completed, computed by gh's built-in jq (no GNU `date -d`, so it works on
  # macOS too); -1 when the completion time is missing or unparseable, which counts as "not settled yet".
  run=$(gh api "repos/{owner}/{repo}/commits/$sha/check-runs" \
        -q '[.check_runs[] | select(.name=="Graphify")] | first | select(. != null)
            | [.status, (.conclusion // ""), ((try (now - (.completed_at | fromdateiso8601)) catch -1) | floor)] | @tsv' 2>/dev/null)
  [[ -z $run ]] && return 1                                   # no Graphify run (yet, or monthly quota used up)
  IFS=$'\t' read -r status concl age <<< "$run"
  [[ $status != completed ]] && return 1
  # Inline comments post shortly after the check completes; give them GRAPHIFY_SETTLE seconds.
  [[ $age =~ ^[0-9]+$ ]] || return 1
  (( age < GRAPHIFY_SETTLE )) && return 1
  findings=$(gh api "repos/{owner}/{repo}/pulls/$num/comments" --paginate -q "
    .[] | select(.user.login==\"graphify-labs[bot]\" and .commit_id==\"$sha\")
        | ((.body | try capture(\"alt=\\\"(?<s>P[0-9])\\\"\").s catch \"?\")) as \$sev
        | select(\$sev | test(\"^($GRAPHIFY_SEVERITIES)\$\"))
        | \"[\(\$sev)] \(.path):\(.line // .original_line // \"?\") \(.body | gsub(\"<[^>]+>\"; \"\") | gsub(\"&nbsp;\"; \" \") | .[0:900])\"" 2>/dev/null)
  if [[ -z $findings && $concl != failure ]]; then
    board set "$id" pr_open --by bot --field "graphify_seen=$sha" >/dev/null; return 1
  fi
  board set "$id" rework --by bot --field "graphify_seen=$sha" --note "Graphify review of PR #$num (${sha:0:7}, check: $concl) found issues to fix:
${findings:-check concluded '$concl'; see the Graphify review on the PR}" >/dev/null
  log "$id -> rework (Graphify: $(grep -c '^\[P' <<< "$findings") findings)"
  return 0
}

# CI (the PR's required "gate" check, or any other failed check except Graphify) failed on the PR head:
# send the failing log back to the agent as a rework note, once per commit. Returns 0 if sent to rework.
ci_gate() {
  local id=$1 num=$2 sha=$3 seen failed runid logs=""
  [[ -z $sha ]] && return 1
  seen=$(board get "$id" --field ci_seen); [[ $sha == "$seen" ]] && return 1
  failed=$(gh api "repos/{owner}/{repo}/commits/$sha/check-runs" -q '[.check_runs[]
            | select(.status=="completed" and (.conclusion=="failure" or .conclusion=="timed_out") and .name!="Graphify")
            | .name] | unique | join(", ")' 2>/dev/null)
  [[ -z $failed ]] && return 1
  runid=$(gh run list --commit "$sha" --json databaseId,conclusion \
            -q '[.[] | select(.conclusion=="failure")] | first | .databaseId // empty' 2>/dev/null)
  [[ -n $runid ]] && logs=$(gh run view "$runid" --log-failed 2>/dev/null | tail -n 60)
  board set "$id" rework --by bot --field "ci_seen=$sha" --note "CI failed on PR #$num (${sha:0:7}): $failed
${logs:-See the failed checks on the PR.}" >/dev/null
  log "$id -> rework (CI failed: $failed)"
  return 0
}

behind_main() {  # $1 branch. GitHub reports BEHIND only when the ruleset requires up-to-date branches; ask git.
  git show-ref -q --verify "refs/remotes/origin/$1" && ! git merge-base --is-ancestor "origin/$BASE_BRANCH" "origin/$1"
}

sync_prs() {
  local id num row state decision merge latest head seen fb br
  for id in $(board list --status pr_open --ids); do
    num=$(board get "$id" --field pr)
    # '|' and not @tsv: bash's read merges consecutive tabs, so an empty reviewDecision shifted every later field
    # (BEHIND landed in $decision and PRs were never refreshed after a merge).
    row=$(gh pr view "$num" --json state,reviewDecision,mergeStateStatus,latestReviews,headRefOid -q \
      '[.state, (.reviewDecision // ""), (.mergeStateStatus // ""), ([.latestReviews[]? | select(.state=="CHANGES_REQUESTED") | .submittedAt] | last // ""), (.headRefOid // "")] | join("|")' 2>/dev/null) || continue
    IFS='|' read -r state decision merge latest head <<< "$row"
    case $state in
      MERGED) board set "$id" merged --by bot --note "PR #$num merged" >/dev/null
              git branch -D "$(board get "$id" --field branch)" >/dev/null 2>&1
              log "$id merged"; continue ;;
      CLOSED) human "$id" "PR #$num was closed without merging"; continue ;;
    esac
    seen=$(board get "$id" --field review_seen)
    if [[ $decision == CHANGES_REQUESTED && -n $latest && $latest != "$seen" ]]; then
      fb=$( { gh pr view "$num" --json reviews -q '.reviews[] | select(.state=="CHANGES_REQUESTED") | .body' | tail -n 40
              gh api "repos/{owner}/{repo}/pulls/$num/comments" -q '.[] | "\(.path):\(.line // .original_line // "?") \(.body)"' | tail -n 60
            } 2>/dev/null )
      board set "$id" rework --by bot --field "review_seen=$latest" --note "Human review requested changes on PR #$num:
$fb" >/dev/null
      log "$id -> rework (review)"; continue
    fi
    if [[ $GRAPHIFY_REWORK == 1 ]] && graphify_gate "$id" "$num"; then continue; fi
    br=$(board get "$id" --field branch)
    if [[ $merge == BEHIND || $merge == DIRTY ]] || behind_main "$br"; then   # main moved: rebase + re-gate
      board set "$id" ready --by bot --note "bot: PR #$num is behind $BASE_BRANCH (${merge:-not up to date}); rebasing and re-gating" >/dev/null
      log "$id behind $BASE_BRANCH -> re-gate"; continue
    fi
    ci_gate "$id" "$num" "$head" && continue
  done
}

nap() {  # sleep $1 seconds, but wake early when the watcher is disabled
  local i
  for (( i = 0; i < $1; i += 5 )); do [[ -f $WATCHER_OFF ]] && return; sleep 5; done
}

command -v gh >/dev/null || { echo "merge-bot needs the GitHub CLI (gh)"; exit 1; }
[[ -f $WATCHER_OFF ]] && { log "PR watcher is disabled; enable it in the dashboard or delete $WATCHER_OFF"; exit 0; }
if [[ -n $(find "$ALIVE" -mmin -1 2>/dev/null) ]]; then
  log "another merge-bot is running ($(head -n 1 "$ALIVE")); exiting"; exit 0
fi
echo "pid=$$ started=$(date -u +%FT%TZ) worktree=$(pwd)" > "$ALIVE"
( while kill -0 $$ 2>/dev/null; do touch "$ALIVE"; sleep 20; done ) & alive_pid=$!
trap 'kill "$alive_pid" 2>/dev/null; rm -f "$ALIVE"' EXIT
log "merge-bot up; board $BOARD_DIR"
while :; do
  [[ -f $STOP ]] && { log "STOP file present ($(tail -n 1 "$STOP")). Delete $STOP to resume."; exit 0; }
  [[ -f $WATCHER_OFF ]] && { log "PR watcher disabled; exiting"; exit 0; }
  if ! git fetch -q --prune origin; then log "fetch failed; retrying"; nap "$INTERVAL"; continue; fi
  board reap >/dev/null
  verify_main
  id=$(board list --status ready --ids | head -n 1)
  [[ -n $id ]] && process "$id"
  sync_prs
  [[ -n $id ]] || nap "$INTERVAL"
done
