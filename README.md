# FeatureIQ — Intelligent Waveform Analysis and Classification System

FeatureIQ is an end-to-end waveform signal processing, Edge AI classification, Java RMI backend, MySQL persistence, and dark-themed Java Swing visualization platform built for ESP32-WROOM-32 + INMP441 acoustic acquisition and offline recorded acoustic/seismic waveform analysis.

## Repository Structure

```text
FeatureIQ/
├── docker/         # Multi-stage Dockerfiles (backend, Swing/noVNC, Demo Center) & X11 script
├── demo-center/    # Read-only browser Faculty Demonstration Center (Java HTTP + SQL/RMI)
├── firmware/       # ESP32-WROOM-32 + INMP441 I2S Arduino firmware & exported Edge AI header
├── java-core/      # DSP engine, data structures, RMI, FIQ1 Serial auto-detect, JDBC
├── edge-ai/        # Python ML pipelines (ESC-50 acoustic + EarthScope seismic) & parity tests
├── database/       # MySQL schema (schema.sql) and db.properties.template
├── datasets/       # Downloaded 16 kHz acoustic WAVs and 100 Hz seismic CSVs + replay clips
├── dashboard/      # Dark-themed Java Swing GUI client communicating via Java RMI
├── tests/          # Cross-language C++/Python DSP integration test
├── scripts/        # Executable setup, build, test, db-init, and run automation scripts
└── docs/           # Architecture diagrams, PROJECT_REPORT.md, DOCKER_DEPLOYMENT.md, VIVA_GUIDE.md
```

## Plug-and-Play Docker Compose Quick Start (Zero Host Dependencies)

Run FeatureIQ with zero local Java, Maven, MySQL, Python, or Arduino IDE setup:

```bash
cp -n .env.docker.example .env
docker compose up -d --build
```

Then open in your browser:

- **FeatureIQ Swing Dashboard (via noVNC)**: **[http://localhost:6080](http://localhost:6080)**
- **Faculty Demonstration Center (Read-Only Browser Portal)**: **[http://localhost:8080](http://localhost:8080)** (live container health probes, live waveform & FFT monitor, read-only MySQL tables/rows, Java source/data structures/RMI/JDBC/firmware code viewer, Surefire test reports, SVG/PNG diagrams, and formatted docs).
- **Live GitHub Pages Web UI**: **[https://siddharth070707.github.io/FeatureIQ/](https://siddharth070707.github.io/FeatureIQ/)** (deployed automatically via `.github/workflows/deploy-pages.yml`).
  - **With Local Docker Running (`docker compose up -d`)**: Plug in your ESP32 via USB (`featureiq-backend` auto-detects `ttyACM*`/`ttyUSB*`) and click **Allow** on your browser's one-time *Local Network Access* prompt (or click **Connect Local Docker Bridge (:8080)**) to stream live waveforms, FFT spectrum, Edge AI, and MySQL tables directly on `github.io`.
  - **Direct Browser USB (Without Docker)**: In Chrome/Edge on `github.io`, click **Connect ESP32 USB (Web Serial)** once to grant `115200` baud `FIQ1` serial access (subsequent plug-ins reconnect automatically; note that serial ports cannot be opened by Docker and Chrome Web Serial simultaneously).

- **MySQL 8.4** auto-initializes `database/schema.sql` into persistent volume `featureiq_mysql_data`.
- **ESP32 Auto-Detection** scans `/host-dev/ttyACM*` and `/host-dev/ttyUSB*` via the `FIQ1` handshake at `115200` baud (non-privileged container using `device_cgroup_rules`). Connect the pre-flashed ESP32 before or after startup to auto-switch the dashboard into **Live Acoustic Acquisition** with USB hot-plug recovery.
- See [docs/DOCKER_DEPLOYMENT.md](docs/DOCKER_DEPLOYMENT.md) for offline `.tar` image packaging (`docker save`/`load`) and Linux vs Windows/macOS USB passthrough limitations.

## Local Quick Start (Recorded Acoustic & Seismic Modes — No Hardware Required)

1. **Build Java modules & verify firmware compilation**:
   ```bash
   ./scripts/build.sh
   ```
2. **Run all automated tests** (Java JUnit 5, Edge AI C++ parity, firmware compile check):
   ```bash
   ./scripts/test.sh
   ```
3. **Launch the Java RMI Server and Swing Dashboard**:
   ```bash
   ./scripts/run.sh
   ```
   In the dashboard, select **Recorded Acoustic Waveform Replay** or **Recorded Seismic Waveform Analysis**, pick a dataset from **Source**, and click **Start**.

## Optional: MySQL Database Initialization

1. Copy the template and set valid credentials:
   ```bash
   cp database/db.properties.template database/db.properties
   ```
   *(Or export `FEATUREIQ_DB_URL`, `FEATUREIQ_DB_USER`, and `FEATUREIQ_DB_PASSWORD`.)*
2. Initialize the `featureiq` schema:
   ```bash
   ./scripts/init-db.sh
   ```
   If MySQL credentials are not yet configured, the Java backend automatically operates using `InMemoryWaveformRepository` and displays `DB: IN-MEMORY FALLBACK` in the dashboard.

## Hardware Wiring (ESP32-WROOM-32 + INMP441)

| INMP441 | ESP32-WROOM-32 |
|---|---|
| `VDD` | `3.3V` |
| `GND` | `GND` |
| `SCK` | `GPIO26` |
| `WS` | `GPIO25` |
| `SD` | `GPIO33` |
| `L/R` | `GND` |

Compile-only verification (do not upload without confirming your serial port):
```bash
/opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli compile --fqbn esp32:esp32:esp32 firmware/FeatureIQ_ESP32
```

See [docs/RETURN_CHECKLIST.md](docs/RETURN_CHECKLIST.md) for physical testing steps and [docs/PROJECT_REPORT.md](docs/PROJECT_REPORT.md) for complete architecture and evaluation metrics.
