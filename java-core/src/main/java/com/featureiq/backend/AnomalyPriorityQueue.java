package com.featureiq.backend;

import com.featureiq.model.AnomalyEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Thread-safe PriorityQueue wrapper for prioritizing anomaly events by severity and score.
 */
public class AnomalyPriorityQueue {

    private final PriorityQueue<AnomalyEvent> queue = new PriorityQueue<>();
    private final int maxEvents;

    public AnomalyPriorityQueue() {
        this(500);
    }

    public AnomalyPriorityQueue(int maxEvents) {
        if (maxEvents <= 0) {
            throw new IllegalArgumentException("maxEvents must be positive");
        }
        this.maxEvents = maxEvents;
    }

    public synchronized void offer(AnomalyEvent event) {
        if (event == null) {
            return;
        }
        queue.offer(event);
        if (queue.size() > maxEvents) {
            // Trim lowest-priority tail by rebuilding bounded snapshot
            List<AnomalyEvent> sorted = snapshotOrdered();
            queue.clear();
            queue.addAll(sorted.subList(0, maxEvents));
        }
    }

    public synchronized AnomalyEvent pollHighest() {
        return queue.poll();
    }

    public synchronized AnomalyEvent peekHighest() {
        return queue.peek();
    }

    public synchronized List<AnomalyEvent> snapshotOrdered() {
        List<AnomalyEvent> list = new ArrayList<>(queue);
        Collections.sort(list);
        return list;
    }

    public synchronized int size() {
        return queue.size();
    }

    public synchronized void clear() {
        queue.clear();
    }
}
