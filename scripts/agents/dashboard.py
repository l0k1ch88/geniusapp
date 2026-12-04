#!/usr/bin/env python3
"""dashboard.py - local web view and controls for the agent task board (stdlib only, Python 3.9+).

    python scripts/agents/dashboard.py [--port 8765] [--host 127.0.0.1] [--board-dir DIR] [--bot-worktree DIR]

Serves dashboard.html plus JSON endpoints built from board.py's own load():
  GET  /api/board               every task with its display group, claim, progress and latest action,
                                the agents a task can be assigned to, and the PR watcher's state
  GET  /api/tasks/<id>          one task with a merged timeline (events.jsonl + the task's activity log)
  POST /api/tasks/<id>/assign   {"agent": "claude-1"}  runs `board.py assign` (same checks as the CLI)
  POST /api/tasks/<id>/start    {"agent": "claude-1"}  pins the task to that agent and starts its agent-loop.sh
                                in its worktree for this one task (ONLY_TASK=<id> MAX_TASKS=1)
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
    """Choices for 'assign': any, each kind, and every agent instance the board has seen or has a worktree."""
    seen = {t.get("claimed_by") for t in tasks} | {t.get("agent") for t in tasks} | set(agent_worktrees())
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


def detail(t, tasks):
    timeline = [{"at": e["at"], "by": e.get("agent") or e.get("by") or "board", "kind": "board",
                 "text": describe_event(e)} for e in read_all_events() if e.get("id") == t["id"] and e.get("at")]
    timeline += t.get("activity") or []
    timeline.sort(key=lambda x: x["at"])  # ISO-8601 UTC strings sort chronologically
    return {**summary(t), "spec": t.get("spec"), "owns": t.get("owns", []), "accept": t.get("accept"),
            "notes": (t.get("notes") or [])[-5:], "timeline": timeline[-TIMELINE_MAX:],
            "start_blocker": board.start_blocker(t, tasks) if t["status"] in board.REASSIGNABLE else None,
            **start_info(t)}


def start_info(t):
    """Runner state of every agent, plus which agent Start would use for a kind or 'any' (or why none)."""
    runners = all_runners()
    if t["status"] not in board.REASSIGNABLE:
        return {"runners": runners, "start_pick": {}}
    picks = {}
    for choice in ("any", "claude", "codex"):
        agent, why = pick_runner(choice, t["id"], runners)
        picks[choice] = {"agent": agent, "why": why}
    return {"runners": runners, "start_pick": picks}


def run_board(*args):
    """Write through the CLI so the dashboard gets exactly the CLI's validation, lock and events."""
    r = subprocess.run([sys.executable, str(BOARD_PY), *args], capture_output=True, text=True,
                       encoding="utf-8", errors="replace", timeout=30)
    return r.returncode, (r.stdout if r.returncode == 0 else r.stderr).strip().removeprefix("board: ")


# ----------------------------------------------------------------------------- processes this page starts
ALIVE_FRESH_S = 90     # merge-bot and agent-loop touch their .alive file every 20 s
START_GRACE_S = 60     # how long a just-spawned script may take to write its first heartbeat
_spawn = {"proc": None, "at": 0.0}   # the PR watcher
_loops = {}                          # agent id -> {"proc", "at", "task"} for loops started from here
_spawn_lock = threading.Lock()
BOT_WORKTREE = None    # set in main()


def worktrees():
    """name -> path of this repo's worktrees; setup.sh names them bot, claude-1, codex-1, ..."""
    r = subprocess.run(["git", "worktree", "list", "--porcelain"], capture_output=True, text=True)
    return {Path(line[9:]).name: line[9:] for line in r.stdout.splitlines() if line.startswith("worktree ")}


def agent_worktrees():
    """Agent instance -> worktree: only the ones setup.sh made, which sit next to the 'bot' worktree.
    Other checkouts (e.g. .claude/worktrees/codex-handoff-...) may have agent-like names but are not agents."""
    wts = worktrees()
    home = Path(wts["bot"]).parent if "bot" in wts else None
    return {name: path for name, path in wts.items()
            if "-" in name and board.AGENT_RE.match(name) and home is not None and Path(path).parent == home}


