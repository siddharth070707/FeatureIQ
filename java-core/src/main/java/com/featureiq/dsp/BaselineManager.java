package com.featureiq.dsp;

import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WindowAnalysisSummary;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Records reference normal-state baselines and quantifies percentage deviations
 * against ongoing analysis windows.
 */
public class BaselineManager {

    private final WaveformWindowAnalyzer windowAnalyzer = new WaveformWindowAnalyzer();

    public BaselineProfile createBaseline(String profileName, List<WaveformAnalysisRecord> records, String notes) {
        if (records == null || records.isEmpty()) {
            throw new IllegalArgumentException("At least one analyzed frame is required to record a baseline");
        }
        WindowAnalysisSummary sum = windowAnalyzer.summarizeRecords(records, 30, 0);
        PipelineType pipeline = sum.getPipelineType() == null ? PipelineType.ACOUSTIC : sum.getPipelineType();
        double sampleRate = records.get(0).getFeatures().getSampleRateHz();
        String sourceLabel = records.get(records.size() - 1).getFrame().getSourceLabel();

        return new BaselineProfile(
                "BASE-" + UUID.randomUUID().toString().substring(0, 8),
                (profileName == null || profileName.isBlank()) ? "Normal_Baseline" : profileName.trim(),
                pipeline,
                sourceLabel,
                sampleRate,
                sum.getFrameCount(),
                System.currentTimeMillis(),
                sum.getMeanRms(),
                sum.getRmsStdDev(),
                sum.getMeanPeak(),
                sum.getMeanDominantFreqHz(),
                sum.getMeanSpectralCentroidHz(),
                sum.getLowBandEnergyRatio(),
                sum.getMidBandEnergyRatio(),
                sum.getHighBandEnergyRatio(),
                sum.getStabilityScore(),
                sum.getDominantLabel(),
                notes == null ? "" : notes.trim()
        );
    }

    public BaselineComparison compare(BaselineProfile baseline, WindowAnalysisSummary current) {
        if (baseline == null || current == null || current.getFrameCount() == 0) {
            return null;
        }
        double rmsPct = percentDelta(current.getMeanRms(), baseline.getMeanRms(), 1e-4);
        double peakPct = percentDelta(current.getMeanPeak(), baseline.getMeanPeak(), 1e-4);
        double freqPct = percentDelta(current.getMeanDominantFreqHz(), baseline.getMeanDomFreqHz(), 1.0);
        double centroidPct = percentDelta(current.getMeanSpectralCentroidHz(), baseline.getMeanCentroidHz(), 10.0);
        double lowDeltaPct = (current.getLowBandEnergyRatio() - baseline.getLowBandRatio()) * 100.0;
        double highDeltaPct = (current.getHighBandEnergyRatio() - baseline.getHighBandRatio()) * 100.0;
        double stabilityDelta = current.getStabilityScore() - baseline.getStabilityScore();

        double shiftScore = 0.40 * Math.abs(rmsPct)
                + 0.25 * Math.abs(freqPct)
                + 0.20 * Math.abs(centroidPct)
                + 0.15 * (Math.abs(lowDeltaPct) + Math.abs(highDeltaPct));

        String shiftLevel;
        boolean changed;
        if (shiftScore >= 45.0 || Math.abs(rmsPct) >= 60.0 || Math.abs(freqPct) >= 40.0) {
            shiftLevel = "SIGNIFICANT_SHIFT";
            changed = true;
        } else if (shiftScore >= 20.0 || Math.abs(rmsPct) >= 25.0 || Math.abs(freqPct) >= 20.0) {
            shiftLevel = "MODERATE_SHIFT";
            changed = true;
        } else {
            shiftLevel = "NORMAL";
            changed = false;
        }

        String summary = String.format(Locale.US,
                "%s vs '%s' (%ds window): RMS %+.1f%% (%.4f vs %.4f), Peak %+.1f%%, DomFreq %+.1f%% (%.1f vs %.1f Hz), "
                        + "Centroid %+.1f%%, Stability %+.1f pts.",
                shiftLevel, baseline.getProfileName(), current.getWindowSeconds(),
                rmsPct, current.getMeanRms(), baseline.getMeanRms(),
                peakPct, freqPct, current.getMeanDominantFreqHz(), baseline.getMeanDomFreqHz(),
                centroidPct, stabilityDelta);

        return new BaselineComparison(
                baseline.getProfileId(),
                baseline.getProfileName(),
                current.getWindowSeconds(),
                rmsPct, peakPct, freqPct, centroidPct,
                lowDeltaPct, highDeltaPct, stabilityDelta,
                shiftScore, changed, shiftLevel, summary
        );
    }

    private double percentDelta(double current, double reference, double floor) {
        double denom = Math.max(floor, Math.abs(reference));
        return ((current - reference) / denom) * 100.0;
    }
}
