# FeatureIQ Research Enhancement & Empirical Benchmark Report

> **Scientific Integrity Notice:** Every performance figure, latency measurement, memory estimate, and comparative result in this report comes exclusively from reproducible benchmark runs recorded in [research_benchmark_results.json](file:///home/nikhil/FeatureIQ/edge-ai/models/research_benchmark_results.json) and automated test executions on [benchmark_research.py](file:///home/nikhil/FeatureIQ/edge-ai/benchmark_research.py). No hardware runtime telemetry, calibrated dB SPL measurements, or confirmed machinery faults are fabricated or claimed. Live ESP32-WROOM-32 + INMP441 + GPIO 27 buzzer validation remains `PENDING` physical bench attachment.

---

## 1. Verified Literature Survey & Research Foundation

FeatureIQ's research upgrade builds on five verified, peer-reviewed / standard community benchmark publications and embedded TinyML references:

1. **MIMII Industrial Acoustic Benchmark**
   - *Citation:* H. Purohit, R. Tanabe, K. Ichige, T. Endo, K. Nikaido, K. Suefusa, and Y. Kawaguchi, *"MIMII Dataset: Sound Dataset for Malfunctioning Industrial Machine Investigation and Inspection,"* Proceedings of the Detection and Classification of Acoustic Scenes and Events 2019 Workshop (DCASE2019), pp. 209–213, 2019. Dataset DOI: `10.5281/zenodo.3384388`.
   - *Relevance to FeatureIQ:* Provides real 16 kHz industrial recordings of four machine families (`fan`, `pump`, `slider`, `valve`) across disjoint machine IDs (`id_00`, `id_02`, etc.) labeled `normal` vs `abnormal`, allowing leakage-free evaluation of false alarm rate (FAR), recall, F1, and clip-level ROC-AUC on real machinery acoustics at `0 dB` SNR.

2. **Unsupervised Anomalous Sound Detection Protocol (DCASE Task 2)**
   - *Citation:* Y. Koizumi, Y. Kawaguchi, K. Imoto, T. Nakamura, Y. Nikaido, R. Tanabe, H. Purohit, K. Suefusa, T. Endo, M. Yasuda, and N. Harada, *"Description and Discussion on DCASE2020 Challenge Task2: Unsupervised Anomalous Sound Detection for Machine Condition Monitoring,"* DCASE2020 / `arXiv:2006.05822` (2020).
   - *Relevance to FeatureIQ:* Establishes why industrial condition monitoring models must fit baselines strictly on *normal* operating recordings per machine ID and evaluate anomaly detection using threshold-free ranking (ROC-AUC) alongside practical operating-point FAR/recall trade-offs without abnormal label leakage.

3. **Exact Path-Based Explainable AI for Tree Ensembles (Saabas / TreeSHAP Foundations)**
   - *Citation:* S. M. Lundberg, G. Erion, H. Chen, A. DeGrave, J. M. Prutkin, B. Nair, R. Katz, J. Himmelfarb, N. Bansal, and S.-I. Lee, *"From local explanations to global understanding with explainable AI for trees,"* *Nature Machine Intelligence*, Vol. 2, No. 1, pp. 56–67, 2020, DOI: `10.1038/s42256-019-0138-9`.
   - *Relevance to FeatureIQ:* Establishes local additive path attribution properties (`sum_i phi_i(x) = f(x) - E[f]`) for single-frame explanations without black-box surrogate approximation. FeatureIQ implements exact single-tree root-to-leaf probability attribution (Saabas path decomposition, verified in benchmark to max additive error `2.22e-16`), running in deterministic O(depth) time inside JVM classification.

4. **Robust Outlier Scaling via Median Absolute Deviation (MAD)**
   - *Citation:* C. Leys, C. Ley, O. Klein, P. Bernard, and L. Licata, *"Detecting outliers: Do not use standard deviation around the mean, use absolute deviation around the median,"* *Journal of Experimental Social Psychology*, Vol. 49, No. 4, pp. 764–766, 2013, DOI: `10.1016/j.jesp.2013.03.013`.
   - *Relevance to FeatureIQ:* Demonstrates why mean and sample standard deviation collapse under contaminated bursts (masking/swamping effect) whereas `Median` + `1.4826 * MAD` maintains a 50% breakdown point—directly motivating our safeguarded baseline statistics in [AnomalyDetector.java](file:///home/nikhil/FeatureIQ/java-core/src/main/java/com/featureiq/dsp/AnomalyDetector.java).

5. **TinyML / Microcontroller Memory & Determinism Constraints**
   - *Citation:* R. David, J. Duke, A. Jain, V. J. Reddi, N. Jeffries, J. Li, N. Kreeger, I. Nappier, M. Natraj, T. Wang, P. Warden, and R. Rhodes, *"TensorFlow Lite Micro: Embedded Machine Learning on TinyML Systems,"* MLSys 2021, `arXiv:2107.12436` / `arXiv:2010.08678`.
   - *Relevance to FeatureIQ:* Highlights static memory arenas, quantization, and deterministic inference budgets on MCU targets (ESP32-WROOM-32 ~320 KiB internal DRAM, ~1.3 MiB app flash partition), guiding our comparison between compiled Decision Tree C headers (`1.68 KB` flash), `int16` quantized trees (`1.24 KB`), compact Random Forests (`11.68 KB`), and low-SRAM online centroid continual adaptation (`432 B` SRAM).

---

## 2. Identified Research Gaps in the Prior FeatureIQ Baseline

Evaluating the prior FeatureIQ v1 pipeline under identical leakage-free protocols exposed five concrete technical gaps:

1. **Coarse 3-Band Spectral Blindness:** The prior 10-feature DSP pipeline collapsed the 0–8 kHz spectrum into only 3 wide bands (`<500 Hz`, `500–2000 Hz`, `>=2000 Hz`), losing discriminative narrow-band bearing/valve/blade signatures inside sub-250 Hz, 250–500 Hz, 500–1000 Hz, 1000–2000 Hz, 2000–4000 Hz, and >=4000 Hz ranges as well as spectral flatness (Wiener entropy) and 85% spectral rolloff.
2. **Mean/Std Contamination & Baseline Poisoning Risk:** Naive rolling mean/std thresholds suffer severe drift if even a brief sequence of abnormal frames enters an adaptive reference window (`+49.7%` RMS drift observed on unguarded EWMA under 40 abnormal `fan id_00` frames).
3. **High Transient False Alarm Rate (FAR):** Prior single-frame Z-score / band-shift triggers generated `37.66%` ambient misalert rate on ESC-50 and `6.41%` overall FAR on normal MIMII frames (`12.90%` on `slider`).
4. **Opaque Classifications Without Per-Frame Evidence:** Outputting only predicted label and leaf confidence forced operators to guess which physical DSP feature drove the prediction.
5. **No Physical Actuation Loop & Self-Feedback Guard:** Alerting relied solely on GUI visualization; adding an optional physical buzzer introduces acoustic self-feedback risk where the ESP32 alarm triggers its own INMP441 microphone in an infinite loop unless mitigated electrically and temporally.

---

## 3. Implemented Methodology & Architectural Enhancements

### 3.1 Dual-Dataset Integration (Leakage-Free Protocols)
- **ESC-50 Environmental Sound Subset (`80` clips -> `4,630` test frames in Folds 4–5):** Strict fold-disjoint split (Folds 1–3 train, Folds 4–5 test) for 4-class Edge AI classification (`AMBIENT_NOISE`, `IMPULSIVE_EVENT`, `MACHINERY_HUM`, `TONAL_ALARM`).
- **MIMII `0 dB` Industrial Subset ([download_mimii.py](file:///home/nikhil/FeatureIQ/edge-ai/download_mimii.py)):** HTTP Zip64 range extraction from Zenodo `3384388` yields `64` clips across `4` machines (`fan`, `pump`, `slider`, `valve`), strictly partitioned into `24` normal fit clips, `16` disjoint normal test clips, and `24` abnormal test clips—zero clip or machine-ID leakage, plus `8` bundled replay WAVs in [datasets/mimii/replay/](file:///home/nikhil/FeatureIQ/datasets/mimii/replay/).

### 3.2 Enhanced 18-Feature DSP Across Python, C++, and Java
Implemented identically in [feature_extraction.py](file:///home/nikhil/FeatureIQ/edge-ai/feature_extraction.py), [feature_extractor.h](file:///home/nikhil/FeatureIQ/firmware/FeatureIQ_ESP32/feature_extractor.h), and [WaveformProcessor.java](file:///home/nikhil/FeatureIQ/java-core/src/main/java/com/featureiq/dsp/WaveformProcessor.java):
- **Baseline 10 Features:** `mean`, `rms_amplitude`, `peak_amplitude`, `zero_crossing_rate`, `crest_factor`, `dominant_freq_hz`, `spectral_centroid_hz`, `band_low_ratio`, `band_mid_ratio`, `band_high_ratio`.
- **8 New Research Features:** 6 logarithmic-octave-aligned sub-band energy ratios (`subband_1_ratio` `<250 Hz`, `subband_2_ratio` `250-500 Hz`, `subband_3_ratio` `500-1k Hz`, `subband_4_ratio` `1k-2k Hz`, `subband_5_ratio` `2k-4k Hz`, `subband_6_ratio` `>=4k Hz`), **Spectral Flatness** (Wiener geometric/arithmetic power ratio), and **Spectral Rolloff Hz** (85% cumulative spectral energy frequency).
- **Deterministic Parity Verified:** `4,630 / 4,630` frames (`100.00%`) match between [acoustic_enhanced_tree.json](file:///home/nikhil/FeatureIQ/edge-ai/models/acoustic_enhanced_tree.json) and ESP32 C++ [edge_ai_model.h](file:///home/nikhil/FeatureIQ/firmware/FeatureIQ_ESP32/edge_ai_model.h); C++ vs Python DSP max relative difference measured `0.000079` (`verify_end_to_end.py`).

### 3.3 Exact Path-Based Explainable AI (Saabas Attribution)
- Both [train_and_export.py](file:///home/nikhil/FeatureIQ/edge-ai/train_and_export.py) and [DecisionTreeModel.java](file:///home/nikhil/FeatureIQ/java-core/src/main/java/com/featureiq/dsp/DecisionTreeModel.java) store internal node class sample distributions (`probabilities`) to compute exact root-to-leaf probability deltas (`phi_j += child_p[c] - parent_p[c]`) on every classified frame (`DecisionTreeModel.predictWithExplanation`).
- Verified maximum additive reconstruction error (`|P(c|x) - (P_root(c) + sum(phi))|`) on benchmark test frames: **`2.22e-16`** (IEEE-754 machine epsilon).
- Surfaced live in the Java Swing UI, `ClassificationResult` DTOs, `ReportGenerator` TXT/CSV exports, and persisted in MySQL `frame_research_metrics`.

### 3.4 Safeguarded Adaptive Baseline & M-of-N Persistence Filtering
Implemented in [AnomalyDetector.java](file:///home/nikhil/FeatureIQ/java-core/src/main/java/com/featureiq/dsp/AnomalyDetector.java):
1. **Robust Scale:** Uses `Median` and `1.4826 * MAD` bounded by proportional noise floor (`max(0.004, 0.05 * median)`).
2. **6-Band Log-Spectral Distance:** Computes standardized Euclidean L2 distance over log10 energy across the 6 acoustic sub-bands + spectral flatness deviation (`compositeScore = 0.45 * zRms + 0.40 * subBandDist + 0.15 * zFlat`).
3. **Safeguarded Reference Adaptation:** Candidate updates are strictly **blocked** whenever `hasCandidate` is true, peak amplitude approaches clipping (`>= 0.90 * clipLimit`), or `compositeScore >= 2.25`, requiring **`CLEAN_STREAK_REQUIRED = 3`** consecutive clean frames before defrosting and resuming slow EWMA/deque adaptation (`EWMA_ALPHA = 0.03`).
4. **M-of-N Temporal Persistence:** Emits anomalous events only after **`3-of-5`** anomalous frames (`PERSISTENCE_REQUIRED = 3` in window `5`), suppressing transient jitter while preserving instantaneous `CRITICAL` bypass for near-clipping hardware saturation spikes (`peak >= 0.92`).

### 3.5 Optional ESP32 GPIO 27 Buzzer & Self-Feedback Suppression
Implemented in [FeatureIQ_ESP32.ino](file:///home/nikhil/FeatureIQ/firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino) and RMI toggle (`FeatureIQService.setBuzzerEnabled(boolean)`):
- **Opt-In Safety:** Disabled by default (`buzzer_enabled = false`); controllable via UI toggle (`SET_BUZZER 0|1`) or host commands (`BUZZER_ALERT`).
- **Temporal + Acoustic Self-Feedback Suppression:** Emits a short `120 ms`, `2.4 kHz` tone with `8,000 ms` minimum cooldown and tags frames during pulse + `500 ms` acoustic decay tail with `"feedbackSuppressed": true` / `BUZZER_SUPPRESSED`, causing the Java detector to drop acoustic anomaly evaluation while keeping waveform visualization alive.
- **Electrical Compatibility Specification:** Passive/low-current (`<= 15 mA` @ 3.3V) piezo transducers can test carefully, whereas active electromagnetic buzzers (`> 20 mA` or `5V`) **must** use an NPN `2N2222` low-side transistor stage with a `1 kOhm` GPIO 27 base resistor and `1N4148` flyback diode (`07_circuit_esp32_inmp441.png`) so ESP32 GPIO current limits (~12 mA continuous / 40 mA abs max) are respected.

---

## 4. Experimental Benchmark Results (Identical Datasets & Protocols)

### 4.1 ESC-50 Supervised Acoustic Classification (`4,630` Disjoint Test Frames, Folds 4–5)

| Model Variant | Features | Frame Acc | Clip Maj Acc | Weighted Prec | Weighted Recall | Weighted F1 | Ambient Misalert | Compact Flash | Latency (host C++ / target) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Baseline Decision Tree (D6)** | 10 | 61.38% | 56.25% | 0.6388 | 0.6138 | 0.6184 | 37.66% | 1,456 B (91 nodes) | `0.01364 us` |
| **Enhanced Decision Tree (D6)** *(Deployed)* | **18** | **70.71%** | **75.00%** | **0.7142** | **0.7071** | **0.7086** | **30.45%** | **1,680 B (105 nodes)** | **`0.01280 us`** |
| Enhanced Decision Tree (D8) | 18 | 70.32% | 78.12% | 0.7112 | 0.7032 | 0.7053 | 33.33% | 2,928 B (183 nodes) | `0.02111 us` |
| Quantized `int16` Tree (D8) | 18 | 70.35% | 78.12% | 0.7114 | 0.7035 | 0.7055 | — | 1,242 B | Negligible |
| Compact Random Forest (`8xD6`) | 18 | 75.16% | 81.25% | 0.7680 | 0.7516 | 0.7560 | 30.85% | 11,680 B | Benchmarked off-MCU |
| Online Centroid Continual Prototype | 18 | 77.04% | 84.38% | 0.7827 | 0.7704 | 0.7731 | 13.46% | 432 B SRAM | Continual prototype eval |

**Key Findings:**
- Moving from 10 features to **18 features (D6)** improved **frame accuracy by +9.33 percentage points** (`61.38% -> 70.71%`), **clip-majority accuracy by +18.75 points** (`56.25% -> 75.00%`), **weighted F1 by +0.0902**, and reduced ambient misalerts by **-7.21 points**, while adding only `+224 bytes` (`14` nodes) and preserving `100%` C++/Python/Java exactness.
- **Saabas Global Top Drivers on ESC-50:** `spectral_flatness` (`0.22254`), `subband_1_ratio` `<250 Hz` (`0.21444`), `subband_6_ratio` `>=4 kHz` (`0.14262`).

### 4.2 MIMII `0 dB` Unsupervised Anomaly Detection (`fan`, `pump`, `slider`, `valve`)

*Protocol:* Disjoint normal ID fit (`id_00` / `id_02`) -> evaluate on held-out disjoint normal & abnormal clips:

| Machine / Aggregate | Baseline FAR (Mean/Std Z>=3) | Enhanced FAR (MAD + 6-Band + 3-of-5) | FAR Change | Baseline F1 | Enhanced F1 | Baseline AUC | Enhanced AUC |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `fan` | 1.04% | **0.00%** | **-100.00%** | 0.0011 | **0.2834** | 0.8750 | **0.9583** |
| `pump` | 8.97% | **1.68%** | **-81.27%** | 0.2874 | **0.4496** | 0.7917 | 0.7500 |
| `slider` | 12.90% | **6.65%** | **-48.45%** | 0.0461 | **0.4962** | 0.4583 | **0.8333** |
| `valve` | **2.72%** | 7.05% | +159.19% *(Limitation)* | 0.0481 | **0.3169** | 0.2917 | **0.5000** |
| **Overall MIMII Aggregate** | **6.41%** | **3.85%** | **-40.00%** | **0.1042** | **0.3920** | **0.6172** | **0.7370** |

*Summary Impact:* Across all 4 industrial machine types, overall **False Alarm Rate dropped by 40.00%** (`6.41% -> 3.85%`), **Abnormal Recall rose 4.36x** (`5.73% -> 25.00%`), **Precision jumped from `57.28%` to `90.70%`**, **F1 increased 3.76x** (`0.1042 -> 0.3920`), and **Clip ROC-AUC rose +0.1198** (`0.6172 -> 0.7370`).

### 4.3 Adaptive Baseline Poisoning Resistance (`MIMII fan id_00`, 40 Abnormal Frames)

| Baseline Update Strategy | Initial Normal RMS | Final Normal RMS After 40 Abnormal Frames | Drift (%) | Anomalous Updates Blocked |
| :--- | :---: | :---: | :---: | :---: |
| **Unguarded EWMA** | `0.00632` | `0.00946` | **+49.70%** *(Poisoned)* | 0 / 40 |
| **Safeguarded Gate + Clean Streak** | `0.00632` | **`0.00632`** | **0.00%** *(Immune)* | **35 / 40 blocked** |

### 4.4 ESP32 Resource Footprint, Wireless Payload & Continual Learning Feasibility

- **Compiled ESP32 Firmware (`FeatureIQ_ESP32.ino` via `arduino-cli`):** `1,029,863 bytes` flash (`78%` of 1,310,720 B app partition) and `60,148 bytes` global DRAM (`18%` of 327,680 B, leaving `267,532 bytes` free for stack/Wi-Fi/I2S DMA).
- **Wireless Payload Compression Evaluation:**
  - Full raw+DSP FIQ1 TCP JSON frame: `1,221 bytes` -> **`305.25 kbps`** at `31.25 FPS`.
  - Summary-only mode (suppressing raw 512-sample float array when local edge classification + DSP suffice): `184 bytes` -> **`46.00 kbps`** (**`84.93%` bandwidth reduction**).
- **Continual Learning Feasibility Assessment on ESP32:**
  - Backpropagation-based neural network continual learning on ESP32 (`320 KB` DRAM, `~60 KB` already consumed by Wi-Fi/BLE/I2S/FreeRTOS) risks heap fragmentation, OOM crashes during OTA/Wi-Fi spikes, and non-deterministic catastrophic forgetting.
  - Conversely, our **Online Centroid Prototype / Safeguarded Nearest-Class-Mean updater** requires only **`432 bytes` SRAM** (`4 classes x 18 floats x 4 bytes` centroids + running counts/norms), runs with O(72) MAC operations (`<1 us`), never destabilizes flash, and achieved `77.04%` frame accuracy / `84.38%` clip accuracy in offline evaluation—making low-SRAM centroid gating the only practical continual adaptation strategy within ESP32 bounds (paired with NVS write-wear mitigation if persisted across boots).

---

## 5. Honest Remaining Limitations

1. **Impulsive Valve Clicks (`valve` FAR Trade-off):** Because normal `valve` operation itself emits sparse short solenoid transients, tightening `subBandDist > 2.75` increased normal valve FAR (`2.72% -> 7.05%`) even though valve F1 improved (`0.0481 -> 0.3169`) and AUC improved (`0.2917 -> 0.5000`). Machine-specific `valve` calibration would need longer rhythmic inter-click cadence descriptors rather than purely stationary 32 ms frame spectra.
2. **Physical ESP32 Hardware Bench Execution Pending:** No physical ESP32 devkit is attached on `/dev/ttyACM*` in this environment. Compilation (`arduino-cli`), `4630/4630` parity, C++ DSP cross-language accuracy, and simulated Wi-Fi TCP/UDP discovery & buzzer suppression are verified; real over-the-air RSSI jitter, room reverberation, and GPIO 27 buzzer spl acoustics require bench attachment.
3. **Uncalibrated Normalized Units Only:** All amplitudes (`RMS`, `Peak`) remain normalized `-1.0..+1.0` units without an acoustic SPL pistonphone calibrator or triaxial accelerometer calibration constant; decibels (`dB SPL`) and diagnostic fault guarantees are explicitly excluded.
4. **Java Edge Model Parity Scope:** Java uses the verified `Enhanced_Tree_D6_18Feat` (`70.71%`) rather than the `8xD6` Random Forest (`75.16%`) so that 100% deterministic C++/Python/Java frame parity holds identically between ESP32 C++ (`edge_ai_model.h`) and Java (`WaveformClassifier`).

---

## 6. Reproducibility & Verification Commands

```bash
# 1. Re-run identical ESC-50 + MIMII research benchmark & generate JSON artifact
/home/nikhil/FeatureIQ/edge-ai/.venv/bin/python -u /home/nikhil/FeatureIQ/edge-ai/benchmark_research.py

# 2. Verify 4630/4630 Python <-> C++ tree parity & DSP math
/home/nikhil/FeatureIQ/scripts/test.sh

# 3. Verify 3-container Docker deployment + 9 MySQL tables (host port 3307)
docker compose -f /home/nikhil/FeatureIQ/docker-compose.yml ps
```
