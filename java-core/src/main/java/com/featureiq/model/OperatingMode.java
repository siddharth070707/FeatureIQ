package com.featureiq.model;

/**
 * Supported system operating modes in the FeatureIQ backend and Swing dashboard.
 */
public enum OperatingMode {
    LIVE_ACOUSTIC("Live Acoustic Acquisition", PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE),
    RECORDED_ACOUSTIC_REPLAY("Recorded Acoustic Waveform Replay", PipelineType.ACOUSTIC, DataOrigin.RECORDED_DATASET),
    RECORDED_SEISMIC_ANALYSIS("Recorded Seismic Waveform Analysis", PipelineType.SEISMIC, DataOrigin.RECORDED_DATASET);

    private final String displayName;
    private final PipelineType pipelineType;
    private final DataOrigin defaultOrigin;

    OperatingMode(String displayName, PipelineType pipelineType, DataOrigin defaultOrigin) {
        this.displayName = displayName;
        this.pipelineType = pipelineType;
        this.defaultOrigin = defaultOrigin;
    }

    public String getDisplayName() {
        return displayName;
    }

    public PipelineType getPipelineType() {
        return pipelineType;
    }

    public DataOrigin getDefaultOrigin() {
        return defaultOrigin;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
