package com.featureiq.cloud;

import com.featureiq.db.AutoReconnectingRepository;
import com.featureiq.db.DbConfig;
import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.db.WaveformRepository;
import com.featureiq.dsp.AnomalyDetector;
import com.featureiq.dsp.DatasetLoader;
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
import com.featureiq.rmi.FeatureIQServiceImpl;
import com.featureiq.util.FeatureIQLogger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Public HTTPS-ready REST backend wrapping FeatureIQ's existing Java DSP, Edge AI, Saabas XAI,
 * safeguarded adaptive baselines, report generator, and self-healing MySQL/TiDB persistence.
 * Exposes read-only scientific dashboard APIs, public recorded-dataset demo replay,
 * bearer-authenticated live ESP32 telemetry ingestion, and separate admin-authenticated controls.
 */
public final class FeatureIQCloudServer implements AutoCloseable {

    private static final Logger LOG = FeatureIQLogger.getLogger(FeatureIQCloudServer.class);
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final long HARDWARE_ONLINE_TTL_MS = 20_000L;
    private static final long VISITOR_ACTIVE_TTL_MS = 45_000L;
    private static final int MAX_BODY_BYTES = 131_072;

    private final FeatureIQServiceImpl engine;
    private final WaveformRepository repository;
    private final HttpServer server;
    private final String telemetryToken;
    private final String adminToken;
    private final List<String> allowedOrigins;
    private final long startedAtMs = System.currentTimeMillis();

    private final Object replayLock = new Object();
    private volatile OperatingMode requestedMode = OperatingMode.RECORDED_ACOUSTIC_REPLAY;
    private volatile String activeDatasetName = "";
    private volatile List<WaveformSampleFrame> loadedReplayFrames = List.of();
    private final AtomicInteger replayCursor = new AtomicInteger(0);

    private volatile long lastHardwareTelemetryMs = 0L;
    private volatile long liveFramesIngested = 0L;
    private volatile String hardwareTransport = "OFFLINE";
    private volatile String hardwareDeviceId = "ESP32-INMP441-01";
    private volatile int hardwareRssi = 0;
    private volatile long lastVisitorActivityMs = System.currentTimeMillis();
    private volatile WaveformAnalysisRecord latestRecord;

    private volatile boolean stepperRunning = true;
    private final Thread replayStepperThread;

