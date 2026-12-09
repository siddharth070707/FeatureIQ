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
        UNION ALL SELECT 'anomaly_events', COUNT(*) FROM anomaly_events
        UNION ALL SELECT 'anomaly_episodes', COUNT(*) FROM anomaly_episodes
        UNION ALL SELECT 'baseline_profiles', COUNT(*) FROM baseline_profiles
        UNION ALL SELECT 'analysis_reports', COUNT(*) FROM analysis_reports
        UNION ALL SELECT 'frame_research_metrics', COUNT(*) FROM frame_research_metrics;
        SELECT report_id, generation_mode, window_seconds, pipeline_type, LEFT(source_name, 32) AS src, generated_at
        FROM analysis_reports ORDER BY generated_at DESC LIMIT 5;
        SELECT profile_name, pipeline_type, frame_count, ROUND(mean_rms,4) AS mean_rms, ROUND(stability_score,1) AS stability
        FROM baseline_profiles ORDER BY created_at DESC LIMIT 5;
    "
}

show_docker_summary() {
    echo "=== Docker Compose Containers ==="
    docker compose -f "${ROOT_DIR}/docker-compose.yml" ps -a || true
    echo ""
    echo "=== Persistent Volumes ==="
    docker volume ls --filter name=featureiq || true
}

