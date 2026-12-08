package com.featureiq.democenter;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.SystemStatusSnapshot;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.rmi.FeatureIQService;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Performs non-privileged health and telemetry checks across the FeatureIQ containers
 * (MySQL, Java RMI backend, Swing+noVNC dashboard) without requiring Docker socket access.
 */
public class DockerProbeService {

    private final String rmiHost;
    private final int rmiPort;
    private final String dashboardProbeUrl;
    private final int dashboardPublicPort;
    private final ReadOnlyMySqlInspector mysqlInspector;

    public DockerProbeService(
            String rmiHost,
            int rmiPort,
            String dashboardProbeUrl,
            int dashboardPublicPort,
            ReadOnlyMySqlInspector mysqlInspector) {
        this.rmiHost = rmiHost;
        this.rmiPort = rmiPort;
        this.dashboardProbeUrl = dashboardProbeUrl;
        this.dashboardPublicPort = dashboardPublicPort;
        this.mysqlInspector = mysqlInspector;
    }

    public Map<String, Object> collectOverview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("readOnlyMode", true);
        out.put("dashboardPublicPort", dashboardPublicPort);
        out.put("rmiHost", rmiHost);
        out.put("rmiPort", rmiPort);

        Map<String, Object> mysqlProbe = mysqlInspector.ping();
        out.put("mysql", mysqlProbe);

        Map<String, Object> rmiProbe = probeRmi();
        out.put("rmi", rmiProbe);

        Map<String, Object> dashboardProbe = probeHttp(dashboardProbeUrl);
        out.put("dashboard", dashboardProbe);

        List<Map<String, Object>> services = new ArrayList<>();
        services.add(buildServiceCard(
                "featureiq-mysql",
                "MySQL 8.4 Database",
                Boolean.TRUE.equals(mysqlProbe.get("connected")),
                "Volume featureiq_mysql_data | Port 3307->3306 | Read-Only JDBC verified",
                mysqlProbe
        ));
        services.add(buildServiceCard(
                "featureiq-backend",
                "Java Core + RMI + FIQ1 Detector",
                Boolean.TRUE.equals(rmiProbe.get("connected")),
                "Ports 1099/1100 | Non-privileged USB cgroup rules (c 166/188)",
                rmiProbe
        ));
        services.add(buildServiceCard(
                "featureiq-dashboard",
                "Java Swing Dashboard + noVNC",
                Boolean.TRUE.equals(dashboardProbe.get("reachable")),
                "Xvfb :99 + Openbox + x11vnc + noVNC | Port " + dashboardPublicPort,
                dashboardProbe
        ));
        services.add(buildServiceCard(
                "featureiq-demo-center",
                "Browser Faculty Demonstration Center",
                true,
                "Read-only web portal + Java HTTP Server | Zero Docker socket exposure",
                Map.of("status", "RUNNING")
        ));
        out.put("services", services);

