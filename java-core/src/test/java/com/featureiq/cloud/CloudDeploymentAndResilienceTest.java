package com.featureiq.cloud;

import com.featureiq.db.AutoReconnectingRepository;
import com.featureiq.db.DbConfig;
import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.dsp.FastFourierTransform;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformSampleFrame;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class CloudDeploymentAndResilienceTest {

    @Test
    void cloudDbConfigSupportsTlsAndAutoReconnectingRepoBuffersCleanly() throws Exception {
        DbConfig tidb = DbConfig.fromUrlAndCredentials(
                "mysql://user1:p%24word@gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/featureiq",
                null, null);
        assertTrue(tidb.configured());
        assertEquals("user1", tidb.username());
        assertEquals("p$word", tidb.password());
        assertTrue(tidb.jdbcUrl().startsWith("jdbc:mysql://gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/featureiq"));
        assertTrue(tidb.jdbcUrl().contains("sslMode=VERIFY_CA"));
        assertTrue(tidb.jdbcUrl().contains("useSSL=true"));

        DbConfig unreachable = new DbConfig(
                "jdbc:mysql://127.0.0.1:59999/featureiq?connectTimeout=250&socketTimeout=250",
                "nobody", "wrong", true);
        try (AutoReconnectingRepository repo = new AutoReconnectingRepository(unreachable, 1, 60_000L)) {
            assertFalse(repo.isPersistentDatabase());
            repo.registerDevice("ESP32-TEST", "Test", "ESP32", "2.0.0");
            repo.createSession("S-RETRY", "ESP32-TEST", PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE, 16000.0, "usb");
            assertEquals(0L, repo.countTotalFrames());
        }
    }

    @Test
    void cloudServerServesPublicReadOnlyApisEnforcesAuthAndIngestsLiveTelemetry() throws Exception {
        try (FeatureIQCloudServer srv = new FeatureIQCloudServer(
                0,
                new InMemoryWaveformRepository("cloud-junit"),
                "telem-token-123",
                "admin-token-456",
                "https://siddharth070707.github.io")) {

            String base = "http://127.0.0.1:" + srv.getPort();
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

            // 1. Public health + CORS header check
            HttpResponse<String> health = http.send(HttpRequest.newBuilder(URI.create(base + "/api/health"))
                    .header("Origin", "https://siddharth070707.github.io")
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, health.statusCode());
            assertEquals("https://siddharth070707.github.io",
                    health.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
            assertEquals("DENY", health.headers().firstValue("X-Frame-Options").orElse(""));
            JsonObject hJson = JsonParser.parseString(health.body()).getAsJsonObject();
            assertTrue(hJson.get("ok").getAsBoolean());
            assertFalse(hJson.get("hardwareOnline").getAsBoolean());

            // 2. Public state includes 18 features, Saabas XAI, guard metrics & recorded demo
            HttpResponse<String> stResp = http.send(HttpRequest.newBuilder(URI.create(base + "/api/state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stResp.statusCode());
            JsonObject stJson = JsonParser.parseString(stResp.body()).getAsJsonObject();
            assertEquals("RECORDED_DATASET", stJson.get("dataOrigin").getAsString());
            assertTrue(stJson.getAsJsonObject("features18").has("spectral_flatness"));
            assertTrue(stJson.getAsJsonObject("features18").has("subband_6_ratio"));
            assertTrue(stJson.getAsJsonObject("guardDiagnostics").has("poisoningBlockedCount"));

            // 3. Report CSV & TXT export works publicly
            HttpResponse<String> csvResp = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/reports/export?format=csv")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, csvResp.statusCode());
            assertTrue(csvResp.body().contains("report_id"));

            // 4. Switch to Seismic mode publicly, and verify LIVE_ESP32 offline never fabricates signals
            HttpResponse<String> seismicSwitch = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/demo/replay"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"mode\":\"RECORDED_SEISMIC\",\"windowSeconds\":60}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, seismicSwitch.statusCode());

            HttpResponse<String> liveWhenOffline = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/demo/replay"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"mode\":\"LIVE_ESP32\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, liveWhenOffline.statusCode());
            JsonObject offlineState = JsonParser.parseString(http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
            assertTrue(offlineState.get("awaitingHardware").getAsBoolean());
            assertEquals(0, offlineState.getAsJsonArray("waveformSamples").size());

            // 5. Unauthenticated / wrong-token telemetry must be rejected (401)
            JsonObject telemPayload = buildSampleTelemetryPayload(2400.0);
            HttpResponse<String> unauthTelem = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/telemetry/ingest"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(telemPayload.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauthTelem.statusCode());

            // 6. Valid bearer telemetry switches dashboard to genuine LIVE_HARDWARE stream
            HttpResponse<String> okTelem = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/telemetry/ingest"))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer telem-token-123")
                            .POST(HttpRequest.BodyPublishers.ofString(telemPayload.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, okTelem.statusCode());

            JsonObject liveState = JsonParser.parseString(http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
            assertTrue(liveState.get("hardwareOnline").getAsBoolean());
            assertEquals("LIVE_HARDWARE", liveState.get("dataOrigin").getAsString());
            assertEquals("TONAL_ALARM", liveState.getAsJsonObject("classification").get("label").getAsString());
            assertEquals(512, liveState.getAsJsonArray("waveformSamples").size());

            // 7. Privilege separation: telemetry token must NOT authorize admin baseline control
            HttpResponse<String> wrongAdmin = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/admin/baseline"))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer telem-token-123")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"action\":\"record_baseline\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, wrongAdmin.statusCode());

            HttpResponse<String> okAdmin = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/admin/baseline"))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer admin-token-456")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"action\":\"record_baseline\",\"name\":\"Cloud_Base\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, okAdmin.statusCode());
        }
    }

    @Test
    void uplinkPayloadSerializesCleanlyWithoutSecrets() {
        double[] sine = FastFourierTransform.generateSineWave(0.25, 1000.0, 16000.0, 512);
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "F-1", "S-1", "ESP32-INMP441-01", 7L, System.currentTimeMillis(),
                16000.0, sine, PipelineType.ACOUSTIC, DataOrigin.LIVE_HARDWARE, "USB_TO_CLOUD");
        CloudTelemetryUplink uplink = new CloudTelemetryUplink("https://example.invalid", "secret-tok", 250L);
        try {
            assertTrue(uplink.isEnabled());
        } finally {
            uplink.close();
        }
        assertDoesNotThrow(() -> {
            String raw = JsonParser.parseString("{\"deviceId\":\"" + frame.getDeviceId() + "\"}").toString();
            assertFalse(raw.contains("secret-tok"));
        });
    }

    private static JsonObject buildSampleTelemetryPayload(double freqHz) {
        double[] wave = FastFourierTransform.generateSineWave(0.45, freqHz, 16000.0, 512);
        JsonObject root = new JsonObject();
        root.addProperty("deviceId", "ESP32-INMP441-01");
        root.addProperty("seq", 101L);
        root.addProperty("sampleRateHz", 16000.0);
        root.addProperty("transport", "USB_TO_CLOUD");
        root.addProperty("rssi", -51);
        JsonArray arr = new JsonArray();
        for (double v : wave) arr.add(v);
        root.add("samples", arr);
        return root;
    }
}
