package com.featureiq.integration;

import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.dsp.DatasetLoader;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.rmi.FeatureIQServiceImpl;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EndToEndIntegrationTest {

    @Test
    void fullAcousticAndSeismicPipelinesPersistAndDistinguishDataOrigins() throws Exception {
        InMemoryWaveformRepository repo = new InMemoryWaveformRepository("Integration Test");
        FeatureIQServiceImpl service = new FeatureIQServiceImpl(repo);

        try {
            List<String> acousticFiles = service.listAvailableDatasets(PipelineType.ACOUSTIC);
            List<String> seismicFiles = service.listAvailableDatasets(PipelineType.SEISMIC);
            assertFalse(acousticFiles.isEmpty());
            assertFalse(seismicFiles.isEmpty());

            Path acousticPath = Path.of("datasets/acoustic/replay", acousticFiles.get(0));
            if (!acousticPath.toFile().exists()) {
                acousticPath = Path.of("../datasets/acoustic/replay", acousticFiles.get(0));
            }
            Path seismicPath = Path.of("datasets/seismic/replay", seismicFiles.get(0));
            if (!seismicPath.toFile().exists()) {
                seismicPath = Path.of("../datasets/seismic/replay", seismicFiles.get(0));
            }

            List<WaveformSampleFrame> acFrames = DatasetLoader.loadFrames(
                    acousticPath, PipelineType.ACOUSTIC, "E2E-AC", "TEST-AC", 512);
            List<WaveformSampleFrame> seFrames = DatasetLoader.loadFrames(
                    seismicPath, PipelineType.SEISMIC, "E2E-SE", "TEST-SE", 512);

            assertFalse(acFrames.isEmpty());
            assertFalse(seFrames.isEmpty());

            WaveformAnalysisRecord acRec = service.processFrameSynchronously(acFrames.get(0));
            WaveformAnalysisRecord seRec = service.processFrameSynchronously(seFrames.get(0));

            assertEquals(PipelineType.ACOUSTIC, acRec.getClassification().getPipelineType());
            assertEquals("JAVA_ACOUSTIC_ENHANCED_TREE", acRec.getClassification().getModelSource());
            assertEquals(DataOrigin.RECORDED_DATASET, acRec.getClassification().getDataOrigin());

            assertEquals(PipelineType.SEISMIC, seRec.getClassification().getPipelineType());
            assertEquals("JAVA_SEISMIC_TREE", seRec.getClassification().getModelSource());
            assertEquals(DataOrigin.RECORDED_DATASET, seRec.getClassification().getDataOrigin());

            assertEquals(2L, repo.countTotalFrames());
            assertEquals(1, service.queryDatabaseHistory(PipelineType.ACOUSTIC, DataOrigin.RECORDED_DATASET, null, 10).size());
            assertEquals(1, service.queryDatabaseHistory(PipelineType.SEISMIC, DataOrigin.RECORDED_DATASET, null, 10).size());
        } finally {
            service.shutdown();
            UnicastRemoteObject.unexportObject(service, true);
        }
    }
}
