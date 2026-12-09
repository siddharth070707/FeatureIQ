package com.featureiq.dsp;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Aggregates consecutive frame-level anomalies of the same type into operational episodes,
 * preserving first/last timestamps, frame duration, peak severity, and explanation.
 */
public class AnomalyEpisodeAggregator {

    private static final long DEFAULT_MERGE_GAP_MS = 1200L;
    private static final int MAX_EPISODES = 250;

    private static final class MutableEpisode {
        final String episodeId = UUID.randomUUID().toString();
        final String sessionId;
        final String deviceId;
        final PipelineType pipelineType;
        final DataOrigin dataOrigin;
        final String anomalyType;
        AnomalyEvent.Severity maxSeverity;
        int frameCount;
        long firstSeenMillis;
        long lastSeenMillis;
        double peakScore;
        double peakMetricValue;
        double thresholdValue;

        MutableEpisode(AnomalyEvent first) {
            this.sessionId = first.getSessionId();
            this.deviceId = first.getDeviceId();
            this.pipelineType = first.getPipelineType();
            this.dataOrigin = first.getDataOrigin();
            this.anomalyType = first.getAnomalyType();
            this.maxSeverity = first.getSeverity();
            this.frameCount = 1;
            this.firstSeenMillis = first.getTimestampMillis();
            this.lastSeenMillis = first.getTimestampMillis();
            this.peakScore = first.getSeverityScore();
            this.peakMetricValue = first.getMetricValue();
            this.thresholdValue = first.getThresholdValue();
        }

        void absorb(AnomalyEvent ev) {
            this.frameCount++;
            this.lastSeenMillis = Math.max(this.lastSeenMillis, ev.getTimestampMillis());
            if (ev.getSeverity().getRank() > this.maxSeverity.getRank()) {
                this.maxSeverity = ev.getSeverity();
            }
            if (ev.getSeverityScore() >= this.peakScore) {
                this.peakScore = ev.getSeverityScore();
                this.peakMetricValue = ev.getMetricValue();
                this.thresholdValue = ev.getThresholdValue();
            }
        }

        AggregatedAnomalyEvent toImmutable() {
            double durationSec = Math.max(0.0, (lastSeenMillis - firstSeenMillis) / 1000.0);
            String desc = String.format(Locale.US,
                    "%s persisted across %d frame(s) (%.2fs): peak metric %.4f exceeded threshold %.4f (score %.2f).",
                    anomalyType, frameCount, durationSec, peakMetricValue, thresholdValue, peakScore);
            return new AggregatedAnomalyEvent(
                    episodeId, sessionId, deviceId, pipelineType, dataOrigin,
                    maxSeverity, anomalyType, frameCount, firstSeenMillis, lastSeenMillis,
                    peakScore, peakMetricValue, thresholdValue, desc
            );
        }
    }

    private final long mergeGapMs;
    private final Map<String, MutableEpisode> openByType = new LinkedHashMap<>();
    private final Deque<AggregatedAnomalyEvent> history = new ArrayDeque<>();

    public AnomalyEpisodeAggregator() {
        this(DEFAULT_MERGE_GAP_MS);
    }

    public AnomalyEpisodeAggregator(long mergeGapMs) {
        this.mergeGapMs = Math.max(100L, mergeGapMs);
    }

    public synchronized void reset() {
        openByType.clear();
        history.clear();
    }

    public synchronized void ingest(List<AnomalyEvent> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        for (AnomalyEvent ev : events) {
            ingestSingle(ev);
        }
    }

    public synchronized void ingestSingle(AnomalyEvent ev) {
        if (ev == null) {
            return;
        }
        String key = ev.getSessionId() + "|" + ev.getAnomalyType();
        MutableEpisode open = openByType.get(key);
        if (open != null && (ev.getTimestampMillis() - open.lastSeenMillis) <= mergeGapMs) {
            open.absorb(ev);
        } else {
            if (open != null) {
                pushClosed(open.toImmutable());
            }
            openByType.put(key, new MutableEpisode(ev));
        }

        // Flush episodes whose gap already expired relative to current timestamp
        long cutoff = ev.getTimestampMillis() - mergeGapMs;
        List<String> staleKeys = new ArrayList<>();
        for (Map.Entry<String, MutableEpisode> e : openByType.entrySet()) {
            if (!e.getKey().equals(key) && e.getValue().lastSeenMillis < cutoff) {
                staleKeys.add(e.getKey());
            }
        }
        for (String sk : staleKeys) {
            MutableEpisode closed = openByType.remove(sk);
            if (closed != null) {
                pushClosed(closed.toImmutable());
            }
        }
    }

    private void pushClosed(AggregatedAnomalyEvent ev) {
        history.addFirst(ev);
        while (history.size() > MAX_EPISODES) {
            history.removeLast();
        }
    }

    public synchronized List<AggregatedAnomalyEvent> snapshotRecent(int limit) {
        List<AggregatedAnomalyEvent> out = new ArrayList<>();
        // Open episodes first (most recent activity)
        List<MutableEpisode> opens = new ArrayList<>(openByType.values());
        for (int i = opens.size() - 1; i >= 0 && out.size() < limit; i--) {
            out.add(opens.get(i).toImmutable());
        }
        for (AggregatedAnomalyEvent closed : history) {
            if (out.size() >= limit) {
                break;
            }
            out.add(closed);
        }
        return out;
    }
}
