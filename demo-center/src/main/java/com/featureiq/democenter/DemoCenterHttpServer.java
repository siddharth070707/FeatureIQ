package com.featureiq.democenter;

import com.featureiq.db.DbConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Browser-accessible, strictly read-only Faculty Demonstration Center HTTP server.
 * Serves the dark-themed portal and read-only JSON/asset endpoints for inspecting
 * MySQL tables, Java sources, data structures, RMI, JDBC, firmware, Docker status,
 * automated test reports, diagrams, and project documentation.
 */
public class DemoCenterHttpServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor;
    private final Gson gson = new GsonBuilder().serializeNulls().create();

    private final WorkspaceInspector workspaceInspector;
    private final ReadOnlyMySqlInspector mysqlInspector;
    private final DockerProbeService dockerProbeService;

    public DemoCenterHttpServer(
            int port,
            WorkspaceInspector workspaceInspector,
            ReadOnlyMySqlInspector mysqlInspector,
            DockerProbeService dockerProbeService) throws IOException {
        this.workspaceInspector = workspaceInspector;
        this.mysqlInspector = mysqlInspector;
        this.dockerProbeService = dockerProbeService;

        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.executor = Executors.newFixedThreadPool(8);
        this.server.setExecutor(executor);
        registerRoutes();
    }

    public static void main(String[] args) throws Exception {
        int port = parseIntEnv("FEATUREIQ_DEMO_PORT", 8080);
        Path repoRoot = Path.of(envOrDefault("FEATUREIQ_REPO_ROOT", "."));
        String rmiHost = envOrDefault("FEATUREIQ_RMI_HOST", "localhost");
        int rmiPort = parseIntEnv("FEATUREIQ_RMI_PORT", 1099);
        String dashboardProbeUrl = envOrDefault("FEATUREIQ_DASHBOARD_PROBE_URL", "http://127.0.0.1:6080/vnc.html");
        int dashboardPublicPort = parseIntEnv("FEATUREIQ_DASHBOARD_PUBLIC_PORT", 6080);

        DbConfig dbConfig = DbConfig.load();
        WorkspaceInspector workspaceInspector = new WorkspaceInspector(repoRoot);
        ReadOnlyMySqlInspector mysqlInspector = new ReadOnlyMySqlInspector(dbConfig);
        DockerProbeService probeService = new DockerProbeService(
                rmiHost, rmiPort, dashboardProbeUrl, dashboardPublicPort, mysqlInspector);

        DemoCenterHttpServer demoServer = new DemoCenterHttpServer(
                port, workspaceInspector, mysqlInspector, probeService);
        demoServer.start();
        System.out.println("FeatureIQ Faculty Demonstration Center listening on http://0.0.0.0:" + demoServer.getPort());
        Thread.currentThread().join();
    }

    public void start() {
        server.start();
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(1);
        executor.shutdownNow();
    }

    private void registerRoutes() {
        server.createContext("/", ex -> handleStatic(ex, "/web/index.html", "text/html; charset=utf-8"));
        server.createContext("/styles.css", ex -> handleStatic(ex, "/web/styles.css", "text/css; charset=utf-8"));
        server.createContext("/app.js", ex -> handleStatic(ex, "/web/app.js", "application/javascript; charset=utf-8"));
        server.createContext("/health", ex -> handleGetJson(ex, () -> Map.of("status", "UP", "readOnly", true)));

        server.createContext("/api/overview", ex -> handleGetJson(ex, dockerProbeService::collectOverview));
        server.createContext("/api/live-telemetry", ex -> handleGetJson(ex, dockerProbeService::collectLiveTelemetry));
        server.createContext("/api/catalog", ex -> handleGetJson(ex, workspaceInspector::buildCatalog));
        server.createContext("/api/tests", ex -> handleGetJson(ex, workspaceInspector::inspectTestReportsAndMetrics));
        server.createContext("/api/mysql/tables", ex -> handleGetJson(ex, mysqlInspector::inspectTables));

        server.createContext("/api/file", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            handleGetJson(ex, () -> workspaceInspector.readTextFile(q.get("path")));
        });

        server.createContext("/api/mysql/rows", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String table = q.get("table");
            int limit = parseIntSafe(q.get("limit"), 40);
            int offset = parseIntSafe(q.get("offset"), 0);
            String sessionId = q.get("sessionId");
            handleGetJson(ex, () -> mysqlInspector.queryTableRows(table, limit, offset, sessionId));
        });

        server.createContext("/api/asset", ex -> handleVisualAsset(ex));
    }

    private void handleStatic(HttpExchange ex, String resourcePath, String contentType) throws IOException {
        if (!enforceGet(ex)) {
            return;
        }
        String reqPath = ex.getRequestURI().getPath();
        if ("/".equals(reqPath) && !"/web/index.html".equals(resourcePath)) {
            sendError(ex, 404, "Not found");
            return;
        }
        if ("/web/index.html".equals(resourcePath) && !"/".equals(reqPath) && !"/index.html".equals(reqPath)) {
            sendError(ex, 404, "Not found");
            return;
        }
        try (InputStream in = DemoCenterHttpServer.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                sendError(ex, 404, "Resource missing: " + resourcePath);
                return;
            }
            byte[] bytes = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", contentType);
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            applyCorsHeaders(ex);
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
    }

    private void handleVisualAsset(HttpExchange ex) throws IOException {
        if (!enforceGet(ex)) {
            return;
        }
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        try {
            Path asset = workspaceInspector.resolveVisualAsset(q.get("path"));
            byte[] bytes = Files.readAllBytes(asset);
            String name = asset.getFileName().toString().toLowerCase();
            String mime = name.endsWith(".svg") ? "image/svg+xml; charset=utf-8" : "image/png";
            ex.getResponseHeaders().set("Content-Type", mime);
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            applyCorsHeaders(ex);
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } catch (SecurityException se) {
            sendJson(ex, 403, Map.of("error", se.getMessage()));
        } catch (IllegalArgumentException iae) {
            sendJson(ex, 404, Map.of("error", iae.getMessage()));
        }
    }

    @FunctionalInterface
    private interface JsonSupplier {
        Object get();
    }

    private void handleGetJson(HttpExchange ex, JsonSupplier supplier) throws IOException {
        if (!enforceGet(ex)) {
            return;
        }
        try {
            Object payload = supplier.get();
            sendJson(ex, 200, payload);
        } catch (SecurityException se) {
            sendJson(ex, 403, Map.of("error", se.getMessage()));
        } catch (IllegalArgumentException iae) {
            sendJson(ex, 400, Map.of("error", iae.getMessage()));
        } catch (Exception e) {
            sendJson(ex, 500, Map.of("error", e.getMessage() == null ? "Internal error" : e.getMessage()));
        }
    }

    private boolean enforceGet(HttpExchange ex) throws IOException {
        applyCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return false;
        }
        if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
            return true;
        }
        ex.getResponseHeaders().set("Allow", "GET, OPTIONS");
        sendJson(ex, 405, Map.of("error", "Read-only Demonstration Center accepts GET requests only"));
        return false;
    }

    private void applyCorsHeaders(HttpExchange ex) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        ex.getResponseHeaders().set("Access-Control-Allow-Private-Network", "true");
    }

    private void sendJson(HttpExchange ex, int statusCode, Object body) throws IOException {
        byte[] jsonBytes = gson.toJson(body).getBytes(StandardCharsets.UTF_8);
        applyCorsHeaders(ex);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(statusCode, jsonBytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(jsonBytes);
        }
    }

    private void sendError(HttpExchange ex, int statusCode, String message) throws IOException {
        sendJson(ex, statusCode, Map.of("error", message));
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String val = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                params.put(key, val);
            }
        }
        return params;
    }

    private static int parseIntSafe(String raw, int fallback) {
        try {
            return raw == null || raw.isBlank() ? fallback : Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static int parseIntEnv(String key, int fallback) {
        return parseIntSafe(System.getenv(key), fallback);
    }

    private static String envOrDefault(String key, String fallback) {
        String val = System.getenv(key);
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }
}