# Runs in a short-lived python that starts the script and exits at once, so the script's parent is gone.
# Stopping or restarting the dashboard can kill its whole process tree (the desktop app's preview does);
# a loop started directly from here died with it and left its agent session without a runner.
_LAUNCHER = r"""
import os, subprocess, sys
log, cmd = sys.argv[1], sys.argv[2:]
if os.name == "nt":
    base = 0x00000200 | 0x08000000           # CREATE_NEW_PROCESS_GROUP | CREATE_NO_WINDOW
    tries, extra = [base | 0x01000000, base], {}  # first also leave the dashboard's job object, if it allows that
else:
    tries, extra = [0], {"start_new_session": True}
with open(log, "ab") as f:
    for i, flags in enumerate(tries):
        try:
            p = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=f, stderr=subprocess.STDOUT,
                                 creationflags=flags, **extra)
            break
        except OSError:
            if i == len(tries) - 1:
                raise
print(p.pid)
"""


def pid_alive(pid):
    if os.name != "nt":
        try:
            os.kill(pid, 0)
            return True
        except OSError:
            return False
    import ctypes
    k = ctypes.windll.kernel32
    h = k.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return False
    try:
        code = ctypes.c_ulong()
        return bool(k.GetExitCodeProcess(h, ctypes.byref(code))) and code.value == 259  # STILL_ACTIVE
    finally:
        k.CloseHandle(h)


class Detached:
    """A script started through _LAUNCHER: no child of ours, so only its pid is known, not its exit code."""
    def __init__(self, pid):
        self.pid = pid

    def running(self):
        return pid_alive(self.pid)


def spawn(script, args, cwd, log, env=None):
    """Start a board script with Git Bash, detached, appending to log. It outlives the dashboard on purpose."""
    log.parent.mkdir(parents=True, exist_ok=True)
    with log.open("ab") as f:
        f.write(f"\n=== started from the dashboard at {board.iso(board.now())} in {cwd}\n".encode())
    r = subprocess.run([sys.executable, "-c", _LAUNCHER, str(log), find_bash(), str(script), *args], cwd=cwd,
                       env={**os.environ, **(env or {})}, stdin=subprocess.DEVNULL, capture_output=True, text=True,
                       timeout=30, **({"creationflags": subprocess.CREATE_NO_WINDOW} if os.name == "nt" else {}))
    if r.returncode != 0 or not r.stdout.strip().isdigit():
        raise OSError(f"could not start {script}: {(r.stderr or r.stdout).strip()[-300:]}")
    return Detached(int(r.stdout.strip()))


def alive_age(path):
    try:
        return time.time() - path.stat().st_mtime
    except OSError:
        return None


# ----------------------------------------------------------------------------- agent loops (Start button)
def worktree_dirty(wt):
    """First few uncommitted paths in a worktree; empty when clean. A loop refuses to start on a dirty one."""
    out = subprocess.run(["git", "-C", wt, "status", "--porcelain"], capture_output=True, text=True).stdout
    return [line[3:] for line in out.splitlines() if line.strip()][:6]


def all_runners():
    return {a: runner_status(a, wt) for a, wt in agent_worktrees().items()}


def last_claimers(tid):
    """Agents that claimed tid before, most recent first."""
    seen = []
    for e in reversed(read_all_events()):
        a = e.get("agent")
        if e.get("id") == tid and e.get("ev") == "claim" and a and a not in seen:
            seen.append(a)
    return seen


def pick_runner(choice, tid, runners):
    """The agent instance Start uses for choice ('any', 'claude', 'codex' or one instance): (agent, None),
    or (None, why). For a kind it prefers an agent that worked on the task before, then goes by name."""
    if "-" in choice:
        pool = [choice]
    else:
        pool = sorted(a for a in runners if choice == "any" or a.split("-", 1)[0] == choice)
        before = [a for a in last_claimers(tid) if a in pool]
        pool = before + [a for a in pool if a not in before]
    if not pool:
        return None, f"there is no {choice} agent worktree; create one with scripts/agents/setup.sh {choice}-1"
    why = []
    for a in pool:
        r = runners.get(a)
        if r is None:
            why.append(f"{a} has no worktree (create it with scripts/agents/setup.sh {a})")
        elif r["state"] != "idle":
            why.append(f"{a} is busy (its loop is {r['state']})")
        elif r["dirty"]:
            why.append(f"{a}'s worktree has uncommitted changes: {' '.join(r['dirty'])}")
        else:
            return a, None
    return None, "; ".join(why) if len(pool) == 1 else "no idle agent: " + "; ".join(why)


