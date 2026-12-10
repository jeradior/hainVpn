#!/usr/bin/env bash
# HAIN VPN - 서버 상태 확인 (피어 목록, 마지막 핸드셰이크, 전송량)
# 사용법:  sudo ./status.sh
set -euo pipefail

WG_DIR="/etc/wireguard"
# shellcheck disable=SC1091
source "$WG_DIR/hainvpn.env"

echo "== 서비스 상태"
systemctl --no-pager --lines=0 status "wg-quick@${WG_IF}" || true
echo
echo "== 등록된 피어 (이름 → 공개키)"
awk '/^# peer: /{name=$3} /^PublicKey = /{if(name){print "  " name " → " $3; name=""}}' "$WG_DIR/$WG_IF.conf"
echo
echo "== 실시간 상태"
wg show "$WG_IF"
