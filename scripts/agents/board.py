#!/usr/bin/env python3
"""board.py - shared task-claim board for parallel coding agents (stdlib only, Python 3.9+).

The board lives in <git-common-dir>/agent-board/, so every worktree of the repo sees the
same file and it is never committed. Every read-modify-write happens under a mkdir() mutex
(mkdir is atomic on NTFS, APFS and ext4) and the new file is swapped in with os.replace(),
so two agents can never claim the same task and a crash never leaves a half-written board.

Lifecycle of a code task:
  todo -> claimed -> ready -> verifying -> pr_open -> merged
  claimed | verifying | pr_open -> rework   (same agent picks it up again; capped by MAX_ATTEMPTS)
  claimed -> paused                         (usage limit hit; same agent resumes it later)
  anything -> needs_human                   (conflict, policy violation, cap reached, lease expired)
Review tasks: todo -> claimed -> done

While a task is claimed, `progress` records what the agent reports (dashboard.py shows it):
  progress  {pct_done, left, at, by}  the agent's own estimate, from its .agent/PROGRESS file; reset on claim
  activity  [{at, by, kind, text}]    recent runner steps and agent commands/edits, newest last, capped

Run `python board.py -h` for commands.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path

STATUSES = {"todo", "claimed", "ready", "verifying", "pr_open", "rework", "paused",
            "needs_human", "merged", "done", "cancelled"}
# A task in one of these states still holds its owned paths: nothing overlapping may start.
HOLDS_PATHS = {"claimed", "ready", "verifying", "pr_open", "rework", "paused", "needs_human"}
# Statuses an agent runner may set on a task it holds. Everything else is bot or human only.
AGENT_MAY_SET = {"ready", "rework", "paused", "needs_human", "done", "todo"}
# Who may claim a task: any agent, one kind, or one agent instance (an agent-loop id such as claude-1).
AGENT_RE = re.compile(r"^(any|claude|codex|(claude|codex)-[A-Za-z0-9_.-]{1,32})$")
# A human may (re)assign a task only while no agent is running it; non-todo ones go back to todo.
REASSIGNABLE = {"todo", "rework", "paused", "needs_human"}
LEASE_MIN = int(os.environ.get("BOARD_LEASE_MIN", "60"))
MAX_ATTEMPTS = int(os.environ.get("BOARD_MAX_ATTEMPTS", "3"))
MAX_NOTES, MAX_NOTE_CHARS = 25, 6000
MAX_ACTIVITY, MAX_ACTIVITY_CHARS = 40, 300

if hasattr(sys.stdout, "reconfigure"):
    # bash on Windows must never see \r. UTF-8 because notes carry arrows, Cyrillic and emoji: with the Windows
    # console code page (e.g. cp1251) printing them raised UnicodeEncodeError and PR bodies lost their notes.
    sys.stdout.reconfigure(newline="\n", encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")


def die(msg, code=1):
    print(f"board: {msg}", file=sys.stderr)
    sys.exit(code)


def board_dir() -> Path:
    d = os.environ.get("BOARD_DIR")
    if not d:
        r = subprocess.run(["git", "rev-parse", "--git-common-dir"], capture_output=True, text=True)
        if r.returncode:
            die("not inside a git repository and BOARD_DIR is unset")
        d = os.path.join(os.path.abspath(r.stdout.strip()), "agent-board")
    p = Path(d)
    p.mkdir(parents=True, exist_ok=True)
    return p


BD = board_dir()
DB, LOCK, EVENTS = BD / "tasks.json", BD / ".lock", BD / "events.jsonl"


def now():
    return datetime.now(timezone.utc)


def iso(t):
    return t.isoformat(timespec="seconds")


class Lock:
    """mkdir-based mutex. A lock older than 30 s is stale (operations take milliseconds)."""

    def __enter__(self):
        deadline = time.time() + 20
        while True:
            try:
                os.mkdir(LOCK)
                return self
            except FileExistsError:
                try:
                    if time.time() - LOCK.stat().st_mtime > 30:
                        os.rmdir(LOCK)
                        continue
                except (FileNotFoundError, OSError):
                    continue
                if time.time() > deadline:
                    die(f"lock timeout ({LOCK}); remove it if no board command is running", 6)
                time.sleep(0.05)

    def __exit__(self, *_):
        try:
            os.rmdir(LOCK)
        except FileNotFoundError:
            pass


def load():
    if not DB.exists():
        return {"version": 1, "tasks": []}
    return json.loads(DB.read_text(encoding="utf-8"))


def save(db):
    tmp = DB.with_suffix(".tmp")
    tmp.write_text(json.dumps(db, indent=2) + "\n", encoding="utf-8")
    for i in range(50):  # Windows: antivirus or an editor may briefly hold the target open
        try:
            os.replace(tmp, DB)
            return
        except PermissionError:
            time.sleep(0.1)
    die("could not replace tasks.json (file locked by another program?)")


def event(kind, **kw):
    with EVENTS.open("a", encoding="utf-8") as f:
        f.write(json.dumps({"at": iso(now()), "ev": kind, **kw}) + "\n")


def find(db, tid):
    for t in db["tasks"]:
        if t["id"] == tid:
            return t
    die(f"no task {tid}", 4)


def add_note(t, by, text):
    notes = t.setdefault("notes", [])
    notes.append({"at": iso(now()), "by": by, "text": text[:MAX_NOTE_CHARS]})
    del notes[:-MAX_NOTES]


def literal_prefix(glob):
    for i, c in enumerate(glob):
        if c in "*?[":
            return glob[:i]
    return glob


def overlaps(a, b):
    """Conservative: two glob lists overlap if any literal prefixes nest. '**' overlaps everything."""
    for x in a:
        for y in b:
            px, py = literal_prefix(x), literal_prefix(y)
            if px.startswith(py) or py.startswith(px):
                return True
    return False


def parse_value(v):
    return int(v) if v.isdigit() else v


# ----------------------------------------------------------------------------- commands
def cmd_init(a):
    with Lock():
        if not DB.exists():
            save(load())
    print(DB)


def cmd_add(a):
    with Lock():
        db = load()
        if any(t["id"] == a.id for t in db["tasks"]):
            die(f"{a.id} already exists", 5)
        if a.type == "code" and not a.owns:
            die("code tasks need --owns (globs of the paths this task may change)")
        known = {t["id"] for t in db["tasks"]}
        for d in a.deps:
            if d not in known:
                print(f"board: warning: dependency {d} does not exist yet", file=sys.stderr)
        t = {"id": a.id, "title": a.title, "type": a.type, "agent": a.agent, "prio": a.prio,
             "spec": a.spec, "owns": a.owns, "deps": a.deps, "accept": a.accept,
             "status": "todo", "attempts": 0, "claimed_by": None, "lease_until": None,
             "branch": None, "notes": []}
        if a.target:
            t["target_branch"] = a.target
        if a.pr:
            t["pr"] = a.pr
        db["tasks"].append(t)
        save(db)
        event("add", id=a.id)
    print(a.id)


def start_blocker(t, tasks):
    """Why a todo task cannot start now (unmerged deps, or owned paths held by another task), or None.
    Shared by `claim` and the dashboard's Start button so the two can never disagree."""
    by_id = {x["id"]: x for x in tasks}
    unmerged = [d for d in t.get("deps", []) if by_id.get(d, {}).get("status") != "merged"]
    if unmerged:
        return f"waiting for {', '.join(unmerged)} to be merged"
    for h in tasks:
        if h["id"] != t["id"] and h["status"] in HOLDS_PATHS and overlaps(t.get("owns", []), h.get("owns", [])):
            return f"its owned paths overlap {h['id']} ({h['status']})"
    return None


