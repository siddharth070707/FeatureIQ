package com.featureiq.db;

import com.featureiq.dsp.FastFourierTransform;
import com.featureiq.dsp.WaveformClassifier;
import com.featureiq.dsp.WaveformProcessor;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MySqlConfigAndFallbackTest {

    @Test
    void mysqlDriverLoadsAndUnconfiguredRepositoryHandlesErrorsGracefully() {
        assertDoesNotThrow(() -> Class.forName("com.mysql.cj.jdbc.Driver"));

        DbConfig unconfigured = new DbConfig(
                "jdbc:mysql://localhost:3306/featureiq?useSSL=false",
                "",
                "",
                false
        );
        MySqlWaveformRepository repo = new MySqlWaveformRepository(unconfigured);
        assertFalse(repo.testConnection());
        assertTrue(repo.isPersistentDatabase());
        assertTrue(repo.getStorageModeLabel().startsWith("MYSQL"));

        InMemoryWaveformRepository fallback = new InMemoryWaveformRepository("Unit test fallback");
        assertFalse(fallback.isPersistentDatabase());
        assertTrue(fallback.getStorageModeLabel().startsWith("IN_MEMORY_FALLBACK"));
    }

    @Test
    void liveMysqlPersistsFeaturesClassificationsAndAnomaliesAcrossRepositoryRestart() {
        DbConfig cfg = DbConfig.load();
        Assumptions.assumeTrue(cfg.configured(), "Skipping live MySQL test until database/db.properties is configured");

        MySqlWaveformRepository writerRepo = new MySqlWaveformRepository(cfg);
        assertTrue(writerRepo.testConnection(), "Configured MySQL connection must succeed");

        String deviceId = "TEST-DEV-MYSQL";
        String sessionId = "TEST-SESS-" + UUID.randomUUID().toString().substring(0, 8);
        String frameId = "TEST-FRAME-" + UUID.randomUUID().toString().substring(0, 8);
        String eventId = "TEST-ANOM-" + UUID.randomUUID().toString().substring(0, 8);

        writerRepo.registerDevice(deviceId, "MySQL Persistence Verification", "TEST_HARNESS", "1.0.0");
        writerRepo.createSession(sessionId, deviceId, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, 16000.0, "mysql-test");

        double[] tone = FastFourierTransform.generateSineWave(0.95, 1000.0, 16000.0, 512);
        WaveformSampleFrame frame = new WaveformSampleFrame(
                frameId, sessionId, deviceId, 1L, System.currentTimeMillis(),
                16000.0, tone, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "mysql-test"
        );
        WaveformProcessor processor = new WaveformProcessor();
        FrequencySpectrum spectrum = processor.computeSpectrum(frame);
        WaveformFeatures features = processor.extractFeatures(frame, spectrum);
        ClassificationResult classification = new WaveformClassifier().classify(features);
        AnomalyEvent anomaly = new AnomalyEvent(
                eventId, frameId, sessionId, deviceId, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST,
                AnomalyEvent.Severity.CRITICAL, 9.5, "AMPLITUDE_SPIKE",
                "MySQL persistence test spike", 0.95, 0.92, frame.getTimestampMillis()
        );

        writerRepo.saveAnalysisRecord(new WaveformAnalysisRecord(frame, spectrum, features, classification, List.of(anomaly)));
        writerRepo.endSession(sessionId);

        // Simulate application restart with a fresh repository instance
        MySqlWaveformRepository readerRepo = new MySqlWaveformRepository(cfg);
        List<WaveformAnalysisRecord> records = readerRepo.findRecentRecords(PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, null, 20);
        assertTrue(records.stream().anyMatch(r -> frameId.equals(r.getFrame().getFrameId())),
                "Inserted waveform feature + classification must persist across repository restart");

        List<AnomalyEvent> anomalies = readerRepo.findRecentAnomalies(PipelineType.ACOUSTIC, 20);
        assertTrue(anomalies.stream().anyMatch(a -> eventId.equals(a.getEventId())),
                "Inserted anomaly event must persist across repository restart");
    }
}
