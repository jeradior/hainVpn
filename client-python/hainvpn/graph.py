"""작업 관리자 스타일의 실시간 속도 그래프 (tkinter Canvas)"""
from __future__ import annotations

import tkinter as tk

from hainvpn.netstats import RateMeter, format_bps, nice_ceiling

BG = "#ffffff"
GRID = "#e3eef7"
BORDER = "#9ac0e0"
DOWN_COLOR = "#1a73c8"   # 받기: 진한 파랑 실선
DOWN_FILL = "#d6e8f8"
UP_COLOR = "#e07b00"     # 보내기: 주황 점선


class SpeedGraph(tk.Canvas):
    def __init__(self, master, width: int = 380, height: int = 140, **kw) -> None:
        super().__init__(master, width=width, height=height, bg=BG, highlightthickness=1,
                         highlightbackground=BORDER, **kw)
        self.w, self.h = width, height
        self.idle_text = "연결되면 실시간 속도가 표시됩니다"

    def draw(self, meter: RateMeter, active: bool, font: str) -> None:
        self.delete("all")
        w, h = self.w, self.h
        n = len(meter.down)

        # 격자: 가로 4칸, 세로 6칸(10초 간격) - 작업 관리자와 비슷하게
        for i in range(1, 4):
            y = h * i / 4
            self.create_line(0, y, w, y, fill=GRID)
        for i in range(1, 6):
            x = w * i / 6
            self.create_line(x, 0, x, h, fill=GRID)

        if not active:
            self.create_text(w / 2, h / 2, text=self.idle_text, fill="#888", font=(font, 9))
            return

        top = nice_ceiling(max(max(meter.down), max(meter.up)))
        step = w / (n - 1)

        def points(series):
            pts = []
            for i, v in enumerate(series):
                pts += [i * step, h - 2 - (h - 4) * min(v / top, 1.0)]
            return pts

        down_pts = points(meter.down)
        self.create_polygon(0, h, *down_pts, w, h, fill=DOWN_FILL, outline="")
        self.create_line(*down_pts, fill=DOWN_COLOR, width=1.5)
        self.create_line(*points(meter.up), fill=UP_COLOR, width=1.5, dash=(4, 2))

        self.create_text(w - 4, 3, text=format_bps(top), anchor="ne", fill="#666", font=(font, 8))
        self.create_text(4, h - 3, text="60초", anchor="sw", fill="#999", font=(font, 8))
        self.create_text(w - 4, h - 3, text="0", anchor="se", fill="#999", font=(font, 8))
