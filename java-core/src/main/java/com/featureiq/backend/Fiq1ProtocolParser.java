package com.featureiq.backend;

import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.util.FeatureIQLogger;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Shared parser for FeatureIQ's FIQ1 line-delimited JSON protocol across both Wi-Fi TCP and USB Serial.
 */
public final class Fiq1ProtocolParser {

    private static final Logger LOG = FeatureIQLogger.getLogger(Fiq1ProtocolParser.class);
    private static final Pattern SENSITIVE_FIELD_PATTERN = Pattern.compile(
            "\"(pass|password|wifi_pass|secret|token)\"\\s*:\\s*\"(?:\\\\.|[^\"\\\\])*\"",
            Pattern.CASE_INSENSITIVE
    );

    public record DiscoveryBeacon(
            String deviceId,
            String firmwareVersion,
            String ip,
            int tcpPort,
            int rssi,
            boolean i2sOk,
            boolean streaming,
            long seenAtMillis) {

        public String endpoint() {
            return ip + ":" + tcpPort;
        }
    }

    public record StatusInfo(
            String deviceId,
            String status,
            boolean streaming,
            boolean wifiConnected,
            String ip,
            int tcpPort,
            int rssi) {
    }

    private Fiq1ProtocolParser() {
    }

    public static DiscoveryBeacon parseDiscoveryBeacon(String jsonLine, String sourceAddressFallback) {
        if (jsonLine == null) {
            return null;
        }
        String trimmed = jsonLine.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return null;
        }
        try {
            JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
            if (!obj.has("proto") || !"FIQ1".equals(obj.get("proto").getAsString())) {
                return null;
            }
            if (!obj.has("type") || !"DISCOVER".equals(obj.get("type").getAsString())) {
                return null;
            }
            String deviceId = getString(obj, "deviceId", "ESP32-INMP441-01");
            String fw = getString(obj, "fw", "2.0.0");
            String ip = getString(obj, "ip", sourceAddressFallback == null ? "" : sourceAddressFallback);
            if (ip.isBlank()) {
                return null;
            }
            int tcpPort = obj.has("tcpPort") ? obj.get("tcpPort").getAsInt() : 47891;
            int rssi = obj.has("rssi") ? obj.get("rssi").getAsInt() : 0;
            boolean i2sOk = !obj.has("i2sOk") || obj.get("i2sOk").getAsBoolean();
            boolean streaming = obj.has("streaming") && obj.get("streaming").getAsBoolean();
            return new DiscoveryBeacon(deviceId, fw, ip, tcpPort, rssi, i2sOk, streaming, System.currentTimeMillis());
        } catch (Exception e) {
            return null;
        }
    }

    public static StatusInfo parseHandshakeLine(String jsonLine) {
        if (jsonLine == null) {
            return null;
        }
        String trimmed = jsonLine.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return null;
        }
        try {
            JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
            if (!obj.has("proto") || !"FIQ1".equals(obj.get("proto").getAsString())) {
                return null;
            }
            return new StatusInfo(
                    getString(obj, "deviceId", "ESP32-INMP441-01"),
                    getString(obj, "status", "READY"),
                    obj.has("streaming") && obj.get("streaming").getAsBoolean(),
                    obj.has("wifiConnected") && obj.get("wifiConnected").getAsBoolean(),
                    getString(obj, "ip", ""),
                    obj.has("tcpPort") ? obj.get("tcpPort").getAsInt() : 47891,
                    obj.has("rssi") ? obj.get("rssi").getAsInt() : 0
            );
        } catch (Exception e) {
            return null;
        }
    }

    public static void parsePacket(
            String jsonLine,
            String sessionId,
            String sourceLabel,
            boolean activeStreaming,
            Consumer<String> onLastStatusChanged,
            Consumer<String> onLastErrorChanged,
            Consumer<Integer> onRssiChanged,
            Runnable onRequestStart,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate) {
        parsePacket(jsonLine, sessionId, sourceLabel, activeStreaming,
                onLastStatusChanged, onLastErrorChanged, onRssiChanged,
                null, onRequestStart, onFrameReceived, onStatusUpdate);
    }

    public static void parsePacket(
            String jsonLine,
            String sessionId,
            String sourceLabel,
            boolean activeStreaming,
            Consumer<String> onLastStatusChanged,
            Consumer<String> onLastErrorChanged,
            Consumer<Integer> onRssiChanged,
            Consumer<StatusInfo> onStatusInfoChanged,
            Runnable onRequestStart,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate) {
        try {
            JsonObject obj = JsonParser.parseString(jsonLine).getAsJsonObject();
            if (!obj.has("type")) {
                return;
            }
            String type = obj.get("type").getAsString();
            String deviceId = getString(obj, "deviceId", "ESP32-INMP441-01");
            if (obj.has("rssi") && onRssiChanged != null) {
                onRssiChanged.accept(obj.get("rssi").getAsInt());
            }

            switch (type) {
                case "STATUS" -> {
                    String status = getString(obj, "status", "READY");
                    if (onLastStatusChanged != null) {
                        onLastStatusChanged.accept(status);
                    }
                    if (onStatusInfoChanged != null) {
                        StatusInfo info = parseHandshakeLine(jsonLine);
                        if (info != null) {
                            onStatusInfoChanged.accept(info);
                        }
                    }
                    if (activeStreaming && obj.has("streaming") && !obj.get("streaming").getAsBoolean()
                            && onRequestStart != null) {
                        onRequestStart.run();
                    }
                    if (onStatusUpdate != null) {
                        onStatusUpdate.accept(deviceId + ": " + status);
                    }
                }
                case "ERROR" -> {
                    String msg = getString(obj, "message", "Unknown device error");
                    if (onLastErrorChanged != null) {
                        onLastErrorChanged.accept(msg);
                    }
                    if (onLastStatusChanged != null) {
                        onLastStatusChanged.accept("DEVICE_ERROR");
                    }
                    LOG.warning("ESP32 Error [" + deviceId + "]: " + msg);
                }
                case "FRAME" -> {
                    if (onLastStatusChanged != null) {
                        onLastStatusChanged.accept("STREAMING");
                    }
                    long seq = obj.has("seq") ? obj.get("seq").getAsLong() : 0L;
                    double sr = obj.has("sampleRateHz") ? obj.get("sampleRateHz").getAsDouble() : 16000.0;
                    double[] samples = extractSamplesArray(obj);
                    String frameId = UUID.randomUUID().toString();
                    long now = System.currentTimeMillis();

                    boolean fbSuppressed = obj.has("feedbackSuppressed") && obj.get("feedbackSuppressed").getAsBoolean();
                    String frameSourceLabel = fbSuppressed ? (sourceLabel + "_BUZZER_SUPPRESSED") : sourceLabel;
                    WaveformSampleFrame frame = new WaveformSampleFrame(
                            frameId,
                            sessionId,
                            deviceId,
                            seq,
                            now,
                            sr,
                            samples,
                            PipelineType.ACOUSTIC,
                            DataOrigin.LIVE_HARDWARE,
                            frameSourceLabel
                    );

                    ClassificationResult edgePred = null;
                    if (obj.has("edgeLabel")) {
                        String edgeLabel = obj.get("edgeLabel").getAsString();
                        Double edgeConf = obj.has("edgeConf") && !obj.get("edgeConf").isJsonNull()
                                ? obj.get("edgeConf").getAsDouble()
                                : null;
                        edgePred = new ClassificationResult(
                                frameId,
                                sessionId,
                                PipelineType.ACOUSTIC,
                                DataOrigin.LIVE_HARDWARE,
                                edgeLabel,
                                edgeConf,
                                "AcousticDecisionTree_ESC50_v1",
                                "EDGE_AI_ESP32",
                                Map.of(),
                                now
                        );
                    }
                    if (onFrameReceived != null) {
                        onFrameReceived.accept(frame, edgePred);
                    }
                }
                default -> LOG.fine("Ignored unknown FIQ1 packet type: " + type);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Malformed FIQ1 packet ignored: " + redactSensitiveCommand(jsonLine), e);
        }
    }

    /**
     * Redacts credential fields before logging any FIQ1 command or payload.
     */
    public static String redactSensitiveCommand(String command) {
        if (command == null || command.isBlank()) {
            return "";
        }
        String redacted = SENSITIVE_FIELD_PATTERN.matcher(command).replaceAll("\"$1\":\"[REDACTED]\"");
        if (redacted.contains("SET_WIFI") && redacted.equals(command)) {
            return "{\"cmd\":\"SET_WIFI\",\"credentials\":\"[REDACTED]\"}";
        }
        return redacted;
    }

    /**
     * Serializes a firmware SET_WIFI JSON command into UTF-8 bytes directly from char[]
     * so callers can clear sensitive buffers immediately after serial transmission.
     */
    public static byte[] buildSetWifiCommandBytes(String ssid, char[] password) {
        if (ssid == null || ssid.isBlank()) {
            throw new IllegalArgumentException("SSID must not be empty");
        }
        StringBuilder sb = new StringBuilder(64 + ssid.length() + (password == null ? 0 : password.length));
        sb.append("{\"cmd\":\"SET_WIFI\",\"ssid\":\"");
        appendJsonEscaped(sb, ssid);
        sb.append("\",\"pass\":\"");
        if (password != null) {
            for (char ch : password) {
                appendJsonEscapedChar(sb, ch);
            }
        }
        sb.append("\"}\n");
        char[] raw = new char[sb.length()];
        sb.getChars(0, sb.length(), raw, 0);
        sb.setLength(0);
        ByteBuffer bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(raw));
        Arrays.fill(raw, '\0');
        byte[] out = new byte[bb.remaining()];
        bb.get(out);
        if (bb.hasArray()) {
            Arrays.fill(bb.array(), (byte) 0);
        }
        return out;
    }

    public static String buildClearWifiCommand() {
        return "{\"cmd\":\"CLEAR_WIFI\"}";
    }

    private static void appendJsonEscaped(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            appendJsonEscapedChar(sb, s.charAt(i));
        }
    }

    private static void appendJsonEscapedChar(StringBuilder sb, char c) {
        if (c == '"' || c == '\\') {
            sb.append('\\').append(c);
        } else if (c >= 32) {
            sb.append(c);
        }
    }

    private static double[] extractSamplesArray(JsonObject obj) {
        if (obj.has("samples") && obj.get("samples").isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray("samples");
            if (!arr.isEmpty()) {
                double[] out = new double[arr.size()];
                int i = 0;
                for (JsonElement el : arr) {
                    out[i++] = el.getAsDouble();
                }
                return out;
            }
        }
        double rms = obj.has("rms") ? obj.get("rms").getAsDouble() : 0.0;
        return new double[]{rms, -rms, rms, -rms};
    }

    private static String getString(JsonObject obj, String key, String fallback) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : fallback;
    }
}
