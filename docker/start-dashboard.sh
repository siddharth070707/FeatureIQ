#!/usr/bin/env bash
set -euo pipefail

SCREEN_RES="${FEATUREIQ_VNC_RESOLUTION:-1920x1080x24}"
ZOOM_PCT="${FEATUREIQ_DASHBOARD_ZOOM:-100}"

# Clean up stale X lock if container restarts
rm -f /tmp/.X99-lock /tmp/.X11-unix/X99

Xvfb :99 -screen 0 "${SCREEN_RES}" -ac +extension GLX +render -noreset &
XVFB_PID=$!

for _ in $(seq 1 30); do
    if xdpyinfo -display :99 >/dev/null 2>&1 || [[ -S /tmp/.X11-unix/X99 ]]; then
        break
    fi
    sleep 0.2
done

openbox &
x11vnc -display :99 -forever -shared -nopw -rfbport 5900 -quiet &
websockify --web=/usr/share/novnc/ 6080 localhost:5900 &

cleanup() {
    kill "${XVFB_PID}" 2>/dev/null || true
}
trap cleanup EXIT

exec java \
    -cp "/app/featureiq-dashboard.jar:/app/libs/*" \
    com.featureiq.dashboard.FeatureIQDashboardMain \
    --zoom="${ZOOM_PCT}"
