# HAIN VPN

WireGuard 기반 개인 VPN 입니다. 서버는 Oracle Cloud 무료 VM(도쿄/오사카)에, 클라이언트는 Windows 트레이 앱으로 구성합니다.

```
[Windows PC: HainVpn.exe] ──UDP 51820 (WireGuard 암호화)──▶ [Oracle Cloud Ubuntu VM: wg0] ──NAT──▶ 인터넷
```

| 폴더 | 내용 |
|---|---|
| `server/` | Ubuntu 서버 설치·피어 관리 스크립트 |
| `client/HainVpn/` | Windows 클라이언트 (C# .NET 8 WinForms) |
| `client-web/` | Windows 클라이언트, 로컬 웹 화면 버전 (Node.js 단일 exe). 사용법은 [client-web/README.md](client-web/README.md) |
| `client-python/` | Windows 클라이언트, Python 버전 (tkinter + pystray). 사용법은 [client-python/README.md](client-python/README.md) |
| `client-java/` | Windows 클라이언트 Java 버전 (Swing, jpackage). 사용법은 [client-java/README.md](client-java/README.md) |
| `.github/workflows/` | 클라이언트 자동 빌드 (GitHub Actions, Windows 러너) |

> **보안 원칙**: 개인키·설정 파일(`*.conf`, `*.key`)은 절대 저장소에 커밋하지 않습니다. `.gitignore` 에 막혀 있습니다.

---

## 1. Oracle Cloud 계정 및 VM 만들기 (직접 진행)

> 콘솔 메뉴 이름은 Oracle 이 자주 바꿉니다. 아래는 2026년 기준 일반적인 흐름이며, 화면이 다르면 비슷한 이름의 메뉴를 찾으세요.

### 1-1. 가입
1. https://www.oracle.com/cloud/free/ 에서 **Start for free** 로 가입합니다.
2. **홈 리전(Home Region)** 은 가입 후 바꿀 수 없습니다. 속도 우선이면 **Japan East (Tokyo)** 또는 **Japan Central (Osaka)** 을 고르세요.
3. 신용카드 본인 확인이 있습니다 (Always Free 범위 안에서는 과금되지 않습니다).

### 1-2. VM 인스턴스 생성
1. 메뉴 ☰ → **Compute → Instances → Create instance**
2. **Image**: Canonical **Ubuntu 24.04** (또는 22.04)
3. **Shape**: **Ampere → VM.Standard.A1.Flex**, OCPU 1 / 메모리 6 GB 이면 VPN 용도로 충분합니다 (무료 한도: 합계 4 OCPU / 24 GB).
4. **Networking**: 기본 VCN·공용 서브넷, **Assign a public IPv4 address** 체크
5. **SSH keys**: "Generate a key pair" 로 개인키를 내려받거나, 갖고 있는 공개키를 붙여 넣습니다.
6. Create 후, 인스턴스 화면의 **Public IP address** 를 메모합니다.

> 도쿄 리전은 A1 자원이 부족해 `Out of capacity` 오류가 자주 납니다. 시간을 바꿔 다시 시도하거나 가용 도메인(AD)을 바꿔 보세요. 계정을 Pay As You Go 로 전환하면 자원 할당이 잘 된다는 사례가 많습니다(무료 한도 안에서는 여전히 무과금이지만, 한도를 넘는 자원은 과금되니 주의). 그래도 안 되면 x86 무료 Shape(VM.Standard.E2.1.Micro)도 동작합니다.

### 1-3. VCN 보안 목록에 UDP 51820 열기 (필수)
Oracle 은 **클라우드 방화벽(보안 목록)** 과 **VM 내부 iptables** 두 곳을 모두 열어야 합니다. 내부 iptables 는 설치 스크립트가 처리하고, 보안 목록은 콘솔에서 직접 엽니다.

1. 인스턴스 상세 → **Primary VNIC** 의 **Subnet** 링크 클릭
2. **Security Lists** → `Default Security List for ...` 클릭
3. **Add Ingress Rules**
   - Source Type: `CIDR`
   - Source CIDR: `0.0.0.0/0`
   - IP Protocol: **UDP**
   - Destination Port Range: **51820**
   - Description: `WireGuard`
4. 저장

---

## 2. 서버 설치

PC 에서 SSH 로 접속합니다 (Windows 10/11 PowerShell 기본 포함).

```powershell
ssh -i <내려받은_개인키_경로> ubuntu@<공인IP>
```

서버에서:

```bash
sudo apt-get update && sudo apt-get install -y git
git clone https://github.com/jeradior/hainVpn.git
cd hainVpn/server
sudo ./install.sh
```

옵션 (필요 시):

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `--port` | 51820 | WireGuard UDP 포트. 바꾸면 보안 목록도 같이 바꾸세요 |
| `--endpoint` | 자동 감지 | 클라이언트가 접속할 공인 IP |
| `--dns` | 1.1.1.1, 1.0.0.1 | 클라이언트에 줄 DNS |
| `--mtu` | 1420 | 접속이 불안정하면 1380 등으로 낮춰 보세요 |
| `--subnet` | 10.66.66 | VPN 내부 대역 앞 3자리 |

설치 스크립트가 하는 일: WireGuard 설치, IP 포워딩·BBR(속도 개선) 활성화, 서버 키 생성, NAT 규칙, Oracle 이미지 기본 iptables 의 REJECT 규칙 앞에 UDP 허용 추가, 부팅 시 자동 시작.

### 클라이언트(피어) 관리

```bash
sudo ./add-peer.sh home-pc       # 추가 → /etc/wireguard/clients/home-pc.conf 생성, 휴대폰용 QR 출력
sudo ./remove-peer.sh home-pc    # 삭제
sudo ./status.sh                 # 피어 목록·마지막 접속·전송량
```

기기마다 피어를 하나씩 만드세요 (같은 설정을 여러 기기에서 동시에 쓰면 서로 끊깁니다).

### 설정 파일을 PC 로 가져오기

PC 의 PowerShell 에서:

```powershell
ssh -i <개인키> ubuntu@<공인IP> "sudo cat /etc/wireguard/clients/home-pc.conf" > $env:USERPROFILE\Downloads\home-pc.conf
```

이 파일에는 개인키가 있으니 메일·메신저로 보내지 마세요.

---

## 3. Windows 클라이언트

### 3-1. 엔진 준비 (둘 중 하나)
HAIN VPN 은 WireGuard 공식 엔진을 사용합니다.

- **방법 A (권장, 간단)**: https://www.wireguard.com/install/ 에서 **WireGuard for Windows** 를 설치합니다. HAIN VPN 이 `C:\Program Files\WireGuard\wireguard.exe` 를 찾아 터널 서비스를 등록합니다.
- **방법 B (단독 실행)**: `tunnel.dll` 과 `wireguard.dll` 을 `HainVpn.exe` 와 같은 폴더에 둡니다. 이 경우 HainVpn.exe 자체가 터널 서비스로 동작하며 공식 클라이언트 설치가 필요 없습니다.
  - `tunnel.dll`: [wireguard-windows/embeddable-dll-service](https://github.com/WireGuard/wireguard-windows/tree/master/embeddable-dll-service) 에서 `build.bat` 로 빌드 (Go 필요)
  - `wireguard.dll`: https://download.wireguard.com/wireguard-nt/ 에서 내려받기

두 DLL 이 모두 있으면 방법 B 가 우선합니다.

### 3-2. HainVpn.exe 받기
- GitHub 저장소 → **Actions → Build Windows client** → 최신 실행 → **Artifacts** 에서 `HainVpn-win-x64` 내려받기 (ARM PC 는 `win-arm64`)
- 또는 직접 빌드 (.NET 8 SDK 필요):
  ```powershell
  dotnet publish client/HainVpn/HainVpn.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o publish
  ```

> Python 판 클라이언트를 쓰려면 [client-python/README.md](client-python/README.md) 를 보세요. 사용법은 아래와 같습니다.

### 3-3. 사용
1. `HainVpn.exe` 실행 (관리자 권한 요청이 뜹니다. 터널 서비스 등록에 필요)
2. **설정 가져오기** → 받은 `.conf` 선택. 설정은 `C:\ProgramData\HainVpn\hain.conf` 에 관리자/SYSTEM 만 읽을 수 있게 저장됩니다.
3. **연결** / **연결 해제**. 창을 닫아도 알림 영역(트레이)에 남고, 터널은 Windows 서비스(`WireGuardTunnel$hain`)로 계속 유지됩니다.
4. 확인: 브라우저에서 https://ifconfig.me 를 열어 서버 공인 IP 가 보이면 정상입니다.
5. 연결되어 있는 동안 창 아래쪽 그래프에 최근 60초의 **받기(파랑)/보내기(주황)** 속도가 작업 관리자처럼 1초마다 흘러갑니다. 현재 속도와 누적 전송량은 그래프 아래, 트레이 아이콘에 마우스를 올려도 보입니다.

설정의 `AllowedIPs = 0.0.0.0/0, ::/0` 때문에 모든 트래픽이 터널로 가며, WireGuard Windows 엔진이 터널 밖 트래픽을 차단(킬 스위치)합니다.

---

## 4. 문제 해결

| 증상 | 확인할 것 |
|---|---|
| 연결됨인데 인터넷이 안 됨 | 서버에서 `sudo wg show` 의 `latest handshake` 가 있는지. 없으면 보안 목록 UDP 51820, 서버 iptables(`sudo iptables -L INPUT -n --line-numbers`) 확인 |
| 핸드셰이크는 되는데 웹이 안 열림 | 서버에서 `sysctl net.ipv4.ip_forward` 가 1 인지, `sudo iptables -t nat -L -n` 에 MASQUERADE 가 있는지 |
| 일부 사이트만 느리거나 멈춤 | MTU 를 1380 정도로 낮춰 보세요 (`.conf` 의 `MTU =`) |
| 회사/공용망에서 UDP 차단 | `--port 443` 등 다른 포트로 재설치 (UDP 자체를 막는 망은 WireGuard 로는 우회 불가) |
| 클라이언트 "엔진을 찾을 수 없음" | 3-1 의 방법 A 또는 B 준비 |

---

## 5. 다음 단계 (예정)

- 부팅 시 자동 연결 옵션
- 마지막 핸드셰이크 표시
- 서버 여러 대 선택 (도쿄/오사카)
- 설치 파일(MSI) 및 코드 서명

> VPN 사용 시 각 서비스의 이용약관과 관련 법령을 지켜 주세요.
