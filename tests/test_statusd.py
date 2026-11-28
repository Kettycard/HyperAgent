#!/usr/bin/env python3
"""End-to-end test for tools/statusd.py: real HTTP round trip, no mocks."""

from __future__ import annotations

import json
import sys
import threading
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))

import statusd  # noqa: E402
from http.server import ThreadingHTTPServer  # noqa: E402

fails = 0


def check(name, ok, got=""):
    global fails
    print(("PASS " if ok else "FAIL ") + name + ("" if not got else " -> " + str(got)))
    if not ok:
        fails += 1


def get(url):
    with urllib.request.urlopen(url, timeout=5) as r:
        return r.status, json.loads(r.read().decode("utf-8"))


def post(url, payload):
    req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=5) as r:
        return r.status, json.loads(r.read().decode("utf-8"))


def longpoll_tests(base):
    """A held request must come back on change, and must not spin."""
    import threading as _threading
    import time

    post(base + "/push", {"status": "idle", "active": 0, "detail": ""})

    # Nothing changes: the request is held for the full wait, then answered.
    started = time.time()
    _code, body = get(base + "/status.json?wait=1")
    held = time.time() - started
    check("long poll holds when nothing changes", held >= 0.9, round(held, 2))
    check("long poll answers with the reading", body["status"] == "idle", body)

    # A caller that is already behind must not be made to wait out the hold: this is the gap
    # between two requests, where a long poll silently becomes a slow timer again.
    started = time.time()
    _code, behind = get(base + "/status.json?wait=5&since=nothing%7C9%7Cstale")
    took = time.time() - started
    check("a caller that is behind is answered at once", took < 1.0, round(took, 2))
    check("answered at once with the current reading", behind["status"] == "idle", behind)

    # A caller that is up to date is held, as before.
    current = "%s|%d|%s" % (behind["status"], behind["active"], behind["detail"])
    started = time.time()
    _code, _same = get(base + "/status.json?wait=1&since=" + urllib.parse.quote(current, safe=""))
    held_since = time.time() - started
    check("an up-to-date caller is still held", held_since >= 0.9, round(held_since, 2))

    # A push during the hold must return the answer almost immediately.
    result = {}

    def hold():
        started = time.time()
        try:
            result["body"] = get(base + "/status.json?wait=10")[1]
        except Exception as e:  # pragma: no cover - surfaced as a failure below
            result["error"] = str(e)
        result["took"] = time.time() - started

    worker = _threading.Thread(target=hold)
    worker.start()
    time.sleep(0.6)
    post(base + "/push", {"status": "developing", "active": 1, "detail": "changed"})
    worker.join(5)
    check("push wakes a held poll", result.get("took", 99) < 2.0, round(result.get("took", 99), 2))
    check("held poll returns the new reading",
          (result.get("body") or {}).get("status") == "developing", result.get("body"))


