# FeatureIQ — Faculty Demonstration & Viva Voce Guide

This guide explains the **exact implemented code** in FeatureIQ for wireless/USB acquisition, DSP, Edge AI, windowed interpretation, baseline deviations, aggregated anomaly episodes, report generation, MySQL migrations, Java RMI, and Docker deployment.

---

## 1. 30-Second Project Pitch

**FeatureIQ** acquires 16 kHz acoustic signals from an ESP32-WROOM-32 + INMP441 sensor primarily over Wi-Fi (`UDP 47890` discovery + `TCP 47891` `FIQ1` stream, with single-transport USB serial fallback) or replays recorded ESC-50 acoustic and EarthScope seismic waveforms. It computes 512-point Hann FFT spectral features in Java, classifies frames using Decision Trees with 100% ESP32 C++/JSON parity, aggregates raw anomalies into coherent episodes, tracks 10/30/60s window statistics with dynamic scientific explanations, measures baseline percentage deviations, exports TXT/CSV reports, and persists everything non-destructively in MySQL over Java RMI.

---

## 2. Core Java Modules & Data Structures

- **DSP & Window Intelligence (`java-core/.../com/featureiq/dsp/`)**:
  - `FastFourierTransform` & `WaveformProcessor`: Radix-2 FFT, periodic Hann window, RMS, peak, variance, ZCR, crest factor, spectral centroid/bandwidth, low/mid/high ratios, plus **6 logarithmic sub-band ratios (`<250..>=4k Hz`), Wiener spectral flatness, and 85% spectral rolloff Hz**.
  - `DecisionTreeModel` & `WaveformClassifier`: Loads `acoustic_enhanced_tree.json` (`18` features, `70.71%` ESC-50 frame / `75.00%` clip acc, `100%` C++ parity) and computes **exact root-to-leaf Saabas path attributions** per frame.
  - `AnomalyDetector`: Safeguarded `Median + 1.4826*MAD` + 6-band log-spectral L2 + **`3-of-5` temporal persistence** (`-40.00%` MIMII FAR, `+0.1198` AUC) + clean-streak baseline gating preventing anomaly poisoning (`0.0%` drift).
  - `WaveformWindowAnalyzer`: Maintains a rolling 60s buffer and summarizes `10s`, `30s`, or `60s` windows with a Signal Stability Score (`0–100`).
  - `AnomalyEpisodeAggregator`: Merges consecutive same-type frame anomalies within a configurable gap (`1200 ms` default) into operational episodes.
  - `IntelligentInterpreter`: Builds dynamic *What Was Detected*, *Why It Matters*, and *Recommended Investigation* statements grounded strictly in measured values.
  - `BaselineManager` & `ReportGenerator`: Records reference baselines, calculates `%` deviations (`NORMAL`, `MODERATE_SHIFT`, `SIGNIFICANT_SHIFT`), and formats `AUTO_WINDOW` (~30s) & `ON_DEMAND` reports into TXT and RFC-4180 CSV.
- **Data Structures & Bridges (`java-core/.../com/featureiq/backend/`)**:
  - `CircularWaveformBuffer` (`double[16384]` ring buffer), `AnomalyPriorityQueue` (max-severity `PriorityQueue`), `ClassificationFeatureLookup` (`HashMap`), `WaveformHistoryStore` (`ArrayList`), `FrameProcessingQueue` (`ArrayBlockingQueue`).
  - `Esp32WifiBridge`, `Esp32SerialBridge`, and shared `Fiq1ProtocolParser`.

---

## 3. Live Faculty Demonstration Flow (`scripts/demo-launcher.sh`)

```bash
./scripts/demo-launcher.sh       # Interactive 12-action Swing Launcher
./scripts/demo-launcher.sh --cli # Terminal menu equivalent
```
Covers: (1) Launch Dashboard, (2) DSP/Interpreter/Reports/XAI/Anomaly code, (3) Data Structures & Wi-Fi/USB Bridges, (4) Java RMI, (5) MySQL 9-table counts & saved reports, (6) JDBC & Migrations, (7) ESP32 Wi-Fi/USB/Buzzer Firmware & Benchmark JSON/Scripts, (8) `scripts/test.sh` (`28/28` JUnit + `4630/4630` parity), (9) Docker status & Compose, (10) Architecture/Circuit/RMI/ER/Docker PNG diagrams, (11) Documentation, Benchmark Report & Viva Guide, (12) Genuine Dashboard & MIMII Replay Screenshots.