def cmd_claim(a):
    """Atomically pick the best claimable task for this agent (or only --only). Prints its id; exit 3 if none."""
    with Lock():
        db = load()

        def eligible(t):
            if a.only and t["id"] != a.only:
                return False
            if t["status"] in ("rework", "paused"):
                return t.get("claimed_by") == a.agent  # resumes go back to the same agent
            if t["status"] != "todo" or t.get("agent", "any") not in ("any", a.kind, a.agent):
                return False
            return start_blocker(t, db["tasks"]) is None

        cands = sorted((t for t in db["tasks"] if eligible(t)),
                       key=lambda t: (t["status"] == "todo", t.get("prio", 5), t["id"]))
        if not cands:
            if a.only:  # say why, so a runner started for one task can log it
                t = next((x for x in db["tasks"] if x["id"] == a.only), None)
                why = ("no such task" if t is None else
                       f"status is {t['status']}" if t["status"] not in ("todo", "rework", "paused") else
                       f"it is for {t.get('agent', 'any')}" if t["status"] == "todo" and
                       t.get("agent", "any") not in ("any", a.kind, a.agent) else
                       f"held by {t.get('claimed_by')}" if t["status"] != "todo" else
                       start_blocker(t, db["tasks"]) or "not eligible")
                print(f"board: {a.only} cannot be claimed by {a.agent}: {why}", file=sys.stderr)
            sys.exit(3)
        t = cands[0]
        t["status"] = "claimed"
        t["claimed_by"] = a.agent
        t["lease_until"] = iso(now() + timedelta(minutes=LEASE_MIN))
        t["progress"] = None  # an estimate from a previous attempt would be stale
        if not t.get("branch") and t.get("type", "code") == "code":
            t["branch"] = f"agent/{a.kind}/{t['id']}"  # kept across rework and re-claims
        save(db)
        event("claim", id=t["id"], agent=a.agent)
    print(t["id"])


