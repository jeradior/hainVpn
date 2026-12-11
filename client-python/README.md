# HAIN VPN Python 클라이언트 (Windows)

C# 클라이언트(`client/HainVpn`)와 같은 기능을 Python 으로 만든 버전입니다. 화면은 tkinter, 트레이 아이콘은 pystray 를 씁니다.

| 기능 | 내용 |
|---|---|
| 설정 가져오기 | `.conf` 검사 후 `C:\ProgramData\HainVpn\hain.conf` 에 저장, 폴더는 관리자/SYSTEM 만 접근 (icacls) |
| 연결 / 해제 | `wireguard.exe /installtunnelservice` / `/uninstalltunnelservice hain` |
| 상태 | 서비스 `WireGuardTunnel$hain` 상태를 1초마다 확인 (advapi32 를 ctypes 로 직접 호출) |
| 트레이 | 상태별 색상 아이콘(초록/회색/주황), 우클릭 메뉴(연결·창 열기·종료), X 버튼은 트레이로 숨김 |
| 권한 | 관리자 권한이 아니면 UAC 로 자기 자신을 다시 실행. exe 는 `--uac-admin` 매니페스트 포함 |

C# 판과 저장 위치·서비스 이름이 같아서 둘을 번갈아 써도 상태가 그대로 보입니다. 단, 동시에 두 개를 띄우지는 마세요.

## 준비

- **WireGuard for Windows** 설치 필수: https://www.wireguard.com/install/
  (C# 판의 `tunnel.dll` 단독 실행 방식은 Python 판에서 지원하지 않습니다. PyInstaller 단일 exe 는 실행 시 자식 프로세스를 하나 더 띄우는 구조라 서비스 진입점으로 쓰기 어렵기 때문입니다.)

## 실행 방법

### A. 빌드된 exe 받기
GitHub → **Actions → Build Windows client (Python)** → 최신 실행 → Artifacts 의 `HainVpnPy-win-x64` → `HainVpnPy.exe` 실행

### B. 소스로 바로 실행 (Python 3.10 이상)
```powershell
cd client-python
python -m pip install -r requirements.txt
python run.py          # 또는 python -m hainvpn
```
관리자 권한 요청(UAC)이 뜨면 허용합니다.

### C. 직접 exe 빌드
```powershell
cd client-python
.\build.ps1            # 결과: dist\HainVpnPy.exe
```

## 구조

```
client-python/
├─ run.py                  진입점 (PyInstaller 도 이 파일 사용)
├─ hainvpn/
│  ├─ app.py               tkinter 창 + pystray 트레이, 스레드/큐 처리
│  ├─ config_store.py      설정 검사·저장·ACL (C# ConfigStore 대응)
│  ├─ tunnel.py            연결/해제/상태 (C# TunnelManager 대응)
│  ├─ icons.py             상태 아이콘 그리기 (Pillow)
│  ├─ winsvc.py            서비스 조회·중지·삭제 (ctypes, pywin32 불필요)
│  └─ winutil.py           관리자 권한 상승, 중복 실행 방지, DPI
├─ tests/                  설정 검사 단위 테스트 (pytest, 리눅스에서도 실행 가능)
└─ tools/make_ico.py       exe 아이콘 생성
```

tkinter 는 메인 스레드에서만 화면을 만지고, 트레이 클릭과 연결 작업 결과는 큐로 넘겨 200ms 마다 메인 스레드가 처리합니다.

## 참고

- exe 크기는 약 15~20 MB 입니다 (Python 런타임 포함).
- PyInstaller 로 만든 exe 는 일부 백신이 오탐하는 경우가 있습니다. 오탐 시 소스 실행(B)을 쓰거나 예외 등록하세요.
