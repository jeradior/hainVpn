"""WireGuard 터널 서비스를 설치/시작/중지합니다.

설치된 WireGuard for Windows 의 wireguard.exe 를 사용합니다.
  연결:      wireguard.exe /installtunnelservice C:\\ProgramData\\HainVpn\\hain.conf
  연결 해제: wireguard.exe /uninstalltunnelservice hain
서비스 이름은 C# 클라이언트와 같은 "WireGuardTunnel$hain" 이라 두 클라이언트를 섞어 써도 상태가 맞습니다.
"""
from __future__ import annotations

import enum
import os
import subprocess
from pathlib import Path

from hainvpn import config_store, winsvc

SERVICE_NAME = "WireGuardTunnel$" + config_store.TUNNEL_NAME
CREATE_NO_WINDOW = 0x08000000


class TunnelState(enum.Enum):
    NO_CONFIG = "설정 없음"
    DISCONNECTED = "연결 안 됨"
    CONNECTING = "연결 중..."
    CONNECTED = "연결됨"
    DISCONNECTING = "연결 해제 중..."


class TunnelError(RuntimeError):
    pass


def wireguard_exe() -> Path | None:
    # 32비트 Python 으로 빌드돼도 64비트 Program Files 를 찾도록 ProgramW6432 를 먼저 봅니다
    for var in ("ProgramW6432", "ProgramFiles"):
        base = os.environ.get(var)
        if base:
            p = Path(base) / "WireGuard" / "wireguard.exe"
            if p.is_file():
                return p
    return None


def backend_name() -> str:
    return "WireGuard for Windows" if wireguard_exe() else "엔진 없음"


def get_state() -> TunnelState:
    if not config_store.has_config():
        return TunnelState.NO_CONFIG
    st = winsvc.query_state(SERVICE_NAME)
    if st == winsvc.RUNNING:
        return TunnelState.CONNECTED
    if st == winsvc.START_PENDING:
        return TunnelState.CONNECTING
    if st == winsvc.STOP_PENDING:
        return TunnelState.DISCONNECTING
    return TunnelState.DISCONNECTED


def connect() -> None:
    if not config_store.has_config():
        raise TunnelError("먼저 설정 파일을 가져오세요.")
    wg = wireguard_exe()
    if wg is None:
        raise TunnelError(
            "WireGuard 엔진을 찾을 수 없습니다.\n"
            "https://www.wireguard.com/install/ 에서 WireGuard for Windows 를 설치하세요."
        )
    # 이전에 남은 서비스가 있으면 정리
    _remove_service(wg)
    _run(str(wg), "/installtunnelservice", str(config_store.config_path()))


def disconnect() -> None:
    _remove_service(wireguard_exe())


def _remove_service(wg: Path | None) -> None:
    if not winsvc.exists(SERVICE_NAME):
        return
    if wg is not None:
        try:
            _run(str(wg), "/uninstalltunnelservice", config_store.TUNNEL_NAME)
        except TunnelError:
            winsvc.stop_and_delete(SERVICE_NAME)
    else:
        # 엔진을 지운 뒤에도 남은 서비스는 직접 정리
        winsvc.stop_and_delete(SERVICE_NAME)
    if not winsvc.wait_gone(SERVICE_NAME):
        raise TunnelError("이전 터널 서비스가 아직 정리되지 않았습니다. 잠시 뒤 다시 시도하세요.")


def _run(*args: str) -> None:
    try:
        p = subprocess.run(
            list(args),
            capture_output=True,
            text=True,
            errors="replace",
            timeout=60,
            creationflags=CREATE_NO_WINDOW,
        )
    except subprocess.TimeoutExpired as e:
        raise TunnelError(f"{args[0]} 응답 시간 초과") from e
    except OSError as e:
        raise TunnelError(f"{args[0]} 실행 실패: {e}") from e
    if p.returncode != 0:
        raise TunnelError(
            f"{' '.join(args)}\n실패 (코드 {p.returncode})\n{p.stdout}{p.stderr}".strip()
        )
