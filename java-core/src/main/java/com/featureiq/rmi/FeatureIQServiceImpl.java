package com.featureiq.rmi;

import com.featureiq.backend.AnomalyPriorityQueue;
import com.featureiq.backend.CircularWaveformBuffer;
import com.featureiq.backend.ClassificationFeatureLookup;
import com.featureiq.backend.Esp32SerialBridge;
import com.featureiq.backend.Esp32WifiBridge;
import com.featureiq.backend.Fiq1ProtocolParser;
import com.featureiq.backend.FrameProcessingQueue;
import com.featureiq.backend.WaveformHistoryStore;
import com.featureiq.backend.WifiManagementModels;
import com.featureiq.cloud.CloudTelemetryUplink;
import com.featureiq.db.AutoReconnectingRepository;
import com.featureiq.db.DbConfig;
import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.db.MySqlWaveformRepository;
import com.featureiq.db.WaveformRepository;
import com.featureiq.dsp.AnomalyDetector;
import com.featureiq.dsp.AnomalyEpisodeAggregator;
import com.featureiq.dsp.BaselineManager;
import com.featureiq.dsp.DatasetLoader;
import com.featureiq.dsp.ReportGenerator;
import com.featureiq.dsp.WaveformClassifier;
import com.featureiq.dsp.WaveformProcessor;
import com.featureiq.dsp.WaveformWindowAnalyzer;
import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.OperatingMode;
import com.featureiq.model.PipelineType;
import com.featureiq.model.SystemStatusSnapshot;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.model.WindowAnalysisSummary;
import com.featureiq.util.FeatureIQLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Core Java RMI backend service orchestrating continuous producer-consumer waveform processing,
 * primary Wi-Fi / fallback USB ESP32 streaming, window analysis, baselines, anomaly aggregation,
 * automated reporting, and MySQL persistence.
 */
