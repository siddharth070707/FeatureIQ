package com.featureiq.dsp;

import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.FrequencySpectrum;
import com.featureiq.model.PipelineType;
import com.featureiq.model.SignalSegment;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WaveformSampleFrame;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WaveformProcessorTest {

    private final WaveformProcessor processor = new WaveformProcessor();

    @Test
    void pureConstantSignalMatchesExactMathematics() {
        int n = 512;
        double[] samples = new double[n];
        for (int i = 0; i < n; i++) {
            samples[i] = 0.4;
        }
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "f-const", "s-test", "SIM-TEST", 1L, 1000L, 16000.0,
                samples, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "constant-0.4"
        );

        WaveformFeatures features = processor.extractFeatures(frame);
        assertEquals(0.4, features.getMean(), 1e-9);
        assertEquals(0.4, features.getRmsAmplitude(), 1e-9);
        assertEquals(0.4, features.getPeakAmplitude(), 1e-9);
        assertEquals(0.0, features.getVariance(), 1e-9);
        assertEquals(0.0, features.getStdDeviation(), 1e-9);
        assertEquals(0.0, features.getZeroCrossingRate(), 1e-9);
    }

    @Test
    void pureSineWaveRecoversRmsPeakZcrAndDominantFrequency() {
        double sampleRate = 16000.0;
        int n = 512;
        // Exact bin 32 -> 32 * 16000 / 512 = 1000.0 Hz
        double freqHz = 1000.0;
        double amplitude = 0.8;
        double[] samples = FastFourierTransform.generateSineWave(amplitude, freqHz, sampleRate, n);

        WaveformSampleFrame frame = new WaveformSampleFrame(
                "f-sine", "s-test", "SIM-TEST", 2L, 2000L, sampleRate,
                samples, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "sine-1kHz"
        );

        FrequencySpectrum spectrum = processor.computeSpectrum(frame);
        WaveformFeatures features = processor.extractFeatures(frame, spectrum);

        assertEquals(0.0, features.getMean(), 1e-6);
        assertEquals(amplitude / Math.sqrt(2.0), features.getRmsAmplitude(), 1e-3);
        assertEquals(amplitude, features.getPeakAmplitude(), 1e-3);
        assertEquals((amplitude * amplitude) / 2.0, features.getVariance(), 1e-3);
        assertEquals(amplitude / Math.sqrt(2.0), features.getStdDeviation(), 1e-3);

        // 1000 Hz at 16000 sps -> 2 crossings per cycle -> 2 * 1000 / 16000 = 0.125
        assertEquals(0.125, features.getZeroCrossingRate(), 0.01);
        assertEquals(freqHz, features.getDominantFrequencyHz(), 1e-6);
        assertEquals(amplitude, features.getDominantMagnitude(), 0.02);
        assertTrue(features.getBandEnergyMidRatio() > 0.95);
    }

    @Test
    void dualToneIdentifiesStrongerComponentAndBandSplit() {
        double sampleRate = 16000.0;
        int n = 512;
        double[] samples = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / sampleRate;
            samples[i] = 0.25 * Math.sin(2.0 * Math.PI * 250.0 * t)
                    + 0.70 * Math.sin(2.0 * Math.PI * 3000.0 * t);
        }
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "f-dual", "s-test", "SIM-TEST", 3L, 3000L, sampleRate,
                samples, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "dual-tone"
        );

        WaveformFeatures features = processor.extractFeatures(frame);
        assertEquals(3000.0, features.getDominantFrequencyHz(), 1e-6);
        assertTrue(features.getBandEnergyHighRatio() > features.getBandEnergyLowRatio());
        assertEquals(10, features.toFeatureVector().length);
    }

    @Test
    void signalSegmentationSeparatesQuietAndActiveIntervals() {
        double sampleRate = 16000.0;
        int n = 512;
        double[] samples = new double[n];
        // First 256 samples near silence, last 256 samples strong 1 kHz burst
        for (int i = 256; i < n; i++) {
            samples[i] = 0.6 * Math.sin(2.0 * Math.PI * 1000.0 * i / sampleRate);
        }
        WaveformSampleFrame frame = new WaveformSampleFrame(
                "f-seg", "s-test", "SIM-TEST", 4L, 4000L, sampleRate,
                samples, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "burst"
        );

        WaveformFeatures features = processor.extractFeatures(frame);
        List<SignalSegment> segments = features.getSegments();
        assertEquals(2, segments.size());
        assertFalse(segments.get(0).isActive());
        assertTrue(segments.get(1).isActive());
        assertEquals(0.5, features.getActiveSegmentRatio(), 1e-6);
    }

    @Test
    void anomalyDetectorFlagsEnergyBurstAfterBaselineWarmup() {
        AnomalyDetector detector = new AnomalyDetector(20, 3.0);
        double sampleRate = 16000.0;
        int n = 512;

        for (int i = 0; i < 12; i++) {
            double[] normal = FastFourierTransform.generateSineWave(0.10, 500.0, sampleRate, n);
            WaveformSampleFrame f = new WaveformSampleFrame(
                    "f-norm-" + i, "s-anom", "SIM-TEST", i, 1000L + i * 32L,
                    sampleRate, normal, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "baseline"
            );
            List<AnomalyEvent> events = detector.evaluate(processor.extractFeatures(f), "SIM-TEST");
            assertTrue(events.isEmpty(), "Baseline frames should not trigger anomalies");
        }

        double[] spike = FastFourierTransform.generateSineWave(0.95, 500.0, sampleRate, n);
        WaveformSampleFrame spikeFrame = new WaveformSampleFrame(
                "f-spike", "s-anom", "SIM-TEST", 99L, 5000L,
                sampleRate, spike, PipelineType.ACOUSTIC, DataOrigin.SYNTHETIC_TEST, "spike"
        );
        List<AnomalyEvent> detected = detector.evaluate(processor.extractFeatures(spikeFrame), "SIM-TEST");
        assertFalse(detected.isEmpty());
        assertEquals(AnomalyEvent.Severity.CRITICAL, detected.get(0).getSeverity());
    }
}
