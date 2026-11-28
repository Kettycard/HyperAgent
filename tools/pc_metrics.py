#!/usr/bin/env python3
"""PC hardware metrics collector (CPU, RAM, GPU, VRAM, Temperature).

Runs a lightweight background sampler so HTTP /status.json requests never block.
Works with zero mandatory third-party packages (uses psutil if available, otherwise
falls back to Windows ctypes APIs; supports NVIDIA via nvidia-smi and AMD/Intel/Windows
GPUs via ADL2 + Windows PDH + Registry).
"""

from __future__ import annotations

import ctypes
import json
import os
import platform
import re
import shutil
import socket
import subprocess
import threading
import time
from typing import Any

try:
    import psutil  # type: ignore
except ImportError:
    psutil = None

IS_WINDOWS = platform.system() == "Windows"

_SAMPLE_INTERVAL_SEC = 2.0
_lock = threading.Lock()
_started = False
_snapshot: dict[str, Any] = {}


def shorten_gpu_name(name: str) -> str:
    """Shortens GPU marketing name for compact notification/island display."""
    s = (name or "").strip()
    if not s:
        return ""
    for prefix in ("NVIDIA GeForce ", "NVIDIA ", "AMD Radeon(TM) ", "AMD Radeon ", "Intel(R) ", "Intel "):
        if s.startswith(prefix):
            s = s[len(prefix):]
            break
    s = re.sub(r"\s+", " ", s).strip()
    return s[:28]


def _default_snapshot() -> dict[str, Any]:
    return {
        "host": socket.gethostname(),
        "cpu_percent": 0,
        "mem_percent": 0,
        "mem_used_gb": 0.0,
        "mem_total_gb": 0.0,
        "gpu_available": False,
        "gpu_name": "",
        "gpu_percent": 0,
        "vram_used_gb": 0.0,
        "vram_total_gb": 0.0,
        "gpu_temp_c": None,
    }


# ── CPU & Memory fallback (Windows ctypes) ───────────────────────────────────

class _FILETIME(ctypes.Structure):
    _fields_ = [("dwLowDateTime", ctypes.c_uint32), ("dwHighDateTime", ctypes.c_uint32)]


class _MEMORYSTATUSEX(ctypes.Structure):
    _fields_ = [
        ("dwLength", ctypes.c_uint32),
        ("dwMemoryLoad", ctypes.c_uint32),
        ("ullTotalPhys", ctypes.c_uint64),
        ("ullAvailPhys", ctypes.c_uint64),
        ("ullTotalPageFile", ctypes.c_uint64),
        ("ullAvailPageFile", ctypes.c_uint64),
        ("ullTotalVirtual", ctypes.c_uint64),
        ("ullAvailVirtual", ctypes.c_uint64),
        ("ullAvailExtendedVirtual", ctypes.c_uint64),
    ]


_prev_cpu_times: tuple[int, int, int] | None = None


def _ft_to_int(ft: _FILETIME) -> int:
    return (ft.dwHighDateTime << 32) | ft.dwLowDateTime


def _read_cpu_mem_ctypes() -> tuple[int, int, float, float]:
    global _prev_cpu_times
    cpu_pct = 0
    mem_pct = 0
    mem_used_gb = 0.0
    mem_total_gb = 0.0
    if not IS_WINDOWS:
        return cpu_pct, mem_pct, mem_used_gb, mem_total_gb
    try:
        k32 = ctypes.windll.kernel32
        idle, kernel, user = _FILETIME(), _FILETIME(), _FILETIME()
        if k32.GetSystemTimes(ctypes.byref(idle), ctypes.byref(kernel), ctypes.byref(user)):
            i_val, k_val, u_val = _ft_to_int(idle), _ft_to_int(kernel), _ft_to_int(user)
            if _prev_cpu_times is not None:
                di = i_val - _prev_cpu_times[0]
                dk = k_val - _prev_cpu_times[1]
                du = u_val - _prev_cpu_times[2]
                total = dk + du
                if total > 0:
                    cpu_pct = int(round(max(0.0, min(100.0, (total - di) * 100.0 / total))))
            _prev_cpu_times = (i_val, k_val, u_val)

        ms = _MEMORYSTATUSEX()
        ms.dwLength = ctypes.sizeof(_MEMORYSTATUSEX)
        if k32.GlobalMemoryStatusEx(ctypes.byref(ms)):
            total_b = ms.ullTotalPhys
            avail_b = ms.ullAvailPhys
            used_b = max(0, total_b - avail_b)
            mem_pct = int(ms.dwMemoryLoad)
            mem_total_gb = round(total_b / (1024 ** 3), 1)
            mem_used_gb = round(used_b / (1024 ** 3), 1)
    except Exception:
        pass
    return cpu_pct, mem_pct, mem_used_gb, mem_total_gb


