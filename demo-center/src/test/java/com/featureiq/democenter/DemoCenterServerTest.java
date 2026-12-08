package com.featureiq.democenter;

import com.featureiq.db.DbConfig;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DemoCenterServerTest {

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (cwd.getFileName() != null && cwd.getFileName().toString().equals("demo-center")) {
            return cwd.getParent();
        }
        return cwd;
    }

    @Test
    void mysqlInspectorEnforcesStrictTableAllowlist() {
        assertTrue(ReadOnlyMySqlInspector.isAllowedTable("waveform_sessions"));
        assertTrue(ReadOnlyMySqlInspector.isAllowedTable("devices"));
        assertFalse(ReadOnlyMySqlInspector.isAllowedTable("users; DROP TABLE devices;"));
        assertFalse(ReadOnlyMySqlInspector.isAllowedTable("mysql.user"));

        ReadOnlyMySqlInspector inspector = new ReadOnlyMySqlInspector(
                new DbConfig("jdbc:mysql://localhost:3306/featureiq", "", "", false));
        assertThrows(IllegalArgumentException.class,
                () -> inspector.queryTableRows("nonexistent_table", 10, 0, null));
    }

    @Test
    void workspaceInspectorBlocksSensitivePathsAndReadsSources() {
        WorkspaceInspector inspector = new WorkspaceInspector(resolveRepoRoot());

        assertThrows(SecurityException.class, () -> inspector.readTextFile("../etc/passwd"));
        assertThrows(SecurityException.class, () -> inspector.readTextFile("database/db.properties"));
        assertThrows(SecurityException.class, () -> inspector.readTextFile(".env"));

        Map<String, Object> circular = inspector.readTextFile(
                "java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java");
        assertEquals(true, circular.get("readOnly"));
        assertEquals("java", circular.get("language"));
        assertTrue(String.valueOf(circular.get("content")).contains("class CircularWaveformBuffer"));

        Map<String, Object> catalog = inspector.buildCatalog();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> categories = (List<Map<String, Object>>) catalog.get("categories");
        assertTrue(categories.stream().anyMatch(c -> "data-structures".equals(c.get("id"))));
        assertTrue(categories.stream().anyMatch(c -> "rmi".equals(c.get("id"))));
        assertTrue(categories.stream().anyMatch(c -> "jdbc".equals(c.get("id"))));
        assertTrue(categories.stream().anyMatch(c -> "firmware".equals(c.get("id"))));
        assertTrue(categories.stream().anyMatch(c -> "docker".equals(c.get("id"))));

        Path diagram = inspector.resolveVisualAsset("docs/submission_assets/11_docker_plug_and_play_architecture.svg");
        assertTrue(diagram.getFileName().toString().endsWith(".svg"));
    }

    @Test
    void httpServerServesReadOnlyPortalAndRejectsMutations() throws Exception {
        Path root = resolveRepoRoot();
        WorkspaceInspector ws = new WorkspaceInspector(root);
        ReadOnlyMySqlInspector db = new ReadOnlyMySqlInspector(
                new DbConfig("jdbc:mysql://localhost:3306/featureiq", "", "", false));
        DockerProbeService probe = new DockerProbeService("127.0.0.1", 59999, "", 6080, db);

        try (DemoCenterHttpServer server = new DemoCenterHttpServer(0, ws, db, probe)) {
            server.start();
            String base = "http://127.0.0.1:" + server.getPort();
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> htmlRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, htmlRes.statusCode());
            assertTrue(htmlRes.body().contains("Faculty Demonstration Center"));

            HttpResponse<String> catalogRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/catalog")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, catalogRes.statusCode());
            assertEquals("*", catalogRes.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
            assertEquals("true", catalogRes.headers().firstValue("Access-Control-Allow-Private-Network").orElse(""));
            assertTrue(catalogRes.body().contains("CircularWaveformBuffer"));

            HttpResponse<String> liveRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/live-telemetry")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, liveRes.statusCode());
            assertTrue(liveRes.body().contains("\"readOnly\":true"));

            HttpResponse<String> blockedSecret = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/file?path=database/db.properties")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, blockedSecret.statusCode());

            HttpResponse<String> postRejected = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/file"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(405, postRejected.statusCode());
        }
    }
}
