#!/usr/bin/env bash
# Installs the my-wisp server as a systemd user service and publishes it on the tailnet over HTTPS.
set -euo pipefail

PORT=8477
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
UNIT_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"

ENV_FILE="${XDG_CONFIG_HOME:-$HOME/.config}/mywisp/server.env"

# The server refuses to run without a token, so create one on the first install.
if ! grep -qsE '^(MYWISP_TOKEN|MYWISP_ALLOW_NO_TOKEN)=' "$ENV_FILE"; then
  mkdir -p "$(dirname "$ENV_FILE")"
  (umask 077 && echo "MYWISP_TOKEN=$(python3 -c 'import secrets; print(secrets.token_urlsafe(12))')" >> "$ENV_FILE")
fi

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
TOKEN="$(sed -n 's/^MYWISP_TOKEN=//p' "$ENV_FILE" | tail -1)"
if [ -n "$TOKEN" ]; then
  echo "Token for the app:          $TOKEN"
else
  echo "Running without a token (MYWISP_ALLOW_NO_TOKEN=1 in $ENV_FILE)."
fi
