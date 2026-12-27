#!/usr/bin/env bash
set -euo pipefail

# Provision one WireGuard full-tunnel client on Ubuntu 22.04/24.04.
# Run as root: sudo bash setup-wireguard.sh
# Optional: WG_ENDPOINT=vpn.example.com WG_PORT=51820 WAN_IFACE=eth0

if [[ "\${EUID}" -ne 0 ]]; then
  echo "Run this script as root: sudo bash setup-wireguard.sh" >&2
  exit 1
fi

WG_PORT="\${WG_PORT:-51820}"
WG_ENDPOINT="\${WG_ENDPOINT:-}"
WG_INTERFACE="\${WG_INTERFACE:-wg0}"
WAN_IFACE="\${WAN_IFACE:-$(ip -4 route list default 2>/dev/null | awk '{for (i=1;i<=NF;i++) if ($i=="dev") {print $(i+1); exit}}')}"

if ! [[ "$WG_PORT" =~ ^[0-9]{1,5}$ ]] || (( WG_PORT < 1 || WG_PORT > 65535 )); then
  echo "WG_PORT must be a UDP port from 1 to 65535." >&2
  exit 1
fi
if [[ -z "$WAN_IFACE" ]]; then
  echo "Cannot detect the public network interface. Set WAN_IFACE, e.g. WAN_IFACE=eth0." >&2
  exit 1
fi
if ! ip link show "$WAN_IFACE" >/dev/null 2>&1; then
  echo "Network interface '$WAN_IFACE' does not exist." >&2
  exit 1
fi
if [[ -z "$WG_ENDPOINT" ]]; then
  if ! command -v curl >/dev/null 2>&1; then
    apt-get update
    DEBIAN_FRONTEND=noninteractive apt-get install -y curl
  fi
  WG_ENDPOINT="$(curl -4fsS --max-time 10 https://api.ipify.org || true)"
fi
if [[ -z "$WG_ENDPOINT" ]]; then
  echo "Set WG_ENDPOINT to this server's public IPv4 address or DNS name." >&2
  exit 1
fi

WG_DIR="/etc/wireguard"
CLIENT_DIR="/root/kj6-wireguard"
SERVER_CONF="\${WG_DIR}/\${WG_INTERFACE}.conf"
CLIENT_CONF="\${CLIENT_DIR}/client.conf"

if [[ -e "$SERVER_CONF" || -e "$CLIENT_CONF" ]]; then
  echo "A WireGuard config already exists. This script will not overwrite it." >&2
  exit 1
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y wireguard iptables

umask 077
mkdir -p "$WG_DIR" "$CLIENT_DIR"
chmod 700 "$WG_DIR" "$CLIENT_DIR"

SERVER_PRIVATE="$(wg genkey)"
SERVER_PUBLIC="$(printf '%s' "$SERVER_PRIVATE" | wg pubkey)"
CLIENT_PRIVATE="$(wg genkey)"
CLIENT_PUBLIC="$(printf '%s' "$CLIENT_PRIVATE" | wg pubkey)"

cat > "$SERVER_CONF" <<EOF
[Interface]
Address = 10.77.77.1/24
ListenPort = \${WG_PORT}
PrivateKey = \${SERVER_PRIVATE}
SaveConfig = false
PostUp = iptables -A FORWARD -i %i -j ACCEPT; iptables -A FORWARD -o %i -j ACCEPT; iptables -t nat -A POSTROUTING -o \${WAN_IFACE} -j MASQUERADE
PostDown = iptables -D FORWARD -i %i -j ACCEPT; iptables -D FORWARD -o %i -j ACCEPT; iptables -t nat -D POSTROUTING -o \${WAN_IFACE} -j MASQUERADE

[Peer]
PublicKey = \${CLIENT_PUBLIC}
AllowedIPs = 10.77.77.2/32
EOF
chmod 600 "$SERVER_CONF"

cat > /etc/sysctl.d/99-kj6-wireguard.conf <<'EOF'
net.ipv4.ip_forward=1
EOF
sysctl --system >/dev/null

cat > "$CLIENT_CONF" <<EOF
[Interface]
PrivateKey = \${CLIENT_PRIVATE}
Address = 10.77.77.2/32
DNS = 1.1.1.1, 1.0.0.1
MTU = 1420

[Peer]
PublicKey = \${SERVER_PUBLIC}
Endpoint = \${WG_ENDPOINT}:\${WG_PORT}
AllowedIPs = 0.0.0.0/0
PersistentKeepalive = 25
EOF
chmod 600 "$CLIENT_CONF"

if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -qi "Status: active"; then
  ufw allow "\${WG_PORT}/udp"
  ufw route allow in on "$WG_INTERFACE" out on "$WAN_IFACE"
fi

systemctl enable --now "wg-quick@\${WG_INTERFACE}"

echo
echo "WireGuard server is active."
echo "Listen port: \${WG_PORT}/udp"
echo "Public endpoint: \${WG_ENDPOINT}:\${WG_PORT}"
echo
echo "CLIENT CONFIGURATION CREATED:"
echo "  \${CLIENT_CONF}"
echo
echo "Copy it securely to the phone, then import it in KJ6 Native DPI > WireGuard VPN."
echo "After importing, securely remove the client file from this server:"
echo "  shred -u \${CLIENT_CONF}"
echo
echo "IMPORTANT: also allow UDP \${WG_PORT} in your VPS/cloud-provider firewall."