        boolean espConnected = Boolean.TRUE.equals(rmiProbe.get("esp32Connected"));
        Map<String, Object> hardware = new LinkedHashMap<>();
        hardware.put("esp32Connected", espConnected);
        hardware.put("serialPort", rmiProbe.getOrDefault("serialPort", "--"));
        hardware.put("deviceState", rmiProbe.getOrDefault("lastDeviceStatus", "WAITING_FOR_DEVICE"));
        hardware.put("verificationStatus", espConnected ? "LIVE_STREAMING" : "PENDING_PHYSICAL_CONNECTION");
        hardware.put("firmwareCompiled", true);
        hardware.put("firmwareFootprint", "326,793 bytes flash (24%) / 32,672 bytes RAM (9%)");
        out.put("hardware", hardware);
        return out;
    }

    public Map<String, Object> collectLiveTelemetry() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("readOnly", true);
        if (!canConnectTcp(rmiHost, rmiPort, 1000)) {
            out.put("connected", false);
            out.put("error", "RMI backend unreachable at " + rmiHost + ":" + rmiPort);
            return out;
        }
        try {
            Registry registry = LocateRegistry.getRegistry(rmiHost, rmiPort);
            FeatureIQService service = (FeatureIQService) registry.lookup(FeatureIQService.RMI_BIND_NAME);
            SystemStatusSnapshot status = service.getStatus();
            double[] wave = service.getCircularBufferSnapshot(512);
            List<WaveformAnalysisRecord> recent = service.getRecentRecords(1);
            List<AnomalyEvent> anomalies = service.getPrioritizedAnomalies(12);
            Map<String, Integer> labelDist = service.getLabelDistribution();

            out.put("connected", true);
            out.put("esp32Connected", status.isEsp32Connected());
            out.put("serialPort", status.getSerialPort());
            out.put("databaseConnected", status.isDatabaseConnected());
            out.put("databaseMode", status.getDatabaseMode());
            out.put("activeMode", status.getActiveMode() == null ? "--" : status.getActiveMode().getDisplayName());
            out.put("acquisitionRunning", status.isAcquisitionRunning());
            out.put("framesProcessed", status.getFramesProcessed());
            out.put("anomaliesDetected", status.getAnomaliesDetected());
            out.put("activeSessionId", status.getActiveSessionId());
            out.put("activeDatasetName", status.getActiveDatasetName());
            out.put("lastDeviceStatus", status.getLastDeviceStatus());
            out.put("labelDistribution", labelDist);
            out.put("waveformSamples", wave);

            if (!recent.isEmpty()) {
                WaveformAnalysisRecord latest = recent.get(0);
                WaveformFeatures feat = latest.getFeatures();
                FrequencySpectrum spec = latest.getSpectrum();
                ClassificationResult cls = latest.getClassification();
                if (feat != null) {
                    Map<String, Object> featObj = new LinkedHashMap<>();
                    featObj.put("frameId", feat.getFrameId());
                    featObj.put("sampleRateHz", feat.getSampleRateHz());
                    featObj.put("dataOrigin", feat.getDataOrigin() == null ? "--" : feat.getDataOrigin().name());
                    featObj.put("pipelineType", feat.getPipelineType() == null ? "--" : feat.getPipelineType().name());
                    featObj.put("values", feat.toFeatureMap());
                    out.put("latestFeatures", featObj);
                }
                if (spec != null) {
                    double[] freqs = spec.getFrequenciesHz();
                    double[] mags = spec.getMagnitudes();
                    int step = Math.max(1, freqs.length / 64);
                    List<Double> fOut = new ArrayList<>();
                    List<Double> mOut = new ArrayList<>();
                    for (int i = 0; i < freqs.length; i += step) {
                        fOut.add(freqs[i]);
                        mOut.add(mags[i]);
                    }
                    out.put("spectrum", Map.of(
                            "sampleRateHz", spec.getSampleRateHz(),
                            "dominantFrequencyHz", spec.getDominantFrequencyHz(),
                            "spectralCentroidHz", spec.getSpectralCentroidHz(),
                            "frequenciesHz", fOut,
                            "magnitudes", mOut
                    ));
                }
                if (cls != null) {
                    out.put("classification", Map.of(
                            "label", cls.getPredictedLabel(),
                            "confidence", cls.getConfidence() == null ? 0.0 : cls.getConfidence(),
                            "modelName", cls.getModelName(),
                            "modelSource", cls.getModelSource()
                    ));
                }
            }

            List<Map<String, Object>> anomalyList = new ArrayList<>();
            for (AnomalyEvent ev : anomalies) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("eventId", ev.getEventId());
                row.put("severity", ev.getSeverity().name());
                row.put("type", ev.getAnomalyType());
                row.put("origin", ev.getDataOrigin() == null ? "--" : ev.getDataOrigin().name());
                row.put("score", ev.getSeverityScore());
                row.put("metricValue", ev.getMetricValue());
                row.put("thresholdValue", ev.getThresholdValue());
                row.put("description", ev.getDescription());
                row.put("timestampMillis", ev.getTimestampMillis());
                anomalyList.add(row);
            }
            out.put("anomalies", anomalyList);
        } catch (Exception ex) {
            out.put("connected", false);
            out.put("error", ex.getMessage());
        }
        return out;
    }

    private Map<String, Object> probeRmi() {
        Map<String, Object> res = new LinkedHashMap<>();
        long startNs = System.nanoTime();
        if (!canConnectTcp(rmiHost, rmiPort, 1200)) {
            res.put("connected", false);
            res.put("error", "TCP unreachable at " + rmiHost + ":" + rmiPort);
            return res;
        }
        try {
            Registry registry = LocateRegistry.getRegistry(rmiHost, rmiPort);
            FeatureIQService service = (FeatureIQService) registry.lookup(FeatureIQService.RMI_BIND_NAME);
            SystemStatusSnapshot status = service.getStatus();
            Map<String, Integer> dist = service.getLabelDistribution();
            List<AnomalyEvent> anomalies = service.getPrioritizedAnomalies(8);
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;

            res.put("connected", true);
            res.put("latencyMs", elapsedMs);
            res.put("esp32Connected", status.isEsp32Connected());
            res.put("serialPort", status.getSerialPort());
            res.put("databaseConnected", status.isDatabaseConnected());
            res.put("databaseMode", status.getDatabaseMode());
            res.put("activeMode", status.getActiveMode() == null ? "--" : status.getActiveMode().getDisplayName());
            res.put("acquisitionRunning", status.isAcquisitionRunning());
            res.put("framesProcessed", status.getFramesProcessed());
            res.put("anomaliesDetected", status.getAnomaliesDetected());
            res.put("activeSessionId", status.getActiveSessionId());
            res.put("activeDatasetName", status.getActiveDatasetName());
            res.put("lastDeviceStatus", status.getLastDeviceStatus());
            res.put("lastError", status.getLastError());
            res.put("labelDistribution", dist);
            res.put("topAnomaliesCount", anomalies.size());
        } catch (Exception ex) {
            res.put("connected", false);
            res.put("error", ex.getMessage());
        }
        return res;
    }

    private Map<String, Object> probeHttp(String url) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("url", url);
        if (url == null || url.isBlank()) {
            res.put("reachable", false);
            res.put("error", "Probe URL not configured");
            return res;
        }
        long startNs = System.nanoTime();
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            int code = conn.getResponseCode();
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            res.put("reachable", code >= 200 && code < 400);
            res.put("httpStatus", code);
            res.put("latencyMs", elapsedMs);
            conn.disconnect();
        } catch (Exception ex) {
            res.put("reachable", false);
            res.put("error", ex.getMessage());
        }
        return res;
    }

    private boolean canConnectTcp(String host, int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private Map<String, Object> buildServiceCard(
            String containerName,
            String role,
            boolean healthy,
            String summary,
            Map<String, Object> probe) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("container", containerName);
        card.put("role", role);
        card.put("healthy", healthy);
        card.put("summary", summary);
        card.put("probe", probe);
        return card;
    }
}