def _read_cpu_mem() -> tuple[int, int, float, float]:
    if psutil is not None:
        try:
            cpu_pct = int(round(max(0.0, min(100.0, psutil.cpu_percent(interval=None)))))
            vm = psutil.virtual_memory()
            mem_pct = int(round(vm.percent))
            mem_total_gb = round(vm.total / (1024 ** 3), 1)
            mem_used_gb = round((vm.total - vm.available) / (1024 ** 3), 1)
            return cpu_pct, mem_pct, mem_used_gb, mem_total_gb
        except Exception:
            pass
    return _read_cpu_mem_ctypes()


# ── NVIDIA Probe ─────────────────────────────────────────────────────────────

def _find_nvidia_smi() -> str | None:
    p = shutil.which("nvidia-smi")
    if p:
        return p
    if IS_WINDOWS:
        for cand in (
            r"C:\Windows\System32\nvidia-smi.exe",
            r"C:\Program Files\NVIDIA Corporation\NVSMI\nvidia-smi.exe",
        ):
            if os.path.isfile(cand):
                return cand
    return None


_NVIDIA_SMI = _find_nvidia_smi()


def _probe_nvidia() -> dict[str, Any] | None:
    if not _NVIDIA_SMI:
        return None
    try:
        kwargs: dict[str, Any] = {
            "capture_output": True,
            "text": True,
            "timeout": 2.0,
        }
        if IS_WINDOWS:
            kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
        res = subprocess.run(
            [
                _NVIDIA_SMI,
                "--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu",
                "--format=csv,noheader,nounits",
            ],
            **kwargs,
        )
        if res.returncode != 0 or not res.stdout.strip():
            return None
        line = res.stdout.strip().splitlines()[0]
        parts = [x.strip() for x in line.split(",")]
        if len(parts) < 5:
            return None
        name = shorten_gpu_name(parts[0])
        util = int(float(parts[1]))
        mem_used_gb = round(float(parts[2]) / 1024.0, 1)
        mem_total_gb = round(float(parts[3]) / 1024.0, 1)
        temp_c = int(float(parts[4])) if parts[4] not in ("", "[N/A]", "N/A") else None
        return {
            "gpu_available": True,
            "gpu_name": name,
            "gpu_percent": max(0, min(100, util)),
            "vram_used_gb": mem_used_gb,
            "vram_total_gb": mem_total_gb,
            "gpu_temp_c": temp_c,
        }
    except Exception:
        return None


# ── AMD ADL2 + Windows Registry + PDH Probe ──────────────────────────────────

class _ADLAdapterInfo(ctypes.Structure):
    _fields_ = [
        ("iSize", ctypes.c_int),
        ("iAdapterIndex", ctypes.c_int),
        ("strUDID", ctypes.c_char * 256),
        ("iBusNumber", ctypes.c_int),
        ("iDeviceNumber", ctypes.c_int),
        ("iFunctionNumber", ctypes.c_int),
        ("iVendorID", ctypes.c_int),
        ("strAdapterName", ctypes.c_char * 256),
        ("strDisplayName", ctypes.c_char * 256),
        ("iPresent", ctypes.c_int),
        ("iExist", ctypes.c_int),
        ("strDriverPath", ctypes.c_char * 256),
        ("strDriverPathExt", ctypes.c_char * 256),
        ("strPNPString", ctypes.c_char * 256),
        ("iOSDisplayIndex", ctypes.c_int),
    ]


