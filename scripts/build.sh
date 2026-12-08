#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

echo "[FeatureIQ] Building Java Core & Swing Dashboard with Maven..."
mvn -f "${ROOT_DIR}/pom.xml" install -DskipTests

ARDUINO_CLI="$(command -v arduino-cli || echo "/opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli")"
if [[ -x "${ARDUINO_CLI}" ]]; then
    echo "[FeatureIQ] Compiling ESP32 firmware (compile-only, no upload)..."
    "${ARDUINO_CLI}" compile \
        --fqbn esp32:esp32:esp32 \
        --build-path "${ROOT_DIR}/firmware/build" \
        "${ROOT_DIR}/firmware/FeatureIQ_ESP32"
else
    echo "[WARN] arduino-cli not found; skipping ESP32 firmware compilation."
fi

echo "[FeatureIQ] Build finished."
