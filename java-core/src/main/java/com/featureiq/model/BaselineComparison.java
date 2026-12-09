package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Percentage deviations between the active analysis window and a saved BaselineProfile.
 */
public class BaselineComparison implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String profileId;
    private final String profileName;
    private final int comparedWindowSeconds;
    private final double rmsDeviationPct;
    private final double peakDeviationPct;
    private final double domFreqDeviationPct;
    private final double centroidDeviationPct;
    private final double lowBandDeltaPct;
    private final double highBandDeltaPct;
    private final double stabilityDelta;
    private final double overallShiftScore;
    private final boolean patternChanged;
    private final String shiftLevel;
    private final String summary;

    public BaselineComparison(
            String profileId,
            String profileName,
            int comparedWindowSeconds,
            double rmsDeviationPct,
            double peakDeviationPct,
            double domFreqDeviationPct,
            double centroidDeviationPct,
            double lowBandDeltaPct,
            double highBandDeltaPct,
            double stabilityDelta,
            double overallShiftScore,
            boolean patternChanged,
            String shiftLevel,
            String summary) {
        this.profileId = profileId;
        this.profileName = profileName;
        this.comparedWindowSeconds = comparedWindowSeconds;
        this.rmsDeviationPct = rmsDeviationPct;
        this.peakDeviationPct = peakDeviationPct;
        this.domFreqDeviationPct = domFreqDeviationPct;
        this.centroidDeviationPct = centroidDeviationPct;
        this.lowBandDeltaPct = lowBandDeltaPct;
        this.highBandDeltaPct = highBandDeltaPct;
        this.stabilityDelta = stabilityDelta;
        this.overallShiftScore = overallShiftScore;
        this.patternChanged = patternChanged;
        this.shiftLevel = shiftLevel;
        this.summary = summary == null ? "" : summary;
    }

    public String getProfileId() { return profileId; }
    public String getProfileName() { return profileName; }
    public int getComparedWindowSeconds() { return comparedWindowSeconds; }
    public double getRmsDeviationPct() { return rmsDeviationPct; }
    public double getPeakDeviationPct() { return peakDeviationPct; }
    public double getDomFreqDeviationPct() { return domFreqDeviationPct; }
    public double getCentroidDeviationPct() { return centroidDeviationPct; }
    public double getLowBandDeltaPct() { return lowBandDeltaPct; }
    public double getHighBandDeltaPct() { return highBandDeltaPct; }
    public double getStabilityDelta() { return stabilityDelta; }
    public double getOverallShiftScore() { return overallShiftScore; }
    public boolean isPatternChanged() { return patternChanged; }
    public String getShiftLevel() { return shiftLevel; }
    public String getSummary() { return summary; }
}
