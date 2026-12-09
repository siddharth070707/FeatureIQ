package com.featureiq.dsp;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformFeatures;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Research-enhanced anomaly detector combining:
 * 1. Robust Median + 1.4826*MAD scaling (Leys et al., 2013) + 6-subband standardized spectral distance
 * 2. Safeguarded adaptive baseline learning (multi-feature outlier gating + clean-streak hysteresis)
 *    to prevent sustained anomalies or loud bursts from poisoning the normal baseline
 * 3. M-of-N temporal persistence filtering (2-of-3 frames) to reduce transient false alarms
 *    while preserving instantaneous safety alerts for near-clipping saturation spikes.
 */
public class AnomalyDetector {

    public record GuardDiagnostics(
            int baselineFrames,
            int cleanStreak,
            boolean baselineFrozen,
            long poisoningBlockedCount,
            long suppressedTransientCount,
            double lastCompositeScore
    ) {
    }

    private static final class PipelineBaseline {
        final Deque<Double> rmsWindow = new ArrayDeque<>();
        final Deque<Double> peakWindow = new ArrayDeque<>();
        final Deque<Double> freqWindow = new ArrayDeque<>();
        final Deque<Double> flatnessWindow = new ArrayDeque<>();
        final Deque<double[]> subBandWindow = new ArrayDeque<>();
        final Deque<Boolean> recentCandidateFlags = new ArrayDeque<>();

        double adaptiveRmsEma = 0.0;
        double adaptiveFreqEma = 0.0;
        boolean emaInitialized = false;
        int cleanStreak = 0;
        boolean baselineFrozen = false;
        long poisoningBlockedCount = 0;
        long suppressedTransientCount = 0;
        double lastCompositeScore = 0.0;
    }

    private static final int PERSISTENCE_WINDOW = 5;
    private static final int PERSISTENCE_REQUIRED = 3;
    private static final int CLEAN_STREAK_REQUIRED = 3;
    private static final double ADAPT_GATE_Z = 2.25;
    private static final double EWMA_ALPHA = 0.03;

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
        List<AnomalyEvent> candidateEvents = new ArrayList<>();
        PipelineBaseline baseline = baselines.get(features.getPipelineType());
        double clipLimit = features.getPipelineType() == PipelineType.ACOUSTIC ? 0.92 : 0.95;

        double compositeScore = 0.0;
        boolean criticalImmediate = false;

        // 1. Amplitude Spike / Clipping (instantaneous critical safety trigger)
        if (features.getPeakAmplitude() >= clipLimit) {
            criticalImmediate = true;
            candidateEvents.add(buildEvent(
                    features, deviceId, AnomalyEvent.Severity.CRITICAL,
                    features.getPeakAmplitude() * 10.0, "AMPLITUDE_SPIKE",
                    String.format(Locale.US, "Peak amplitude %.4f reached saturation threshold %.2f",
                            features.getPeakAmplitude(), clipLimit),
                    features.getPeakAmplitude(), clipLimit));
        } else if (features.getCrestFactor() > 7.5 && features.getPeakAmplitude() > 0.15) {
            candidateEvents.add(buildEvent(
                    features, deviceId, AnomalyEvent.Severity.MEDIUM,
                    features.getCrestFactor(), "SUDDEN_IMPULSE",
                    String.format(Locale.US, "High crest factor %.2f indicates sharp impulsive transient",
                            features.getCrestFactor()),
                    features.getCrestFactor(), 7.5));
        }