def merge_test(base):
    """A pusher that has gone quiet must not hide another agent that is still working."""
    import os
    import shutil
    import tempfile
    import time

    saved_roots = statusd.SESSION_ROOTS
    saved_file = statusd.DSH_STATE_FILE
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    bridge = tmp / "dsh-state.json"
    bridge.write_text("{}", encoding="utf-8")
    session = tmp / ".codex" / "sessions" / "2026" / "11" / "24" / "rollout.jsonl"
    session.parent.mkdir(parents=True)
    # An open turn: Codex has said task_started and not finished. This is what "running" is.
    session.write_text('{"type":"event_msg","payload":{"type":"task_started"}}\n'
                       + '{"type":"response_item"}\n', encoding="utf-8")
    now = time.time()
    os.utime(session, (now, now))
    try:
        statusd.SESSION_ROOTS = [tmp]
        statusd.DSH_STATE_FILE = bridge

        # DSH pushes "idle" while Codex is still being written to.
        post(base + "/push", {"status": "idle", "active": 0, "detail": ""})
        _code, body = get(base + "/status.json")
        check("a quiet pusher cannot hide a running agent",
              body["status"] == "developing" and "codex" in body["agents"], body)

        # DSH pushes "developing" without naming itself: both marks must survive.
        post(base + "/push", {"status": "developing", "active": 2, "detail": "dsh-proj"})
        _code, body = get(base + "/status.json")
        check("marks are the union of push and scan",
              body["agents"] == ["codex", "dsh"], body)
        check("detail follows the agent that is pushing",
              body["detail"] == "dsh-proj", body)

        # The turn is over, but Codex keeps appending housekeeping to the same file. The panel
        # must go back to idle instead of sitting on 开发中 for the whole liveness window.
        with session.open("a", encoding="utf-8") as f:
            f.write('{"type":"event_msg","payload":{"type":"task_complete"}}\n')
            f.write('{"type":"event_msg","payload":{"type":"token_count"}}\n')
        os.utime(session, (time.time(), time.time()))
        post(base + "/push", {"status": "idle", "active": 0, "detail": ""})
        _code, body = get(base + "/status.json")
        check("a finished turn goes back to idle",
              body["status"] == "idle" and body["agents"] == [], body)
    finally:
        statusd.SESSION_ROOTS = saved_roots
        statusd.DSH_STATE_FILE = saved_file
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def claude_turn_test(base):
    """Claude Code: a turn that ended must not keep counting as running."""
    import os
    import shutil
    import tempfile
    import time

    saved_roots = statusd.SESSION_ROOTS
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    session = tmp / ".claude" / "projects" / "C--Users-admin-repo" / "s.jsonl"
    session.parent.mkdir(parents=True)
    try:
        statusd.SESSION_ROOTS = [tmp]
        statusd._manual.clear()

        # Mid-turn: the assistant asked for a tool.
        session.write_text(
            '{"type":"assistant","message":{"role":"assistant","stop_reason":"tool_use",'
            '"content":[{"type":"tool_use","name":"Bash"}]}}\n', encoding="utf-8")
        now = time.time()
        os.utime(session, (now, now))
        _code, body = get(base + "/status.json")
        check("claude mid-turn counts as running", body["status"] == "developing", body)

        # The turn is over: end_turn, and Claude keeps appending bookkeeping afterwards.
        with session.open("a", encoding="utf-8") as f:
            f.write('{"type":"assistant","message":{"role":"assistant","stop_reason":"end_turn",'
                    '"content":[{"type":"text","text":"done"}]}}\n')
            f.write('{"type":"system","subtype":"hook_result"}\n')
        os.utime(session, (time.time(), time.time()))
        _code, body = get(base + "/status.json")
        check("claude finished turn goes back to idle", body["status"] == "idle", body)

        # A new prompt reopens it.
        with session.open("a", encoding="utf-8") as f:
            f.write('{"type":"user","message":{"role":"user","content":"do it again"}}\n')
        os.utime(session, (time.time(), time.time()))
        _code, body = get(base + "/status.json")
        check("a new prompt reopens the turn", body["status"] == "developing", body)
    finally:
        statusd.SESSION_ROOTS = saved_roots
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def attribution_test(base):
    """A push that does not name its agent still gets the right mark while the gap lasts."""
    import os
    import tempfile
    import time

    tmp = Path(tempfile.mkdtemp()) / "dsh-state.json"
    tmp.write_text("{}", encoding="utf-8")
    saved_file = statusd.DSH_STATE_FILE
    saved_manual = dict(statusd._manual)
    try:
        statusd.DSH_STATE_FILE = tmp
        post(base + "/push", {"status": "developing", "active": 1, "detail": "x"})
        _code, body = get(base + "/status.json")
        check("unnamed bridge push is attributed to dsh", body["agents"] == ["dsh"], body)

        old = time.time() - 3600
        os.utime(tmp, (old, old))
        _code, body = get(base + "/status.json")
        check("a stale bridge file attributes nothing", body["agents"] == [], body)
    finally:
        statusd.DSH_STATE_FILE = saved_file
        statusd._manual.clear()
        statusd._manual.update(saved_manual)


