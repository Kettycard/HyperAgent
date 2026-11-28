#!/usr/bin/env python3
"""Windows tray daemon wrapper for statusd & pc_metrics (packaged as RearStatusDaemon.exe)."""

from __future__ import annotations

import argparse
import ctypes
import json
import os
import sys
import threading
import time
import webbrowser
from pathlib import Path
from typing import Any

# Ensure bundled or local tools/ modules are importable
_BASE_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
if str(_BASE_DIR) not in sys.path:
    sys.path.insert(0, str(_BASE_DIR))

import pc_metrics
import statusd

APP_NAME = "RearStatusDaemon"
RUN_REG_PATH = r"Software\Microsoft\Windows\CurrentVersion\Run"
MUTEX_NAME = "Local\\RearStatusDaemonMutex"


def _log_dir() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home() / "AppData" / "Local")
    d = base / APP_NAME
    d.mkdir(parents=True, exist_ok=True)
    return d


def _redirect_stdio_for_windowed() -> None:
    """In PyInstaller --windowed mode, sys.stdout/sys.stderr are None; redirect to log file."""
    if sys.stdout is not None and sys.stderr is not None:
        return
    try:
        log_path = _log_dir() / "daemon.log"
        f = open(log_path, "a", encoding="utf-8", buffering=1)
        if sys.stdout is None:
            sys.stdout = f
        if sys.stderr is None:
            sys.stderr = f
    except Exception:
        devnull = open(os.devnull, "w", encoding="utf-8")
        if sys.stdout is None:
            sys.stdout = devnull
        if sys.stderr is None:
            sys.stderr = devnull


def _acquire_single_instance() -> bool:
    if os.name != "nt":
        return True
    try:
        k32 = ctypes.windll.kernel32
        handle = k32.CreateMutexW(None, False, MUTEX_NAME)
        if not handle:
            return True
        if k32.GetLastError() == 183:  # ERROR_ALREADY_EXISTS
            return False
        # Keep handle referenced for process lifetime
        globals()["_mutex_handle"] = handle
    except Exception:
        pass
    return True


def _preferred_url(port: int) -> str:
    ips = statusd.local_ips()
    ip = ips[0] if ips else "127.0.0.1"
    for cand in ips:
        if cand.startswith(("192.168.", "10.")):
            ip = cand
            break
    return f"http://{ip}:{port}/status.json"


def _copy_to_clipboard(text: str) -> None:
    try:
        import subprocess
        subprocess.run(["clip"], input=text.encode("utf-16-le"), check=True,
                       creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000))
    except Exception:
        pass


def _autostart_cmd() -> str:
    if getattr(sys, "frozen", False):
        return f'"{sys.executable}"'
    pythonw = Path(sys.executable).with_name("pythonw.exe")
    exe = str(pythonw if pythonw.exists() else sys.executable)
    return f'"{exe}" "{Path(__file__).resolve()}"'


def _is_autostart_enabled() -> bool:
    if os.name != "nt":
        return False
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_REG_PATH, 0, winreg.KEY_READ) as k:
            val, _ = winreg.QueryValueEx(k, APP_NAME)
            return bool(val)
    except OSError:
        return False


def _set_autostart(enabled: bool) -> None:
    if os.name != "nt":
        return
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_REG_PATH, 0, winreg.KEY_SET_VALUE) as k:
            if enabled:
                winreg.SetValueEx(k, APP_NAME, 0, winreg.REG_SZ, _autostart_cmd())
            else:
                try:
                    winreg.DeleteValue(k, APP_NAME)
                except FileNotFoundError:
                    pass
    except OSError:
        pass


def _make_tray_image(color_hex: str):
    from PIL import Image, ImageDraw
    size = 64
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    draw.ellipse((4, 4, size - 4, size - 4), fill=(20, 22, 29, 255))
    draw.ellipse((7, 7, size - 7, size - 7), outline=color_hex, width=6)
    draw.ellipse((22, 22, size - 22, size - 22), fill=color_hex)
    return img


def _format_summary(snap: dict[str, Any]) -> str:
    word = "开发中" if snap.get("status") == "developing" else "空闲"
    pc = snap.get("pc") or {}
    if not pc:
        return f"状态: {word}"
    parts = [f"{word}", f"CPU {pc.get('cpu_percent', 0)}%", f"RAM {pc.get('mem_percent', 0)}%"]
    if pc.get("gpu_available"):
        temp = pc.get("gpu_temp_c")
        t_str = f" {temp}°C" if temp is not None else ""
        parts.append(f"GPU {pc.get('gpu_percent', 0)}%{t_str}")
    return " · ".join(parts)


