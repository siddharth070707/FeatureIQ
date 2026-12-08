#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

echo "[FeatureIQ] Running Java unit & integration tests (Maven Surefire)..."
mvn -f "${ROOT_DIR}/pom.xml" test

VENV_PY="${ROOT_DIR}/edge-ai/.venv/bin/python"
if [[ -x "${VENV_PY}" ]]; then
    echo "[FeatureIQ] Running Edge AI Python <-> ESP32 C++ parity verification..."
    "${VENV_PY}" "${ROOT_DIR}/edge-ai/verify_model_parity.py"
    echo "[FeatureIQ] Running cross-language ESP32 C++ DSP integration test..."
    "${VENV_PY}" "${ROOT_DIR}/tests/verify_end_to_end.py"
else
    echo "[WARN] Python venv not found at ${VENV_PY}; run scripts/setup.sh first."
fi

ARDUINO_CLI="$(command -v arduino-cli || echo "/opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli")"
if [[ -x "${ARDUINO_CLI}" ]]; then
    echo "[FeatureIQ] Verifying ESP32 firmware compilation..."
    "${ARDUINO_CLI}" compile \
        --fqbn esp32:esp32:esp32 \
        --build-path "${ROOT_DIR}/firmware/build" \
        "${ROOT_DIR}/firmware/FeatureIQ_ESP32"
fi

echo "[FeatureIQ] All automated checks passed."
