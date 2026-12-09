package com.featureiq.dsp;

import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WindowAnalysisSummary;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Maintains a thread-safe rolling buffer of analyzed records up to 60 seconds
 * and summarizes signal statistics, spectral distribution, stability, and Edge AI labels
 * for configurable 10s, 30s, or 60s analysis windows.
 */
public class WaveformWindowAnalyzer {

    public static final int DEFAULT_WINDOW_SECONDS = 30;
    private static final long MAX_RETENTION_MS = 65_000L;
    private static final int MAX_RECORDS = 4000;

    private final Deque<WaveformAnalysisRecord> windowBuffer = new ArrayDeque<>();
    private final IntelligentInterpreter interpreter = new IntelligentInterpreter();
    private volatile int activeWindowSeconds = DEFAULT_WINDOW_SECONDS;

    public synchronized void setWindowSeconds(int seconds) {
        if (seconds == 10 || seconds == 30 || seconds == 60) {
            this.activeWindowSeconds = seconds;
        } else {
            throw new IllegalArgumentException("Supported analysis windows are 10, 30, or 60 seconds");
        }
    }

    public int getWindowSeconds() {
        return activeWindowSeconds;
    }

    public synchronized void record(WaveformAnalysisRecord rec) {
        if (rec == null || rec.getFeatures() == null) {
            return;
        }
        windowBuffer.addLast(rec);
        long newestTs = rec.getFeatures().getTimestampMillis();
        long cutoff = newestTs - MAX_RETENTION_MS;
        while (windowBuffer.size() > MAX_RECORDS
                || (!windowBuffer.isEmpty() && windowBuffer.peekFirst().getFeatures().getTimestampMillis() < cutoff)) {
            windowBuffer.pollFirst();
        }
    }

    public synchronized void clear() {
        windowBuffer.clear();
    }

    public synchronized List<WaveformAnalysisRecord> snapshotRecordsForWindow(int windowSeconds) {
        if (windowBuffer.isEmpty()) {
            return List.of();
        }
        long newestTs = windowBuffer.peekLast().getFeatures().getTimestampMillis();
        long minTs = newestTs - (windowSeconds * 1000L);
        List<WaveformAnalysisRecord> matching = new ArrayList<>();
        for (WaveformAnalysisRecord r : windowBuffer) {
            if (r.getFeatures().getTimestampMillis() >= minTs) {
                matching.add(r);
            }
        }
        return matching;
    }

    public WindowAnalysisSummary summarizeCurrentWindow() {
        return summarizeWindow(activeWindowSeconds, 0);
    }

    public WindowAnalysisSummary summarizeWindow(int windowSeconds, int activeAnomalyEpisodesCount) {
        List<WaveformAnalysisRecord> subset = snapshotRecordsForWindow(windowSeconds);
        return summarizeRecords(subset, windowSeconds, activeAnomalyEpisodesCount);
    }

