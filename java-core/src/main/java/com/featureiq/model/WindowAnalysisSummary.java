package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Aggregated statistical, spectral, stability, and Edge AI summary over a 10s, 30s, or 60s window.
 */
public class WindowAnalysisSummary implements Serializable {
    @Serial
    private static final long serialVersionUID = 2L;

    private final int windowSeconds;
    private final int frameCount;
    private final long windowStartMillis;
    private final long windowEndMillis;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final double meanRms;
    private final double maxRms;
    private final double minRms;
    private final double rmsStdDev;
    private final double meanPeak;
    private final double maxPeak;
    private final double meanDominantFreqHz;
    private final double dominantFreqStdDev;
    private final double meanSpectralCentroidHz;
    private final double lowBandEnergyRatio;
    private final double midBandEnergyRatio;
    private final double highBandEnergyRatio;
    private final double stabilityScore;
    private final String dominantLabel;
    private final double meanConfidence;
    private final Map<String, Integer> labelCounts;
    private final String interpretationSummary;
    private final String whyItMatters;
    private final String recommendation;
    private final double meanSpectralFlatness;
    private final double meanSpectralRolloffHz;
    private final String xaiTopDriversSummary;

    public WindowAnalysisSummary(
            int windowSeconds,
            int frameCount,
            long windowStartMillis,
            long windowEndMillis,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double meanRms,
            double maxRms,
            double minRms,
            double rmsStdDev,
            double meanPeak,
            double maxPeak,
            double meanDominantFreqHz,
            double dominantFreqStdDev,
            double meanSpectralCentroidHz,
            double lowBandEnergyRatio,
            double midBandEnergyRatio,
            double highBandEnergyRatio,
            double stabilityScore,
            String dominantLabel,
            double meanConfidence,
            Map<String, Integer> labelCounts,
            String interpretationSummary,
            String whyItMatters,
            String recommendation) {
        this(windowSeconds, frameCount, windowStartMillis, windowEndMillis, pipelineType, dataOrigin,
                meanRms, maxRms, minRms, rmsStdDev, meanPeak, maxPeak, meanDominantFreqHz,
                dominantFreqStdDev, meanSpectralCentroidHz, lowBandEnergyRatio, midBandEnergyRatio,
                highBandEnergyRatio, stabilityScore, dominantLabel, meanConfidence, labelCounts,
                interpretationSummary, whyItMatters, recommendation, 0.0, 0.0, "");
    }

    public WindowAnalysisSummary(
            int windowSeconds,
            int frameCount,
            long windowStartMillis,
            long windowEndMillis,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double meanRms,
            double maxRms,
            double minRms,
            double rmsStdDev,
            double meanPeak,
            double maxPeak,
            double meanDominantFreqHz,
            double dominantFreqStdDev,
            double meanSpectralCentroidHz,
            double lowBandEnergyRatio,
            double midBandEnergyRatio,
            double highBandEnergyRatio,
            double stabilityScore,
            String dominantLabel,
            double meanConfidence,
            Map<String, Integer> labelCounts,
            String interpretationSummary,
            String whyItMatters,
            String recommendation,
            double meanSpectralFlatness,
            double meanSpectralRolloffHz,
            String xaiTopDriversSummary) {
        this.windowSeconds = windowSeconds;
        this.frameCount = frameCount;
        this.windowStartMillis = windowStartMillis;
        this.windowEndMillis = windowEndMillis;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.meanRms = meanRms;
        this.maxRms = maxRms;
        this.minRms = minRms;
        this.rmsStdDev = rmsStdDev;
        this.meanPeak = meanPeak;
        this.maxPeak = maxPeak;
        this.meanDominantFreqHz = meanDominantFreqHz;
        this.dominantFreqStdDev = dominantFreqStdDev;
        this.meanSpectralCentroidHz = meanSpectralCentroidHz;
        this.lowBandEnergyRatio = lowBandEnergyRatio;
        this.midBandEnergyRatio = midBandEnergyRatio;
        this.highBandEnergyRatio = highBandEnergyRatio;
        this.stabilityScore = stabilityScore;
        this.dominantLabel = dominantLabel == null ? "UNKNOWN" : dominantLabel;
        this.meanConfidence = meanConfidence;
        this.labelCounts = labelCounts == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(labelCounts));
        this.interpretationSummary = interpretationSummary == null ? "" : interpretationSummary;
        this.whyItMatters = whyItMatters == null ? "" : whyItMatters;
        this.recommendation = recommendation == null ? "" : recommendation;
        this.meanSpectralFlatness = meanSpectralFlatness;
        this.meanSpectralRolloffHz = meanSpectralRolloffHz;
        this.xaiTopDriversSummary = xaiTopDriversSummary == null ? "" : xaiTopDriversSummary;
    }

    public int getWindowSeconds() { return windowSeconds; }
    public int getFrameCount() { return frameCount; }
    public long getWindowStartMillis() { return windowStartMillis; }
    public long getWindowEndMillis() { return windowEndMillis; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public double getMeanRms() { return meanRms; }
    public double getMaxRms() { return maxRms; }
    public double getMinRms() { return minRms; }
    public double getRmsStdDev() { return rmsStdDev; }
    public double getMeanPeak() { return meanPeak; }
    public double getMaxPeak() { return maxPeak; }
    public double getMeanDominantFreqHz() { return meanDominantFreqHz; }
    public double getDominantFreqStdDev() { return dominantFreqStdDev; }
    public double getMeanSpectralCentroidHz() { return meanSpectralCentroidHz; }
    public double getLowBandEnergyRatio() { return lowBandEnergyRatio; }
    public double getMidBandEnergyRatio() { return midBandEnergyRatio; }
    public double getHighBandEnergyRatio() { return highBandEnergyRatio; }
    public double getStabilityScore() { return stabilityScore; }
    public String getDominantLabel() { return dominantLabel; }
    public double getMeanConfidence() { return meanConfidence; }
    public Map<String, Integer> getLabelCounts() { return labelCounts; }
    public String getInterpretationSummary() { return interpretationSummary; }
    public String getWhyItMatters() { return whyItMatters; }
    public String getRecommendation() { return recommendation; }
    public double getMeanSpectralFlatness() { return meanSpectralFlatness; }
    public double getMeanSpectralRolloffHz() { return meanSpectralRolloffHz; }
    public String getXaiTopDriversSummary() { return xaiTopDriversSummary; }
}
