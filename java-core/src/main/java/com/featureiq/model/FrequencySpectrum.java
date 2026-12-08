package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;

/**
 * Serializable frequency-domain spectrum produced by the FeatureIQ FFT engine.
 */
public class FrequencySpectrum implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final double sampleRateHz;
    private final int fftSize;
    private final double[] frequenciesHz;
    private final double[] magnitudes;
    private final double dominantFrequencyHz;
    private final double dominantMagnitude;
    private final double spectralCentroidHz;
    private final double spectralBandwidthHz;
    private final double spectralEnergy;
    private final double bandEnergyLowRatio;
    private final double bandEnergyMidRatio;
    private final double bandEnergyHighRatio;

    public FrequencySpectrum(
            double sampleRateHz,
            int fftSize,
            double[] frequenciesHz,
            double[] magnitudes,
            double dominantFrequencyHz,
            double dominantMagnitude,
            double spectralCentroidHz,
            double spectralBandwidthHz,
            double spectralEnergy,
            double bandEnergyLowRatio,
            double bandEnergyMidRatio,
            double bandEnergyHighRatio) {
        this.sampleRateHz = sampleRateHz;
        this.fftSize = fftSize;
        this.frequenciesHz = Arrays.copyOf(frequenciesHz, frequenciesHz.length);
        this.magnitudes = Arrays.copyOf(magnitudes, magnitudes.length);
        this.dominantFrequencyHz = dominantFrequencyHz;
        this.dominantMagnitude = dominantMagnitude;
        this.spectralCentroidHz = spectralCentroidHz;
        this.spectralBandwidthHz = spectralBandwidthHz;
        this.spectralEnergy = spectralEnergy;
        this.bandEnergyLowRatio = bandEnergyLowRatio;
        this.bandEnergyMidRatio = bandEnergyMidRatio;
        this.bandEnergyHighRatio = bandEnergyHighRatio;
    }

    public double getSampleRateHz() {
        return sampleRateHz;
    }

    public int getFftSize() {
        return fftSize;
    }

    public double[] getFrequenciesHz() {
        return Arrays.copyOf(frequenciesHz, frequenciesHz.length);
    }

    public double[] getMagnitudes() {
        return Arrays.copyOf(magnitudes, magnitudes.length);
    }

    public double getDominantFrequencyHz() {
        return dominantFrequencyHz;
    }

    public double getDominantMagnitude() {
        return dominantMagnitude;
    }

    public double getSpectralCentroidHz() {
        return spectralCentroidHz;
    }

    public double getSpectralBandwidthHz() {
        return spectralBandwidthHz;
    }

    public double getSpectralEnergy() {
        return spectralEnergy;
    }

    public double getBandEnergyLowRatio() {
        return bandEnergyLowRatio;
    }

    public double getBandEnergyMidRatio() {
        return bandEnergyMidRatio;
    }

    public double getBandEnergyHighRatio() {
        return bandEnergyHighRatio;
    }
}
