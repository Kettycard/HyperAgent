#!/usr/bin/env python3
"""Status daemon for the rear-screen panel.

Reads what the coding agents on this PC are doing and publishes it as one small JSON
document the phone polls:

    {"active": 1, "waiting": 0, "status": "developing",
     "detail": "fix-login-retry", "updated": "2026-11-24T12:30:00+08:00"}

Where the state comes from, in priority order:

  1. Hook pushes (authoritative, but they expire). The agent hooks in hook_status.py POST to
     /push the moment something starts, needs input or finishes. A push is a heartbeat, not a
     fact that stays true: it is believed for PUSH_TTL_SEC and then it is history. One push
     that never got its matching "finished" used to leave the panel claiming work for the next
     45 minutes.
  2. Session files (fallback). Claude Code keeps one JSONL per session under
     ~/.claude/projects/<project>/<session>.jsonl and Codex under ~/.codex/sessions. A session
     counts as running only while it is still being written to (LIVENESS_SEC). "Touched in the
     last 15 minutes" is not the same thing as "running", and treating it as such is how a
     panel ends up saying 开发中 at an idle desk.

There is no "waiting for a human" state any more, and nothing here guesses one. Every probe for
it was wrong in production: the role of a transcript's last line is not a signal (a tool result
is written as a "user" entry, and a finished turn looks exactly like a question), and the agent
lifecycle events that report "turn over" mean the work is done, not that anything is being
asked. The panel says what it can prove — working or not — because an idle screen is a better
answer than a wrong one. An incoming "waiting" is folded into idle.

    python tools/statusd.py                 # serve on 0.0.0.0:8770
    python tools/statusd.py --once          # print one reading and exit
    python tools/statusd.py --port 9000 --window 20
"""

from __future__ import annotations

import argparse
import json
import re
import socket
import sqlite3
import sys
import threading
import time
from datetime import datetime
from urllib.parse import unquote, urlparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

try:
    import pc_metrics
except ImportError:
    pc_metrics = None  # type: ignore

HOME = Path.home()

SESSION_ROOTS = [
    HOME / ".claude" / "projects",
    HOME / ".codex" / "sessions",
    HOME / ".config" / "claude" / "projects",
]

ANTIGRAVITY_BRAIN_ROOT = HOME / ".gemini" / "antigravity" / "brain"
ANTIGRAVITY_DB = HOME / ".gemini" / "antigravity" / "conversation_summaries.db"
CODEX_HISTORY_DB = HOME / ".codex" / "thread_history_1.sqlite"
CODEX_STATE_DB = HOME / ".codex" / "state_5.sqlite"
CODEX_SQLITE_LIVENESS_SEC = 300
INCLUDE_PC_METRICS = True

# The DSH bridge writes this file and then POSTs; nothing else on the machine writes it. Newer
# builds of the bridge also name their agent inside the push, but older ones (and anything
# already loaded in a running editor) do not — this is how the panel still gets the right mark
# during the gap between the two, without anyone having to restart the editor.
DSH_STATE_FILE = HOME / ".rear-status" / "dsh-state.json"
DSH_FILE_TRUST_SEC = 120

WINDOW_SEC = 15 * 60
# How long a push is believed, per status it claims. Work that stopped sending events two
# minutes ago is over; an explicit "waiting for you" stays meaningful for longer.
PUSH_TTL_SEC = {"developing": 180, "idle": 300}
# A session is running only while its file is still being written to.
LIVENESS_SEC = 180

_lock = threading.Lock()
_manual: dict[str, Any] = {}
# Bumped by every /push, so a held request can answer the instant something is pushed without
# rescanning the session files on every tick of its wait loop.
_version = 0
_ag_title_cache: dict[tuple[str, float], str] = {}


def _agent_signature(payload: dict[str, Any]) -> str:
    """Core agent reading signature (matches the Android app's since= parameter)."""
    return "%s|%d|%s" % (payload["status"], payload["active"], payload["detail"])


