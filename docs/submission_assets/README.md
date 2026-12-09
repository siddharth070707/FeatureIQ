# FeatureIQ — Academic Submission Visual & Report Assets Index

All files in this directory are genuine captures from the upgraded FeatureIQ Swing application, vector (`SVG`) and rendered (`PNG`) diagrams derived directly from the codebase, or actual exported sample reports.

## 1. Genuine Application Screenshots (`docs/screenshots/` & `docs/submission_assets/`)

| File | Description |
|---|---|
| `../screenshots/dashboard_mimii_replay.png` | Live replay of **`MIMII_fan_abnormal__id_00`** (Zenodo `3384388`) showing 18-feature table, **Saabas XAI drivers**, Spectral Flatness/Rolloff, Latency, and Opt-In `Buzzer: OFF` control. |
| `../screenshots/dashboard_analysis_interpretation.png` / `01_dashboard_acoustic_waveform.png` | Upgraded Java Swing Dashboard (**Analysis & Interpretation** tab) running `ESC-50` 16 kHz replay (`10s / 30s / 60s` window metrics, stability score, spectral bands, and dynamic Detected / Why It Matters / Recommendation panels). |
| `../screenshots/dashboard_anomalies_tab.png` | **Anomalies (Episodes & Priority)** tab displaying merged `AggregatedAnomalyEvent` episodes above priority-ordered frame events during MIMII replay. |
| `../screenshots/dashboard_baselines_tab.png` | **Baselines & Deviations** tab showing recorded normal reference profile (`Normal_Reference`), percentage deviations, shift badge, `GUARD: SAFE` diagnostics, and saved baseline history table. |
| `../screenshots/dashboard_reports_tab.png` | **Analysis Reports** tab displaying an generated `ON_DEMAND` report preview with `Export .TXT` / `Export .CSV` controls. |
| `../screenshots/dashboard_mysql_history_tab.png` / `05_dashboard_database_session_history.png` | **Database / Session History** tab showing `DB: MYSQL CONNECTED` and persisted session records. |
| `../screenshots/dashboard_seismic_analysis.png` / `02_dashboard_seismic_waveform.png` | **Recorded Seismic Waveform Analysis** (`EarthScope FDSN` `100 Hz` trace, cleanly separated via `DataOrigin`). |
| `../screenshots/dashboard_zoom_200.png` | Full responsive Swing dashboard at `200%` HiDPI zoom. |
| `../screenshots/demo_launcher.png` / `06_demo_launcher_ui.png` | **Faculty Demonstration Launcher** displaying all 12 inspection actions (`125%` zoom). |
| `03_mysql_table_structure.png` & `04_mysql_stored_records.png` | MySQL CLI schema & record captures. |
| `docker_novnc_live_esp32.png` & `docker_novnc_replay.png` | Prior physical USB `ttyACM0` and recorded replay noVNC browser captures (live Wi-Fi ESP32 hardware test currently marked pending). |

## 2. Vector & High-Resolution Architecture Diagrams (`SVG` + `PNG`)

| Asset Pair | Description |
|---|---|
| `07_circuit_esp32_inmp441.svg` / `.png` | Hardware wiring for ESP32-WROOM-32 + INMP441 I2S MEMS Microphone (`VDD->3.3V`, `GND->GND`, `L/R->GND`, `SCK->GPIO26`, `WS->GPIO25`, `SD->GPIO33`) + optional **GPIO 27 NPN `2N2222` anomaly buzzer** with `1N4148` flyback protection. |
| `08_system_architecture.svg` / `.png` | Upgraded system architecture covering Wi-Fi UDP/TCP + USB fallback, ESC-50 / **MIMII `0 dB`** / EarthScope pipelines, 18-feat DSP, **Saabas XAI**, **safeguarded MAD/3-of-5 anomaly guard**, window analyzer, reports, Java RMI, Swing UI, and **9-table MySQL storage**. |
| `09_java_rmi_interaction.svg` / `.png` | Java RMI sequence diagram covering non-blocking `SwingWorker` polls, `WifiBridge`, `WaveformWindowAnalyzer`, `BaselineManager`, `ReportGenerator`, `frame_research_metrics`, and JDBC persistence. |
| `10_database_er_diagram.svg` / `.png` | Entity-Relationship diagram for all **9 MySQL tables** (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`, `anomaly_episodes`, `baseline_profiles`, `analysis_reports`, `frame_research_metrics`). |
| `11_docker_plug_and_play_architecture.svg` / `.png` | 3-container Docker Compose deployment (`featureiq-mysql`, `featureiq-backend` with MIMII/ESC-50/EarthScope datasets, `featureiq-dashboard` noVNC) with Wi-Fi Discovery / Manual IP fallback and USB `/host-dev` support. |
| `12_cloud_deployment_architecture.svg` / `.png` | Public cloud architecture covering GitHub Pages HTTPS UI (`web/`), Render Free Docker Java Backend (`FeatureIQCloudServer`), TiDB Cloud Starter MySQL TLS, and zero-port-forward ESP32 bridge. |

## 3. Sample Generated Reports (Actual Replay Output)
- [`sample_analysis_report.txt`](sample_analysis_report.txt)
- [`sample_analysis_report.csv`](sample_analysis_report.csv)
