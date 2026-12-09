package com.featureiq.db;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.util.FeatureIQLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Self-healing repository wrapper that eliminates permanent {@code IN_MEMORY_FALLBACK} locks.
 * Performs bounded startup retries for MySQL/TiDB wake-up and, if initially offline, keeps a
 * background health monitor that promotes live persistence to MySQL as soon as connectivity returns.
 */
public class AutoReconnectingRepository implements WaveformRepository, AutoCloseable {

    private static final Logger LOG = FeatureIQLogger.getLogger(AutoReconnectingRepository.class);

    private record DeviceSpec(String id, String name, String model, String fw) {
    }

    private record SessionSpec(
            String sessionId, String deviceId, PipelineType pipe, DataOrigin origin, double sr, String source) {
    }

    private final DbConfig config;
    private final MySqlWaveformRepository mysqlRepo;
    private final InMemoryWaveformRepository tempRepo;
    private volatile boolean mysqlActive;
    private volatile boolean closed = false;

    private final List<DeviceSpec> bufferedDevices = new CopyOnWriteArrayList<>();
    private final List<SessionSpec> bufferedSessions = new CopyOnWriteArrayList<>();
    private final List<WaveformAnalysisRecord> bufferedRecords = new CopyOnWriteArrayList<>();
    private final List<BaselineProfile> bufferedBaselines = new CopyOnWriteArrayList<>();
    private final List<AggregatedAnomalyEvent> bufferedEpisodes = new CopyOnWriteArrayList<>();
    private final List<AnalysisReport> bufferedReports = new CopyOnWriteArrayList<>();
    private final Thread monitorThread;

    public AutoReconnectingRepository(DbConfig config) {
        this(config, parseIntEnv("FEATUREIQ_DB_CONNECT_RETRIES", 4),
                parseLongEnv("FEATUREIQ_DB_RETRY_INTERVAL_MS", 15_000L));
    }

    public AutoReconnectingRepository(DbConfig config, int initialRetries, long reconnectPollMs) {
        this.config = config;
        this.mysqlRepo = new MySqlWaveformRepository(config);
        this.tempRepo = new InMemoryWaveformRepository("Reconnecting to MySQL/Cloud DB...");
        this.mysqlActive = config.configured() && mysqlRepo.waitForConnectionWithRetry(initialRetries, 750L);

        if (config.configured()) {
            long interval = Math.max(1000L, reconnectPollMs);
            this.monitorThread = new Thread(() -> monitorLoop(interval), "FeatureIQ-DbHealthMonitor");
            this.monitorThread.setDaemon(true);
            this.monitorThread.start();
        } else {
            this.monitorThread = null;
        }
    }

