package com.featureiq.db;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clearly labelled temporary in-memory repository used automatically only when MySQL
 * is unavailable or credentials have not been configured yet.
 */
public class InMemoryWaveformRepository implements WaveformRepository {

    private final Map<String, String> devices = new ConcurrentHashMap<>();
    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private final List<WaveformAnalysisRecord> records = Collections.synchronizedList(new ArrayList<>());
    private final List<AnomalyEvent> anomalies = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, BaselineProfile> baselines = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, AggregatedAnomalyEvent> episodes = Collections.synchronizedMap(new LinkedHashMap<>());
    private final List<AnalysisReport> reports = Collections.synchronizedList(new ArrayList<>());
    private final String reason;

    public InMemoryWaveformRepository(String reason) {
        this.reason = reason == null ? "MySQL credentials not configured" : reason;
    }

    @Override
    public void registerDevice(String deviceId, String deviceName, String hardwareModel, String firmwareVersion) {
        devices.put(deviceId, deviceName + " (" + hardwareModel + ", " + firmwareVersion + ")");
    }

    @Override
    public void createSession(
            String sessionId,
            String deviceId,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            double sampleRateHz,
            String sourceName) {
        sessions.put(sessionId, deviceId + "|" + pipelineType + "|" + dataOrigin + "|" + sourceName);
    }

    @Override
    public void endSession(String sessionId) {
        sessions.computeIfPresent(sessionId, (k, v) -> v + "|ENDED");
    }

    @Override
    public void saveAnalysisRecord(WaveformAnalysisRecord record) {
        synchronized (records) {
            if (records.size() >= 5000) {
                records.remove(0);
            }
            records.add(record);
        }
        if (!record.getAnomalies().isEmpty()) {
            synchronized (anomalies) {
                anomalies.addAll(record.getAnomalies());
                if (anomalies.size() > 2000) {
                    anomalies.subList(0, anomalies.size() - 2000).clear();
                }
            }
        }
    }

    @Override
    public List<WaveformAnalysisRecord> findRecentRecords(
            PipelineType pipelineType, DataOrigin dataOrigin, String label, int limit) {
        List<WaveformAnalysisRecord> out = new ArrayList<>();
        synchronized (records) {
            for (int i = records.size() - 1; i >= 0 && out.size() < limit; i--) {
                WaveformAnalysisRecord r = records.get(i);
                if (pipelineType != null && r.getFrame().getPipelineType() != pipelineType) {
                    continue;
                }
                if (dataOrigin != null && r.getFrame().getDataOrigin() != dataOrigin) {
                    continue;
                }
                if (label != null && !label.isBlank()
                        && !label.equalsIgnoreCase(r.getClassification().getPredictedLabel())) {
                    continue;
                }
                out.add(r);
            }
        }
        return out;
    }

    @Override
    public List<AnomalyEvent> findRecentAnomalies(PipelineType pipelineType, int limit) {
        List<AnomalyEvent> out = new ArrayList<>();
        synchronized (anomalies) {
            for (int i = anomalies.size() - 1; i >= 0 && out.size() < limit; i--) {
                AnomalyEvent e = anomalies.get(i);
                if (pipelineType != null && e.getPipelineType() != pipelineType) {
                    continue;
                }
                out.add(e);
            }
        }
        return out;
    }

    @Override
    public void saveBaselineProfile(BaselineProfile profile) {
        if (profile != null) {
            baselines.put(profile.getProfileId(), profile);
        }
    }

    @Override
    public List<BaselineProfile> listBaselineProfiles() {
        List<BaselineProfile> list = new ArrayList<>(baselines.values());
        Collections.reverse(list);
        return list;
    }

    @Override
    public void saveAnomalyEpisode(AggregatedAnomalyEvent episode) {
        if (episode != null) {
            episodes.put(episode.getEpisodeId(), episode);
        }
    }

    @Override
    public List<AggregatedAnomalyEvent> findRecentAnomalyEpisodes(int limit) {
        List<AggregatedAnomalyEvent> list = new ArrayList<>(episodes.values());
        Collections.reverse(list);
        return list.size() <= limit ? list : new ArrayList<>(list.subList(0, limit));
    }

    @Override
    public void saveAnalysisReport(AnalysisReport report) {
        if (report == null) {
            return;
        }
        synchronized (reports) {
            reports.add(report);
            if (reports.size() > 200) {
                reports.remove(0);
            }
        }
    }

    @Override
    public List<AnalysisReport> findRecentAnalysisReports(int limit) {
        List<AnalysisReport> out = new ArrayList<>();
        synchronized (reports) {
            for (int i = reports.size() - 1; i >= 0 && out.size() < limit; i--) {
                out.add(reports.get(i));
            }
        }
        return out;
    }

    @Override
    public long countTotalFrames() {
        return records.size();
    }

    @Override
    public long countTotalAnomalies() {
        return anomalies.size();
    }

    @Override
    public boolean isPersistentDatabase() {
        return false;
    }

    @Override
    public String getStorageModeLabel() {
        return "IN_MEMORY_FALLBACK (" + reason + ")";
    }
}