def cmd_assign(a):
    """Choose who works on a task: 'any', a kind, or one instance. Requeues an idle held task as todo."""
    if not AGENT_RE.match(a.to):
        die(f"agent must be any, claude, codex or an instance like claude-1; got {a.to!r}")
    with Lock():
        db = load()
        t = find(db, a.id)
        status = t["status"]
        if status not in REASSIGNABLE:
            die(f"{a.id} is {status}; only {sorted(REASSIGNABLE)} tasks can be reassigned", 4)
        prev = t.get("agent", "any")
        t["agent"] = a.to
        note = f"assigned to {a.to} (was {prev})"
        if status != "todo":  # held but idle: release it so the chosen agent can claim it; branch is kept
            t["status"], t["claimed_by"], t["lease_until"] = "todo", None, None
            note += f"; requeued from {status}"
        add_note(t, a.by, note)
        save(db)
        event("assign", id=a.id, agent=a.to, by=a.by)
    print(t["status"])


def cmd_heartbeat(a):
    with Lock():
        db = load()
        t = find(db, a.id)
        if t["status"] != "claimed" or t.get("claimed_by") != a.agent:
            die(f"{a.id} is not claimed by {a.agent}", 4)
        t["lease_until"] = iso(now() + timedelta(minutes=LEASE_MIN))
        save(db)


def parse_progress_file(path):
    """Read an agent's .agent/PROGRESS file: 'done: <0-100>' and 'left: <text>' lines. Bad values are dropped."""
    out = {}
    try:
        text = Path(path).read_text(encoding="utf-8", errors="replace")
    except OSError:
        return out
    for line in text.splitlines():
        key, _, val = line.partition(":")
        key, val = key.strip().lower(), val.strip()
        if key == "done" and val.rstrip("%").strip().isdigit():
            out["pct_done"] = max(0, min(100, int(val.rstrip("%").strip())))
        elif key == "left" and val:
            out["left"] = val[:MAX_ACTIVITY_CHARS]
    return out


def hook_action(raw):
    """Turn a Claude Code PreToolUse hook payload (JSON on stdin) into one activity line, or None."""
    try:
        payload = json.loads(raw or "{}")
    except ValueError:
        return None
    tool, inp = payload.get("tool_name", ""), payload.get("tool_input") or {}
    if tool == "Bash" and inp.get("command"):
        return "cmd", "$ " + " ".join(str(inp["command"]).split())
    if inp.get("file_path"):
        return "edit", f"{tool.lower()} {inp['file_path']}"
    return None


