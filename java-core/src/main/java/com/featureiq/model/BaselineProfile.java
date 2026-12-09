package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Recorded reference baseline profile used for historical deviation tracking.
 */
public class BaselineProfile implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String profileId;
    private final String profileName;
    private final PipelineType pipelineType;
    private final String sourceLabel;
    private final double sampleRateHz;
    private final int frameCount;
    private final long createdAtMillis;
    private final double meanRms;
    private final double stdRms;
    private final double meanPeak;
    private final double meanDomFreqHz;
    private final double meanCentroidHz;
    private final double lowBandRatio;
    private final double midBandRatio;
    private final double highBandRatio;
    private final double stabilityScore;
    private final String dominantLabel;
    private final String notes;

    public BaselineProfile(
            String profileId,
            String profileName,
            PipelineType pipelineType,
            String sourceLabel,
            double sampleRateHz,
            int frameCount,
            long createdAtMillis,
            double meanRms,
            double stdRms,
            double meanPeak,
            double meanDomFreqHz,
            double meanCentroidHz,
            double lowBandRatio,
            double midBandRatio,
            double highBandRatio,
            double stabilityScore,
            String dominantLabel,
            String notes) {
        this.profileId = profileId;
        this.profileName = profileName;
        this.pipelineType = pipelineType;
        this.sourceLabel = sourceLabel;
        this.sampleRateHz = sampleRateHz;
        this.frameCount = frameCount;
        this.createdAtMillis = createdAtMillis;
        this.meanRms = meanRms;
        this.stdRms = stdRms;
        this.meanPeak = meanPeak;
        this.meanDomFreqHz = meanDomFreqHz;
        this.meanCentroidHz = meanCentroidHz;
        this.lowBandRatio = lowBandRatio;
        this.midBandRatio = midBandRatio;
        this.highBandRatio = highBandRatio;
        this.stabilityScore = stabilityScore;
        this.dominantLabel = dominantLabel == null ? "UNKNOWN" : dominantLabel;
        this.notes = notes == null ? "" : notes;
    }

    public String getProfileId() { return profileId; }
    public String getProfileName() { return profileName; }
    public PipelineType getPipelineType() { return pipelineType; }
    public String getSourceLabel() { return sourceLabel; }
    public double getSampleRateHz() { return sampleRateHz; }
    public int getFrameCount() { return frameCount; }
    public long getCreatedAtMillis() { return createdAtMillis; }
    public double getMeanRms() { return meanRms; }
    public double getStdRms() { return stdRms; }
    public double getMeanPeak() { return meanPeak; }
    public double getMeanDomFreqHz() { return meanDomFreqHz; }
    public double getMeanCentroidHz() { return meanCentroidHz; }
    public double getLowBandRatio() { return lowBandRatio; }
    public double getMidBandRatio() { return midBandRatio; }
    public double getHighBandRatio() { return highBandRatio; }
    public double getStabilityScore() { return stabilityScore; }
    public String getDominantLabel() { return dominantLabel; }
    public String getNotes() { return notes; }
}