class _ADLSensor(ctypes.Structure):
    _fields_ = [("supported", ctypes.c_int), ("value", ctypes.c_int)]


class _ADLPMLogDataOutput(ctypes.Structure):
    _fields_ = [("size", ctypes.c_int), ("sensors", _ADLSensor * 256)]


# Keep malloc callback alive at module scope so GC never collects it while ADL2 runs.
_ADL_ALLOC_CB_TYPE = ctypes.CFUNCTYPE(ctypes.c_void_p, ctypes.c_int)
_adl_alloc_cb: Any = None


class _AmdAdlReader:
    """Reads AMD GPU temperature & activity via atiadlxx.dll (ADL2)."""

    _SENSOR_EDGE_TEMP = 8
    _SENSOR_HOTSPOT_TEMP = 9
    _SENSOR_GFX_ACTIVITY = 19

    def __init__(self) -> None:
        self._adl: Any = None
        self._ctx = ctypes.c_void_p()
        self._adapter_idx: int = -1
        self._adapter_name: str = ""
        self._disabled = False

    def _ensure_init(self, preferred_name: str) -> bool:
        global _adl_alloc_cb
        if self._disabled:
            return False
        if self._ctx.value and self._adapter_idx >= 0:
            return True
        if not IS_WINDOWS:
            self._disabled = True
            return False
        try:
            msvcrt = ctypes.cdll.msvcrt
            msvcrt.malloc.argtypes = [ctypes.c_int]
            msvcrt.malloc.restype = ctypes.c_void_p
            if _adl_alloc_cb is None:
                _adl_alloc_cb = _ADL_ALLOC_CB_TYPE(lambda sz: msvcrt.malloc(sz))
            self._adl = ctypes.WinDLL("atiadlxx.dll")
            ctx = ctypes.c_void_p()
            if self._adl.ADL2_Main_Control_Create(_adl_alloc_cb, 1, ctypes.byref(ctx)) != 0:
                self._disabled = True
                return False
            self._ctx = ctx
            n = ctypes.c_int()
            self._adl.ADL2_Adapter_NumberOfAdapters_Get(ctx, ctypes.byref(n))
            if n.value <= 0:
                self._disabled = True
                return False
            arr = (_ADLAdapterInfo * n.value)()
            for item in arr:
                item.iSize = ctypes.sizeof(_ADLAdapterInfo)
            if self._adl.ADL2_Adapter_AdapterInfo_Get(ctx, arr, ctypes.sizeof(arr)) != 0:
                self._disabled = True
                return False
            pref_low = preferred_name.lower()
            chosen_idx = -1
            chosen_name = ""
            for item in arr:
                aname = item.strAdapterName.decode("utf-8", "ignore").strip()
                if not aname:
                    continue
                if pref_low and pref_low in aname.lower():
                    chosen_idx = item.iAdapterIndex
                    chosen_name = aname
                    break
                if chosen_idx < 0 and "graphics" not in aname.lower():
                    chosen_idx = item.iAdapterIndex
                    chosen_name = aname
            if chosen_idx < 0:
                chosen_idx = arr[0].iAdapterIndex
                chosen_name = arr[0].strAdapterName.decode("utf-8", "ignore").strip()
            self._adapter_idx = chosen_idx
            self._adapter_name = chosen_name
            return chosen_idx >= 0
        except Exception:
            self._disabled = True
            return False

    def read(self, preferred_name: str) -> tuple[int | None, int | None]:
        """Returns (gpu_activity_percent_or_None, gpu_temp_c_or_None)."""
        if not self._ensure_init(preferred_name):
            return None, None
        try:
            out = _ADLPMLogDataOutput()
            out.size = ctypes.sizeof(_ADLPMLogDataOutput)
            if self._adl.ADL2_New_QueryPMLogData_Get(self._ctx, self._adapter_idx, ctypes.byref(out)) == 0:
                temp_c: int | None = None
                gfx_pct: int | None = None
                edge = out.sensors[self._SENSOR_EDGE_TEMP]
                hotspot = out.sensors[self._SENSOR_HOTSPOT_TEMP]
                if edge.supported and 0 < edge.value < 130:
                    temp_c = int(edge.value)
                elif hotspot.supported and 0 < hotspot.value < 130:
                    temp_c = int(hotspot.value)
                gfx = out.sensors[self._SENSOR_GFX_ACTIVITY]
                if gfx.supported and 0 <= gfx.value <= 100:
                    gfx_pct = int(gfx.value)
                return gfx_pct, temp_c
        except Exception:
            pass
        return None, None


