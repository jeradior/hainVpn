# HAIN VPN 로컬 웹 클라이언트 (Node.js)

C# 트레이 앱(`client/HainVpn`)과 같은 기능을 **브라우저 화면**으로 제공하는 Windows 클라이언트입니다.
`HainVpnWeb.exe` 를 실행하면 `127.0.0.1` 에만 열리는 작은 웹 서버가 뜨고 기본 브라우저가 자동으로 열립니다.

```
[브라우저 UI] ──HTTP(127.0.0.1 전용, 토큰)──▶ [HainVpnWeb.exe (Node, 관리자)] ──▶ wireguard.exe /installtunnelservice ──▶ 서비스 WireGuardTunnel$hain
```

## 준비
- **WireGuard for Windows** 설치 (https://www.wireguard.com/install/). 이 클라이언트는 공식 엔진만 사용합니다 (C# 판의 tunnel.dll 임베디드 방식은 지원하지 않음).
- C# 클라이언트와 설정 위치(`C:\ProgramData\HainVpn\hain.conf`)·서비스 이름이 같아서 둘을 번갈아 써도 됩니다.

## 받기 / 실행
1. GitHub → **Actions → Build Windows web client** → 최신 실행 → Artifacts 의 `HainVpnWeb-win-x64` 내려받기
2. `HainVpnWeb.exe` 실행 → UAC(관리자 권한) 승인 → 브라우저가 `http://127.0.0.1:17820/` 로 열림
3. **설정 가져오기** → `.conf` 선택 → **연결**. 연결 중에는 최근 60초 받기/보내기 속도 그래프가 1초마다 갱신됩니다 (작업 관리자 네트워크 그래프 방식, 단위 bps)
4. 콘솔 창을 닫거나 **프로그램 종료** 를 눌러도 터널은 서비스로 유지됩니다. 다시 실행해서 **연결 해제** 하세요.

> 단일 exe 는 Node 공식 실행 파일에 앱을 주입한 것이라 서명이 없습니다. SmartScreen 경고가 뜨면 "추가 정보 → 실행" 을 누르세요.

## 직접 실행 / 빌드 (Node 22 이상)
```powershell
cd client-web
npm test              # 설정 검사 단위 테스트
npm start             # 관리자 PowerShell 에서 실제 동작
npm run dev           # 명령을 실행하지 않는 흉내 모드 (UI 확인용, OS 무관)
node build-sea.js     # dist\HainVpnWeb.exe 생성 (Node SEA + postject)
```
외부 npm 패키지는 쓰지 않습니다 (빌드 때 `npx postject` 만 사용).

## 로컬 보안
웹 방식은 "다른 웹사이트가 내 PC 의 127.0.0.1 API 를 대신 호출하는" 공격을 막아야 해서 아래를 적용했습니다.

| 위협 | 대응 |
|---|---|
| 외부에서 접속 | `127.0.0.1` 에만 바인딩 |
| DNS 리바인딩 (evil.com → 127.0.0.1) | `Host` 가 `127.0.0.1:포트` / `localhost:포트` 가 아니면 421 |
| 다른 사이트의 CSRF (폼·fetch) | 실행마다 새 256비트 토큰을 `X-Hain-Token` 헤더로 요구, POST 는 `Origin` 일치 + `application/json` 만 허용 |
| 클릭재킹, 스크립트 삽입 | CSP `default-src 'self'`, `frame-ancestors 'none'` |
| 악성 설정 | `PostUp` 등 스크립트 키 거부, 크기 제한, 설정 폴더는 Administrators/SYSTEM 전용 ACL |

## 환경 변수 (개발용)
| 변수 | 설명 |
|---|---|
| `HAIN_PORT` | 포트 (기본 17820, 사용 중이면 빈 포트 자동 선택) |
| `HAIN_DRY_RUN=1` | 실제 명령 대신 로그만 출력 |
| `HAIN_CONFIG_DIR` | 설정 폴더 변경 |
| `HAIN_NO_BROWSER=1` | 브라우저 자동 열기 끔 |
