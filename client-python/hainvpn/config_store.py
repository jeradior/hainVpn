"""WireGuard 설정 파일(.conf)을 검사하고 %ProgramData%\\HainVpn\\hain.conf 에 보관합니다.

폴더 권한은 Administrators / SYSTEM 만 접근하도록 제한합니다 (개인키 보호).
C# 클라이언트(ConfigStore.cs)와 같은 위치·같은 규칙을 씁니다.
"""
from __future__ import annotations

import os
import re
import subprocess
from pathlib import Path

#: 터널 이름. 서비스 이름은 WireGuardTunnel$hain 이 됩니다.
TUNNEL_NAME = "hain"

_FLAGS = re.MULTILINE | re.IGNORECASE
CREATE_NO_WINDOW = 0x08000000


class ConfigError(ValueError):
    """설정 파일 형식 오류"""


def config_dir() -> Path:
    base = os.environ.get("ProgramData") or r"C:\ProgramData"
    return Path(base) / "HainVpn"


def config_path() -> Path:
    return config_dir() / f"{TUNNEL_NAME}.conf"


def has_config() -> bool:
    return config_path().is_file()


def validate(text: str) -> None:
    """설정 내용을 검사합니다. 문제가 있으면 ConfigError 를 던집니다."""

    def has(pattern: str) -> bool:
        return re.search(pattern, text, _FLAGS) is not None

    if not has(r"^\s*\[Interface\]"):
        raise ConfigError("[Interface] 섹션이 없습니다.")
    if not has(r"^\s*PrivateKey\s*=\s*\S{44}\s*$"):
        raise ConfigError("[Interface] 의 PrivateKey 가 없거나 형식이 맞지 않습니다.")
    if not has(r"^\s*Address\s*="):
        raise ConfigError("[Interface] 의 Address 가 없습니다.")
    if not has(r"^\s*\[Peer\]"):
        raise ConfigError("[Peer] 섹션이 없습니다.")
    if not has(r"^\s*PublicKey\s*=\s*\S{44}\s*$"):
        raise ConfigError("[Peer] 의 PublicKey 가 없거나 형식이 맞지 않습니다.")
    if not has(r"^\s*Endpoint\s*=\s*\S+:\d+"):
        raise ConfigError("[Peer] 의 Endpoint(주소:포트)가 없습니다.")
    # wg-quick 전용 키(PostUp 등)는 Windows 터널 서비스에서 기본적으로 거부되므로 미리 막습니다.
    if has(r"^\s*(PreUp|PostUp|PreDown|PostDown)\s*="):
        raise ConfigError("PreUp/PostUp/PreDown/PostDown 스크립트가 들어 있는 설정은 사용할 수 없습니다.")


def parse_endpoint(text: str) -> str | None:
    m = re.search(r"^\s*Endpoint\s*=\s*(\S+)", text, _FLAGS)
    return m.group(1) if m else None


def read_endpoint() -> str | None:
    """화면 표시용: Endpoint 값 (예: 1.2.3.4:51820)"""
    try:
        return parse_endpoint(config_path().read_text(encoding="utf-8-sig"))
    except OSError:
        return None


def import_config(source: str | os.PathLike) -> None:
    """설정 파일을 검사한 뒤 보관 위치로 복사합니다."""
    text = Path(source).read_text(encoding="utf-8-sig")
    validate(text)

    d = config_dir()
    d.mkdir(parents=True, exist_ok=True)
    restrict_acl(d)  # 파일을 쓰기 전에 폴더 권한부터 잠급니다
    # BOM 없는 UTF-8, 줄바꿈은 그대로 (wireguard.exe 가 읽는 형식)
    with open(config_path(), "w", encoding="utf-8", newline="") as f:
        f.write(text)


def delete_config() -> None:
    try:
        config_path().unlink()
    except FileNotFoundError:
        pass


def restrict_acl(directory: Path) -> None:
    """상속 제거 후 Administrators(S-1-5-32-544), SYSTEM(S-1-5-18) 에만 모든 권한"""
    if os.name != "nt":
        return
    subprocess.run(
        [
            "icacls.exe", str(directory), "/inheritance:r",
            "/grant:r", "*S-1-5-32-544:(OI)(CI)F",
            "/grant:r", "*S-1-5-18:(OI)(CI)F",
        ],
        capture_output=True,
        timeout=10,
        creationflags=CREATE_NO_WINDOW,
        check=False,
    )