def scan_tests(base):
    """What the fallback scan must not claim.

    These exist because the panel once said 等你回答 at an idle desk. The scan used to turn
    "the last transcript line is a user message" into "a human is being waited on", which is
    wrong in both directions: a tool result is written as a user line, and a turn that has
    finished looks exactly like a question. The scan no longer has an opinion about waiting.
    """
    import os
    import shutil
    import tempfile
    import time

    saved_roots = statusd.SESSION_ROOTS
    saved_manual = dict(statusd._manual)
    saved_window = statusd.Handler.window
    tmp = tempfile.mkdtemp()
    try:
        statusd.Handler.window = 900
        statusd.SESSION_ROOTS = [Path(tmp)]
        proj = Path(tmp) / "C--Users-admin-repo"
        proj.mkdir()
        session = proj / "s.jsonl"
        session.write_text(
            '{"type":"user","message":{"role":"user","content":"do the thing"}}\n'
            '{"type":"tool_result","message":{"role":"user","content":"ok"}}\n',
            encoding="utf-8")
        now = time.time()
        os.utime(session, (now, now))
        statusd._manual.clear()

        _code, body = get(base + "/status.json")
        check("scan: live session -> developing",
              body["status"] == "developing" and body["active"] == 1, body)
        check("scan: never infers waiting", body["waiting"] == 0, body)

        quiet = now - 600
        os.utime(session, (quiet, quiet))
        _code, body = get(base + "/status.json")
        check("scan: quiet session -> idle",
              body["status"] == "idle" and body["active"] == 0, body)

        statusd._manual.clear()
        statusd._manual.update({"status": "developing", "active": 2, "waiting": 1,
                                "detail": "xiaomi", "ts": time.time() - 3600})
        _code, body = get(base + "/status.json")
        check("push older than its TTL stops counting",
              body["status"] == "idle" and body["source"] == "sessions", body)
    finally:
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        statusd.SESSION_ROOTS = saved_roots
        statusd.Handler.window = saved_window
        shutil.rmtree(tmp, ignore_errors=True)