class _PDH_FMT_COUNTERVALUE_DOUBLE(ctypes.Structure):
    _fields_ = [("CStatus", ctypes.c_uint32), ("doubleValue", ctypes.c_double)]


class _PDH_FMT_COUNTERVALUE_ITEM_DOUBLE(ctypes.Structure):
    _fields_ = [("szName", ctypes.c_wchar_p), ("FmtValue", _PDH_FMT_COUNTERVALUE_DOUBLE)]


class _PDH_FMT_COUNTERVALUE_LARGE(ctypes.Structure):
    _fields_ = [("CStatus", ctypes.c_uint32), ("largeValue", ctypes.c_int64)]


class _PDH_FMT_COUNTERVALUE_ITEM_LARGE(ctypes.Structure):
    _fields_ = [("szName", ctypes.c_wchar_p), ("FmtValue", _PDH_FMT_COUNTERVALUE_LARGE)]


class _PdhGpuReader:
    """Persistent Windows PDH query for GPU Engine utilization and Dedicated VRAM usage."""

    _FMT_DOUBLE = 0x00000200
    _FMT_LARGE = 0x00000400

    def __init__(self) -> None:
        self._pdh: Any = None
        self._query = ctypes.c_void_p()
        self._c_eng = ctypes.c_void_p()
        self._c_mem = ctypes.c_void_p()
        self._ready = False
        self._disabled = False

    def _ensure_init(self) -> bool:
        if self._disabled:
            return False
        if self._ready:
            return True
        if not IS_WINDOWS:
            self._disabled = True
            return False
        try:
            self._pdh = ctypes.WinDLL("pdh.dll")
            q = ctypes.c_void_p()
            if self._pdh.PdhOpenQueryW(None, 0, ctypes.byref(q)) != 0:
                self._disabled = True
                return False
            c_eng = ctypes.c_void_p()
            c_mem = ctypes.c_void_p()
            rc1 = self._pdh.PdhAddEnglishCounterW(q, r"\GPU Engine(*)\Utilization Percentage", 0, ctypes.byref(c_eng))
            rc2 = self._pdh.PdhAddEnglishCounterW(q, r"\GPU Adapter Memory(*)\Dedicated Usage", 0, ctypes.byref(c_mem))
            if rc1 != 0 and rc2 != 0:
                self._pdh.PdhCloseQuery(q)
                self._disabled = True
                return False
            self._query = q
            self._c_eng = c_eng
            self._c_mem = c_mem
            self._pdh.PdhCollectQueryData(self._query)
            self._ready = True
            return True
        except Exception:
            self._disabled = True
            return False

    def read(self) -> tuple[int | None, float | None]:
        """Returns (gpu_percent_or_None, vram_used_gb_or_None) for the primary active GPU."""
        if not self._ensure_init():
            return None, None
        try:
            if self._pdh.PdhCollectQueryData(self._query) != 0:
                return None, None

            # 1. Dedicated VRAM per LUID (pick largest non-zero LUID, which is the discrete GPU).
            vram_by_luid: dict[str, int] = {}
            if self._c_mem.value:
                buf_sz = ctypes.c_uint32(0)
                cnt = ctypes.c_uint32(0)
                self._pdh.PdhGetFormattedCounterArrayW(
                    self._c_mem, self._FMT_LARGE, ctypes.byref(buf_sz), ctypes.byref(cnt), None
                )
                if buf_sz.value > 0:
                    buf = (ctypes.c_byte * buf_sz.value)()
                    if self._pdh.PdhGetFormattedCounterArrayW(
                        self._c_mem, self._FMT_LARGE, ctypes.byref(buf_sz), ctypes.byref(cnt), buf
                    ) == 0:
                        items = ctypes.cast(buf, ctypes.POINTER(_PDH_FMT_COUNTERVALUE_ITEM_LARGE))
                        for i in range(cnt.value):
                            if items[i].FmtValue.CStatus == 0 and items[i].szName:
                                vram_by_luid[items[i].szName] = max(0, int(items[i].FmtValue.largeValue))

            primary_luid = ""
            vram_gb: float | None = None
            if vram_by_luid:
                primary_luid, max_bytes = max(vram_by_luid.items(), key=lambda kv: kv[1])
                vram_gb = round(max_bytes / (1024 ** 3), 1)

            # 2. GPU Engine utilization per (LUID, engtype): sum by engtype across PIDs, take max engine.
            gpu_pct: int | None = None
            if self._c_eng.value:
                buf_sz = ctypes.c_uint32(0)
                cnt = ctypes.c_uint32(0)
                self._pdh.PdhGetFormattedCounterArrayW(
                    self._c_eng, self._FMT_DOUBLE, ctypes.byref(buf_sz), ctypes.byref(cnt), None
                )
                if buf_sz.value > 0:
                    buf = (ctypes.c_byte * buf_sz.value)()
                    if self._pdh.PdhGetFormattedCounterArrayW(
                        self._c_eng, self._FMT_DOUBLE, ctypes.byref(buf_sz), ctypes.byref(cnt), buf
                    ) == 0:
                        items = ctypes.cast(buf, ctypes.POINTER(_PDH_FMT_COUNTERVALUE_ITEM_DOUBLE))
                        eng_totals: dict[str, float] = {}
                        for i in range(cnt.value):
                            if items[i].FmtValue.CStatus != 0 or not items[i].szName:
                                continue
                            name = items[i].szName
                            if primary_luid and primary_luid not in name:
                                continue
                            m = re.search(r"engtype_([A-Za-z0-9_ ]+)", name)
                            eng = m.group(1) if m else "other"
                            eng_totals[eng] = eng_totals.get(eng, 0.0) + max(0.0, float(items[i].FmtValue.doubleValue))
                        if eng_totals:
                            gpu_pct = int(round(max(0.0, min(100.0, max(eng_totals.values())))))
                        else:
                            gpu_pct = 0
            return gpu_pct, vram_gb
        except Exception:
            return None, None


