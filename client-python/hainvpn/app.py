"""메인 창(tkinter) + 알림 영역 아이콘(pystray)

스레드 구조
  - tkinter 메인 스레드: 모든 화면 갱신은 여기서만 합니다.
  - pystray 스레드: 트레이 메뉴 클릭은 큐에 넣기만 합니다.
  - 작업 스레드: 연결/해제(수 초 걸림)를 돌리고 결과를 큐에 넣습니다.
  메인 스레드가 200ms 마다 큐를 비우고, 1초마다 서비스 상태를 확인합니다.
"""
from __future__ import annotations

import os
import queue
import sys
import threading
import tkinter as tk
from tkinter import filedialog, messagebox

import pystray
from PIL import Image, ImageDraw, ImageFont, ImageTk

from hainvpn import config_store, tunnel, winutil
from hainvpn.tunnel import TunnelState

TITLE = "HAIN VPN"
FONT = "맑은 고딕"

GREEN = (0, 170, 80)
GRAY = (128, 128, 128)
ORANGE = (255, 140, 0)


def make_icon(color: tuple[int, int, int], size: int = 64) -> Image.Image:
    """상태 색상의 원형 아이콘을 그립니다 (별도 리소스 파일 불필요)."""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = size // 16
    d.ellipse((pad, pad, size - pad, size - pad), fill=color + (255,))
    try:
        font = ImageFont.truetype("segoeuib.ttf", int(size * 0.5))
    except OSError:
        font = ImageFont.load_default()
    d.text((size / 2, size / 2), "H", fill="white", font=font, anchor="mm")
    return img


