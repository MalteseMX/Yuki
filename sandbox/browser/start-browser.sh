#!/usr/bin/env bash
set -euo pipefail

export DISPLAY="${DISPLAY:-:99}"
if [[ -z "${YUKI_VNC_PASSWORD:-}" ]]; then
  VNC_PASS="$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 8)"
else
  VNC_PASS="${YUKI_VNC_PASSWORD}"
fi
CDP_PORT="${YUKI_CDP_PORT:-9222}"
SCREEN_W="${YUKI_SCREEN_WIDTH:-1440}"
SCREEN_H="${YUKI_SCREEN_HEIGHT:-900}"

mkdir -p "${HOME}/.vnc" "${HOME}/.chrome-profile" /workspace
printf '%s\n' "${VNC_PASS}" | vncpasswd -f > "${HOME}/.vnc/passwd"
chmod 600 "${HOME}/.vnc/passwd"

# Start headless Xvnc framebuffer; no desktop environment or terminal window is launched.
Xvnc "${DISPLAY}" \
  -rfbport 5900 \
  -localhost \
  -geometry "${SCREEN_W}x${SCREEN_H}" \
  -depth 24 \
  -SecurityTypes VncAuth \
  -PasswordFile "${HOME}/.vnc/passwd" \
  -AcceptSetDesktopSize=1 &

sleep 1

# Keep ONLY Chromium filling 100% of the framebuffer with CDP bound to localhost.
(
  while true; do
    chromium \
      --no-sandbox \
      --disable-dev-shm-usage \
      --disable-gpu \
      --no-first-run \
      --no-default-browser-check \
      --disable-background-networking \
      --disable-sync \
      --window-position=0,0 \
      --window-size="${SCREEN_W},${SCREEN_H}" \
      --start-maximized \
      --remote-debugging-address=127.0.0.1 \
      --remote-debugging-port="${CDP_PORT}" \
      --user-data-dir="${HOME}/.chrome-profile" \
      about:blank >/tmp/chromium.log 2>&1 || true
    sleep 1
  done
) &

exec /usr/local/bin/yuki-daemon \
  --listen ":6080" \
  --vnc "127.0.0.1:5900" \
  --cdp "http://127.0.0.1:${CDP_PORT}" \
  --display "${DISPLAY}" \
  --workspace "/workspace"