def antigravity_and_pc_test(base):
    """Antigravity transcripts and PC hardware metrics must be reported accurately."""
    import os
    import shutil
    import tempfile
    import time

    saved_ag = statusd.ANTIGRAVITY_BRAIN_ROOT
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    ag_root = tmp / ".gemini" / "antigravity" / "brain"
    conv = ag_root / "11111111-2222-3333-4444-555555555555" / ".system_generated" / "logs"
    conv.mkdir(parents=True)
    transcript = conv / "transcript.jsonl"
    try:
        statusd.ANTIGRAVITY_BRAIN_ROOT = ag_root
        statusd._manual.clear()

        transcript.write_text(
            '{"type":"PLANNER_RESPONSE","status":"DONE","tool_calls":[{"name":"run_command"}]}\n',
            encoding="utf-8",
        )
        now = time.time()
        os.utime(transcript, (now, now))
        _code, body = get(base + "/status.json")
        check("antigravity tool_calls -> developing",
              body["status"] == "developing" and "antigravity" in body["agents"], body)
        pc = body.get("pc") or {}
        check("pc metrics present in status.json",
              isinstance(pc.get("cpu_percent"), int) and isinstance(pc.get("mem_percent"), int)
              and "gpu_available" in pc, pc)

        with transcript.open("a", encoding="utf-8") as f:
            f.write('{"type":"PLANNER_RESPONSE","status":"DONE","content":"all done"}\n')
        os.utime(transcript, (time.time(), time.time()))
        _code, body = get(base + "/status.json")
        check("antigravity finished turn -> idle", body["status"] == "idle", body)
    finally:
        statusd.ANTIGRAVITY_BRAIN_ROOT = saved_ag
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def codex_sqlite_test(base):
    """Codex 26.1120+ stores live inProgress turns in SQLite rather than JSONL."""
    import shutil
    import sqlite3
    import tempfile
    import time

    saved_hist = statusd.CODEX_HISTORY_DB
    saved_state = statusd.CODEX_STATE_DB
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    hist_db = tmp / "thread_history_1.sqlite"
    state_db = tmp / "state_5.sqlite"
    now = int(time.time())
    try:
        con_h = sqlite3.connect(str(hist_db))
        con_h.execute(
            "CREATE TABLE thread_turns (thread_id TEXT, turn_id TEXT, status TEXT, started_at INTEGER, completed_at INTEGER)"
        )
        con_h.execute(
            "INSERT INTO thread_turns VALUES ('t-codex-1', 'turn-1', 'inProgress', ?, NULL)",
            (now - 10,),
        )
        con_h.commit()
        con_h.close()

        con_s = sqlite3.connect(str(state_db))
        con_s.execute(
            "CREATE TABLE threads (id TEXT PRIMARY KEY, updated_at INTEGER, cwd TEXT, title TEXT)"
        )
        con_s.execute(
            "INSERT INTO threads VALUES ('t-codex-1', ?, ?, '开发任务')",
            (now - 2, r"\\?\C:\Users\dev\workspace\demo-project"),
        )
        con_s.commit()
        con_s.close()

        statusd.CODEX_HISTORY_DB = hist_db
        statusd.CODEX_STATE_DB = state_db
        statusd._manual.clear()

        _code, body = get(base + "/status.json")
        check(
            "codex sqlite inProgress -> developing",
            body["status"] == "developing"
            and "codex" in body["agents"]
            and body["detail"] == "demo-project",
            body,
        )

        con_h = sqlite3.connect(str(hist_db))
        con_h.execute("UPDATE thread_turns SET status='completed', completed_at=? WHERE thread_id='t-codex-1'", (now,))
        con_h.commit()
        con_h.close()

        _code, body = get(base + "/status.json")
        check("codex sqlite completed -> idle", body["status"] == "idle" and body["agents"] == [], body)
    finally:
        statusd.CODEX_HISTORY_DB = saved_hist
        statusd.CODEX_STATE_DB = saved_state
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def quota_and_alert_test(base):
    """Codex rate_limits/usageLimitExceeded and Antigravity 429/ask_question must be parsed."""
    import os
    import shutil
    import sqlite3
    import tempfile
    import time
    from datetime import datetime, timezone

    saved_roots = statusd.SESSION_ROOTS
    saved_ag = statusd.ANTIGRAVITY_BRAIN_ROOT
    saved_hist = statusd.CODEX_HISTORY_DB
    saved_state = statusd.CODEX_STATE_DB
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    now = time.time()
    try:
        codex_sess = tmp / ".codex" / "sessions" / "2026" / "11" / "28"
        codex_sess.mkdir(parents=True)
        rollout = codex_sess / "rollout-1.jsonl"
        reset_at = int(now) + 3600
        rollout.write_text(
            json.dumps({
                "type": "event_msg",
                "timestamp": datetime.fromtimestamp(now - 120, tz=timezone.utc).isoformat(),
                "payload": {
                    "type": "token_count",
                    "rate_limits": {
                        "primary": {"used_percent": 81.0, "window_minutes": 300, "resets_at": reset_at},
                        "secondary": {"used_percent": 13.0, "window_minutes": 10080, "resets_at": reset_at + 86400},
                        "plan_type": "plus",
                    },
                },
            }) + "\n",
            encoding="utf-8",
        )
        ag_root = tmp / ".gemini" / "antigravity" / "brain"
        conv = ag_root / "conv-1" / ".system_generated" / "logs"
        conv.mkdir(parents=True)
        tr = conv / "transcript.jsonl"
        tr.write_text(
            json.dumps({
                "type": "PLANNER_RESPONSE",
                "status": "DONE",
                "created_at": datetime.fromtimestamp(now - 30, tz=timezone.utc).isoformat(),
                "input_tokens": 100,
                "output_tokens": 50,
                "tool_calls": [{
                    "name": "ask_question",
                    "args": {"questions": json.dumps([{"question": "请选择背屏 UI 风格？"}])},
                }],
            }) + "\n",
            encoding="utf-8",
        )
        os.utime(tr, (now, now))

        statusd.SESSION_ROOTS = [tmp / ".codex" / "sessions"]
        statusd.ANTIGRAVITY_BRAIN_ROOT = ag_root
        statusd._manual.clear()

        _code, body = get(base + "/status.json")
        cx = (body.get("quota") or {}).get("codex") or {}
        check("codex quota parsed", cx.get("available") is True and cx.get("used_percent") == 81 and cx.get("remaining_percent") == 19 and cx.get("plan") == "plus", body)
        al = body.get("alert") or {}
        check("antigravity ask_question alert", al.get("type") == "question" and al.get("agent") == "antigravity" and "UI" in (al.get("message") or ""), body)

        # Case 1: Newer event in stale-mtime file via state_5.sqlite + trailing limit_id="premium" null payload
        rollout2 = codex_sess / "rollout-2.jsonl"
        rollout2.write_text(
            json.dumps({
                "type": "event_msg",
                "timestamp": datetime.fromtimestamp(now - 40, tz=timezone.utc).isoformat(),
                "payload": {
                    "type": "token_count",
                    "rate_limits": {
                        "limit_id": "codex",
                        "primary": {"used_percent": 99.0, "window_minutes": 300, "resets_at": reset_at},
                        "secondary": {"used_percent": 16.0, "window_minutes": 10080, "resets_at": reset_at + 86400},
                        "plan_type": "plus",
                    },
                },
            }) + "\n" + json.dumps({
                "type": "event_msg",
                "timestamp": datetime.fromtimestamp(now - 39, tz=timezone.utc).isoformat(),
                "payload": {
                    "type": "token_count",
                    "rate_limits": {
                        "limit_id": "premium",
                        "primary": None,
                        "secondary": None,
                        "plan_type": "plus",
                    },
                },
            }) + "\n",
            encoding="utf-8",
        )
        os.utime(rollout, (now, now))
        os.utime(rollout2, (now - 1000, now - 1000))
        state_db = tmp / "state_5.sqlite"
        con_s = sqlite3.connect(str(state_db))
        con_s.execute("CREATE TABLE threads (id TEXT PRIMARY KEY, updated_at INTEGER, rollout_path TEXT, cwd TEXT, title TEXT)")
        con_s.execute("INSERT INTO threads VALUES ('t2', ?, ?, 'cwd', 'title')", (int(now) - 39, str(rollout2)))
        con_s.commit()
        con_s.close()
        statusd.CODEX_STATE_DB = state_db

        _code, body = get(base + "/status.json")
        cx_stale = (body.get("quota") or {}).get("codex") or {}
        check("codex stale-mtime + premium-null skipped",
              cx_stale.get("used_percent") == 99 and cx_stale.get("remaining_percent") == 1, cx_stale)

        # Case 2: usageLimitExceeded older than 900s still locks 100%/0% until reset_at, without repeating alert
        os.utime(tr, (now - 1000, now - 1000))
        hist_db = tmp / "thread_history_1.sqlite"
        con = sqlite3.connect(str(hist_db))
        con.execute("CREATE TABLE thread_turns (thread_id TEXT, turn_id TEXT, status TEXT, error_json TEXT, started_at INTEGER, completed_at INTEGER)")
        try_again_clock = datetime.fromtimestamp(reset_at).astimezone().strftime("%I:%M %p").lstrip("0")
        con.execute(
            "INSERT INTO thread_turns VALUES ('t1', 'u1', 'failed', ?, ?, ?)",
            (json.dumps({"message": f"You hit your usage limit. try again at {try_again_clock}.", "codexErrorInfo": "usageLimitExceeded"}), int(now) - 7200, int(now) - 7200),
        )
        con.commit()
        con.close()
        statusd.CODEX_HISTORY_DB = hist_db
        # Make sure rollout2 event is not newer than err_ts
        os.utime(rollout, (now - 7200, now - 7200))
        rollout.write_text(
            json.dumps({
                "type": "event_msg",
                "timestamp": datetime.fromtimestamp(now - 7200, tz=timezone.utc).isoformat(),
                "payload": {
                    "type": "token_count",
                    "rate_limits": {
                        "limit_id": "codex",
                        "primary": {"used_percent": 99.0, "window_minutes": 300, "resets_at": reset_at},
                        "secondary": {"used_percent": 16.0, "window_minutes": 10080, "resets_at": reset_at + 86400},
                        "plan_type": "plus",
                    },
                },
            }) + "\n",
            encoding="utf-8",
        )
        rollout2.unlink()

        _code, body = get(base + "/status.json")
        cx2 = (body.get("quota") or {}).get("codex") or {}
        al2 = body.get("alert")
        check("codex usageLimitExceeded persists past 900s without alert spam",
              cx2.get("limited") is True and cx2.get("used_percent") == 100 and cx2.get("remaining_percent") == 0 and al2 is None,
              {"cx": cx2, "alert": al2})

        # Case 3: Antigravity 429 recovered by newer PLANNER_RESPONSE + 5h call count
        tr.write_text(
            json.dumps({
                "type": "PLANNER_RESPONSE",
                "status": "ERROR",
                "created_at": datetime.fromtimestamp(now - 600, tz=timezone.utc).isoformat(),
                "error": "HTTP 429 ResourceExhausted, reset after 1h0m0s",
            }) + "\n" + json.dumps({
                "type": "PLANNER_RESPONSE",
                "status": "DONE",
                "created_at": datetime.fromtimestamp(now - 60, tz=timezone.utc).isoformat(),
                "input_tokens": 200,
                "output_tokens": 80,
                "cache_read_tokens": 500,
            }) + "\n",
            encoding="utf-8",
        )
        os.utime(tr, (now, now))
        _code, body = get(base + "/status.json")
        ag2 = (body.get("quota") or {}).get("antigravity") or {}
        check("antigravity 429 recovered by newer response + 5h calls counted",
              ag2.get("available") is True and ag2.get("limited") is False and ag2.get("recent_5h_calls", 0) >= 1 and "正常" in (ag2.get("status_text") or ""),
              ag2)

        # Case 4: Codex turn_aborted within 120s emits aborted alert
        rollout.write_text(
            json.dumps({
                "type": "event_msg",
                "timestamp": datetime.fromtimestamp(now - 20, tz=timezone.utc).isoformat(),
                "payload": {"type": "turn_aborted"},
            }) + "\n",
            encoding="utf-8",
        )
        os.utime(rollout, (now - 20, now - 20))
        statusd.CODEX_HISTORY_DB = Path("__nonexistent_hist__")
        _code, body = get(base + "/status.json")
        al4 = body.get("alert") or {}
        check("codex turn_aborted -> aborted alert",
              al4.get("type") == "aborted" and al4.get("agent") == "codex", al4)
    finally:
        statusd.SESSION_ROOTS = saved_roots
        statusd.ANTIGRAVITY_BRAIN_ROOT = saved_ag
        statusd.CODEX_HISTORY_DB = saved_hist
        statusd.CODEX_STATE_DB = saved_state
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def tool_error_not_aborted_test(base):
    """TOOL_RESPONSE errors (like file does not exist) must not trigger aborted alert."""
    import shutil
    import tempfile
    import time
    from datetime import datetime, timezone

    saved_ag = statusd.ANTIGRAVITY_BRAIN_ROOT
    saved_manual = dict(statusd._manual)
    tmp = Path(tempfile.mkdtemp())
    now = time.time()
    try:
        conv = tmp / "conv-tool" / ".system_generated" / "logs"
        conv.mkdir(parents=True)
        (conv / "transcript.jsonl").write_text(
            "\n".join([
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "created_at": datetime.fromtimestamp(now - 10, tz=timezone.utc).isoformat(),
                    "tool_calls": [{"name": "read_file", "args": {"Path": "missing.txt"}}],
                }),
                json.dumps({
                    "type": "TOOL_RESPONSE",
                    "created_at": datetime.fromtimestamp(now - 5, tz=timezone.utc).isoformat(),
                    "error": "file does not exist",
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        statusd.ANTIGRAVITY_BRAIN_ROOT = tmp
        statusd._manual.clear()
        _code, body = get(base + "/status.json")
        check(
            "TOOL_RESPONSE error does not trigger aborted alert",
            not (body.get("alert") or {}).get("active", False),
            body.get("alert"),
        )
    finally:
        statusd.ANTIGRAVITY_BRAIN_ROOT = saved_ag
        statusd._manual.clear()
        statusd._manual.update(saved_manual)
        shutil.rmtree(tmp, ignore_errors=True)


def main():
    statusd.Handler.window = 60
    saved_roots = statusd.SESSION_ROOTS
    saved_ag = statusd.ANTIGRAVITY_BRAIN_ROOT
    saved_ch = statusd.CODEX_HISTORY_DB
    saved_cs = statusd.CODEX_STATE_DB
    statusd.SESSION_ROOTS = []
    statusd.ANTIGRAVITY_BRAIN_ROOT = Path("__nonexistent_ag_brain__")
    statusd.CODEX_HISTORY_DB = Path("__nonexistent_codex_hist__")
    statusd.CODEX_STATE_DB = Path("__nonexistent_codex_state__")
    srv = ThreadingHTTPServer(("127.0.0.1", 0), statusd.Handler)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    base = "http://127.0.0.1:%d" % port

    try:
        code, body = get(base + "/status.json")
        check("GET status.json", code == 200 and "status" in body, body)
        check("schema keys", set(body) >= {"active", "waiting", "status", "detail", "updated", "pc"}, sorted(body))
        check("status in enum", body["status"] in ("developing", "waiting", "idle"), body["status"])

        # A client still claiming "waiting for a human" is not believed: nothing on this machine
        # can tell a finished turn from a blocked question, and a wrong urgent state is worse
        # than a quiet one.
        code, body = post(base + "/push", {"status": "waiting", "waiting": 2, "active": 3, "detail": "needs you"})
        check("POST /push", code == 200, body)
        check("waiting claim folded into idle", body["status"] == "idle" and body["waiting"] == 0, body)

        # Dropped, not stored: an unverifiable claim must not outlive the scan that can see
        # the truth, otherwise one stuck client pins the panel for its whole TTL.
        code, body = get(base + "/status.json")
        check("waiting claim is not retained", body["source"] == "sessions", body)

        code, body = post(base + "/push", {"status": "idle", "active": 0, "waiting": 0, "detail": ""})
        check("push back to idle", body["status"] == "idle" and body["active"] == 0, body)

        try:
            post(base + "/push", {"status": "bogus", "active": 1, "waiting": 0})
            check("bogus status normalised", True, "accepted")
        except Exception as e:
            check("bogus status normalised", False, str(e))

        code, body = get(base + "/status.json")
        check("bogus normalised to idle", body["status"] == "idle", body["status"])

        try:
            urllib.request.urlopen(base + "/nope", timeout=5)
            check("404 for unknown path", False, "no error")
        except urllib.error.HTTPError as e:
            check("404 for unknown path", e.code == 404, e.code)

        code = urllib.request.urlopen(base + "/health", timeout=5).status
        check("health", code == 200, code)

        # A malformed body must be a 400, not a crash.
        req = urllib.request.Request(base + "/push", data=b"{oops",
                                     headers={"Content-Type": "application/json"})
        try:
            urllib.request.urlopen(req, timeout=5)
            check("bad push body -> 400", False, "no error")
        except urllib.error.HTTPError as e:
            check("bad push body -> 400", e.code == 400, e.code)

        # And the server still answers afterwards.
        code, body = get(base + "/status.json")
        check("alive after bad body", code == 200, code)

        longpoll_tests(base)
        merge_test(base)
        claude_turn_test(base)
        attribution_test(base)
        scan_tests(base)
        antigravity_and_pc_test(base)
        codex_sqlite_test(base)
        quota_and_alert_test(base)
        tool_error_not_aborted_test(base)
    finally:
        srv.shutdown()
        statusd.SESSION_ROOTS = saved_roots
        statusd.ANTIGRAVITY_BRAIN_ROOT = saved_ag
        statusd.CODEX_HISTORY_DB = saved_ch
        statusd.CODEX_STATE_DB = saved_cs

    print("ALL PASS" if fails == 0 else "%d FAILURES" % fails)
    return 0 if fails == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
