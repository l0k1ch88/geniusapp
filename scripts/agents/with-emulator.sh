#!/usr/bin/env bash
# with-emulator.sh - run ONE command while holding the shared emulator lock, so two agents (or an agent and the
# merge bot) never install or run instrumented tests on the emulator at the same time.
#
#   bash "$(git rev-parse --git-common-dir)/agent-board/bin/with-emulator.sh" ./gradlew connectedDebugAndroidTest
#   bash .../with-emulator.sh bash -c 'adb -s emulator-5554 install -r app.apk && adb -s emulator-5554 shell am instrument ...'
#
# The lock is a directory on the emulator itself (mkdir is atomic there too), so every process that can reach the
# emulator can take it, including sandboxed agents that cannot write outside their worktree.
# Exit codes: the command's own, or 75 when the emulator stayed busy for EMU_LOCK_WAIT seconds, or 69 when the
# emulator is not connected.
set -uo pipefail
export MSYS_NO_PATHCONV=1                 # Git Bash must not rewrite the device path below
SERIAL=${ANDROID_SERIAL:-emulator-5554}
LOCK=/data/local/tmp/agent-emulator.lock
WAIT=${EMU_LOCK_WAIT:-2700}               # give up after 45 min (a full instrumented run takes a few minutes)
STALE=${EMU_LOCK_STALE:-3600}             # a lock older than 1 h is left over from a crashed run
WHO=${EMU_LOCK_WHO:-${WHO:-$(basename "$PWD")}}

ADB=adb
for a in "${ANDROID_HOME:-}/platform-tools/adb.exe" "${ANDROID_HOME:-}/platform-tools/adb"; do
  [[ -n ${ANDROID_HOME:-} && -x $a ]] && ADB=$a
done
dev() { "$ADB" -s "$SERIAL" shell "$@" 2>/dev/null | tr -d '\r'; }

(( $# )) || { echo "usage: with-emulator.sh <command> [args...]" >&2; exit 64; }
[[ $("$ADB" -s "$SERIAL" get-state 2>/dev/null | tr -d '\r') == device ]] \
  || { echo "with-emulator: $SERIAL is not connected" >&2; exit 69; }

start=$(date +%s); said=0
until [[ $(dev "mkdir $LOCK 2>/dev/null && echo ok") == ok ]]; do
  now=$(dev 'date +%s'); made=$(dev "stat -c %Y $LOCK 2>/dev/null")
  if [[ $now =~ ^[0-9]+$ && $made =~ ^[0-9]+$ ]] && (( now - made > STALE )); then
    echo "with-emulator: removing a stale lock ($(dev "cat $LOCK/owner"))" >&2
    dev "rm -rf $LOCK" >/dev/null; continue
  fi
  (( $(date +%s) - start > WAIT )) && { echo "with-emulator: emulator still busy after ${WAIT}s: $(dev "cat $LOCK/owner")" >&2; exit 75; }
  (( said )) || { echo "with-emulator: waiting for the emulator ($(dev "cat $LOCK/owner"))" >&2; said=1; }
  sleep 10
done
dev "echo '$WHO pid $$ since $(date -u +%FT%TZ)' > $LOCK/owner" >/dev/null
trap 'dev "rm -rf $LOCK" >/dev/null' EXIT
trap 'exit 130' INT TERM

"$@"
