#!/usr/bin/env bash
# HAIN VPN - WireGuard 서버 설치 스크립트
# 대상: Ubuntu 22.04 / 24.04 (Oracle Cloud Ampere A1 ARM, x86 모두 동작)
#
# 사용법:
#   sudo ./install.sh                         # 기본값으로 설치
#   sudo ./install.sh --port 51820 --endpoint 1.2.3.4 --dns 1.1.1.1
#
# 하는 일:
#   1) wireguard, qrencode, iptables-persistent 설치
#   2) IP 포워딩 + BBR 혼잡제어(속도 개선) 활성화
#   3) 서버 키 생성 (/etc/wireguard/server.key, 권한 600)
#   4) /etc/wireguard/wg0.conf 생성 (NAT/포워딩 규칙 포함)
#   5) Oracle 이미지 기본 iptables 의 REJECT 규칙보다 앞에 UDP 포트 허용 규칙 추가 후 영구 저장
#   6) wg-quick@wg0 서비스 시작 및 부팅 시 자동 시작
set -euo pipefail

PORT=51820
SUBNET_PREFIX="10.66.66"      # VPN 내부 대역 (서버 = .1, 클라이언트 = .2 ~ .254)
DNS="1.1.1.1, 1.0.0.1"
ENDPOINT=""                   # 비우면 공인 IP 자동 감지
MTU=1420
WG_IF="wg0"
WG_DIR="/etc/wireguard"

usage() {
  sed -n '2,20p' "$0"
  exit 1
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --port)     PORT="$2"; shift 2 ;;
    --endpoint) ENDPOINT="$2"; shift 2 ;;
    --dns)      DNS="$2"; shift 2 ;;
    --mtu)      MTU="$2"; shift 2 ;;
    --subnet)   SUBNET_PREFIX="$2"; shift 2 ;;
    -h|--help)  usage ;;
    *) echo "알 수 없는 옵션: $1"; usage ;;
  esac
done

if [[ $EUID -ne 0 ]]; then
  echo "root 권한이 필요합니다. sudo ./install.sh 로 실행하세요." >&2
  exit 1
fi

if [[ -f "$WG_DIR/$WG_IF.conf" ]]; then
  echo "이미 $WG_DIR/$WG_IF.conf 가 있습니다. 재설치하려면 먼저 백업 후 삭제하세요." >&2
  exit 1
fi

echo "==> 패키지 설치"
export DEBIAN_FRONTEND=noninteractive
apt-get update -y
# iptables-persistent 설치 시 뜨는 질문에 자동 응답
echo iptables-persistent iptables-persistent/autosave_v4 boolean true | debconf-set-selections
echo iptables-persistent iptables-persistent/autosave_v6 boolean true | debconf-set-selections
apt-get install -y wireguard wireguard-tools qrencode iptables iptables-persistent curl

echo "==> 커널 파라미터 (IP 포워딩, BBR)"
cat > /etc/sysctl.d/99-hainvpn.conf <<EOF
net.ipv4.ip_forward = 1
net.core.default_qdisc = fq
net.ipv4.tcp_congestion_control = bbr
EOF
sysctl --system >/dev/null

# 외부로 나가는 네트워크 인터페이스 자동 감지 (Oracle 은 보통 enp0s6 또는 ens3)
PUB_IF="$(ip -4 route show default | awk '{for(i=1;i<=NF;i++) if($i=="dev"){print $(i+1); exit}}')"
if [[ -z "$PUB_IF" ]]; then
  echo "기본 네트워크 인터페이스를 찾지 못했습니다." >&2
  exit 1
fi
echo "    외부 인터페이스: $PUB_IF"

if [[ -z "$ENDPOINT" ]]; then
  ENDPOINT="$(curl -4 -fsS --max-time 5 https://api.ipify.org || curl -4 -fsS --max-time 5 https://ifconfig.me || true)"
  if [[ -z "$ENDPOINT" ]]; then
    echo "공인 IP 자동 감지 실패. --endpoint <공인IP> 로 지정하세요." >&2
    exit 1
  fi
fi
echo "    공인 IP(Endpoint): $ENDPOINT"

echo "==> 서버 키 생성"
umask 077
mkdir -p "$WG_DIR/clients"
wg genkey | tee "$WG_DIR/server.key" | wg pubkey > "$WG_DIR/server.pub"
chmod 600 "$WG_DIR/server.key"
SERVER_PRIV="$(cat "$WG_DIR/server.key")"

echo "==> $WG_DIR/$WG_IF.conf 생성"
# Oracle Ubuntu 이미지는 FORWARD 체인 끝에 REJECT 가 있으므로 -I (맨 앞 삽입) 사용
cat > "$WG_DIR/$WG_IF.conf" <<EOF
[Interface]
Address = ${SUBNET_PREFIX}.1/24
ListenPort = ${PORT}
PrivateKey = ${SERVER_PRIV}
MTU = ${MTU}
PostUp   = iptables -I FORWARD 1 -i %i -j ACCEPT; iptables -I FORWARD 1 -o %i -m state --state RELATED,ESTABLISHED -j ACCEPT; iptables -t nat -A POSTROUTING -s ${SUBNET_PREFIX}.0/24 -o ${PUB_IF} -j MASQUERADE; iptables -t mangle -A FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
PostDown = iptables -D FORWARD -i %i -j ACCEPT; iptables -D FORWARD -o %i -m state --state RELATED,ESTABLISHED -j ACCEPT; iptables -t nat -D POSTROUTING -s ${SUBNET_PREFIX}.0/24 -o ${PUB_IF} -j MASQUERADE; iptables -t mangle -D FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu

EOF
chmod 600 "$WG_DIR/$WG_IF.conf"

# add-peer.sh 가 읽어갈 설정값
cat > "$WG_DIR/hainvpn.env" <<EOF
WG_IF=${WG_IF}
PORT=${PORT}
SUBNET_PREFIX=${SUBNET_PREFIX}
DNS="${DNS}"
ENDPOINT=${ENDPOINT}
MTU=${MTU}
EOF
chmod 600 "$WG_DIR/hainvpn.env"

echo "==> 방화벽(호스트 iptables) UDP ${PORT} 허용"
# Oracle 이미지의 INPUT 체인은 22번 외 전부 REJECT. 그 앞에 넣어야 합니다.
if ! iptables -C INPUT -p udp --dport "$PORT" -j ACCEPT 2>/dev/null; then
  iptables -I INPUT 1 -p udp --dport "$PORT" -j ACCEPT
fi
# ufw 가 켜져 있는 이미지라면 함께 허용
if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
  ufw allow "${PORT}/udp"
fi
netfilter-persistent save

echo "==> WireGuard 시작"
systemctl enable --now "wg-quick@${WG_IF}"

echo
echo "설치 완료."
echo "  서버 공개키 : $(cat "$WG_DIR/server.pub")"
echo "  접속 주소   : ${ENDPOINT}:${PORT} (UDP)"
echo
echo "다음 단계:"
echo "  1) Oracle 콘솔에서 VCN 보안 목록에 UDP ${PORT} 수신 규칙을 추가하세요 (README 참고)."
echo "  2) 클라이언트 추가:  sudo ./add-peer.sh 내PC"
