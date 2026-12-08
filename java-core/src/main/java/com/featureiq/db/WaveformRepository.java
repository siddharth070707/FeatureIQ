package com.featureiq.db;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;

import java.util.List;

/**
 * Persistence abstraction implemented by {@link MySqlWaveformRepository} (primary production target)
 * and {@link InMemoryWaveformRepository} (fallback when MySQL credentials are unavailable).
 */
public interface WaveformRepository {

    void registerDevice(String deviceId, String deviceName, String hardwareModel, String firmwareVersion);

    void createSession(
            String sessionId,
            String deviceId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double sampleRateHz,
            String sourceName
    );

    void endSession(String sessionId);

    void saveAnalysisRecord(WaveformAnalysisRecord record);

    List<WaveformAnalysisRecord> findRecentRecords(PipelineType pipelineType, DataOrigin dataOrigin, String label, int limit);

    List<AnomalyEvent> findRecentAnomalies(PipelineType pipelineType, int limit);

    long countTotalFrames();

    long countTotalAnomalies();

    boolean isPersistentDatabase();

    String getStorageModeLabel();
}
