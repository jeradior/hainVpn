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
