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

## 3. Model Architecture & Shared Feature Vector

Both pipelines use a `scikit-learn` `DecisionTreeClassifier` (`class_weight="balanced"`, `random_state=42`) trained on 10 deterministic time-domain and Hann-windowed FFT features identical across Python, Java, and ESP32 C++:
1. `rms_amplitude`
2. `peak_amplitude`
3. `std_deviation`
4. `zero_crossing_rate`
5. `crest_factor`
6. `dominant_frequency_hz`
7. `spectral_centroid_hz`
8. `spectral_bandwidth_hz`
9. `band_energy_low_ratio`
10. `band_energy_high_ratio`

## 4. Genuine Held-Out Evaluation Results

### Acoustic Decision Tree (`AcousticDecisionTree_ESC50_v1`, depth=6, 46 leaves)
- **Train Frames**: `7,151` (folds 1–3) | **Test Frames**: `4,630` (folds 4–5)
- **Frame-Level Accuracy**: `61.38%` (`0.6138`)
- **Weighted Precision / Recall / F1**: `0.6388` / `0.6138` / `0.6184`
- **Clip-Level Majority-Vote Accuracy**: `56.25%`
- **Per-Class F1**: `TONAL_ALARM` (`0.750`, precision `0.898`), `IMPULSIVE_EVENT` (`0.628`), `AMBIENT_NOISE` (`0.587`), `MACHINERY_HUM` (`0.500`).

### Seismic Decision Tree (`SeismicDecisionTree_EarthScope_v1`, depth=5, 10 leaves)
- **Train Frames**: `249` | **Test Frames**: `313`
- **Frame-Level Accuracy**: `54.31%` (`0.5431`)
- **Weighted Precision / Recall / F1**: `0.5801` / `0.5431` / `0.5180`
- **Per-Class F1**: `QUIET_BACKGROUND` (`0.645`, recall `0.975`), `SURFACE_WAVE_CODA` (`0.514`), `SEISMIC_BODY_ARRIVAL` (`0.412`).

## 5. Model Limitations
- Single `32 ms` (`512`-sample) acoustic frames cannot capture multi-second temporal rhythm (e.g., intermittent clapping pauses resemble ambient noise or low-energy machinery).
- Teleseismic station windows at large epicentral distances contain quiet inter-arrival pauses that resemble `QUIET_BACKGROUND` at single-window granularity.
- Per-trace normalization removes absolute ground velocity (`m/s`) units unless station instrument response (`SEED RESP`) deconvolution is applied.
