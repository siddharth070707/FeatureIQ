package com.featureiq.democenter;

import com.featureiq.db.DbConfig;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Strictly read-only MySQL inspector for the Faculty Demonstration Center.
 * All queries are constrained to an explicit table allowlist and executed on
 * read-only JDBC connections (no arbitrary user SQL or mutations allowed).
 */
public class ReadOnlyMySqlInspector {

    public static final List<String> ORDERED_TABLES = List.of(
            "devices",
            "waveform_sessions",
            "waveform_features",
            "classification_results",
            "anomaly_events"
    );

    private static final Set<String> ALLOWED_TABLES = Set.copyOf(ORDERED_TABLES);

    private static final Map<String, String> DEFAULT_ORDER_BY = Map.of(
            "devices", "last_seen_at DESC, device_id ASC",
            "waveform_sessions", "started_at DESC, session_id ASC",
            "waveform_features", "id DESC",
            "classification_results", "result_id DESC",
            "anomaly_events", "detected_at DESC, event_id DESC"
    );

    private static final Set<String> TABLES_WITH_SESSION_ID = Set.of(
            "waveform_sessions",
            "waveform_features",
            "classification_results",
            "anomaly_events"
    );

    private final DbConfig config;

    public ReadOnlyMySqlInspector(DbConfig config) {
        this.config = config;
    }

    public static boolean isAllowedTable(String table) {
        return table != null && ALLOWED_TABLES.contains(table);
    }

    public Map<String, Object> ping() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configured", config.configured());
        result.put("readOnlyEnforced", true);
        if (!config.configured()) {
            result.put("connected", false);
            result.put("error", "MySQL credentials not configured");
            return result;
        }
        long startNs = System.nanoTime();
        try (Connection conn = openReadOnlyConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT DATABASE(), VERSION()")) {
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            result.put("connected", true);
            result.put("latencyMs", elapsedMs);
            if (rs.next()) {
                result.put("database", rs.getString(1));
                result.put("serverVersion", rs.getString(2));
            }
        } catch (SQLException ex) {
            result.put("connected", false);
            result.put("error", ex.getMessage());
        }
        return result;
    }

    public Map<String, Object> inspectTables() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("readOnly", true);
        List<Map<String, Object>> tables = new ArrayList<>();
        if (!config.configured()) {
            response.put("connected", false);
            response.put("error", "MySQL credentials not configured");
            response.put("tables", tables);
            return response;
        }

        try (Connection conn = openReadOnlyConnection()) {
            response.put("connected", true);
            for (String table : ORDERED_TABLES) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("table", table);
                entry.put("supportsSessionFilter", TABLES_WITH_SESSION_ID.contains(table));
                entry.put("rowCount", queryRowCount(conn, table));
                entry.put("columns", queryColumns(conn, table));
                tables.add(entry);
            }
            response.put("tables", tables);
        } catch (SQLException ex) {
            response.put("connected", false);
            response.put("error", ex.getMessage());
            response.put("tables", tables);
        }
        return response;
    }

    public Map<String, Object> queryTableRows(String table, int requestedLimit, int requestedOffset, String sessionIdFilter) {
        if (!isAllowedTable(table)) {
            throw new IllegalArgumentException("Unsupported or disallowed table: " + table);
        }
        int limit = Math.max(1, Math.min(100, requestedLimit));
        int offset = Math.max(0, requestedOffset);
        String cleanSession = sessionIdFilter == null ? "" : sessionIdFilter.trim();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("table", table);
        result.put("limit", limit);
        result.put("offset", offset);
        result.put("readOnly", true);

        if (!config.configured()) {
            result.put("connected", false);
            result.put("error", "MySQL credentials not configured");
            return result;
        }

        boolean applySessionFilter = !cleanSession.isEmpty() && TABLES_WITH_SESSION_ID.contains(table);
        String orderBy = DEFAULT_ORDER_BY.getOrDefault(table, "1");
        String whereClause = applySessionFilter ? " WHERE session_id = ?" : "";
        String sql = "SELECT * FROM " + table + whereClause + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?";
        String countSql = "SELECT COUNT(*) FROM " + table + whereClause;

        try (Connection conn = openReadOnlyConnection()) {
            long totalMatching;
            try (PreparedStatement countPs = conn.prepareStatement(countSql)) {
                if (applySessionFilter) {
                    countPs.setString(1, cleanSession);
                }
                try (ResultSet crs = countPs.executeQuery()) {
                    totalMatching = crs.next() ? crs.getLong(1) : 0L;
                }
            }

            List<String> columnNames = new ArrayList<>();
            List<Map<String, Object>> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int idx = 1;
                if (applySessionFilter) {
                    ps.setString(idx++, cleanSession);
                }
                ps.setInt(idx++, limit);
                ps.setInt(idx, offset);

                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int colCount = meta.getColumnCount();
                    for (int c = 1; c <= colCount; c++) {
                        columnNames.add(meta.getColumnLabel(c));
                    }
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int c = 1; c <= colCount; c++) {
                            Object val = rs.getObject(c);
                            row.put(columnNames.get(c - 1), val == null ? null : String.valueOf(val));
                        }
                        rows.add(row);
                    }
                }
            }

            result.put("connected", true);
            result.put("totalMatching", totalMatching);
            result.put("columns", columnNames);
            result.put("rows", rows);
        } catch (SQLException ex) {
            result.put("connected", false);
            result.put("error", ex.getMessage());
        }
        return result;
    }

    private long queryRowCount(Connection conn, String table) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private List<Map<String, Object>> queryColumns(Connection conn, String table) throws SQLException {
        List<Map<String, Object>> cols = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW COLUMNS FROM " + table)) {
            while (rs.next()) {
                Map<String, Object> col = new LinkedHashMap<>();
                col.put("name", rs.getString("Field"));
                col.put("type", rs.getString("Type"));
                col.put("nullable", rs.getString("Null"));
                col.put("key", rs.getString("Key"));
                col.put("defaultValue", rs.getString("Default"));
                col.put("extra", rs.getString("Extra"));
                cols.add(col);
            }
        }
        return cols;
    }

    private Connection openReadOnlyConnection() throws SQLException {
        DriverManager.setLoginTimeout(4);
        Connection conn = DriverManager.getConnection(config.jdbcUrl(), config.username(), config.password());
        conn.setReadOnly(true);
        try (Statement st = conn.createStatement()) {
            st.execute("SET SESSION TRANSACTION READ ONLY");
        }
        return conn;
    }
}
