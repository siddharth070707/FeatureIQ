package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Standardized time-domain, spectral, and segmentation features shared across
 * the Java DSP engine, Python ML pipeline, ESP32 firmware, database, and dashboard.
 */
public class WaveformFeatures implements Serializable {
    @Serial
    private static final long serialVersionUID = 2L;

    public static final String[] ML_FEATURE_NAMES = {
            "rms_amplitude",
            "peak_amplitude",
            "std_deviation",
            "zero_crossing_rate",
            "crest_factor",
            "dominant_frequency_hz",
            "spectral_centroid_hz",
            "spectral_bandwidth_hz",
            "band_energy_low_ratio",
            "band_energy_high_ratio"
    };

    public static final String[] ENHANCED_ML_FEATURE_NAMES = {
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
            "subband_1_ratio",
            "subband_2_ratio",
            "subband_3_ratio",
            "subband_4_ratio",
            "subband_5_ratio",
            "subband_6_ratio",
            "spectral_flatness",
            "spectral_rolloff_hz"
    };

    private final String frameId;
    private final String sessionId;
    private final long timestampMillis;
    private final double sampleRateHz;
    private final int sampleCount;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;

    private final double mean;
    private final double rmsAmplitude;
    private final double peakAmplitude;
    private final double variance;
    private final double stdDeviation;
    private final double zeroCrossingRate;
    private final double crestFactor;

    private final double dominantFrequencyHz;
    private final double dominantMagnitude;
    private final double spectralCentroidHz;
    private final double spectralBandwidthHz;
    private final double spectralEnergy;
    private final double bandEnergyLowRatio;
    private final double bandEnergyMidRatio;
    private final double bandEnergyHighRatio;

    private final int segmentCount;
    private final int activeSegmentCount;
    private final double activeSegmentRatio;
    private final List<SignalSegment> segments;
    private final double[] subBandEnergyRatios;
    private final double spectralFlatness;
    private final double spectralRolloffHz;

    public WaveformFeatures(
            String frameId,
            String sessionId,
            long timestampMillis,
            double sampleRateHz,
            int sampleCount,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double mean,
            double rmsAmplitude,
            double peakAmplitude,
            double variance,
            double stdDeviation,
            double zeroCrossingRate,
            double crestFactor,
            double dominantFrequencyHz,
            double dominantMagnitude,
            double spectralCentroidHz,
            double spectralBandwidthHz,
            double spectralEnergy,
            double bandEnergyLowRatio,
            double bandEnergyMidRatio,
            double bandEnergyHighRatio,
            int segmentCount,
            int activeSegmentCount,
            double activeSegmentRatio,
            List<SignalSegment> segments) {
        this(frameId, sessionId, timestampMillis, sampleRateHz, sampleCount, pipelineType, dataOrigin,
                mean, rmsAmplitude, peakAmplitude, variance, stdDeviation, zeroCrossingRate, crestFactor,
                dominantFrequencyHz, dominantMagnitude, spectralCentroidHz, spectralBandwidthHz, spectralEnergy,
                bandEnergyLowRatio, bandEnergyMidRatio, bandEnergyHighRatio, segmentCount, activeSegmentCount,
                activeSegmentRatio, segments,
                new double[]{bandEnergyLowRatio * 0.5, bandEnergyLowRatio * 0.5,
                        bandEnergyMidRatio * 0.5, bandEnergyMidRatio * 0.5,
                        bandEnergyHighRatio * 0.5, bandEnergyHighRatio * 0.5},
                0.0, 0.0);
    }

    public WaveformFeatures(
            String frameId,
            String sessionId,
            long timestampMillis,
            double sampleRateHz,
            int sampleCount,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double mean,
            double rmsAmplitude,
            double peakAmplitude,
            double variance,
            double stdDeviation,
            double zeroCrossingRate,
            double crestFactor,
            double dominantFrequencyHz,
            double dominantMagnitude,
            double spectralCentroidHz,
            double spectralBandwidthHz,
            double spectralEnergy,
            double bandEnergyLowRatio,
            double bandEnergyMidRatio,
            double bandEnergyHighRatio,
            int segmentCount,
            int activeSegmentCount,
            double activeSegmentRatio,
            List<SignalSegment> segments,
            double[] subBandEnergyRatios,
            double spectralFlatness,
            double spectralRolloffHz) {
        this.frameId = frameId;
        this.sessionId = sessionId;
        this.timestampMillis = timestampMillis;
        this.sampleRateHz = sampleRateHz;
        this.sampleCount = sampleCount;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.mean = mean;
        this.rmsAmplitude = rmsAmplitude;
        this.peakAmplitude = peakAmplitude;
        this.variance = variance;
        this.stdDeviation = stdDeviation;
        this.zeroCrossingRate = zeroCrossingRate;
        this.crestFactor = crestFactor;
        this.dominantFrequencyHz = dominantFrequencyHz;
        this.dominantMagnitude = dominantMagnitude;
        this.spectralCentroidHz = spectralCentroidHz;
        this.spectralBandwidthHz = spectralBandwidthHz;
        this.spectralEnergy = spectralEnergy;
        this.bandEnergyLowRatio = bandEnergyLowRatio;
        this.bandEnergyMidRatio = bandEnergyMidRatio;
        this.bandEnergyHighRatio = bandEnergyHighRatio;
        this.segmentCount = segmentCount;
        this.activeSegmentCount = activeSegmentCount;
        this.activeSegmentRatio = activeSegmentRatio;
        this.segments = segments == null ? List.of() : List.copyOf(segments);
        this.subBandEnergyRatios = subBandEnergyRatios == null
                ? new double[6]
                : Arrays.copyOf(subBandEnergyRatios, 6);
        this.spectralFlatness = spectralFlatness;
        this.spectralRolloffHz = spectralRolloffHz;
    }

