package com.featureiq.backend;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * Authenticated AES-256-GCM client for communicating with {@link LocalManagementServer}.
 */
public final class LocalManagementClient {

    private static final Gson GSON = new Gson();
    private final String host;
    private final int port;
    private final ManagementCrypto crypto;
    private final HttpClient http;

    public LocalManagementClient(String host, int port, byte[] keyBytes) {
        this.host = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();
        this.port = port > 0 ? port : ManagementCrypto.DEFAULT_MGMT_PORT;
        this.crypto = new ManagementCrypto(keyBytes);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public static LocalManagementClient fromEnvironment(String defaultHost) throws Exception {
        String host = System.getenv("FEATUREIQ_MGMT_HOST");
        if (host == null || host.isBlank()) {
            host = (defaultHost == null || defaultHost.isBlank()) ? "127.0.0.1" : defaultHost;
        }
        int port = LocalManagementServer.resolveMgmtPort();
        byte[] key = ManagementCrypto.loadOrCreateKeyBytes(ManagementCrypto.resolveKeyFile());
        return new LocalManagementClient(host, port, key);
    }

    public WifiManagementModels.WifiManagementStatus fetchStatus() throws Exception {
        JsonObject req = baseEnvelope("STATUS");
        return send(req, WifiManagementModels.WifiManagementStatus.class);
    }

    public WifiManagementModels.WifiActionOutcome provisionWifi(String ssid, char[] password) throws Exception {
        JsonObject req = baseEnvelope("PROVISION");
        req.addProperty("ssid", ssid == null ? "" : ssid);
        req.addProperty("pass", password == null ? "" : new String(password));
        String plain = GSON.toJson(req);
        byte[] plainBytes = plain.getBytes(StandardCharsets.UTF_8);
        try {
            return sendRaw(plainBytes, WifiManagementModels.WifiActionOutcome.class);
        } finally {
            java.util.Arrays.fill(plainBytes, (byte) 0);
        }
    }

    public WifiManagementModels.WifiActionOutcome connectIp(String ip, int streamPort) throws Exception {
        JsonObject req = baseEnvelope("CONNECT_IP");
        req.addProperty("ip", ip == null ? "" : ip.trim());
        req.addProperty("port", streamPort);
        return send(req, WifiManagementModels.WifiActionOutcome.class);
    }

    public WifiManagementModels.WifiActionOutcome disconnectWifi() throws Exception {
        return send(baseEnvelope("DISCONNECT"), WifiManagementModels.WifiActionOutcome.class);
    }

    public WifiManagementModels.WifiActionOutcome clearSavedWifi() throws Exception {
        return send(baseEnvelope("CLEAR"), WifiManagementModels.WifiActionOutcome.class);
    }

    private JsonObject baseEnvelope(String op) {
        JsonObject obj = new JsonObject();
        obj.addProperty("op", op);
        obj.addProperty("ts", System.currentTimeMillis());
        obj.addProperty("nonce", UUID.randomUUID().toString());
        return obj;
    }

    private <T> T send(JsonObject req, Class<T> clazz) throws Exception {
        return sendRaw(GSON.toJson(req).getBytes(StandardCharsets.UTF_8), clazz);
    }

    private <T> T sendRaw(byte[] plaintextBytes, Class<T> clazz) throws Exception {
        String encryptedReq = crypto.encryptBytes(plaintextBytes);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + host + ":" + port + "/api/wifi/manage"))
                .timeout(Duration.ofSeconds(25))
                .header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(encryptedReq, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Management endpoint rejected request (HTTP " + response.statusCode() + ")");
        }
        String decryptedResp = crypto.decrypt(response.body());
        return GSON.fromJson(decryptedResp, clazz);
    }
}
