#!/usr/bin/env bash
# HAIN VPN - 클라이언트(피어) 추가
#
# 사용법:  sudo ./add-peer.sh <이름>
#   예)    sudo ./add-peer.sh home-pc
#
# 결과:  /etc/wireguard/clients/<이름>.conf 생성 (개인키 포함, 권한 600)
#        이 파일을 안전한 방법(scp 등)으로 PC 에 옮겨 HAIN VPN 클라이언트에서 가져오기 하세요.
#        휴대폰은 화면에 출력되는 QR 코드를 WireGuard 앱으로 스캔하면 됩니다.
set -euo pipefail

WG_DIR="/etc/wireguard"

if [[ $EUID -ne 0 ]]; then
  echo "root 권한이 필요합니다. sudo 로 실행하세요." >&2
  exit 1
fi

NAME="${1:-}"
if [[ ! "$NAME" =~ ^[A-Za-z0-9_-]{1,32}$ ]]; then
  echo "사용법: sudo $0 <이름>   (영문/숫자/-/_ 만, 32자 이내)" >&2
  exit 1
fi

# shellcheck disable=SC1091
source "$WG_DIR/hainvpn.env"
CONF="$WG_DIR/$WG_IF.conf"
OUT="$WG_DIR/clients/$NAME.conf"

if [[ -f "$OUT" ]] || grep -q "^# peer: ${NAME}$" "$CONF"; then
  echo "이미 '$NAME' 피어가 있습니다." >&2
  exit 1
fi

# 비어 있는 다음 IP 찾기 (.2 ~ .254)
CLIENT_IP=""
for i in $(seq 2 254); do
  if ! grep -q "AllowedIPs = ${SUBNET_PREFIX}.${i}/32" "$CONF"; then
    CLIENT_IP="${SUBNET_PREFIX}.${i}"
    break
  fi
done
if [[ -z "$CLIENT_IP" ]]; then
  echo "할당 가능한 IP 가 없습니다." >&2
  exit 1
fi

umask 077
CLIENT_PRIV="$(wg genkey)"
CLIENT_PUB="$(echo "$CLIENT_PRIV" | wg pubkey)"
PSK="$(wg genpsk)"
SERVER_PUB="$(cat "$WG_DIR/server.pub")"

# 서버 설정에 피어 추가
cat >> "$CONF" <<EOF
# peer: ${NAME}
[Peer]
PublicKey = ${CLIENT_PUB}
PresharedKey = ${PSK}
AllowedIPs = ${CLIENT_IP}/32

EOF

# 클라이언트 설정 파일
# AllowedIPs 에 ::/0 을 넣어 IPv6 트래픽도 터널로 보냅니다(서버에 IPv6 가 없으므로 사실상 IPv6 유출 차단).
cat > "$OUT" <<EOF
[Interface]
PrivateKey = ${CLIENT_PRIV}
Address = ${CLIENT_IP}/32
DNS = ${DNS}
MTU = ${MTU}

[Peer]
PublicKey = ${SERVER_PUB}
PresharedKey = ${PSK}
Endpoint = ${ENDPOINT}:${PORT}
AllowedIPs = 0.0.0.0/0, ::/0
PersistentKeepalive = 25
EOF
chmod 600 "$OUT"

# 서비스 재시작 없이 적용
wg syncconf "$WG_IF" <(wg-quick strip "$WG_IF")

echo "피어 '$NAME' 추가 완료 (IP: $CLIENT_IP)"
echo "클라이언트 설정 파일: $OUT"
echo
echo "PC 로 가져오기 예시 (PC 의 PowerShell 에서):"
echo "  ssh ubuntu@${ENDPOINT} \"sudo cat $OUT\" > \$env:USERPROFILE\\Downloads\\${NAME}.conf"
echo
if command -v qrencode >/dev/null; then
  echo "휴대폰용 QR 코드:"
  qrencode -t ansiutf8 < "$OUT"
fi
