# common.sh - shared helpers for setup.sh, agent-loop.sh and merge-bot.sh (sourced, not run).
# Works in Git Bash on Windows, WSL, Linux and macOS.

# Subscription auth only. If either key is set, the CLIs may bill the API instead of your plan.
unset ANTHROPIC_API_KEY OPENAI_API_KEY CODEX_API_KEY

if python3 -c 'import sys' >/dev/null 2>&1; then PY=python3; else PY=python; fi  # Windows has a python3 Store stub
_abs() { (cd "$1" && { pwd -W 2>/dev/null || pwd; }); }                       # pwd -W: C:/... form for Windows Python

COMMON=$(_abs "$(git rev-parse --git-common-dir)")
export BOARD_DIR=${BOARD_DIR:-$COMMON/agent-board}
BIN=$BOARD_DIR/bin            # installed copies of these scripts; a branch can't change the tools mid-run
STOP=$BOARD_DIR/STOP          # circuit breaker: if this file exists, every loop exits at its next check
_here=$(dirname "${BASH_SOURCE[0]}")
[[ -f $_here/env.sh ]] && source "$_here/env.sh"   # local toolchain (JAVA_HOME, ANDROID_HOME, ...)

board() {  # keeps board.py's exit code (claim exits 3 when nothing is claimable) without relying on pipefail
  local out rc
  out=$("$PY" "$BIN/board.py" "$@"); rc=$?
  [[ -n $out ]] && printf '%s\n' "${out//$'\r'/}"
  return $rc
}
log()   { printf '%s [%s] %s\n' "$(date +%H:%M:%S)" "${WHO:-?}" "$*"; }

# Always run the gate as it exists on origin/main: a branch must never be able to weaken its own referee.
gate() {
  local g rc
  g=$(mktemp)
  if ! git show origin/main:scripts/gate.sh > "$g" 2>/dev/null || [[ ! -s $g ]]; then
    rm -f "$g"; echo "POLICY: scripts/gate.sh is missing on origin/main; refusing to treat this as a pass"; return 2
  fi
  bash "$g" "$@"; rc=$?
  rm -f "$g"
  return $rc
}