def cmd_progress(a):
    """Record live progress for a claimed task. Called by the runner, never by the LLM itself."""
    actions = []
    if a.action:
        actions.append(("runner", a.action))
    if a.hook:
        h = hook_action(sys.stdin.buffer.read().decode("utf-8", "replace"))  # not the console code page
        if h:
            actions.append(h)
    report = parse_progress_file(a.from_file) if a.from_file else {}
    if a.pct_done is not None:
        report["pct_done"] = max(0, min(100, a.pct_done))
    if a.left:
        report["left"] = a.left[:MAX_ACTIVITY_CHARS]
    if not actions and not report:
        return
    with Lock():
        db = load()
        t = find(db, a.id)
        if t["status"] != "claimed" or t.get("claimed_by") != a.agent:
            die(f"{a.id} is not claimed by {a.agent}", 4)
        stamp = iso(now())
        if report:
            t["progress"] = {**(t.get("progress") or {}), **report, "at": stamp, "by": a.agent}
        log = t.setdefault("activity", [])
        for kind, text in actions:
            log.append({"at": stamp, "by": a.agent, "kind": kind, "text": text[:MAX_ACTIVITY_CHARS]})
        del log[:-MAX_ACTIVITY]
        save(db)


PROTECTED_FIELDS = {"id", "status", "claimed_by", "lease_until", "attempts", "owns", "deps", "type", "agent",
                    "progress", "activity"}


def cmd_set(a):
    if a.status not in STATUSES:
        die(f"unknown status {a.status}; one of {sorted(STATUSES)}")
    if a.agent and a.status not in AGENT_MAY_SET:
        die(f"an agent may only set {sorted(AGENT_MAY_SET)}")
    if a.agent and a.field:
        die("an agent may not set fields; only the bot or a human can")
    for kv in a.field:  # status and ownership change only through the checked paths above, never via --field
        if kv.partition("=")[0] in PROTECTED_FIELDS:
            die(f"--field cannot set {kv.partition('=')[0]}; use the status argument or edit the task by hand")
    with Lock():
        db = load()
        t = find(db, a.id)
        if a.agent and t.get("claimed_by") != a.agent:
            die(f"{a.id} is held by {t.get('claimed_by')}, not {a.agent}", 4)
        status, note = a.status, a.note
        if status == "rework":
            t["attempts"] = int(t.get("attempts", 0)) + 1
            if t["attempts"] >= MAX_ATTEMPTS:
                status = "needs_human"
                note = (note or "") + f"\n[board] rework limit ({MAX_ATTEMPTS}) reached; a human decides."
        if status == "todo":  # released: anyone may pick it up, on the same branch
            t["claimed_by"] = None
        if status != "claimed":
            t["lease_until"] = None
        t["status"] = status
        for kv in a.field:
            k, _, v = kv.partition("=")
            t[k] = parse_value(v)
        if note:
            add_note(t, a.agent or a.by, note)
        save(db)
        event("set", id=a.id, status=status, by=a.agent or a.by)
    print(status)


def cmd_reap(a):
    """Expired leases mean a crashed or hung agent: park the task for a human, never silently requeue."""
    with Lock():
        db = load()
        n = 0
        for t in db["tasks"]:
            if t["status"] == "claimed" and t.get("lease_until") and \
                    datetime.fromisoformat(t["lease_until"]) < now():
                t["status"] = "needs_human"
                add_note(t, "board", f"lease expired while held by {t.get('claimed_by')}")
                n += 1
        if n:
            save(db)
            event("reap", count=n)
    print(n)


def cmd_get(a):
    with Lock():
        t = find(load(), a.id)
    if a.notes:
        for n in t.get("notes", []):
            print(f"- [{n['at']} {n['by']}] {n['text']}")
    elif a.field:
        v = t.get(a.field)
        print("\n".join(map(str, v)) if isinstance(v, list) else ("" if v is None else v))
    else:
        print(json.dumps(t, indent=2))