        // 2. Robust RMS & Log-Subband Standardized Distance after warm-up (8 frames)
        if (baseline.rmsWindow.size() >= 8) {
            double minRmsScale = 0.004;
            RobustStats rmsStats = computeRobustStats(baseline.rmsWindow, minRmsScale);
            double propFloor = Math.max(rmsStats.median * 0.05, 1e-4);
            double effectiveRmsScale = Math.max(rmsStats.madScale, propFloor);
            double zRms = (features.getRmsAmplitude() - rmsStats.median) / effectiveRmsScale;

            double[] curLogBands = toLogBandEnergies(features);
            double subBandDist = computeSubBandDistance(baseline.subBandWindow, curLogBands);
            RobustStats flatStats = computeRobustStats(baseline.flatnessWindow, 0.025);
            double zFlat = Math.abs(features.getSpectralFlatness() - flatStats.median) / flatStats.madScale;

            compositeScore = 0.45 * Math.max(0.0, zRms) + 0.40 * subBandDist + 0.15 * zFlat;

            if (zRms > zScoreThreshold) {
                candidateEvents.add(buildEvent(
                        features, deviceId,
                        zRms > 5.0 ? AnomalyEvent.Severity.CRITICAL : AnomalyEvent.Severity.HIGH,
                        zRms, "ENERGY_BURST",
                        String.format(Locale.US,
                                "RMS %.4f exceeded robust baseline median %.4f (Z=%.2f, bandDist=%.2f)",
                                features.getRmsAmplitude(), rmsStats.median, zRms, subBandDist),
                        features.getRmsAmplitude(), rmsStats.median + zScoreThreshold * effectiveRmsScale));
            } else if (subBandDist > 2.75 && features.getRmsAmplitude() > 0.005) {
                candidateEvents.add(buildEvent(
                        features, deviceId,
                        subBandDist > 4.2 ? AnomalyEvent.Severity.HIGH : AnomalyEvent.Severity.MEDIUM,
                        subBandDist, "SPECTRAL_SUBBAND_DRIFT",
                        String.format(Locale.US,
                                "6-band log-spectral profile shifted from normal reference (standardized L2=%.2f, flatness=%.3f)",
                                subBandDist, features.getSpectralFlatness()),
                        subBandDist, 2.75));
            }
        }

        // 3. Robust Dominant Frequency Shift
        if (baseline.freqWindow.size() >= 8 && features.getRmsAmplitude() > 0.02) {
            double minFreqScale = features.getPipelineType() == PipelineType.ACOUSTIC ? 120.0 : 2.0;
            RobustStats freqStats = computeRobustStats(baseline.freqWindow, minFreqScale);
            double zFreq = Math.abs(features.getDominantFrequencyHz() - freqStats.median) / freqStats.madScale;
            compositeScore = Math.max(compositeScore, zFreq * 0.75);
            if (zFreq > zScoreThreshold + 0.5) {
                candidateEvents.add(buildEvent(
                        features, deviceId, AnomalyEvent.Severity.MEDIUM,
                        zFreq, "SPECTRAL_SHIFT",
                        String.format(Locale.US,
                                "Dominant frequency %.1f Hz shifted from baseline median %.1f Hz (Z=%.2f)",
                                features.getDominantFrequencyHz(), freqStats.median, zFreq),
                        features.getDominantFrequencyHz(), freqStats.median));
            }
        }

        baseline.lastCompositeScore = compositeScore;

        // 4. M-of-N Temporal Persistence Filter for False Alarm Reduction
        boolean hasCandidate = !candidateEvents.isEmpty();
        pushBoundedBoolean(baseline.recentCandidateFlags, hasCandidate);
        int recentPositives = countTrue(baseline.recentCandidateFlags);

        List<AnomalyEvent> emitted = new ArrayList<>();
        if (criticalImmediate) {
            emitted.addAll(candidateEvents);
        } else if (hasCandidate) {
            if (baseline.rmsWindow.size() < 8 || recentPositives >= PERSISTENCE_REQUIRED) {
                emitted.addAll(candidateEvents);
            } else {
                baseline.suppressedTransientCount++;
            }
        }

        // 5. Safeguarded Adaptive Baseline Update: never learn anomalous or elevated-drift frames as normal
        boolean safeToAdapt = !hasCandidate
                && features.getPeakAmplitude() < clipLimit * 0.90
                && (baseline.rmsWindow.size() < 8 || compositeScore < ADAPT_GATE_Z);

        if (safeToAdapt) {
            baseline.cleanStreak++;
            if (baseline.rmsWindow.size() < 8 || baseline.cleanStreak >= CLEAN_STREAK_REQUIRED) {
                baseline.baselineFrozen = false;
                pushBounded(baseline.rmsWindow, features.getRmsAmplitude());
                pushBounded(baseline.peakWindow, features.getPeakAmplitude());
                pushBounded(baseline.flatnessWindow, features.getSpectralFlatness());
                pushBoundedArray(baseline.subBandWindow, toLogBandEnergies(features));
                if (features.getRmsAmplitude() > 0.01) {
                    pushBounded(baseline.freqWindow, features.getDominantFrequencyHz());
                }
                if (!baseline.emaInitialized) {
                    baseline.adaptiveRmsEma = features.getRmsAmplitude();
                    baseline.adaptiveFreqEma = features.getDominantFrequencyHz();
                    baseline.emaInitialized = true;
                } else {
                    baseline.adaptiveRmsEma = (1.0 - EWMA_ALPHA) * baseline.adaptiveRmsEma
                            + EWMA_ALPHA * features.getRmsAmplitude();
                    if (features.getRmsAmplitude() > 0.01) {
                        baseline.adaptiveFreqEma = (1.0 - EWMA_ALPHA) * baseline.adaptiveFreqEma
                                + EWMA_ALPHA * features.getDominantFrequencyHz();
                    }
                }
            }
        } else {
            baseline.cleanStreak = 0;
            baseline.baselineFrozen = true;
            baseline.poisoningBlockedCount++;
        }