    /**
     * Returns the exact 10-element feature vector matching the Python ML pipeline and ESP32 Edge AI model.
     */
    public double[] toFeatureVector() {
        return new double[]{
                rmsAmplitude,
                peakAmplitude,
                stdDeviation,
                zeroCrossingRate,
                crestFactor,
                dominantFrequencyHz,
                spectralCentroidHz,
                spectralBandwidthHz,
                bandEnergyLowRatio,
                bandEnergyHighRatio
        };
    }

    /**
     * Returns the enhanced 18-element research feature vector (6 octave sub-bands + flatness + rolloff).
     */
    public double[] toEnhancedFeatureVector() {
        return new double[]{
                rmsAmplitude,
                peakAmplitude,
                stdDeviation,
                zeroCrossingRate,
                crestFactor,
                dominantFrequencyHz,
                spectralCentroidHz,
                spectralBandwidthHz,
                bandEnergyLowRatio,
                bandEnergyHighRatio,
                subBandEnergyRatios[0],
                subBandEnergyRatios[1],
                subBandEnergyRatios[2],
                subBandEnergyRatios[3],
                subBandEnergyRatios[4],
                subBandEnergyRatios[5],
                spectralFlatness,
                spectralRolloffHz
        };
    }

    public Map<String, Double> toFeatureMap() {
        Map<String, Double> map = new LinkedHashMap<>();
        map.put("mean", mean);
        map.put("rms_amplitude", rmsAmplitude);
        map.put("peak_amplitude", peakAmplitude);
        map.put("variance", variance);
        map.put("std_deviation", stdDeviation);
        map.put("zero_crossing_rate", zeroCrossingRate);
        map.put("crest_factor", crestFactor);
        map.put("dominant_frequency_hz", dominantFrequencyHz);
        map.put("dominant_magnitude", dominantMagnitude);
        map.put("spectral_centroid_hz", spectralCentroidHz);
        map.put("spectral_bandwidth_hz", spectralBandwidthHz);
        map.put("spectral_energy", spectralEnergy);
        map.put("band_energy_low_ratio", bandEnergyLowRatio);
        map.put("band_energy_mid_ratio", bandEnergyMidRatio);
        map.put("band_energy_high_ratio", bandEnergyHighRatio);
        map.put("spectral_flatness", spectralFlatness);
        map.put("spectral_rolloff_hz", spectralRolloffHz);
        for (int i = 0; i < 6; i++) {
            map.put("subband_" + (i + 1) + "_ratio", subBandEnergyRatios[i]);
        }
        map.put("active_segment_ratio", activeSegmentRatio);
        return Collections.unmodifiableMap(map);
    }

    public String getFrameId() { return frameId; }
    public String getSessionId() { return sessionId; }
    public long getTimestampMillis() { return timestampMillis; }
    public double getSampleRateHz() { return sampleRateHz; }
    public int getSampleCount() { return sampleCount; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public double getMean() { return mean; }
    public double getRmsAmplitude() { return rmsAmplitude; }
    public double getPeakAmplitude() { return peakAmplitude; }
    public double getVariance() { return variance; }
    public double getStdDeviation() { return stdDeviation; }
    public double getZeroCrossingRate() { return zeroCrossingRate; }
    public double getCrestFactor() { return crestFactor; }
    public double getDominantFrequencyHz() { return dominantFrequencyHz; }
    public double getDominantMagnitude() { return dominantMagnitude; }
    public double getSpectralCentroidHz() { return spectralCentroidHz; }
    public double getSpectralBandwidthHz() { return spectralBandwidthHz; }
    public double getSpectralEnergy() { return spectralEnergy; }
    public double getBandEnergyLowRatio() { return bandEnergyLowRatio; }
    public double getBandEnergyMidRatio() { return bandEnergyMidRatio; }
    public double getBandEnergyHighRatio() { return bandEnergyHighRatio; }
    public int getSegmentCount() { return segmentCount; }
    public int getActiveSegmentCount() { return activeSegmentCount; }
    public double getActiveSegmentRatio() { return activeSegmentRatio; }
    public List<SignalSegment> getSegments() { return segments; }
    public double[] getSubBandEnergyRatios() { return Arrays.copyOf(subBandEnergyRatios, subBandEnergyRatios.length); }
    public double getSpectralFlatness() { return spectralFlatness; }
    public double getSpectralRolloffHz() { return spectralRolloffHz; }
}
