#!/usr/bin/env python3
"""dashboard.py - local web view and controls for the agent task board (stdlib only, Python 3.9+).

    python scripts/agents/dashboard.py [--port 8765] [--host 127.0.0.1] [--board-dir DIR] [--bot-worktree DIR]

Serves dashboard.html plus JSON endpoints built from board.py's own load():
  GET  /api/board               every task with its display group, claim, progress and latest action,
                                the agents a task can be assigned to, and the PR watcher's state
  GET  /api/tasks/<id>          one task with a merged timeline (events.jsonl + the task's activity log)
  POST /api/tasks/<id>/assign   {"agent": "claude-1"}  runs `board.py assign` (same checks as the CLI)
  POST /api/watcher             {"enabled": true|false} starts merge-bot.sh / asks it to stop gracefully
Writes go through board.py or the watcher's files only. Every request must come to a localhost Host name, and
every POST must carry the per-run token embedded in the page, so other web pages cannot drive it.
"""
import argparse
import json
import os
import secrets
import shutil
import subprocess
import sys
import threading
import time
from collections import deque
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote

# board.py resolves the board dir (git common dir or $BOARD_DIR) at import, so main() imports it after
# --board-dir is applied. No .pyc next to the scripts: they are copied into the board's bin/ by setup.sh.
sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
board = None

HTML = HERE / "dashboard.html"
BOARD_PY = HERE / "board.py"
TOKEN = secrets.token_urlsafe(24)   # per run; embedded in the page, required on every POST
EVENTS_TAIL = 5000                  # events.jsonl only grows; the timeline needs recent lines only
TIMELINE_MAX = 40
MAX_BODY = 4096

# Display groups, in board order. Every status in board.STATUSES lands in exactly one.
GROUPS = [
    ("unclaimed", "Unclaimed", {"todo"}),
    ("claimed", "Claimed, waiting", {"rework", "paused"}),
    ("active", "In progress", {"claimed"}),
    ("review", "In review", {"ready", "verifying", "pr_open"}),
    ("blocked", "Needs human", {"needs_human"}),
    ("finished", "Finished", {"merged", "done", "cancelled"}),
]
GROUP_OF = {s: g for g, _, statuses in GROUPS for s in statuses}


# ----------------------------------------------------------------------------- board data
def read_tasks():
    # No board.Lock(): save() swaps the file in with os.replace(), so a read sees the old or the new
    # board, never half of one, and a dashboard poll must not hold up an agent's claim.
    return board.load()["tasks"]


def read_all_events():
    if not board.EVENTS.exists():
        return []
    with board.EVENTS.open(encoding="utf-8", errors="replace") as f:
        lines = deque(f, maxlen=EVENTS_TAIL)
    out = []
    for line in lines:
        try:
            out.append(json.loads(line))
        except ValueError:
            continue
    return out


def describe_event(e):
    ev = e.get("ev")
    if ev == "claim":
        return f"claimed by {e.get('agent', '?')}"
    if ev == "set":
        return f"status -> {e.get('status', '?')} (by {e.get('by', '?')})"
    if ev == "assign":
        return f"assigned to {e.get('agent', '?')} (by {e.get('by', '?')})"
    if ev == "add":
        return "added to the board"
    return ev or "?"


def known_agents(tasks):
    """Choices for 'assign': any, each kind, and every agent instance the board has actually seen."""
    seen = {t.get("claimed_by") for t in tasks} | {t.get("agent") for t in tasks}
    seen |= {e.get("agent") for e in read_all_events() if e.get("ev") == "claim"}
    instances = sorted(x for x in seen if x and "-" in x and board.AGENT_RE.match(x))
    return ["any", "claude", "codex", *instances]


def summary(t):
    activity = t.get("activity") or []
    return {
        "id": t["id"], "title": t.get("title", ""), "type": t.get("type", "code"),
        "status": t["status"], "group": GROUP_OF.get(t["status"], "unclaimed"),
        "claimed_by": t.get("claimed_by"), "agent_kind": t.get("agent", "any"),
        "assignable": t["status"] in board.REASSIGNABLE,
        "attempts": t.get("attempts", 0), "prio": t.get("prio", 5),
        "progress": t.get("progress"), "last_action": activity[-1] if activity else None,
        "lease_until": t.get("lease_until"), "pr": t.get("pr"), "branch": t.get("branch"),
        "deps": t.get("deps", []),
    }


