package com.featureiq.backend;

/**
 * Thread-safe fixed-capacity circular ring buffer for continuous waveform samples.
 * Overwrites oldest samples when capacity is exceeded, enabling constant-memory streaming.
 */
public class CircularWaveformBuffer {

    private final double[] buffer;
    private int head = 0;
    private int count = 0;
    private long totalSamplesWritten = 0L;

    public CircularWaveformBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("CircularWaveformBuffer capacity must be positive");
        }
        this.buffer = new double[capacity];
    }

    public synchronized void append(double sample) {
        buffer[head] = sample;
        head = (head + 1) % buffer.length;
        if (count < buffer.length) {
            count++;
        }
        totalSamplesWritten++;
    }

    public synchronized void appendAll(double[] samples) {
        if (samples == null) {
            return;
        }
        for (double s : samples) {
            buffer[head] = s;
            head = (head + 1) % buffer.length;
            if (count < buffer.length) {
                count++;
            }
            totalSamplesWritten++;
        }
    }

    /**
     * Returns up to {@code requestedCount} most recent samples in chronological order.
     */
    public synchronized double[] readLatest(int requestedCount) {
        int n = Math.min(Math.max(0, requestedCount), count);
        double[] out = new double[n];
        if (n == 0) {
            return out;
        }
        int start = (head - n + buffer.length) % buffer.length;
        for (int i = 0; i < n; i++) {
            out[i] = buffer[(start + i) % buffer.length];
        }
        return out;
    }

    public synchronized double[] snapshotAll() {
        return readLatest(count);
    }

    public synchronized void clear() {
        head = 0;
        count = 0;
    }

    public int getCapacity() {
        return buffer.length;
    }

    public synchronized int size() {
        return count;
    }

    public synchronized long getTotalSamplesWritten() {
        return totalSamplesWritten;
    }
}