def _show_error_box(title: str, msg: str) -> None:
    if os.name != "nt":
        return
    try:
        ctypes.windll.user32.MessageBoxW(None, msg, title, 0x10)  # MB_ICONERROR
    except Exception:
        pass


def run_tray(args: argparse.Namespace) -> int:
    import pystray

    statusd.INCLUDE_PC_METRICS = not args.no_pc
    if statusd.INCLUDE_PC_METRICS:
        pc_metrics.start_background_sampler()
    statusd.Handler.window = args.window

    try:
        httpd = statusd.Server((args.bind, args.port), statusd.Handler)
    except OSError as e:
        err_msg = (
            f"无法监听端口 {args.port}（{e}）。\n\n"
            "可能有旧版 statusd / pythonw 进程正在占用该端口，请先结束旧进程后再启动，"
            "或使用 --port 指定其他端口。"
        )
        print(err_msg, file=sys.stderr)
        _show_error_box("RearStatusDaemon 启动失败", err_msg)
        return 1

    srv_thread = threading.Thread(target=httpd.serve_forever, name="http-server", daemon=True)
    srv_thread.start()

    url = _preferred_url(args.port)
    stop_event = threading.Event()
    state_label = {"text": "背屏亮点服务运行中"}

    def on_copy(_icon, _item):
        _copy_to_clipboard(url)

    def on_open_web(_icon, _item):
        webbrowser.open(f"http://127.0.0.1:{args.port}/status.json")

    def on_toggle_autostart(icon, _item):
        _set_autostart(not _is_autostart_enabled())
        icon.update_menu()

    def on_open_log(_icon, _item):
        try:
            os.startfile(str(_log_dir()))
        except Exception:
            pass

    def on_quit(icon, _item):
        stop_event.set()
        try:
            httpd.shutdown()
            httpd.server_close()
        except Exception:
            pass
        icon.stop()

    menu = pystray.Menu(
        pystray.MenuItem(lambda _item: state_label["text"], None, enabled=False),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem(f"复制手机地址 ({url})", on_copy),
        pystray.MenuItem("浏览器打开 /status.json", on_open_web),
        pystray.MenuItem("开机自启", on_toggle_autostart, checked=lambda _item: _is_autostart_enabled()),
        pystray.MenuItem("打开日志目录", on_open_log),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem("退出", on_quit),
    )

    icon = pystray.Icon(APP_NAME, _make_tray_image("#60A5FA"), f"背屏亮点 · {url}", menu)

    def updater():
        last_color = ""
        while not stop_event.wait(3.0):
            try:
                snap = statusd.compute(args.window)
                summary = _format_summary(snap)
                state_label["text"] = summary
                icon.title = f"背屏亮点 | {summary}"
                color = "#3DDC84" if snap.get("status") == "developing" else "#60A5FA"
                if color != last_color:
                    last_color = color
                    icon.icon = _make_tray_image(color)
            except Exception:
                pass

    threading.Thread(target=updater, name="tray-updater", daemon=True).start()
    icon.run()
    return 0


def main() -> int:
    _redirect_stdio_for_windowed()
    ap = argparse.ArgumentParser(description="Rear Screen Status Daemon (Tray & CLI)")
    ap.add_argument("--port", type=int, default=8770)
    ap.add_argument("--bind", default="0.0.0.0")
    ap.add_argument("--window", type=int, default=statusd.WINDOW_SEC)
    ap.add_argument("--once", action="store_true")
    ap.add_argument("--no-pc", action="store_true")
    ap.add_argument("--no-tray", action="store_true")
    args = ap.parse_args()

    if args.once:
        statusd.INCLUDE_PC_METRICS = not args.no_pc
        print(json.dumps(statusd.compute(args.window), ensure_ascii=False, indent=2))
        return 0

    if args.no_tray:
        statusd.INCLUDE_PC_METRICS = not args.no_pc
        if statusd.INCLUDE_PC_METRICS:
            pc_metrics.start_background_sampler()
        statusd.Handler.window = args.window
        httpd = statusd.Server((args.bind, args.port), statusd.Handler)
        print(f"rear status daemon on http://{args.bind}:{args.port}/status.json", flush=True)
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            pass
        return 0

    if not _acquire_single_instance():
        return 0
    return run_tray(args)


if __name__ == "__main__":
    raise SystemExit(main())
