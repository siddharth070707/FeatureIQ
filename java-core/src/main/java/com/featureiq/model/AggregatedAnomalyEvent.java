package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Consecutive anomalous frames merged into a single operational anomaly episode.
 */
public class AggregatedAnomalyEvent implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String episodeId;
    private final String sessionId;
    private final String deviceId;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final AnomalyEvent.Severity severity;
    private final String anomalyType;
    private final int frameCount;
    private final long firstSeenMillis;
    private final long lastSeenMillis;
    private final double peakScore;
    private final double peakMetricValue;
    private final double thresholdValue;
    private final String explanation;

    public AggregatedAnomalyEvent(
            String episodeId,
            String sessionId,
            String deviceId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            AnomalyEvent.Severity severity,
            String anomalyType,
            int frameCount,
            long firstSeenMillis,
            long lastSeenMillis,
            double peakScore,
            double peakMetricValue,
            double thresholdValue,
            String explanation) {
        this.episodeId = episodeId;
        this.sessionId = sessionId;
        this.deviceId = deviceId;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.severity = severity;
        this.anomalyType = anomalyType;
        this.frameCount = frameCount;
        this.firstSeenMillis = firstSeenMillis;
        this.lastSeenMillis = lastSeenMillis;
        this.peakScore = peakScore;
        this.peakMetricValue = peakMetricValue;
        this.thresholdValue = thresholdValue;
        this.explanation = explanation == null ? "" : explanation;
    }

    public String getEpisodeId() { return episodeId; }
    public String getSessionId() { return sessionId; }
    public String getDeviceId() { return deviceId; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public AnomalyEvent.Severity getSeverity() { return severity; }
    public String getAnomalyType() { return anomalyType; }
    public int getFrameCount() { return frameCount; }
    public long getFirstSeenMillis() { return firstSeenMillis; }
    public long getLastSeenMillis() { return lastSeenMillis; }
    public double getPeakScore() { return peakScore; }
    public double getPeakMetricValue() { return peakMetricValue; }
    public double getThresholdValue() { return thresholdValue; }
    public String getExplanation() { return explanation; }
}
