# FeatureIQ Machine Learning & Edge AI Model Card

## 1. Two Strictly Separated Analysis Pipelines

FeatureIQ maintains two independent ML pipelines so acoustic microphone data is never conflated with ground-motion seismology:

| Pipeline | Sensor / Source | Sample Rate | Frame Size | Classifier Target |
|---|---|---|---|---|
| **Acoustic** | INMP441 I2S Mic / ESC-50 WAVs | `16,000 Hz` | `512` samples (`32 ms`) | `AMBIENT_NOISE`, `IMPULSIVE_EVENT`, `MACHINERY_HUM`, `TONAL_ALARM` |
| **Seismic** | Recorded Seismograms (EarthScope FDSN) | `100 Hz` | `512` samples (`5.12 s`) | `QUIET_BACKGROUND`, `SEISMIC_BODY_ARRIVAL`, `SURFACE_WAVE_CODA` |

> **Important Physical Boundary**: The INMP441 is an acoustic MEMS microphone, **not** a geophone or ground-motion seismometer. FeatureIQ does **not** perform earthquake prediction; the seismic pipeline classifies **recorded** historical seismic waveforms only.

## 2. Dataset Sources & Licenses

1. **Acoustic Dataset — ESC-50 Subset**:
   - Source: [karolpiczak/ESC-50](https://github.com/karolpiczak/ESC-50)
   - License: Creative Commons Attribution-NonCommercial 3.0 (`CC BY-NC 3.0`)
   - Subset used: 80 five-second audio clips (`20` clips per category across `clapping`, `engine`, `siren`, `rain`), resampled to `16 kHz` 16-bit mono PCM WAV.
   - Train/Test Split (Zero Data Leakage): Official ESC-50 folds `1–3` (`7,151` frames) for training; folds `4–5` (`4,630` frames) for testing. No frames from any test clip appear in the training set.

2. **Seismic Dataset — EarthScope / IRIS FDSN Real Station Recordings**:
   - Source: EarthScope Consortium FDSN Dataselect Web Service (`service.earthscope.org`, `IU` Global Seismographic Network `00.HHZ` 100 Hz broadband vertical channels) for USGS-cataloged events (2024-01-01 M7.5 Noto Peninsula, Japan; 2024-04-02 M7.4 Hualien, Taiwan) and quiet pre-event windows.
   - License: Public Domain / Open Data (`CC0` / FDSN open access).
   - Train/Test Split (Zero Data Leakage): Disjoint stations and time windows (`249` training frames, `313` testing frames across `IU.MAJO`, `IU.COR`, `IU.ANMO`, `IU.HRV`).

3. **Industrial Acoustic Benchmark — MIMII `0 dB` Subset (`Zenodo 3384388`, DCASE 2019)**:
   - Source: Purohit et al., *MIMII Dataset*, DOI `10.5281/zenodo.3384388` (downloaded via HTTP Zip64 range script `edge-ai/download_mimii.py`).
   - Subset used: `64` 16 kHz mono WAVs across `fan`, `pump`, `slider`, and `valve` (`24` normal reference fit clips, `16` disjoint normal test clips, `24` abnormal test clips, zero clip/machine-ID leakage), plus 8 bundled replay WAVs in `datasets/mimii/replay/`.

## 3. Model Architecture & Shared 18-Feature Vector

The deployed acoustic model uses a `scikit-learn` `DecisionTreeClassifier` (`max_depth=6`, `class_weight="balanced"`, `random_state=42`) trained on **18 deterministic time/FFT features** (`acoustic_enhanced_tree.json` + C++ `edge_ai_model.h`, `105` nodes, `1,680 B` compact flash), adding 8 research features over the 10-feature baseline (`acoustic_tree.json`):
1–10. Baseline set: `mean`, `rms_amplitude`, `peak_amplitude`, `zero_crossing_rate`, `crest_factor`, `dominant_freq_hz`, `spectral_centroid_hz`, `band_low_ratio`, `band_mid_ratio`, `band_high_ratio` *(matching C++/Java DSP pipeline order)*.
11–16. `subband_1_ratio`..`subband_6_ratio` (`<250, 250–500, 500–1k, 1k–2k, 2k–4k, >=4k Hz`)
17. `spectral_flatness` (Wiener entropy ratio)
18. `spectral_rolloff_hz` (85% cumulative spectral energy frequency)

Both `acoustic_enhanced_tree.json` and `DecisionTreeModel.java` store node class `samples` / `probabilities` so Java performs **exact Saabas root-to-leaf additive path attribution** (`max error 2.22e-16`) per classified frame.

## 4. Genuine Held-Out Evaluation Results

### Acoustic Decision Trees (`ESC-50` Folds 4–5, `4,630` Test Frames)
- **Baseline D6 (10 features, `91` nodes)**: Frame Acc `61.38%`, Clip Maj Acc `56.25%`, Weighted F1 `0.6184`, Ambient Misalert `37.66%`.
- **Deployed Enhanced D6 (18 features, `105` nodes, `acoustic_enhanced_tree.json`)**:
  - **Frame-Level Accuracy**: **`70.71%`** (`0.7071`, `+9.33 pp`)
  - **Clip-Level Majority-Vote Accuracy**: **`75.00%`** (`+18.75 pp`)
  - **Weighted Precision / Recall / F1**: `0.7142` / `0.7071` / **`0.7086`**
  - **Ambient Misalert Rate**: `30.45%` (`-7.21 pp`)
  - **Python ↔ ESP32 C++ Parity**: **`4,630 / 4,630` (`100.00%`)**
- **Comparative Alternatives (`research_benchmark_results.json`)**: Quantized `int16` D8 (`70.35%`, `1,242 B`), Compact Random Forest `8xD6` (`75.16%` frame / `81.25%` clip, `11,680 B`), Online Centroid Continual Prototype (`77.04%` frame / `84.38%` clip, `432 B` SRAM).

### Industrial Unsupervised Anomaly Evaluation (`MIMII 0 dB`, Disjoint Normal Fit)
- **Baseline (`Z >= 3.0` mean/std)**: FAR `6.41%`, Abnormal Recall `5.73%`, Precision `57.28%`, F1 `0.1042`, Clip ROC-AUC `0.6172`.
- **Enhanced (`Median + 1.4826*MAD` + 6-band log-spectral L2 + `3-of-5` persistence + gated adaptation)**: FAR **`3.85%`** (**`-40.00%`**), Abnormal Recall **`25.00%`**, Precision **`90.70%`**, F1 **`0.3920`**, Clip ROC-AUC **`0.7370`** (`+0.1198`).
  - Per-machine FAR change: `fan` `1.04% -> 0.00%`, `pump` `8.97% -> 1.68%`, `slider` `12.90% -> 6.65%`, `valve` `2.72% -> 7.05%` *(documented impulsive click limitation)*.
- **Adaptive Baseline Poisoning (`fan id_00`, 40 abnormal frames)**: Unguarded EWMA RMS drifted **`+49.70%`** vs Safeguarded Gate **`0.00%`** drift (`35/40` anomalous updates blocked).

### Seismic Decision Tree (`SeismicDecisionTree_EarthScope_v1`, depth=5, 10 leaves)
- **Train Frames**: `249` | **Test Frames**: `313`
- **Frame-Level Accuracy**: `54.31%` (`0.5431`)
- **Weighted Precision / Recall / F1**: `0.5801` / `0.5431` / `0.5180`
- **Per-Class F1**: `QUIET_BACKGROUND` (`0.645`, recall `97.53%`), `SURFACE_WAVE_CODA` (`0.514`), `SEISMIC_BODY_ARRIVAL` (`0.412`).

## 5. Model Limitations
- Single `32 ms` (`512`-sample) frames cannot model multi-second cadence (e.g. `valve` solenoid click intervals raise false alarm rate under stationary spectral gating).
- Teleseismic station windows at large epicentral distances contain quiet inter-arrival pauses that resemble `QUIET_BACKGROUND` at single-window granularity.
- Normalized amplitudes lack calibrated acoustic (`dB SPL`) or physical (`m/s`) units without sensor calibration.
