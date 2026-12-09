package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializable classification output from either the Java ML tree classifier or ESP32 Edge AI,
 * carrying optional path-based Explainable AI feature contributions.
 */
public class ClassificationResult implements Serializable {
    @Serial
    private static final long serialVersionUID = 2L;

    private final String frameId;
    private final String sessionId;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final String predictedLabel;
    private final Double confidence;
    private final String modelName;
    private final String modelSource;
    private final Map<String, Double> classProbabilities;
    private final Map<String, Double> featureContributions;
    private final String explanationSummary;
    private final long timestampMillis;

    public ClassificationResult(
            String frameId,
            String sessionId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String predictedLabel,
            Double confidence,
            String modelName,
            String modelSource,
            Map<String, Double> classProbabilities,
            long timestampMillis) {
        this(frameId, sessionId, pipelineType, dataOrigin, predictedLabel, confidence,
                modelName, modelSource, classProbabilities, Map.of(), "", timestampMillis);
    }

    public ClassificationResult(
            String frameId,
            String sessionId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String predictedLabel,
            Double confidence,
            String modelName,
            String modelSource,
            Map<String, Double> classProbabilities,
            Map<String, Double> featureContributions,
            String explanationSummary,
            long timestampMillis) {
        this.frameId = frameId;
        this.sessionId = sessionId;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.predictedLabel = predictedLabel;
        this.confidence = confidence;
        this.modelName = modelName;
        this.modelSource = modelSource;
        this.classProbabilities = classProbabilities == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(classProbabilities));
        this.featureContributions = featureContributions == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(featureContributions));
        this.explanationSummary = explanationSummary == null ? "" : explanationSummary;
        this.timestampMillis = timestampMillis;
    }

    public String getFrameId() { return frameId; }
    public String getSessionId() { return sessionId; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public String getPredictedLabel() { return predictedLabel; }
    public Double getConfidence() { return confidence; }
    public String getModelName() { return modelName; }
    public String getModelSource() { return modelSource; }
    public Map<String, Double> getClassProbabilities() { return classProbabilities; }
    public Map<String, Double> getFeatureContributions() { return featureContributions; }
    public String getExplanationSummary() { return explanationSummary; }
    public long getTimestampMillis() { return timestampMillis; }
}