    private void monitorLoop(long intervalMs) {
        while (!closed) {
            try {
                Thread.sleep(intervalMs);
                if (closed) {
                    break;
                }
                if (!mysqlActive) {
                    if (mysqlRepo.testConnection()) {
                        flushBufferedToMysql();
                        mysqlActive = true;
                        LOG.info("Database connection recovered; promoted storage from fallback to persistent MySQL.");
                    }
                } else if (!mysqlRepo.testConnection()) {
                    LOG.log(Level.WARNING, "Transient MySQL health ping failure; evicting stale pool sockets.");
                    mysqlRepo.evictBrokenPoolConnections();
                    if (!mysqlRepo.testConnection()) {
                        mysqlActive = false;
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                LOG.log(Level.FINE, "DB health probe notice: " + e.getMessage());
            }
        }
    }

    private synchronized void flushBufferedToMysql() {
        for (DeviceSpec d : bufferedDevices) {
            mysqlRepo.registerDevice(d.id(), d.name(), d.model(), d.fw());
        }
        for (SessionSpec s : bufferedSessions) {
            mysqlRepo.createSession(s.sessionId(), s.deviceId(), s.pipe(), s.origin(), s.sr(), s.source());
        }
        for (WaveformAnalysisRecord r : bufferedRecords) {
            mysqlRepo.saveAnalysisRecord(r);
        }
        for (BaselineProfile b : bufferedBaselines) {
            mysqlRepo.saveBaselineProfile(b);
        }
        for (AggregatedAnomalyEvent e : bufferedEpisodes) {
            mysqlRepo.saveAnomalyEpisode(e);
        }
        for (AnalysisReport rpt : bufferedReports) {
            mysqlRepo.saveAnalysisReport(rpt);
        }
        bufferedRecords.clear();
        bufferedEpisodes.clear();
        bufferedReports.clear();
    }

    private WaveformRepository delegate() {
        return mysqlActive ? mysqlRepo : tempRepo;
    }

    private static <T> void addBounded(List<T> list, T item, int max) {
        if (list.size() >= max) {
            list.remove(0);
        }
        list.add(item);
    }

    @Override
    public void registerDevice(String deviceId, String deviceName, String hardwareModel, String firmwareVersion) {
        if (!mysqlActive) {
            addBounded(bufferedDevices, new DeviceSpec(deviceId, deviceName, hardwareModel, firmwareVersion), 32);
        }
        delegate().registerDevice(deviceId, deviceName, hardwareModel, firmwareVersion);
    }

    @Override
    public void createSession(
            String sessionId, String deviceId, PipelineType pipelineType, DataOrigin dataOrigin,
            double sampleRateHz, String sourceName) {
        if (!mysqlActive) {
            addBounded(bufferedSessions,
                    new SessionSpec(sessionId, deviceId, pipelineType, dataOrigin, sampleRateHz, sourceName), 32);
        }
        delegate().createSession(sessionId, deviceId, pipelineType, dataOrigin, sampleRateHz, sourceName);
    }

    @Override
    public void endSession(String sessionId) {
        delegate().endSession(sessionId);
    }

    @Override
    public void saveAnalysisRecord(WaveformAnalysisRecord record) {
        if (!mysqlActive) {
            addBounded(bufferedRecords, record, 120);
        }
        delegate().saveAnalysisRecord(record);
    }

    @Override
    public List<WaveformAnalysisRecord> findRecentRecords(
            PipelineType pipelineType, DataOrigin dataOrigin, String label, int limit) {
        return new ArrayList<>(delegate().findRecentRecords(pipelineType, dataOrigin, label, limit));
    }

    @Override
    public List<AnomalyEvent> findRecentAnomalies(PipelineType pipelineType, int limit) {
        return new ArrayList<>(delegate().findRecentAnomalies(pipelineType, limit));
    }

    @Override
    public void saveBaselineProfile(BaselineProfile profile) {
        if (!mysqlActive) {
            addBounded(bufferedBaselines, profile, 32);
        }
        delegate().saveBaselineProfile(profile);
    }

    @Override
    public List<BaselineProfile> listBaselineProfiles() {
        return new ArrayList<>(delegate().listBaselineProfiles());
    }

    @Override
    public void saveAnomalyEpisode(AggregatedAnomalyEvent episode) {
        if (!mysqlActive) {
            addBounded(bufferedEpisodes, episode, 64);
        }
        delegate().saveAnomalyEpisode(episode);
    }

    @Override
    public List<AggregatedAnomalyEvent> findRecentAnomalyEpisodes(int limit) {
        return new ArrayList<>(delegate().findRecentAnomalyEpisodes(limit));
    }

    @Override
    public void saveAnalysisReport(AnalysisReport report) {
        if (!mysqlActive) {
            addBounded(bufferedReports, report, 32);
        }
        delegate().saveAnalysisReport(report);
    }

    @Override
    public List<AnalysisReport> findRecentAnalysisReports(int limit) {
        return new ArrayList<>(delegate().findRecentAnalysisReports(limit));
    }

    @Override
    public long countTotalFrames() {
        return delegate().countTotalFrames();
    }

    @Override
    public long countTotalAnomalies() {
        return delegate().countTotalAnomalies();
    }

    @Override
    public boolean isPersistentDatabase() {
        return mysqlActive;
    }

    @Override
    public String getStorageModeLabel() {
        return mysqlActive ? mysqlRepo.getStorageModeLabel() : tempRepo.getStorageModeLabel();
    }

    @Override
    public void close() {
        closed = true;
        if (monitorThread != null) {
            monitorThread.interrupt();
        }
    }

    private static int parseIntEnv(String key, int fallback) {
        String raw = System.getenv(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLongEnv(String key, long fallback) {
        String raw = System.getenv(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