_reg_gpu_cached: tuple[str, float] | None = None


def _read_registry_primary_gpu() -> tuple[str, float]:
    """Reads discrete GPU name and total VRAM (GB) from Windows Registry."""
    global _reg_gpu_cached
    if _reg_gpu_cached is not None:
        return _reg_gpu_cached
    if not IS_WINDOWS:
        _reg_gpu_cached = ("", 0.0)
        return _reg_gpu_cached
    try:
        import winreg

        base = r"SYSTEM\ControlSet001\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}"
        best_name = ""
        best_vram = 0
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base) as root:
            idx = 0
            while True:
                try:
                    sub = winreg.EnumKey(root, idx)
                    idx += 1
                except OSError:
                    break
                if not sub.isdigit():
                    continue
                try:
                    with winreg.OpenKey(root, sub) as k:
                        desc, _ = winreg.QueryValueEx(k, "DriverDesc")
                        if "virtual" in desc.lower():
                            continue
                        try:
                            vram, _ = winreg.QueryValueEx(k, "HardwareInformation.qwMemorySize")
                            vram_int = int(vram)
                        except OSError:
                            vram_int = 0
                        if vram_int > best_vram or (not best_name and desc):
                            best_vram = vram_int
                            best_name = desc
                except OSError:
                    continue
        _reg_gpu_cached = (best_name, round(best_vram / (1024 ** 3), 1) if best_vram > 0 else 0.0)
    except Exception:
        _reg_gpu_cached = ("", 0.0)
    return _reg_gpu_cached


