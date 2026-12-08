package com.featureiq.db;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.util.FeatureIQLogger;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Production MySQL JDBC repository using a lightweight connection pool, prepared statements,
 * foreign-key integrity, transactional writes, and history queries.
 */
public class MySqlWaveformRepository implements WaveformRepository {

    private static final Logger LOG = FeatureIQLogger.getLogger(MySqlWaveformRepository.class);
    private static final int POOL_SIZE = 4;
    private final DbConfig config;
    private final BlockingQueue<Connection> pool = new ArrayBlockingQueue<>(POOL_SIZE);

    public MySqlWaveformRepository(DbConfig config) {
        this.config = config;
    }

    public Connection openConnection() throws SQLException {
        return DriverManager.getConnection(config.jdbcUrl(), config.username(), config.password());
    }

    private Connection borrowConnection() throws SQLException {
        Connection conn;
        while ((conn = pool.poll()) != null) {
            try {
                if (!conn.isClosed() && conn.isValid(1)) {
                    conn.setAutoCommit(true);
                    return conn;
                }
            } catch (SQLException ignored) {
            }
            closeQuietly(conn);
        }
        return openConnection();
    }

    private void releaseConnection(Connection conn) {
        if (conn == null) {
            return;
        }
        try {
            if (!conn.getAutoCommit()) {
                conn.setAutoCommit(true);
            }
            if (!conn.isClosed() && pool.offer(conn)) {
                return;
            }
        } catch (SQLException ignored) {
        }
        closeQuietly(conn);
    }

    private static void closeQuietly(Connection conn) {
        try {
            conn.close();
        } catch (SQLException ignored) {
        }
    }