        return emitted;
    }

    public synchronized GuardDiagnostics getDiagnostics(PipelineType type) {
        PipelineBaseline b = baselines.get(type);
        return new GuardDiagnostics(
                b.rmsWindow.size(),
                b.cleanStreak,
                b.baselineFrozen,
                b.poisoningBlockedCount,
                b.suppressedTransientCount,
                b.lastCompositeScore
        );
    }

    public synchronized void reset(PipelineType type) {
        PipelineBaseline baseline = baselines.get(type);
        baseline.rmsWindow.clear();
        baseline.peakWindow.clear();
        baseline.freqWindow.clear();
        baseline.flatnessWindow.clear();
        baseline.subBandWindow.clear();
        baseline.recentCandidateFlags.clear();
        baseline.emaInitialized = false;
        baseline.cleanStreak = 0;
        baseline.baselineFrozen = false;
        baseline.poisoningBlockedCount = 0;
        baseline.suppressedTransientCount = 0;
        baseline.lastCompositeScore = 0.0;
    }

    private double[] toLogBandEnergies(WaveformFeatures f) {
        double rmsSq = Math.max(f.getRmsAmplitude() * f.getRmsAmplitude(), 1e-10);
        double[] ratios = f.getSubBandEnergyRatios();
        double[] out = new double[6];
        for (int i = 0; i < 6; i++) {
            out[i] = Math.log10(Math.max(ratios[i], 1e-6) * rmsSq + 1e-10);
        }
        return out;
    }

    private double computeSubBandDistance(Deque<double[]> history, double[] currentLogBands) {
        if (history.isEmpty() || currentLogBands == null || currentLogBands.length < 6) {
            return 0.0;
        }
        int n = history.size();
        double sumSq = 0.0;
        for (int b = 0; b < 6; b++) {
            double[] vals = new double[n];
            int idx = 0;
            for (double[] arr : history) {
                vals[idx++] = arr[b];
            }
            double med = median(vals);
            double mad = mad(vals, med) * 1.4826;
            double scale = Math.max(mad, 0.12);
            double z = (currentLogBands[b] - med) / scale;
            sumSq += z * z;
        }
        return Math.sqrt(sumSq / 6.0);
    }

    private RobustStats computeRobustStats(Deque<Double> values, double minScale) {
        if (values.isEmpty()) {
            return new RobustStats(0.0, minScale);
        }
        double[] arr = new double[values.size()];
        int i = 0;
        for (double v : values) {
            arr[i++] = v;
        }
        double med = median(arr);
        double scaledMad = mad(arr, med) * 1.4826;
        return new RobustStats(med, Math.max(scaledMad, minScale));
    }

    private static double median(double[] data) {
        double[] copy = Arrays.copyOf(data, data.length);
        Arrays.sort(copy);
        int mid = copy.length / 2;
        if (copy.length % 2 == 0) {
            return 0.5 * (copy[mid - 1] + copy[mid]);
        }
        return copy[mid];
    }

    private static double mad(double[] data, double med) {
        double[] dev = new double[data.length];
        for (int i = 0; i < data.length; i++) {
            dev[i] = Math.abs(data[i] - med);
        }
        return median(dev);
    }

    private void pushBounded(Deque<Double> deque, double value) {
        if (deque.size() >= baselineWindowSize) {
            deque.removeFirst();
        }
        deque.addLast(value);
    }

    private void pushBoundedArray(Deque<double[]> deque, double[] value) {
        if (deque.size() >= baselineWindowSize) {
            deque.removeFirst();
        }
        deque.addLast(Arrays.copyOf(value, 6));
    }

    private void pushBoundedBoolean(Deque<Boolean> deque, boolean val) {
        if (deque.size() >= PERSISTENCE_WINDOW) {
            deque.removeFirst();
        }
        deque.addLast(val);
    }

    private int countTrue(Deque<Boolean> deque) {
        int cnt = 0;
        for (boolean b : deque) {
            if (b) {
                cnt++;
            }
        }
        return cnt;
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

    private record RobustStats(double median, double madScale) {
    }
}
