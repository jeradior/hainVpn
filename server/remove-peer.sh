#!/usr/bin/env bash
# HAIN VPN - 클라이언트(피어) 삭제
# 사용법:  sudo ./remove-peer.sh <이름>
set -euo pipefail

WG_DIR="/etc/wireguard"

if [[ $EUID -ne 0 ]]; then
  echo "root 권한이 필요합니다. sudo 로 실행하세요." >&2
  exit 1
fi

NAME="${1:-}"
if [[ -z "$NAME" ]]; then
  echo "사용법: sudo $0 <이름>" >&2
  exit 1
fi

# shellcheck disable=SC1091
source "$WG_DIR/hainvpn.env"
CONF="$WG_DIR/$WG_IF.conf"

if ! grep -q "^# peer: ${NAME}$" "$CONF"; then
  echo "'$NAME' 피어가 없습니다." >&2
  exit 1
fi

cp "$CONF" "$CONF.bak"
# '# peer: 이름' 줄부터 다음 빈 줄까지 삭제
awk -v name="# peer: ${NAME}" '
  $0 == name { skip = 1; next }
  skip && /^[[:space:]]*$/ { skip = 0; next }
  !skip { print }
' "$CONF.bak" > "$CONF"
chmod 600 "$CONF"

rm -f "$WG_DIR/clients/$NAME.conf"
wg syncconf "$WG_IF" <(wg-quick strip "$WG_IF")

echo "피어 '$NAME' 삭제 완료 (백업: $CONF.bak)"