_adl_reader = _AmdAdlReader()
_pdh_reader = _PdhGpuReader()


def _probe_gpu() -> dict[str, Any]:
    nv = _probe_nvidia()
    if nv is not None:
        return nv

    if IS_WINDOWS:
        raw_name, vram_total_gb = _read_registry_primary_gpu()
        pdh_pct, pdh_vram_gb = _pdh_reader.read()
        adl_pct, adl_temp = _adl_reader.read(raw_name)
        if raw_name or pdh_pct is not None or adl_temp is not None:
            gpu_pct = pdh_pct if pdh_pct is not None else (adl_pct if adl_pct is not None else 0)
            if adl_pct is not None and pdh_pct == 0 and adl_pct > 0:
                gpu_pct = adl_pct
            return {
                "gpu_available": True,
                "gpu_name": shorten_gpu_name(raw_name or "GPU"),
                "gpu_percent": max(0, min(100, int(gpu_pct))),
                "vram_used_gb": pdh_vram_gb if pdh_vram_gb is not None else 0.0,
                "vram_total_gb": vram_total_gb,
                "gpu_temp_c": adl_temp,
            }

    return {
        "gpu_available": False,
        "gpu_name": "",
        "gpu_percent": 0,
        "vram_used_gb": 0.0,
        "vram_total_gb": 0.0,
        "gpu_temp_c": None,
    }


def collect_once() -> dict[str, Any]:
    """Synchronously samples CPU, RAM, and GPU metrics."""
    cpu_pct, mem_pct, mem_used_gb, mem_total_gb = _read_cpu_mem()
    gpu = _probe_gpu()
    snap = _default_snapshot()
    snap.update(
        {
            "cpu_percent": cpu_pct,
            "mem_percent": mem_pct,
            "mem_used_gb": mem_used_gb,
            "mem_total_gb": mem_total_gb,
        }
    )
    snap.update(gpu)
    return snap


def _sampler_loop() -> None:
    while True:
        try:
            snap = collect_once()
            with _lock:
                _snapshot.clear()
                _snapshot.update(snap)
        except Exception:
            pass
        time.sleep(_SAMPLE_INTERVAL_SEC)


def start_background_sampler() -> None:
    """Starts the daemon sampler thread once (idempotent)."""
    global _started
    with _lock:
        if _started:
            return
        _started = True
    # Prime CPU/PDH counters once before first snapshot.
    try:
        if psutil is not None:
            psutil.cpu_percent(interval=None)
        _pdh_reader.read()
    except Exception:
        pass
    t = threading.Thread(target=_sampler_loop, name="pc-metrics", daemon=True)
    t.start()


def get_pc_metrics() -> dict[str, Any]:
    """Returns the latest cached PC metrics snapshot (never blocks)."""
    start_background_sampler()
    with _lock:
        if _snapshot:
            return dict(_snapshot)
    snap = collect_once()
    with _lock:
        if not _snapshot:
            _snapshot.update(snap)
        return dict(_snapshot)


if __name__ == "__main__":
    # Warm up differential counters (CPU + PDH) briefly so CLI output shows real readings.
    if psutil is not None:
        psutil.cpu_percent(interval=None)
    _pdh_reader.read()
    time.sleep(0.35)
    print(json.dumps(collect_once(), ensure_ascii=False, indent=2))
