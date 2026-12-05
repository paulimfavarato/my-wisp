#!/usr/bin/env bash
# Installs the my-wisp server as a systemd user service and publishes it on the tailnet over HTTPS.
set -euo pipefail

PORT=8477
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
UNIT_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"

mkdir -p "$UNIT_DIR"
# The unit runs the script from this checkout, so point ExecStart at wherever it lives.
sed "s|%h/Work/my-wisp/server|$HERE|" "$HERE/mywisp-server.service" > "$UNIT_DIR/mywisp-server.service"
systemctl --user daemon-reload
systemctl --user enable --now mywisp-server.service
systemctl --user restart mywisp-server.service

# Tailnet-only HTTPS in front of the local port (no Funnel, so nothing is exposed to the internet).
tailscale serve --bg --https="$PORT" "http://127.0.0.1:$PORT"

NAME="$(tailscale status --json | python3 -c 'import json,sys; print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))')"
echo
echo "Server address for the app: https://$NAME:$PORT"