def detail(t):
    timeline = [{"at": e["at"], "by": e.get("agent") or e.get("by") or "board", "kind": "board",
                 "text": describe_event(e)} for e in read_all_events() if e.get("id") == t["id"] and e.get("at")]
    timeline += t.get("activity") or []
    timeline.sort(key=lambda x: x["at"])  # ISO-8601 UTC strings sort chronologically
    return {**summary(t), "spec": t.get("spec"), "owns": t.get("owns", []), "accept": t.get("accept"),
            "notes": (t.get("notes") or [])[-5:], "timeline": timeline[-TIMELINE_MAX:]}


def run_board(*args):
    """Write through the CLI so the dashboard gets exactly the CLI's validation, lock and events."""
    r = subprocess.run([sys.executable, str(BOARD_PY), *args], capture_output=True, text=True,
                       encoding="utf-8", errors="replace", timeout=30)
    return r.returncode, (r.stdout if r.returncode == 0 else r.stderr).strip().removeprefix("board: ")


# ----------------------------------------------------------------------------- PR watcher (merge-bot.sh)
ALIVE_FRESH_S = 90     # merge-bot touches watcher.alive every 20 s
START_GRACE_S = 60     # how long a just-spawned bot may take to write its first heartbeat
_spawn = {"proc": None, "at": 0.0}
_spawn_lock = threading.Lock()
BOT_WORKTREE = None    # set in main()


def watcher_paths():
    bd = board.BD
    return bd / "watcher.off", bd / "watcher.alive", bd / "STOP", bd / "logs" / "watcher.log", bd / "bin" / "merge-bot.sh"


def find_bash():
    """Git Bash, never WSL's bash.exe (which the Windows PATH often finds first)."""
    if os.environ.get("BOARD_BASH"):
        return os.environ["BOARD_BASH"]
    if os.name == "nt":
        for root in (os.environ.get("ProgramFiles"), os.environ.get("ProgramW6432"), r"C:\Program Files"):
            if root and Path(root, "Git", "bin", "bash.exe").exists():
                return str(Path(root, "Git", "bin", "bash.exe"))
        return None
    return shutil.which("bash")


def find_bot_worktree():
    """The worktree setup.sh made for the bot: <...>-wt/bot."""
    r = subprocess.run(["git", "worktree", "list", "--porcelain"], capture_output=True, text=True)
    for line in r.stdout.splitlines():
        if line.startswith("worktree ") and Path(line[9:]).name == "bot":
            return line[9:]
    return None


def tail(path, n=20):
    try:
        with path.open("rb") as f:
            f.seek(max(0, path.stat().st_size - 16384))
            return f.read().decode("utf-8", "replace").splitlines()[-n:]
    except OSError:
        return []


def watcher_status():
    off, alive, stop, log, script = watcher_paths()
    age = time.time() - alive.stat().st_mtime if alive.exists() else None
    running = age is not None and age < ALIVE_FRESH_S
    enabled = not off.exists()
    proc = _spawn["proc"]
    exit_code = proc.poll() if proc else None
    if running:
        state = "running" if enabled else "stopping"
    elif proc and exit_code is None and time.time() - _spawn["at"] < START_GRACE_S:
        state = "starting"
    else:
        state = "stopped"
    problem = None
    if not script.exists():
        problem = f"{script} is missing; run scripts/agents/setup.sh"
    elif not find_bash():
        problem = "Git Bash not found; set BOARD_BASH to bash.exe"
    elif not BOT_WORKTREE:
        problem = "no 'bot' worktree found; run scripts/agents/setup.sh"
    info = ""
    if alive.exists():
        try:
            info = alive.read_text(encoding="utf-8", errors="replace").strip()
        except OSError:
            pass
    return {
        "state": state, "enabled": enabled,
        "last_seen": board.iso(datetime.fromtimestamp(time.time() - age, timezone.utc)) if age is not None else None,
        "info": info, "stop": stop.read_text(encoding="utf-8", errors="replace").strip()[:500] if stop.exists() else None,
        "stop_path": str(stop), "exit_code": exit_code if state == "stopped" else None,
        "problem": problem, "log_path": str(log), "log_tail": tail(log),
    }


def set_watcher(enabled):
    off, _, stop, log, script = watcher_paths()
    with _spawn_lock:
        if not enabled:
            off.write_text(f"disabled from the dashboard at {board.iso(board.now())}\n", encoding="utf-8")
            return 200, watcher_status()
        if stop.exists():  # the circuit breaker is a human's call: show it, never clear it from here
            return 409, {"error": f"STOP file present; fix the cause, then delete {stop}"}
        off.unlink(missing_ok=True)
        st = watcher_status()
        if st["state"] in ("running", "starting"):
            return 200, st
        if st["problem"]:
            return 409, {"error": st["problem"]}
        log.parent.mkdir(parents=True, exist_ok=True)
        with log.open("ab") as f:
            f.write(f"\n=== started from the dashboard at {board.iso(board.now())} in {BOT_WORKTREE}\n".encode())
            f.flush()
            detach = ({"creationflags": subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW}
                      if os.name == "nt" else {"start_new_session": True})
            # Outlives the dashboard on purpose. Runs the installed copy, like a bot started from a terminal.
            _spawn["proc"] = subprocess.Popen([find_bash(), str(script)], cwd=BOT_WORKTREE, stdin=subprocess.DEVNULL,
                                              stdout=f, stderr=subprocess.STDOUT, **detach)
        _spawn["at"] = time.time()
        return 200, watcher_status()


