# FeatureIQ — Intelligent Edge AI Acoustic & Waveform Analysis System

FeatureIQ is an end-to-end waveform signal processing, Edge AI classification, intelligent window interpretation, anomaly episode aggregation, baseline drift monitoring, automated reporting, and MySQL persistence platform built around a Java RMI backend, dark-themed Java Swing GUI, and ESP32-WROOM-32 + INMP441 hardware.

---

## Repository Structure

```text
FeatureIQ/
├── docker/         # Multi-stage Dockerfiles (backend + Swing/noVNC dashboard)
├── firmware/       # ESP32-WROOM-32 + INMP441 firmware (Wi-Fi UDP/TCP primary, USB fallback, Edge AI C++)
├── java-core/      # DSP engine, 10/30/60s analyzer, interpreter, baselines, reports, Wi-Fi/USB bridges, RMI, JDBC
├── edge-ai/        # Python ML pipelines (ESC-50, MIMII 0dB, EarthScope), XAI & benchmark suite
├── database/       # MySQL 9-table schema (schema.sql) and db.properties.template
├── datasets/       # Bundled 16 kHz ESC-50/MIMII acoustic WAVs and 100 Hz seismic CSV traces
├── dashboard/      # Dark-themed HiDPI Java Swing GUI + Faculty Demo Launcher UI
├── tests/          # Cross-language C++/Python DSP integration test
├── scripts/        # setup.sh, build.sh, test.sh, init-db.sh, run.sh, demo-launcher.sh
└── docs/           # Architecture/RMI/ER/Docker diagrams, screenshots, reports & viva guide
```

---

## Key Capabilities

1. **Wireless ESP32 Provisioning & Telemetry (Primary Wi-Fi + Safe USB Fallback)**:
   - Firmware (`firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino`, v2.0.0) loads Wi-Fi credentials safely from ESP32 NVS `Preferences` (`SET_WIFI` / `CLEAR_WIFI`) or optional gitignored `wifi_secrets.h` (`wifi_secrets.h.template`), defers TCP/UDP initialization cleanly until `WL_CONNECTED`, broadcasts `FIQ1` discovery beacons over UDP port `47890`, and streams `FIQ1` JSON frames over TCP port `47891`.
   - Swing Dashboard provides a dedicated **Wi-Fi Setup...** dialog (`WifiSetupDialog`) backed by an **AES-256-GCM authenticated, loopback/internal-network restricted `LocalManagementServer`** (`18443`, zero passwords over unauthenticated RMI, full credential redaction in `Esp32SerialBridge` / `Esp32WifiBridge`), polling `Fiq1ProtocolParser.StatusInfo` without interrupting active USB streaming and verifying the wireless FIQ1 endpoint before switching transport (with automatic USB rollback on failure).
2. **18-Feature DSP, Saabas Explainable AI & Dynamic Interpretation**:
   - `WaveformProcessor` & `FastFourierTransform`: 512-point periodic Hann FFT, RMS, Peak, Mean, Variance, StdDev, ZCR, Crest Factor, Dominant Frequency, Spectral Centroid/Bandwidth, Low/Mid/High energy ratios, plus **6 logarithmic-octave sub-band ratios (`<250, 250–500, 500–1k, 1k–2k, 2k–4k, >=4k Hz`), Spectral Flatness, and 85% Spectral Rolloff Hz**.
   - `DecisionTreeModel` & `WaveformClassifier`: Deterministic `JAVA_ACOUSTIC_ENHANCED_TREE` (`70.71%` ESC-50 frame accuracy / `75.00%` clip majority accuracy, `100%` C++/Python parity) with **exact Saabas path-based per-frame feature contributions** (verified max error `2.22e-16`).
   - `WaveformWindowAnalyzer` & `IntelligentInterpreter`: Rolling `10s / 30s / 60s` summaries, Signal Stability Score (`0–100`), and dynamic scientific explanations separating `LIVE_HARDWARE` vs `RECORDED_DATASET`.
3. **Safeguarded Adaptive Baselines, M-of-N Anomaly Episodes & Reports**:
   - `AnomalyDetector` & `AnomalyEpisodeAggregator`: Robust `Median + 1.4826*MAD` + 6-band log-spectral distance with **`3-of-5` temporal persistence** (`-40.00%` overall MIMII `0 dB` false alarm reduction, `+0.1198` ROC-AUC gain), **poisoning-resistant baseline gating** (`0.0%` drift on abnormal bursts vs `+49.7%` unguarded EWMA), and contiguous episode merging.
   - `BaselineManager` & `ReportGenerator`: Reference profile comparison, automatic 30s / on-demand TXT and RFC-4180 CSV reports including XAI drivers and spectral shape metrics.
   - Optional **ESP32 GPIO 27 Buzzer (`SET_BUZZER`)**: Disabled by default, protected by a `120 ms` pulse + `500 ms` acoustic tail self-feedback mute (`"feedbackSuppressed": true`) + `8s` cooldown and NPN transistor wiring guidance (`docs/submission_assets/07_circuit_esp32_inmp441.png`).
