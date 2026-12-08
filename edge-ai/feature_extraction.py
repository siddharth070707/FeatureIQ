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


def extract_frame_features(samples: np.ndarray, sample_rate_hz: float) -> Tuple[np.ndarray, Dict[str, float]]:
    """Extract the standardized 10-element feature vector plus full diagnostic metrics."""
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
    # Match Java: (curr >= 0 and prev < 0) or (curr < 0 and prev >= 0)
    prev_neg = centered[:-1] < 0.0
    curr_neg = centered[1:] < 0.0
    crossings = int(np.sum(prev_neg != curr_neg))
    zcr = float(crossings / (n - 1)) if n > 1 else 0.0
    crest_factor = float(peak / rms) if rms > 1e-12 else 0.0

    # FFT with periodic Hann window matching Java: 0.5 * (1 - cos(2*pi*i/N))
    fft_size = 1 << (n - 1).bit_length()
    hann = 0.5 * (1.0 - np.cos(2.0 * np.pi * np.arange(n) / n))
    window_sum = float(np.sum(hann))
    if window_sum <= 0.0:
        window_sum = 1.0

    padded = np.zeros(fft_size, dtype=np.float64)
    padded[:n] = centered * hann
    spec = np.fft.rfft(padded)
    # Keep bins 0 .. fft_size/2 - 1 to match Java FastFourierTransform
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

    vec = np.array(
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
    }
    return vec, details