    public WindowAnalysisSummary summarizeRecords(
            List<WaveformAnalysisRecord> records,
            int windowSeconds,
            int activeAnomalyEpisodesCount) {
        if (records == null || records.isEmpty()) {
            return new WindowAnalysisSummary(
                    windowSeconds, 0, 0L, 0L,
                    PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    "AWAITING_DATA", 0.0, Map.of(),
                    "No waveform frames captured in the current " + windowSeconds + "s analysis window.",
                    "Continuous signal statistics and Edge AI context require active waveform acquisition or replay.",
                    "Start ESP32 Wi-Fi/USB live acquisition or select a recorded acoustic/seismic dataset."
            );
        }

        int n = records.size();
        long startTs = Long.MAX_VALUE;
        long endTs = Long.MIN_VALUE;
        double sumRms = 0.0, maxRms = 0.0, minRms = Double.POSITIVE_INFINITY;
        double sumPeak = 0.0, maxPeak = 0.0;
        double sumFreq = 0.0, sumCentroid = 0.0, sumFlatness = 0.0, sumRolloff = 0.0;
        double sumLow = 0.0, sumMid = 0.0, sumHigh = 0.0;
        double sumConf = 0.0;
        int confCount = 0;

        Map<String, Integer> labelCounts = new LinkedHashMap<>();
        Map<String, Double> sumAbsContrib = new LinkedHashMap<>();
        Map<String, Double> sumSignedContrib = new LinkedHashMap<>();
        int explainedCount = 0;
        PipelineType pipeline = PipelineType.ACOUSTIC;
        DataOrigin origin = DataOrigin.LIVE_HARDWARE;

        for (WaveformAnalysisRecord r : records) {
            WaveformFeatures f = r.getFeatures();
            pipeline = f.getPipelineType();
            origin = f.getDataOrigin();
            startTs = Math.min(startTs, f.getTimestampMillis());
            endTs = Math.max(endTs, f.getTimestampMillis());

            double rms = f.getRmsAmplitude();
            double peak = f.getPeakAmplitude();
            sumRms += rms;
            maxRms = Math.max(maxRms, rms);
            minRms = Math.min(minRms, rms);
            sumPeak += peak;
            maxPeak = Math.max(maxPeak, peak);
            sumFreq += f.getDominantFrequencyHz();
            sumCentroid += f.getSpectralCentroidHz();
            sumFlatness += f.getSpectralFlatness();
            sumRolloff += f.getSpectralRolloffHz();
            sumLow += f.getBandEnergyLowRatio();
            sumMid += f.getBandEnergyMidRatio();
            sumHigh += f.getBandEnergyHighRatio();

            ClassificationResult cls = r.getClassification();
            if (cls != null && cls.getPredictedLabel() != null) {
                labelCounts.merge(cls.getPredictedLabel(), 1, Integer::sum);
                if (cls.getConfidence() != null) {
                    sumConf += cls.getConfidence();
                    confCount++;
                }
                if (!cls.getFeatureContributions().isEmpty()) {
                    explainedCount++;
                    for (Map.Entry<String, Double> e : cls.getFeatureContributions().entrySet()) {
                        sumAbsContrib.merge(e.getKey(), Math.abs(e.getValue()), Double::sum);
                        sumSignedContrib.merge(e.getKey(), e.getValue(), Double::sum);
                    }
                }
            }
        }

        double meanRms = sumRms / n;
        double meanPeak = sumPeak / n;
        double meanFreq = sumFreq / n;
        double meanCentroid = sumCentroid / n;
        double meanFlatness = sumFlatness / n;
        double meanRolloff = sumRolloff / n;
        double meanLow = sumLow / n;
        double meanMid = sumMid / n;
        double meanHigh = sumHigh / n;
        double meanConf = confCount > 0 ? (sumConf / confCount) : 0.0;

        double rmsSqDiff = 0.0;
        double freqSqDiff = 0.0;
        for (WaveformAnalysisRecord r : records) {
            WaveformFeatures f = r.getFeatures();
            rmsSqDiff += Math.pow(f.getRmsAmplitude() - meanRms, 2);
            freqSqDiff += Math.pow(f.getDominantFrequencyHz() - meanFreq, 2);
        }
        double rmsStd = n > 1 ? Math.sqrt(rmsSqDiff / n) : 0.0;
        double freqStd = n > 1 ? Math.sqrt(freqSqDiff / n) : 0.0;

        double rmsCv = meanRms > 1e-6 ? Math.min(2.0, rmsStd / meanRms) : 0.0;
        double freqCv = meanFreq > 1e-3 ? Math.min(2.0, freqStd / meanFreq) : 0.0;
        double stabilityScore = 100.0 * Math.exp(-(0.65 * rmsCv + 0.35 * freqCv));
        stabilityScore = Math.max(0.0, Math.min(100.0, stabilityScore));

        String domLabel = "UNKNOWN";
        int domCount = -1;
        for (Map.Entry<String, Integer> entry : labelCounts.entrySet()) {
            if (entry.getValue() > domCount) {
                domCount = entry.getValue();
                domLabel = entry.getKey();
            }
        }

        String xaiSummary = "";
        if (explainedCount > 0) {
            List<Map.Entry<String, Double>> ranked = new ArrayList<>(sumAbsContrib.entrySet());
            ranked.sort(Comparator.comparingDouble((Map.Entry<String, Double> e) -> e.getValue()).reversed());
            StringBuilder xb = new StringBuilder();
            for (int i = 0; i < Math.min(3, ranked.size()); i++) {
                String k = ranked.get(i).getKey();
                double avgSigned = sumSignedContrib.getOrDefault(k, 0.0) / explainedCount;
                if (i > 0) xb.append(", ");
                xb.append(String.format(Locale.US, "%s (%+.3f)", k, avgSigned));
            }
            xaiSummary = xb.toString();
        }

        WindowAnalysisSummary draft = new WindowAnalysisSummary(
                windowSeconds, n, startTs, endTs, pipeline, origin,
                meanRms, maxRms, minRms == Double.POSITIVE_INFINITY ? 0.0 : minRms, rmsStd,
                meanPeak, maxPeak, meanFreq, freqStd, meanCentroid,
                meanLow, meanMid, meanHigh, stabilityScore,
                domLabel, meanConf, labelCounts, "", "", "",
                meanFlatness, meanRolloff, xaiSummary
        );
        IntelligentInterpreter.Interpretation interp = interpreter.interpretWindow(draft, activeAnomalyEpisodesCount);
        return new WindowAnalysisSummary(
                windowSeconds, n, startTs, endTs, pipeline, origin,
                meanRms, maxRms, draft.getMinRms(), rmsStd,
                meanPeak, maxPeak, meanFreq, freqStd, meanCentroid,
                meanLow, meanMid, meanHigh, stabilityScore,
                domLabel, meanConf, labelCounts,
                interp.whatWasDetected(), interp.whyItMatters(), interp.recommendation(),
                meanFlatness, meanRolloff, xaiSummary
        );
    }
}
