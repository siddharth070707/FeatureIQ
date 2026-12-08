package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Serializable anomaly event prioritized in a max-severity PriorityQueue.
 */
public class AnomalyEvent implements Serializable, Comparable<AnomalyEvent> {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Severity {
        LOW(1),
        MEDIUM(2),
        HIGH(3),
        CRITICAL(4);

        private final int rank;

        Severity(int rank) {
            this.rank = rank;
        }

        public int getRank() {
            return rank;
        }
    }

    private final String eventId;
    private final String frameId;
    private final String sessionId;
    private final String deviceId;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final Severity severity;
    private final double severityScore;
    private final String anomalyType;
    private final String description;
    private final double metricValue;
    private final double thresholdValue;
    private final long timestampMillis;

    public AnomalyEvent(
            String eventId,
            String frameId,
            String sessionId,
            String deviceId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            Severity severity,
            double severityScore,
            String anomalyType,
            String description,
            double metricValue,
            double thresholdValue,
            long timestampMillis) {
        this.eventId = eventId;
        this.frameId = frameId;
        this.sessionId = sessionId;
        this.deviceId = deviceId;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.severity = severity;
        this.severityScore = severityScore;
        this.anomalyType = anomalyType;
        this.description = description;
        this.metricValue = metricValue;
        this.thresholdValue = thresholdValue;
        this.timestampMillis = timestampMillis;
    }

    /**
     * Natural ordering puts highest severity and highest score first for PriorityQueue polling.
     */
    @Override
    public int compareTo(AnomalyEvent other) {
        int rankCmp = Integer.compare(other.severity.getRank(), this.severity.getRank());
        if (rankCmp != 0) {
            return rankCmp;
        }
        int scoreCmp = Double.compare(other.severityScore, this.severityScore);
        if (scoreCmp != 0) {
            return scoreCmp;
        }
        return Long.compare(other.timestampMillis, this.timestampMillis);
    }

    public String getEventId() { return eventId; }
    public String getFrameId() { return frameId; }
    public String getSessionId() { return sessionId; }
    public String getDeviceId() { return deviceId; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public Severity getSeverity() { return severity; }
    public double getSeverityScore() { return severityScore; }
    public String getAnomalyType() { return anomalyType; }
    public String getDescription() { return description; }
    public double getMetricValue() { return metricValue; }
    public double getThresholdValue() { return thresholdValue; }
    public long getTimestampMillis() { return timestampMillis; }
}
