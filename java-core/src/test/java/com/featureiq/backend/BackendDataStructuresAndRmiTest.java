package com.featureiq.backend;

import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.dsp.FastFourierTransform;
import com.featureiq.dsp.WaveformClassifier;
import com.featureiq.dsp.WaveformProcessor;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.OperatingMode;
import com.featureiq.model.PipelineType;
import com.featureiq.model.SystemStatusSnapshot;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.rmi.FeatureIQService;
import com.featureiq.rmi.FeatureIQServiceImpl;
import org.junit.jupiter.api.Test;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BackendDataStructuresAndRmiTest {

    @Test
    void circularBufferMaintainsLatestSamplesOnWrapAround() {
        CircularWaveformBuffer buf = new CircularWaveformBuffer(4);
        buf.appendAll(new double[]{1.0, 2.0, 3.0, 4.0, 5.0, 6.0});
        assertEquals(4, buf.size());
        assertEquals(6L, buf.getTotalSamplesWritten());
        assertArrayEquals(new double[]{3.0, 4.0, 5.0, 6.0}, buf.readLatest(4), 1e-9);
        assertArrayEquals(new double[]{5.0, 6.0}, buf.readLatest(2), 1e-9);
    }

    @Test
    void anomalyPriorityQueueOrdersCriticalBeforeLowerSeverities() {
        AnomalyPriorityQueue pq = new AnomalyPriorityQueue(10);
        pq.offer(new AnomalyEvent("e1", "f1", "s1", "d1", PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST,
                AnomalyEvent.Severity.LOW, 1.5, "TEST", "low", 0.2, 0.1, 1000L));
        pq.offer(new AnomalyEvent("e2", "f2", "s1", "d1", PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST,
                AnomalyEvent.Severity.CRITICAL, 9.2, "AMPLITUDE_SPIKE", "crit", 0.99, 0.92, 1001L));
        pq.offer(new AnomalyEvent("e3", "f3", "s1", "d1", PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST,
                AnomalyEvent.Severity.HIGH, 4.5, "ENERGY_BURST", "high", 0.6, 0.3, 1002L));

        assertEquals(AnomalyEvent.Severity.CRITICAL, pq.pollHighest().getSeverity());
        assertEquals(AnomalyEvent.Severity.HIGH, pq.pollHighest().getSeverity());
        assertEquals(AnomalyEvent.Severity.LOW, pq.pollHighest().getSeverity());
    }

    @Test
    void lookupHashMapAndHistoryArrayListFilterCorrectly() {
        WaveformProcessor processor = new WaveformProcessor();
        WaveformClassifier classifier = new WaveformClassifier();
        assertTrue(classifier.hasModel(PipelineType.ACOUSTIC));
        assertTrue(classifier.hasModel(PipelineType.SEISMIC));

        ClassificationFeatureLookup lookup = new ClassificationFeatureLookup();
        WaveformHistoryStore history = new WaveformHistoryStore(100);

        double[] tone = FastFourierTransform.generateSineWave(0.5, 1000.0, 16000.0, 512);
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "frame-lookup-1", "sess-1", "DEV-1", 1L, 5000L, 16000.0,
                tone, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "tone-1k"
        );
        WaveformFeatures feat = processor.extractFeatures(frame);
        ClassificationResult cls = classifier.classify(feat);
        assertNotNull(cls.getConfidence());
        assertNotEquals("MODEL_UNLOADED", cls.getPredictedLabel());

        lookup.put(feat, cls);
        history.add(new WaveformAnalysisRecord(frame, processor.computeSpectrum(frame), feat, cls, List.of()));

        assertTrue(lookup.findFeatures("frame-lookup-1").isPresent());
        assertEquals(cls.getPredictedLabel(), lookup.findClassification("frame-lookup-1").orElseThrow().getPredictedLabel());
        assertEquals(1, history.filter(PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, cls.getPredictedLabel(), 10).size());
        assertEquals(0, history.filter(PipelineType.SEISMIC, null, null, 10).size());
    }

    @Test
    void producerConsumerQueueProcessesFramesAcrossThreads() throws InterruptedException {
        FrameProcessingQueue q = new FrameProcessingQueue(8);
        double[] samples = FastFourierTransform.generateSineWave(0.2, 500.0, 16000.0, 512);
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "f-q1", "s-q", "d-q", 1L, 1000L, 16000.0,
                samples, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "q"
        );
        assertTrue(q.enqueue(frame));
        WaveformSampleFrame taken = q.take(200);
        assertNotNull(taken);
        assertEquals("f-q1", taken.getFrameId());
        assertEquals(1L, q.getEnqueuedCount());
        assertEquals(1L, q.getProcessedCount());
    }

    @Test
    void serialProtocolParserHandlesStatusFrameAndErrorPackets() {
        Esp32SerialBridge bridge = new Esp32SerialBridge();
        AtomicReference<String> statusRef = new AtomicReference<>();
        AtomicBoolean frameReceived = new AtomicBoolean(false);
        AtomicReference<ClassificationResult> edgeRef = new AtomicReference<>();

        bridge.parsePacket(
                "{\"proto\":\"FIQ1\",\"type\":\"STATUS\",\"deviceId\":\"ESP32-TEST\",\"status\":\"READY\"}",
                "sess-ser", null, statusRef::set
        );
        assertEquals("ESP32-TEST: READY", statusRef.get());

        bridge.parsePacket(
                "{\"proto\":\"FIQ1\",\"type\":\"FRAME\",\"deviceId\":\"ESP32-TEST\",\"seq\":7,"
                        + "\"sampleRateHz\":16000,\"rms\":0.12,\"edgeLabel\":\"TONAL_ALARM\",\"edgeConf\":0.89,"
                        + "\"samples\":[0.1,0.2,-0.1,-0.2,0.15,-0.15,0.05,-0.05]}",
                "sess-ser",
                (frame, edge) -> {
                    frameReceived.set(frame.getSequenceNumber() == 7L && frame.getDataOrigin() == DataOrigin.LIVE_HARDWARE);
                    edgeRef.set(edge);
                },
                null
        );
        assertTrue(frameReceived.get());
        assertEquals("TONAL_ALARM", edgeRef.get().getPredictedLabel());
        assertEquals("EDGE_AI_ESP32", edgeRef.get().getModelSource());

        assertTrue(Esp32SerialBridge.isCandidateSerialName("/dev/ttyACM0"));
        assertTrue(Esp32SerialBridge.isCandidateSerialName("ttyUSB1 (CP2102)"));
        assertFalse(Esp32SerialBridge.isCandidateSerialName("ttyS0"));
        assertEquals("ttyACM0", Esp32SerialBridge.extractShortPortName("/host-dev/ttyACM0 (USB Single Serial)"));
    }

    @Test
    void rmiEndToEndRecordedReplayWorksWithoutHardware() throws Exception {
        FeatureIQServiceImpl impl = new FeatureIQServiceImpl(new InMemoryWaveformRepository("JUnit Test"));
        int port;
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        Registry reg = LocateRegistry.createRegistry(port);
        reg.rebind(FeatureIQService.RMI_BIND_NAME, impl);

        try {
            FeatureIQService stub = (FeatureIQService) LocateRegistry.getRegistry("localhost", port)
                    .lookup(FeatureIQService.RMI_BIND_NAME);

            List<String> acousticFiles = stub.listAvailableDatasets(PipelineType.ACOUSTIC);
            List<String> seismicFiles = stub.listAvailableDatasets(PipelineType.SEISMIC);
            assertFalse(acousticFiles.isEmpty(), "Expected downloaded ESC-50 replay WAV files");
            assertFalse(seismicFiles.isEmpty(), "Expected downloaded EarthScope seismic replay CSV files");

            stub.startRecordedReplay(OperatingMode.RECORDED_ACOUSTIC_REPLAY, acousticFiles.get(0));
            Thread.sleep(600);
            stub.stopAcquisition();

            SystemStatusSnapshot status = stub.getStatus();
            assertTrue(status.isRmiServerRunning());
            assertTrue(status.getFramesProcessed() > 0, "Replay should process frames");
            assertFalse(stub.getRecentRecords(5).isEmpty());
            assertTrue(stub.getCircularBufferSnapshot(256).length > 0);
            Map<String, Integer> dist = stub.getLabelDistribution();
            assertFalse(dist.isEmpty());

            // Also test seismic replay pipeline
            stub.startRecordedReplay(OperatingMode.RECORDED_SEISMIC_ANALYSIS, seismicFiles.get(0));
            Thread.sleep(500);
            stub.stopAcquisition();
            List<WaveformAnalysisRecord> seismicRecords = stub.queryDatabaseHistory(
                    PipelineType.SEISMIC, DataOrigin.RECORDED_DATASET, null, 10);
            assertFalse(seismicRecords.isEmpty());
        } finally {
            impl.shutdown();
            try {
                reg.unbind(FeatureIQService.RMI_BIND_NAME);
            } catch (Exception ignored) {
            }
            UnicastRemoteObject.unexportObject(impl, true);
        }
    }
}