class App:
    def __init__(self) -> None:
        self.events: queue.Queue = queue.Queue()
        self.busy = False
        self.exiting = False
        self.last_state: TunnelState | None = None

        self.images = {"on": make_icon(GREEN), "off": make_icon(GRAY), "busy": make_icon(ORANGE)}

        # ---- 창 ----
        self.root = tk.Tk()
        self.root.title(TITLE)
        self.root.geometry("340x200")
        self.root.resizable(False, False)
        self.root.protocol("WM_DELETE_WINDOW", self.hide_window)
        self.photos = {k: ImageTk.PhotoImage(v.resize((32, 32))) for k, v in self.images.items()}

        self.status_var = tk.StringVar()
        self.info_var = tk.StringVar()
        self.status_label = tk.Label(self.root, textvariable=self.status_var, font=(FONT, 16, "bold"))
        self.status_label.pack(pady=(16, 4))
        tk.Label(self.root, textvariable=self.info_var, font=(FONT, 9), justify="center").pack(pady=4)

        btns = tk.Frame(self.root)
        btns.pack(pady=12)
        self.import_btn = tk.Button(btns, text="설정 가져오기", width=14, font=(FONT, 9), command=self.import_config)
        self.import_btn.pack(side="left", padx=6)
        self.connect_btn = tk.Button(btns, text="연결", width=14, font=(FONT, 9), command=self.toggle)
        self.connect_btn.pack(side="left", padx=6)

        # ---- 트레이 ----
        self.tray_toggle_text = "연결"
        self.tray_toggle_enabled = True
        menu = pystray.Menu(
            pystray.MenuItem(
                lambda _item: self.tray_toggle_text,
                lambda: self.events.put(("toggle",)),
                enabled=lambda _item: self.tray_toggle_enabled,
            ),
            pystray.MenuItem("창 열기", lambda: self.events.put(("show",)), default=True),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("종료", lambda: self.events.put(("exit",))),
        )
        self.tray = pystray.Icon("HainVpn", self.images["off"], TITLE, menu)
        self.tray.run_detached()

        self.refresh_state()
        self.root.after(200, self.pump)
        self.root.after(1000, self.tick)

    # ---------- 루프 ----------
    def run(self) -> None:
        self.root.mainloop()

    def pump(self) -> None:
        try:
            while True:
                ev = self.events.get_nowait()
                kind = ev[0]
                if kind == "toggle":
                    self.toggle()
                elif kind == "show":
                    self.show_window()
                elif kind == "exit":
                    self.exit()
                    return
                elif kind == "done":
                    self.on_done(ev[1])
        except queue.Empty:
            pass
        self.root.after(200, self.pump)

    def tick(self) -> None:
        self.refresh_state()
        self.root.after(1000, self.tick)

    # ---------- 창 ----------
    def show_window(self) -> None:
        self.root.deiconify()
        self.root.lift()
        self.root.focus_force()

    def hide_window(self) -> None:
        # X 버튼은 트레이로 숨기기. 터널은 서비스로 돌아가므로 창을 닫아도 연결은 유지됩니다.
        self.root.withdraw()
        self.notify("알림 영역에서 계속 실행 중입니다.")

    def exit(self) -> None:
        self.exiting = True
        try:
            self.tray.stop()
        except Exception:
            pass
        self.root.destroy()

    def notify(self, msg: str) -> None:
        try:
            self.tray.notify(msg, TITLE)
        except Exception:
            pass

    # ---------- 동작 ----------
    def import_config(self) -> None:
        if tunnel.get_state() in (TunnelState.CONNECTED, TunnelState.CONNECTING):
            messagebox.showwarning(TITLE, "연결을 끊은 뒤 설정을 바꾸세요.", parent=self.root)
            return
        path = filedialog.askopenfilename(
            parent=self.root,
            title="WireGuard 설정 파일 선택",
            filetypes=[("WireGuard 설정", "*.conf"), ("모든 파일", "*.*")],
        )
        if not path:
            return
        try:
            config_store.import_config(path)
        except Exception as e:  # noqa: BLE001 - 사용자에게 그대로 보여줌
            messagebox.showerror(TITLE, f"설정 파일을 가져오지 못했습니다.\n\n{e}", parent=self.root)
        else:
            if messagebox.askyesno(
                TITLE,
                "설정을 가져왔습니다.\n\n원본 파일에는 개인키가 들어 있습니다. 원본을 삭제할까요?",
                parent=self.root,
            ):
                try:
                    os.remove(path)
                except OSError as e:
                    messagebox.showerror(TITLE, f"원본을 삭제하지 못했습니다.\n\n{e}", parent=self.root)
        self.last_state = None
        self.refresh_state()

    def toggle(self) -> None:
        if self.busy:
            return
        state = tunnel.get_state()
        if state == TunnelState.NO_CONFIG:
            self.show_window()
            self.import_config()
            return
        if state == TunnelState.DISCONNECTING:
            return

        do_connect = state == TunnelState.DISCONNECTED
        self.busy = True
        self.set_busy_ui("연결 중..." if do_connect else "연결 해제 중...")

        def work() -> None:
            try:
                tunnel.connect() if do_connect else tunnel.disconnect()
                self.events.put(("done", None))
            except Exception as e:  # noqa: BLE001
                self.events.put(("done", e))

        threading.Thread(target=work, daemon=True).start()

    def on_done(self, error: Exception | None) -> None:
        self.busy = False
        if error is not None:
            self.show_window()
            messagebox.showerror(TITLE + " 오류", str(error), parent=self.root)
        self.last_state = None
        self.refresh_state()

    # ---------- 화면 갱신 ----------
    def set_busy_ui(self, text: str) -> None:
        self.status_var.set(text)
        self.status_label.config(fg="dark orange")
        self.connect_btn.config(state="disabled")
        self.import_btn.config(state="disabled")
        self.tray_toggle_enabled = False
        self.set_icon("busy")
        self.tray.update_menu()

    def set_icon(self, key: str) -> None:
        self.tray.icon = self.images[key]
        self.root.iconphoto(False, self.photos[key])

    def refresh_state(self) -> None:
        if self.busy:
            return
        try:
            state = tunnel.get_state()
        except OSError as e:
            self.status_var.set("상태 확인 실패")
            self.info_var.set(str(e))
            return
        if state == self.last_state:
            return

        notify = self.last_state in (TunnelState.CONNECTED, TunnelState.DISCONNECTED) and state in (
            TunnelState.CONNECTED,
            TunnelState.DISCONNECTED,
        )
        self.last_state = state

        endpoint = config_store.read_endpoint() or "-"
        self.info_var.set(f"서버: {endpoint}\n엔진: {tunnel.backend_name()}")

        ui = {
            TunnelState.NO_CONFIG: ("gray", "off", "연결", False),
            TunnelState.CONNECTED: ("#009646", "on", "연결 해제", True),
            TunnelState.CONNECTING: ("dark orange", "busy", "연결 해제", True),
            TunnelState.DISCONNECTING: ("dark orange", "busy", "연결", False),
            TunnelState.DISCONNECTED: ("dim gray", "off", "연결", True),
        }[state]
        color, icon, button, enabled = ui

        self.status_var.set(state.value)
        self.status_label.config(fg=color)
        self.connect_btn.config(text=button, state="normal" if enabled else "disabled")
        self.import_btn.config(
            state="normal" if state in (TunnelState.NO_CONFIG, TunnelState.DISCONNECTED) else "disabled"
        )
        self.tray_toggle_text = button
        self.tray_toggle_enabled = enabled
        self.set_icon(icon)
        self.tray.title = f"{TITLE} - {state.value}"
        self.tray.update_menu()

        if notify:
            self.notify(state.value)


def selftest() -> int:
    """빌드 검증용 (CI): 번들에 필요한 모듈이 다 들어갔는지만 확인하고 종료. 종료 코드 0 이면 정상."""
    import pystray._win32  # noqa: F401  PyInstaller 가 놓치기 쉬운 트레이 백엔드

    make_icon(GREEN)
    root = tk.Tk()
    root.withdraw()
    root.destroy()
    tunnel.get_state()
    return 0


def main() -> int:
    if "--selftest" in sys.argv:
        return selftest()
    if os.name != "nt":
        print("HAIN VPN 클라이언트는 Windows 전용입니다.", file=sys.stderr)
        return 1

    # 터널 서비스 등록에는 관리자 권한이 필요합니다.
    # (PyInstaller 빌드는 --uac-admin 매니페스트로 처음부터 관리자 권한으로 뜹니다)
    if not winutil.is_admin():
        if winutil.relaunch_as_admin():
            return 0
        tk.Tk().withdraw()
        messagebox.showerror(TITLE, "관리자 권한이 필요합니다. 다시 실행해서 권한 요청을 허용하세요.")
        return 1

    winutil.enable_dpi_awareness()
    if not winutil.acquire_single_instance():
        tk.Tk().withdraw()
        messagebox.showinfo(TITLE, "HAIN VPN 이 이미 실행 중입니다. 작업 표시줄 알림 영역을 확인하세요.")
        return 0

    App().run()
    return 0