# ----------------------------------------------------------------------------- HTTP
class Handler(BaseHTTPRequestHandler):
    allowed_hosts = set()

    def trusted(self, write=False):
        # Host check stops DNS rebinding; the token (custom header = CORS preflight we never answer) stops CSRF.
        if self.headers.get("Host", "") not in self.allowed_hosts:
            self.send_json(403, {"error": "unexpected Host header"})
            return False
        if write and not secrets.compare_digest(self.headers.get("X-Board-Token", ""), TOKEN):
            self.send_json(403, {"error": "missing or wrong token; reload the page"})
            return False
        return True

    def do_GET(self):
        if not self.trusted():
            return
        path = self.path.split("?", 1)[0]
        try:
            if path in ("/", "/index.html"):
                page = HTML.read_text(encoding="utf-8").replace("__BOARD_TOKEN__", TOKEN)
                return self.send(200, page.encode("utf-8"), "text/html; charset=utf-8")
            if path == "/api/board":
                tasks = read_tasks()
                return self.send_json(200, {
                    "generated_at": board.iso(board.now()),
                    "groups": [{"id": g, "label": label} for g, label, _ in GROUPS],
                    "agents": known_agents(tasks), "watcher": watcher_status(),
                    "tasks": [summary(t) for t in tasks]})
            if path.startswith("/api/tasks/"):
                tid = unquote(path[len("/api/tasks/"):])
                task = next((t for t in read_tasks() if t["id"] == tid), None)
                if task is None:
                    return self.send_json(404, {"error": f"no task {tid}"})
                return self.send_json(200, {"generated_at": board.iso(board.now()), "task": detail(task)})
            self.send_json(404, {"error": "not found"})
        except (OSError, ValueError) as e:  # board file mid-replace on Windows, or unreadable JSON
            self.send_json(503, {"error": f"board unavailable: {e}"})

    def do_POST(self):
        if not self.trusted(write=True):
            return
        path = self.path.split("?", 1)[0]
        try:
            length = int(self.headers.get("Content-Length") or 0)
            if length > MAX_BODY:
                return self.send_json(413, {"error": "request too large"})
            body = json.loads(self.rfile.read(length) or b"{}")
            if path.startswith("/api/tasks/") and path.endswith("/assign"):
                tid = unquote(path[len("/api/tasks/"):-len("/assign")])
                code, msg = run_board("assign", tid, str(body.get("agent", "")), "--by", "dashboard")
                return self.send_json(200 if code == 0 else 409, {"status": msg} if code == 0 else {"error": msg})
            if path == "/api/watcher":
                code, out = set_watcher(bool(body.get("enabled")))
                return self.send_json(code, out)
            self.send_json(404, {"error": "not found"})
        except (OSError, ValueError, subprocess.SubprocessError) as e:
            self.send_json(500, {"error": str(e)})

    def send_json(self, code, obj):
        self.send(code, json.dumps(obj, ensure_ascii=False).encode("utf-8"), "application/json; charset=utf-8")

    def send(self, code, body, ctype):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):  # polling every few seconds would flood the terminal
        pass


def main():
    p = argparse.ArgumentParser(description="Local web dashboard for the agent task board.")
    p.add_argument("--host", default="127.0.0.1", help="bind address (default: localhost only)")
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--board-dir", help="board directory (default: $BOARD_DIR, else <git-common-dir>/agent-board)")
    p.add_argument("--bot-worktree", help="worktree the PR watcher runs in (default: the worktree named 'bot')")
    a = p.parse_args()
    if a.board_dir:
        os.environ["BOARD_DIR"] = a.board_dir  # also inherited by a merge-bot started from here
    global board, BOT_WORKTREE
    import board  # noqa: E402,F811
    BOT_WORKTREE = a.bot_worktree or find_bot_worktree()
    Handler.allowed_hosts = {f"{h}:{a.port}" for h in ("127.0.0.1", "localhost", "[::1]", a.host)}
    server = ThreadingHTTPServer((a.host, a.port), Handler)
    print(f"dashboard: http://{a.host}:{a.port}/  (board {board.DB}, bot worktree {BOT_WORKTREE or 'not found'})")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
