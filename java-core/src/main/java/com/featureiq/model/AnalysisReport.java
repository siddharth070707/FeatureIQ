package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * Structured acoustic/waveform analysis report combining measurements, anomalies,
 * baseline comparisons, and data-grounded interpretation.
 */
public class AnalysisReport implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String reportId;
    private final String sessionId;
    private final long generatedAtMillis;
    private final String generationMode;
    private final int windowSeconds;
    private final PipelineType pipelineType;
    private final DataOrigin dataOrigin;
    private final String sourceName;
    private final WindowAnalysisSummary windowSummary;
    private final List<AggregatedAnomalyEvent> aggregatedAnomalies;
    private final BaselineComparison baselineComparison;
    private final List<String> findings;
    private final List<String> conclusions;
    private final List<String> recommendations;
    private final String scientificDisclaimer;

    public AnalysisReport(
            String reportId,
            String sessionId,
            long generatedAtMillis,
            String generationMode,
            int windowSeconds,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String sourceName,
            WindowAnalysisSummary windowSummary,
            List<AggregatedAnomalyEvent> aggregatedAnomalies,
            BaselineComparison baselineComparison,
            List<String> findings,
            List<String> conclusions,
            List<String> recommendations,
            String scientificDisclaimer) {
        this.reportId = reportId;
        this.sessionId = sessionId == null ? "" : sessionId;
        this.generatedAtMillis = generatedAtMillis;
        this.generationMode = generationMode == null ? "ON_DEMAND" : generationMode;
        this.windowSeconds = windowSeconds;
        this.pipelineType = pipelineType;
        this.dataOrigin = dataOrigin;
        this.sourceName = sourceName == null ? "" : sourceName;
        this.windowSummary = windowSummary;
        this.aggregatedAnomalies = aggregatedAnomalies == null
                ? List.of()
                : Collections.unmodifiableList(aggregatedAnomalies);
        this.baselineComparison = baselineComparison;
        this.findings = findings == null ? List.of() : Collections.unmodifiableList(findings);
        this.conclusions = conclusions == null ? List.of() : Collections.unmodifiableList(conclusions);
        this.recommendations = recommendations == null ? List.of() : Collections.unmodifiableList(recommendations);
        this.scientificDisclaimer = scientificDisclaimer == null ? "" : scientificDisclaimer;
    }

    public String getReportId() { return reportId; }
    public String getSessionId() { return sessionId; }
    public long getGeneratedAtMillis() { return generatedAtMillis; }
    public String getGenerationMode() { return generationMode; }
    public int getWindowSeconds() { return windowSeconds; }
    public PipelineType getPipelineType() { return pipelineType; }
    public DataOrigin getDataOrigin() { return dataOrigin; }
    public String getSourceName() { return sourceName; }
    public WindowAnalysisSummary getWindowSummary() { return windowSummary; }
    public List<AggregatedAnomalyEvent> getAggregatedAnomalies() { return aggregatedAnomalies; }
    public BaselineComparison getBaselineComparison() { return baselineComparison; }
    public List<String> getFindings() { return findings; }
    public List<String> getConclusions() { return conclusions; }
    public List<String> getRecommendations() { return recommendations; }
    public String getScientificDisclaimer() { return scientificDisclaimer; }
}
