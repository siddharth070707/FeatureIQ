#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

resolve_dash_cp() {
    echo "$(mvn -f "${ROOT_DIR}/pom.xml" -pl dashboard -Dmdep.outputFile=/dev/stdout -q dependency:build-classpath):${ROOT_DIR}/dashboard/target/classes"
}

open_targets() {
    local target
    for target in "$@"; do
        local full="${ROOT_DIR}/${target}"
        if [[ ! -e "${full}" ]]; then
            echo "[WARN] Missing path: ${full}"
            return 1
        fi
        if command -v antigravity >/dev/null 2>&1; then
            antigravity "${full}" >/dev/null 2>&1 &
        elif command -v code >/dev/null 2>&1; then
            code "${full}" >/dev/null 2>&1 &
        elif command -v xdg-open >/dev/null 2>&1; then
            xdg-open "${full}" >/dev/null 2>&1 &
        else
            echo "  -> ${full}"
        fi
    done
}

verify_targets() {
    local target
    for target in "$@"; do
        local full="${ROOT_DIR}/${target}"
        if [[ ! -e "${full}" ]]; then
            echo "[FAIL] Missing target: ${full}" >&2
            return 1
        fi
        echo "  [OK] ${target}"
    done
}

show_mysql_summary() {
    local props="${ROOT_DIR}/database/db.properties"
    if [[ ! -f "${props}" ]]; then
        echo "[INFO] database/db.properties not configured."
        return 0
    fi
    local db_user db_pass
    db_user="$(grep '^db.user=' "${props}" | cut -d'=' -f2-)"
    db_pass="$(grep '^db.password=' "${props}" | cut -d'=' -f2-)"
    MYSQL_PWD="${db_pass}" mysql -u "${db_user}" -D featureiq -t -e "
        SHOW TABLES;
        SELECT 'devices' AS tbl, COUNT(*) AS rows_cnt FROM devices
        UNION ALL SELECT 'waveform_sessions', COUNT(*) FROM waveform_sessions
        UNION ALL SELECT 'waveform_features', COUNT(*) FROM waveform_features
        UNION ALL SELECT 'classification_results', COUNT(*) FROM classification_results
        UNION ALL SELECT 'anomaly_events', COUNT(*) FROM anomaly_events;
    "
}

run_option() {
    local opt="$1"
    local verify_only="${2:-false}"

    case "${opt}" in
        1)
            echo "[Option 1] Launch FeatureIQ Dashboard"
            verify_targets "scripts/run.sh" "dashboard/target/featureiq-dashboard-1.0.0.jar"
            if [[ "${verify_only}" == "false" ]]; then
                bash "${ROOT_DIR}/scripts/run.sh"
            fi
            ;;
        2)
            echo "[Option 2] Open Java Backend Source Code in Antigravity"
            local files=(
                "java-core/src/main/java/com/featureiq/dsp/FastFourierTransform.java"
                "java-core/src/main/java/com/featureiq/dsp/WaveformProcessor.java"
                "java-core/src/main/java/com/featureiq/dsp/WaveformClassifier.java"
                "java-core/src/main/java/com/featureiq/dsp/AnomalyDetector.java"
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServiceImpl.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "true" ]]; then
                command -v agy >/dev/null 2>&1 && echo "  [OK] agy CLI available: $(command -v agy)"
            else
                open_targets "${files[@]}"
                if command -v agy >/dev/null 2>&1 && command -v x-terminal-emulator >/dev/null 2>&1; then
                    x-terminal-emulator -e bash -lc "cd '${ROOT_DIR}' && agy --add-dir '${ROOT_DIR}'" >/dev/null 2>&1 &
                fi
            fi
            ;;
        3)
            echo "[Option 3] Open Circular Buffer, PriorityQueue & HashMap Implementations"
            local files=(
                "java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java"
                "java-core/src/main/java/com/featureiq/backend/AnomalyPriorityQueue.java"
                "java-core/src/main/java/com/featureiq/backend/ClassificationFeatureLookup.java"
                "java-core/src/main/java/com/featureiq/backend/WaveformHistoryStore.java"
                "java-core/src/main/java/com/featureiq/backend/FrameProcessingQueue.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        4)
            echo "[Option 4] Open Java RMI Server & Client Source Code"
            local files=(
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQService.java"
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServiceImpl.java"
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServerMain.java"
                "dashboard/src/main/java/com/featureiq/dashboard/FeatureIQDashboardFrame.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        5)
            echo "[Option 5] Open MySQL Database Tables & Schema"
            verify_targets "database/schema.sql"
            show_mysql_summary
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "database/schema.sql"
            fi
            ;;
        6)
            echo "[Option 6] Open Java JDBC Implementation"
            local files=(
                "java-core/src/main/java/com/featureiq/db/MySqlWaveformRepository.java"
                "java-core/src/main/java/com/featureiq/db/WaveformRepository.java"
                "java-core/src/main/java/com/featureiq/db/DbConfig.java"
                "java-core/src/main/java/com/featureiq/db/InMemoryWaveformRepository.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        7)
            echo "[Option 7] Open ESP32 Firmware"
            local files=(
                "firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino"
                "firmware/FeatureIQ_ESP32/feature_extractor.h"
                "firmware/FeatureIQ_ESP32/edge_ai_model.h"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        8)
            echo "[Option 8] Run Automated Tests"
            verify_targets "scripts/test.sh"
            if [[ "${verify_only}" == "false" ]]; then
                bash "${ROOT_DIR}/scripts/test.sh"
            fi
            ;;
        9)
            echo "[Option 9] Open Project Documentation"
            local files=(
                "README.md"
                "docs/PROJECT_REPORT.md"
                "docs/VIVA_GUIDE.md"
                "docs/REQUIREMENTS_CHECKLIST.md"
                "edge-ai/MODEL_CARD.md"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        10)
            echo "[Option 10] Open Captured Project Screenshots"
            local files=(
                "docs/screenshots/dashboard_acoustic_replay.png"
                "docs/screenshots/dashboard_mysql_history_tab.png"
                "docs/screenshots/dashboard_seismic_analysis.png"
                "docs/screenshots/dashboard_zoom_200.png"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        *)
            echo "[ERROR] Invalid option: ${opt}" >&2
            return 1
            ;;
    esac
}

case "${1:-}" in
    --verify-all)
        for i in {1..10}; do
            run_option "${i}" "true"
        done
        echo "[FeatureIQ] All 10 launcher options verified successfully."
        ;;
    --option=*)
        run_option "${1#--option=}" "false"
        ;;
    --cli)
        while true; do
            echo ""
            echo "==================================================="
            echo "     FeatureIQ — Faculty Demonstration Launcher    "
            echo "==================================================="
            echo " 1. Launch FeatureIQ Dashboard"
            echo " 2. Open Java Backend Source Code in Antigravity"
            echo " 3. Open Circular Buffer, PriorityQueue & HashMap"
            echo " 4. Open Java RMI Server & Client Source Code"
            echo " 5. Open MySQL Database Tables & Schema"
            echo " 6. Open Java JDBC Implementation"
            echo " 7. Open ESP32 Firmware"
            echo " 8. Run Automated Tests"
            echo " 9. Open Project Documentation"
            echo "10. Open Captured Project Screenshots"
            echo " 0. Exit"
            echo "==================================================="
            read -rp "Select option [0-10]: " choice
            [[ "${choice}" == "0" ]] && break
            run_option "${choice}" "false" || true
        done
        ;;
    *)
        DASH_CP="$(resolve_dash_cp)"
        exec java -cp "${DASH_CP}" com.featureiq.dashboard.DemoLauncherFrame
        ;;
esac
