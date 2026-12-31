#!/usr/bin/env bash
set -euo pipefail

export DISPLAY="${DISPLAY:-:99}"
if [[ -z "${YUKI_VNC_PASSWORD:-}" ]]; then
  VNC_PASS="$(head -c 512 /dev/urandom | LC_ALL=C tr -dc 'A-Za-z0-9' | cut -c1-8)"
else
  VNC_PASS="${YUKI_VNC_PASSWORD}"
fi
CDP_PORT="${YUKI_CDP_PORT:-9222}"
SCREEN_W="${YUKI_SCREEN_WIDTH:-1440}"
SCREEN_H="${YUKI_SCREEN_HEIGHT:-900}"
PROFILE_DIR="${YUKI_CHROME_PROFILE_DIR:-${HOME}/.chrome-profile}"

mkdir -p "${HOME}/.vnc" "${PROFILE_DIR}" /workspace /workspace/downloads
VNC_PASSWD_BIN="$(command -v vncpasswd || command -v tigervncpasswd || true)"
if [[ -z "${VNC_PASSWD_BIN}" ]]; then
  echo "missing vncpasswd/tigervncpasswd" >&2
  exit 127
fi
printf '%s\n' "${VNC_PASS}" | "${VNC_PASSWD_BIN}" -f > "${HOME}/.vnc/passwd"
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

# Wait for X11 socket readiness instead of fixed sleep.
DISP_NUM="${DISPLAY#:}"
DISP_NUM="${DISP_NUM%%.*}"
for _ in $(seq 1 50); do
  if [[ -S "/tmp/.X11-unix/X${DISP_NUM}" ]]; then
    break
  fi
  sleep 0.1
done

exec /usr/local/bin/yuki-daemon \
  --listen ":6080" \
  --vnc "127.0.0.1:5900" \
  --cdp "http://127.0.0.1:${CDP_PORT}" \
  --display "${DISPLAY}" \
  --workspace "/workspace" \
  --manage-chromium \
  --chrome-profile "${PROFILE_DIR}" \
  --screen-width "${SCREEN_W}" \
  --screen-height "${SCREEN_H}"
