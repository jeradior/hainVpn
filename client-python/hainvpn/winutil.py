"""관리자 권한 상승, 중복 실행 방지, DPI 설정"""
from __future__ import annotations

import ctypes
import subprocess
import sys
from ctypes import wintypes

ERROR_ALREADY_EXISTS = 183
_mutex = None  # 프로세스가 끝날 때까지 핸들을 쥐고 있어야 합니다


def is_admin() -> bool:
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


def relaunch_as_admin() -> bool:
    """UAC 프롬프트로 자기 자신을 관리자 권한으로 다시 실행합니다. 성공하면 True."""
    if getattr(sys, "frozen", False):
        exe = sys.executable  # PyInstaller exe
        params = subprocess.list2cmdline(sys.argv[1:])
    else:
        # python run.py 로 실행한 경우: 콘솔 없는 pythonw 가 있으면 그걸로
        exe = sys.executable.replace("python.exe", "pythonw.exe")
        params = subprocess.list2cmdline([sys.argv[0], *sys.argv[1:]])
    shell32 = ctypes.windll.shell32
    shell32.ShellExecuteW.restype = wintypes.HINSTANCE
    rc = shell32.ShellExecuteW(None, "runas", exe, params, None, 1)
    return (rc or 0) > 32  # 32 이하는 오류 (사용자가 UAC 를 거부한 경우 포함)


def acquire_single_instance(name: str = r"Global\HainVpn.Python.SingleInstance") -> bool:
    global _mutex
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.CreateMutexW.argtypes = [wintypes.LPVOID, wintypes.BOOL, wintypes.LPCWSTR]
    k32.CreateMutexW.restype = wintypes.HANDLE
    _mutex = k32.CreateMutexW(None, True, name)
    return ctypes.get_last_error() != ERROR_ALREADY_EXISTS


def enable_dpi_awareness() -> None:
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)  # PROCESS_SYSTEM_DPI_AWARE
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass
