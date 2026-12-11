"""Windows 서비스 제어 (ctypes 로 advapi32 직접 호출, pywin32 불필요)"""
from __future__ import annotations

import ctypes
import time
from ctypes import wintypes

SC_MANAGER_CONNECT = 0x0001
SERVICE_QUERY_STATUS = 0x0004
SERVICE_STOP = 0x0020
DELETE = 0x00010000
SERVICE_CONTROL_STOP = 0x00000001

ERROR_SERVICE_DOES_NOT_EXIST = 1060
ERROR_SERVICE_NOT_ACTIVE = 1062
ERROR_SERVICE_MARKED_FOR_DELETE = 1072

# dwCurrentState
STOPPED = 1
START_PENDING = 2
STOP_PENDING = 3
RUNNING = 4


class SERVICE_STATUS(ctypes.Structure):
    _fields_ = [
        ("dwServiceType", wintypes.DWORD),
        ("dwCurrentState", wintypes.DWORD),
        ("dwControlsAccepted", wintypes.DWORD),
        ("dwWin32ExitCode", wintypes.DWORD),
        ("dwServiceSpecificExitCode", wintypes.DWORD),
        ("dwCheckPoint", wintypes.DWORD),
        ("dwWaitHint", wintypes.DWORD),
    ]


_advapi = None


def _api():
    global _advapi
    if _advapi is None:
        a = ctypes.WinDLL("advapi32", use_last_error=True)
        a.OpenSCManagerW.argtypes = [wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD]
        a.OpenSCManagerW.restype = wintypes.HANDLE  # SC_HANDLE
        a.OpenServiceW.argtypes = [wintypes.HANDLE, wintypes.LPCWSTR, wintypes.DWORD]
        a.OpenServiceW.restype = wintypes.HANDLE
        a.QueryServiceStatus.argtypes = [wintypes.HANDLE, ctypes.POINTER(SERVICE_STATUS)]
        a.QueryServiceStatus.restype = wintypes.BOOL
        a.ControlService.argtypes = [wintypes.HANDLE, wintypes.DWORD, ctypes.POINTER(SERVICE_STATUS)]
        a.ControlService.restype = wintypes.BOOL
        a.DeleteService.argtypes = [wintypes.HANDLE]
        a.DeleteService.restype = wintypes.BOOL
        a.CloseServiceHandle.argtypes = [wintypes.HANDLE]
        a.CloseServiceHandle.restype = wintypes.BOOL
        _advapi = a
    return _advapi


class _Service:
    """with 문으로 서비스 핸들을 열고 닫습니다. 서비스가 없으면 handle 은 None."""

    def __init__(self, name: str, access: int):
        self.name = name
        self.access = access
        self.scm = None
        self.handle = None

    def __enter__(self):
        a = _api()
        self.scm = a.OpenSCManagerW(None, None, SC_MANAGER_CONNECT)
        if not self.scm:
            raise ctypes.WinError(ctypes.get_last_error())
        self.handle = a.OpenServiceW(self.scm, self.name, self.access)
        if not self.handle:
            err = ctypes.get_last_error()
            if err != ERROR_SERVICE_DOES_NOT_EXIST:
                a.CloseServiceHandle(self.scm)
                raise ctypes.WinError(err)
            self.handle = None
        return self

    def __exit__(self, *exc):
        a = _api()
        if self.handle:
            a.CloseServiceHandle(self.handle)
        if self.scm:
            a.CloseServiceHandle(self.scm)
        return False

    def state(self) -> int | None:
        if not self.handle:
            return None
        st = SERVICE_STATUS()
        if not _api().QueryServiceStatus(self.handle, ctypes.byref(st)):
            raise ctypes.WinError(ctypes.get_last_error())
        return st.dwCurrentState


def query_state(name: str) -> int | None:
    """서비스 상태 코드. 서비스가 없으면 None."""
    with _Service(name, SERVICE_QUERY_STATUS) as s:
        return s.state()


def exists(name: str) -> bool:
    return query_state(name) is not None


def stop_and_delete(name: str, timeout: float = 30.0) -> None:
    """서비스를 멈추고 삭제합니다. 서비스가 없으면 아무것도 하지 않습니다."""
    a = _api()
    with _Service(name, SERVICE_QUERY_STATUS | SERVICE_STOP | DELETE) as s:
        if not s.handle:
            return
        st = SERVICE_STATUS()
        if s.state() not in (STOPPED, STOP_PENDING):
            if not a.ControlService(s.handle, SERVICE_CONTROL_STOP, ctypes.byref(st)):
                err = ctypes.get_last_error()
                if err != ERROR_SERVICE_NOT_ACTIVE:
                    raise ctypes.WinError(err)
        deadline = time.monotonic() + timeout
        while s.state() != STOPPED and time.monotonic() < deadline:
            time.sleep(0.3)
        # 멈추지 않았어도 삭제 표시는 해 둡니다 (멈추는 즉시 지워짐)
        if not a.DeleteService(s.handle):
            err = ctypes.get_last_error()
            if err != ERROR_SERVICE_MARKED_FOR_DELETE:
                raise ctypes.WinError(err)


def wait_gone(name: str, timeout: float = 15.0) -> bool:
    """삭제 표시된 서비스가 실제로 사라질 때까지 기다립니다."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if not exists(name):
            return True
        time.sleep(0.3)
    return not exists(name)