public class FeatureIQServiceImpl extends UnicastRemoteObject
        implements FeatureIQService, WifiManagementModels.WifiControlHandler {

    private static final Logger LOG = FeatureIQLogger.getLogger(FeatureIQServiceImpl.class);
    private static final long AUTO_REPORT_INTERVAL_MS = 30_000L;

    private final WaveformProcessor processor = new WaveformProcessor();
    private final WaveformClassifier classifier = new WaveformClassifier();
    private final AnomalyDetector anomalyDetector = new AnomalyDetector();
    private final WaveformWindowAnalyzer windowAnalyzer = new WaveformWindowAnalyzer();
    private final AnomalyEpisodeAggregator episodeAggregator = new AnomalyEpisodeAggregator();
    private final BaselineManager baselineManager = new BaselineManager();
    private final ReportGenerator reportGenerator = new ReportGenerator();

    private final CircularWaveformBuffer circularBuffer = new CircularWaveformBuffer(16384);
    private final AnomalyPriorityQueue anomalyQueue = new AnomalyPriorityQueue(500);
    private final ClassificationFeatureLookup featureLookup = new ClassificationFeatureLookup();
    private final WaveformHistoryStore historyStore = new WaveformHistoryStore(3000);
    private final FrameProcessingQueue processingQueue = new FrameProcessingQueue(256);
    private final Map<String, ClassificationResult> edgePredictions = new ConcurrentHashMap<>();

    private final Esp32WifiBridge wifiBridge;
    private final Esp32SerialBridge serialBridge;
    private final WaveformRepository repository;
    private final CloudTelemetryUplink cloudUplink = CloudTelemetryUplink.fromEnvironment();

    private final AtomicBoolean workerRunning = new AtomicBoolean(true);
    private final AtomicBoolean replayRunning = new AtomicBoolean(false);
    private final AtomicBoolean autoDetectEnabled = new AtomicBoolean(false);
    private final AtomicBoolean manualHoldOff = new AtomicBoolean(false);
    private final AtomicBoolean wifiAutoConnectPaused = new AtomicBoolean(false);
    private final AtomicLong framesProcessed = new AtomicLong();
    private final AtomicLong anomaliesDetected = new AtomicLong();
    private final Map<String, Long> nonFiq1CooldownUntil = new ConcurrentHashMap<>();
    private final Set<String> knownPortsLastScan = ConcurrentHashMap.newKeySet();

    private volatile OperatingMode activeMode = OperatingMode.LIVE_ACOUSTIC;
    private volatile String activeSessionId = "";
    private volatile String activeDatasetName = "";
    private volatile String lastError = "";
    private volatile String activeBaselineProfileId = "";
    private volatile long lastAutoReportMillis = System.currentTimeMillis();
    private volatile int framesSinceAutoReport = 0;
    private volatile double avgProcessingMicros = 0.0;
    private volatile boolean buzzerEnabled = false;
    private volatile long lastBuzzerAlertMillis = 0L;

    private volatile Thread replayThread;
    private volatile Thread autoDetectThread;
    private final Thread consumerThread;

    public FeatureIQServiceImpl() throws RemoteException {
        this(selectRepository(), !"false".equalsIgnoreCase(System.getenv("FEATUREIQ_AUTO_DETECT_ESP32")));
    }

    public FeatureIQServiceImpl(WaveformRepository repository) throws RemoteException {
        this(repository, false);
    }

    public FeatureIQServiceImpl(WaveformRepository repository, boolean enableAutoDetect) throws RemoteException {
        this(repository, enableAutoDetect, new Esp32WifiBridge(), new Esp32SerialBridge());
    }

    public FeatureIQServiceImpl(
            WaveformRepository repository,
            boolean enableAutoDetect,
            Esp32WifiBridge wifiBridge,
            Esp32SerialBridge serialBridge) throws RemoteException {
        super(resolveExportPort());
        this.wifiBridge = wifiBridge;
        this.serialBridge = serialBridge;
        this.repository = repository;
        if (repository.isPersistentDatabase()) {
            for (AnomalyEvent ev : repository.findRecentAnomalies(null, 200)) {
                anomalyQueue.offer(ev);
            }
            framesProcessed.set(repository.countTotalFrames());
            anomaliesDetected.set(repository.countTotalAnomalies());
            List<BaselineProfile> storedBaselines = repository.listBaselineProfiles();
            if (!storedBaselines.isEmpty()) {
                this.activeBaselineProfileId = storedBaselines.get(0).getProfileId();
            }
        }
        this.consumerThread = new Thread(this::consumeLoop, "FeatureIQ-ConsumerWorker");
        this.consumerThread.setDaemon(true);
        this.consumerThread.start();
        if (enableAutoDetect) {
            this.autoDetectEnabled.set(true);
            this.wifiBridge.startDiscovery();
            this.autoDetectThread = new Thread(this::autoDetectLoop, "FeatureIQ-Esp32AutoDetector");
            this.autoDetectThread.setDaemon(true);
            this.autoDetectThread.start();
        }
        LOG.info("FeatureIQService initialized. Storage mode: " + repository.getStorageModeLabel()
                + " | ESP32 auto-detect=" + enableAutoDetect);
    }

    private static int resolveExportPort() {
        String env = System.getenv("FEATUREIQ_RMI_OBJECT_PORT");
        if (env != null && !env.isBlank()) {
            return Integer.parseInt(env.trim());
        }
        return 0;
    }

    private static WaveformRepository selectRepository() {
        DbConfig cfg = DbConfig.load();
        if (cfg.configured()) {
            return new AutoReconnectingRepository(cfg);
        }
        return new InMemoryWaveformRepository("MySQL credentials not configured");
    }

    private boolean isHardwareConnected() {
        return wifiBridge.isConnected() || serialBridge.isConnected();
    }

    /**
     * Prefers primary Wi-Fi ESP32 discovery/manual IP, falling back cleanly to USB Serial
     * only when no Wi-Fi stream is active to avoid duplicate acquisition or port contention.
     */
    private void autoDetectLoop() {
        while (workerRunning.get() && autoDetectEnabled.get()) {
            try {
                List<String> currentPorts = serialBridge.listAvailablePorts();
                Set<String> shortNames = new HashSet<>();
                for (String p : currentPorts) {
                    shortNames.add(Esp32SerialBridge.extractShortPortName(p));
                }

                for (String port : shortNames) {
                    if (!knownPortsLastScan.contains(port)) {
                        nonFiq1CooldownUntil.remove(port);
                        if (!replayRunning.get()) {
                            manualHoldOff.set(false);
                        }
                    }
                }
                knownPortsLastScan.retainAll(shortNames);
                knownPortsLastScan.addAll(shortNames);

                if (!isHardwareConnected() && !replayRunning.get() && !manualHoldOff.get()) {
                    // Priority 1: Wi-Fi UDP discovery beacons or manual Wi-Fi IP override (unless paused by user disconnect)
                    if (!wifiAutoConnectPaused.get() && tryAutoConnectWifi()) {
                        Thread.sleep(2000);
                        continue;
                    }

                    // Priority 2: USB Serial fallback (only if Wi-Fi unavailable/paused)
                    long now = System.currentTimeMillis();
                    for (String port : shortNames) {
                        Long cooldown = nonFiq1CooldownUntil.get(port);
                        if (cooldown != null && now < cooldown) {
                            continue;
                        }
                        LOG.info("Wi-Fi ESP32 unavailable; probing USB serial fallback port: " + port);
                        Esp32SerialBridge.ProbeResult probe = serialBridge.probeFiq1Port(port);
                        if (probe.status() == Esp32SerialBridge.ProbeStatus.MATCHED_FIQ1) {
                            LOG.info("Verified FIQ1 USB fallback '" + probe.deviceId() + "' on " + port + "; starting live acquisition.");
                            Thread.sleep(100);
                            if (!isHardwareConnected() && !replayRunning.get() && !manualHoldOff.get()) {
                                startLiveAcquisitionInternal(port, false);
                            }
                            break;
                        } else if (probe.status() == Esp32SerialBridge.ProbeStatus.NOT_FIQ1) {
                            nonFiq1CooldownUntil.put(port, System.currentTimeMillis() + 20_000L);
                        }
                    }
                }
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                LOG.log(Level.FINE, "ESP32 auto-detect scan error", e);
            }
        }
    }

    private boolean tryAutoConnectWifi() throws RemoteException {
        List<Fiq1ProtocolParser.DiscoveryBeacon> beacons = wifiBridge.getDiscoveredDevices();
        for (Fiq1ProtocolParser.DiscoveryBeacon b : beacons) {
            LOG.info("Auto-discovered wireless FIQ1 device '" + b.deviceId() + "' at " + b.endpoint() + " (RSSI " + b.rssi() + " dBm)");
            if (connectWifiInternal(b.ip(), b.tcpPort(), false)) {
                return true;
            }
        }
        String manualIp = wifiBridge.getManualIpOverride();
        if (manualIp != null && !manualIp.isBlank()) {
            int port = wifiBridge.getManualPortOverride();
            Fiq1ProtocolParser.StatusInfo info = wifiBridge.probeEndpoint(manualIp, port, 900);
            if (info != null) {
                LOG.info("Verified manual Wi-Fi FIQ1 device '" + info.deviceId() + "' at " + manualIp + ":" + port);
                return connectWifiInternal(manualIp, port, false);
            }
        }
        return false;
    }

    private void consumeLoop() {
        while (workerRunning.get()) {
            try {
                WaveformSampleFrame frame = processingQueue.take(250);
                if (frame != null) {
                    processInternal(frame);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                lastError = "Frame processing error: " + e.getMessage();
                LOG.log(Level.WARNING, lastError, e);
            }
        }
    }

    private WaveformAnalysisRecord processInternal(WaveformSampleFrame frame) {
        long startNano = System.nanoTime();
        circularBuffer.appendAll(frame.getSamples());
        FrequencySpectrum spectrum = processor.computeSpectrum(frame);
        WaveformFeatures features = processor.extractFeatures(frame, spectrum);

        ClassificationResult edgeOverride = edgePredictions.remove(frame.getFrameId());
        ClassificationResult classification = edgeOverride != null ? edgeOverride : classifier.classify(features);

        boolean feedbackMuted = frame.getSourceLabel() != null && frame.getSourceLabel().contains("BUZZER_SUPPRESSED");
        List<AnomalyEvent> events = feedbackMuted
                ? List.of()
                : anomalyDetector.evaluate(features, frame.getDeviceId());
        for (AnomalyEvent event : events) {
            anomalyQueue.offer(event);
            anomaliesDetected.incrementAndGet();
        }
        if (!events.isEmpty()) {
            episodeAggregator.ingest(events);
            List<AggregatedAnomalyEvent> latestEps = episodeAggregator.snapshotRecent(1);
            if (!latestEps.isEmpty()) {
                repository.saveAnomalyEpisode(latestEps.get(0));
            }
            maybeTriggerHardwareBuzzer(events);
        }

        featureLookup.put(features, classification);
        WaveformAnalysisRecord record = new WaveformAnalysisRecord(frame, spectrum, features, classification, events);
        historyStore.add(record);
        windowAnalyzer.record(record);
        repository.saveAnalysisRecord(record);
        framesProcessed.incrementAndGet();
        if (cloudUplink.isEnabled() && frame.getDataOrigin() == DataOrigin.LIVE_HARDWARE
                && (wifiBridge.isConnected() || serialBridge.isConnected())) {
            String tMode = wifiBridge.isConnected() ? "WIFI_TO_CLOUD" : "USB_TO_CLOUD";
            cloudUplink.enqueueIfLive(frame, tMode, wifiBridge.isConnected() ? wifiBridge.getLastRssi() : 0);
        }

        double elapsedMicros = (System.nanoTime() - startNano) / 1000.0;
        avgProcessingMicros = avgProcessingMicros == 0.0
                ? elapsedMicros
                : (0.90 * avgProcessingMicros + 0.10 * elapsedMicros);

        framesSinceAutoReport++;
        long now = System.currentTimeMillis();
        if (framesSinceAutoReport >= 40 && (now - lastAutoReportMillis) >= AUTO_REPORT_INTERVAL_MS) {
            lastAutoReportMillis = now;
            framesSinceAutoReport = 0;
            generateAndPersistReport("AUTO_WINDOW");
        }
        return record;
    }

    private void maybeTriggerHardwareBuzzer(List<AnomalyEvent> events) {
        if (!buzzerEnabled || !isHardwareConnected()) {
            return;
        }
        boolean significant = false;
        for (AnomalyEvent e : events) {
            if (e.getSeverity() == AnomalyEvent.Severity.CRITICAL || e.getSeverity() == AnomalyEvent.Severity.HIGH) {
                significant = true;
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (significant && (now - lastBuzzerAlertMillis) >= 8_000L) {
            lastBuzzerAlertMillis = now;
            sendHardwareCommand("{\"cmd\":\"BUZZER_ALERT\"}");
        }
    }

    private void sendHardwareCommand(String jsonCmd) {
        if (wifiBridge.isConnected()) {
            wifiBridge.sendCommand(jsonCmd);
        } else if (serialBridge.isConnected()) {
            serialBridge.sendCommand(jsonCmd);
        }
    }

    private AnalysisReport generateAndPersistReport(String generationMode) {
        List<AggregatedAnomalyEvent> eps = episodeAggregator.snapshotRecent(25);
        WindowAnalysisSummary summary = windowAnalyzer.summarizeWindow(windowAnalyzer.getWindowSeconds(), eps.size());
        BaselineComparison comparison = computeComparison(summary);
        AnalysisReport report = reportGenerator.generate(
                activeSessionId,
                activeDatasetName,
                generationMode,
                summary,
                eps,
                comparison
        );
        repository.saveAnalysisReport(report);
        return report;
    }

    private BaselineComparison computeComparison(WindowAnalysisSummary summary) {
        BaselineProfile base = findSelectedBaseline();
        if (base == null || summary == null || summary.getFrameCount() == 0) {
            return null;
        }
        return baselineManager.compare(base, summary);
    }

    private BaselineProfile findSelectedBaseline() {
        String id = activeBaselineProfileId;
        if (id == null || id.isBlank()) {
            return null;
        }
        for (BaselineProfile bp : repository.listBaselineProfiles()) {
            if (id.equals(bp.getProfileId())) {
                return bp;
            }
        }
        return null;
    }

    @Override
    public SystemStatusSnapshot getStatus() throws RemoteException {
        boolean wifiUp = wifiBridge.isConnected();
        boolean usbUp = !wifiUp && serialBridge.isConnected();
        boolean running = replayRunning.get() || wifiUp || usbUp;
        String transport = wifiUp ? "WIFI" : (usbUp ? "USB" : "NONE");
        String deviceStatus = wifiUp ? wifiBridge.getLastStatus() : serialBridge.getLastStatus();
        String err = !wifiBridge.getLastError().isEmpty() && !usbUp ? wifiBridge.getLastError()
                : (!serialBridge.getLastError().isEmpty() ? serialBridge.getLastError() : lastError);

        PipelineType activePipe = activeMode == OperatingMode.RECORDED_SEISMIC_ANALYSIS
                ? PipelineType.SEISMIC : PipelineType.ACOUSTIC;
        AnomalyDetector.GuardDiagnostics diag = anomalyDetector.getDiagnostics(activePipe);

        return new SystemStatusSnapshot(
                wifiUp || usbUp,
                usbUp ? serialBridge.getConnectedPortName() : (wifiUp ? wifiBridge.getConnectedEndpoint() : ""),
                true,
                repository.isPersistentDatabase(),
                repository.getStorageModeLabel(),
                activeMode,
                running,
                framesProcessed.get(),
                anomaliesDetected.get(),
                activeSessionId,
                activeDatasetName,
                deviceStatus,
                err,
                transport,
                wifiUp,
                wifiBridge.getConnectedEndpoint(),
                wifiBridge.getLastRssi(),
                diag.poisoningBlockedCount(),
                diag.suppressedTransientCount(),
                diag.baselineFrozen(),
                avgProcessingMicros,
                buzzerEnabled
        );
    }

    @Override
    public List<WaveformAnalysisRecord> getRecentRecords(int limit) throws RemoteException {
        return historyStore.getRecent(Math.max(1, limit));
    }

    @Override
    public List<WaveformAnalysisRecord> queryDatabaseHistory(
            PipelineType pipelineType, DataOrigin dataOrigin, String predictedLabel, int limit)
            throws RemoteException {
        return repository.findRecentRecords(pipelineType, dataOrigin, predictedLabel, Math.max(1, limit));
    }

    @Override
    public List<AnomalyEvent> getPrioritizedAnomalies(int limit) throws RemoteException {
        List<AnomalyEvent> ordered = anomalyQueue.snapshotOrdered();
        if (ordered.size() <= limit) {
            return ordered;
        }
        return new ArrayList<>(ordered.subList(0, Math.max(0, limit)));
    }

    @Override
    public List<AggregatedAnomalyEvent> getAggregatedAnomalies(int limit) throws RemoteException {
        List<AggregatedAnomalyEvent> live = episodeAggregator.snapshotRecent(Math.max(1, limit));
        if (!live.isEmpty()) {
            return live;
        }
        return repository.findRecentAnomalyEpisodes(Math.max(1, limit));
    }

    @Override
    public Map<String, Integer> getLabelDistribution() throws RemoteException {
        return featureLookup.getLabelDistribution();
    }

    @Override
    public double[] getCircularBufferSnapshot(int sampleCount) throws RemoteException {
        return circularBuffer.readLatest(sampleCount);
    }

    @Override
    public List<String> listAvailableDatasets(PipelineType pipelineType) throws RemoteException {
        List<String> files = new ArrayList<>();
        for (Path replayDir : resolveDatasetsDirs(pipelineType)) {
            try (Stream<Path> stream = Files.list(replayDir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .filter(n -> n.endsWith(".wav") || n.endsWith(".csv"))
                        .forEach(files::add);
            } catch (IOException e) {
                LOG.log(Level.WARNING, "Failed listing datasets in " + replayDir, e);
            }
        }
        files.sort(String::compareTo);
        return Collections.unmodifiableList(files);
    }

    private List<Path> resolveDatasetsDirs(PipelineType pipelineType) {
        List<String> subs = pipelineType == PipelineType.ACOUSTIC
                ? List.of("acoustic/replay", "mimii/replay")
                : List.of("seismic/replay");
        List<Path> dirs = new ArrayList<>();
        for (String sub : subs) {
            Path[] candidates = {
                    Path.of("datasets", sub),
                    Path.of("../datasets", sub),
                    Path.of(System.getProperty("user.home"), "FeatureIQ", "datasets", sub)
            };
            for (Path p : candidates) {
                if (Files.isDirectory(p)) {
                    dirs.add(p);
                    break;
                }
            }
        }
        return dirs;
    }

    private Path resolveDatasetFile(PipelineType pipelineType, String datasetName) {
        for (Path dir : resolveDatasetsDirs(pipelineType)) {
            Path candidate = dir.resolve(datasetName);
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    @Override
    public List<String> listSerialPorts() throws RemoteException {
        return serialBridge.listAvailablePorts();
    }

    @Override
    public List<String> listDiscoveredWifiDevices() throws RemoteException {
        List<String> out = new ArrayList<>();
        for (Fiq1ProtocolParser.DiscoveryBeacon b : wifiBridge.getDiscoveredDevices()) {
            out.add("WIFI: " + b.endpoint() + " (" + b.deviceId() + ", " + b.rssi() + " dBm)");
        }
        String manualIp = wifiBridge.getManualIpOverride();
        if (manualIp != null && !manualIp.isBlank()) {
            String manualEntry = "WIFI_MANUAL: " + manualIp + ":" + wifiBridge.getManualPortOverride();
            if (out.stream().noneMatch(s -> s.contains(manualIp))) {
                out.add(manualEntry);
            }
        }
        return out;
    }

    @Override
    public synchronized boolean connectWifiDevice(String ipAddress, int port) throws RemoteException {
        manualHoldOff.set(false);
        wifiAutoConnectPaused.set(false);
        int effPort = port > 0 ? port : Esp32WifiBridge.DEFAULT_STREAM_PORT;
        wifiBridge.setManualEndpoint(ipAddress, effPort);
        return connectWifiWithVerification(ipAddress, effPort).success();
    }

    private synchronized boolean connectWifiInternal(String ipAddress, int port, boolean explicitUserRequest)
            throws RemoteException {
        stopAcquisitionInternal(false);
        String cleanIp = ipAddress == null ? "" : ipAddress.trim();
        String endpoint = cleanIp + ":" + port;
        String sessionId = "LIVE-WIFI-" + UUID.randomUUID().toString().substring(0, 8);
        String deviceId = "ESP32-INMP441-01";
        this.activeMode = OperatingMode.LIVE_ACOUSTIC;
        this.activeSessionId = sessionId;
        this.activeDatasetName = "WIFI " + endpoint;
        this.anomalyDetector.reset(PipelineType.ACOUSTIC);
        this.windowAnalyzer.clear();
        this.lastAutoReportMillis = System.currentTimeMillis();
        this.framesSinceAutoReport = 0;

        repository.registerDevice(deviceId, "ESP32-WROOM-32 + INMP441 (Wi-Fi)", "ESP32-WROOM-32", "2.0.0");
        repository.createSession(sessionId, deviceId, PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                16000.0, "WIFI:" + endpoint);

        boolean connected = wifiBridge.connect(
                cleanIp,
                port,
                sessionId,
                (frame, edgePred) -> {
                    if (edgePred != null) {
                        edgePredictions.put(frame.getFrameId(), edgePred);
                    }
                    processingQueue.enqueue(frame);
                },
                status -> LOG.info("ESP32 Wi-Fi Status: " + status),
                () -> {
                    repository.endSession(sessionId);
                    LOG.info("ESP32 Wi-Fi disconnected; session ended (" + sessionId + "). Waiting for reconnect.");
                }
        );
        if (!connected) {
            this.lastError = wifiBridge.getLastError();
            repository.endSession(sessionId);
        } else {
            this.lastError = "";
        }
        return connected;
    }

    @Override
    public synchronized void startRecordedReplay(OperatingMode mode, String datasetName) throws RemoteException {
        if (mode == OperatingMode.LIVE_ACOUSTIC) {
            throw new RemoteException("Use startLiveAcquisition or connectWifiDevice for LIVE_ACOUSTIC mode");
        }
        manualHoldOff.set(true);
        stopAcquisitionInternal(true);

        PipelineType pipeline = mode.getPipelineType();
        Path targetFile = resolveDatasetFile(pipeline, datasetName);
        if (targetFile == null || !Files.exists(targetFile)) {
            throw new RemoteException("Dataset file not found: " + datasetName);
        }

        String sessionId = "REPLAY-" + pipeline.name() + "-" + UUID.randomUUID().toString().substring(0, 8);
        String deviceId = pipeline == PipelineType.ACOUSTIC ? "REPLAY-ACOUSTIC-01" : "REPLAY-SEISMIC-01";

        List<WaveformSampleFrame> frames;
        try {
            frames = DatasetLoader.loadFrames(targetFile, pipeline, sessionId, deviceId, DatasetLoader.DEFAULT_FRAME_SIZE);
        } catch (IOException e) {
            lastError = "Dataset load failed: " + e.getMessage();
            throw new RemoteException(lastError, e);
        }
        if (frames.isEmpty()) {
            throw new RemoteException("No complete 512-sample frames in dataset: " + datasetName);
        }

        this.activeMode = mode;
        this.activeSessionId = sessionId;
        this.activeDatasetName = datasetName;
        this.lastError = "";
        this.anomalyDetector.reset(pipeline);
        this.windowAnalyzer.clear();
        this.lastAutoReportMillis = System.currentTimeMillis();
        this.framesSinceAutoReport = 0;

        repository.registerDevice(deviceId, "Recorded Dataset Replay Engine", "VIRTUAL_DATASET_PLAYER", "1.0.0");
        repository.createSession(sessionId, deviceId, pipeline, DataOrigin.RECORDED_DATASET,
                frames.get(0).getSampleRateHz(), datasetName);

        replayRunning.set(true);
        replayThread = new Thread(() -> {
            try {
                long sleepMs = pipeline == PipelineType.ACOUSTIC ? 40L : 80L;
                for (WaveformSampleFrame f : frames) {
                    if (!replayRunning.get()) {
                        break;
                    }
                    processingQueue.enqueue(f);
                    Thread.sleep(sleepMs);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                replayRunning.set(false);
                repository.endSession(sessionId);
            }
        }, "FeatureIQ-ReplayStreamer");
        replayThread.setDaemon(true);
        replayThread.start();
    }

    @Override
    public synchronized boolean startLiveAcquisition(String sourceSpec) throws RemoteException {
        manualHoldOff.set(false);
        if (sourceSpec != null && sourceSpec.startsWith("WIFI")) {
            String cleaned = sourceSpec.replaceFirst("^WIFI(?:_MANUAL)?:\\s*", "");
            String hostPort = cleaned.split("\\s+")[0];
            String[] parts = hostPort.split(":");
            String ip = parts[0];
            int port = parts.length > 1 ? parsePortSafe(parts[1], Esp32WifiBridge.DEFAULT_STREAM_PORT)
                    : Esp32WifiBridge.DEFAULT_STREAM_PORT;
            return connectWifiInternal(ip, port, true);
        }
        return startLiveAcquisitionInternal(sourceSpec, true);
    }

    private int parsePortSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private synchronized boolean startLiveAcquisitionInternal(String serialPortName, boolean explicitUserRequest)
            throws RemoteException {
        stopAcquisitionInternal(explicitUserRequest);
        String shortPort = Esp32SerialBridge.extractShortPortName(serialPortName);
        String sessionId = "LIVE-USB-" + UUID.randomUUID().toString().substring(0, 8);
        String deviceId = "ESP32-INMP441-01";
        this.activeMode = OperatingMode.LIVE_ACOUSTIC;
        this.activeSessionId = sessionId;
        this.activeDatasetName = shortPort;
        this.anomalyDetector.reset(PipelineType.ACOUSTIC);
        this.windowAnalyzer.clear();
        this.lastAutoReportMillis = System.currentTimeMillis();
        this.framesSinceAutoReport = 0;

        repository.registerDevice(deviceId, "ESP32-WROOM-32 + INMP441 (USB Fallback)", "ESP32-WROOM-32", "2.0.0");
        repository.createSession(sessionId, deviceId, PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE,
                16000.0, shortPort);

        boolean connected = serialBridge.connect(
                shortPort,
                sessionId,
                (frame, edgePred) -> {
                    if (edgePred != null) {
                        edgePredictions.put(frame.getFrameId(), edgePred);
                    }
                    processingQueue.enqueue(frame);
                },
                status -> LOG.info("ESP32 USB Status: " + status),
                () -> {
                    repository.endSession(sessionId);
                    LOG.info("ESP32 USB disconnected; session ended (" + sessionId + "). Waiting for reconnect.");
                }
        );
        if (!connected) {
            this.lastError = serialBridge.getLastError();
            repository.endSession(sessionId);
        } else {
            this.lastError = "";
        }
        return connected;
    }

    @Override
    public synchronized void stopAcquisition() throws RemoteException {
        manualHoldOff.set(true);
        stopAcquisitionInternal(true);
    }

    @Override
    public synchronized WifiManagementModels.WifiManagementStatus getWifiManagementStatus() {
        boolean wifiUp = wifiBridge.isConnected();
        boolean usbUp = !wifiUp && serialBridge.isConnected();
        if (serialBridge.isConnected() && serialBridge.getLatestStatusInfo() == null) {
            serialBridge.requestStatusRefresh();
        }
        Fiq1ProtocolParser.StatusInfo statusInfo = wifiUp
                ? wifiBridge.getLatestStatusInfo()
                : serialBridge.getLatestStatusInfo();
        List<String> discovered = new ArrayList<>();
        try {
            discovered.addAll(listDiscoveredWifiDevices());
        } catch (RemoteException ignored) {
        }
        String transport = wifiUp ? "WIFI" : (usbUp ? "USB" : "NONE");
        return new WifiManagementModels.WifiManagementStatus(
                transport,
                serialBridge.isConnected(),
                serialBridge.getConnectedPortName(),
                wifiUp,
                wifiBridge.getConnectedEndpoint(),
                statusInfo,
                discovered,
                lastError
        );
    }

    @Override
    public WifiManagementModels.WifiActionOutcome provisionWifiOverUsb(String ssid, char[] password) {
        return provisionWifiOverUsb(ssid, password, 15_000L);
    }

    public WifiManagementModels.WifiActionOutcome provisionWifiOverUsb(
            String ssid, char[] password, long waitTimeoutMs) {
        if (ssid == null || ssid.isBlank()) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "INVALID_SSID", "SSID cannot be blank.", getWifiManagementStatus());
        }
        manualHoldOff.set(false);
        wifiAutoConnectPaused.set(false);

        if (!ensureUsbReadyForProvisioning()) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "USB_NOT_CONNECTED",
                    "ESP32 USB serial connection is required to provision SET_WIFI credentials safely without exposing keys over Wi-Fi.",
                    getWifiManagementStatus());
        }

        byte[] cmdBytes = Fiq1ProtocolParser.buildSetWifiCommandBytes(ssid.trim(), password);
        boolean sent = serialBridge.sendSensitiveCommand(cmdBytes);
        if (!sent) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "SERIAL_WRITE_FAILED",
                    "Failed writing SET_WIFI command to USB serial port.", getWifiManagementStatus());
        }

        // Poll StatusInfo while preserving live USB acquisition uninterrupted
        long deadline = System.currentTimeMillis() + Math.max(1000L, waitTimeoutMs);
        Fiq1ProtocolParser.StatusInfo confirmed = null;
        while (System.currentTimeMillis() < deadline && serialBridge.isConnected()) {
            serialBridge.requestStatusRefresh();
            try {
                Thread.sleep(450L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            Fiq1ProtocolParser.StatusInfo st = serialBridge.getLatestStatusInfo();
            if (st != null && st.wifiConnected() && st.ip() != null && !st.ip().isBlank()) {
                confirmed = st;
                break;
            }
        }

        if (confirmed == null) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "WIFI_ASSOC_TIMEOUT",
                    "ESP32 did not associate with Wi-Fi within timeout (verify SSID/password or router signal). Live USB acquisition remains active.",
                    getWifiManagementStatus());
        }

        return connectWifiWithVerification(confirmed.ip(), confirmed.tcpPort());
    }

    @Override
    public synchronized WifiManagementModels.WifiActionOutcome connectWifiWithVerification(String ip, int port) {
        String cleanIp = ip == null ? "" : ip.trim();
        int effPort = port > 0 ? port : Esp32WifiBridge.DEFAULT_STREAM_PORT;
        if (cleanIp.isBlank()) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "INVALID_IP", "Target ESP32 Wi-Fi IP address is required.", getWifiManagementStatus());
        }
        manualHoldOff.set(false);
        wifiAutoConnectPaused.set(false);

        // Verify wireless FIQ1 TCP endpoint BEFORE tearing down working USB acquisition
        Fiq1ProtocolParser.StatusInfo probe = wifiBridge.probeEndpoint(cleanIp, effPort, 2000);
        if (probe == null) {
            try {
                Thread.sleep(350L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            probe = wifiBridge.probeEndpoint(cleanIp, effPort, 2000);
        }
        if (probe == null) {
            lastError = "Wireless FIQ1 verification failed at " + cleanIp + ":" + effPort;
            return new WifiManagementModels.WifiActionOutcome(
                    false, "WIRELESS_PROBE_FAILED",
                    "Could not verify wireless FIQ1 TCP endpoint at " + cleanIp + ":" + effPort
                            + ". Existing acquisition remains unchanged.",
                    getWifiManagementStatus());
        }

        String priorUsbPort = serialBridge.isConnected() ? serialBridge.getConnectedPortName() : "";
        wifiBridge.setManualEndpoint(cleanIp, effPort);

        try {
            boolean connected = connectWifiInternal(cleanIp, effPort, false);
            if (connected) {
                // Confirm stream socket remains healthy right after handover
                long confirmDeadline = System.currentTimeMillis() + 300L;
                while (System.currentTimeMillis() < confirmDeadline && wifiBridge.isConnected()) {
                    try {
                        Thread.sleep(60L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                connected = wifiBridge.isConnected();
            }

            if (connected) {
                lastError = "";
                return new WifiManagementModels.WifiActionOutcome(
                        true, "WIFI_CONNECTED",
                        "Verified FIQ1 wireless stream active at " + cleanIp + ":" + effPort
                                + (probe.rssi() != 0 ? " (RSSI " + probe.rssi() + " dBm)" : ""),
                        getWifiManagementStatus());
            }
        } catch (RemoteException ex) {
            lastError = "Wi-Fi handover error: " + ex.getMessage();
        }

        // Handover failed: automatically restore USB acquisition if USB was active
        wifiBridge.disconnect();
        if (!priorUsbPort.isBlank()) {
            try {
                boolean usbRestored = startLiveAcquisitionInternal(priorUsbPort, false);
                if (usbRestored) {
                    return new WifiManagementModels.WifiActionOutcome(
                            false, "HANDOVER_RESTORED_USB",
                            "Wireless handover to " + cleanIp + ":" + effPort
                                    + " failed; automatically restored live USB acquisition on " + priorUsbPort + ".",
                            getWifiManagementStatus());
                }
            } catch (RemoteException ignored) {
            }
        }
        return new WifiManagementModels.WifiActionOutcome(
                false, "WIFI_HANDOVER_FAILED",
                "Unable to establish wireless FIQ1 stream at " + cleanIp + ":" + effPort + ".",
                getWifiManagementStatus());
    }

    @Override
    public synchronized WifiManagementModels.WifiActionOutcome disconnectWifiGracefully() {
        wifiAutoConnectPaused.set(true);
        wifiBridge.disconnect();
        if (tryRestoreUsbFallback()) {
            return new WifiManagementModels.WifiActionOutcome(
                    true, "WIFI_DISCONNECTED_USB_RESTORED",
                    "Disconnected Wi-Fi stream and restored live USB fallback acquisition.",
                    getWifiManagementStatus());
        }
        manualHoldOff.set(true);
        return new WifiManagementModels.WifiActionOutcome(
                true, "WIFI_DISCONNECTED",
                "Disconnected Wi-Fi stream (no USB ESP32 available for fallback).",
                getWifiManagementStatus());
    }

    @Override
    public synchronized WifiManagementModels.WifiActionOutcome clearSavedWifiOverUsb() {
        wifiAutoConnectPaused.set(true);
        wifiBridge.setManualEndpoint("", Esp32WifiBridge.DEFAULT_STREAM_PORT);
        wifiBridge.clearDiscoveredDevices();
        if (!serialBridge.isConnected() && wifiBridge.isConnected()) {
            wifiBridge.disconnect();
            tryRestoreUsbFallback();
        } else if (!serialBridge.isConnected()) {
            ensureUsbReadyForProvisioning();
        }
        if (!serialBridge.isConnected()) {
            return new WifiManagementModels.WifiActionOutcome(
                    false, "USB_NOT_CONNECTED",
                    "Connect ESP32 via USB to transmit CLEAR_WIFI safely.",
                    getWifiManagementStatus());
        }
        serialBridge.sendCommand(Fiq1ProtocolParser.buildClearWifiCommand());
        try {
            Thread.sleep(250L);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        serialBridge.requestStatusRefresh();
        return new WifiManagementModels.WifiActionOutcome(
                true, "WIFI_CLEARED",
                "Sent CLEAR_WIFI over USB; NVS Wi-Fi credentials cleared while USB acquisition remains active.",
                getWifiManagementStatus());
    }

    private boolean ensureUsbReadyForProvisioning() {
        if (serialBridge.isConnected()) {
            return true;
        }
        if (wifiBridge.isConnected()) {
            return false;
        }
        return tryRestoreUsbFallback();
    }

    private boolean tryRestoreUsbFallback() {
        for (String portSpec : serialBridge.listAvailablePorts()) {
            String shortName = Esp32SerialBridge.extractShortPortName(portSpec);
            Esp32SerialBridge.ProbeResult probe = serialBridge.probeFiq1Port(shortName);
            if (probe.status() == Esp32SerialBridge.ProbeStatus.MATCHED_FIQ1) {
                try {
                    if (startLiveAcquisitionInternal(shortName, false)) {
                        return true;
                    }
                } catch (RemoteException ignored) {
                }
            }
        }
        return false;
    }

    private synchronized void stopAcquisitionInternal(boolean markManualHoldOff) {
        if (markManualHoldOff) {
            manualHoldOff.set(true);
        }
        replayRunning.set(false);
        if (replayThread != null) {
            replayThread.interrupt();
            replayThread = null;
        }
        wifiBridge.disconnect();
        serialBridge.disconnect();
        if (!activeSessionId.isEmpty()) {
            repository.endSession(activeSessionId);
        }
    }

    @Override
    public WaveformAnalysisRecord processFrameSynchronously(WaveformSampleFrame frame) throws RemoteException {
        if (frame == null) {
            throw new RemoteException("Frame must not be null");
        }
        repository.registerDevice(frame.getDeviceId(), "Sync Device", "TEST_OR_CLIENT", "2.0.0");
        repository.createSession(frame.getSessionId(), frame.getDeviceId(), frame.getPipelineType(),
                frame.getDataOrigin(), frame.getSampleRateHz(), frame.getSourceLabel());
        return processInternal(frame);
    }

    @Override
    public void setAnalysisWindowSeconds(int seconds) throws RemoteException {
        try {
            windowAnalyzer.setWindowSeconds(seconds);
        } catch (IllegalArgumentException e) {
            throw new RemoteException(e.getMessage(), e);
        }
    }

    @Override
    public WindowAnalysisSummary getWindowSummary() throws RemoteException {
        return windowAnalyzer.summarizeWindow(windowAnalyzer.getWindowSeconds(),
                episodeAggregator.snapshotRecent(50).size());
    }

    @Override
    public BaselineProfile recordBaseline(String profileName, String notes) throws RemoteException {
        List<WaveformAnalysisRecord> windowRecs =
                windowAnalyzer.snapshotRecordsForWindow(windowAnalyzer.getWindowSeconds());
        if (windowRecs.isEmpty()) {
            windowRecs = historyStore.getRecent(50);
        }
        if (windowRecs.isEmpty()) {
            throw new RemoteException("No analyzed frames available to create a baseline profile.");
        }
        BaselineProfile profile = baselineManager.createBaseline(profileName, windowRecs, notes);
        repository.saveBaselineProfile(profile);
        this.activeBaselineProfileId = profile.getProfileId();
        return profile;
    }

    @Override
    public List<BaselineProfile> listBaselines() throws RemoteException {
        return repository.listBaselineProfiles();
    }

    @Override
    public void setActiveBaseline(String profileId) throws RemoteException {
        this.activeBaselineProfileId = profileId == null ? "" : profileId.trim();
    }

    @Override
    public BaselineComparison getActiveBaselineComparison() throws RemoteException {
        WindowAnalysisSummary summary = getWindowSummary();
        return computeComparison(summary);
    }

    @Override
    public AnalysisReport generateAnalysisReportNow() throws RemoteException {
        return generateAndPersistReport("ON_DEMAND");
    }

    @Override
    public List<AnalysisReport> getRecentAnalysisReports(int limit) throws RemoteException {
        return repository.findRecentAnalysisReports(Math.max(1, limit));
    }

    @Override
    public String exportReportText(String reportId) throws RemoteException {
        AnalysisReport target = findReportByIdOrLatest(reportId);
        return reportGenerator.formatAsText(target);
    }

    @Override
    public String exportReportCsv(String reportId) throws RemoteException {
        AnalysisReport target = findReportByIdOrLatest(reportId);
        return reportGenerator.formatAsCsv(target);
    }

    @Override
    public synchronized void setBuzzerEnabled(boolean enabled) throws RemoteException {
        this.buzzerEnabled = enabled;
        sendHardwareCommand("{\"cmd\":\"SET_BUZZER\",\"enabled\":" + (enabled ? "true" : "false") + "}");
    }

    private AnalysisReport findReportByIdOrLatest(String reportId) throws RemoteException {
        List<AnalysisReport> recent = repository.findRecentAnalysisReports(50);
        if (reportId != null && !reportId.isBlank()) {
            for (AnalysisReport r : recent) {
                if (reportId.equals(r.getReportId())) {
                    return r;
                }
            }
        }
        if (!recent.isEmpty()) {
            return recent.get(0);
        }
        return generateAndPersistReport("ON_DEMAND");
    }

    public AnomalyDetector.GuardDiagnostics getGuardDiagnostics(PipelineType pipelineType) {
        return anomalyDetector.getDiagnostics(pipelineType == null ? PipelineType.ACOUSTIC : pipelineType);
    }

    public void shutdown() {
        autoDetectEnabled.set(false);
        if (autoDetectThread != null) {
            autoDetectThread.interrupt();
        }
        try {
            stopAcquisition();
        } catch (RemoteException ignored) {
        }
        wifiBridge.shutdown();
        cloudUplink.close();
        workerRunning.set(false);
        consumerThread.interrupt();
        if (repository instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
