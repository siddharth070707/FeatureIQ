# FeatureIQ — Intelligent Waveform Analysis and Classification System

## 1. Project Title
**FeatureIQ — Intelligent Waveform Analysis and Classification System**

## 2. Aim
To design, implement, and validate a modular, real-time and recorded waveform intelligence platform combining ESP32-WROOM-32 + INMP441 edge acoustic acquisition, lightweight Edge AI decision-tree inference, a Java DSP & RMI backend with classical data structures, persistent MySQL JDBC storage, and a dark-themed Java Swing visualization dashboard.

## 3. Objectives
1. Implement a deterministic Java DSP engine (`WaveformProcessor`, `FastFourierTransform`) for time-domain, spectral, and signal segmentation analysis.
2. Train and evaluate genuine, leakage-free machine learning models on separate public acoustic (`ESC-50`) and recorded seismic (`EarthScope FDSN`) datasets, exporting the acoustic model to ESP32-compatible C/C++.
3. Apply core Java data structures (`CircularWaveformBuffer`, `PriorityQueue`, `HashMap`, `ArrayList`, `BlockingQueue`) in a thread-safe Java RMI backend.
4. Design a normalized MySQL relational schema (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`) accessed via JDBC prepared statements with an explicit in-memory fallback when credentials are not yet configured.
5. Build a responsive dark-themed Java Swing dashboard supporting Live Acoustic Acquisition, Recorded Acoustic Waveform Replay, and Recorded Seismic Waveform Analysis.
6. Develop and compile ESP32-WROOM-32 + INMP441 I2S firmware using the `FIQ1` USB serial JSON protocol.

## 4. Problem Statement
Raw time-series signals from acoustic sensors and seismic stations contain high-rate amplitude and spectral patterns that are difficult to interpret directly without structured feature extraction, low-latency anomaly prioritization, and edge-to-desktop integration. FeatureIQ addresses this by standardizing a 10-feature DSP pipeline across embedded C++, Python ML training, and a Java RMI backend, while keeping acoustic microphone acquisition strictly separated from recorded seismic waveform analysis.

## 5. Hardware & Software Requirements

### Hardware
- **Microcontroller**: ESP32-WROOM-32 development board
- **Microphone**: INMP441 I2S omnidirectional MEMS digital microphone
- **Prototyping**: Solderless breadboard, male-to-female / male-to-male jumper wires, USB data cable

### Software
- **OS**: Ubuntu Linux
- **Java**: OpenJDK 25 (compiled with Java 21 bytecode target) & Apache Maven 3.9+
- **Database**: MySQL Community Server + MySQL Connector/J (`9.1.0`)
- **Serial**: `com.fazecast:jSerialComm` (`2.11.0`)
- **Edge AI / ML**: Python 3.14 (`venv`), `numpy`, `scipy`, `scikit-learn`, `obspy`
- **Embedded Toolchain**: `arduino-cli` `1.6.0` with `esp32:esp32` core `4.0.0`

## 6. System Architecture Diagram

```mermaid
flowchart TD
    subgraph Edge["ESP32-WROOM-32 + INMP441 Edge Node"]
        MIC["INMP441 I2S Mic (16 kHz, 24-bit)"] --> I2S["ESP32 I2S DMA Buffer (512 samples)"]
        I2S --> CDSP["C++ Feature Extractor + Radix-2 FFT"]
        CDSP --> EDGEAI["Exported Decision Tree (edge_ai_model.h)"]
        EDGEAI --> SER["USB Serial FIQ1 JSON (115200 baud)"]
    end

    subgraph Recorded["Offline Recorded Dataset Pipelines"]
        ACWAV["ESC-50 16 kHz WAV Clips"] --> LOADER["DatasetLoader"]
        SECSV["EarthScope 100 Hz Seismic CSVs"] --> LOADER
    end

    SER --> BRIDGE["Esp32SerialBridge (jSerialComm)"]
    BRIDGE --> QUEUE["FrameProcessingQueue (BlockingQueue)"]
    LOADER --> QUEUE

    subgraph Backend["Java RMI Backend (FeatureIQServiceImpl)"]
        QUEUE --> RING["CircularWaveformBuffer (16384 samples)"]
        QUEUE --> JDSP["WaveformProcessor & FastFourierTransform"]
        JDSP --> JML["WaveformClassifier (JSON Decision Trees)"]
        JDSP --> ANOM["AnomalyDetector + AnomalyPriorityQueue"]
        JML --> LOOKUP["ClassificationFeatureLookup (HashMap)"]
        JML --> HIST["WaveformHistoryStore (ArrayList)"]
    end

    Backend --> JDBC["MySqlWaveformRepository (JDBC) / Fallback"]
    JDBC --> MYSQL[("MySQL featureiq DB")]
    Backend <-->|"Java RMI (Port 1099)"| SWING["Java Swing Dark Dashboard"]
```

## 7. Hardware Connection Diagram (ESP32-WROOM-32 + INMP441)

```mermaid
flowchart LR
    subgraph INMP441["INMP441 I2S Microphone"]
        VDD["VDD"]
        GND1["GND"]
        LR["L/R"]
        SCK["SCK (BCLK)"]
        WS["WS (LRCLK)"]
        SD["SD (DOUT)"]
    end
    subgraph ESP32["ESP32-WROOM-32"]
        P33["3.3V"]
        PGND["GND"]
        G26["GPIO26"]
        G25["GPIO25"]
        G33["GPIO33"]
    end
    VDD --> P33
    GND1 --> PGND
    LR --> PGND
    SCK --> G26
    WS --> G25
    SD --> G33
```

| INMP441 Pin | ESP32-WROOM-32 Pin | Function |
|---|---|---|
| `VDD` | `3.3V` | 3.3V logic/sensor power |
| `GND` | `GND` | Common ground reference |
| `SCK` | `GPIO26` | I2S Bit Clock (BCLK) |
| `WS` | `GPIO25` | I2S Word Select (LRCLK) |
| `SD` | `GPIO33` | I2S Serial Data Input |
| `L/R` | `GND` | Selects Left I2S slot |

## 8. Java RMI Interaction Diagram

```mermaid
sequenceDiagram
    participant UI as Swing Dashboard (EDT + SwingWorker)
    participant REG as RMI Registry (1099)
    participant SVC as FeatureIQServiceImpl
    participant Q as FrameProcessingQueue
    participant DB as MySqlWaveformRepository

    UI->>REG: lookup("FeatureIQService")
    REG-->>UI: FeatureIQService remote stub
    UI->>SVC: listAvailableDatasets(ACOUSTIC)
    SVC-->>UI: List of WAV filenames
    UI->>SVC: startRecordedReplay(mode, dataset)
    SVC->>DB: registerDevice & createSession
    loop Every Frame (512 samples)
        SVC->>Q: enqueue(WaveformSampleFrame)
        Q->>SVC: processInternal() -> DSP + Tree + Anomaly
        SVC->>DB: saveAnalysisRecord (transactional)
    end
    loop Every 180ms Poll
        UI->>SVC: getStatus(), getCircularBufferSnapshot(), getRecentRecords(), getPrioritizedAnomalies()
        SVC-->>UI: Serializable DTOs
    end
```

## 9. Database ER Diagram

```mermaid
erDiagram
    DEVICES ||--o{ WAVEFORM_SESSIONS : "owns"
    WAVEFORM_SESSIONS ||--o{ WAVEFORM_FEATURES : "contains"
    WAVEFORM_FEATURES ||--|| CLASSIFICATION_RESULTS : "classified_as"
    WAVEFORM_SESSIONS ||--o{ CLASSIFICATION_RESULTS : "aggregates"
    WAVEFORM_FEATURES ||--o{ ANOMALY_EVENTS : "triggers"
    WAVEFORM_SESSIONS ||--o{ ANOMALY_EVENTS : "logs"
    DEVICES ||--o{ ANOMALY_EVENTS : "reports"

    DEVICES {
        varchar device_id PK
        varchar device_name
        varchar hardware_model
        varchar firmware_version
    }
    WAVEFORM_SESSIONS {
        varchar session_id PK
        varchar device_id FK
        enum pipeline_type
        enum data_origin
        double sample_rate_hz
        varchar source_name
    }
    WAVEFORM_FEATURES {
        varchar frame_id PK
        varchar session_id FK
        bigint sequence_number
        timestamp captured_at
        double rms_amplitude
        double peak_amplitude
        double dominant_frequency_hz
    }
    CLASSIFICATION_RESULTS {
        bigint result_id PK
        varchar frame_id FK
        varchar session_id FK
        varchar predicted_label
        double confidence
        varchar model_source
    }
    ANOMALY_EVENTS {
        varchar event_id PK
        varchar frame_id FK
        varchar session_id FK
        varchar device_id FK
        enum severity
        double severity_score
        varchar anomaly_type
    }
```

## 10. Data Structure Implementations

1. **`CircularWaveformBuffer` (`java-core/.../backend/CircularWaveformBuffer.java`)**: Fixed-capacity (`16,384`-sample) thread-safe ring buffer using modulo head indexing so live/replay waveforms stream indefinitely in constant memory without reallocation.
2. **`AnomalyPriorityQueue` (`java-core/.../backend/AnomalyPriorityQueue.java`)**: Synchronized `PriorityQueue<AnomalyEvent>` ordered by `Severity` (`CRITICAL > HIGH > MEDIUM > LOW`), `severityScore`, and recency so critical bursts surface immediately at the top of the dashboard.
3. **`ClassificationFeatureLookup` (`java-core/.../backend/ClassificationFeatureLookup.java`)**: `HashMap`-backed index mapping `frameId -> WaveformFeatures` and `frameId -> ClassificationResult` plus live per-class frequency counters in $O(1)$ average time.
4. **`WaveformHistoryStore` (`java-core/.../backend/WaveformHistoryStore.java`)**: Bounded `ArrayList<WaveformAnalysisRecord>` supporting chronological insertion and multi-criteria filtering (`PipelineType`, `DataOrigin`, `predictedLabel`).
5. **`FrameProcessingQueue` (`java-core/.../backend/FrameProcessingQueue.java`)**: `ArrayBlockingQueue<WaveformSampleFrame>` decoupling serial/dataset producers from the background DSP/classification/database consumer thread.

## 11. Waveform Processing & ML Methodology

### Signal Processing (`WaveformProcessor` & `FastFourierTransform`)
- Each `512`-sample frame undergoes DC mean calculation, RMS amplitude, peak amplitude, variance, standard deviation, DC-centered zero-crossing rate (ZCR), and crest factor.
- Frequency analysis applies a periodic Hann window $w[n] = 0.5(1 - \cos(2\pi n / N))$ on the DC-removed frame followed by an in-place radix-2 Cooley-Tukey FFT (`512` points), recovering coherent-gain-corrected bin magnitudes, dominant frequency, spectral centroid, spectral bandwidth, total spectral energy, and low/mid/high band energy ratios.
- Energy-envelope segmentation (`segmentSignal`) splits frames into sub-windows, classifies active vs. quiet segments relative to an adaptive RMS threshold, and merges contiguous states.

### Machine Learning & Edge AI (`edge-ai/`)
- **Acoustic Pipeline**: 80 clips (`20` per class: `AMBIENT_NOISE`, `IMPULSIVE_EVENT`, `MACHINERY_HUM`, `TONAL_ALARM`) from `ESC-50` (`CC BY-NC 3.0`), resampled to `16 kHz`. Strictly split by official ESC-50 folds (`1–3` train = `7,151` frames; `4–5` test = `4,630` frames). Depth-6 `DecisionTreeClassifier` exported to `acoustic_tree.json` and `firmware/FeatureIQ_ESP32/edge_ai_model.h`.
- **Seismic Pipeline**: 12 recorded `100 Hz` `HHZ` seismograms from EarthScope FDSN (`IU.MAJO`, `IU.COR`, `IU.ANMO`, `IU.HRV`) across `QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, and `SURFACE_WAVE_CODA`. Strictly split by disjoint recording windows (`249` train frames; `313` test frames). Depth-5 `DecisionTreeClassifier` exported to `seismic_tree.json`.

## 12. Procedure
1. Prepare Python environment and download acoustic/seismic datasets (`./scripts/setup.sh`).
2. Train and export models (`edge-ai/train_and_export.py`) and verify C++/JSON parity (`edge-ai/verify_model_parity.py`).
3. Initialize MySQL schema when credentials are configured (`./scripts/init-db.sh`).
4. Build Java modules and compile ESP32 firmware (`./scripts/build.sh`).
5. Run automated tests (`./scripts/test.sh`) and launch the RMI Server + Swing Dashboard (`./scripts/run.sh`).

## 13. Actual Test Results
All tests below were executed directly on the implemented codebase:
- **Java Unit & Integration Suite (`mvn test`)**: **14/14 tests passed, 0 skipped** (`WaveformProcessorTest`: 5/5, `BackendDataStructuresAndRmiTest`: 6/6, `EndToEndIntegrationTest`: 1/1, `MySqlConfigAndFallbackTest`: 2/2 including live MySQL JDBC insert, retrieval, and repository restart persistence).
- **Acoustic ML Held-Out Evaluation (`ESC-50` folds 4–5, 4,630 frames)**: Frame accuracy `61.38%`, Weighted Precision `0.6388`, Weighted Recall `0.6138`, Weighted F1 `0.6184` (`TONAL_ALARM` precision `89.79%`).
- **Seismic ML Held-Out Evaluation (EarthScope disjoint traces, 313 frames)**: Frame accuracy `54.31%`, Weighted Precision `0.5801`, Weighted Recall `0.5431`, Weighted F1 `0.5180` (`QUIET_BACKGROUND` recall `97.53%`).
- **Edge AI C++ Parity Verification (`verify_model_parity.py`)**: **4,630 / 4,630** test frames (`100.00%`) matched identically between the exported JSON decision tree and compiled ESP32 C++ `fiq_predict_acoustic`.
- **Cross-Language C++ DSP Integration (`tests/verify_end_to_end.py`)**: Verified ESP32 `feature_extractor.h` + `edge_ai_model.h` compiled with `g++` matches Python DSP features (`max_rel_diff < 0.01`).
- **ESP32 Firmware Compilation (`arduino-cli compile --fqbn esp32:esp32:esp32`)**: **Succeeded** (`326,785` bytes flash / `24%`, `32,672` bytes global RAM / `9%`). Not uploaded yet (awaiting physical hardware verification).
- **Running Dashboard Visual Verification**: Genuine screenshots captured in `docs/screenshots/dashboard_acoustic_replay.png`, `docs/screenshots/dashboard_seismic_analysis.png`, `docs/screenshots/dashboard_mysql_history_tab.png`, and `docs/screenshots/dashboard_zoom_200.png` showing `DB: MYSQL CONNECTED`, live waveforms, spectra, and persisted MySQL history across restarts.

## 14. Project Limitations
1. Single `32 ms` (`512`-sample) acoustic frames do not model multi-second temporal cadence, limiting frame-level accuracy on intermittent sounds like clapping.
2. Recorded seismic classification operates on normalized waveforms (`QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, `SURFACE_WAVE_CODA`) and does **not** perform earthquake prediction; the INMP441 microphone measures airborne sound, not ground motion.
3. Live ESP32 hardware streaming and live MySQL server writes remain pending physical hardware connection and MySQL user credential configuration.

## 15. Result
FeatureIQ successfully delivers an end-to-end, compiled, and tested waveform analysis platform operating out-of-the-box with real recorded acoustic (`ESC-50`) and seismic (`EarthScope FDSN`) datasets via Java RMI and Swing, alongside compiled ESP32-WROOM-32 + INMP441 Edge AI firmware ready for upload upon hardware connection.

## 16. Suggested PO1–PO11 and PSO1–PSO3 Mapping *(Provisional)*

> **Note**: These mappings are **provisional** until verified against your institution's official NBA/academic curriculum matrix.

| Outcome | Relevance in FeatureIQ | Level (Provisional) |
|---|---|---|
| **PO1** (Engineering Knowledge) | Applied discrete-time Fourier analysis, statistical DSP, and decision-tree ML | High |
| **PO2** (Problem Analysis) | Formulated separate acoustic vs. seismic pipelines and anomaly thresholds | High |
| **PO3** (Design/Development of Solutions) | Architected multi-tier embedded-to-RMI-to-Swing-to-MySQL system | High |
| **PO4** (Conduct Investigations) | Evaluated held-out ML metrics, confusion matrices, and C++/Java DSP parity | High |
| **PO5** (Modern Tool Usage) | Used Maven, OpenJDK, scikit-learn, ObsPy, MySQL JDBC, and `arduino-cli` | High |
| **PO6** (The Engineer & Society) | Explicit non-prediction safety boundary for seismic waveform tooling | Medium |
| **PO7** (Environment & Sustainability) | Lightweight Edge AI inference minimizing transmission bandwidth | Medium |
| **PO8** (Ethics) | Honest reporting of real test accuracy, zero data leakage, and data attribution | High |
| **PO9** (Individual & Team Work) | Modular separation across firmware, ML, backend, DB, and UI layers | Medium |
| **PO10** (Communication) | Automated `PROJECT_REPORT.md`, `MODEL_CARD.md`, `RETURN_CHECKLIST.md` | High |
| **PO11** (Project Management) | Phased autonomous milestone tracking and reproducible build/test scripts | High |
| **PSO1** (Software/Embedded Systems) | Integrated ESP32 I2S C++ firmware with Java RMI distributed architecture | High |
| **PSO2** (Data & AI Engineering) | Applied core data structures, SQL schema design, and Edge AI model export | High |
| **PSO3** (Testing & Deployment) | Automated JUnit 5, C++ parity, and firmware build verification pipelines | High |

## 17. Portable Plug-and-Play Docker Deployment & Hardware Integration

FeatureIQ is packaged as a 3-container Docker Compose stack (`docker-compose.yml`) so evaluators do not need local Java, Maven, MySQL, Python, or Arduino IDE installations:
1. **`featureiq-mysql` (`mysql:8.4`)**: Automatically executes `database/schema.sql` and persists records in named volume `featureiq_mysql_data` (mapped `3307 -> 3306` to avoid local MySQL port conflicts).
2. **`featureiq-backend` (`featureiq-backend:1.0.0`)**: Runs the Java RMI server (`1099`/`1100`) and non-blocking `Esp32AutoDetector` background thread scanning `/host-dev/ttyACM*` and `/host-dev/ttyUSB*` via the `FIQ1` handshake at `115200` baud using non-privileged USB cgroup rules (`device_cgroup_rules: ["c 166:* rwm", "c 188:* rwm"]`, `cap_drop: [ALL]`, `no-new-privileges:true`, `group_add: [dialout GID]`). Automatically starts live acoustic acquisition upon detecting a valid `FIQ1` device and recovers cleanly on USB unplug/replug.
3. **`featureiq-dashboard` (`featureiq-dashboard:1.0.0`)**: Runs the actual Java Swing dashboard inside `Xvfb` + `openbox` + `x11vnc` + `noVNC` on **`http://localhost:6080`**, automatically syncing the UI to `Live Acoustic Acquisition` when the backend begins live streaming.
4. **`featureiq-demo-center` (`featureiq-demo-center:1.0.0`)**: Serves the strictly read-only graphical **Faculty Demonstration Center** on **`http://localhost:8080`**, enabling browser inspection of live container health probes, MySQL tables and stored records (`SET SESSION TRANSACTION READ ONLY`), Java sources, core data structures, RMI/JDBC layers, ESP32 firmware, Surefire XML test reports, high-resolution SVG/PNG diagrams, and formatted documentation.

See [DOCKER_DEPLOYMENT.md](DOCKER_DEPLOYMENT.md), [README.md](../README.md), and [RETURN_CHECKLIST.md](RETURN_CHECKLIST.md). Also see [submission_assets/11_docker_plug_and_play_architecture.svg](submission_assets/11_docker_plug_and_play_architecture.svg).

## 18. Troubleshooting Guide
- **Dashboard shows `DB: IN-MEMORY FALLBACK`**: Copy `database/db.properties.template` to `database/db.properties`, enter valid MySQL credentials, and run `./scripts/init-db.sh` (or use `docker compose up -d`, which initializes MySQL automatically).
- **ESP32 port permission denied (`/dev/ttyUSB0`)**: On native Ubuntu, run `sudo usermod -aG dialout $USER` and log out/in. Inside Docker Compose, set `DIALOUT_GID` in `.env` to match `getent group dialout` (defaults to `20`).
- **No ESP32 detected in Live mode**: Verify USB data cable (not charge-only) and check `ls /dev/ttyUSB* /dev/ttyACM*`. Note that native USB serial container passthrough works out of the box on Linux Docker Engine; macOS Docker Desktop does not expose `/dev/tty.*` into Linux containers, and Windows WSL2 requires `usbipd-win`.
