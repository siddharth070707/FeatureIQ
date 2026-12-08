#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -f "${ROOT_DIR}/.env" ]]; then
    set -a
    # shellcheck disable=SC1091
    source "${ROOT_DIR}/.env"
    set +a
fi

echo "[FeatureIQ] Resolving runtime classpath..."
CORE_CP="$(mvn -f "${ROOT_DIR}/pom.xml" -pl java-core -Dmdep.outputFile=/dev/stdout -q dependency:build-classpath):${ROOT_DIR}/java-core/target/classes"
DASH_CP="$(mvn -f "${ROOT_DIR}/pom.xml" -pl dashboard -Dmdep.outputFile=/dev/stdout -q dependency:build-classpath):${ROOT_DIR}/dashboard/target/classes"

echo "[FeatureIQ] Starting FeatureIQ Java RMI Server..."
java -cp "${CORE_CP}" com.featureiq.rmi.FeatureIQServerMain &
RMI_PID=$!

cleanup() {
    if kill -0 "${RMI_PID}" 2>/dev/null; then
        echo "[FeatureIQ] Stopping RMI Server (PID ${RMI_PID})..."
        kill "${RMI_PID}" 2>/dev/null || true
    fi
}
trap cleanup EXIT

sleep 1.5
echo "[FeatureIQ] Launching FeatureIQ Swing Dashboard..."
java -cp "${DASH_CP}" com.featureiq.dashboard.FeatureIQDashboardMain "$@"
