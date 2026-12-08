package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * Aggregated analysis record returned by the RMI backend and stored in historical records.
 */
public class WaveformAnalysisRecord implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final WaveformSampleFrame frame;
    private final FrequencySpectrum spectrum;
    private final WaveformFeatures features;
    private final ClassificationResult classification;
    private final List<AnomalyEvent> anomalies;

    public WaveformAnalysisRecord(
            WaveformSampleFrame frame,
            FrequencySpectrum spectrum,
            WaveformFeatures features,
            ClassificationResult classification,
            List<AnomalyEvent> anomalies) {
        this.frame = frame;
        this.spectrum = spectrum;
        this.features = features;
        this.classification = classification;
        this.anomalies = anomalies == null ? List.of() : List.copyOf(anomalies);
    }

    public WaveformSampleFrame getFrame() { return frame; }
    public FrequencySpectrum getSpectrum() { return spectrum; }
    public WaveformFeatures getFeatures() { return features; }
    public ClassificationResult getClassification() { return classification; }
    public List<AnomalyEvent> getAnomalies() { return anomalies; }
}
