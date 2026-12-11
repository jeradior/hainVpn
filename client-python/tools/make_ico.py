"""exe 아이콘(hainvpn.ico) 생성: 빌드 전에 한 번 실행"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from hainvpn.icons import GREEN, make_icon  # noqa: E402

out = Path(sys.argv[1] if len(sys.argv) > 1 else "hainvpn.ico")
out.parent.mkdir(parents=True, exist_ok=True)
make_icon(GREEN, 256).save(out, sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
print(out)
