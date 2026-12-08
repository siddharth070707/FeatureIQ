# FeatureIQ — Faculty Demonstration & Viva Voce Guide

This guide explains the **exact implemented code** in FeatureIQ in simple, clear terms to help you walk faculty evaluators through the architecture, Java classes, data structures, RMI, JDBC database layer, Edge AI models, and ESP32 firmware.

---

## 1. 30-Second Project Pitch

**FeatureIQ** is an end-to-end waveform intelligence system that captures or replays time-series signals (16 kHz acoustic audio or 100 Hz recorded seismograms), extracts 16+ time- and frequency-domain features using a custom Java FFT engine, classifies signals with trained Decision Tree models (both in Java and exported to C++ on an ESP32-WROOM-32), prioritizes anomalies using a max-severity `PriorityQueue`, persists results transactionally in MySQL via JDBC, and visualizes everything in a dark-themed Java Swing dashboard over Java RMI.

> **Important Physical Clarification**: The INMP441 is an airborne **acoustic** MEMS microphone, not a ground-motion seismometer. FeatureIQ keeps the **Acoustic** pipeline (`16 kHz`) and the **Recorded Seismic** pipeline (`100 Hz` EarthScope data) strictly separate and **does not claim earthquake prediction**.

---

## 2. Core Java Classes & Important Methods

### A. Signal Processing Engine (`java-core/.../com/featureiq/dsp/`)
- **`FastFourierTransform`**:
  - `fft(double[] real, double[] imag)`: In-place radix-2 Cooley-Tukey FFT using bit-reversal permutation and complex butterfly stages ($O(N \log N)$).
  - `analyzeSpectrum(double[] samples, double sampleRateHz)`: Removes DC mean, applies a periodic Hann window ($w[n] = 0.5(1 - \cos(2\pi n/N))$) with coherent-gain scaling, computes bin magnitudes, dominant frequency (`dominantFrequencyHz`), spectral centroid, spectral bandwidth, total spectral energy, and low/mid/high band energy ratios.
- **`WaveformProcessor`**:
  - `extractFeatures(WaveformSampleFrame frame, FrequencySpectrum spectrum)`: Computes mean, RMS amplitude, peak amplitude, variance, standard deviation, DC-centered zero-crossing rate (`zeroCrossingRate`), crest factor (`peak / rms`), and calls `segmentSignal(...)`.
  - `segmentSignal(double[] samples, double sampleRateHz, double frameRms)`: Splits a 512-sample frame into sub-windows (64 samples), flags active vs. quiet regions against `max(0.015, 0.65 * frameRms)`, and merges adjacent same-state segments.
- **`WaveformClassifier`**:
  - `classify(WaveformFeatures features)`: Routes `ACOUSTIC` frames to `acoustic_tree.json` and `SEISMIC` frames to `seismic_tree.json` (`DecisionTreeModel`), returning a `ClassificationResult` with genuine leaf probability confidence.
- **`AnomalyDetector`**:
  - `evaluate(WaveformFeatures features, String deviceId)`: Maintains a rolling baseline window (size 30, warm-up 8 frames) per pipeline. Flags:
    - `ENERGY_BURST` (`HIGH`/`CRITICAL`) when RMS Z-score exceeds `3.0` (or `5.0`).
    - `AMPLITUDE_SPIKE` (`CRITICAL`) when peak amplitude approaches clipping (`>= 0.92` acoustic / `>= 0.95` seismic).
    - `SUDDEN_IMPULSE` (`MEDIUM`) when crest factor `> 7.5` with peak `> 0.15`.
    - `SPECTRAL_SHIFT` (`MEDIUM`) when dominant frequency Z-score shifts significantly from baseline.

---

## 3. Data Structures Implemented (`java-core/.../com/featureiq/backend/`)

| Class | Underlying Java Structure | Purpose in FeatureIQ | Why Chosen / Complexity |
|---|---|---|---|
| `CircularWaveformBuffer` | Fixed `double[16384]` array with `head` index | Stores continuous recent samples for live graph plotting | Constant memory $O(1)$ overwrite (`appendAll`), chronological `readLatest(n)` |
| `AnomalyPriorityQueue` | `PriorityQueue<AnomalyEvent>` (`synchronized`) | Surfaces `CRITICAL` / highest-score anomalies first | Natural ordering via `AnomalyEvent.compareTo` ($O(\log N)$ insert/poll) |
| `ClassificationFeatureLookup` | `HashMap<String, WaveformFeatures>`, `HashMap<String, ClassificationResult>`, `HashMap<String, Integer>` | $O(1)$ lookup by `frameId` and live per-class label counts | Fast frame inspection and label summary without scanning history |
| `WaveformHistoryStore` | Bounded `ArrayList<WaveformAnalysisRecord>` (max 3000) | Stores chronological records and filters by pipeline/origin/label | Ordered history append and reverse-chronological filtering |
| `FrameProcessingQueue` | `ArrayBlockingQueue<WaveformSampleFrame>` (capacity 256) | Producer-consumer buffer between Serial/Replay and DSP worker | Thread-safe decoupling (`offer`/`poll`) with backpressure metrics |

