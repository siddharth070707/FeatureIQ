package com.featureiq.dsp;

import com.featureiq.model.FrequencySpectrum;

import java.util.Arrays;

/**
 * Pure-Java Radix-2 Cooley-Tukey Fast Fourier Transform and spectral analyzer.
 */
public final class FastFourierTransform {

    private FastFourierTransform() {
    }

    /**
     * Computes in-place radix-2 Cooley-Tukey FFT on complex arrays of power-of-two length.
     */
    public static void fft(double[] real, double[] imag) {
        int n = real.length;
        if (n == 0 || (n & (n - 1)) != 0 || imag.length != n) {
            throw new IllegalArgumentException("FFT length must be a positive power of two");
        }

        // Bit-reversal permutation
        int shift = 1 + Integer.numberOfLeadingZeros(n);
        for (int k = 0; k < n; k++) {
            int j = Integer.reverse(k) >>> shift;
            if (j > k) {
                double tempR = real[j];
                double tempI = imag[j];
                real[j] = real[k];
                imag[j] = imag[k];
                real[k] = tempR;
                imag[k] = tempI;
            }
        }

        // Butterfly stages
        for (int size = 2; size <= n; size <<= 1) {
            int halfSize = size >>> 1;
            double angleStep = -2.0 * Math.PI / size;
            for (int start = 0; start < n; start += size) {
                for (int k = 0; k < halfSize; k++) {
                    double angle = angleStep * k;
                    double wr = Math.cos(angle);
                    double wi = Math.sin(angle);
                    int evenIdx = start + k;
                    int oddIdx = evenIdx + halfSize;
                    double tr = wr * real[oddIdx] - wi * imag[oddIdx];
                    double ti = wr * imag[oddIdx] + wi * real[oddIdx];
                    real[oddIdx] = real[evenIdx] - tr;
                    imag[oddIdx] = imag[evenIdx] - ti;
                    real[evenIdx] += tr;
                    imag[evenIdx] += ti;
                }
            }
        }
    }

