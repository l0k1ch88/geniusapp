#!/usr/bin/env bash
# gate.sh - the single definition of "this change is acceptable".
# The merge bot and CI always run the copy on origin/main, so a branch cannot weaken its own referee.
# Agents run it with --fast as a self-check before handing off.
#
#   bash scripts/gate.sh --fast [--owns .agent/owns.txt]           agent self-check
#   bash scripts/gate.sh --full --branch B --owns F --instrumented auto   merge bot (instrumented only if the emulator is up)
#   bash scripts/gate.sh --full --branch "$HEAD_REF"               CI
#   bash scripts/gate.sh --main                                     verify main itself
#
# Exit: 0 pass | 1 build/test/lint failure (agent can fix) | 2 policy violation (a human decides)
set -uo pipefail

MODE=full; BRANCH=$(git rev-parse --abbrev-ref HEAD); OWNS=""; INSTR=no
while (($#)); do
  case $1 in
    --fast) MODE=fast ;; --full) MODE=full ;; --main) MODE=main ;;
    --branch) BRANCH=$2; shift ;;
    --owns) OWNS=$2; shift ;;
    --instrumented) INSTR=$2; shift ;;       # yes | no | auto
    *) echo "gate: unknown argument $1"; exit 2 ;;
  esac
  shift
done

# ---- project knobs: edit these on main (agents cannot) -------------------------------------
# Local JAVA_HOME/ANDROID_HOME/ANDROID_SERIAL. Read from origin/main, never from the branch under test, so a branch
# cannot run its own shell code here (the gate itself is also always main's copy). No-op in CI: the paths don't exist.
_env=$(git show origin/main:scripts/agents/env.sh 2>/dev/null) && eval "$_env"
VARIANT=${VARIANT:-Debug}
EXTRA_TASKS=${EXTRA_TASKS:-}                     # extra Gradle tasks, e.g. detekt once it is added
MAX_LINES=${MAX_LINES:-800}                      # bigger agent diffs must be split
INSTR_TASK=${INSTR_TASK:-connected${VARIANT}AndroidTest}   # runs on $ANDROID_SERIAL (the emulator; see env.sh)
# Changes here trigger instrumented tests in auto mode (RenderAndExportTest / CoreWorkflowUiTest cover these areas).
INSTR_PATHS='/src/androidTest/|/versecards/(render|export|video)/|AndroidManifest\.xml|/res/xml/'
PROTECTED='^(scripts/gate\.sh|scripts/agents/|\.github/|\.githooks/|gradle/wrapper/|\.claude/|\.codex/|(.*/)?(AGENTS|CLAUDE)\.md$|(.*/)?(lint|detekt)-baseline\.xml$)'
# ---------------------------------------------------------------------------------------------

fail()   { echo "GATE FAIL: $*"; exit 1; }
policy() { echo "POLICY: $*"; exit 2; }

BASE=$(git merge-base HEAD origin/main) || policy "no merge-base with origin/main (run git fetch)"
CHANGED=$(git diff --name-only "$BASE" HEAD)

if [[ $MODE != main && $BRANCH == agent/* ]]; then
  hits=$(grep -E "$PROTECTED" <<< "$CHANGED") && policy "agent branch changes protected files: $(echo $hits)"
  hits=$(git diff --diff-filter=D --name-only "$BASE" HEAD | grep -E '/src/(test|androidTest)/') \
    && policy "agent branch deletes test files: $(echo $hits)"
  hits=$(git diff -U0 "$BASE" HEAD -- '*/src/test/*' '*/src/androidTest/*' | grep -E '^\+.*@(Ignore|Disabled)\b') \
    && policy "agent branch adds @Ignore/@Disabled: $hits"
  lines=$(git diff --numstat "$BASE" HEAD | awk '{a += $1; d += $2} END {print a + d + 0}')
  (( lines <= MAX_LINES )) || policy "diff is $lines lines (> $MAX_LINES); split the task"
  if [[ -n $OWNS ]]; then
    mapfile -t pats < <(tr -d '\r' < "$OWNS")
    bad=""
    while IFS= read -r f; do
      [[ -z $f ]] && continue
      ok=0
      for p in "${pats[@]}"; do [[ -n $p && $f == $p ]] && { ok=1; break; }; done   # unquoted $p = glob; * spans /
      (( ok )) || bad+="$f "
    done <<< "$CHANGED"
    [[ -z $bad ]] || policy "files outside the task's owns list: $bad"
  fi
fi

G=./gradlew; [[ -x $G ]] || G="sh ./gradlew"
RUN_INSTR=0
case $MODE in
  fast) TASKS=("test${VARIANT}UnitTest" "lint${VARIANT}") ;;
  *)    TASKS=("assemble${VARIANT}" "test${VARIANT}UnitTest" "lint${VARIANT}") ;;
esac
[[ -n $EXTRA_TASKS ]] && read -r -a extra <<< "$EXTRA_TASKS" && TASKS+=("${extra[@]}")
if [[ $INSTR == yes ]] || { [[ $INSTR == auto ]] && grep -qE "$INSTR_PATHS" <<< "$CHANGED"; }; then
  ADB=adb; [[ -n ${ANDROID_HOME:-} && -x $ANDROID_HOME/platform-tools/adb.exe ]] && ADB=$ANDROID_HOME/platform-tools/adb.exe
  [[ -n ${ANDROID_HOME:-} && -x $ANDROID_HOME/platform-tools/adb ]] && ADB=$ANDROID_HOME/platform-tools/adb
  state=$("$ADB" -s "${ANDROID_SERIAL:-emulator-5554}" get-state 2>/dev/null | tr -d '\r')
  if [[ $state == device ]]; then
    RUN_INSTR=1
  elif [[ $INSTR == yes ]]; then
    fail "instrumented tests requested but ${ANDROID_SERIAL:-emulator-5554} is not connected"
  else
    echo "GATE WARNING: instrumented tests SKIPPED: ${ANDROID_SERIAL:-emulator-5554} is not running (boot it: see HANDOFF.md)"
  fi
fi

echo "gate: mode=$MODE branch=$BRANCH base=${BASE:0:9} changed=$(grep -c . <<< "$CHANGED") tasks=${TASKS[*]}$( (( RUN_INSTR )) && echo " +$INSTR_TASK")"
$G "${TASKS[@]}" --continue --console=plain || fail "gradle ${TASKS[*]}"
if (( RUN_INSTR )); then
  # The emulator is shared with the agents: hold its lock (main's copy of the script, like env.sh above).
  _lock=$(mktemp) && git show origin/main:scripts/agents/with-emulator.sh > "$_lock" 2>/dev/null     || fail "scripts/agents/with-emulator.sh is missing on origin/main"
  EMU_LOCK_WHO="gate:$BRANCH" bash "$_lock" $G "$INSTR_TASK" --console=plain; rc=$?; rm -f "$_lock"
  (( rc == 0 )) || fail "$INSTR_TASK (exit $rc; 75 = emulator busy, 69 = emulator not connected)"
fi
echo "GATE PASS"