---

## 4. Java RMI Architecture (`java-core/.../com/featureiq/rmi/`)

- **Remote Interface**: `FeatureIQService extends Remote` (`RMI_BIND_NAME = "FeatureIQService"`), exposing `getStatus()`, `getRecentRecords()`, `queryDatabaseHistory()`, `getPrioritizedAnomalies()`, `getLabelDistribution()`, `getCircularBufferSnapshot()`, `listAvailableDatasets()`, `listSerialPorts()`, `startRecordedReplay()`, `startLiveAcquisition()`, `stopAcquisition()`, and `processFrameSynchronously()`.
- **Server**: `FeatureIQServerMain` creates the RMI Registry on port `1099` (`LocateRegistry.createRegistry(port)`) and binds `FeatureIQServiceImpl extends UnicastRemoteObject`.
- **Client**: `FeatureIQDashboardFrame` looks up `FeatureIQService` on `localhost:1099` inside a `SwingWorker` (never blocking the Swing Event Dispatch Thread) and polls every `180 ms`. If no standalone server is running, it cleanly starts an embedded RMI server so the dashboard always launches.
- **DTOs**: All transferred models (`WaveformSampleFrame`, `FrequencySpectrum`, `WaveformFeatures`, `ClassificationResult`, `AnomalyEvent`, `WaveformAnalysisRecord`, `SystemStatusSnapshot`) implement `Serializable` with explicit `serialVersionUID`.

---

## 5. MySQL Database & JDBC (`database/` & `java-core/.../com/featureiq/db/`)

- **Schema (`database/schema.sql`)**: Dedicated `featureiq` database with 5 InnoDB tables:
  1. `devices` (`PK: device_id`)
  2. `waveform_sessions` (`PK: session_id`, `FK: device_id -> devices`)
  3. `waveform_features` (`PK: frame_id`, `FK: session_id -> waveform_sessions`, indexes on `(session_id, captured_at)` and `dominant_frequency_hz`)
  4. `classification_results` (`PK: result_id`, `UK: frame_id`, FKs to `waveform_features` and `waveform_sessions`)
  5. `anomaly_events` (`PK: event_id`, FKs to `waveform_features`, `waveform_sessions`, `devices`)
- **JDBC Implementation (`MySqlWaveformRepository`)**:
  - Uses `DbConfig.load()` to read credentials from environment variables (`FEATUREIQ_DB_URL`, `FEATUREIQ_DB_USER`, `FEATUREIQ_DB_PASSWORD`) or `database/db.properties` — never hardcoded in Java source.
  - Uses `PreparedStatement` for every insert/query to prevent SQL injection.
  - Uses explicit JDBC transactions (`conn.setAutoCommit(false)` -> insert features + classification + batch anomalies -> `conn.commit()` / `conn.rollback()`) in `saveAnalysisRecord(...)` so partial records never occur.
  - Automatically falls back to `InMemoryWaveformRepository` only if MySQL is unreachable/unconfigured; on startup with MySQL active, `FeatureIQServiceImpl` hydrates recent anomalies and counts so records survive restarts.

---

## 6. Machine Learning, Edge AI & ESP32 Firmware

- **Acoustic ML (`ESC-50` subset)**: 80 clips (`16 kHz`), split strictly by official folds (`1–3` train = `7,151` frames; `4–5` test = `4,630` frames) -> Decision Tree (`depth=6`, `46` leaves), **61.38%** single-frame test accuracy. Exported to `acoustic_tree.json` and `firmware/FeatureIQ_ESP32/edge_ai_model.h` (`100.00%` prediction parity across all 4,630 test frames).
- **Seismic ML (`EarthScope FDSN`)**: 12 recorded `100 Hz` `HHZ` traces (`IU.MAJO`, `IU.COR`, `IU.ANMO`, `IU.HRV`), disjoint train/test windows (`249` train, `313` test) -> Decision Tree (`depth=5`, `10` leaves), **54.31%** single-frame test accuracy.
- **ESP32 Firmware (`FeatureIQ_ESP32.ino` + `feature_extractor.h` + `edge_ai_model.h`)**:
  - Uses `ESP_I2S` (`SCK=GPIO26`, `WS=GPIO25`, `SD=GPIO33`, `L/R=GND`) at `16 kHz`, 32-bit mono (`24-bit` INMP441 shift `>> 8`).
  - Runs 512-point FFT + `fiq_predict_acoustic(...)` locally on the ESP32 and sends `FIQ1` JSON packets at `115200` baud to `Esp32SerialBridge` (`jSerialComm`).

