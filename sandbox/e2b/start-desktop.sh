#!/usr/bin/env bash
set -euo pipefail

export DISPLAY="${DISPLAY:-:99}"
VNC_PASS="${YUKI_VNC_PASSWORD:-yukivnc8}"

mkdir -p "${HOME}/.vnc" /workspace
printf '%s\n' "${VNC_PASS}" | vncpasswd -f > "${HOME}/.vnc/passwd"
chmod 600 "${HOME}/.vnc/passwd"

Xvnc "${DISPLAY}" \
  -rfbport 5900 \
  -localhost \
  -geometry 1440x900 \
  -depth 24 \
  -SecurityTypes VncAuth \
  -PasswordFile "${HOME}/.vnc/passwd" \
  -AcceptSetDesktopSize=1 &

sleep 1
openbox-session >/tmp/openbox.log 2>&1 &

exec /usr/local/bin/yuki-daemon --listen ":6080" --vnc "127.0.0.1:5900" --display "${DISPLAY}"
