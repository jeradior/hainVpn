"""터널 어댑터(hain)의 송수신 바이트를 읽어 초당 속도를 계산합니다.

WireGuard for Windows 는 터널 이름과 같은 이름("hain")의 네트워크 어댑터를 만듭니다.
iphlpapi 의 ConvertInterfaceAliasToLuid → GetIfEntry2 로 그 어댑터의
InOctets(받은 바이트 = 다운로드), OutOctets(보낸 바이트 = 업로드)를 읽습니다.
작업 관리자 네트워크 그래프와 같은 값입니다.
"""
from __future__ import annotations

import ctypes
import time
from collections import deque
from ctypes import c_ubyte, c_uint16, c_uint32, c_uint64

from hainvpn import config_store

HISTORY_SECONDS = 60


class GUID(ctypes.Structure):
    _fields_ = [("Data1", c_uint32), ("Data2", c_uint16), ("Data3", c_uint16), ("Data4", c_ubyte * 8)]


class MIB_IF_ROW2(ctypes.Structure):
    """netioapi.h 의 MIB_IF_ROW2 (크기 1352 바이트). WCHAR 는 플랫폼 무관하게 2바이트로 정의."""

    _fields_ = [
        ("InterfaceLuid", c_uint64),
        ("InterfaceIndex", c_uint32),
        ("InterfaceGuid", GUID),
        ("Alias", c_uint16 * 257),
        ("Description", c_uint16 * 257),
        ("PhysicalAddressLength", c_uint32),
        ("PhysicalAddress", c_ubyte * 32),
        ("PermanentPhysicalAddress", c_ubyte * 32),
        ("Mtu", c_uint32),
        ("Type", c_uint32),
        ("TunnelType", c_uint32),
        ("MediaType", c_uint32),
        ("PhysicalMediumType", c_uint32),
        ("AccessType", c_uint32),
        ("DirectionType", c_uint32),
        ("InterfaceAndOperStatusFlags", c_ubyte),
        ("OperStatus", c_uint32),
        ("AdminStatus", c_uint32),
        ("MediaConnectState", c_uint32),
        ("NetworkGuid", GUID),
        ("ConnectionType", c_uint32),
        ("TransmitLinkSpeed", c_uint64),
        ("ReceiveLinkSpeed", c_uint64),
        ("InOctets", c_uint64),
        ("InUcastPkts", c_uint64),
        ("InNUcastPkts", c_uint64),
        ("InDiscards", c_uint64),
        ("InErrors", c_uint64),
        ("InUnknownProtos", c_uint64),
        ("InUcastOctets", c_uint64),
        ("InMulticastOctets", c_uint64),
        ("InBroadcastOctets", c_uint64),
        ("OutOctets", c_uint64),
        ("OutUcastPkts", c_uint64),
        ("OutNUcastPkts", c_uint64),
        ("OutDiscards", c_uint64),
        ("OutErrors", c_uint64),
        ("OutUcastOctets", c_uint64),
        ("OutMulticastOctets", c_uint64),
        ("OutBroadcastOctets", c_uint64),
        ("OutQLen", c_uint64),
    ]


_iphlpapi = None


def read_counters(alias: str = config_store.TUNNEL_NAME) -> tuple[int, int] | None:
    """(받은 바이트, 보낸 바이트). 어댑터가 없으면(연결 안 됨) None."""
    global _iphlpapi
    try:
        if _iphlpapi is None:
            _iphlpapi = ctypes.WinDLL("iphlpapi")
        api = _iphlpapi
    except (AttributeError, OSError):
        return None
    luid = c_uint64()
    if api.ConvertInterfaceAliasToLuid(ctypes.c_wchar_p(alias), ctypes.byref(luid)) != 0:
        return None
    row = MIB_IF_ROW2()
    row.InterfaceLuid = luid.value
    if api.GetIfEntry2(ctypes.byref(row)) != 0:
        return None
    return row.InOctets, row.OutOctets


class RateMeter:
    """누적 바이트 카운터를 받아 초당 비트(bps) 이력을 만듭니다."""

    def __init__(self, seconds: int = HISTORY_SECONDS) -> None:
        self.down: deque[float] = deque([0.0] * seconds, maxlen=seconds)
        self.up: deque[float] = deque([0.0] * seconds, maxlen=seconds)
        self._last: tuple[float, int, int] | None = None
        self.total_down = 0
        self.total_up = 0

    @property
    def has_data(self) -> bool:
        return self._last is not None or any(self.down) or any(self.up)

    def reset(self) -> None:
        n = self.down.maxlen
        self.down.extend([0.0] * n)
        self.up.extend([0.0] * n)
        self._last = None
        self.total_down = self.total_up = 0

    def add(self, counters: tuple[int, int] | None, now: float | None = None) -> None:
        now = time.monotonic() if now is None else now
        if counters is None:
            self._last = None
            self.down.append(0.0)
            self.up.append(0.0)
            return
        rx, tx = counters
        self.total_down, self.total_up = rx, tx
        if self._last is None:
            self._last = (now, rx, tx)
            self.down.append(0.0)
            self.up.append(0.0)
            return
        t0, rx0, tx0 = self._last
        dt = max(now - t0, 1e-3)
        # 재연결로 카운터가 0부터 다시 시작하면 음수가 되므로 0 으로 처리
        self.down.append(max(rx - rx0, 0) * 8 / dt)
        self.up.append(max(tx - tx0, 0) * 8 / dt)
        self._last = (now, rx, tx)


def format_bps(bps: float) -> str:
    """작업 관리자처럼 bps / Kbps / Mbps / Gbps 로 표시"""
    for unit, scale in (("Gbps", 1e9), ("Mbps", 1e6), ("Kbps", 1e3)):
        if bps >= scale:
            v = bps / scale
            return f"{v:.1f} {unit}" if v < 100 else f"{v:.0f} {unit}"
    return f"{bps:.0f} bps"


def format_bytes(n: int) -> str:
    for unit, scale in (("GB", 1 << 30), ("MB", 1 << 20), ("KB", 1 << 10)):
        if n >= scale:
            return f"{n / scale:.1f} {unit}"
    return f"{n} B"


def nice_ceiling(bps: float) -> float:
    """그래프 세로축 최대값: 1, 2, 5 × 10^n 단위로 올림 (최소 100 Kbps)"""
    v = max(bps, 100e3)
    exp = 10 ** int(f"{v:e}".split("e")[1])
    for m in (1, 2, 5, 10):
        if v <= m * exp:
            return m * exp
    return 10 * exp
