#ifndef FEATUREIQ_FEATURE_EXTRACTOR_H
#define FEATUREIQ_FEATURE_EXTRACTOR_H

#include <math.h>
#include <stdint.h>

#define FIQ_FRAME_SIZE 512
#define FIQ_SAMPLE_RATE_HZ 16000.0f

typedef struct {
    float mean;
    float rms;
    float peak;
    float variance;
    float std_dev;
    float zcr;
    float crest;
    float dom_freq;
    float dom_mag;
    float centroid;
    float bandwidth;
    float e_low_ratio;
    float e_high_ratio;
    float ml_features[10];
} FiqFeatureSummary;

static inline void fiq_fft_512(float* real, float* imag) {
    const int n = FIQ_FRAME_SIZE;
    int j = 0;
    for (int i = 0; i < n; i++) {
        if (i < j) {
            float tr = real[i];
            float ti = imag[i];
            real[i] = real[j];
            imag[i] = imag[j];
            real[j] = tr;
            imag[j] = ti;
        }
        int bit = n >> 1;
        while (bit > 0 && (j & bit)) {
            j ^= bit;
            bit >>= 1;
        }
        j |= bit;
    }

    for (int size = 2; size <= n; size <<= 1) {
        int half = size >> 1;
        float angle_step = -2.0f * (float)M_PI / (float)size;
        for (int start = 0; start < n; start += size) {
            for (int k = 0; k < half; k++) {
                float angle = angle_step * (float)k;
                float wr = cosf(angle);
                float wi = sinf(angle);
                int even_idx = start + k;
                int odd_idx = even_idx + half;
                float tr = wr * real[odd_idx] - wi * imag[odd_idx];
                float ti = wr * imag[odd_idx] + wi * real[odd_idx];
                real[odd_idx] = real[even_idx] - tr;
                imag[odd_idx] = imag[even_idx] - ti;
                real[even_idx] += tr;
                imag[even_idx] += ti;
            }
        }
    }
}

static inline void fiq_extract_features(const float* samples, FiqFeatureSummary* out) {
    const int n = FIQ_FRAME_SIZE;
    static float fft_real[FIQ_FRAME_SIZE];
    static float fft_imag[FIQ_FRAME_SIZE];
    static float mags[FIQ_FRAME_SIZE / 2];

    float sum = 0.0f;
    float sum_sq = 0.0f;
    float peak = 0.0f;
    for (int i = 0; i < n; i++) {
        float x = samples[i];
        sum += x;
        sum_sq += x * x;
        float ax = fabsf(x);
        if (ax > peak) {
            peak = ax;
        }
    }

    float mean = sum / (float)n;
    float rms = sqrtf(sum_sq / (float)n);

    float var_sum = 0.0f;
    int crossings = 0;
    float prev_c = samples[0] - mean;
    for (int i = 0; i < n; i++) {
        float c = samples[i] - mean;
        var_sum += c * c;
        if (i > 0) {
            if ((c >= 0.0f && prev_c < 0.0f) || (c < 0.0f && prev_c >= 0.0f)) {
                crossings++;
            }
            prev_c = c;
        }
    }

    float variance = var_sum / (float)n;
    float std_dev = sqrtf(variance);
    float zcr = (float)crossings / (float)(n - 1);
    float crest = (rms > 1e-12f) ? (peak / rms) : 0.0f;

    float window_sum = 0.0f;
    for (int i = 0; i < n; i++) {
        float hann = 0.5f * (1.0f - cosf(2.0f * (float)M_PI * (float)i / (float)n));
        fft_real[i] = (samples[i] - mean) * hann;
        fft_imag[i] = 0.0f;
        window_sum += hann;
    }
    if (window_sum <= 0.0f) {
        window_sum = 1.0f;
    }

    fiq_fft_512(fft_real, fft_imag);

    const int num_bins = n / 2;
    const float freq_step = FIQ_SAMPLE_RATE_HZ / (float)n;

    float dom_freq = 0.0f;
    float dom_mag = 0.0f;
    float mag_sum = 0.0f;
    float weighted_freq = 0.0f;
    float total_energy = 0.0f;
    float low_energy = 0.0f;
    float high_energy = 0.0f;

    for (int k = 0; k < num_bins; k++) {
        float raw = hypotf(fft_real[k], fft_imag[k]);
        float m = (k == 0) ? (raw / window_sum) : (2.0f * raw / window_sum);
        mags[k] = m;
        if (k >= 1) {
            float freq = (float)k * freq_step;
            if (m > dom_mag) {
                dom_mag = m;
                dom_freq = freq;
            }
            mag_sum += m;
            weighted_freq += freq * m;
            float e = m * m;
            total_energy += e;
            if (freq < 500.0f) {
                low_energy += e;
            } else if (freq >= 2000.0f) {
                high_energy += e;
            }
        }
    }

    float centroid = (mag_sum > 1e-15f) ? (weighted_freq / mag_sum) : 0.0f;
    float bw_sum = 0.0f;
    if (mag_sum > 1e-15f) {
        for (int k = 1; k < num_bins; k++) {
            float diff = ((float)k * freq_step) - centroid;
            bw_sum += diff * diff * mags[k];
        }
    }
    float bandwidth = (mag_sum > 1e-15f) ? sqrtf(bw_sum / mag_sum) : 0.0f;
    float e_low_ratio = (total_energy > 1e-24f) ? (low_energy / total_energy) : 0.0f;
    float e_high_ratio = (total_energy > 1e-24f) ? (high_energy / total_energy) : 0.0f;

    out->mean = mean;
    out->rms = rms;
    out->peak = peak;
    out->variance = variance;
    out->std_dev = std_dev;
    out->zcr = zcr;
    out->crest = crest;
    out->dom_freq = dom_freq;
    out->dom_mag = dom_mag;
    out->centroid = centroid;
    out->bandwidth = bandwidth;
    out->e_low_ratio = e_low_ratio;
    out->e_high_ratio = e_high_ratio;

    out->ml_features[0] = rms;
    out->ml_features[1] = peak;
    out->ml_features[2] = std_dev;
    out->ml_features[3] = zcr;
    out->ml_features[4] = crest;
    out->ml_features[5] = dom_freq;
    out->ml_features[6] = centroid;
    out->ml_features[7] = bandwidth;
    out->ml_features[8] = e_low_ratio;
    out->ml_features[9] = e_high_ratio;
}

#endif // FEATUREIQ_FEATURE_EXTRACTOR_H
