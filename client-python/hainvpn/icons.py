"""상태 아이콘 그리기 (Pillow 만 사용, 별도 리소스 파일 불필요)"""
from __future__ import annotations

from PIL import Image, ImageDraw, ImageFont

GREEN = (0, 170, 80)
GRAY = (128, 128, 128)
ORANGE = (255, 140, 0)


def make_icon(color: tuple[int, int, int], size: int = 64) -> Image.Image:
    """상태 색상의 원 안에 흰색 H 를 그립니다."""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = size // 16
    d.ellipse((pad, pad, size - pad, size - pad), fill=color + (255,))
    try:
        font = ImageFont.truetype("segoeuib.ttf", int(size * 0.5))
    except OSError:
        font = ImageFont.load_default(int(size * 0.5))
    d.text((size / 2, size / 2), "H", fill="white", font=font, anchor="mm")
    return img
