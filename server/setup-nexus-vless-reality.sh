#!/usr/bin/env bash
set -Eeuo pipefail

CONFIG="/etc/sing-box/config.json"
SERVER_ADDRESS="${NEXUS_SERVER_ADDRESS:-}"
SERVER_NAME="${NEXUS_SERVER_NAME:-www.microsoft.com}"
COUNTRY_CODE="${NEXUS_COUNTRY_CODE:-DE}"
FORCE=0

usage() {
  echo "Usage: sudo NEXUS_SERVER_ADDRESS=PUBLIC_IP NEXUS_COUNTRY_CODE=DE bash $0 [--force]"
  echo "Optional: NEXUS_SERVER_NAME=www.microsoft.com"
}

for arg in "$@"; do
  case "$arg" in
    --force) FORCE=1 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown argument: $arg" >&2; usage; exit 2 ;;
  esac
done

[[ "${EUID}" -eq 0 ]] || { echo "Run as root." >&2; exit 1; }
[[ -r /etc/os-release ]] || { echo "Cannot identify Linux distribution." >&2; exit 1; }
. /etc/os-release
[[ "${ID:-}" == "ubuntu" || "${ID:-}" == "debian" ]] || {
  echo "Only Ubuntu and Debian are supported." >&2; exit 1;
}

if [[ -f "$CONFIG" && "$FORCE" -ne 1 ]]; then
  echo "Existing config found at $CONFIG; refusing to overwrite. Use --force for a timestamped backup." >&2
  exit 1
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y ca-certificates curl openssl iproute2

if [[ -z "$SERVER_ADDRESS" ]]; then
  SERVER_ADDRESS="$(curl -4 -fsS --connect-timeout 5 https://api.ipify.org || true)"
fi
[[ "$SERVER_ADDRESS" =~ ^[A-Za-z0-9.-]+$ ]] || {
  echo "Set NEXUS_SERVER_ADDRESS to this VPS public IPv4 or DNS name." >&2; exit 1;
}
[[ "$SERVER_NAME" =~ ^[A-Za-z0-9.-]+$ ]] || {
  echo "NEXUS_SERVER_NAME must be a DNS hostname." >&2; exit 1;
}
COUNTRY_CODE="$(printf '%s' "$COUNTRY_CODE" | tr '[:lower:]' '[:upper:]')"
[[ "$COUNTRY_CODE" =~ ^[A-Z]{2}$ ]] || { echo "NEXUS_COUNTRY_CODE must be two letters." >&2; exit 1; }

if command -v ss >/dev/null 2>&1 && ss -lntH | awk '$4 ~ /:443$/ {found=1} END {exit !found}'; then
  echo "TCP/443 is already occupied." >&2
  exit 1
fi

# Official signed SagerNet package repository.
install -d -m 0755 /etc/apt/keyrings
curl -fsSL https://packages.sagernet.org/gpg.key -o /etc/apt/keyrings/sagernet.asc
chmod 0644 /etc/apt/keyrings/sagernet.asc
cat > /etc/apt/sources.list.d/sagernet.sources <<'EOF'
Types: deb
URIs: https://packages.sagernet.org/deb/
Suites: *
Components: *
Enabled: yes
Signed-By: /etc/apt/keyrings/sagernet.asc
EOF
apt-get update
apt-get install -y sing-box

if [[ -f "$CONFIG" ]]; then
  cp -a "$CONFIG" "${CONFIG}.backup.$(date -u +%Y%m%dT%H%M%SZ)"
fi

UUID="$(sing-box generate uuid)"
KEY_OUTPUT="$(sing-box generate reality-keypair)"
PRIVATE_KEY="$(awk '/PrivateKey:/ {print $2}' <<< "$KEY_OUTPUT")"
PUBLIC_KEY="$(awk '/PublicKey:/ {print $2}' <<< "$KEY_OUTPUT")"
SHORT_ID="$(openssl rand -hex 4)"
[[ -n "$UUID" && -n "$PRIVATE_KEY" && -n "$PUBLIC_KEY" && -n "$SHORT_ID" ]] || {
  echo "Failed to generate sing-box credentials." >&2; exit 1;
}

install -d -m 0755 /etc/sing-box
cat > "$CONFIG" <<EOF
{
  "log": {"level": "warn", "timestamp": true},
  "inbounds": [{
    "type": "vless",
    "tag": "nexus-vless-reality",
    "listen": "::",
    "listen_port": 443,
    "users": [{"name": "nexus-default", "uuid": "$UUID", "flow": "xtls-rprx-vision"}],
    "tls": {
      "enabled": true,
      "server_name": "$SERVER_NAME",
      "reality": {
        "enabled": true,
        "handshake": {"server": "$SERVER_NAME", "server_port": 443},
        "private_key": "$PRIVATE_KEY",
        "short_id": ["$SHORT_ID"]
      }
    }
  }],
  "outbounds": [{"type": "direct", "tag": "direct"}, {"type": "block", "tag": "block"}],
  "route": {"final": "direct"}
}
EOF
chown root:root "$CONFIG"
chmod 0600 "$CONFIG"
sing-box check -c "$CONFIG"

# Open only TCP/443 when UFW is already active; never enable a firewall automatically.
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
  ufw allow 443/tcp
fi

systemctl enable sing-box
systemctl restart sing-box
sleep 2
if ! systemctl is-active --quiet sing-box; then
  journalctl -u sing-box --no-pager -n 60 >&2 || true
  echo "sing-box failed to start. Inspect the service log before using this node." >&2
  exit 1
fi

LINK="vless://${UUID}@${SERVER_ADDRESS}:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=${SERVER_NAME}&fp=chrome&pbk=${PUBLIC_KEY}&sid=${SHORT_ID}&type=tcp#KJ6-NEXUS-${COUNTRY_CODE}"
OUT_DIR="/root/kj6-nexus"
install -d -m 0700 "$OUT_DIR"
printf '%s\n' "$LINK" > "$OUT_DIR/client-link.txt"
chmod 0600 "$OUT_DIR/client-link.txt"

python3 - "$COUNTRY_CODE" "$LINK" > "$OUT_DIR/node-registration.json" <<'PY'
import json
import sys
country, uri = sys.argv[1], sys.argv[2]
print(json.dumps({
    "name": f"KJ6 NEXUS {country} 01",
    "country_code": country,
    "city": "",
    "protocol": "vless",
    "uri": uri,
    "priority": 100
}, ensure_ascii=False))
PY
chmod 0600 "$OUT_DIR/node-registration.json"

echo "KJ6 NEXUS node installed; sing-box service is active."
echo "Version: $(sing-box version | head -n 1)"
echo "Endpoint: ${SERVER_ADDRESS}:443"
echo "Client URI: $OUT_DIR/client-link.txt (root-only)"
echo "Backend payload: $OUT_DIR/node-registration.json (root-only)"
echo "The Reality private key remains only in $CONFIG."
echo "Service: systemctl status sing-box"
echo "Logs: journalctl -u sing-box -f"
echo "Ensure TCP/443 is also permitted in the VPS provider firewall."
