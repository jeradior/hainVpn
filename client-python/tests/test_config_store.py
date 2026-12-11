import pytest

from hainvpn import config_store
from hainvpn.config_store import ConfigError

KEY = "A" * 43 + "="  # 44자 base64 형태 (실제 키 아님)

VALID = f"""[Interface]
PrivateKey = {KEY}
Address = 10.66.66.2/32
DNS = 1.1.1.1

[Peer]
PublicKey = {KEY}
AllowedIPs = 0.0.0.0/0, ::/0
Endpoint = 203.0.113.10:51820
PersistentKeepalive = 25
"""


def test_valid_config_passes():
    config_store.validate(VALID)


def test_crlf_config_passes():
    config_store.validate(VALID.replace("\n", "\r\n"))


@pytest.mark.parametrize(
    "broken, message",
    [
        (VALID.replace("[Interface]", "[Iface]"), "[Interface]"),
        (VALID.replace(f"PrivateKey = {KEY}", "PrivateKey = short"), "PrivateKey"),
        (VALID.replace("Address = 10.66.66.2/32", ""), "Address"),
        (VALID.replace("[Peer]", ""), "[Peer]"),
        (VALID.replace(f"PublicKey = {KEY}", "PublicKey ="), "PublicKey"),
        (VALID.replace("Endpoint = 203.0.113.10:51820", "Endpoint = 203.0.113.10"), "Endpoint"),
        (VALID + "PostUp = calc.exe\n", "PostUp"),
    ],
)
def test_invalid_configs(broken, message):
    with pytest.raises(ConfigError, match=message.replace("[", r"\[").replace("]", r"\]")):
        config_store.validate(broken)


def test_parse_endpoint():
    assert config_store.parse_endpoint(VALID) == "203.0.113.10:51820"
    assert config_store.parse_endpoint("[Interface]\n") is None


def test_import_writes_config(tmp_path, monkeypatch):
    monkeypatch.setenv("ProgramData", str(tmp_path))
    src = tmp_path / "home-pc.conf"
    src.write_text(VALID, encoding="utf-8")
    config_store.import_config(src)
    assert config_store.config_path() == tmp_path / "HainVpn" / "hain.conf"
    assert config_store.has_config()
    assert config_store.read_endpoint() == "203.0.113.10:51820"
    config_store.delete_config()
    assert not config_store.has_config()


def test_service_name_matches_csharp_client():
    from hainvpn import tunnel

    assert tunnel.SERVICE_NAME == "WireGuardTunnel$hain"


def test_make_ico(tmp_path):
    import subprocess
    import sys
    from pathlib import Path

    out = tmp_path / "sub" / "hainvpn.ico"
    tool = Path(__file__).resolve().parents[1] / "tools" / "make_ico.py"
    subprocess.run([sys.executable, str(tool), str(out)], check=True)
    assert out.stat().st_size > 0


def test_mib_if_row2_size():
    import ctypes

    from hainvpn.netstats import MIB_IF_ROW2

    # Windows SDK 의 sizeof(MIB_IF_ROW2)
    assert ctypes.sizeof(MIB_IF_ROW2) == 1352


def test_rate_meter():
    from hainvpn.netstats import RateMeter

    m = RateMeter(seconds=5)
    m.add((1000, 500), now=0.0)
    m.add((126000, 1750), now=1.0)   # 125,000 B/s 받기 = 1 Mbps
    assert m.down[-1] == 1_000_000
    assert m.up[-1] == 10_000
    m.add((10, 10), now=2.0)         # 재연결로 카운터 초기화 → 0
    assert m.down[-1] == 0 and m.up[-1] == 0
    m.add(None, now=3.0)
    assert m.down[-1] == 0 and len(m.down) == 5


def test_formatting():
    from hainvpn.netstats import format_bps, format_bytes, nice_ceiling

    assert format_bps(950) == "950 bps"
    assert format_bps(1_500_000) == "1.5 Mbps"
    assert format_bps(250_000_000) == "250 Mbps"
    assert format_bytes(3 * 1024 * 1024) == "3.0 MB"
    assert nice_ceiling(0) == 100e3
    assert nice_ceiling(1.3e6) == 2e6
    assert nice_ceiling(3e6) == 5e6
    assert nice_ceiling(7e6) == 10e6