---

## 7. Likely Faculty Viva Questions & Model Answers

1. **Q: Why did you choose a Decision Tree instead of a deep neural network for the ESP32?**
   - *Answer*: An ESP32-WROOM-32 has limited SRAM (320 KB usable) and no hardware neural accelerator. A depth-6 Decision Tree compiles into simple `if/else` float comparisons in `edge_ai_model.h`, runs in microseconds alongside a 512-point FFT, uses minimal flash/RAM (`24%` flash, `9%` globals), and gives interpretable leaf-purity confidence scores.

2. **Q: How did you avoid data leakage when training your ML models?**
   - *Answer*: For ESC-50 acoustic clips, we split by official clip folds (folds `1–3` train, folds `4–5` test) rather than randomly shuffling 32 ms frames across clips. For EarthScope seismic traces, train and test frames come from separate recording stations/time windows.

3. **Q: Why is a Circular Buffer used instead of a normal ArrayList for live waveform plotting?**
   - *Answer*: Continuous `16 kHz` streaming generates 16,000 samples per second. An unbounded list would grow endlessly and cause GC pauses/OOM. `CircularWaveformBuffer` uses a fixed `16,384`-element array with modulo wrap-around (`head = (head + 1) % buffer.length`), guaranteeing $O(1)$ writes and bounded memory.

4. **Q: How does Java RMI keep the Swing GUI responsive?**
   - *Answer*: `FeatureIQDashboardFrame` never calls RMI methods or DSP operations on the Swing Event Dispatch Thread (EDT). Instead, a `180 ms` Swing `Timer` dispatches RMI fetches (`getStatus`, `getCircularBufferSnapshot`, `getRecentRecords`, `getPrioritizedAnomalies`, `queryDatabaseHistory`) inside background `SwingWorker` threads and updates Swing components only in `done()`.

5. **Q: How do you guarantee data consistency when saving a frame, its classification, and anomalies to MySQL?**
   - *Answer*: `MySqlWaveformRepository.saveAnalysisRecord` disables auto-commit (`conn.setAutoCommit(false)`), inserts into `waveform_features`, `classification_results`, and batch-inserts `anomaly_events` within a single transaction, calling `conn.commit()` on success or `conn.rollback()` on any `SQLException`.

6. **Q: Can your system predict earthquakes using the INMP441 sensor?**
   - *Answer*: No. The INMP441 is an acoustic MEMS microphone for airborne sound, not a geophone or seismometer. Our seismic pipeline analyzes **recorded** historical EarthScope seismograms offline (`QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, `SURFACE_WAVE_CODA`), strictly separated from the live acoustic pipeline.

7. **Q: What happens if the ESP32 is not connected during demonstration?**
   - *Answer*: `Esp32SerialBridge` reports `DISCONNECTED` safely without crashing, and the RMI backend switches seamlessly to **Recorded Acoustic Waveform Replay** (`ESC-50` WAVs) or **Recorded Seismic Waveform Analysis** (`EarthScope` CSVs), executing the exact same Java DSP, ML classification, anomaly detection, and MySQL persistence pipeline.

8. **Q: How does the Docker deployment detect a newly plugged ESP32 without `--privileged` or hardcoded `/dev/ttyACM0`?**
   - *Answer*: `docker-compose.yml` mounts `/dev:/host-dev`, grants `dialout` group membership (`group_add: [20]`), drops all Linux capabilities (`cap_drop: [ALL]`), and permits only USB CDC-ACM (`c 166:* rwm`) and USB-serial (`c 188:* rwm`) character devices via `device_cgroup_rules`. `FeatureIQ-Esp32AutoDetector` scans `/host-dev/ttyACM*` and `ttyUSB*` every ~2 seconds, performs a non-destructive `115200` baud `FIQ1` handshake (`PING` -> `"proto":"FIQ1"`), places non-FIQ1 devices on a 20-second cooldown, starts live acquisition automatically, and syncs the Swing noVNC dashboard (`http://localhost:6080`) without pressing Start.
