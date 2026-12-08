package com.featureiq.backend;

import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformAnalysisRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ArrayList-backed historical waveform record store supporting bounded retention and filtering.
 */
public class WaveformHistoryStore {

    private final ArrayList<WaveformAnalysisRecord> records = new ArrayList<>();
    private final int maxRecords;

    public WaveformHistoryStore() {
        this(2000);
    }

    public WaveformHistoryStore(int maxRecords) {
        if (maxRecords <= 0) {
            throw new IllegalArgumentException("maxRecords must be positive");
        }
        this.maxRecords = maxRecords;
    }

    public synchronized void add(WaveformAnalysisRecord record) {
        if (record == null) {
            return;
        }
        if (records.size() >= maxRecords) {
            records.remove(0);
        }
        records.add(record);
    }

    public synchronized List<WaveformAnalysisRecord> getRecent(int limit) {
        if (records.isEmpty() || limit <= 0) {
            return List.of();
        }
        int start = Math.max(0, records.size() - limit);
        return Collections.unmodifiableList(new ArrayList<>(records.subList(start, records.size())));
    }

    public synchronized List<WaveformAnalysisRecord> filter(
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String predictedLabel,
            int limit) {
        ArrayList<WaveformAnalysisRecord> matched = new ArrayList<>();
        for (int i = records.size() - 1; i >= 0 && matched.size() < limit; i--) {
            WaveformAnalysisRecord rec = records.get(i);
            if (pipelineType != null && rec.getFrame().getPipelineType() != pipelineType) {
                continue;
            }
            if (dataOrigin != null && rec.getFrame().getDataOrigin() != dataOrigin) {
                continue;
            }
            if (predictedLabel != null && !predictedLabel.isBlank()
                    && !predictedLabel.equalsIgnoreCase(rec.getClassification().getPredictedLabel())) {
                continue;
            }
            matched.add(rec);
        }
        Collections.reverse(matched);
        return Collections.unmodifiableList(matched);
    }

    public synchronized int size() {
        return records.size();
    }

    public synchronized void clear() {
        records.clear();
    }
}
