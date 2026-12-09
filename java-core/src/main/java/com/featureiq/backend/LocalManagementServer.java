package com.featureiq.backend;

import com.featureiq.util.FeatureIQLogger;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Trusted local/internal AES-256-GCM management server for Wi-Fi provisioning and control.
 * Binds strictly to {@code 127.0.0.1} by default (or private internal Docker network when
 * {@code FEATUREIQ_ALLOW_INTERNAL_MGMT=true}, never published to host network).
 */
public final class LocalManagementServer {

    private static final Logger LOG = FeatureIQLogger.getLogger(LocalManagementServer.class);
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY_BYTES = 16_384;

    private final HttpServer server;
    private final ManagementCrypto crypto;
    private final WifiManagementModels.WifiControlHandler handler;
    private final boolean allowInternalDockerNet;

    private LocalManagementServer(
            HttpServer server,
            ManagementCrypto crypto,
            WifiManagementModels.WifiControlHandler handler,
            boolean allowInternalDockerNet) {
        this.server = server;
        this.crypto = crypto;
        this.handler = handler;
        this.allowInternalDockerNet = allowInternalDockerNet;
        this.server.createContext("/api/wifi/manage", this::handleEncryptedRequest);
        this.server.setExecutor(Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "FeatureIQ-LocalMgmt");
            t.setDaemon(true);
            return t;
        }));
    }

    public static LocalManagementServer startDefault(WifiManagementModels.WifiControlHandler handler) throws IOException {
        String bindHost = System.getenv().getOrDefault("FEATUREIQ_MGMT_BIND", "127.0.0.1").trim();
        int port = resolveMgmtPort();
        boolean allowInternal = "true".equalsIgnoreCase(System.getenv("FEATUREIQ_ALLOW_INTERNAL_MGMT"));
        byte[] keyBytes = ManagementCrypto.loadOrCreateKeyBytes(ManagementCrypto.resolveKeyFile());
        return start(bindHost, port, allowInternal, keyBytes, handler);
    }

    public static LocalManagementServer start(
            String bindHost,
            int port,
            boolean allowInternalDockerNet,
            byte[] keyBytes,
            WifiManagementModels.WifiControlHandler handler) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress(bindHost, port), 16);
        LocalManagementServer mgmt = new LocalManagementServer(
                http, new ManagementCrypto(keyBytes), handler, allowInternalDockerNet);
        http.start();
        LOG.info("Local Wi-Fi management endpoint listening on " + bindHost + ":" + http.getAddress().getPort()
                + " (allowInternalNet=" + allowInternalDockerNet + ", AES-256-GCM authenticated)");
        return mgmt;
    }

    public static int resolveMgmtPort() {
        String env = System.getenv("FEATUREIQ_MGMT_PORT");
        if (env != null && !env.isBlank()) {
            try {
                return Integer.parseInt(env.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return ManagementCrypto.DEFAULT_MGMT_PORT;
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void handleEncryptedRequest(HttpExchange ex) throws IOException {
        try {
            InetAddress remoteAddr = ex.getRemoteAddress() != null ? ex.getRemoteAddress().getAddress() : null;
            if (!ManagementCrypto.isTrustedSourceAddress(remoteAddr, allowInternalDockerNet)) {
                sendPlainError(ex, 403, "Untrusted management client address");
                return;
            }
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                sendPlainError(ex, 405, "Method not allowed");
                return;
            }
            byte[] bodyBytes;
            try (InputStream is = ex.getRequestBody()) {
                bodyBytes = is.readNBytes(MAX_BODY_BYTES + 1);
            }
            if (bodyBytes.length == 0 || bodyBytes.length > MAX_BODY_BYTES) {
                sendPlainError(ex, 400, "Invalid encrypted request size");
                return;
            }

            String envelope = new String(bodyBytes, StandardCharsets.UTF_8);
            String decryptedJson = crypto.decrypt(envelope);
            JsonObject req = JsonParser.parseString(decryptedJson).getAsJsonObject();

            long ts = req.has("ts") ? req.get("ts").getAsLong() : 0L;
            String nonce = req.has("nonce") ? req.get("nonce").getAsString() : "";
            if (!crypto.acceptTimestampAndNonce(ts, nonce)) {
                sendPlainError(ex, 401, "Expired or replayed management request");
                return;
            }

            String op = req.has("op") ? req.get("op").getAsString() : "";
            Object resultPayload = switch (op) {
                case "STATUS" -> handler.getWifiManagementStatus();
                case "PROVISION" -> {
                    String ssid = req.has("ssid") ? req.get("ssid").getAsString() : "";
                    char[] passChars = req.has("pass") && !req.get("pass").isJsonNull()
                            ? req.get("pass").getAsString().toCharArray()
                            : new char[0];
                    try {
                        yield handler.provisionWifiOverUsb(ssid, passChars);
                    } finally {
                        Arrays.fill(passChars, '\0');
                    }
                }
                case "CONNECT_IP" -> {
                    String ip = req.has("ip") ? req.get("ip").getAsString() : "";
                    int port = req.has("port") ? req.get("port").getAsInt() : Esp32WifiBridge.DEFAULT_STREAM_PORT;
                    yield handler.connectWifiWithVerification(ip, port);
                }
                case "DISCONNECT" -> handler.disconnectWifiGracefully();
                case "CLEAR" -> handler.clearSavedWifiOverUsb();
                default -> new WifiManagementModels.WifiActionOutcome(
                        false, "UNKNOWN_OP", "Unsupported management operation: " + op,
                        handler.getWifiManagementStatus());
            };

            String encryptedResp = crypto.encrypt(GSON.toJson(resultPayload));
            byte[] respBytes = encryptedResp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, respBytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(respBytes);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Rejected/failed management request (details redacted): " + e.getClass().getSimpleName());
            sendPlainError(ex, 401, "Authentication or management execution failed");
        }
    }

    private void sendPlainError(HttpExchange ex, int status, String msg) throws IOException {
        byte[] bytes = msg.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    public void stop() {
        server.stop(0);
    }
}