    public boolean testConnection() {
        if (!config.configured()) {
            return false;
        }
        try (Connection conn = openConnection()) {
            return conn.isValid(2);
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "MySQL connection check failed: {0}", e.getMessage());
            return false;
        }
    }

    @Override
    public void registerDevice(String deviceId, String deviceName, String hardwareModel, String firmwareVersion) {
        String sql = """
                INSERT INTO devices (device_id, device_name, hardware_model, firmware_version, last_seen_at)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON DUPLICATE KEY UPDATE
                    device_name = VALUES(device_name),
                    hardware_model = VALUES(hardware_model),
                    firmware_version = VALUES(firmware_version),
                    last_seen_at = CURRENT_TIMESTAMP
                """;
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, deviceId);
                ps.setString(2, deviceName);
                ps.setString(3, hardwareModel);
                ps.setString(4, firmwareVersion);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Failed to register device in MySQL: " + deviceId, e);
        } finally {
            releaseConnection(conn);
        }
    }

    @Override
    public void createSession(
            String sessionId,
            String deviceId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double sampleRateHz,
            String sourceName) {
        String sql = """
                INSERT INTO waveform_sessions
                    (session_id, device_id, pipeline_type, data_origin, sample_rate_hz, source_name, started_at)
                VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON DUPLICATE KEY UPDATE source_name = VALUES(source_name)
                """;
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, sessionId);
                ps.setString(2, deviceId);
                ps.setString(3, pipelineType.name());
                ps.setString(4, dataOrigin.name());
                ps.setDouble(5, sampleRateHz);
                ps.setString(6, sourceName);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Failed to create waveform session in MySQL: " + sessionId, e);
        } finally {
            releaseConnection(conn);
        }
    }

    @Override
    public void endSession(String sessionId) {
        String sql = "UPDATE waveform_sessions SET ended_at = CURRENT_TIMESTAMP WHERE session_id = ?";
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, sessionId);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "Failed to end session in MySQL: " + sessionId, e);
        } finally {
            releaseConnection(conn);
        }
    }

    @Override
    public void saveAnalysisRecord(WaveformAnalysisRecord record) {
        WaveformFeatures f = record.getFeatures();
        ClassificationResult c = record.getClassification();

        String insertFeatures = """
                INSERT INTO waveform_features (
                    frame_id, session_id, sequence_number, captured_at, sample_rate_hz, sample_count,
                    mean_val, rms_amplitude, peak_amplitude, variance_val, std_deviation,
                    zero_crossing_rate, crest_factor, dominant_frequency_hz, dominant_magnitude,
                    spectral_centroid_hz, spectral_bandwidth_hz, spectral_energy,
                    band_energy_low_ratio, band_energy_mid_ratio, band_energy_high_ratio,
                    active_segment_ratio
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        String insertClassification = """
                INSERT INTO classification_results (
                    frame_id, session_id, pipeline_type, data_origin, predicted_label,
                    confidence, model_name, model_source, classified_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        String insertAnomaly = """
                INSERT INTO anomaly_events (
                    event_id, frame_id, session_id, device_id, pipeline_type, data_origin,
                    severity, severity_score, anomaly_type, description, metric_value, threshold_value, detected_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        Connection conn = null;
        try {
            conn = borrowConnection();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(insertFeatures)) {
                    ps.setString(1, f.getFrameId());
                    ps.setString(2, f.getSessionId());
                    ps.setLong(3, record.getFrame().getSequenceNumber());
                    ps.setTimestamp(4, new Timestamp(f.getTimestampMillis()));
                    ps.setDouble(5, f.getSampleRateHz());
                    ps.setInt(6, f.getSampleCount());
                    ps.setDouble(7, f.getMean());
                    ps.setDouble(8, f.getRmsAmplitude());
                    ps.setDouble(9, f.getPeakAmplitude());
                    ps.setDouble(10, f.getVariance());
                    ps.setDouble(11, f.getStdDeviation());
                    ps.setDouble(12, f.getZeroCrossingRate());
                    ps.setDouble(13, f.getCrestFactor());
                    ps.setDouble(14, f.getDominantFrequencyHz());
                    ps.setDouble(15, f.getDominantMagnitude());
                    ps.setDouble(16, f.getSpectralCentroidHz());
                    ps.setDouble(17, f.getSpectralBandwidthHz());
                    ps.setDouble(18, f.getSpectralEnergy());
                    ps.setDouble(19, f.getBandEnergyLowRatio());
                    ps.setDouble(20, f.getBandEnergyMidRatio());
                    ps.setDouble(21, f.getBandEnergyHighRatio());
                    ps.setDouble(22, f.getActiveSegmentRatio());
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement(insertClassification)) {
                    ps.setString(1, c.getFrameId());
                    ps.setString(2, c.getSessionId());
                    ps.setString(3, c.getPipelineType().name());
                    ps.setString(4, c.getDataOrigin().name());
                    ps.setString(5, c.getPredictedLabel());
                    if (c.getConfidence() != null) {
                        ps.setDouble(6, c.getConfidence());
                    } else {
                        ps.setNull(6, Types.DOUBLE);
                    }
                    ps.setString(7, c.getModelName());
                    ps.setString(8, c.getModelSource());
                    ps.setTimestamp(9, new Timestamp(c.getTimestampMillis()));
                    ps.executeUpdate();
                }

                if (!record.getAnomalies().isEmpty()) {
                    try (PreparedStatement ps = conn.prepareStatement(insertAnomaly)) {
                        for (AnomalyEvent e : record.getAnomalies()) {
                            ps.setString(1, e.getEventId());
                            ps.setString(2, e.getFrameId());
                            ps.setString(3, e.getSessionId());
                            ps.setString(4, e.getDeviceId());
                            ps.setString(5, e.getPipelineType().name());
                            ps.setString(6, e.getDataOrigin().name());
                            ps.setString(7, e.getSeverity().name());
                            ps.setDouble(8, e.getSeverityScore());
                            ps.setString(9, e.getAnomalyType());
                            ps.setString(10, e.getDescription());
                            ps.setDouble(11, e.getMetricValue());
                            ps.setDouble(12, e.getThresholdValue());
                            ps.setTimestamp(13, new Timestamp(e.getTimestampMillis()));
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }
                conn.commit();
            } catch (SQLException inner) {
                conn.rollback();
                throw inner;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Failed to save analysis record transactionally: " + f.getFrameId(), e);
        } finally {
            releaseConnection(conn);
        }
    }

    @Override
    public List<WaveformAnalysisRecord> findRecentRecords(
            PipelineType pipelineType, DataOrigin dataOrigin, String label, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT wf.*, cr.predicted_label, cr.confidence, cr.model_name, cr.model_source,
                       ws.device_id, ws.pipeline_type, ws.data_origin, ws.source_name
                FROM waveform_features wf
                JOIN classification_results cr ON wf.frame_id = cr.frame_id
                JOIN waveform_sessions ws ON wf.session_id = ws.session_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (pipelineType != null) {
            sql.append(" AND ws.pipeline_type = ?");
            params.add(pipelineType.name());
        }
        if (dataOrigin != null) {
            sql.append(" AND ws.data_origin = ?");
            params.add(dataOrigin.name());
        }
        if (label != null && !label.isBlank()) {
            sql.append(" AND cr.predicted_label = ?");
            params.add(label);
        }
        sql.append(" ORDER BY wf.captured_at DESC LIMIT ?");
        params.add(Math.max(1, limit));

        List<WaveformAnalysisRecord> out = new ArrayList<>();
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String frameId = rs.getString("frame_id");
                        String sessionId = rs.getString("session_id");
                        String deviceId = rs.getString("device_id");
                        PipelineType pt = PipelineType.valueOf(rs.getString("pipeline_type"));
                        DataOrigin origin = DataOrigin.valueOf(rs.getString("data_origin"));
                        long ts = rs.getTimestamp("captured_at").getTime();
                        double sr = rs.getDouble("sample_rate_hz");
                        int count = rs.getInt("sample_count");

                        WaveformSampleFrame frame = new WaveformSampleFrame(
                                frameId, sessionId, deviceId, rs.getLong("sequence_number"),
                                ts, sr, new double[]{0.0}, pt, origin, rs.getString("source_name")
                        );
                        WaveformFeatures features = new WaveformFeatures(
                                frameId, sessionId, ts, sr, count, pt, origin,
                                rs.getDouble("mean_val"),
                                rs.getDouble("rms_amplitude"),
                                rs.getDouble("peak_amplitude"),
                                rs.getDouble("variance_val"),
                                rs.getDouble("std_deviation"),
                                rs.getDouble("zero_crossing_rate"),
                                rs.getDouble("crest_factor"),
                                rs.getDouble("dominant_frequency_hz"),
                                rs.getDouble("dominant_magnitude"),
                                rs.getDouble("spectral_centroid_hz"),
                                rs.getDouble("spectral_bandwidth_hz"),
                                rs.getDouble("spectral_energy"),
                                rs.getDouble("band_energy_low_ratio"),
                                rs.getDouble("band_energy_mid_ratio"),
                                rs.getDouble("band_energy_high_ratio"),
                                0, 0, rs.getDouble("active_segment_ratio"), List.of()
                        );
                        Double conf = rs.getObject("confidence") == null ? null : rs.getDouble("confidence");
                        ClassificationResult classification = new ClassificationResult(
                                frameId, sessionId, pt, origin,
                                rs.getString("predicted_label"),
                                conf,
                                rs.getString("model_name"),
                                rs.getString("model_source"),
                                Map.of(),
                                ts
                        );
                        FrequencySpectrum spectrum = new FrequencySpectrum(
                                sr, 0, new double[0], new double[0],
                                features.getDominantFrequencyHz(),
                                features.getDominantMagnitude(),
                                features.getSpectralCentroidHz(),
                                features.getSpectralBandwidthHz(),
                                features.getSpectralEnergy(),
                                features.getBandEnergyLowRatio(),
                                features.getBandEnergyMidRatio(),
                                features.getBandEnergyHighRatio()
                        );
                        out.add(new WaveformAnalysisRecord(frame, spectrum, features, classification, List.of()));
                    }
                }
            }
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "Failed to query historical waveform records from MySQL", e);
        } finally {
            releaseConnection(conn);
        }
        return out;
    }

    @Override
    public List<AnomalyEvent> findRecentAnomalies(PipelineType pipelineType, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM anomaly_events WHERE 1=1");
        if (pipelineType != null) {
            sql.append(" AND pipeline_type = ?");
        }
        sql.append(" ORDER BY detected_at DESC LIMIT ?");
        List<AnomalyEvent> out = new ArrayList<>();
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                if (pipelineType != null) {
                    ps.setString(idx++, pipelineType.name());
                }
                ps.setInt(idx, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new AnomalyEvent(
                                rs.getString("event_id"),
                                rs.getString("frame_id"),
                                rs.getString("session_id"),
                                rs.getString("device_id"),
                                PipelineType.valueOf(rs.getString("pipeline_type")),
                                DataOrigin.valueOf(rs.getString("data_origin")),
                                AnomalyEvent.Severity.valueOf(rs.getString("severity")),
                                rs.getDouble("severity_score"),
                                rs.getString("anomaly_type"),
                                rs.getString("description"),
                                rs.getDouble("metric_value"),
                                rs.getDouble("threshold_value"),
                                rs.getTimestamp("detected_at").getTime()
                        ));
                    }
                }
            }
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "Failed to query anomalies from MySQL", e);
        } finally {
            releaseConnection(conn);
        }
        return out;
    }

    @Override
    public long countTotalFrames() {
        return queryCount("SELECT COUNT(*) FROM waveform_features");
    }

    @Override
    public long countTotalAnomalies() {
        return queryCount("SELECT COUNT(*) FROM anomaly_events");
    }

    private long queryCount(String sql) {
        Connection conn = null;
        try {
            conn = borrowConnection();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException e) {
            return 0L;
        } finally {
            releaseConnection(conn);
        }
    }

    @Override
    public boolean isPersistentDatabase() {
        return true;
    }

    @Override
    public String getStorageModeLabel() {
        return "MYSQL (" + config.jdbcUrl() + ")";
    }
}