run_option() {
    local opt="$1"
    local verify_only="${2:-false}"

    case "${opt}" in
        1)
            echo "[Option 1] Launch FeatureIQ Swing Dashboard"
            verify_targets "scripts/run.sh" "dashboard/target/featureiq-dashboard-1.0.0.jar"
            if [[ "${verify_only}" == "false" ]]; then
                bash "${ROOT_DIR}/scripts/run.sh"
            fi
            ;;
        2)
            echo "[Option 2] Inspect DSP, Edge AI, Interpreter & Analysis Report Code"
            local files=(
                "java-core/src/main/java/com/featureiq/dsp/FastFourierTransform.java"
                "java-core/src/main/java/com/featureiq/dsp/WaveformProcessor.java"
                "java-core/src/main/java/com/featureiq/dsp/WaveformWindowAnalyzer.java"
                "java-core/src/main/java/com/featureiq/dsp/IntelligentInterpreter.java"
                "java-core/src/main/java/com/featureiq/dsp/AnomalyEpisodeAggregator.java"
                "java-core/src/main/java/com/featureiq/dsp/BaselineManager.java"
                "java-core/src/main/java/com/featureiq/dsp/ReportGenerator.java"
                "java-core/src/main/java/com/featureiq/dsp/WaveformClassifier.java"
                "java-core/src/main/java/com/featureiq/dsp/DecisionTreeModel.java"
                "java-core/src/main/java/com/featureiq/dsp/AnomalyDetector.java"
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
            echo "[Option 3] Inspect Data Structures & Wi-Fi/USB Telemetry Bridges"
            local files=(
                "java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java"
                "java-core/src/main/java/com/featureiq/backend/AnomalyPriorityQueue.java"
                "java-core/src/main/java/com/featureiq/backend/ClassificationFeatureLookup.java"
                "java-core/src/main/java/com/featureiq/backend/WaveformHistoryStore.java"
                "java-core/src/main/java/com/featureiq/backend/FrameProcessingQueue.java"
                "java-core/src/main/java/com/featureiq/backend/Fiq1ProtocolParser.java"
                "java-core/src/main/java/com/featureiq/backend/Esp32WifiBridge.java"
                "java-core/src/main/java/com/featureiq/backend/Esp32SerialBridge.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        4)
            echo "[Option 4] Inspect Java RMI Server & Dashboard Client"
            local files=(
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQService.java"
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServiceImpl.java"
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServerMain.java"
                "dashboard/src/main/java/com/featureiq/dashboard/FeatureIQDashboardFrame.java"
                "dashboard/src/main/java/com/featureiq/dashboard/WindowAnalysisPanel.java"
                "dashboard/src/main/java/com/featureiq/dashboard/BaselineComparisonPanel.java"
                "dashboard/src/main/java/com/featureiq/dashboard/AnalysisReportPanel.java"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        5)
            echo "[Option 5] Inspect MySQL Schema, Records, Baselines & Saved Analysis Reports"
            verify_targets "database/schema.sql"
            show_mysql_summary
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "database/schema.sql"
            fi
            ;;
        6)
            echo "[Option 6] Inspect Java JDBC & Non-Destructive Schema Migrations"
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
            echo "[Option 7] Inspect ESP32 Firmware (Wi-Fi UDP/TCP + USB + Edge AI)"
            local files=(
                "firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino"
                "firmware/FeatureIQ_ESP32/wifi_secrets.h.template"
                "firmware/FeatureIQ_ESP32/feature_extractor.h"
                "firmware/FeatureIQ_ESP32/edge_ai_model.h"
                "edge-ai/MODEL_CARD.md"
                "edge-ai/benchmark_research.py"
                "edge-ai/models/research_benchmark_results.json"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        8)
            echo "[Option 8] Run Automated Test Suite (DSP, Analysis, Wi-Fi, RMI, MySQL, Edge AI, Firmware)"
            verify_targets "scripts/test.sh"
            if [[ "${verify_only}" == "false" ]]; then
                bash "${ROOT_DIR}/scripts/test.sh"
            fi
            ;;
        9)
            echo "[Option 9] Inspect Docker Compose Status & Networking Deployment"
            verify_targets "docker-compose.yml" "docker/Dockerfile.backend" "docker/Dockerfile.dashboard" "docs/DOCKER_DEPLOYMENT.md"
            show_docker_summary
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "docker-compose.yml" "docs/DOCKER_DEPLOYMENT.md"
            fi
            ;;
        10)
            echo "[Option 10] Open Architecture, Circuit, RMI, ER & Docker Diagrams"
            local files=(
                "docs/submission_assets/07_circuit_esp32_inmp441.png"
                "docs/submission_assets/08_system_architecture.png"
                "docs/submission_assets/09_java_rmi_interaction.png"
                "docs/submission_assets/10_database_er_diagram.png"
                "docs/submission_assets/11_docker_plug_and_play_architecture.png"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        11)
            echo "[Option 11] Open Documentation, Project Report & Viva Guide"
            local files=(
                "README.md"
                "docs/PROJECT_REPORT.md"
                "docs/RESEARCH_BENCHMARK_REPORT.md"
                "docs/VIVA_GUIDE.md"
                "docs/REQUIREMENTS_CHECKLIST.md"
                "docs/DOCKER_DEPLOYMENT.md"
            )
            verify_targets "${files[@]}"
            if [[ "${verify_only}" == "false" ]]; then
                open_targets "${files[@]}"
            fi
            ;;
        12)
            echo "[Option 12] Open Genuine Project Screenshots"
            local files=(
                "docs/screenshots/dashboard_acoustic_replay.png"
                "docs/screenshots/dashboard_analysis_interpretation.png"
                "docs/screenshots/dashboard_anomalies_tab.png"
                "docs/screenshots/dashboard_baselines_tab.png"
                "docs/screenshots/dashboard_reports_tab.png"
                "docs/screenshots/dashboard_mysql_history_tab.png"
                "docs/screenshots/dashboard_seismic_analysis.png"
                "docs/screenshots/dashboard_mimii_replay.png"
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
        for i in {1..12}; do
            run_option "${i}" "true"
        done
        echo "[FeatureIQ] All 12 launcher options verified successfully."
        ;;
    --option=*)
        run_option "${1#--option=}" "false"
        ;;
    --cli)
        while true; do
            echo ""
            echo "======================================================="
            echo "       FeatureIQ — Faculty Demonstration Launcher      "
            echo "======================================================="
            echo "  1. Launch FeatureIQ Swing Dashboard"
            echo "  2. Inspect DSP, Edge AI, Interpreter & Reports Code"
            echo "  3. Inspect Data Structures & Wi-Fi/USB Bridges"
            echo "  4. Inspect Java RMI Server & Dashboard Client"
            echo "  5. Inspect MySQL Tables, Baselines & Analysis Reports"
            echo "  6. Inspect Java JDBC & Schema Migrations"
            echo "  7. Inspect ESP32 Firmware & Edge AI Header"
            echo "  8. Run Automated Tests (scripts/test.sh)"
            echo "  9. Check Docker Containers & Compose Deployment"
            echo " 10. Open Architecture, Circuit, RMI, ER & Docker Diagrams"
            echo " 11. Open Project Documentation & Viva Guide"
            echo " 12. Open Genuine Dashboard Screenshots"
            echo "  0. Exit"
            echo "======================================================="
            read -rp "Select option [0-12]: " choice
            [[ "${choice}" == "0" ]] && break
            run_option "${choice}" "false" || true
        done
        ;;
    *)
        DASH_CP="$(resolve_dash_cp)"
        exec java -cp "${DASH_CP}" com.featureiq.dashboard.DemoLauncherFrame
        ;;
esac
