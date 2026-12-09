package com.featureiq.dsp;

import com.featureiq.backend.Esp32WifiBridge;
import com.featureiq.backend.Fiq1ProtocolParser;
import com.featureiq.db.DbConfig;
import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.db.MySqlWaveformRepository;
import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.model.WindowAnalysisSummary;
import com.featureiq.rmi.FeatureIQServiceImpl;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class IntelligentAnalysisAndWifiTest {

    private final WaveformProcessor processor = new WaveformProcessor();
    private final WaveformClassifier classifier = new WaveformClassifier();

    private WaveformAnalysisRecord makeRecord(
            String sessionId,
            long tsMillis,
            double amplitude,
            double freqHz,
            DataOrigin origin) {
        double[] wave = FastFourierTransform.generateSineWave(amplitude, freqHz, 16000.0, 512);
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "FRM-" + UUID.randomUUID().toString().substring(0, 8),
                sessionId,
                "TEST-DEV",
                1L,
                tsMillis,
                16000.0,
                wave,
                PipelineType.ACOUSTIC,
                origin,
                "unit-test-tone"
        );
        FrequencySpectrum spec = processor.computeSpectrum(frame);
        WaveformFeatures feat = processor.extractFeatures(frame, spec);
        ClassificationResult cls = classifier.classify(feat);
        return new WaveformAnalysisRecord(frame, spec, feat, cls, List.of());
    }

    @Test
    void windowAnalyzerSupports10s30s60sAndDynamicInterpretationRespectsScience() {
        WaveformWindowAnalyzer analyzer = new WaveformWindowAnalyzer();
        assertThrows(IllegalArgumentException.class, () -> analyzer.setWindowSeconds(15));

        long baseTs = 1_700_000_000_000L;
        // Older frame outside 10s window (45s old)
        analyzer.record(makeRecord("S1", baseTs - 45_000L, 0.90, 2000.0, DataOrigin.RECORDED_DATASET));
        // Inside 10s window: steady ~125 Hz hum
        for (int i = 0; i < 6; i++) {
            analyzer.record(makeRecord("S1", baseTs + i * 500L, 0.25, 125.0, DataOrigin.LIVE_HARDWARE));
        }

        analyzer.setWindowSeconds(10);
        WindowAnalysisSummary s10 = analyzer.summarizeWindow(10, 0);
        assertEquals(10, s10.getWindowSeconds());
        assertEquals(6, s10.getFrameCount());
        assertTrue(s10.getStabilityScore() > 75.0, "Steady 125 Hz tone should have high stability score");
        assertTrue(Math.abs(s10.getMeanDominantFreqHz() - 125.0) < 35.0);
        assertTrue(s10.getInterpretationSummary().contains("live ESP32+INMP441 acoustic acquisition"));
        assertFalse(s10.getInterpretationSummary().contains("dB SPL"), "Must not fabricate calibrated decibels");
        assertFalse(s10.getWhyItMatters().toLowerCase().contains("confirmed mechanical fault"));

        analyzer.setWindowSeconds(60);
        WindowAnalysisSummary s60 = analyzer.summarizeWindow(60, 1);
        assertEquals(60, s60.getWindowSeconds());
        assertEquals(7, s60.getFrameCount());
    }

    @Test
    void anomalyEpisodeAggregatorMergesConsecutiveFramesAndSplitsAcrossGaps() {
        AnomalyEpisodeAggregator agg = new AnomalyEpisodeAggregator(1200L);
        long t0 = 1_700_000_100_000L;

        // Episode 1: 3 consecutive frames within 300ms each
        for (int i = 0; i < 3; i++) {
            agg.ingestSingle(new AnomalyEvent(
                    "EV-" + i, "FR-" + i, "S-AGG", "ESP32-01",
                    PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                    i == 2 ? AnomalyEvent.Severity.CRITICAL : AnomalyEvent.Severity.HIGH,
                    4.0 + i, "RMS_SPIKE", "Test spike", 0.5 + i * 0.1, 0.35, t0 + i * 300L));
        }
        // Episode 2: after 5000ms quiet gap (> 1200ms)
        agg.ingestSingle(new AnomalyEvent(
                "EV-3", "FR-3", "S-AGG", "ESP32-01",
                PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                AnomalyEvent.Severity.MEDIUM, 2.5, "RMS_SPIKE", "Second episode", 0.42, 0.35, t0 + 6000L));

        List<AggregatedAnomalyEvent> episodes = agg.snapshotRecent(10);
        assertEquals(2, episodes.size(), "Consecutive anomalies merge while separated gaps create new episodes");
        assertEquals(1, episodes.get(0).getFrameCount());
        assertEquals(3, episodes.get(1).getFrameCount());
        assertEquals(AnomalyEvent.Severity.CRITICAL, episodes.get(1).getSeverity());
    }

    @Test
    void baselineManagerComputesPercentageDeviationsAndPatternShift() {
        BaselineManager bm = new BaselineManager();
        WaveformWindowAnalyzer analyzer = new WaveformWindowAnalyzer();
        long t0 = 1_700_000_200_000L;

        List<WaveformAnalysisRecord> baselineRecords = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            WaveformAnalysisRecord rec = makeRecord("S-BASE", t0 + i * 200L, 0.20, 250.0, DataOrigin.LIVE_HARDWARE);
            baselineRecords.add(rec);
            analyzer.record(rec);
        }
        BaselineProfile baseline = bm.createBaseline("Normal Fan", baselineRecords, "Lab test");
        BaselineComparison normalCmp = bm.compare(baseline, analyzer.summarizeCurrentWindow());
        assertNotNull(normalCmp);
        assertEquals("NORMAL", normalCmp.getShiftLevel());
        assertFalse(normalCmp.isPatternChanged());

        // Now shift RMS amplitude & frequency substantially
        WaveformWindowAnalyzer shiftedAnalyzer = new WaveformWindowAnalyzer();
        for (int i = 0; i < 5; i++) {
            shiftedAnalyzer.record(makeRecord("S-SHIFT", t0 + 10_000L + i * 200L, 0.65, 950.0, DataOrigin.LIVE_HARDWARE));
        }
        BaselineComparison shiftedCmp = bm.compare(baseline, shiftedAnalyzer.summarizeCurrentWindow());
        assertNotNull(shiftedCmp);
        assertEquals("SIGNIFICANT_SHIFT", shiftedCmp.getShiftLevel());
        assertTrue(shiftedCmp.isPatternChanged());
        assertTrue(shiftedCmp.getRmsDeviationPct() > 150.0);
    }

    @Test
    void reportGeneratorProducesDeterministicTextAndEscapedCsvExports() {
        ReportGenerator rg = new ReportGenerator();
        WaveformWindowAnalyzer analyzer = new WaveformWindowAnalyzer();
        long t0 = 1_700_000_300_000L;
        analyzer.record(makeRecord("S-RPT", t0, 0.45, 500.0, DataOrigin.RECORDED_DATASET));
        WindowAnalysisSummary summary = analyzer.summarizeWindow(30, 1);

        AggregatedAnomalyEvent ep = new AggregatedAnomalyEvent(
                "EP-1", "S-RPT", "DEV-1", PipelineType.ACOUSTIC, DataOrigin.RECORDED_DATASET,
                AnomalyEvent.Severity.HIGH, "FREQ_SHIFT", 4, t0, t0 + 900L, 6.2, 500.0, 300.0,
                "Shifted pitch, likely tonal transient");
        AnalysisReport report = rg.generate("S-RPT", "fan_clip,test.wav", "ON_DEMAND", summary, List.of(ep), null);

        String txt = rg.formatAsText(report);
        assertTrue(txt.contains("FeatureIQ Waveform & Edge AI Analysis Report"));
        assertTrue(txt.contains("SCIENTIFIC SCOPE & LIMITATIONS"));
        assertTrue(txt.contains("ON_DEMAND"));

        String csv = rg.formatAsCsv(report);
        assertTrue(csv.contains("section,key,value,details"));
        assertTrue(csv.contains("\"fan_clip,test.wav\""), "RFC-4180 CSV must quote fields containing commas");
        assertTrue(csv.contains("\"anomaly\",\"FREQ_SHIFT\""));
    }

    @Test
    void fiq1WifiBridgeDiscoversOverUdpAndStreamsOverTcpUntilEof() throws Exception {
        String beaconJson = "{\"proto\":\"FIQ1\",\"type\":\"DISCOVER\",\"deviceId\":\"ESP32-TEST-WIFI\","
                + "\"fw\":\"2.0.0-wifi\",\"ip\":\"127.0.0.1\",\"tcpPort\":47891,\"rssi\":-48,\"i2sOk\":true,\"streaming\":false}";
        Fiq1ProtocolParser.DiscoveryBeacon parsed = Fiq1ProtocolParser.parseDiscoveryBeacon(beaconJson, "127.0.0.1");
        assertNotNull(parsed);
        assertEquals("ESP32-TEST-WIFI", parsed.deviceId());
        assertEquals("127.0.0.1:47891", parsed.endpoint());

        // Start UDP discovery listener on ephemeral high port and local TCP FIQ1 mock ESP32
        int udpPort = 47995;
        Esp32WifiBridge bridge = new Esp32WifiBridge(udpPort);
        bridge.startDiscovery();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             DatagramSocket udpSender = new DatagramSocket()) {
            int tcpPort = server.getLocalPort();
            String udpPayload = "{\"proto\":\"FIQ1\",\"type\":\"DISCOVER\",\"deviceId\":\"ESP32-LOOPBACK\","
                    + "\"fw\":\"2.0.0-wifi\",\"ip\":\"127.0.0.1\",\"tcpPort\":" + tcpPort + ",\"rssi\":-42,\"i2sOk\":true,\"streaming\":false}";
            byte[] udpBytes = udpPayload.getBytes(StandardCharsets.UTF_8);
            udpSender.send(new DatagramPacket(udpBytes, udpBytes.length, InetAddress.getLoopbackAddress(), udpPort));

            // Allow discovery loop to receive beacon
            long deadline = System.currentTimeMillis() + 2000L;
            while (bridge.getDiscoveredDevices().isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(30);
            }
            assertFalse(bridge.getDiscoveredDevices().isEmpty(), "UDP discovery beacon should register device");

            CountDownLatch frameLatch = new CountDownLatch(1);
            CountDownLatch disconnectLatch = new CountDownLatch(1);
            AtomicReference<WaveformSampleFrame> rxFrame = new AtomicReference<>();
            AtomicReference<ClassificationResult> rxCls = new AtomicReference<>();

            Thread serverThread = new Thread(() -> {
                try (Socket client = server.accept();
                     BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                     PrintWriter out = new PrintWriter(client.getOutputStream(), true, StandardCharsets.UTF_8)) {
                    String cmd = in.readLine();
                    assertNotNull(cmd);
                    out.println("{\"proto\":\"FIQ1\",\"type\":\"FRAME\",\"deviceId\":\"ESP32-LOOPBACK\","
                            + "\"pipeline\":\"ACOUSTIC\",\"origin\":\"LIVE_HARDWARE\",\"sampleRateHz\":16000,"
                            + "\"seq\":1,\"edgeLabel\":\"QUIET_AMBIENT\",\"edgeConf\":0.91,\"rssi\":-41,"
                            + "\"samples\":[0.01,-0.02,0.03,-0.01,0.02,-0.03,0.01,-0.01]}");
                    Thread.sleep(150);
                } catch (Exception ignored) {
                }
            }, "MockEsp32WifiServer");
            serverThread.setDaemon(true);
            serverThread.start();

            boolean connected = bridge.connect(
                    "127.0.0.1",
                    tcpPort,
                    "WIFI-TEST-SESS",
                    (frame, cls) -> {
                        rxFrame.set(frame);
                        rxCls.set(cls);
                        frameLatch.countDown();
                    },
                    status -> {},
                    disconnectLatch::countDown);
            assertTrue(connected, "Bridge must connect to loopback FIQ1 TCP server");
            assertTrue(frameLatch.await(3, TimeUnit.SECONDS), "Bridge must receive FIQ1 FRAME over TCP");
            assertEquals("ESP32-LOOPBACK", rxFrame.get().getDeviceId());
            assertNotNull(rxCls.get());
            assertEquals("QUIET_AMBIENT", rxCls.get().getPredictedLabel());
            assertTrue(disconnectLatch.await(3, TimeUnit.SECONDS), "Closing TCP socket must trigger disconnect callback");
            assertFalse(bridge.isConnected());
        } finally {
            bridge.stopDiscovery();
            bridge.disconnect();
        }
    }

    @Test
    void serviceOrchestratesWindowBaselineReportsAndExportsEndToEnd() throws Exception {
        FeatureIQServiceImpl service = new FeatureIQServiceImpl(new InMemoryWaveformRepository("test"), false);
        try {
            service.setAnalysisWindowSeconds(10);
            service.processFrameSynchronously(makeRecord("S-SVC", System.currentTimeMillis(), 0.30, 125.0, DataOrigin.SYNTHETIC_TEST).getFrame());
            service.processFrameSynchronously(makeRecord("S-SVC", System.currentTimeMillis() + 50, 0.31, 125.0, DataOrigin.SYNTHETIC_TEST).getFrame());

            WindowAnalysisSummary sum = service.getWindowSummary();
            assertEquals(10, sum.getWindowSeconds());
            assertEquals(2, sum.getFrameCount());

            BaselineProfile base = service.recordBaseline("Service Test Base", "Automated integration check");
            assertNotNull(base);
            assertEquals(2, base.getFrameCount());
            assertEquals(1, service.listBaselines().size());

            BaselineComparison cmp = service.getActiveBaselineComparison();
            assertNotNull(cmp);
            assertEquals("NORMAL", cmp.getShiftLevel());

            AnalysisReport rep = service.generateAnalysisReportNow();
            assertNotNull(rep);
            assertTrue(service.exportReportText(rep.getReportId()).contains(rep.getReportId()));
            assertTrue(service.exportReportCsv(rep.getReportId()).contains("\"metrics\",\"dominant_label\""));
        } finally {
            service.shutdown();
        }
    }

    @Test
    void liveMysqlMigratesNonDestructivelyAndPersistsBaselinesEpisodesAndReports() {
        DbConfig cfg = DbConfig.load();
        Assumptions.assumeTrue(cfg.configured(), "Skipping live MySQL migration test until database/db.properties is configured");

        MySqlWaveformRepository writer = new MySqlWaveformRepository(cfg);
        assertTrue(writer.testConnection());
        long priorFrameCount = writer.countTotalFrames();

        String profileName = "TEST_BASE_" + UUID.randomUUID().toString().substring(0, 8);
        BaselineProfile baseline = new BaselineProfile(
                "TEST-BP-" + UUID.randomUUID().toString().substring(0, 8),
                profileName, PipelineType.ACOUSTIC, "unit-test", 16000.0, 12,
                System.currentTimeMillis(), 0.12, 0.01, 0.25, 125.0, 420.0,
                0.7, 0.2, 0.1, 91.5, "MACHINERY_HUM", "JUnit non-destructive check");
        writer.saveBaselineProfile(baseline);

        AggregatedAnomalyEvent episode = new AggregatedAnomalyEvent(
                "TEST-EP-" + UUID.randomUUID().toString().substring(0, 8),
                "TEST-SESS-MIG", "TEST-DEV-MIG", PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST,
                AnomalyEvent.Severity.HIGH, "RMS_SPIKE", 5,
                System.currentTimeMillis() - 1000L, System.currentTimeMillis(),
                5.4, 0.72, 0.35, "Episode persistence check");
        writer.saveAnomalyEpisode(episode);

        ReportGenerator rg = new ReportGenerator();
        WaveformWindowAnalyzer analyzer = new WaveformWindowAnalyzer();
        analyzer.record(makeRecord("TEST-SESS-MIG", System.currentTimeMillis(), 0.18, 125.0, DataOrigin.SYNTHETIC_TEST));
        AnalysisReport rep = rg.generate("TEST-SESS-MIG", "junit-mysql", "ON_DEMAND",
                analyzer.summarizeCurrentWindow(), List.of(episode), null);
        writer.saveAnalysisReport(rep);

        // Fresh instance simulates restart and proves schema & rows persist non-destructively
        MySqlWaveformRepository reader = new MySqlWaveformRepository(cfg);
        assertTrue(reader.countTotalFrames() >= priorFrameCount, "Existing waveform frames must remain intact");
        assertTrue(reader.listBaselineProfiles().stream().anyMatch(b -> baseline.getProfileId().equals(b.getProfileId())));
        assertTrue(reader.findRecentAnomalyEpisodes(25).stream().anyMatch(e -> episode.getEpisodeId().equals(e.getEpisodeId())));
        assertTrue(reader.findRecentAnalysisReports(25).stream().anyMatch(r -> rep.getReportId().equals(r.getReportId())));
        // Clean up only synthetic test artifacts created by this JUnit verification
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(cfg.jdbcUrl(), cfg.username(), cfg.password())) {
            try (java.sql.PreparedStatement ps1 = c.prepareStatement("DELETE FROM baseline_profiles WHERE profile_id = ?")) {
                ps1.setString(1, baseline.getProfileId());
                ps1.executeUpdate();
            }
            try (java.sql.PreparedStatement ps2 = c.prepareStatement("DELETE FROM anomaly_episodes WHERE episode_id = ?")) {
                ps2.setString(1, episode.getEpisodeId());
                ps2.executeUpdate();
            }
            try (java.sql.PreparedStatement ps3 = c.prepareStatement("DELETE FROM analysis_reports WHERE report_id = ?")) {
                ps3.setString(1, rep.getReportId());
                ps3.executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    @Test
    void enhancedSpectralFeaturesAndSaabasXaiAttributionsAreConsistent() {
        double[] lowSine = FastFourierTransform.generateSineWave(0.25, 200.0, 16000.0, 512);
        double[] highSine = FastFourierTransform.generateSineWave(0.25, 3500.0, 16000.0, 512);
        WaveformSampleFrame fLow = new WaveformSampleFrame(
                "X-LOW", "S-XAI", "DEV-X", 1L, System.currentTimeMillis(),
                16000.0, lowSine, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "low-tone");
        WaveformSampleFrame fHigh = new WaveformSampleFrame(
                "X-HIGH", "S-XAI", "DEV-X", 2L, System.currentTimeMillis(),
                16000.0, highSine, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "high-tone");

        WaveformFeatures featLow = processor.extractFeatures(fLow);
        WaveformFeatures featHigh = processor.extractFeatures(fHigh);
        assertEquals(18, featLow.toEnhancedFeatureVector().length);
        assertEquals(6, featLow.getSubBandEnergyRatios().length);
        assertTrue(featLow.getSubBandEnergyRatios()[0] > 0.90, "200 Hz energy must fall in SubBand 1 (<250 Hz)");
        assertTrue(featHigh.getSubBandEnergyRatios()[4] > 0.90, "3500 Hz energy must fall in SubBand 5 (2k-4k Hz)");
        assertTrue(featLow.getSpectralFlatness() < 0.15, "Pure sinusoid must have low Wiener flatness");
        assertTrue(featHigh.getSpectralRolloffHz() > featLow.getSpectralRolloffHz());

        ClassificationResult cls = classifier.classify(featHigh);
        assertNotNull(cls.getExplanationSummary());
        assertFalse(cls.getExplanationSummary().isBlank(), "Saabas XAI explanation must be generated");
        assertFalse(cls.getFeatureContributions().isEmpty(), "Feature contribution map must not be empty");
    }

    @Test
    void safeguardedAdaptiveBaselineBlocksPoisoningAndReducesTransientFalseAlarms() {
        AnomalyDetector detector = new AnomalyDetector(20, 3.0);
        long t0 = 1_700_000_500_000L;

        // Warm up with 12 clean 125 Hz hum frames
        for (int i = 0; i < 12; i++) {
            double[] hum = FastFourierTransform.generateSineWave(0.10, 125.0, 16000.0, 512);
            WaveformSampleFrame f = new WaveformSampleFrame("B-" + i, "S-G", "DEV-G", i, t0 + i * 32L,
                    16000.0, hum, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "hum");
            assertTrue(detector.evaluate(processor.extractFeatures(f), "DEV-G").isEmpty());
        }

        // Single benign transient jitter must be suppressed by 3-of-5 M-of-N filter (NOT alert)
        double[] singleTransient = FastFourierTransform.generateSineWave(0.28, 125.0, 16000.0, 512);
        WaveformSampleFrame fTrans = new WaveformSampleFrame("T-1", "S-G", "DEV-G", 20L, t0 + 500L,
                16000.0, singleTransient, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "transient");
        List<AnomalyEvent> singleEv = detector.evaluate(processor.extractFeatures(fTrans), "DEV-G");
        assertTrue(singleEv.isEmpty(), "Single transient below 5.0 critical score must be suppressed by M-of-N persistence");
        assertTrue(detector.getDiagnostics(PipelineType.ACOUSTIC).suppressedTransientCount() >= 1);

        // Sustained moderate abnormal drift (0.35 RMS, below 0.92 clip limit) must NOT poison baseline
        for (int i = 0; i < 12; i++) {
            double[] fault = FastFourierTransform.generateSineWave(0.35, 1800.0, 16000.0, 512);
            WaveformSampleFrame fFault = new WaveformSampleFrame("F-" + i, "S-G", "DEV-G", 30L + i, t0 + 1000L + i * 32L,
                    16000.0, fault, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "fault");
            detector.evaluate(processor.extractFeatures(fFault), "DEV-G");
        }
        AnomalyDetector.GuardDiagnostics diag = detector.getDiagnostics(PipelineType.ACOUSTIC);
        assertTrue(diag.baselineFrozen(), "Adaptive baseline must lock during sustained anomalous frames");
        assertTrue(diag.poisoningBlockedCount() >= 10, "Sustained abnormal frames must be blocked from updating normal reference");
    }

    @Test
    void buzzerControlAndFeedbackSuppressionPreventInfiniteLoop() throws Exception {
        FeatureIQServiceImpl service = new FeatureIQServiceImpl(new InMemoryWaveformRepository("test"), false);
        try {
            service.setBuzzerEnabled(true);
            assertTrue(service.getStatus().isBuzzerEnabled());

            // Inject frame tagged as buzzer decay tail -> must NOT raise anomaly events
            double[] wave = FastFourierTransform.generateSineWave(0.96, 2400.0, 16000.0, 512);
            WaveformSampleFrame suppressedFrame = new WaveformSampleFrame(
                    "FB-1", "S-FB", "ESP32-INMP441-01", 1L, System.currentTimeMillis(),
                    16000.0, wave, PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                    "ESP32_INMP441_WIFI_127.0.0.1:47891_BUZZER_SUPPRESSED");
            WaveformAnalysisRecord rec = service.processFrameSynchronously(suppressedFrame);
            assertTrue(rec.getAnomalies().isEmpty(), "Frames during buzzer acoustic suppression must not generate anomalies");
            assertTrue(service.getStatus().getAvgProcessingMicros() > 0.0);
        } finally {
            service.shutdown();
        }
    }
}
