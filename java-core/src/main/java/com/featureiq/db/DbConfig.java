package com.featureiq.db;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Loads MySQL JDBC configuration from environment variables or an external properties file
 * so database credentials are never hardcoded in source code. Supports both standard JDBC URLs
 * and cloud {@code mysql://user:pass@host:port/db} connection strings (e.g., TiDB Cloud TLS).
 */
public record DbConfig(String jdbcUrl, String username, String password, boolean configured) {

    public static DbConfig load() {
        String envUrl = firstNonBlank(System.getenv("FEATUREIQ_DB_URL"), System.getenv("DATABASE_URL"));
        String envUser = System.getenv("FEATUREIQ_DB_USER");
        String envPass = System.getenv("FEATUREIQ_DB_PASSWORD");

        if (envUrl != null) {
            return fromUrlAndCredentials(envUrl.trim(), envUser, envPass);
        }

        Path[] candidates = {
                Path.of("database/db.properties"),
                Path.of("../database/db.properties")
        };
        for (Path p : candidates) {
            if (Files.exists(p)) {
                Properties props = new Properties();
                try (InputStream in = Files.newInputStream(p)) {
                    props.load(in);
                    String url = props.getProperty("db.url", "").trim();
                    String user = props.getProperty("db.user", "").trim();
                    String pass = props.getProperty("db.password", "");
                    if (!url.isEmpty() && !user.isEmpty()) {
                        return new DbConfig(appendDefaultTimeouts(url), user, pass, true);
                    }
                } catch (IOException ignored) {
                    // Fall through to unconfigured state
                }
            }
        }
        return new DbConfig(
                "jdbc:mysql://localhost:3306/featureiq?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                "",
                "",
                false
        );
    }

    public static DbConfig fromUrlAndCredentials(String rawUrl, String overrideUser, String overridePass) {
        String url = rawUrl.trim();
        String user = overrideUser == null ? "" : overrideUser.trim();
        String pass = overridePass == null ? "" : overridePass;

        if (url.startsWith("mysql://")) {
            URI uri = URI.create(url);
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : 3306;
            String dbPath = uri.getPath() == null || uri.getPath().isBlank() ? "/featureiq" : uri.getPath();
            String query = uri.getQuery() == null ? "" : ("?" + uri.getQuery());
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isBlank()) {
                String[] parts = uri.getRawUserInfo().split(":", 2);
                if (user.isEmpty()) {
                    user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                }
                if (pass.isEmpty() && parts.length > 1) {
                    pass = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                }
            }
            url = "jdbc:mysql://" + host + ":" + port + dbPath + query;
        }
        url = appendDefaultTimeouts(url);
        boolean ok = url.startsWith("jdbc:mysql://") && !user.isEmpty();
        return new DbConfig(url, user, pass, ok);
    }

    private static String appendDefaultTimeouts(String url) {
        StringBuilder sb = new StringBuilder(url);
        char sep = url.contains("?") ? '&' : '?';
        if (!url.contains("connectTimeout=")) {
            sb.append(sep).append("connectTimeout=6000");
            sep = '&';
        }
        if (!url.contains("socketTimeout=")) {
            sb.append(sep).append("socketTimeout=15000");
            sep = '&';
        }
        if (!url.contains("serverTimezone=")) {
            sb.append(sep).append("serverTimezone=UTC");
            sep = '&';
        }
        if ((url.contains("tidbcloud.com") || url.contains(":4000/"))
                && !url.contains("sslMode=") && !url.contains("useSSL=")) {
            sb.append(sep).append("sslMode=VERIFY_CA&useSSL=true");
        }
        return sb.toString();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return null;
    }
}
