package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Represents a segmented region of a waveform frame (active event vs quiet background).
 */
public class SignalSegment implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final int startSample;
    private final int endSample;
    private final double startTimeSec;
    private final double endTimeSec;
    private final double rmsAmplitude;
    private final double peakAmplitude;
    private final boolean active;

    public SignalSegment(
            int startSample,
            int endSample,
            double startTimeSec,
            double endTimeSec,
            double rmsAmplitude,
            double peakAmplitude,
            boolean active) {
        this.startSample = startSample;
        this.endSample = endSample;
        this.startTimeSec = startTimeSec;
        this.endTimeSec = endTimeSec;
        this.rmsAmplitude = rmsAmplitude;
        this.peakAmplitude = peakAmplitude;
        this.active = active;
    }

    public int getStartSample() {
        return startSample;
    }

    public int getEndSample() {
        return endSample;
    }

    public double getStartTimeSec() {
        return startTimeSec;
    }

    public double getEndTimeSec() {
        return endTimeSec;
    }

    public double getRmsAmplitude() {
        return rmsAmplitude;
    }

    public double getPeakAmplitude() {
        return peakAmplitude;
    }

    public boolean isActive() {
        return active;
    }
}
