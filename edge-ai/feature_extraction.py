"""
Shared waveform feature extraction for FeatureIQ Python ML pipelines.
Matches the Java WaveformProcessor / FastFourierTransform and ESP32 C++ firmware formulas identically.
"""

from typing import Dict, List, Tuple
import numpy as np

FEATURE_NAMES: List[str] = [
    "rms_amplitude",
    "peak_amplitude",
    "std_deviation",
    "zero_crossing_rate",
    "crest_factor",
    "dominant_frequency_hz",
    "spectral_centroid_hz",
    "spectral_bandwidth_hz",
    "band_energy_low_ratio",
    "band_energy_high_ratio",
]

ENHANCED_FEATURE_NAMES: List[str] = FEATURE_NAMES + [
    "subband_1_ratio",
    "subband_2_ratio",
    "subband_3_ratio",
    "subband_4_ratio",
    "subband_5_ratio",
    "subband_6_ratio",
    "spectral_flatness",
    "spectral_rolloff_hz",
]


def _compute_all(samples: np.ndarray, sample_rate_hz: float) -> Tuple[np.ndarray, np.ndarray, Dict[str, float]]:
    x = np.asarray(samples, dtype=np.float64)
    n = x.shape[0]
    if n < 4:
        raise ValueError("Frame must contain at least 4 samples")

    mean = float(np.mean(x))
    rms = float(np.sqrt(np.mean(x * x)))
    peak = float(np.max(np.abs(x)))
    variance = float(np.mean((x - mean) ** 2))
    std_dev = float(np.sqrt(variance))

    centered = x - mean
    prev_neg = centered[:-1] < 0.0
    curr_neg = centered[1:] < 0.0
    crossings = int(np.sum(prev_neg != curr_neg))
    zcr = float(crossings / (n - 1)) if n > 1 else 0.0
    crest_factor = float(peak / rms) if rms > 1e-12 else 0.0

    # FFT with periodic Hann window matching Java FastFourierTransform
    fft_size = 1 << (n - 1).bit_length()
    hann = 0.5 * (1.0 - np.cos(2.0 * np.pi * np.arange(n) / n))
    window_sum = float(np.sum(hann)) or 1.0

    padded = np.zeros(fft_size, dtype=np.float64)
    padded[:n] = centered * hann
    spec = np.fft.rfft(padded)
    num_bins = fft_size // 2
    freqs = np.arange(num_bins, dtype=np.float64) * (sample_rate_hz / fft_size)
    raw_mag = np.abs(spec[:num_bins])
    mags = np.empty(num_bins, dtype=np.float64)
    mags[0] = raw_mag[0] / window_sum
    mags[1:] = 2.0 * raw_mag[1:] / window_sum

    pos_freqs = freqs[1:]
    pos_mags = mags[1:]
    dom_idx = int(np.argmax(pos_mags))
    dominant_freq = float(pos_freqs[dom_idx])
    dominant_mag = float(pos_mags[dom_idx])

    mag_sum = float(np.sum(pos_mags))
    centroid = float(np.sum(pos_freqs * pos_mags) / mag_sum) if mag_sum > 1e-12 else 0.0
    bandwidth = (
        float(np.sqrt(np.sum(((pos_freqs - centroid) ** 2) * pos_mags) / mag_sum))
        if mag_sum > 1e-12
        else 0.0
    )

    nyquist = sample_rate_hz * 0.5
    low_cutoff = 500.0 if sample_rate_hz >= 1000.0 else nyquist * 0.10
    mid_cutoff = 2000.0 if sample_rate_hz >= 1000.0 else nyquist * 0.40

    bin_energy = pos_mags * pos_mags
    total_energy = float(np.sum(bin_energy))
    low_energy = float(np.sum(bin_energy[pos_freqs < low_cutoff]))
    mid_energy = float(np.sum(bin_energy[(pos_freqs >= low_cutoff) & (pos_freqs < mid_cutoff)]))
    high_energy = float(np.sum(bin_energy[pos_freqs >= mid_cutoff]))

    low_ratio = low_energy / total_energy if total_energy > 1e-12 else 0.0
    mid_ratio = mid_energy / total_energy if total_energy > 1e-12 else 0.0
    high_ratio = high_energy / total_energy if total_energy > 1e-12 else 0.0

    # 6 perceptual octave-aligned sub-band energy ratios
    if sample_rate_hz >= 1000.0:
        edges = [0.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, float("inf")]
    else:
        edges = [0.0, nyquist * 0.03125, nyquist * 0.0625, nyquist * 0.125, nyquist * 0.25, nyquist * 0.50, float("inf")]
    subbands = []
    for i in range(6):
        mask = (pos_freqs >= edges[i]) & (pos_freqs < edges[i + 1])
        e = float(np.sum(bin_energy[mask]))
        subbands.append(e / total_energy if total_energy > 1e-12 else 0.0)

    # Spectral Flatness (Wiener entropy): geometric mean / arithmetic mean of magnitudes
    if mag_sum > 1e-12:
        safe_mags = np.maximum(pos_mags, 1e-12)
        geom_mean = float(np.exp(np.mean(np.log(safe_mags))))
        arith_mean = mag_sum / len(pos_mags)
        flatness = float(min(1.0, max(0.0, geom_mean / arith_mean)))
    else:
        flatness = 0.0

    # Spectral Rolloff (85% cumulative spectral energy threshold)
    rolloff_hz = 0.0
    if total_energy > 1e-12:
        target = 0.85 * total_energy
        cum = np.cumsum(bin_energy)
        idx = int(np.searchsorted(cum, target))
        idx = min(idx, len(pos_freqs) - 1)
        rolloff_hz = float(pos_freqs[idx])

    base_vec = np.array(
        [
            rms,
            peak,
            std_dev,
            zcr,
            crest_factor,
            dominant_freq,
            centroid,
            bandwidth,
            low_ratio,
            high_ratio,
        ],
        dtype=np.float64,
    )
    enh_vec = np.array(
        list(base_vec) + subbands + [flatness, rolloff_hz],
        dtype=np.float64,
    )
    details = {
        "mean": mean,
        "rms_amplitude": rms,
        "peak_amplitude": peak,
        "variance": variance,
        "std_deviation": std_dev,
        "zero_crossing_rate": zcr,
        "crest_factor": crest_factor,
        "dominant_frequency_hz": dominant_freq,
        "dominant_magnitude": dominant_mag,
        "spectral_centroid_hz": centroid,
        "spectral_bandwidth_hz": bandwidth,
        "spectral_energy": total_energy,
        "band_energy_low_ratio": low_ratio,
        "band_energy_mid_ratio": mid_ratio,
        "band_energy_high_ratio": high_ratio,
        "subband_1_ratio": subbands[0],
        "subband_2_ratio": subbands[1],
        "subband_3_ratio": subbands[2],
        "subband_4_ratio": subbands[3],
        "subband_5_ratio": subbands[4],
        "subband_6_ratio": subbands[5],
        "spectral_flatness": flatness,
        "spectral_rolloff_hz": rolloff_hz,
    }
    return base_vec, enh_vec, details


def extract_frame_features(samples: np.ndarray, sample_rate_hz: float) -> Tuple[np.ndarray, Dict[str, float]]:
    """Extract the standardized 10-element baseline feature vector plus full diagnostic metrics."""
    base_vec, _, details = _compute_all(samples, sample_rate_hz)
    return base_vec, details


def extract_enhanced_frame_features(samples: np.ndarray, sample_rate_hz: float) -> Tuple[np.ndarray, Dict[str, float]]:
    """Extract the enhanced 18-element research feature vector (6 octave sub-bands + flatness + rolloff)."""
    _, enh_vec, details = _compute_all(samples, sample_rate_hz)
    return enh_vec, details