4. **Non-Destructive MySQL Migrations**:
   - `MySqlWaveformRepository` preserves all core tables (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`) and idempotently initializes `anomaly_episodes`, `baseline_profiles`, `analysis_reports`, and `frame_research_metrics` via `CREATE TABLE IF NOT EXISTS` without requiring DB `REFERENCES` privileges.

See [docs/RESEARCH_BENCHMARK_REPORT.md](docs/RESEARCH_BENCHMARK_REPORT.md) for verified literature citations, MIMII `0 dB` evaluation tables, ablation studies, and ESP32 continual learning feasibility analysis.

---

## Public Web Dashboard & Free Cloud Deployment

- **Public GitHub Pages Dashboard**: **[https://siddharth070707.github.io/FeatureIQ/](https://siddharth070707.github.io/FeatureIQ/)**
- **Cloud Architecture (`$0/month` No-Credit-Card Tiers)**:
  - **Frontend (`web/`)**: Dark teal responsive monitoring UI supporting `Live ESP32 Monitoring`, `Recorded Acoustic Analysis`, and `Recorded Seismic Analysis`, built-in fallback preview for cold starts, and `.txt`/`.csv` report downloads via GitHub Actions (`.github/workflows/deploy-pages.yml`).
  - **Java Cloud Backend (`FeatureIQCloudServer` + `docker/Dockerfile.cloud` + `render.yaml`)**: Reuses existing 18-feature DSP, Saabas XAI, safeguarded adaptive baselines, and report generation with Bearer-authenticated telemetry (`POST /api/telemetry/ingest`) and admin routes (`POST /api/admin/baseline`).
  - **Persistent Cloud DB (`AutoReconnectingRepository` + `DbConfig`)**: Connects via TLS JDBC (`sslMode=VERIFY_CA`) to TiDB Cloud Starter (MySQL-compatible, 5 GiB free) or any MySQL 8 instance with startup retries and automatic recovery from temporary fallback.
  - **Live ESP32 Bridge (`./scripts/cloud-bridge.sh`)**: Forwards live USB/Wi-Fi ESP32 telemetry outbound over HTTPS without router port forwarding. See [docs/CLOUD_DEPLOYMENT.md](docs/CLOUD_DEPLOYMENT.md).

---

## Plug-and-Play Docker Compose Quick Start

Run FeatureIQ with zero local Java, Maven, MySQL, Python, or Arduino IDE setup:

```bash
cp -n .env.docker.example .env
docker compose up -d --build
```

Open the live interactive Java Swing dashboard in your browser:
- **FeatureIQ Swing Dashboard (noVNC)**: **[http://localhost:6080](http://localhost:6080)**

See [docs/DOCKER_DEPLOYMENT.md](docs/DOCKER_DEPLOYMENT.md) for Wi-Fi manual IP vs. Linux host-network UDP broadcast override (`docker-compose.wifi-host.yml`), offline `.tar` image packaging, and platform/network caveats.

---

## Local Build, Test & Faculty Demonstration Commands

1. **Build & install Java modules + compile ESP32 firmware**:
   ```bash
   ./scripts/build.sh
   ```
2. **Run automated test suite** (Java JUnit 5, Edge AI C++ parity, cross-language DSP, ESP32 compile):
   ```bash
   ./scripts/test.sh
   ```
3. **Initialize MySQL database (optional native host DB)**:
   ```bash
   cp database/db.properties.template database/db.properties
   ./scripts/init-db.sh
   ```
4. **Launch RMI Server + Java Swing Dashboard natively**:
   ```bash
   ./scripts/run.sh
   ```
5. **Launch Faculty Demonstration Launcher** (GUI or CLI interactive inspector for code, data structures, RMI, JDBC, MySQL tables/reports, firmware, Docker, diagrams, tests):
   ```bash
   ./scripts/demo-launcher.sh          # Graphical Swing launcher (12 actions)
   ./scripts/demo-launcher.sh --cli    # Terminal interactive menu
   ```

---

## Hardware Wiring (ESP32-WROOM-32 + INMP441)

| INMP441 | ESP32-WROOM-32 |
|---|---|
| `VDD` | `3.3V` |
| `GND` | `GND` |
| `SCK` | `GPIO26` |
| `WS` | `GPIO25` |
| `SD` | `GPIO33` |
| `L/R` | `GND` |

Configure Wi-Fi securely via serial command (`{"cmd":"SET_WIFI","ssid":"...","password":"..."}`) or by copying `firmware/FeatureIQ_ESP32/wifi_secrets.h.template` to gitignored `wifi_secrets.h`. Compile-only check:
```bash
/opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli compile --fqbn esp32:esp32:esp32 firmware/FeatureIQ_ESP32
```

> **Scientific Scope**: Amplitudes use normalized waveform units (not calibrated dB SPL). Model parity (4630/4630 C++/JSON frames) measures implementation equivalence rather than diagnostic certainty. Physical Wi-Fi ESP32 live hardware testing remains pending until hardware is connected on LAN/USB.

See [docs/PROJECT_REPORT.md](docs/PROJECT_REPORT.md), [docs/VIVA_GUIDE.md](docs/VIVA_GUIDE.md), and [docs/RETURN_CHECKLIST.md](docs/RETURN_CHECKLIST.md).
