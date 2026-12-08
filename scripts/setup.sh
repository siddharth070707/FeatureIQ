#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

echo "[FeatureIQ] Checking toolchain..."
java -version
mvn -version
python3 --version

VENV_DIR="${ROOT_DIR}/edge-ai/.venv"
if [[ ! -d "${VENV_DIR}" ]]; then
    echo "[FeatureIQ] Creating Python virtual environment at ${VENV_DIR}..."
    python3 -m venv "${VENV_DIR}"
fi

echo "[FeatureIQ] Installing Python ML dependencies..."
"${VENV_DIR}/bin/pip" install --upgrade pip -q
"${VENV_DIR}/bin/pip" install -q numpy scipy scikit-learn requests obspy

if [[ ! -f "${ROOT_DIR}/edge-ai/models/acoustic_tree.json" ]] || [[ ! -f "${ROOT_DIR}/edge-ai/models/seismic_tree.json" ]]; then
    echo "[FeatureIQ] Downloading datasets and training Edge AI models..."
    "${VENV_DIR}/bin/python" "${ROOT_DIR}/edge-ai/download_datasets.py"
    "${VENV_DIR}/bin/python" "${ROOT_DIR}/edge-ai/train_and_export.py"
fi

echo "[FeatureIQ] Setup complete."
