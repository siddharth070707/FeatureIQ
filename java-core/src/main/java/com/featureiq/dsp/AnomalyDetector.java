package com.featureiq.dsp;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformFeatures;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Detects waveform anomalies using rolling statistical baselines (Welford/window Z-score)
 * combined with pipeline-specific physical guards.
 */
public class AnomalyDetector {

    private static final class PipelineBaseline {
        final Deque<Double> rmsWindow = new ArrayDeque<>();
        final Deque<Double> peakWindow = new ArrayDeque<>();
        final Deque<Double> freqWindow = new ArrayDeque<>();
    }

    private final int baselineWindowSize;
    private final double zScoreThreshold;
    private final Map<PipelineType, PipelineBaseline> baselines = new EnumMap<>(PipelineType.class);

    public AnomalyDetector() {
        this(30, 3.0);
    }

    public AnomalyDetector(int baselineWindowSize, double zScoreThreshold) {
        this.baselineWindowSize = Math.max(5, baselineWindowSize);
        this.zScoreThreshold = zScoreThreshold;
        for (PipelineType type : PipelineType.values()) {
            baselines.put(type, new PipelineBaseline());
        }
    }

    public synchronized List<AnomalyEvent> evaluate(WaveformFeatures features, String deviceId) {
        List<AnomalyEvent> events = new ArrayList<>();
        PipelineBaseline baseline = baselines.get(features.getPipelineType());

        // 1. Amplitude Spike / Energy Burst via rolling RMS Z-score (after warm-up of 8 frames)
        if (baseline.rmsWindow.size() >= 8) {
            Stats rmsStats = computeStats(baseline.rmsWindow);
            double rmsStd = Math.max(rmsStats.stdDev, 0.005);
            double zRms = (features.getRmsAmplitude() - rmsStats.mean) / rmsStd;
            if (zRms > zScoreThreshold) {
                events.add(buildEvent(
                        features,
                        deviceId,
                        zRms > 5.0 ? AnomalyEvent.Severity.CRITICAL : AnomalyEvent.Severity.HIGH,
                        zRms,
                        "ENERGY_BURST",
                        String.format("RMS amplitude %.4f exceeded rolling baseline %.4f (Z=%.2f)",
                                features.getRmsAmplitude(), rmsStats.mean, zRms),
                        features.getRmsAmplitude(),
                        rmsStats.mean + zScoreThreshold * rmsStd
                ));
            }
        }

        // 2. Sudden Impulse / Clipping via crest factor or near-saturation peak
        double clipLimit = features.getPipelineType() == PipelineType.ACOUSTIC ? 0.92 : 0.95;
        if (features.getPeakAmplitude() >= clipLimit) {
            events.add(buildEvent(
                    features,
                    deviceId,
                    AnomalyEvent.Severity.CRITICAL,
                    features.getPeakAmplitude() * 10.0,
                    "AMPLITUDE_SPIKE",
                    String.format("Peak amplitude %.4f reached saturation threshold %.2f",
                            features.getPeakAmplitude(), clipLimit),
                    features.getPeakAmplitude(),
                    clipLimit
            ));
        } else if (features.getCrestFactor() > 7.5 && features.getPeakAmplitude() > 0.15) {
            events.add(buildEvent(
                    features,
                    deviceId,
                    AnomalyEvent.Severity.MEDIUM,
                    features.getCrestFactor(),
                    "SUDDEN_IMPULSE",
                    String.format("High crest factor %.2f indicates sharp impulsive transient",
                            features.getCrestFactor()),
                    features.getCrestFactor(),
                    7.5
            ));
        }

        // 3. Spectral Shift relative to rolling dominant frequency baseline
        if (baseline.freqWindow.size() >= 8 && features.getRmsAmplitude() > 0.02) {
            Stats freqStats = computeStats(baseline.freqWindow);
            double minFreqStd = features.getPipelineType() == PipelineType.ACOUSTIC ? 120.0 : 2.0;
            double freqStd = Math.max(freqStats.stdDev, minFreqStd);
            double zFreq = Math.abs(features.getDominantFrequencyHz() - freqStats.mean) / freqStd;
            if (zFreq > zScoreThreshold + 0.5) {
                events.add(buildEvent(
                        features,
                        deviceId,
                        AnomalyEvent.Severity.MEDIUM,
                        zFreq,
                        "SPECTRAL_SHIFT",
                        String.format("Dominant frequency %.1f Hz shifted from baseline %.1f Hz (Z=%.2f)",
                                features.getDominantFrequencyHz(), freqStats.mean, zFreq),
                        features.getDominantFrequencyHz(),
                        freqStats.mean
                ));
            }
        }

        // Update baseline only when not a critical saturation event so baseline isn't poisoned
        if (features.getPeakAmplitude() < clipLimit) {
            pushBounded(baseline.rmsWindow, features.getRmsAmplitude());
            pushBounded(baseline.peakWindow, features.getPeakAmplitude());
            if (features.getRmsAmplitude() > 0.01) {
                pushBounded(baseline.freqWindow, features.getDominantFrequencyHz());
            }
        }

        return events;
    }

    public synchronized void reset(PipelineType type) {
        PipelineBaseline baseline = baselines.get(type);
        baseline.rmsWindow.clear();
        baseline.peakWindow.clear();
        baseline.freqWindow.clear();
    }

    private void pushBounded(Deque<Double> deque, double value) {
        if (deque.size() >= baselineWindowSize) {
            deque.removeFirst();
        }
        deque.addLast(value);
    }

    private AnomalyEvent buildEvent(
            WaveformFeatures f,
            String deviceId,
            AnomalyEvent.Severity severity,
            double score,
            String type,
            String desc,
            double metricValue,
            double thresholdValue) {
        return new AnomalyEvent(
                UUID.randomUUID().toString(),
                f.getFrameId(),
                f.getSessionId(),
                deviceId,
                f.getPipelineType(),
                f.getDataOrigin(),
                severity,
                score,
                type,
                desc,
                metricValue,
                thresholdValue,
                f.getTimestampMillis()
        );
    }

    private Stats computeStats(Deque<Double> values) {
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double mean = sum / values.size();
        double var = 0.0;
        for (double v : values) {
            double d = v - mean;
            var += d * d;
        }
        return new Stats(mean, Math.sqrt(var / values.size()));
    }

    private record Stats(double mean, double stdDev) {
    }
}
