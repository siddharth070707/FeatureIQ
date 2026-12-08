package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;

/**
 * Serializable container representing a contiguous frame of normalized waveform samples.
 * Acoustic samples are normalized dimensionless amplitudes in [-1.0, 1.0].
 * Seismic samples represent normalized or physical velocity/counts as documented by the dataset.
 */
public class WaveformSampleFrame implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String frameId;
    private final String sessionId;
    private final String deviceId;
    private final long sequenceNumber;
    private final long timestampMillis;
    private final double sampleRateHz;
    private final double[] samples;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final String sourceLabel;

    public WaveformSampleFrame(
            String frameId,
            String sessionId,
            String deviceId,
            long sequenceNumber,
            long timestampMillis,
            double sampleRateHz,
            double[] samples,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String sourceLabel) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Waveform samples must be non-null and non-empty");
        }
        if (!Double.isFinite(sampleRateHz) || sampleRateHz <= 0.0) {
            throw new IllegalArgumentException("Sample rate must be finite and positive: " + sampleRateHz);
        }
        this.frameId = Objects.requireNonNull(frameId, "frameId must not be null");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId must not be null");
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId must not be null");
        this.sequenceNumber = sequenceNumber;
        this.timestampMillis = timestampMillis;
        this.sampleRateHz = sampleRateHz;
        this.samples = Arrays.copyOf(samples, samples.length);
        this.pipelineType = Objects.requireNonNull(pipelineType, "pipelineType must not be null");
        this.dataOrigin = Objects.requireNonNull(dataOrigin, "dataOrigin must not be null");
        this.sourceLabel = sourceLabel == null ? "" : sourceLabel;
    }

    public String getFrameId() {
        return frameId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public long getSequenceNumber() {
        return sequenceNumber;
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }

    public double getSampleRateHz() {
        return sampleRateHz;
    }

    public double[] getSamples() {
        return Arrays.copyOf(samples, samples.length);
    }

    public int getSampleCount() {
        return samples.length;
    }

    public PipelineType getPipelineType() {
        return pipelineType;
    }

    public DataOrigin getDataOrigin() {
        return dataOrigin;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }
}