---

## 4. Key Viva Questions & Accurate Answers

1. **Q: How does wireless ESP32 avoid conflicting with USB serial acquisition?**
   - *Answer*: Both firmware (`active_transport`: `TRANSPORT_WIFI` vs `TRANSPORT_SERIAL`) and `FeatureIQServiceImpl` enforce single-transport mutual exclusion. Wi-Fi takes priority when connected; USB opens only when Wi-Fi is inactive, and auto-detect pauses while `manualHoldOff` or active Wi-Fi holds the stream.
2. **Q: Why distinguish model parity (`4630/4630`) from classification accuracy (`70.71%` ESC-50 enhanced D6 / `54.31%` seismic)?**
   - *Answer*: Parity proves our C++ `fiq_predict_acoustic` header evaluates identical splits/thresholds to Python/JSON `acoustic_enhanced_tree.json`. Held-out accuracy measures generalization on unseen ESC-50 folds 4–5 / disjoint EarthScope windows. One is implementation equivalence; the other is predictive performance.
3. **Q: Why avoid calibrated decibels (dB SPL) and "confirmed equipment failure" claims?**
   - *Answer*: The INMP441 returns raw 24-bit integer counts normalized to `[-1, 1]` without an acoustic calibrator (94 dB SPL reference). Therefore readings reflect relative digital amplitude and statistical deviation — useful for monitoring drift against a recorded baseline, not certified acoustic compliance or mechanical fault confirmation.
4. **Q: How are new database tables added without risking existing MySQL tables/rows or requiring root grants?**
   - *Answer*: `MySqlWaveformRepository.ensureSchemaMigrations()` runs idempotent `CREATE TABLE IF NOT EXISTS` statements (`anomaly_episodes`, `baseline_profiles`, `analysis_reports`, `frame_research_metrics`) on startup without `DROP`, `TRUNCATE`, or `REFERENCES` FK grants, preserving prior records (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`).
5. **Q: How does FeatureIQ prevent an optional ESP32 buzzer from triggering an acoustic self-feedback loop?**
   - *Answer*: The GPIO 27 buzzer (`SET_BUZZER`, disabled by default) emits a brief `120 ms` pulse with an `8 s` cooldown and marks frames across the pulse + `500 ms` decay tail with `"feedbackSuppressed": true` (`BUZZER_SUPPRESSED`), suppressing acoustic anomaly re-triggers during reverberation. Electrically, low-current (`<=15 mA`) 3.3V piezo buzzers or an NPN `2N2222` + `1 kOhm` + `1N4148` driver buffer protect ESP32 GPIO pins.
6. **Q: Why does Docker UDP broadcast auto-discovery behave differently on Linux vs macOS/Windows?**
   - *Answer*: Standard Docker bridge NAT isolates containers behind an internal subnet and does not forward L2 LAN broadcasts (`255.255.255.255:47890`). Direct outbound TCP (`FEATUREIQ_ESP32_WIFI_HOST` / dashboard **Wi-Fi Setup...**) works cross-platform over bridge NAT, while Linux Docker Engine can optionally use `docker-compose.wifi-host.yml` (`network_mode: host`) for broadcast discovery.
7. **Q: How are Wi-Fi credentials protected during ESP32 provisioning?**
   - *Answer*: `FeatureIQService` exposes zero password-bearing RMI methods. Swing **Wi-Fi Setup...** encrypts SSID + password with **AES-256-GCM** (256-bit key in owner-only `0600` `~/.config/featureiq/mgmt.key` or shared internal container volume `/run/featureiq/mgmt.key`, timestamp + nonce anti-replay) to `LocalManagementServer` (bound strictly to `127.0.0.1` natively or internal Docker bridge network, never exposed externally). `Esp32SerialBridge.sendSensitiveCommand()` transmits UTF-8 JSON bytes (`SET_WIFI`) without interrupting live USB streaming, zeros buffers immediately, and `Fiq1ProtocolParser.redactSensitiveCommand()` prevents credential logging in exceptions. Endpoint health (`Fiq1ProtocolParser.StatusInfo` + TCP `probeEndpoint`) is verified before switching transport, with automatic USB fallback rollback on failure.
