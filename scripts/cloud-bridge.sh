#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -f "${ROOT_DIR}/.env.cloud" ]]; then
    set -a
    # shellcheck disable=SC1091
    source "${ROOT_DIR}/.env.cloud"
    set +a
fi

if [[ -z "${FEATUREIQ_CLOUD_URL:-}" || -z "${FEATUREIQ_TELEMETRY_TOKEN:-}" ]]; then
    echo "Usage:"
    echo "  export FEATUREIQ_CLOUD_URL=\"https://<your-cloud-backend>\""
    echo "  export FEATUREIQ_TELEMETRY_TOKEN=\"<your-bearer-token>\""
    echo "  ./scripts/cloud-bridge.sh"
    echo ""
    echo "Or copy .env.cloud.example to .env.cloud (gitignored) and fill those two values."
    exit 1
fi

CORE_CP="$(mvn -f "${ROOT_DIR}/pom.xml" -pl java-core -Dmdep.outputFile=/dev/stdout -q dependency:build-classpath):${ROOT_DIR}/java-core/target/classes"
echo "[FeatureIQ] Starting lightweight ESP32 -> Cloud HTTPS Telemetry Bridge..."
exec java -cp "${CORE_CP}" com.featureiq.cloud.CloudTelemetryBridgeMain