    /**
     * Computes a one-sided Hann-windowed magnitude spectrum and derived spectral features.
     */
    public static FrequencySpectrum analyzeSpectrum(double[] samples, double sampleRateHz) {
        if (samples == null || samples.length < 4) {
            throw new IllegalArgumentException("At least 4 samples are required for spectrum analysis");
        }
        int fftSize = nextPowerOfTwo(samples.length);
        double[] real = new double[fftSize];
        double[] imag = new double[fftSize];

        // Remove DC mean before windowing to prevent DC leakage into low bins
        double mean = 0.0;
        for (double s : samples) {
            mean += s;
        }
        mean /= samples.length;

        double windowSum = 0.0;
        for (int i = 0; i < samples.length; i++) {
            double hann = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / samples.length));
            real[i] = (samples[i] - mean) * hann;
            windowSum += hann;
        }
        if (windowSum <= 0.0) {
            windowSum = 1.0;
        }

        fft(real, imag);

        int numBins = fftSize / 2;
        double[] frequencies = new double[numBins];
        double[] magnitudes = new double[numBins];
        double freqStep = sampleRateHz / fftSize;

        double dominantFreq = 0.0;
        double dominantMag = 0.0;
        double magSum = 0.0;
        double weightedFreqSum = 0.0;
        double totalEnergy = 0.0;
        double lowEnergy = 0.0;
        double midEnergy = 0.0;
        double highEnergy = 0.0;

        double nyquist = sampleRateHz * 0.5;
        double lowCutoff = sampleRateHz >= 1000.0 ? 500.0 : nyquist * 0.10;
        double midCutoff = sampleRateHz >= 1000.0 ? 2000.0 : nyquist * 0.40;
        double[] subBandEdges = sampleRateHz >= 1000.0
                ? new double[]{0.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, Double.POSITIVE_INFINITY}
                : new double[]{0.0, nyquist * 0.03125, nyquist * 0.0625, nyquist * 0.125,
                        nyquist * 0.25, nyquist * 0.50, Double.POSITIVE_INFINITY};
        double[] subBandEnergies = new double[6];

        for (int k = 0; k < numBins; k++) {
            frequencies[k] = k * freqStep;
            double rawMag = Math.hypot(real[k], imag[k]);
            double scaledMag = (k == 0) ? (rawMag / windowSum) : (2.0 * rawMag / windowSum);
            magnitudes[k] = scaledMag;

            if (k >= 1) {
                if (scaledMag > dominantMag) {
                    dominantMag = scaledMag;
                    dominantFreq = frequencies[k];
                }
                magSum += scaledMag;
                weightedFreqSum += frequencies[k] * scaledMag;

                double binEnergy = scaledMag * scaledMag;
                totalEnergy += binEnergy;
                if (frequencies[k] < lowCutoff) {
                    lowEnergy += binEnergy;
                } else if (frequencies[k] < midCutoff) {
                    midEnergy += binEnergy;
                } else {
                    highEnergy += binEnergy;
                }
                for (int b = 0; b < 6; b++) {
                    if (frequencies[k] >= subBandEdges[b] && frequencies[k] < subBandEdges[b + 1]) {
                        subBandEnergies[b] += binEnergy;
                        break;
                    }
                }
            }
        }

        double centroid = magSum > 1e-12 ? (weightedFreqSum / magSum) : 0.0;
        double varianceFreqSum = 0.0;
        double logMagSum = 0.0;
        int posBins = Math.max(1, numBins - 1);
        if (magSum > 1e-12) {
            for (int k = 1; k < numBins; k++) {
                double diff = frequencies[k] - centroid;
                varianceFreqSum += diff * diff * magnitudes[k];
                logMagSum += Math.log(Math.max(magnitudes[k], 1e-12));
            }
        }
        double bandwidth = magSum > 1e-12 ? Math.sqrt(varianceFreqSum / magSum) : 0.0;
        double flatness = 0.0;
        if (magSum > 1e-12) {
            double geomMean = Math.exp(logMagSum / posBins);
            double arithMean = magSum / posBins;
            flatness = Math.min(1.0, Math.max(0.0, geomMean / arithMean));
        }

        double rolloffHz = 0.0;
        if (totalEnergy > 1e-12) {
            double target = 0.85 * totalEnergy;
            double cumEnergy = 0.0;
            for (int k = 1; k < numBins; k++) {
                cumEnergy += magnitudes[k] * magnitudes[k];
                if (cumEnergy >= target) {
                    rolloffHz = frequencies[k];
                    break;
                }
            }
            if (rolloffHz == 0.0) {
                rolloffHz = frequencies[numBins - 1];
            }
        }

        double lowRatio = totalEnergy > 1e-12 ? (lowEnergy / totalEnergy) : 0.0;
        double midRatio = totalEnergy > 1e-12 ? (midEnergy / totalEnergy) : 0.0;
        double highRatio = totalEnergy > 1e-12 ? (highEnergy / totalEnergy) : 0.0;
        double[] subBandRatios = new double[6];
        for (int b = 0; b < 6; b++) {
            subBandRatios[b] = totalEnergy > 1e-12 ? (subBandEnergies[b] / totalEnergy) : 0.0;
        }

        return new FrequencySpectrum(
                sampleRateHz,
                fftSize,
                frequencies,
                magnitudes,
                dominantFreq,
                dominantMag,
                centroid,
                bandwidth,
                totalEnergy,
                lowRatio,
                midRatio,
                highRatio,
                subBandRatios,
                flatness,
                rolloffHz
        );
    }

    public static int nextPowerOfTwo(int n) {
        int p = 1;
        while (p < n) {
            p <<= 1;
        }
        return p;
    }

    public static double[] generateSineWave(double amplitude, double freqHz, double sampleRateHz, int numSamples) {
        double[] out = new double[numSamples];
        for (int i = 0; i < numSamples; i++) {
            out[i] = amplitude * Math.sin(2.0 * Math.PI * freqHz * i / sampleRateHz);
        }
        return Arrays.copyOf(out, out.length);
    }
}
