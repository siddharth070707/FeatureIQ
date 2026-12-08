package com.featureiq.democenter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Confined, strictly read-only repository explorer for source code, firmware,
 * Docker configuration, test reports, architecture diagrams, and documentation.
 */
public class WorkspaceInspector {

    private static final int MAX_TEXT_BYTES = 512 * 1024;
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            ".java", ".xml", ".sql", ".md", ".txt", ".sh", ".yml", ".yaml",
            ".properties", ".template", ".example", ".json", ".ino", ".h", ".cpp", ".py", ".svg"
    );
    private static final Set<String> BINARY_ASSET_EXTENSIONS = Set.of(".png", ".svg", ".jpg", ".jpeg");

    private final Path repoRoot;
    private final Gson gson = new GsonBuilder().create();

    public WorkspaceInspector(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    public Path getRepoRoot() {
        return repoRoot;
    }

    public Map<String, Object> buildCatalog() {
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("repoRootName", repoRoot.getFileName() == null ? "FeatureIQ" : repoRoot.getFileName().toString());
        catalog.put("readOnly", true);

        List<Map<String, Object>> categories = new ArrayList<>();
        categories.add(category("data-structures", "Data Structures",
                "Core algorithmic data structures implemented in java-core.",
                List.of(
                        item("java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java",
                                "CircularWaveformBuffer.java", "Fixed 16,384-sample O(1) ring buffer"),
                        item("java-core/src/main/java/com/featureiq/backend/AnomalyPriorityQueue.java",
                                "AnomalyPriorityQueue.java", "Thread-safe severity/Z-score max-PriorityQueue"),
                        item("java-core/src/main/java/com/featureiq/backend/ClassificationFeatureLookup.java",
                                "ClassificationFeatureLookup.java", "O(1) HashMap lookup by frameId & label counts"),
                        item("java-core/src/main/java/com/featureiq/backend/WaveformHistoryStore.java",
                                "WaveformHistoryStore.java", "Bounded ArrayList history with multi-criteria filter"),
                        item("java-core/src/main/java/com/featureiq/backend/FrameProcessingQueue.java",
                                "FrameProcessingQueue.java", "Bounded ArrayBlockingQueue(256) producer-consumer")
                )));

        categories.add(category("rmi", "Java RMI Architecture",
                "Distributed remote interface, registry server, async worker pipeline, and Swing client.",
                List.of(
                        item("java-core/src/main/java/com/featureiq/rmi/FeatureIQService.java",
                                "FeatureIQService.java", "Remote interface contract (RMI_BIND_NAME = FeatureIQService)"),
                        item("java-core/src/main/java/com/featureiq/rmi/FeatureIQServiceImpl.java",
                                "FeatureIQServiceImpl.java", "RMI service implementation, DSP queue, FIQ1 auto-detect"),
                        item("java-core/src/main/java/com/featureiq/rmi/FeatureIQServerMain.java",
                                "FeatureIQServerMain.java", "Standalone RMI Registry bootstrap (port 1099)"),
                        item("dashboard/src/main/java/com/featureiq/dashboard/FeatureIQDashboardFrame.java",
                                "FeatureIQDashboardFrame.java", "Swing RMI client with non-blocking 180 ms SwingWorker polling")
                )));

        categories.add(category("jdbc", "MySQL & Java JDBC",
                "Parameterized JDBC repository, externalized credentials, transactions, and 5-table schema.",
                List.of(
                        item("java-core/src/main/java/com/featureiq/db/MySqlWaveformRepository.java",
                                "MySqlWaveformRepository.java", "Pooled JDBC repository with transactional commits"),
                        item("java-core/src/main/java/com/featureiq/db/WaveformRepository.java",
                                "WaveformRepository.java", "Storage interface shared by MySQL & fallback stores"),
                        item("java-core/src/main/java/com/featureiq/db/DbConfig.java",
                                "DbConfig.java", "Loads credentials from env vars or db.properties"),
                        item("java-core/src/main/java/com/featureiq/db/InMemoryWaveformRepository.java",
                                "InMemoryWaveformRepository.java", "Graceful fallback repository when DB unavailable"),
                        item("database/schema.sql",
                                "schema.sql", "Normalized 5-table InnoDB schema (PK/FK/indexes)"),
                        item("database/db.properties.template",
                                "db.properties.template", "Credential configuration template")
                )));

        categories.add(category("firmware", "ESP32 Firmware & Edge AI",
                "ESP32-WROOM-32 + INMP441 I2S C++ DSP, exported decision tree, and parity checks.",
                List.of(
                        item("firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino",
                                "FeatureIQ_ESP32.ino", "I2S DMA acquisition + FIQ1 USB serial protocol (115200)"),
                        item("firmware/FeatureIQ_ESP32/feature_extractor.h",
                                "feature_extractor.h", "Fixed-size 512-sample C++ Hann FFT & 10-feature extractor"),
                        item("firmware/FeatureIQ_ESP32/edge_ai_model.h",
                                "edge_ai_model.h", "Exported acoustic decision tree classifier in C++"),
                        item("edge-ai/verify_model_parity.py",
                                "verify_model_parity.py", "Verifies 100% parity between JSON tree and C++ header"),
                        item("edge-ai/MODEL_CARD.md",
                                "MODEL_CARD.md", "ESC-50 & EarthScope model metrics & methodology")
                )));

        categories.add(category("docker", "Docker & Plug-and-Play",
                "Multi-container orchestration, non-privileged USB serial rules, and noVNC streaming.",
                List.of(
                        item("docker-compose.yml",
                                "docker-compose.yml", "MySQL + Backend + Swing noVNC + Demo Center services"),
                        item("docker/Dockerfile.backend",
                                "Dockerfile.backend", "Multi-stage Maven + Temurin 21 JRE backend container"),
                        item("docker/Dockerfile.dashboard",
                                "Dockerfile.dashboard", "Temurin 21 + Xvfb + Openbox + x11vnc + noVNC container"),
                        item("docker/Dockerfile.demo-center",
                                "Dockerfile.demo-center", "Read-only browser Faculty Demonstration Center container"),
                        item("docker/start-dashboard.sh",
                                "start-dashboard.sh", "Virtual X11 display, VNC, websockify, and Swing launcher"),
                        item(".env.docker.example",
                                ".env.docker.example", "Docker Compose environment variable defaults")
                )));

        categories.add(category("java-all", "All Java Source Files",
                "Complete read-only tree of Java sources across java-core, dashboard, and demo-center.",
                scanMatchingFiles(List.of("java-core/src", "dashboard/src", "demo-center/src"), ".java")));

        categories.add(category("docs", "Project Documentation",
                "Technical reports, Docker deployment guide, Viva Q&A, requirements checklist, and checklists.",
                existingItems(List.of(
                        item("README.md", "README.md", "Project overview and quick-start guide"),
                        item("docs/DOCKER_DEPLOYMENT.md", "DOCKER_DEPLOYMENT.md", "Plug-and-play Docker guide & offline tar instructions"),
                        item("docs/VIVA_GUIDE.md", "VIVA_GUIDE.md", "Code walkthrough & likely faculty viva answers"),
                        item("docs/PROJECT_REPORT.md", "PROJECT_REPORT.md", "Full academic report, architecture & metrics"),
                        item("docs/REQUIREMENTS_CHECKLIST.md", "REQUIREMENTS_CHECKLIST.md", "Compliance audit across all phases"),
                        item("docs/PROGRESS.md", "PROGRESS.md", "Chronological milestone & fix log"),
                        item("docs/RETURN_CHECKLIST.md", "RETURN_CHECKLIST.md", "Hardware connection & physical verification steps"),
                        item("edge-ai/MODEL_CARD.md", "MODEL_CARD.md", "Dataset provenance & model evaluation report")
                ))));

        catalog.put("categories", categories);
        catalog.put("diagrams", scanVisualAssets("docs/submission_assets", Set.of(".svg", ".png")));
        catalog.put("screenshots", scanVisualAssets("docs/screenshots", Set.of(".png")));
        return catalog;
    }

    public Map<String, Object> readTextFile(String relativePath) {
        Path resolved = resolveSafeReadableFile(relativePath, TEXT_EXTENSIONS);
        try {
            long size = Files.size(resolved);
            if (size > MAX_TEXT_BYTES) {
                throw new IllegalArgumentException("File exceeds maximum read-only viewer size (" + MAX_TEXT_BYTES + " bytes)");
            }
            String content = Files.readString(resolved, StandardCharsets.UTF_8);
            long lineCount = content.isEmpty() ? 0 : content.lines().count();

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("path", normalizeRelative(resolved));
            out.put("name", resolved.getFileName().toString());
            out.put("sizeBytes", size);
            out.put("lineCount", lineCount);
            out.put("readOnly", true);
            out.put("language", inferLanguage(resolved.getFileName().toString()));
            out.put("content", content);
            return out;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read file: " + relativePath, ex);
        }
    }

    public Path resolveVisualAsset(String relativePath) {
        Path resolved = resolveSafeReadableFile(relativePath, BINARY_ASSET_EXTENSIONS);
        String norm = normalizeRelative(resolved);
        if (!norm.startsWith("docs/submission_assets/") && !norm.startsWith("docs/screenshots/")) {
            throw new SecurityException("Visual assets may only be served from docs/submission_assets/ or docs/screenshots/");
        }
        return resolved;
    }

    public Map<String, Object> inspectTestReportsAndMetrics() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> suites = new ArrayList<>();
        int totalTests = 0;
        int totalFailures = 0;
        int totalErrors = 0;
        int totalSkipped = 0;
        double totalTimeSec = 0.0;

        for (String moduleReportsDir : List.of("java-core/target/surefire-reports", "demo-center/target/surefire-reports")) {
            Path dir = repoRoot.resolve(moduleReportsDir).normalize();
            if (!Files.isDirectory(dir)) {
                continue;
            }
            List<Path> xmlFiles;
            try (Stream<Path> s = Files.list(dir)) {
                xmlFiles = s.filter(p -> p.getFileName().toString().startsWith("TEST-") && p.getFileName().toString().endsWith(".xml"))
                        .sorted()
                        .toList();
            } catch (IOException ex) {
                continue;
            }
            for (Path xml : xmlFiles) {
                Map<String, Object> parsed = parseSurefireXml(xml, moduleReportsDir);
                if (parsed != null) {
                    suites.add(parsed);
                    totalTests += ((Number) parsed.get("tests")).intValue();
                    totalFailures += ((Number) parsed.get("failures")).intValue();
                    totalErrors += ((Number) parsed.get("errors")).intValue();
                    totalSkipped += ((Number) parsed.get("skipped")).intValue();
                    totalTimeSec += ((Number) parsed.get("timeSec")).doubleValue();
                }
            }
        }

        result.put("suites", suites);
        result.put("summary", Map.of(
                "totalTests", totalTests,
                "failures", totalFailures,
                "errors", totalErrors,
                "skipped", totalSkipped,
                "timeSec", Math.round(totalTimeSec * 1000.0) / 1000.0
        ));

        Path evalPath = repoRoot.resolve("edge-ai/models/evaluation_metrics.json").normalize();
        if (Files.isRegularFile(evalPath)) {
            try {
                Object parsedJson = gson.fromJson(Files.readString(evalPath, StandardCharsets.UTF_8), Object.class);
                result.put("mlMetrics", parsedJson);
            } catch (Exception ignored) {
                result.put("mlMetrics", null);
            }
        }
        return result;
    }

    public Path resolveSafeReadableFile(String relativePath, Set<String> allowedExtensions) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("File path must not be blank");
        }
        String sanitized = relativePath.trim().replace('\\', '/');
        while (sanitized.startsWith("/")) {
            sanitized = sanitized.substring(1);
        }
        Path candidate = repoRoot.resolve(sanitized).toAbsolutePath().normalize();
        if (!candidate.startsWith(repoRoot)) {
            throw new SecurityException("Path escapes workspace root: " + relativePath);
        }
        String rel = normalizeRelative(candidate);
        if (isBlockedSecretOrBuildPath(rel)) {
            throw new SecurityException("Access to sensitive or generated path is blocked: " + rel);
        }
        if (!Files.isRegularFile(candidate)) {
            throw new IllegalArgumentException("File does not exist: " + rel);
        }
        String lowerName = candidate.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean extOk = allowedExtensions.stream().anyMatch(lowerName::endsWith);
        if (!extOk) {
            throw new SecurityException("Disallowed file extension for read-only viewer: " + lowerName);
        }
        return candidate;
    }

    private boolean isBlockedSecretOrBuildPath(String rel) {
        String lower = rel.toLowerCase(Locale.ROOT);
        if (lower.equals(".env") || lower.startsWith(".env.")) {
            return !lower.equals(".env.docker.example") && !lower.equals(".env.example");
        }
        if (lower.equals("database/db.properties")) {
            return true;
        }
        return lower.startsWith(".git/") || lower.contains("/.git/") || lower.startsWith("edge-ai/.venv/");
    }

    private List<Map<String, String>> scanMatchingFiles(List<String> rootPrefixes, String suffix) {
        List<Map<String, String>> items = new ArrayList<>();
        for (String prefix : rootPrefixes) {
            Path base = repoRoot.resolve(prefix).normalize();
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(base)) {
                walk.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(suffix))
                        .sorted()
                        .forEach(p -> {
                            String rel = normalizeRelative(p);
                            items.add(item(rel, p.getFileName().toString(), rel));
                        });
            } catch (IOException ignored) {
                // Skip unreadable directory
            }
        }
        return items;
    }

    private List<Map<String, Object>> scanVisualAssets(String folderRel, Set<String> extensions) {
        Path folder = repoRoot.resolve(folderRel).normalize();
        List<Map<String, Object>> assets = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return assets;
        }
        try (Stream<Path> s = Files.list(folder)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return extensions.stream().anyMatch(name::endsWith);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(p -> {
                        Map<String, Object> asset = new LinkedHashMap<>();
                        String rel = normalizeRelative(p);
                        String fileName = p.getFileName().toString();
                        asset.put("path", rel);
                        asset.put("name", fileName);
                        asset.put("type", fileName.toLowerCase(Locale.ROOT).endsWith(".svg") ? "SVG" : "PNG");
                        asset.put("title", prettifyAssetTitle(fileName));
                        try {
                            asset.put("sizeBytes", Files.size(p));
                        } catch (IOException ignored) {
                            asset.put("sizeBytes", 0L);
                        }
                        assets.add(asset);
                    });
        } catch (IOException ignored) {
            // Return empty
        }
        return assets;
    }

    private Map<String, Object> parseSurefireXml(Path xmlPath, String reportRoot) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = factory.newDocumentBuilder().parse(xmlPath.toFile());
            Element suite = doc.getDocumentElement();

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", suite.getAttribute("name"));
            out.put("reportSource", reportRoot + "/" + xmlPath.getFileName());
            out.put("tests", parseIntSafe(suite.getAttribute("tests")));
            out.put("failures", parseIntSafe(suite.getAttribute("failures")));
            out.put("errors", parseIntSafe(suite.getAttribute("errors")));
            out.put("skipped", parseIntSafe(suite.getAttribute("skipped")));
            out.put("timeSec", parseDoubleSafe(suite.getAttribute("time")));

            List<Map<String, Object>> cases = new ArrayList<>();
            NodeList list = suite.getElementsByTagName("testcase");
            for (int i = 0; i < list.getLength(); i++) {
                Element tc = (Element) list.item(i);
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("name", tc.getAttribute("name"));
                c.put("className", tc.getAttribute("classname"));
                c.put("timeSec", parseDoubleSafe(tc.getAttribute("time")));
                boolean hasFailure = tc.getElementsByTagName("failure").getLength() > 0;
                boolean hasError = tc.getElementsByTagName("error").getLength() > 0;
                boolean isSkipped = tc.getElementsByTagName("skipped").getLength() > 0;
                String status = hasFailure ? "FAILED" : (hasError ? "ERROR" : (isSkipped ? "SKIPPED" : "PASSED"));
                c.put("status", status);
                cases.add(c);
            }
            out.put("testCases", cases);
            return out;
        } catch (Exception ex) {
            return null;
        }
    }

    private int parseIntSafe(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ex) {
            return 0;
        }
    }

    private double parseDoubleSafe(String raw) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (Exception ex) {
            return 0.0;
        }
    }

    private List<Map<String, String>> existingItems(List<Map<String, String>> candidates) {
        List<Map<String, String>> valid = new ArrayList<>();
        for (Map<String, String> c : candidates) {
            Path p = repoRoot.resolve(c.get("path")).normalize();
            if (p.startsWith(repoRoot) && Files.isRegularFile(p)) {
                valid.add(c);
            }
        }
        return valid;
    }

    private Map<String, Object> category(
            String id,
            String title,
            String description,
            List<Map<String, String>> files) {
        Map<String, Object> cat = new LinkedHashMap<>();
        cat.put("id", id);
        cat.put("title", title);
        cat.put("description", description);
        cat.put("files", files);
        return cat;
    }

    private Map<String, String> item(String path, String label, String summary) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("path", path);
        m.put("label", label);
        m.put("summary", summary);
        return m;
    }

    private String normalizeRelative(Path resolved) {
        return repoRoot.relativize(resolved).toString().replace('\\', '/');
    }

    private String inferLanguage(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".java")) return "java";
        if (lower.endsWith(".sql")) return "sql";
        if (lower.endsWith(".md")) return "markdown";
        if (lower.endsWith(".json")) return "json";
        if (lower.endsWith(".yml") || lower.endsWith(".yaml")) return "yaml";
        if (lower.endsWith(".ino") || lower.endsWith(".h") || lower.endsWith(".cpp")) return "cpp";
        if (lower.endsWith(".py")) return "python";
        if (lower.endsWith(".sh")) return "bash";
        if (lower.endsWith(".xml") || lower.endsWith(".svg")) return "xml";
        return "text";
    }

    private String prettifyAssetTitle(String filename) {
        String stem = filename.replaceFirst("\\.[^.]+$", "").replace('_', ' ');
        return stem.substring(0, 1).toUpperCase(Locale.ROOT) + stem.substring(1);
    }
}
