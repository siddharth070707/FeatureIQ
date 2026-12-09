package com.featureiq.cloud;

import com.featureiq.model.DataOrigin;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.util.FeatureIQLogger;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Non-blocking HTTPS telemetry uplink that forwards verified {@link DataOrigin#LIVE_HARDWARE}
 * frames from a local USB/Wi-Fi ESP32 session to the public FeatureIQ Cloud Backend without
 * requiring router port forwarding. Automatically handles cloud wake-up and backoff retries.
 */
public final class CloudTelemetryUplink implements AutoCloseable {

    private static final Logger LOG = FeatureIQLogger.getLogger(CloudTelemetryUplink.class);

    public enum UplinkState {
        DISABLED,
        CONNECTING,
        ONLINE,
        RETRYING
    }

    private record UplinkItem(WaveformSampleFrame frame, String transport, int rssi) {
    }

    private final URI ingestUri;
    private final String bearerToken;
    private final long minIntervalMs;
    private final HttpClient httpClient;
    private final BlockingQueue<UplinkItem> queue = new ArrayBlockingQueue<>(8);
    private final Thread workerThread;

    private volatile boolean running = true;
    private volatile long lastQueuedMs = 0L;
    private volatile long uploadedCount = 0L;
    private volatile UplinkState state;
    private volatile String lastStatusMessage = "";

    public CloudTelemetryUplink(String cloudBaseUrl, String bearerToken, long minIntervalMs) {
        if (cloudBaseUrl == null || cloudBaseUrl.isBlank() || bearerToken == null || bearerToken.isBlank()) {
            this.ingestUri = null;
            this.bearerToken = "";
            this.minIntervalMs = 250L;
            this.httpClient = null;
            this.workerThread = null;
            this.state = UplinkState.DISABLED;
            return;
        }
        String trimmed = cloudBaseUrl.trim().replaceAll("/+$", "");
        this.ingestUri = URI.create(trimmed + "/api/telemetry/ingest");
        this.bearerToken = bearerToken.trim();
        this.minIntervalMs = Math.max(80L, minIntervalMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(12))
                .build();
        this.state = UplinkState.CONNECTING;
        this.workerThread = new Thread(this::uploadLoop, "FeatureIQ-CloudUplink");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
        LOG.info("Cloud HTTPS telemetry uplink initialized -> " + this.ingestUri
                + " (minIntervalMs=" + this.minIntervalMs + ")");
    }

    public static CloudTelemetryUplink fromEnvironment() {
        String url = System.getenv("FEATUREIQ_CLOUD_URL");
        String tok = System.getenv("FEATUREIQ_TELEMETRY_TOKEN");
        long interval = 250L;
        String rawInterval = System.getenv("FEATUREIQ_CLOUD_PUSH_INTERVAL_MS");
        if (rawInterval != null && !rawInterval.isBlank()) {
            try {
                interval = Long.parseLong(rawInterval.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return new CloudTelemetryUplink(url, tok, interval);
    }

    public boolean isEnabled() {
        return ingestUri != null && state != UplinkState.DISABLED;
    }

    public void enqueueIfLive(WaveformSampleFrame frame, String transport, int rssi) {
        if (!isEnabled() || frame == null || frame.getDataOrigin() != DataOrigin.LIVE_HARDWARE) {
            return;
        }
        long now = System.currentTimeMillis();
        if ((now - lastQueuedMs) < minIntervalMs) {
            return;
        }
        lastQueuedMs = now;
        UplinkItem item = new UplinkItem(frame, transport == null ? "USB_TO_CLOUD" : transport, rssi);
        while (!queue.offer(item)) {
            queue.poll();
        }
    }

    private void uploadLoop() {
        long backoffMs = 1500L;
        while (running) {
            try {
                UplinkItem item = queue.take();
                String payload = buildPayloadJson(item);
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(ingestUri)
                        .timeout(Duration.ofSeconds(25))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .header("Authorization", "Bearer " + bearerToken)
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    state = UplinkState.ONLINE;
                    uploadedCount++;
                    lastStatusMessage = "HTTP " + resp.statusCode() + " (uploaded=" + uploadedCount + ")";
                    backoffMs = 1500L;
                } else {
                    state = UplinkState.RETRYING;
                    lastStatusMessage = "HTTP " + resp.statusCode();
                    LOG.warning("Cloud telemetry rejected/unavailable (" + resp.statusCode() + "); retrying.");
                    Thread.sleep(backoffMs);
                    backoffMs = Math.min(20_000L, backoffMs * 2L);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                state = UplinkState.RETRYING;
                lastStatusMessage = e.getClass().getSimpleName() + ": " + e.getMessage();
                LOG.log(Level.FINE, "Cloud uplink retry (" + lastStatusMessage + ")");
                try {
                    Thread.sleep(backoffMs);
                    backoffMs = Math.min(20_000L, backoffMs * 2L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    public static String buildPayloadJson(UplinkItem item) {
        WaveformSampleFrame f = item.frame();
        JsonObject root = new JsonObject();
        root.addProperty("deviceId", f.getDeviceId());
        root.addProperty("seq", f.getSequenceNumber());
        root.addProperty("tsMs", f.getTimestampMillis());
        root.addProperty("sampleRateHz", f.getSampleRateHz());
        root.addProperty("transport", item.transport());
        root.addProperty("rssi", item.rssi());
        JsonArray arr = new JsonArray();
        for (double v : f.getSamples()) {
            arr.add(Math.round(v * 100000.0) / 100000.0);
        }
        root.add("samples", arr);
        return root.toString();
    }

    public UplinkState getState() {
        return state;
    }

    public long getUploadedCount() {
        return uploadedCount;
    }

    public String getLastStatusMessage() {
        return lastStatusMessage;
    }

    @Override
    public void close() {
        running = false;
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }
}