def _full_signature(payload: dict[str, Any]) -> str:
    """Agent signature plus coarse-grained PC metric buckets, quota and alert for long-poll wakeup."""
    base = _agent_signature(payload)
    pc = payload.get("pc")
    if isinstance(pc, dict):
        base = "%s|%d|%d|%d|%s" % (
            base,
            int(pc.get("cpu_percent") or 0) // 5,
            int(pc.get("mem_percent") or 0) // 5,
            int(pc.get("gpu_percent") or 0) // 5,
            str(int(pc["gpu_temp_c"]) // 3) if pc.get("gpu_temp_c") is not None else "-",
        )
    alert = payload.get("alert")
    if isinstance(alert, dict):
        base += "|A:%s:%s:%s" % (
            alert.get("type") or "",
            alert.get("agent") or "",
            alert.get("message") or "",
        )
    quota = payload.get("quota")
    if isinstance(quota, dict):
        cx = quota.get("codex") or {}
        ag = quota.get("antigravity") or {}
        base += "|Q:%s:%s:%s:%s:%s:%s:%s:%s" % (
            cx.get("used_percent"),
            cx.get("remaining_percent"),
            cx.get("weekly_used_percent"),
            cx.get("limited"),
            cx.get("resets_at"),
            ag.get("limited"),
            ag.get("resets_at"),
            ag.get("status_text") or "",
        )
    return base


def _query_param(query: str, name: str) -> str:
    for pair in query.split("&"):
        key, _, value = pair.partition("=")
        if key == name:
            return unquote(value)
    return ""


def _wait_seconds(query: str, cap: float) -> float:
    for pair in query.split("&"):
        key, _, value = pair.partition("=")
        if key == "wait":
            try:
                return min(max(float(value), 0.0), cap)
            except ValueError:
                return 0.0
    return 0.0


def _session_files() -> list[Path]:
    out: list[Path] = []
    for root in SESSION_ROOTS:
        if not root.is_dir():
            continue
        try:
            out.extend(root.rglob("*.jsonl"))
        except OSError:
            continue
    if ANTIGRAVITY_BRAIN_ROOT.is_dir():
        try:
            for conv_dir in ANTIGRAVITY_BRAIN_ROOT.iterdir():
                if not conv_dir.is_dir():
                    continue
                t = conv_dir / ".system_generated" / "logs" / "transcript.jsonl"
                if t.is_file():
                    out.append(t)
        except OSError:
            pass
    return out


def _bridge_just_spoke() -> bool:
    """True when the DSH bridge wrote its state file moments ago, i.e. it is the pusher."""
    try:
        return time.time() - DSH_STATE_FILE.stat().st_mtime <= DSH_FILE_TRUST_SEC
    except OSError:
        return False


def _agent_of(path: Path) -> str:
    """Which program a session file belongs to, from the well-known session roots."""
    parts = path.parts
    if ".claude" in parts:
        return "claude"
    if ".codex" in parts:
        return "codex"
    if "antigravity" in parts and ".gemini" in parts:
        return "antigravity"
    return ""


def _codex_cwd(path: Path) -> str:
    """The working directory Codex records in the session header, as a short name.

    Codex files the rollouts under sessions/YYYY/MM/DD/, so the parent directory is a day
    number — reading it produced panels captioned "任务 24".
    """
    try:
        with path.open("rb") as f:
            head = f.read(262144).decode("utf-8", "ignore")
    except OSError:
        return ""
    for line in head.splitlines()[:3]:
        try:
            entry = json.loads(line)
        except Exception:
            continue
        payload = entry.get("payload") if isinstance(entry, dict) else None
        cwd = payload.get("cwd") if isinstance(payload, dict) else None
        if isinstance(cwd, str) and cwd.strip():
            return Path(cwd.strip()).name
    # The header can outgrow any cap we pick; pull the field out of the raw text instead.
    found = re.search(r'"cwd"\s*:\s*"((?:[^"\\]|\\.)*)"', head)
    if found:
        try:
            cwd = json.loads('"' + found.group(1) + '"')
            if cwd.strip():
                return Path(cwd.strip()).name
        except Exception:
            return ""
    return ""


def _claude_turn_running(path: Path) -> bool | None:
    """True while Claude Code is mid-turn, False once it has handed control back.

    Every assistant record carries a stop_reason: "end_turn" closes the turn, "tool_use" means a
    call is pending (or a tool result was just written, which arrives as a user record). The tail
    is enough — only the last message record matters. None means the tail had no message at all,
    and the caller falls back to mtime.
    """
    try:
        size = path.stat().st_size
        with path.open("rb") as f:
            f.seek(max(0, size - 65536))
            tail = f.read().decode("utf-8", "ignore")
    except OSError:
        return None
    verdict = None
    for line in tail.splitlines():
        try:
            entry = json.loads(line)
        except Exception:
            continue
        if not isinstance(entry, dict):
            continue
        kind = entry.get("type")
        if kind not in ("assistant", "user"):
            continue
        msg = entry.get("message")
        if not isinstance(msg, dict):
            continue
        content = msg.get("content")
        if kind == "user":
            # Prompts and tool results both arrive as user records: the model still owes an
            # answer, so the turn is running.
            verdict = True
            continue
        pending_tool = False
        if isinstance(content, list):
            pending_tool = any(isinstance(c, dict) and c.get("type") == "tool_use" for c in content)
        stop = msg.get("stop_reason")
        verdict = not (stop in ("end_turn", "stop_sequence") and not pending_tool)
    return verdict


def _antigravity_turn_running(path: Path) -> bool | None:
    """True while an Antigravity conversation turn is actively running."""
    try:
        size = path.stat().st_size
        with path.open("rb") as f:
            f.seek(max(0, size - 65536))
            tail = f.read().decode("utf-8", "ignore")
    except OSError:
        return None
    verdict: bool | None = None
    for line in tail.splitlines():
        try:
            entry = json.loads(line)
        except Exception:
            continue
        if not isinstance(entry, dict):
            continue
        kind = entry.get("type")
        status = entry.get("status")
        if kind == "SYSTEM_MESSAGE":
            continue
        if status and status != "DONE":
            verdict = True
            continue
        if kind == "PLANNER_RESPONSE":
            has_tools = bool(entry.get("tool_calls")) or (
                isinstance(entry.get("truncated_fields"), list)
                and "tool_calls" in entry["truncated_fields"]
            )
            verdict = has_tools
        elif kind in ("USER_INPUT", "GENERIC"):
            verdict = True
    return verdict


def _antigravity_conv_id(path: Path) -> str:
    try:
        parts = path.parts
        idx = parts.index("brain")
        if idx + 1 < len(parts):
            return parts[idx + 1]
    except ValueError:
        pass
    return ""


def _antigravity_title(conv_id: str) -> str:
    if not conv_id or not ANTIGRAVITY_DB.is_file():
        return ""
    try:
        mtime = ANTIGRAVITY_DB.stat().st_mtime
    except OSError:
        return ""
    cache_key = (conv_id, mtime)
    if cache_key in _ag_title_cache:
        return _ag_title_cache[cache_key]
    title = ""
    try:
        uri = ANTIGRAVITY_DB.resolve().as_uri() + "?mode=ro"
        con = sqlite3.connect(uri, uri=True, timeout=0.3)
        try:
            row = con.execute(
                "SELECT title, workspace_uris FROM conversation_summaries WHERE conversation_id = ?",
                (conv_id,),
            ).fetchone()
        finally:
            con.close()
        if row:
            raw_title = (row[0] or "").strip()
            raw_ws = (row[1] or "").strip()
            if raw_title:
                title = raw_title
            elif raw_ws:
                first_ws = raw_ws.splitlines()[0].strip().strip('[]"')
                parsed = urlparse(first_ws)
                ws_path = unquote(parsed.path or first_ws).rstrip("/\\")
                if ws_path:
                    title = Path(ws_path).name
    except Exception:
        title = ""
    if len(_ag_title_cache) > 128:
        _ag_title_cache.clear()
    _ag_title_cache[cache_key] = title
    return title


def _turn_finished(path: Path) -> bool:
    """Whether the session's own transcript says the turn is over."""
    agent = _agent_of(path)
    if agent == "codex":
        return _codex_turn_running(path) is False
    if agent == "claude":
        return _claude_turn_running(path) is False
    if agent == "antigravity":
        return _antigravity_turn_running(path) is False
    return False


def _codex_turn_running(path: Path) -> bool | None:
    """True while Codex says a turn is running, False once it says the turn is done.

    Codex writes task_started, then task_complete (or turn_aborted) into the rollout, and keeps
    appending housekeeping afterwards — token counts, item_completed. Judging by file mtime kept
    a finished turn "running" for the whole liveness window, which is exactly the panel that
    would not go back to 空闲. None means "no turn event in the tail", i.e. fall back to mtime.
    """
    try:
        size = path.stat().st_size
        with path.open("rb") as f:
            f.seek(max(0, size - 65536))
            tail = f.read().decode("utf-8", "ignore")
    except OSError:
        return None
    verdict = None
    for line in tail.splitlines():
        try:
            entry = json.loads(line)
        except Exception:
            continue
        if not isinstance(entry, dict) or entry.get("type") != "event_msg":
            continue
        payload = entry.get("payload")
        kind = payload.get("type") if isinstance(payload, dict) else None
        if kind == "task_started":
            verdict = True
        elif kind in ("task_complete", "turn_aborted"):
            verdict = False
    return verdict


def _project_name(path: Path) -> str:
    if _agent_of(path) == "antigravity":
        named = _antigravity_title(_antigravity_conv_id(path))
        return named or "Antigravity"
    parts = path.parts
    if ".claude" in parts:
        i = parts.index(".claude")
        if i + 2 < len(parts):
            encoded = parts[i + 2]
            # Claude flattens a path into one directory name; its tail is the repo. Trailing
            # separators survive as dashes, so empty segments are dropped before taking the last.
            segments = [s for s in encoded.split("-") if s]
            return segments[-1] if segments else ""
    if ".codex" in parts:
        named = _codex_cwd(path)
        if named:
            return named
    for p in reversed(parts[:-1]):
        if p in ("sessions", "projects", ".codex", ".claude", ".config") or p.isdigit():
            continue
        return p
    return ""


def _clean_win_path(p: str) -> str:
    s = (p or "").strip()
    if s.startswith("\\\\?\\"):
        s = s[4:]
    if not s:
        return ""
    return Path(s.rstrip("/\\")).name or s


def _scan_codex_sqlite(now: float) -> list[tuple[float, str, str]]:
    """Reads live in-progress Codex turns from thread_history_1.sqlite + state_5.sqlite."""
    if not CODEX_HISTORY_DB.is_file():
        return []
    turns: list[tuple[str, float]] = []
    try:
        con = sqlite3.connect(CODEX_HISTORY_DB.resolve().as_uri() + "?mode=ro", uri=True, timeout=0.3)
        try:
            rows = con.execute(
                "SELECT thread_id, MAX(started_at) FROM thread_turns "
                "WHERE status = 'inProgress' AND completed_at IS NULL GROUP BY thread_id"
            ).fetchall()
            for tid, started in rows:
                if tid:
                    turns.append((str(tid), float(started or 0)))
        finally:
            con.close()
    except Exception:
        return []

    if not turns:
        return []

    meta: dict[str, tuple[float, str, str]] = {}
    if CODEX_STATE_DB.is_file():
        try:
            con2 = sqlite3.connect(CODEX_STATE_DB.resolve().as_uri() + "?mode=ro", uri=True, timeout=0.3)
            try:
                placeholders = ",".join("?" for _ in turns)
                q = f"SELECT id, updated_at, cwd, title FROM threads WHERE id IN ({placeholders})"
                for tid, updated, cwd, title in con2.execute(q, [t[0] for t in turns]).fetchall():
                    meta[str(tid)] = (float(updated or 0), str(cwd or ""), str(title or ""))
            finally:
                con2.close()
        except Exception:
            pass

    out: list[tuple[float, str, str]] = []
    for tid, started in turns:
        updated, cwd, title = meta.get(tid, (0.0, "", ""))
        eff_ts = max(started, updated)
        if eff_ts <= 0 or (now - eff_ts) > CODEX_SQLITE_LIVENESS_SEC:
            continue
        detail = _clean_win_path(cwd) or title.strip() or "Codex"
        out.append((eff_ts, tid, detail))
    return out


def _parse_iso_utc(ts_str: str) -> float:
    s = (ts_str or "").strip()
    if not s:
        return 0.0
    try:
        if s.endswith("Z"):
            s = s[:-1] + "+00:00"
        return datetime.fromisoformat(s).timestamp()
    except Exception:
        return 0.0


def _parse_codex_try_again(msg: str, ref_ts: float) -> int:
    m = re.search(r"try again at\s+(\d{1,2}):(\d{2})\s*(AM|PM)", msg or "", re.I)
    if not m:
        return 0
    hh = int(m.group(1)) % 12
    if m.group(3).upper() == "PM":
        hh += 12
    mm = int(m.group(2))
    dt = datetime.fromtimestamp(ref_ts or time.time()).astimezone()
    cand = dt.replace(hour=hh, minute=mm, second=0, microsecond=0).timestamp()
    if cand < (ref_ts or time.time()) - 600:
        cand += 86400
    return int(cand)


def _strip_win_prefix(p: str) -> str:
    s = (p or "").strip()
    if s.startswith("\\\\?\\"):
        s = s[4:]
    return s


def _scan_codex_quota(now: float) -> tuple[dict[str, Any], dict[str, Any] | None]:
    """Reads latest Codex rate_limits from rollout JSONLs and usageLimitExceeded from SQLite."""
    import os

    codex_q: dict[str, Any] = {
        "available": False,
        "used_percent": 0,
        "remaining_percent": 100,
        "window_minutes": 300,
        "resets_at": 0,
        "weekly_used_percent": 0,
        "weekly_resets_at": 0,
        "plan": "",
        "limited": False,
    }
    alert: dict[str, Any] | None = None

    # 1. Collect candidate rollout files from state_5.sqlite (authoritative updated_at) and SESSION_ROOTS
    candidates: dict[str, tuple[float, Path]] = {}

    def _add_candidate(p: Path, ts: float) -> None:
        try:
            key = os.path.normcase(str(p.resolve()))
        except OSError:
            key = os.path.normcase(str(p))
        prev = candidates.get(key)
        if prev is None or ts > prev[0]:
            candidates[key] = (ts, p)

    if CODEX_STATE_DB.is_file():
        try:
            con = sqlite3.connect(CODEX_STATE_DB.resolve().as_uri() + "?mode=ro", uri=True, timeout=0.3)
            try:
                cols = {r[1] for r in con.execute("PRAGMA table_info(threads)").fetchall()}
                if "rollout_path" in cols:
                    rows = con.execute(
                        "SELECT rollout_path, COALESCE(updated_at, 0) FROM threads "
                        "WHERE rollout_path IS NOT NULL AND rollout_path != '' "
                        "ORDER BY updated_at DESC LIMIT 20"
                    ).fetchall()
                    for rp_raw, upd in rows:
                        rp_str = _strip_win_prefix(str(rp_raw or ""))
                        if not rp_str:
                            continue
                        p = Path(rp_str)
                        if not p.is_file():
                            continue
                        db_ts = float(upd or 0)
                        if db_ts > 1e12:
                            db_ts /= 1000.0
                        try:
                            mtime = p.stat().st_mtime
                        except OSError:
                            mtime = 0.0
                        _add_candidate(p, max(db_ts, mtime))
            finally:
                con.close()
        except Exception:
            pass

    session_files: list[tuple[float, Path]] = []
    for root in SESSION_ROOTS:
        if ".codex" not in root.parts and "codex" not in root.name.lower():
            continue
        if not root.is_dir():
            continue
        try:
            for p in root.rglob("*.jsonl"):
                try:
                    session_files.append((p.stat().st_mtime, p))
                except OSError:
                    pass
        except OSError:
            pass
    session_files.sort(key=lambda x: x[0], reverse=True)
    for mtime, p in session_files[:20]:
        _add_candidate(p, mtime)

    ranked_files = sorted(candidates.values(), key=lambda x: x[0], reverse=True)[:20]

    best_rank: tuple[float, int, int, int] | None = None
    best_rl_ts = 0.0
    best_rl: dict[str, Any] | None = None
    codex_aborted_ts = 0.0
    codex_aborted_msg = ""

    for sort_ts, path in ranked_files:
        try:
            size = path.stat().st_size
            with path.open("rb") as f:
                f.seek(max(0, size - 131072))
                tail = f.read().decode("utf-8", "ignore")
        except OSError:
            continue
        last_turn_ev_ts = 0.0
        last_turn_kind = ""
        for line_idx, line in enumerate(tail.splitlines()):
            if "rate_limits" not in line and "turn_aborted" not in line and "task_started" not in line and "task_complete" not in line:
                continue
            try:
                entry = json.loads(line)
            except Exception:
                continue
            p = entry.get("payload") if isinstance(entry, dict) else None
            if not isinstance(p, dict):
                continue
            p_type = p.get("type")
            ev_ts = _parse_iso_utc(str(entry.get("timestamp") or "")) or sort_ts
            if p_type in ("task_started", "task_complete", "turn_aborted"):
                if ev_ts >= last_turn_ev_ts:
                    last_turn_ev_ts = ev_ts
                    last_turn_kind = str(p_type)
                continue
            if not (p_type == "token_count" and isinstance(p.get("rate_limits"), dict)):
                continue
            rl = p["rate_limits"]
            primary = rl.get("primary")
            secondary = rl.get("secondary")
            # Skip empty placeholder records such as {"limit_id": "premium", "primary": null, "secondary": null}
            if not isinstance(primary, dict) and not isinstance(secondary, dict):
                continue
            has_primary = 1 if isinstance(primary, dict) else 0
            is_codex_bucket = 1 if (rl.get("limit_id") in (None, "", "codex")) else 0
            rank = (ev_ts, has_primary, is_codex_bucket, line_idx)
            if best_rank is None or rank > best_rank:
                best_rank = rank
                best_rl_ts = ev_ts
                best_rl = rl
        if last_turn_kind == "turn_aborted" and now - 120 <= last_turn_ev_ts <= now + 30:
            if last_turn_ev_ts > codex_aborted_ts:
                codex_aborted_ts = last_turn_ev_ts
                codex_aborted_msg = "Codex 会话意外中止，请回电脑查看"

    if best_rl is not None:
        primary = best_rl.get("primary") or {}
        secondary = best_rl.get("secondary") or {}
        resets_at = int(primary.get("resets_at") or 0)
        used = int(round(float(primary.get("used_percent") or 0)))
        if resets_at > 0 and now >= resets_at:
            used = 0
        used = max(0, min(100, used))
        w_resets = int(secondary.get("resets_at") or 0)
        w_used = int(round(float(secondary.get("used_percent") or 0)))
        if w_resets > 0 and now >= w_resets:
            w_used = 0
        w_used = max(0, min(100, w_used))

        primary_limited = used >= 100 and (resets_at == 0 or now < resets_at)
        weekly_limited = w_used >= 100 and (w_resets == 0 or now < w_resets)
        limited = primary_limited or weekly_limited
        eff_resets_at = w_resets if (weekly_limited and not primary_limited and w_resets > 0) else resets_at
        remaining = 0 if weekly_limited else max(0, 100 - used)

        codex_q.update({
            "available": True,
            "used_percent": used,
            "remaining_percent": remaining,
            "window_minutes": int(primary.get("window_minutes") or 300),
            "resets_at": eff_resets_at,
            "weekly_used_percent": w_used,
            "weekly_resets_at": w_resets,
            "plan": str(best_rl.get("plan_type") or ""),
            "limited": limited,
        })

    # 2. SQLite recent usageLimitExceeded error
    if CODEX_HISTORY_DB.is_file():
        try:
            con = sqlite3.connect(CODEX_HISTORY_DB.resolve().as_uri() + "?mode=ro", uri=True, timeout=0.3)
            try:
                cols = {r[1] for r in con.execute("PRAGMA table_info(thread_turns)").fetchall()}
                if "error_json" in cols:
                    row = con.execute(
                        "SELECT status, error_json, COALESCE(completed_at, started_at, 0) "
                        "FROM thread_turns "
                        "WHERE error_json IS NOT NULL AND error_json != '' "
                        "AND (error_json LIKE '%usageLimitExceeded%' OR error_json LIKE '%usage_limit_exceeded%') "
                        "ORDER BY COALESCE(completed_at, started_at, 0) DESC, rowid DESC LIMIT 1"
                    ).fetchone()
                    if row:
                        err_ts = float(row[2] or 0)
                        if err_ts > 1e12:
                            err_ts /= 1000.0
                        msg = ""
                        try:
                            msg = str(json.loads(row[1]).get("message") or "")
                        except Exception:
                            msg = str(row[1])
                        parsed_reset = _parse_codex_try_again(msg, err_ts or now)
                        if codex_q["resets_at"] > now and (parsed_reset == 0 or abs(codex_q["resets_at"] - parsed_reset) <= 180):
                            reset_at = codex_q["resets_at"]
                        else:
                            reset_at = parsed_reset or codex_q["resets_at"]

                        still_cooling = (
                            (reset_at > 0 and now < reset_at and (err_ts == 0 or now - err_ts <= 7 * 86400))
                            or (reset_at == 0 and err_ts > 0 and now - err_ts <= 900)
                        )
                        recovered_after_err = (
                            best_rl is not None
                            and best_rl_ts > err_ts + 5
                            and not codex_q["limited"]
                        )
                        if still_cooling and not recovered_after_err:
                            codex_q["available"] = True
                            codex_q["used_percent"] = 100
                            codex_q["remaining_percent"] = 0
                            codex_q["limited"] = True
                            if reset_at:
                                codex_q["resets_at"] = reset_at
                            if err_ts > 0 and now - err_ts <= 900:
                                reset_clock = (
                                    datetime.fromtimestamp(reset_at).astimezone().strftime("%H:%M")
                                    if reset_at else "稍后"
                                )
                                alert = {
                                    "type": "rate_limit",
                                    "agent": "codex",
                                    "title": "Codex 额度已满",
                                    "message": f"预计 {reset_clock} 恢复",
                                    "reset_at": reset_at,
                                }
                    # Also detect recent non-rate-limit failed/interrupted turns
                    if alert is None:
                        fail_row = con.execute(
                            "SELECT status, error_json, COALESCE(completed_at, started_at, 0) "
                            "FROM thread_turns "
                            "WHERE status IN ('failed', 'interrupted') "
                            "ORDER BY COALESCE(completed_at, started_at, 0) DESC, rowid DESC LIMIT 1"
                        ).fetchone()
                        if fail_row:
                            f_ts = float(fail_row[2] or 0)
                            if f_ts > 1e12:
                                f_ts /= 1000.0
                            err_raw = str(fail_row[1] or "")
                            if ("usageLimitExceeded" not in err_raw and "usage_limit_exceeded" not in err_raw
                                    and now - 120 <= f_ts <= now + 30):
                                f_msg = ""
                                try:
                                    f_msg = str(json.loads(err_raw).get("message") or "")
                                except Exception:
                                    f_msg = err_raw
                                if f_ts > codex_aborted_ts:
                                    codex_aborted_ts = f_ts
                                    codex_aborted_msg = (f_msg.strip()[:48] if f_msg.strip() else "Codex 任务意外中断，请回电脑查看")
            finally:
                con.close()
        except Exception:
            pass

    if alert is None and codex_aborted_ts > 0 and (best_rl is None or codex_aborted_ts >= best_rl_ts - 2):
        alert = {
            "type": "aborted",
            "agent": "codex",
            "title": "Codex 任务突然停止",
            "message": codex_aborted_msg or "Codex 会话意外中断，请回电脑查看",
            "reset_at": 0,
        }

    return codex_q, alert


def _scan_antigravity_quota_and_alert(now: float) -> tuple[dict[str, Any], dict[str, Any] | None]:
    """Scans Antigravity transcripts for ask_question/approval stalls, HTTP 429 cooldowns, and local 5h calls."""
    ag_q: dict[str, Any] = {
        "available": ANTIGRAVITY_BRAIN_ROOT.is_dir(),
        "limited": False,
        "resets_at": 0,
        "status_text": "正常可用",
        "recent_5h_calls": 0,
        "recent_5h_tokens": 0,
    }
    alert: dict[str, Any] | None = None
    if not ANTIGRAVITY_BRAIN_ROOT.is_dir():
        return ag_q, None

    files: list[tuple[float, Path]] = []
    try:
        for conv_dir in ANTIGRAVITY_BRAIN_ROOT.iterdir():
            if not conv_dir.is_dir():
                continue
            t = conv_dir / ".system_generated" / "logs" / "transcript.jsonl"
            if t.is_file():
                try:
                    mtime = t.stat().st_mtime
                    if now - mtime <= 86400:
                        files.append((mtime, t))
                except OSError:
                    pass
    except OSError:
        return ag_q, None

    files.sort(key=lambda x: x[0], reverse=True)
    ag_q["available"] = True

    latest_err_ts = 0.0
    latest_err_reset_at = 0
    latest_ok_ts = 0.0
    ag_aborted_ts = 0.0
    ag_aborted_msg = ""
    recent_5h_calls = 0
    recent_5h_tokens = 0
    cutoff_5h = now - 18000

    for idx, (mtime, path) in enumerate(files[:15]):
        is_5h = (now - mtime <= 18000)
        read_bytes = 131072 if is_5h else 65536
        try:
            size = path.stat().st_size
            with path.open("rb") as f:
                f.seek(max(0, size - read_bytes))
                tail = f.read().decode("utf-8", "ignore")
        except OSError:
            continue
        entries: list[dict[str, Any]] = []
        for line in tail.splitlines():
            try:
                o = json.loads(line)
                if isinstance(o, dict):
                    entries.append(o)
            except Exception:
                continue
        if not entries:
            continue

        for o in entries:
            ev_ts = _parse_iso_utc(str(o.get("created_at") or ""))
            err = str(o.get("error") or "")
            if err and any(k in err.lower() for k in ("quota exceeded", "resourceexhausted", "http 429", "exhausted your capacity")):
                ts_val = ev_ts or mtime
                m = re.search(r"reset after\s+(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?", err, re.I)
                reset_at = 0
                if m and any(m.groups()):
                    delta = (int(m.group(1) or 0) * 3600) + (int(m.group(2) or 0) * 60) + int(m.group(3) or 0)
                    reset_at = int(ts_val + delta)
                if ts_val >= latest_err_ts:
                    latest_err_ts = ts_val
                    latest_err_reset_at = reset_at
            elif o.get("type") == "PLANNER_RESPONSE" and not err:
                ts_val = ev_ts or mtime
                if ts_val > latest_ok_ts:
                    latest_ok_ts = ts_val
                if is_5h:
                    if ev_ts == 0.0 or (cutoff_5h <= ev_ts <= now + 60):
                        recent_5h_calls += 1
                        recent_5h_tokens += (
                            int(o.get("input_tokens") or 0)
                            + int(o.get("output_tokens") or 0)
                            + int(o.get("cache_read_tokens") or 0)
                        )

        # Check pending ask_question / RequestFeedback at tail of active conversation
        if idx < 5 and now - mtime <= 300 and alert is None:
            last = entries[-1]
            if last.get("type") == "PLANNER_RESPONSE" and isinstance(last.get("tool_calls"), list):
                for tc in last["tool_calls"]:
                    if not isinstance(tc, dict):
                        continue
                    fn = (tc.get("function") or {}).get("name") or tc.get("name") or ""
                    args_raw = tc.get("args") or (tc.get("function") or {}).get("arguments") or ""
                    args_str = args_raw if isinstance(args_raw, str) else json.dumps(args_raw, ensure_ascii=False)
                    if fn == "ask_question":
                        q_text = "请前往电脑回答问题"
                        try:
                            parsed_args = json.loads(args_str) if isinstance(args_raw, str) else args_raw
                            qs = parsed_args.get("questions") if isinstance(parsed_args, dict) else None
                            if isinstance(qs, str):
                                qs = json.loads(qs)
                            if isinstance(qs, list) and qs and isinstance(qs[0], dict):
                                q_text = str(qs[0].get("question") or q_text)[:48]
                        except Exception:
                            pass
                        alert = {
                            "type": "question",
                            "agent": "antigravity",
                            "title": "Antigravity 提问",
                            "message": q_text,
                            "reset_at": 0,
                        }
                        break
                    if fn in ("write_file", "edit_file") and '"RequestFeedback":true' in args_str.replace(" ", ""):
                        alert = {
                            "type": "approval",
                            "agent": "antigravity",
                            "title": "等待计划审批",
                            "message": "请前往电脑确认执行计划",
                            "reset_at": 0,
                        }
                        break

        # Detect recent non-quota unexpected error / abort at tail of active conversation
        if idx < 5 and now - mtime <= 120:
            non_sys = [e for e in entries if e.get("type") not in ("SYSTEM_MESSAGE", "TOOL_RESPONSE")]
            if non_sys:
                tail_e = non_sys[-1]
                t_type = str(tail_e.get("type") or "")
                t_err = str(tail_e.get("error") or "")
                t_status = str(tail_e.get("status") or "").upper()
                t_ts = _parse_iso_utc(str(tail_e.get("created_at") or "")) or mtime
                is_quota_err = t_err and any(
                    k in t_err.lower() for k in ("quota exceeded", "resourceexhausted", "http 429", "exhausted your capacity")
                )
                is_planner_or_conv_err = (t_type != "TOOL_RESPONSE") and (
                    (bool(t_err) and not is_quota_err) or t_status in ("ERROR", "CANCELLED")
                )
                if is_planner_or_conv_err and now - 120 <= t_ts <= now + 30:
                    if t_ts > ag_aborted_ts:
                        ag_aborted_ts = t_ts
                        ag_aborted_msg = (t_err.strip()[:48] if t_err.strip() else "会话意外中断，请回电脑查看")

    ag_q["recent_5h_calls"] = recent_5h_calls
    ag_q["recent_5h_tokens"] = recent_5h_tokens

    in_cooldown = latest_err_ts > 0 and (
        (latest_err_reset_at > 0 and now < latest_err_reset_at)
        or (latest_err_reset_at == 0 and now - latest_err_ts <= 900)
    )
    recovered = latest_ok_ts > latest_err_ts + 5
    if in_cooldown and not recovered:
        ag_q["limited"] = True
        ag_q["resets_at"] = latest_err_reset_at
        ag_q["status_text"] = "已受限"
        if now - latest_err_ts <= 900 and alert is None:
            reset_clock = (
                datetime.fromtimestamp(latest_err_reset_at).astimezone().strftime("%H:%M")
                if latest_err_reset_at else "稍后"
            )
            alert = {
                "type": "rate_limit",
                "agent": "antigravity",
                "title": "Antigravity 额度受限",
                "message": f"预计 {reset_clock} 恢复" if latest_err_reset_at else "模型配额已用尽",
                "reset_at": latest_err_reset_at,
            }
    else:
        ag_q["status_text"] = f"正常 · {recent_5h_calls}次" if recent_5h_calls > 0 else "正常可用"

    if alert is None and ag_aborted_ts > 0 and ag_aborted_ts >= latest_ok_ts:
        alert = {
            "type": "aborted",
            "agent": "antigravity",
            "title": "Antigravity 任务突然停止",
            "message": ag_aborted_msg or "会话意外中断，请回电脑查看",
            "reset_at": 0,
        }

    return ag_q, alert


def scan_sessions(window: int) -> dict[str, Any]:
    now = time.time()
    recent: list[tuple[float, Path]] = []
    for f in _session_files():
        try:
            mtime = f.stat().st_mtime
        except OSError:
            continue
        if now - mtime <= window:
            recent.append((mtime, f))

    # Recent is not running. Only files still being written to count as work in progress; the
    # rest are finished turns. Counting them was how an idle desk showed 开发中 for 15 minutes.
    running: list[tuple[float, Path]] = []
    for mtime, f in recent:
        if now - mtime > LIVENESS_SEC:
            continue
        if _turn_finished(f):
            continue          # the turn is over; the file is just being written to afterwards
        running.append((mtime, f))

    agents: list[str] = []
    latest_ts = 0.0
    latest_detail = ""
    seen_names: list[str] = []
    for mtime, f in running:
        seen_names.append(f.name)
        agent = _agent_of(f)
        if agent and agent not in agents:
            agents.append(agent)
        if mtime >= latest_ts:
            latest_ts = mtime
            latest_detail = _project_name(f)

    extra_active = 0
    for eff_ts, tid, detail in _scan_codex_sqlite(now):
        if any(tid in name for name in seen_names):
            continue
        extra_active += 1
        if "codex" not in agents:
            agents.append("codex")
        if eff_ts >= latest_ts:
            latest_ts = eff_ts
            latest_detail = detail

    total_active = len(running) + extra_active
    return {
        "active": total_active,
        # Which programs are running, so the panel can show a mark per agent instead of
        # guessing from the project name.
        "agents": agents,
        "detail": latest_detail if total_active > 0 else "",
        "latest_age": int(max(0.0, now - latest_ts)) if total_active > 0 else None,
    }


def compute(window: int) -> dict[str, Any]:
    with _lock:
        manual = dict(_manual)

    ttl = PUSH_TTL_SEC.get(manual.get("status") or "", 0)
    ready = bool(manual) and ttl > 0 and (time.time() - manual.get("ts", 0) <= ttl)
    scan = scan_sessions(window)

    if ready:
        # A push speaks for one agent; the scan sees the rest. Believing only the pusher is how a
        # running Codex stayed invisible behind a quiet DSH — worse, the panel could read 空闲
        # while another agent was plainly working, because the pusher's "idle" was taken as the
        # whole truth. Merge instead: activity from either side counts, and the marks are the
        # union of the agents each side can see.
        push_agents = list(manual.get("agents") or [])
        if not push_agents and _bridge_just_spoke():
            push_agents = ["dsh"]     # an unnamed push from the bridge still has an owner
        push_live = manual.get("status") == "developing"
        scan_live = scan["active"] > 0

        status = "developing" if (push_live or scan_live) else "idle"
        # max(), not sum: a hook push and the scan can both be describing the same session.
        active = max(int(manual.get("active") or 0), int(scan["active"] or 0))
        detail = ((manual.get("detail") if push_live else "")
                  or scan["detail"] or manual.get("detail") or "")
        agents = sorted({a for a in push_agents + list(scan["agents"]) if a})
        source = "hook+scan" if scan_live else "hook"
    else:
        active = scan["active"]
        status = "developing" if active else "idle"
        detail = scan["detail"]
        agents = scan["agents"]
        source = "sessions"

    # A client that still claims "waiting" is not believed: we cannot distinguish it from a
    # finished turn, and a panel that shows the wrong urgent state is worse than a quiet one.
    if status != "developing":
        status = "idle"

    now = time.time()
    codex_q, codex_alert = _scan_codex_quota(now)
    ag_q, ag_alert = _scan_antigravity_quota_and_alert(now)

    push_alert = manual.get("alert") if (ready and isinstance(manual.get("alert"), dict)) else None
    alert = push_alert or ag_alert or codex_alert

    payload: dict[str, Any] = {
        "active": max(0, active),
        "waiting": 0,
        "status": status,
        "agents": agents if status != "idle" else [],
        "detail": (detail or "")[:80],
        "source": source,
        "updated": datetime.now().astimezone().isoformat(timespec="seconds"),
        "quota": {
            "codex": codex_q,
            "antigravity": ag_q,
        },
        "alert": alert,
    }
    if INCLUDE_PC_METRICS and pc_metrics is not None:
        payload["pc"] = pc_metrics.get_pc_metrics()
    return payload


class Handler(BaseHTTPRequestHandler):
    server_version = "rear-status/1.0"
    window = 900

    def _answer(self, wait: float, since: str) -> None:
        """Send a reading, holding the request open until it changes (long poll)."""
        first = compute(self.window)
        agent_sig = _agent_signature(first)
        full_sig = _full_signature(first)
        if wait <= 0 or (since and since != agent_sig):
            self._send_json(first)
            return

        version = _version
        deadline = time.time() + wait
        rescanned = time.time()

        while time.time() < deadline:
            time.sleep(self.POLL_STEP_SEC)
            if _version != version:
                break                      # a push landed: answer with it
            if time.time() - rescanned >= self.RESCAN_SEC:
                rescanned = time.time()
                if _full_signature(compute(self.window)) != full_sig:
                    break                  # the session scan or PC metrics moved
        self._send_json(compute(self.window))

    def _send_json(self, payload: dict[str, Any]) -> None:
        body = json.dumps(payload, ensure_ascii=False) + "\n"
        self._send(200, body.encode("utf-8"), "application/json; charset=utf-8")

    def _send(self, code: int, body: bytes, ctype: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        try:
            self.wfile.write(body)
        except OSError:
            pass

    # How long a request may be held open waiting for a change.
    MAX_WAIT_SEC = 25.0
    POLL_STEP_SEC = 0.15
    RESCAN_SEC = 2.0

    def do_GET(self) -> None:  # noqa: N802
        path, _, query = self.path.partition("?")
        if path in ("/status.json", "/", "/status"):
            self._answer(_wait_seconds(query, self.MAX_WAIT_SEC), _query_param(query, "since"))
        elif path == "/health":
            self._send(200, b"ok\n", "text/plain; charset=utf-8")
        else:
            self._send(404, b'{"error":"not found"}\n', "application/json")

    def do_POST(self) -> None:  # noqa: N802
        global _version
        if self.path.split("?")[0] != "/push":
            self._send(404, b'{"error":"not found"}\n', "application/json")
            return
        try:
            n = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(min(n, 64 * 1024)) if n else b"{}"
            data = json.loads(raw.decode("utf-8") or "{}")
            if not isinstance(data, dict):
                raise ValueError("body must be a JSON object")
        except Exception as e:
            self._send(400, json.dumps({"error": str(e)}).encode(), "application/json")
            return
        with _lock:
            _manual.clear()
            _manual.update({k: data.get(k) for k in ("status", "detail", "active", "waiting")})
            # A push names the program it speaks for; that is what the panel's marks show.
            agent = data.get("agent")
            _manual["agents"] = [str(agent).strip().lower()] if agent else []
            if isinstance(data.get("alert"), dict):
                _manual["alert"] = data.get("alert")
            elif data.get("status") in ("approval", "question", "rate_limit"):
                _manual["alert"] = {
                    "type": str(data.get("status")),
                    "agent": str(agent or "codex").strip().lower(),
                    "title": str(data.get("title") or "需要处理"),
                    "message": str(data.get("detail") or ""),
                    "reset_at": int(data.get("reset_at") or 0),
                }
            _manual["ts"] = time.time()
            _version += 1
        body = json.dumps(compute(self.window), ensure_ascii=False) + "\n"
        self._send(200, body.encode("utf-8"), "application/json; charset=utf-8")

    def do_OPTIONS(self) -> None:  # noqa: N802
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()

    def log_message(self, fmt: str, *args: Any) -> None:
        if sys.stderr is None:
            return
        stamp = datetime.now().strftime("%H:%M:%S.%f")[:-3]
        try:
            sys.stderr.write("%s %s - %s\n" % (stamp, self.address_string(), fmt % args))
        except OSError:
            pass


def local_ips() -> list[str]:
    ips = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ips.add(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127."):
                ips.add(ip)
    except OSError:
        pass
    return sorted(ips)


class Server(ThreadingHTTPServer):
    """HTTP server that treats a dropped long poll as normal, not as an error.

    The phone holds a request open by design and drops it when the app is reinstalled or the
    Wi-Fi dozes; printing a traceback for that buries the events worth reading.
    """

    daemon_threads = True

    def handle_error(self, request: object, client_address: tuple[str, int]) -> None:
        exc = sys.exc_info()[1]
        if isinstance(exc, (ConnectionResetError, BrokenPipeError)):
            return
        super().handle_error(request, client_address)


def main() -> int:
    global INCLUDE_PC_METRICS
    ap = argparse.ArgumentParser(description="publish coding-agent & PC status for Xiaomi HyperOS")
    ap.add_argument("--port", type=int, default=8770)
    ap.add_argument("--bind", default="127.0.0.1")
    ap.add_argument("--window", type=int, default=WINDOW_SEC)
    ap.add_argument("--once", action="store_true")
    ap.add_argument("--no-pc", action="store_true", help="disable PC CPU/RAM/GPU metrics")
    args = ap.parse_args()

    INCLUDE_PC_METRICS = not args.no_pc
    if INCLUDE_PC_METRICS and pc_metrics is not None and not args.once:
        pc_metrics.start_background_sampler()

    if args.once:
        print(json.dumps(compute(args.window), ensure_ascii=False, indent=2))
        return 0

    Handler.window = args.window
    httpd = Server((args.bind, args.port), Handler)
    print("rear status daemon on http://%s:%d/status.json" % (args.bind, args.port), flush=True)
    for ip in local_ips():
        print("  phone URL:  http://%s:%d/status.json" % (ip, args.port), flush=True)
    print('  push hook:  POST /push {"status":"waiting","detail":"..."}', flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("bye", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
