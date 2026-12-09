package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;

/**
 * Serializable frequency-domain spectrum produced by the FeatureIQ FFT engine.
 */
public class FrequencySpectrum implements Serializable {
    @Serial
    private static final long serialVersionUID = 2L;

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
    private final double[] subBandEnergyRatios;
    private final double spectralFlatness;
    private final double spectralRolloffHz;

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
        this(sampleRateHz, fftSize, frequenciesHz, magnitudes, dominantFrequencyHz, dominantMagnitude,
                spectralCentroidHz, spectralBandwidthHz, spectralEnergy, bandEnergyLowRatio,
                bandEnergyMidRatio, bandEnergyHighRatio,
                new double[]{bandEnergyLowRatio * 0.5, bandEnergyLowRatio * 0.5,
                        bandEnergyMidRatio * 0.5, bandEnergyMidRatio * 0.5,
                        bandEnergyHighRatio * 0.5, bandEnergyHighRatio * 0.5},
                0.0, 0.0);
    }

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
            double bandEnergyHighRatio,
            double[] subBandEnergyRatios,
            double spectralFlatness,
            double spectralRolloffHz) {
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
        this.subBandEnergyRatios = subBandEnergyRatios == null
                ? new double[6]
                : Arrays.copyOf(subBandEnergyRatios, 6);
        this.spectralFlatness = spectralFlatness;
        this.spectralRolloffHz = spectralRolloffHz;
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

    public double[] getSubBandEnergyRatios() {
        return Arrays.copyOf(subBandEnergyRatios, subBandEnergyRatios.length);
    }

    public double getSpectralFlatness() {
        return spectralFlatness;
    }

    public double getSpectralRolloffHz() {
        return spectralRolloffHz;
    }
}