def runner_status(agent, wt=None):
    alive, log = board.BD / "loops" / f"{agent}.alive", board.BD / "logs" / f"loop-{agent}.log"
    age = alive_age(alive)
    mine = _loops.get(agent)
    if age is not None and age < ALIVE_FRESH_S:
        state = "running"
    elif mine and time.time() - mine["at"] < START_GRACE_S and mine["proc"].running():
        state = "starting"
    else:
        state = "idle"
    info = ""
    if state == "running":
        try:
            info = alive.read_text(encoding="utf-8", errors="replace").strip()
        except OSError:
            pass
    return {"state": state, "info": info, "log_path": str(log), "log_tail": tail(log, 15),
            "dirty": worktree_dirty(wt) if wt and state == "idle" else []}


def start_task(tid, choice):
    """Run an agent loop for this one task. choice is the task's agent: one instance, a kind or 'any';
    for a kind or 'any' the dashboard picks an idle instance and the task stays assigned to choice.
    Every refusal says why."""
    if not board.AGENT_RE.match(choice):
        return 400, {"error": f"not an agent: {choice!r}"}
    with _spawn_lock:
        stop, script = board.BD / "STOP", board.BD / "bin" / "agent-loop.sh"
        if stop.exists():
            return 409, {"error": f"STOP file present; fix the cause, then delete {stop}"}
        if not script.exists() or not find_bash():
            return 409, {"error": f"{script} or Git Bash is missing; run scripts/agents/setup.sh"}
        wts = agent_worktrees()
        agent, why = pick_runner(choice, tid, {a: runner_status(a, wt) for a, wt in wts.items()})
        if not agent:
            return 409, {"error": f"cannot start {tid}: {why}"}
        tasks = read_tasks()
        t = next((x for x in tasks if x["id"] == tid), None)
        if t is None:
            return 404, {"error": f"no task {tid}"}
        if t["status"] not in board.REASSIGNABLE:
            return 409, {"error": f"{tid} is {t['status']}; only an unclaimed or idle task can be started"}
        blocker = board.start_blocker(t, tasks)
        if blocker:
            return 409, {"error": f"{tid} cannot start: {blocker}"}
        # Assign first, so only the chosen agent (or kind) can take it meanwhile. A kind or 'any' stays as chosen.
        if t.get("agent") != choice or t["status"] != "todo":
            code, msg = run_board("assign", tid, choice, "--by", "dashboard")
            if code:
                return 409, {"error": msg}
        proc = spawn(script, [agent, agent.split("-", 1)[0]], wts[agent], board.BD / "logs" / f"loop-{agent}.log",
                     env={"ONLY_TASK": tid, "MAX_TASKS": "1"})
        _loops[agent] = {"proc": proc, "at": time.time(), "task": tid}
        return 200, {"status": f"started {agent} on {tid}", "agent": agent}


# ----------------------------------------------------------------------------- PR watcher (merge-bot.sh)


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


def tail(path, n=20):
    try:
        with path.open("rb") as f:
            f.seek(max(0, path.stat().st_size - 16384))
            return f.read().decode("utf-8", "replace").splitlines()[-n:]
    except OSError:
        return []


def watcher_status():
    off, alive, stop, log, script = watcher_paths()
    age = alive_age(alive)
    running = age is not None and age < ALIVE_FRESH_S
    enabled = not off.exists()
    proc = _spawn["proc"]
    if running:
        state = "running" if enabled else "stopping"
    elif proc and time.time() - _spawn["at"] < START_GRACE_S and proc.running():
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
        "stop_path": str(stop),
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
        _spawn["proc"] = spawn(script, [], BOT_WORKTREE, log)  # the installed copy, as from a terminal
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
                tasks = read_tasks()
                task = next((t for t in tasks if t["id"] == tid), None)
                if task is None:
                    return self.send_json(404, {"error": f"no task {tid}"})
                return self.send_json(200, {"generated_at": board.iso(board.now()), "task": detail(task, tasks)})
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
            if path.startswith("/api/tasks/") and path.endswith("/start"):
                tid = unquote(path[len("/api/tasks/"):-len("/start")])
                code, out = start_task(tid, str(body.get("agent", "")))
                return self.send_json(code, out)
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
    BOT_WORKTREE = a.bot_worktree or worktrees().get("bot")
    Handler.allowed_hosts = {f"{h}:{a.port}" for h in ("127.0.0.1", "localhost", "[::1]", a.host)}
    server = ThreadingHTTPServer((a.host, a.port), Handler)
    print(f"dashboard: http://{a.host}:{a.port}/  (board {board.DB}, bot worktree {BOT_WORKTREE or 'not found'})")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