    public FeatureIQCloudServer(
            int port,
            WaveformRepository repository,
            String telemetryToken,
            String adminToken,
            String allowedOriginsCsv) throws IOException {
        this.repository = repository;
        this.engine = new FeatureIQServiceImpl(repository, false);
        this.telemetryToken = telemetryToken == null ? "" : telemetryToken.trim();
        this.adminToken = adminToken == null ? "" : adminToken.trim();
        this.allowedOrigins = parseAllowedOrigins(allowedOriginsCsv);

        warmUpDefaultRecordedDemo();

        this.server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 64);
        this.server.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "FeatureIQ-CloudHttp");
            t.setDaemon(true);
            return t;
        }));
        registerRoutes();
        this.server.start();

        this.replayStepperThread = new Thread(this::stepperLoop, "FeatureIQ-CloudReplayStepper");
        this.replayStepperThread.setDaemon(true);
        this.replayStepperThread.start();

        LOG.info("FeatureIQ Cloud Server listening on 0.0.0.0:" + getPort()
                + " | Storage=" + repository.getStorageModeLabel()
                + " | TelemetryAuth=" + (!this.telemetryToken.isEmpty() ? "ENABLED" : "DISABLED")
                + " | AdminAuth=" + (!this.adminToken.isEmpty() ? "ENABLED" : "DISABLED"));
    }

    public static void main(String[] args) throws Exception {
        int port = parseIntEnv("PORT", parseIntEnv("FEATUREIQ_CLOUD_PORT", 8080));
        DbConfig dbConfig = DbConfig.load();
        WaveformRepository repo = dbConfig.configured()
                ? new AutoReconnectingRepository(dbConfig)
                : new InMemoryWaveformRepository("Cloud DB env vars not set");

        FeatureIQCloudServer cloud = new FeatureIQCloudServer(
                port,
                repo,
                System.getenv("FEATUREIQ_TELEMETRY_TOKEN"),
                System.getenv("FEATUREIQ_ADMIN_TOKEN"),
                System.getenv().getOrDefault("FEATUREIQ_ALLOWED_ORIGINS",
                        "https://siddharth070707.github.io,http://localhost:8080,http://127.0.0.1:8080,http://localhost:5500")
        );
        Runtime.getRuntime().addShutdownHook(new Thread(cloud::close));
        Thread.currentThread().join();
    }

    private void registerRoutes() {
        server.createContext("/api/health", this::handleHealth);
        server.createContext("/api/state", this::handleState);
        server.createContext("/api/datasets", this::handleDatasets);
        server.createContext("/api/benchmarks", this::handleBenchmarks);
        server.createContext("/api/reports/export", this::handleReportExport);
        server.createContext("/api/reports", this::handleReportsList);
        server.createContext("/api/history", this::handleHistory);
        server.createContext("/api/demo/replay", this::handleDemoReplay);
        server.createContext("/api/telemetry/ingest", this::handleTelemetryIngest);
        server.createContext("/api/admin/baseline", this::handleAdminAction);
        server.createContext("/", this::handleRootOrStatic);
    }

    private void warmUpDefaultRecordedDemo() {
        try {
            List<String> datasets = engine.listAvailableDatasets(PipelineType.ACOUSTIC);
            if (!datasets.isEmpty()) {
                String preferred = datasets.stream()
                        .filter(d -> d.contains("MIMII_fan_abnormal") || d.contains("TONAL_ALARM"))
                        .findFirst()
                        .orElse(datasets.get(0));
                loadRecordedDataset(OperatingMode.RECORDED_ACOUSTIC_REPLAY, preferred, 25);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Initial demo warm-up notice: " + e.getMessage());
        }
    }

    private void loadRecordedDataset(OperatingMode mode, String datasetName, int preloadFrames) throws Exception {
        PipelineType pipe = mode.getPipelineType();
        Path file = resolveDatasetFile(pipe, datasetName);
        if (file == null || !Files.exists(file)) {
            throw new IllegalArgumentException("Dataset not found: " + datasetName);
        }
        String sessionId = "CLOUD-REPLAY-" + UUID.randomUUID().toString().substring(0, 8);
        List<WaveformSampleFrame> frames = DatasetLoader.loadFrames(file, pipe, sessionId, "CLOUD-DATASET-PLAYER", 512);
        if (frames.isEmpty()) {
            throw new IllegalStateException("No 512-sample frames in dataset: " + datasetName);
        }
        synchronized (replayLock) {
            this.requestedMode = mode;
            this.activeDatasetName = datasetName;
            this.loadedReplayFrames = frames;
            this.replayCursor.set(0);
        }
        int seedCount = Math.min(preloadFrames, frames.size());
        for (int i = 0; i < seedCount; i++) {
            stepSingleRecordedFrame();
        }
    }

    private void stepperLoop() {
        while (stepperRunning) {
            try {
                long now = System.currentTimeMillis();
                boolean hwLive = isHardwareOnline(now);
                boolean visitorActive = (now - lastVisitorActivityMs) <= VISITOR_ACTIVE_TTL_MS;
                if (!hwLive && visitorActive && requestedMode != OperatingMode.LIVE_ACOUSTIC
                        && !loadedReplayFrames.isEmpty()) {
                    stepSingleRecordedFrame();
                }
                Thread.sleep(280L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                LOG.log(Level.FINE, "Replay stepper notice: " + e.getMessage());
            }
        }
    }

    private void stepSingleRecordedFrame() throws RemoteException {
        List<WaveformSampleFrame> frames;
        int idx;
        String srcName;
        synchronized (replayLock) {
            frames = loadedReplayFrames;
            if (frames.isEmpty()) {
                return;
            }
            idx = replayCursor.getAndUpdate(c -> (c + 1) >= frames.size() ? 0 : c + 1);
            srcName = activeDatasetName;
        }
        WaveformSampleFrame base = frames.get(idx);
        WaveformSampleFrame fresh = new WaveformSampleFrame(
                "FRM-" + UUID.randomUUID().toString().substring(0, 8),
                base.getSessionId(),
                base.getDeviceId(),
                idx + 1L,
                System.currentTimeMillis(),
                base.getSampleRateHz(),
                base.getSamples(),
                base.getPipelineType(),
                DataOrigin.RECORDED_DATASET,
                srcName
        );
        this.latestRecord = engine.processFrameSynchronously(fresh);
    }

    private boolean isHardwareOnline(long nowMs) {
        return lastHardwareTelemetryMs > 0L && (nowMs - lastHardwareTelemetryMs) <= HARDWARE_ONLINE_TTL_MS;
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method not allowed"));
            return;
        }
        long now = System.currentTimeMillis();
        boolean hwOnline = isHardwareOnline(now);
        SystemStatusSnapshot st = engine.getStatus();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("service", "FeatureIQ Cloud Backend");
        body.put("uptimeMs", now - startedAtMs);
        body.put("databaseConnected", repository.isPersistentDatabase());
        body.put("databaseMode", repository.getStorageModeLabel());
        body.put("hardwareOnline", hwOnline);
        body.put("hardwareTransport", hwOnline ? hardwareTransport : "OFFLINE");
        body.put("activeMode", hwOnline ? OperatingMode.LIVE_ACOUSTIC.name() : requestedMode.name());
        body.put("dataOrigin", hwOnline ? DataOrigin.LIVE_HARDWARE.name() : DataOrigin.RECORDED_DATASET.name());
        body.put("framesProcessed", st.getFramesProcessed());
        sendJson(ex, 200, body);
    }

    private void handleState(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "Method not allowed"));
            return;
        }
        lastVisitorActivityMs = System.currentTimeMillis();
        if (latestRecord == null && !loadedReplayFrames.isEmpty()) {
            try {
                stepSingleRecordedFrame();
            } catch (Exception ignored) {
            }
        }
        long now = System.currentTimeMillis();
        boolean hwOnline = isHardwareOnline(now);
        SystemStatusSnapshot st = engine.getStatus();
        WindowAnalysisSummary win = engine.getWindowSummary();
        BaselineComparison baselineCmp = engine.getActiveBaselineComparison();
        List<AggregatedAnomalyEvent> episodes = engine.getAggregatedAnomalies(12);
        List<AnomalyEvent> anomalies = engine.getPrioritizedAnomalies(15);
        List<AnalysisReport> reports = engine.getRecentAnalysisReports(5);

        PipelineType activePipe = (hwOnline || requestedMode == OperatingMode.RECORDED_ACOUSTIC_REPLAY)
                ? PipelineType.ACOUSTIC : PipelineType.SEISMIC;
        AnomalyDetector.GuardDiagnostics guard = engine.getGuardDiagnostics(activePipe);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("timestampMs", now);
        payload.put("hardwareOnline", hwOnline);
        payload.put("awaitingHardware", requestedMode == OperatingMode.LIVE_ACOUSTIC && !hwOnline);
        payload.put("activeMode", hwOnline ? "LIVE_ESP32" : (requestedMode == OperatingMode.RECORDED_SEISMIC_ANALYSIS
                ? "RECORDED_SEISMIC" : (requestedMode == OperatingMode.LIVE_ACOUSTIC ? "LIVE_ESP32" : "RECORDED_ACOUSTIC")));
        payload.put("dataOrigin", hwOnline ? DataOrigin.LIVE_HARDWARE.name()
                : (latestRecord != null ? latestRecord.getClassification().getDataOrigin().name() : DataOrigin.RECORDED_DATASET.name()));
        payload.put("activeSource", hwOnline ? ("ESP32 " + hardwareDeviceId + " (" + hardwareTransport + ")") : activeDatasetName);

        Map<String, Object> hw = new LinkedHashMap<>();
        hw.put("online", hwOnline);
        hw.put("deviceId", hardwareDeviceId);
        hw.put("transport", hwOnline ? hardwareTransport : "OFFLINE");
        hw.put("rssi", hwOnline ? hardwareRssi : 0);
        hw.put("liveFramesIngested", liveFramesIngested);
        hw.put("lastSeenAgeMs", lastHardwareTelemetryMs > 0 ? (now - lastHardwareTelemetryMs) : -1L);
        payload.put("hardware", hw);

        Map<String, Object> db = new LinkedHashMap<>();
        db.put("persistent", repository.isPersistentDatabase());
        db.put("mode", repository.getStorageModeLabel());
        db.put("totalFrames", st.getFramesProcessed());
        db.put("totalAnomalies", st.getAnomaliesDetected());
        payload.put("database", db);

        WaveformAnalysisRecord rec = latestRecord;
        if (rec != null && !(requestedMode == OperatingMode.LIVE_ACOUSTIC && !hwOnline)) {
            WaveformSampleFrame f = rec.getFrame();
            FrequencySpectrum sp = rec.getSpectrum();
            WaveformFeatures feat = rec.getFeatures();
            ClassificationResult cls = rec.getClassification();

            payload.put("waveformSamples", f.getSamples());
            payload.put("sampleRateHz", f.getSampleRateHz());
            payload.put("fftBinsHz", sp.getFrequenciesHz());
            payload.put("fftMagnitudes", sp.getMagnitudes());
            payload.put("features18", extract18FeatureMap(feat));
            payload.put("classification", Map.of(
                    "label", cls.getPredictedLabel(),
                    "confidence", cls.getConfidence() == null ? 0.0 : cls.getConfidence(),
                    "modelName", cls.getModelName(),
                    "modelSource", cls.getModelSource(),
                    "explanationSummary", cls.getExplanationSummary(),
                    "featureContributions", cls.getFeatureContributions(),
                    "classProbabilities", cls.getClassProbabilities()
            ));
        } else {
            payload.put("waveformSamples", List.of());
            payload.put("fftBinsHz", List.of());
            payload.put("fftMagnitudes", List.of());
            payload.put("features18", Map.of());
            payload.put("classification", Map.of(
                    "label", "AWAITING_ESP32_HARDWARE",
                    "confidence", 0.0,
                    "modelName", "Live ESP32 Not Connected",
                    "modelSource", "NO_FABRICATED_SIGNAL",
                    "explanationSummary", "Connect your ESP32 via USB bridge or Wi-Fi HTTPS uplink, or switch to Recorded Acoustic/Seismic Analysis.",
                    "featureContributions", Map.of()
            ));
        }

        payload.put("windowSummary", win);
        payload.put("guardDiagnostics", Map.of(
                "baselineFrames", guard.baselineFrames(),
                "cleanStreak", guard.cleanStreak(),
                "baselineFrozen", guard.baselineFrozen(),
                "poisoningBlockedCount", guard.poisoningBlockedCount(),
                "suppressedTransientCount", guard.suppressedTransientCount(),
                "lastCompositeScore", guard.lastCompositeScore()
        ));
        payload.put("anomalies", anomalies);
        payload.put("episodes", episodes);
        payload.put("baselineComparison", baselineCmp);
        payload.put("latestReport", reports.isEmpty() ? null : reports.get(0));
        payload.put("datasets", Map.of(
                "acoustic", engine.listAvailableDatasets(PipelineType.ACOUSTIC),
                "seismic", engine.listAvailableDatasets(PipelineType.SEISMIC)
        ));
        sendJson(ex, 200, payload);
    }

    private void handleDatasets(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("acoustic", engine.listAvailableDatasets(PipelineType.ACOUSTIC));
        body.put("seismic", engine.listAvailableDatasets(PipelineType.SEISMIC));
        body.put("licenses", List.of(
                Map.of("dataset", "ESC-50 Subset", "license", "CC BY-NC 3.0", "scope", "Acoustic training folds 1-3, test folds 4-5 (attribution, non-commercial)"),
                Map.of("dataset", "MIMII 0 dB Subset (Zenodo 3384388)", "license", "CC BY-SA 4.0", "scope", "Industrial fan/pump/slider/valve evaluation (attribution, share-alike)"),
                Map.of("dataset", "EarthScope / IRIS FDSN HHZ Traces", "license", "CC0 / FDSN Open Access", "scope", "Recorded historical seismic replay only (not prediction)")
        ));
        sendJson(ex, 200, body);
    }

    private void handleBenchmarks(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        Path[] candidates = {
                Path.of("edge-ai/models/research_benchmark_results.json"),
                Path.of("../edge-ai/models/research_benchmark_results.json"),
                Path.of("/app/edge-ai/models/research_benchmark_results.json")
        };
        for (Path p : candidates) {
            if (Files.exists(p)) {
                sendRawJson(ex, 200, Files.readString(p, StandardCharsets.UTF_8));
                return;
            }
        }
        sendJson(ex, 404, Map.of("error", "Benchmark artifact not found"));
    }

    private void handleReportsList(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        List<AnalysisReport> reports = engine.getRecentAnalysisReports(15);
        sendJson(ex, 200, Map.of("reports", reports));
    }

    private void handleReportExport(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        String reportId = q.getOrDefault("id", "");
        String format = q.getOrDefault("format", "txt").toLowerCase();
        String text = "csv".equals(format)
                ? engine.exportReportCsv(reportId)
                : engine.exportReportText(reportId);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        addCorsAndSecurityHeaders(ex);
        ex.getResponseHeaders().set("Content-Type", "csv".equals(format)
                ? "text/csv; charset=utf-8" : "text/plain; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleHistory(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        PipelineType pipe = parseEnumOrNull(PipelineType.class, q.get("pipeline"));
        DataOrigin origin = parseEnumOrNull(DataOrigin.class, q.get("origin"));
        int limit = parseIntSafe(q.get("limit"), 25, 1, 100);

        List<WaveformAnalysisRecord> records = engine.queryDatabaseHistory(pipe, origin, null, limit);
        List<Map<String, Object>> sanitized = new ArrayList<>();
        for (WaveformAnalysisRecord r : records) {
            WaveformFeatures f = r.getFeatures();
            ClassificationResult c = r.getClassification();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sessionId", r.getFrame().getSessionId());
            row.put("timestampMillis", f.getTimestampMillis());
            row.put("pipelineType", f.getPipelineType().name());
            row.put("dataOrigin", f.getDataOrigin().name());
            row.put("rms", f.getRmsAmplitude());
            row.put("peak", f.getPeakAmplitude());
            row.put("domFreqHz", f.getDominantFrequencyHz());
            row.put("predictedLabel", c.getPredictedLabel());
            row.put("confidence", c.getConfidence());
            row.put("explanationSummary", c.getExplanationSummary());
            sanitized.add(row);
        }
        sendJson(ex, 200, Map.of(
                "persistent", repository.isPersistentDatabase(),
                "storageMode", repository.getStorageModeLabel(),
                "records", sanitized
        ));
    }

    private void handleDemoReplay(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "POST required"));
            return;
        }
        try {
            lastVisitorActivityMs = System.currentTimeMillis();
            JsonObject req = JsonParser.parseString(readBodyUtf8(ex)).getAsJsonObject();
            String modeStr = req.has("mode") ? req.get("mode").getAsString() : "RECORDED_ACOUSTIC";
            if (req.has("windowSeconds")) {
                engine.setAnalysisWindowSeconds(req.get("windowSeconds").getAsInt());
            }
            if ("LIVE_ESP32".equalsIgnoreCase(modeStr) || "LIVE_ACOUSTIC".equalsIgnoreCase(modeStr)) {
                this.requestedMode = OperatingMode.LIVE_ACOUSTIC;
                sendJson(ex, 200, Map.of(
                        "ok", true,
                        "mode", "LIVE_ESP32",
                        "hardwareOnline", isHardwareOnline(System.currentTimeMillis())
                ));
                return;
            }
            OperatingMode targetMode = "RECORDED_SEISMIC".equalsIgnoreCase(modeStr)
                    || "RECORDED_SEISMIC_ANALYSIS".equalsIgnoreCase(modeStr)
                    ? OperatingMode.RECORDED_SEISMIC_ANALYSIS : OperatingMode.RECORDED_ACOUSTIC_REPLAY;
            String requestedDataset = req.has("dataset") && !req.get("dataset").isJsonNull()
                    ? req.get("dataset").getAsString().trim() : "";
            if (requestedDataset.isEmpty()) {
                List<String> avail = engine.listAvailableDatasets(targetMode.getPipelineType());
                if (!avail.isEmpty()) {
                    requestedDataset = avail.get(0);
                }
            }
            loadRecordedDataset(targetMode, requestedDataset, 12);
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "mode", targetMode == OperatingMode.RECORDED_SEISMIC_ANALYSIS ? "RECORDED_SEISMIC" : "RECORDED_ACOUSTIC",
                    "dataset", activeDatasetName
            ));
        } catch (Exception e) {
            sendJson(ex, 400, Map.of("ok", false, "error", e.getMessage()));
        }
    }

    private void handleTelemetryIngest(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "POST required"));
            return;
        }
        if (telemetryToken.isEmpty()) {
            sendJson(ex, 503, Map.of("ok", false, "error", "FEATUREIQ_TELEMETRY_TOKEN is not configured"));
            return;
        }
        if (!isAuthorizedBearer(ex, telemetryToken)) {
            sendJson(ex, 401, Map.of("ok", false, "error", "Unauthorized telemetry bearer token"));
            return;
        }

        try {
            JsonObject obj = JsonParser.parseString(readBodyUtf8(ex)).getAsJsonObject();
            String devId = obj.has("deviceId") ? sanitizeIdentifier(obj.get("deviceId").getAsString(), "ESP32-INMP441-01")
                    : "ESP32-INMP441-01";
            long seq = obj.has("seq") ? obj.get("seq").getAsLong() : (liveFramesIngested + 1L);
            double sr = obj.has("sampleRateHz") ? obj.get("sampleRateHz").getAsDouble() : 16000.0;
            if (sr < 50.0 || sr > 96000.0 || !Double.isFinite(sr)) {
                sr = 16000.0;
            }
            if (!obj.has("samples") || !obj.get("samples").isJsonArray()) {
                sendJson(ex, 400, Map.of("ok", false, "error", "Missing samples array"));
                return;
            }
            JsonArray arr = obj.getAsJsonArray("samples");
            if (arr.size() < 32 || arr.size() > 2048) {
                sendJson(ex, 400, Map.of("ok", false, "error", "Invalid sample count (expected 32..2048)"));
                return;
            }
            double[] samples = new double[arr.size()];
            int i = 0;
            for (JsonElement el : arr) {
                double v = el.getAsDouble();
                if (!Double.isFinite(v)) v = 0.0;
                samples[i++] = Math.max(-1.0, Math.min(1.0, v));
            }
            String transport = obj.has("transport") ? sanitizeIdentifier(obj.get("transport").getAsString(), "CLOUD_HTTPS") : "CLOUD_HTTPS";
            int rssi = obj.has("rssi") ? obj.get("rssi").getAsInt() : 0;

            long now = System.currentTimeMillis();
            boolean newlyOnline = !isHardwareOnline(now);
            lastHardwareTelemetryMs = now;
            liveFramesIngested++;
            hardwareDeviceId = devId;
            hardwareTransport = transport;
            hardwareRssi = rssi;
            if (newlyOnline) {
                requestedMode = OperatingMode.LIVE_ACOUSTIC;
            }

            WaveformSampleFrame frame = new WaveformSampleFrame(
                    "LIVE-" + UUID.randomUUID().toString().substring(0, 8),
                    "CLOUD-LIVE-" + devId,
                    devId,
                    seq,
                    now,
                    sr,
                    samples,
                    PipelineType.ACOUSTIC,
                    DataOrigin.LIVE_HARDWARE,
                    transport
            );
            WaveformAnalysisRecord rec = engine.processFrameSynchronously(frame);
            this.latestRecord = rec;

            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "frameId", frame.getFrameId(),
                    "predictedLabel", rec.getClassification().getPredictedLabel(),
                    "anomalies", rec.getAnomalies().size()
            ));
        } catch (Exception e) {
            sendJson(ex, 400, Map.of("ok", false, "error", e.getMessage()));
        }
    }

    private void handleAdminAction(HttpExchange ex) throws IOException {
        if (handlePreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "POST required"));
            return;
        }
        if (adminToken.isEmpty() || !isAuthorizedBearer(ex, adminToken)) {
            sendJson(ex, 401, Map.of("ok", false, "error", "Unauthorized admin token"));
            return;
        }
        try {
            JsonObject req = JsonParser.parseString(readBodyUtf8(ex)).getAsJsonObject();
            String action = req.has("action") ? req.get("action").getAsString() : "record_baseline";
            if ("generate_report".equalsIgnoreCase(action)) {
                AnalysisReport rpt = engine.generateAnalysisReportNow();
                sendJson(ex, 200, Map.of("ok", true, "reportId", rpt.getReportId()));
                return;
            }
            String name = req.has("name") ? req.get("name").getAsString() : "Cloud_Reference_Baseline";
            String notes = req.has("notes") ? req.get("notes").getAsString() : "Authenticated admin baseline capture";
            BaselineProfile prof = engine.recordBaseline(name, notes);
            sendJson(ex, 200, Map.of("ok", true, "profileId", prof.getProfileId(), "profileName", prof.getProfileName()));
        } catch (Exception e) {
            sendJson(ex, 400, Map.of("ok", false, "error", e.getMessage()));
        }
    }

    private void handleRootOrStatic(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if ("/".equals(path) || path.isEmpty()) {
            path = "/index.html";
        }
        Path webRoot = resolveWebRoot();
        if (webRoot != null) {
            Path resolved = webRoot.resolve(path.substring(1)).normalize();
            if (resolved.startsWith(webRoot) && Files.isRegularFile(resolved)) {
                byte[] bytes = Files.readAllBytes(resolved);
                addCorsAndSecurityHeaders(ex);
                ex.getResponseHeaders().set("Content-Type", contentTypeFor(resolved.getFileName().toString()));
                ex.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(bytes);
                }
                return;
            }
        }
        sendJson(ex, 200, Map.of(
                "service", "FeatureIQ Cloud Backend",
                "status", "ONLINE",
                "healthEndpoint", "/api/health",
                "publicDashboard", "https://siddharth070707.github.io/FeatureIQ/"
        ));
    }

    private Map<String, Object> extract18FeatureMap(WaveformFeatures f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mean", f.getMean());
        m.put("rms_amplitude", f.getRmsAmplitude());
        m.put("peak_amplitude", f.getPeakAmplitude());
        m.put("std_deviation", f.getStdDeviation());
        m.put("zero_crossing_rate", f.getZeroCrossingRate());
        m.put("crest_factor", f.getCrestFactor());
        m.put("dominant_frequency_hz", f.getDominantFrequencyHz());
        m.put("spectral_centroid_hz", f.getSpectralCentroidHz());
        m.put("spectral_bandwidth_hz", f.getSpectralBandwidthHz());
        m.put("band_energy_low_ratio", f.getBandEnergyLowRatio());
        m.put("band_energy_mid_ratio", f.getBandEnergyMidRatio());
        m.put("band_energy_high_ratio", f.getBandEnergyHighRatio());
        double[] sub = f.getSubBandEnergyRatios();
        for (int i = 0; i < 6; i++) {
            m.put("subband_" + (i + 1) + "_ratio", sub != null && i < sub.length ? sub[i] : 0.0);
        }
        m.put("spectral_flatness", f.getSpectralFlatness());
        m.put("spectral_rolloff_hz", f.getSpectralRolloffHz());
        return m;
    }

    private boolean isAuthorizedBearer(HttpExchange ex, String expectedSecret) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            return false;
        }
        String supplied = auth.substring("Bearer ".length()).trim();
        return MessageDigest.isEqual(
                supplied.getBytes(StandardCharsets.UTF_8),
                expectedSecret.getBytes(StandardCharsets.UTF_8));
    }

    private boolean handlePreflight(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            addCorsAndSecurityHeaders(ex);
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return true;
        }
        return false;
    }

    private void addCorsAndSecurityHeaders(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && isAllowedOrigin(origin)) {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
            ex.getResponseHeaders().set("Vary", "Origin");
        }
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
    }

    private boolean isAllowedOrigin(String origin) {
        if (allowedOrigins.contains("*")) {
            return true;
        }
        for (String allow : allowedOrigins) {
            if (origin.equalsIgnoreCase(allow)) {
                return true;
            }
        }
        return origin.startsWith("http://localhost:") || origin.startsWith("http://127.0.0.1:");
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        sendRawJson(ex, status, GSON.toJson(payload));
    }

    private void sendRawJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        addCorsAndSecurityHeaders(ex);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private String readBodyUtf8(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            byte[] raw = is.readNBytes(MAX_BODY_BYTES + 1);
            if (raw.length > MAX_BODY_BYTES) {
                throw new IllegalArgumentException("Payload too large");
            }
            return new String(raw, StandardCharsets.UTF_8);
        }
    }

    private static Path resolveDatasetFile(PipelineType pipe, String name) {
        List<String> subs = pipe == PipelineType.ACOUSTIC
                ? List.of("acoustic/replay", "mimii/replay") : List.of("seismic/replay");
        for (String sub : subs) {
            Path[] bases = {
                    Path.of("datasets", sub, name),
                    Path.of("../datasets", sub, name),
                    Path.of("/app/datasets", sub, name)
            };
            for (Path p : bases) {
                if (Files.exists(p)) return p;
            }
        }
        return null;
    }

    private static Path resolveWebRoot() {
        for (Path p : List.of(Path.of("web"), Path.of("../web"), Path.of("/app/web"))) {
            if (Files.isDirectory(p)) return p.toAbsolutePath().normalize();
        }
        return null;
    }

    private static String contentTypeFor(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    private static String sanitizeIdentifier(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String cleaned = raw.replaceAll("[^A-Za-z0-9_.:-]", "");
        return cleaned.isBlank() ? fallback : cleaned.substring(0, Math.min(48, cleaned.length()));
    }

    private static List<String> parseAllowedOrigins(String csv) {
        List<String> out = new ArrayList<>();
        if (csv != null) {
            for (String s : csv.split(",")) {
                if (!s.isBlank()) out.add(s.trim());
            }
        }
        return out;
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) return map;
        for (String pair : rawQuery.split("&")) {
            String[] kv = pair.split("=", 2);
            String k = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            String v = kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
            map.put(k, v);
        }
        return map;
    }

    private static <E extends Enum<E>> E parseEnumOrNull(Class<E> cls, String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw)) return null;
        try {
            return Enum.valueOf(cls, raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int parseIntSafe(String raw, int fallback, int min, int max) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseIntEnv(String key, int fallback) {
        String raw = System.getenv(key);
        return parseIntSafe(raw, fallback, 1, 65535);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        stepperRunning = false;
        replayStepperThread.interrupt();
        server.stop(0);
        engine.shutdown();
    }
}