def cmd_list(a):
    with Lock():
        tasks = load()["tasks"]
    for t in tasks:
        if a.status and t["status"] not in a.status.split(","):
            continue
        if a.ids:
            print(t["id"])
        else:
            print(f"{t['id']:<10} {t['status']:<12} {t.get('agent', 'any'):<7} "
                  f"{t.get('claimed_by') or '-':<10} att={t.get('attempts', 0)} {t['title']}")


def main():
    p = argparse.ArgumentParser(description="Shared task-claim board for parallel agents.")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("init", help="create an empty board").set_defaults(fn=cmd_init)

    s = sub.add_parser("add", help="add a task")
    s.add_argument("id")
    s.add_argument("--title", required=True)
    s.add_argument("--type", choices=["code", "review"], default="code")
    s.add_argument("--agent", choices=["claude", "codex", "any"], default="any",
                   help="kind; use `assign` to pin one instance such as claude-1")
    s.add_argument("--prio", type=int, default=5, help="lower runs first")
    s.add_argument("--spec", default="", help="path of the spec file, committed on main")
    s.add_argument("--owns", nargs="*", default=[], help="globs of paths this task may change")
    s.add_argument("--deps", nargs="*", default=[], help="task ids that must be merged first")
    s.add_argument("--accept", default="", help="command that proves this task is done")
    s.add_argument("--target", default="", help="review tasks: branch under review")
    s.add_argument("--pr", default="", help="review tasks: PR number")
    s.set_defaults(fn=cmd_add)

    s = sub.add_parser("claim", help="atomically claim the next eligible task (exit 3 if none)")
    s.add_argument("--agent", required=True, help="agent instance id, e.g. claude-1")
    s.add_argument("--kind", required=True, choices=["claude", "codex"])
    s.add_argument("--only", help="claim this task id or nothing (the dashboard's Start button)")
    s.set_defaults(fn=cmd_claim)

    s = sub.add_parser("assign", help="choose who works on a task (any | claude | codex | an instance like claude-1)")
    s.add_argument("id")
    s.add_argument("to", metavar="AGENT")
    s.add_argument("--by", default="human", help="author label for the note")
    s.set_defaults(fn=cmd_assign)

    s = sub.add_parser("heartbeat", help="extend the lease on a claimed task")
    s.add_argument("id")
    s.add_argument("--agent", required=True)
    s.set_defaults(fn=cmd_heartbeat)

    s = sub.add_parser("set", help="change status / fields / add a note")
    s.add_argument("id")
    s.add_argument("status")
    s.add_argument("--agent", help="set by an agent runner (restricted transitions, must hold it)")
    s.add_argument("--by", default="human", help="author label for notes (bot, human)")
    s.add_argument("--note")
    s.add_argument("--field", action="append", default=[], metavar="KEY=VALUE")
    s.set_defaults(fn=cmd_set)

    s = sub.add_parser("progress", help="record live progress / an action on a claimed task (for the dashboard)")
    s.add_argument("id")
    s.add_argument("--agent", required=True, help="must hold the task")
    s.add_argument("--action", help="one activity line, e.g. 'running gate'")
    s.add_argument("--pct-done", type=int, help="approximate percent of the task complete, 0-100")
    s.add_argument("--left", help="one line: what is still left")
    s.add_argument("--from-file", help="read 'done:' and 'left:' lines from an agent's .agent/PROGRESS file")
    s.add_argument("--hook", action="store_true", help="read a Claude Code PreToolUse payload from stdin")
    s.set_defaults(fn=cmd_progress)

    sub.add_parser("reap", help="park tasks whose lease expired").set_defaults(fn=cmd_reap)

    s = sub.add_parser("get", help="print a task (or one field, or its notes)")
    s.add_argument("id")
    s.add_argument("--field")
    s.add_argument("--notes", action="store_true")
    s.set_defaults(fn=cmd_get)

    s = sub.add_parser("list", help="list tasks")
    s.add_argument("--status", help="comma-separated filter")
    s.add_argument("--ids", action="store_true")
    s.set_defaults(fn=cmd_list)

    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
