package com.featureiq.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Loads MySQL JDBC configuration from environment variables or an external properties file
 * so database credentials are never hardcoded in source code.
 */
public record DbConfig(String jdbcUrl, String username, String password, boolean configured) {

    public static DbConfig load() {
        String envUrl = System.getenv("FEATUREIQ_DB_URL");
        String envUser = System.getenv("FEATUREIQ_DB_USER");
        String envPass = System.getenv("FEATUREIQ_DB_PASSWORD");

        if (envUrl != null && !envUrl.isBlank() && envUser != null && !envUser.isBlank()) {
            return new DbConfig(envUrl.trim(), envUser.trim(), envPass == null ? "" : envPass, true);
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
                        return new DbConfig(url, user, pass, true);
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
}
