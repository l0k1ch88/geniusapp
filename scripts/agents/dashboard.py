#!/usr/bin/env python3
"""dashboard.py - read-only web view of the agent task board (stdlib only, Python 3.9+).

    python scripts/agents/dashboard.py [--port 8765] [--host 127.0.0.1] [--board-dir DIR]

Serves dashboard.html plus two JSON endpoints built from board.py's own load():
  GET /api/board        every task with its display group, claim, progress and latest action
  GET /api/tasks/<id>   one task with a merged timeline (events.jsonl + the task's activity log)
It never writes to the board. Progress and activity exist only for tasks run by an agent-loop.sh
that has the `board.py progress` hooks; older tasks show placeholders instead.
"""
import argparse
import json
import os
import sys
from collections import deque
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote

# board.py resolves the board dir (git common dir or $BOARD_DIR) at import, so main() imports it after
# --board-dir is applied. No .pyc next to the scripts: they are copied into the board's bin/ by setup.sh.
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
board = None

HTML = Path(__file__).resolve().parent / "dashboard.html"
EVENTS_TAIL = 5000   # events.jsonl only grows; the timeline needs recent lines only
TIMELINE_MAX = 40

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


def read_tasks():
    # No board.Lock(): save() swaps the file in with os.replace(), so a read sees the old or the new
    # board, never half of one, and a dashboard poll must not hold up an agent's claim.
    return board.load()["tasks"]


def read_events(tid):
    if not board.EVENTS.exists():
        return []
    with board.EVENTS.open(encoding="utf-8", errors="replace") as f:
        lines = deque(f, maxlen=EVENTS_TAIL)
    out = []
    for line in lines:
        try:
            e = json.loads(line)
        except ValueError:
            continue
        if e.get("id") == tid:
            out.append(e)
    return out


def describe_event(e):
    ev = e.get("ev")
    if ev == "claim":
        return f"claimed by {e.get('agent', '?')}"
    if ev == "set":
        return f"status -> {e.get('status', '?')} (by {e.get('by', '?')})"
    if ev == "add":
        return "added to the board"
    return ev or "?"


def summary(t):
    activity = t.get("activity") or []
    return {
        "id": t["id"], "title": t.get("title", ""), "type": t.get("type", "code"),
        "status": t["status"], "group": GROUP_OF.get(t["status"], "unclaimed"),
        "claimed_by": t.get("claimed_by"), "agent_kind": t.get("agent", "any"),
        "attempts": t.get("attempts", 0), "prio": t.get("prio", 5),
        "progress": t.get("progress"), "last_action": activity[-1] if activity else None,
        "lease_until": t.get("lease_until"), "pr": t.get("pr"), "branch": t.get("branch"),
        "deps": t.get("deps", []),
    }


def detail(t):
    timeline = [{"at": e["at"], "by": e.get("agent") or e.get("by") or "board", "kind": "board",
                 "text": describe_event(e)} for e in read_events(t["id"]) if e.get("at")]
    timeline += t.get("activity") or []
    timeline.sort(key=lambda x: x["at"])  # ISO-8601 UTC strings sort chronologically
    return {**summary(t), "spec": t.get("spec"), "owns": t.get("owns", []), "accept": t.get("accept"),
            "notes": (t.get("notes") or [])[-5:], "timeline": timeline[-TIMELINE_MAX:]}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = self.path.split("?", 1)[0]
        try:
            if path in ("/", "/index.html"):
                return self.send(200, HTML.read_bytes(), "text/html; charset=utf-8")
            if path == "/api/board":
                return self.send_json(200, {
                    "generated_at": board.iso(board.now()),
                    "groups": [{"id": g, "label": label} for g, label, _ in GROUPS],
                    "tasks": [summary(t) for t in read_tasks()]})
            if path.startswith("/api/tasks/"):
                tid = unquote(path[len("/api/tasks/"):])
                task = next((t for t in read_tasks() if t["id"] == tid), None)
                if task is None:
                    return self.send_json(404, {"error": f"no task {tid}"})
                return self.send_json(200, {"generated_at": board.iso(board.now()), "task": detail(task)})
            self.send_json(404, {"error": "not found"})
        except (OSError, ValueError) as e:  # board file mid-replace on Windows, or unreadable JSON
            self.send_json(503, {"error": f"board unavailable: {e}"})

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
    p = argparse.ArgumentParser(description="Read-only web dashboard for the agent task board.")
    p.add_argument("--host", default="127.0.0.1", help="bind address (default: localhost only)")
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--board-dir", help="board directory (default: $BOARD_DIR, else <git-common-dir>/agent-board)")
    a = p.parse_args()
    if a.board_dir:
        os.environ["BOARD_DIR"] = a.board_dir
    global board
    import board  # noqa: E402,F811
    server = ThreadingHTTPServer((a.host, a.port), Handler)
    print(f"dashboard: http://{a.host}:{a.port}/  (board {board.DB}, {datetime.now(timezone.utc):%H:%M} UTC)")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
