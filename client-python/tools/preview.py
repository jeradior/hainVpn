"""CI 확인용: 가짜 트래픽으로 연결 상태 화면을 띄워 캡처합니다 (실제 터널은 건드리지 않음).

python tools/preview.py out.png
"""
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from PIL import ImageGrab  # noqa: E402

from hainvpn import app, config_store, netstats, tunnel  # noqa: E402

out = Path(sys.argv[1] if len(sys.argv) > 1 else "preview.png")
out.parent.mkdir(parents=True, exist_ok=True)
state = {"rx": 0, "tx": 0, "t": 0}


def fake_counters(alias="hain"):
    t = state["t"] = state["t"] + 1
    state["rx"] += int(400_000 + 350_000 * math.sin(t / 4) ** 2 + (900_000 if 20 < t % 40 < 26 else 0))
    state["tx"] += int(40_000 + 30_000 * math.cos(t / 3) ** 2)
    return state["rx"], state["tx"]


tunnel.get_state = lambda: tunnel.TunnelState.CONNECTED
config_store.read_endpoint = lambda: "203.0.113.10:51820"
netstats.read_counters = fake_counters
# 70번을 몰아서 채우므로 시계도 호출마다 1초씩 가게 해서 실제와 같은 속도 값이 나오게 함
_clock = iter(range(10**9))
netstats.time.monotonic = lambda: float(next(_clock))

a = app.App()
# 1초 대신 50ms 간격으로 70번 채워서 그래프를 꽉 채움
for _ in range(70):
    a.sample_speed()
a.show_window()


def shot():
    try:
        a.root.update()
        x, y = a.root.winfo_rootx(), a.root.winfo_rooty()
        w, h = a.root.winfo_width(), a.root.winfo_height()
        ImageGrab.grab(bbox=(x, y, x + w, y + h)).save(out)
        print(out, w, h)
    finally:
        a.exit()  # 실패해도 창을 닫아 CI 가 멈추지 않게


a.root.after(1500, shot)
a.run()
