package com.featureiq.dsp;

import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.SignalSegment;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;

import java.util.ArrayList;
import java.util.List;

/**
 * Core Waveform Intelligence Engine computing time-domain, frequency-domain,
 * and energy-based signal segmentation features.
 */
public class WaveformProcessor {

    private final int segmentSubWindowSize;
    private final double minActiveRmsThreshold;

    public WaveformProcessor() {
        this(64, 0.015);
    }

    public WaveformProcessor(int segmentSubWindowSize, double minActiveRmsThreshold) {
        if (segmentSubWindowSize < 4) {
            throw new IllegalArgumentException("segmentSubWindowSize must be >= 4");
        }
        this.segmentSubWindowSize = segmentSubWindowSize;
        this.minActiveRmsThreshold = minActiveRmsThreshold;
    }

    public FrequencySpectrum computeSpectrum(WaveformSampleFrame frame) {
        return FastFourierTransform.analyzeSpectrum(frame.getSamples(), frame.getSampleRateHz());
    }

    public WaveformFeatures extractFeatures(WaveformSampleFrame frame) {
        FrequencySpectrum spectrum = computeSpectrum(frame);
        return extractFeatures(frame, spectrum);
    }

    public WaveformFeatures extractFeatures(WaveformSampleFrame frame, FrequencySpectrum spectrum) {
        double[] samples = frame.getSamples();
        int n = samples.length;

        double sum = 0.0;
        double sumSq = 0.0;
        double peak = 0.0;
        for (double x : samples) {
            sum += x;
            sumSq += x * x;
            double abs = Math.abs(x);
            if (abs > peak) {
                peak = abs;
            }
        }

        double mean = sum / n;
        double rms = Math.sqrt(sumSq / n);

        double varSum = 0.0;
        for (double x : samples) {
            double diff = x - mean;
            varSum += diff * diff;
        }
        double variance = varSum / n;
        double stdDev = Math.sqrt(variance);

        // Zero-crossing rate evaluated on DC-centered signal so DC mic offset does not suppress crossings
        int crossings = 0;
        if (n > 1) {
            double prev = samples[0] - mean;
            for (int i = 1; i < n; i++) {
                double curr = samples[i] - mean;
                if ((curr >= 0.0 && prev < 0.0) || (curr < 0.0 && prev >= 0.0)) {
                    crossings++;
                }
                prev = curr;
            }
        }
        double zcr = n > 1 ? (double) crossings / (n - 1) : 0.0;
        double crestFactor = rms > 1e-12 ? peak / rms : 0.0;

        List<SignalSegment> segments = segmentSignal(samples, frame.getSampleRateHz(), rms);
        int activeCount = 0;
        int activeSamples = 0;
        for (SignalSegment seg : segments) {
            if (seg.isActive()) {
                activeCount++;
                activeSamples += (seg.getEndSample() - seg.getStartSample());
            }
        }
        double activeRatio = n > 0 ? (double) activeSamples / n : 0.0;

        return new WaveformFeatures(
                frame.getFrameId(),
                frame.getSessionId(),
                frame.getTimestampMillis(),
                frame.getSampleRateHz(),
                n,
                frame.getPipelineType(),
                frame.getDataOrigin(),
                mean,
                rms,
                peak,
                variance,
                stdDev,
                zcr,
                crestFactor,
                spectrum.getDominantFrequencyHz(),
                spectrum.getDominantMagnitude(),
                spectrum.getSpectralCentroidHz(),
                spectrum.getSpectralBandwidthHz(),
                spectrum.getSpectralEnergy(),
                spectrum.getBandEnergyLowRatio(),
                spectrum.getBandEnergyMidRatio(),
                spectrum.getBandEnergyHighRatio(),
                segments.size(),
                activeCount,
                activeRatio,
                segments,
                spectrum.getSubBandEnergyRatios(),
                spectrum.getSpectralFlatness(),
                spectrum.getSpectralRolloffHz()
        );
    }

    /**
     * Segments a waveform frame into contiguous active vs quiet intervals based on
     * sub-window RMS amplitude relative to an adaptive noise/energy threshold.
     */
    public List<SignalSegment> segmentSignal(double[] samples, double sampleRateHz, double frameRms) {
        int n = samples.length;
        int step = Math.min(segmentSubWindowSize, n);
        double threshold = Math.max(minActiveRmsThreshold, frameRms * 0.65);

        List<SignalSegment> rawBlocks = new ArrayList<>();
        for (int start = 0; start < n; start += step) {
            int end = Math.min(n, start + step);
            double sumSq = 0.0;
            double blockPeak = 0.0;
            for (int i = start; i < end; i++) {
                double v = samples[i];
                sumSq += v * v;
                double abs = Math.abs(v);
                if (abs > blockPeak) {
                    blockPeak = abs;
                }
            }
            double blockRms = Math.sqrt(sumSq / (end - start));
            boolean active = blockRms >= threshold;
            rawBlocks.add(new SignalSegment(
                    start,
                    end,
                    start / sampleRateHz,
                    end / sampleRateHz,
                    blockRms,
                    blockPeak,
                    active
            ));
        }

        // Merge contiguous segments that share the same active state
        List<SignalSegment> merged = new ArrayList<>();
        for (SignalSegment block : rawBlocks) {
            if (merged.isEmpty()) {
                merged.add(block);
                continue;
            }
            SignalSegment prev = merged.get(merged.size() - 1);
            if (prev.isActive() == block.isActive()) {
                int combinedLen = block.getEndSample() - prev.getStartSample();
                int prevLen = prev.getEndSample() - prev.getStartSample();
                int blockLen = block.getEndSample() - block.getStartSample();
                double combinedRms = Math.sqrt(
                        (prev.getRmsAmplitude() * prev.getRmsAmplitude() * prevLen
                                + block.getRmsAmplitude() * block.getRmsAmplitude() * blockLen)
                                / combinedLen
                );
                merged.set(merged.size() - 1, new SignalSegment(
                        prev.getStartSample(),
                        block.getEndSample(),
                        prev.getStartTimeSec(),
                        block.getEndTimeSec(),
                        combinedRms,
                        Math.max(prev.getPeakAmplitude(), block.getPeakAmplitude()),
                        prev.isActive()
                ));
            } else {
                merged.add(block);
            }
        }
        return merged;
    }
}
