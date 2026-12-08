package com.featureiq.backend;

import com.featureiq.model.WaveformSampleFrame;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe producer-consumer queue decoupling waveform acquisition (serial/replay)
 * from DSP feature extraction, classification, and database persistence.
 */
public class FrameProcessingQueue {

    private final BlockingQueue<WaveformSampleFrame> queue;
    private final AtomicLong enqueuedCount = new AtomicLong();
    private final AtomicLong droppedCount = new AtomicLong();
    private final AtomicLong processedCount = new AtomicLong();

    public FrameProcessingQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Queue capacity must be positive");
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    public boolean enqueue(WaveformSampleFrame frame) {
        if (frame == null) {
            throw new IllegalArgumentException("Cannot enqueue null WaveformSampleFrame");
        }
        boolean accepted = queue.offer(frame);
        if (accepted) {
            enqueuedCount.incrementAndGet();
        } else {
            droppedCount.incrementAndGet();
        }
        return accepted;
    }

    public WaveformSampleFrame take(long timeoutMillis) throws InterruptedException {
        WaveformSampleFrame frame = queue.poll(timeoutMillis, TimeUnit.MILLISECONDS);
        if (frame != null) {
            processedCount.incrementAndGet();
        }
        return frame;
    }

    public int pendingCount() {
        return queue.size();
    }

    public long getEnqueuedCount() {
        return enqueuedCount.get();
    }

    public long getDroppedCount() {
        return droppedCount.get();
    }

    public long getProcessedCount() {
        return processedCount.get();
    }

    public void clear() {
        queue.clear();
    }
}
