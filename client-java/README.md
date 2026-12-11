# HAIN VPN Java 클라이언트

C# 클라이언트(`client/HainVpn`)와 같은 기능을 Java 21 + Swing 으로 만든 Windows 트레이 앱입니다. 런타임 의존성 없이 JDK 표준 라이브러리만 씁니다.

| 기능 | 내용 |
|---|---|
| 설정 가져오기 | `.conf` 검사 후 `C:\ProgramData\HainVpn\hain.conf` 에 저장 (icacls 로 Administrators/SYSTEM 전용) |
| 연결 / 해제 | `wireguard.exe /installtunnelservice`, `/uninstalltunnelservice` 로 서비스 `WireGuardTunnel$hain` 등록·제거 |
| 상태 표시 | 1초마다 `sc query` 로 서비스 상태 확인, 창과 트레이 아이콘 색(초록/회색/주황)으로 표시 |
| 실시간 속도 그래프 | 연결 중 1초마다 `wg.exe show hain transfer` 로 누적 바이트를 읽어 받기/보내기 속도(bps)를 계산, 최근 60초를 작업 관리자 네트워크 그래프처럼 표시 (받기 실선+채움, 보내기 점선, 세로축 자동 조정). 트레이 툴팁에도 현재 속도 표시 |
| 트레이 | `java.awt.SystemTray`. X 버튼은 트레이로 숨기기, 메뉴에서 연결 전환·창 열기·종료 |
| 관리자 권한 | 시작 시 권한이 없으면 UAC 창을 띄워 관리자 권한으로 다시 실행 |

설정 위치와 서비스 이름이 C# 버전과 같아서 두 클라이언트를 번갈아 써도 됩니다. (단, 동시에 띄우지는 마세요.)

## C# 버전과 다른 점

- **엔진은 WireGuard for Windows 만 지원**합니다. C# 버전의 단독 실행 방식(tunnel.dll 내장)은 프로그램 자체가 Windows 서비스 진입점이 되어야 해서 순수 Java 로는 넣지 않았습니다. C# 버전이 내장 방식으로 띄운 터널도 상태 확인·연결 해제는 됩니다.
- jpackage 실행 파일에는 관리자 매니페스트를 넣기 어려워, 시작할 때 권한을 확인하고 PowerShell `Start-Process -Verb RunAs` 로 다시 실행합니다.
- 중복 실행 방지는 전역 Mutex 대신 `%TEMP%\HainVpn-java.lock` 파일 잠금을 씁니다.

## 받기

GitHub 저장소 → **Actions → Build Java client** → 최신 실행 → **Artifacts**

- `HainVpn-java-msi`: 설치 파일. 시작 메뉴 "HAIN VPN" 과 바탕화면 바로가기가 생깁니다.
- `HainVpn-java-portable`: 압축을 풀고 `HainVpn\HainVpn.exe` 를 실행하는 무설치판.

둘 다 Java 런타임이 들어 있어 PC 에 Java 를 깔 필요가 없습니다.

## 사용

1. https://www.wireguard.com/install/ 에서 **WireGuard for Windows** 설치
2. `HainVpn.exe` 실행 → UAC 창에서 **예**
3. **설정 가져오기** → 서버에서 받은 `.conf` 선택 (가져온 뒤 원본 삭제를 권합니다)
4. **연결** / **연결 해제**. 창을 닫아도 트레이에 남고, 터널은 서비스로 계속 유지됩니다.

## 직접 빌드

JDK 21 과 Maven 이 필요합니다.

```powershell
cd client-java
mvn package                       # target\HainVpn.jar (단위 테스트 포함)
java -jar target\HainVpn.jar      # 바로 실행 (관리자 권한으로 다시 뜸)

# 무설치 실행 파일 (Java 런타임 포함)
mkdir staging; copy target\HainVpn.jar staging\
jpackage --type app-image --name HainVpn --input staging --main-jar HainVpn.jar `
  --main-class com.hain.vpn.Main --add-modules java.desktop --dest dist
```

MSI 를 만들려면 WiX Toolset 3.x 가 추가로 필요합니다 (`.github/workflows/build-client-java.yml` 참고).

## 소스 구성

| 파일 | 역할 |
|---|---|
| `Main.java` | 진입점, 관리자 권한 확인, 중복 실행 방지 |
| `MainWindow.java` | Swing 창 + 트레이 아이콘, 상태 갱신 |
| `TunnelManager.java` | 서비스 등록·제거, `sc query` 결과 해석 |
| `TrafficMonitor.java` | 송수신 바이트 읽기·속도 계산 |
| `SpeedGraph.java` | 속도 그래프 컴포넌트 |
| `ConfigStore.java` | 설정 검사·저장·ACL |
| `Elevation.java` | UAC 재실행 |
| `ProcessRunner.java` | 외부 명령 실행 (시스템 코드 페이지로 출력 해석) |
