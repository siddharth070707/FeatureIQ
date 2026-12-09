# FeatureIQ — Intelligent Waveform Analysis and Classification System

## 1. Project Title
**FeatureIQ — Intelligent Waveform Analysis and Classification System**

## 2. Aim
To design, implement, and validate a modular, real-time and recorded waveform intelligence platform combining ESP32-WROOM-32 + INMP441 edge acoustic acquisition, lightweight Edge AI decision-tree inference, a Java DSP & RMI backend with classical data structures, persistent MySQL JDBC storage, and a dark-themed Java Swing visualization dashboard.

## 3. Objectives
1. Implement a deterministic Java DSP engine (`WaveformProcessor`, `FastFourierTransform`) for time-domain, spectral, stability, and segmentation analysis over rolling `10s / 30s / 60s` windows.
2. Train and evaluate genuine, leakage-free machine learning models on separate public acoustic (`ESC-50`) and recorded seismic (`EarthScope FDSN`) datasets, exporting the acoustic model to ESP32-compatible C/C++.
3. Apply core Java data structures (`CircularWaveformBuffer`, `PriorityQueue`, `HashMap`, `ArrayList`, `BlockingQueue`) in a thread-safe Java RMI backend alongside `AnomalyEpisodeAggregator`, `IntelligentInterpreter`, `BaselineManager`, and `ReportGenerator`.
4. Maintain a normalized 8-table MySQL relational schema (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`, plus idempotently migrated `anomaly_episodes`, `baseline_profiles`, `analysis_reports`) accessed via JDBC prepared statements with an explicit in-memory fallback.
5. Build an organized dark-themed Java Swing dashboard supporting Live Acoustic Acquisition, Recorded Acoustic Waveform Replay, Recorded Seismic Waveform Analysis, Aggregated Anomalies, Window Interpretation, Baseline Comparisons, and TXT/CSV Report Export.
6. Develop and compile ESP32-WROOM-32 + INMP441 I2S firmware supporting primary wireless Wi-Fi discovery/streaming (`UDP 47890` / `TCP 47891`, NVS credentials) and single-transport USB serial fallback (`FIQ1` protocol @ `115200` baud).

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
        EDGEAI --> TRANS["Single-Transport FIQ1 Lock (Wi-Fi UDP 47890 + TCP 47891 | USB 115200)"]
    end

    subgraph Recorded["Offline Recorded Dataset Pipelines"]
        ACWAV["ESC-50 16 kHz WAV Clips"] --> LOADER["DatasetLoader"]
        SECSV["EarthScope 100 Hz Seismic CSVs"] --> LOADER
    end

    TRANS --> WIFI["Esp32WifiBridge & Esp32SerialBridge (Fiq1ProtocolParser)"]
    WIFI --> QUEUE["FrameProcessingQueue (BlockingQueue)"]
    LOADER --> QUEUE

    subgraph Backend["Java RMI Backend (FeatureIQServiceImpl)"]
        QUEUE --> RING["CircularWaveformBuffer (16384 samples)"]
        QUEUE --> JDSP["WaveformProcessor & FastFourierTransform"]
        JDSP --> JML["WaveformClassifier (JSON Decision Trees)"]
        JDSP --> ANOM["AnomalyDetector + EpisodeAggregator + PriorityQueue"]
        JDSP --> WIN["WaveformWindowAnalyzer (10s/30s/60s) + BaselineManager"]
        WIN --> RPT["IntelligentInterpreter & ReportGenerator (TXT/CSV)"]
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
    ANOMALY_EPISODES {
        varchar episode_id PK
        varchar session_id
        enum severity
        int frame_count
        double peak_score
    }
    BASELINE_PROFILES {
        varchar profile_id PK
        varchar profile_name
        double mean_rms
        double stability_score
    }
    ANALYSIS_REPORTS {
        varchar report_id PK
        varchar session_id
        int window_seconds
        varchar dominant_label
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
- Frequency analysis applies a periodic Hann window $w[n] = 0.5(1 - \cos(2\pi n / N))$ on the DC-removed frame followed by an in-place radix-2 Cooley-Tukey FFT (`512` points), recovering coherent-gain-corrected bin magnitudes, dominant frequency, spectral centroid, spectral bandwidth, low/mid/high band ratios, plus **6 logarithmic-octave sub-band energy ratios (`<250, 250–500, 500–1k, 1k–2k, 2k–4k, >=4k Hz`), Wiener spectral flatness, and 85% spectral rolloff frequency**.
- Energy-envelope segmentation (`segmentSignal`) splits frames into sub-windows, classifies active vs. quiet segments relative to an adaptive RMS threshold, and merges contiguous states.

### Machine Learning, Explainable AI & Benchmarks (`edge-ai/`)
- **Acoustic Supervised Pipeline (`ESC-50`, Folds 1–3 Train / 4–5 Test)**: Depth-6 `DecisionTreeClassifier` upgraded from 10 to **18 deterministic features** (`acoustic_enhanced_tree.json` + C++ `edge_ai_model.h`, `105` nodes, `1,680 B` compact flash), raising held-out frame accuracy from `61.38%` -> **`70.71%`** (`+9.33 pp`), clip-majority accuracy from `56.25%` -> **`75.00%`**, and weighted F1 from `0.6184` -> **`0.7086`** while reducing ambient misalerts (`37.66%` -> `30.45%`). Exact root-to-leaf **Saabas path attribution** (`DecisionTreeModel.predictWithExplanation`) explains every prediction with max additive error `2.22e-16`.
- **Industrial Acoustic Anomaly Benchmark (`MIMII 0 dB`, Zenodo `3384388`)**: `64` 16 kHz WAVs (`fan`, `pump`, `slider`, `valve`) plus 8 bundled replay files. Replacing mean/std Z-scores with **`Median + 1.4826*MAD` + 6-band log-spectral L2 + `3-of-5` temporal persistence + clean-streak baseline gating** cut overall normal FAR by **`-40.00%`** (`6.41% -> 3.85%`), raised F1 from `0.1042 -> 0.3920`, raised Clip ROC-AUC from `0.6172 -> 0.7370`, and blocked `35/40` abnormal frames (`0.0%` RMS drift vs `+49.7%` unguarded EWMA). See [RESEARCH_BENCHMARK_REPORT.md](RESEARCH_BENCHMARK_REPORT.md).
- **Seismic Pipeline**: 12 recorded `100 Hz` `HHZ` seismograms from EarthScope FDSN (`IU.MAJO`, `IU.COR`, `IU.ANMO`, `IU.HRV`) across `QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, and `SURFACE_WAVE_CODA`. Strictly split by disjoint recording windows (`249` train frames; `313` test frames). Depth-5 `DecisionTreeClassifier` exported to `seismic_tree.json`.

## 12. Procedure
1. Prepare Python environment and download acoustic/seismic datasets (`./scripts/setup.sh`).
2. Train and export models (`edge-ai/train_and_export.py`) and verify C++/JSON parity (`edge-ai/verify_model_parity.py`).
3. Initialize MySQL schema when credentials are configured (`./scripts/init-db.sh`).
4. Build Java modules and compile ESP32 firmware (`./scripts/build.sh`).
5. Run automated tests (`./scripts/test.sh`) and launch the RMI Server + Swing Dashboard (`./scripts/run.sh`).

## 13. Actual Test Results
All software/firmware checks below were executed directly on the research-enhanced codebase:
- **Java Unit & Integration Suite (`mvn test`)**: **28/28 tests passed, 0 failures, 0 skipped** (`WaveformProcessorTest`: 5, `IntelligentAnalysisAndWifiTest`: 10, `WifiProvisioningAndSecurityTest`: 4 verifying credential redaction & zeroed buffers, AES-256-GCM trusted-local `LocalManagementServer`, unauthenticated RMI isolation, uninterrupted USB `SET_WIFI`/`CLEAR_WIFI` with `StatusInfo` polling, invalid-credential USB preservation, and automatic USB rollback on failed handover, `BackendDataStructuresAndRmiTest`: 6, `EndToEndIntegrationTest`: 1, `MySqlConfigAndFallbackTest`: 2).
- **Acoustic ML Held-Out Evaluation (`ESC-50` folds 4–5, 4,630 frames)**: Deployed 18-feature D6 frame accuracy **`70.71%`** (`+9.33 pp` vs `61.38%` baseline), clip majority accuracy **`75.00%`** (`+18.75 pp`), Weighted F1 **`0.7086`**, Saabas additive error `2.22e-16`.
- **MIMII `0 dB` Unsupervised Evaluation (`fan`, `pump`, `slider`, `valve`)**: Overall FAR reduced **`-40.00%`** (`6.41% -> 3.85%`), Abnormal Recall **`25.00%`**, Precision **`90.70%`**, F1 **`0.3920`**, Clip ROC-AUC **`0.7370`** (`+0.1198`); poisoning drift eliminated (`0.00%` vs `+49.70%` unguarded EWMA).
- **Seismic ML Held-Out Evaluation (EarthScope disjoint traces, 313 frames)**: Frame accuracy `54.31%`, Weighted Precision `0.5801`, Weighted Recall `0.5431`, Weighted F1 `0.5180` (`QUIET_BACKGROUND` recall `97.53%`).
- **Edge AI C++ Parity Verification (`verify_model_parity.py`)**: **4,630 / 4,630** test frames (`100.00%`) matched identically between the exported JSON decision tree and compiled ESP32 C++ `fiq_predict_acoustic` (parity verifies code equivalence, not diagnostic certainty).
- **Cross-Language C++ DSP Integration (`tests/verify_end_to_end.py`)**: Verified ESP32 `feature_extractor.h` + `edge_ai_model.h` compiled with `g++` matches Python DSP features (`max relative DSP diff=0.000079`).
- **ESP32 Firmware & Hardware Verification (`arduino-cli compile` + `/dev/ttyACM0`)**: Firmware v2.0.0 compiled cleanly (`1,030,091` bytes flash / `78%`, `60,156` bytes global RAM / `18%`). Live USB streaming, deferred TCP/UDP lifecycle fix, Docker Compose health, and automatic USB hot-plug reconnection physically verified at `/dev/ttyACM0`; operator router-credential provisioning test awaits user SSID/password entry via **Wi-Fi Setup...**.
- **Running Dashboard & Launcher Verification**: Genuine screenshots captured in `docs/screenshots/` covering MIMII Replay + Saabas XAI, Analysis & Interpretation, Aggregated Anomalies, Baselines & Guard Status, Analysis Reports (plus MIMII `sample_analysis_report.txt`/`.csv` export), MySQL Session History, Seismic Analysis, `200%` Zoom, and the 12-action Faculty Demonstration Launcher.

## 14. Project Limitations
1. Single `32 ms` (`512`-sample) acoustic frames do not model multi-second temporal cadence, limiting frame accuracy on intermittent sounds like clapping and increasing normal false alarms on impulsive `MIMII valve` clicks (`2.72% -> 7.05%` FAR despite F1 improving `0.0481 -> 0.3169`).
2. Normalized uncalibrated INMP441 amplitudes are reported directly rather than calibrated `dB SPL`; detected anomalies and baseline deviations reflect signal changes rather than verified mechanical faults.
3. Recorded seismic classification operates on offline EarthScope traces (`QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, `SURFACE_WAVE_CODA`) and does **not** perform earthquake prediction; live ESP32 acquisition and recorded dataset replay are separated via `DataOrigin`.
4. Wireless ESP32 UDP broadcast auto-discovery requires LAN multicast/broadcast access without AP/Client Isolation (Docker Desktop on macOS/Windows requires Manual Wi-Fi IP connection or native JVM execution). Live physical Wi-Fi ESP32 & GPIO 27 buzzer tests are currently marked **PENDING**.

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

## 17. Portable Plug-and-Play Docker Deployment & Wireless/USB Hardware Integration

FeatureIQ is packaged as a 3-container Docker Compose stack (`docker-compose.yml`) so evaluators do not need local Java, Maven, MySQL, Python, or Arduino IDE installations:
1. **`featureiq-mysql` (`mysql:8.4`)**: Automatically executes `database/schema.sql`, supports non-destructive startup migrations (`CREATE TABLE IF NOT EXISTS` for `anomaly_episodes`, `baseline_profiles`, `analysis_reports`), and persists records in named volume `featureiq_mysql_data` (mapped `3307 -> 3306`).
2. **`featureiq-backend` (`featureiq-backend:1.0.0`)**: Runs the Java RMI server (`1099`/`1100`), wireless `Esp32WifiBridge` (UDP `47890` discovery + TCP `47891` + Manual IP fallback), and `Esp32SerialBridge` scanning `/host-dev/ttyACM*` and `/host-dev/ttyUSB*` via non-privileged cgroup rules (`c 166:* rwm`, `c 188:* rwm`, `cap_drop: [ALL]`, `no-new-privileges:true`, `group_add: [dialout GID]`).
3. **`featureiq-dashboard` (`featureiq-dashboard:1.0.0`)**: Runs the upgraded Java Swing dashboard inside `Xvfb` + `openbox` + `x11vnc` + `noVNC` on **`http://localhost:6080`**, providing interactive waveforms, FFT spectra, 10/30/60s interpretations, baselines, aggregated anomalies, and TXT/CSV report exports.

See [DOCKER_DEPLOYMENT.md](DOCKER_DEPLOYMENT.md), [README.md](../README.md), and [RETURN_CHECKLIST.md](RETURN_CHECKLIST.md). Also see [submission_assets/11_docker_plug_and_play_architecture.svg](submission_assets/11_docker_plug_and_play_architecture.svg).

## 18. Troubleshooting Guide
- **Dashboard shows `DB: IN-MEMORY FALLBACK`**: Copy `database/db.properties.template` to `database/db.properties`, enter valid MySQL credentials, and run `./scripts/init-db.sh` (or use `docker compose up -d`, which initializes MySQL automatically).
- **ESP32 port permission denied (`/dev/ttyUSB0`)**: On native Ubuntu, run `sudo usermod -aG dialout $USER` and log out/in. Inside Docker Compose, set `DIALOUT_GID` in `.env` to match `getent group dialout` (defaults to `20`).
- **No ESP32 detected in Live mode**: Verify USB data cable (not charge-only) and check `ls /dev/ttyUSB* /dev/ttyACM*`. Note that native USB serial container passthrough works out of the box on Linux Docker Engine; macOS Docker Desktop does not expose `/dev/tty.*` into Linux containers, and Windows WSL2 requires `usbipd-win`.
