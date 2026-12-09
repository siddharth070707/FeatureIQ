package com.featureiq.dsp;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WindowAnalysisSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates dynamic, scientifically grounded interpretations, findings, conclusions,
 * and recommendations purely from observed DSP/Edge AI measurements and baseline deltas.
 */
public class IntelligentInterpreter {

    public record Interpretation(String whatWasDetected, String whyItMatters, String recommendation) {
    }

    public Interpretation interpretWindow(WindowAnalysisSummary s, int anomalyEpisodes) {
        if (s == null || s.getFrameCount() == 0) {
            return new Interpretation(
                    "No waveform frames recorded yet.",
                    "Signal interpretation requires active measurements.",
                    "Start ESP32 Wi-Fi/USB acquisition or recorded dataset replay."
            );
        }

        String originDesc = s.getDataOrigin() == DataOrigin.LIVE_HARDWARE
                ? "live ESP32+INMP441 acoustic acquisition"
                : "offline recorded " + (s.getPipelineType() == PipelineType.SEISMIC ? "EarthScope seismic dataset" : "ESC-50 acoustic dataset");

        String dominantBand = dominantSpectralBand(s);
        String amplitudeTier = classifyAmplitudeTier(s.getMeanRms(), s.getMaxPeak());
        String stabilityBand = s.getStabilityScore() >= 75.0 ? "HIGH stability"
                : (s.getStabilityScore() >= 45.0 ? "MODERATE stability" : "LOW stability / transient variability");

        String xaiClause = (s.getXaiTopDriversSummary() != null && !s.getXaiTopDriversSummary().isBlank())
                ? " Explainable AI top drivers: " + s.getXaiTopDriversSummary() + "."
                : "";

        String detected = String.format(Locale.US,
                "Over the %ds window (%d frames) from %s, Edge AI/ML predominantly classified '%s' (mean confidence %.1f%%). "
                        + "Mean RMS amplitude is %.4f (max peak %.4f, %s), dominant frequency averages %.1f Hz, "
                        + "spectral flatness=%.3f, rolloff=%.0f Hz, energy centers in %s (low %.0f%% / mid %.0f%% / high %.0f%%), with %s (score %.1f/100).%s",
                s.getWindowSeconds(), s.getFrameCount(), originDesc,
                s.getDominantLabel(), s.getMeanConfidence() * 100.0,
                s.getMeanRms(), s.getMaxPeak(), amplitudeTier,
                s.getMeanDominantFreqHz(), s.getMeanSpectralFlatness(), s.getMeanSpectralRolloffHz(), dominantBand,
                s.getLowBandEnergyRatio() * 100.0, s.getMidBandEnergyRatio() * 100.0, s.getHighBandEnergyRatio() * 100.0,
                stabilityBand, s.getStabilityScore(), xaiClause);

        String why;
        if (s.getMaxPeak() >= 0.90) {
            why = "Peak normalized amplitude reached near-clipping levels (" + fmt4(s.getMaxPeak()) + "), "
                    + "which can distort FFT harmonic ratios and saturate INMP441 headroom.";
        } else if (anomalyEpisodes > 0) {
            why = anomalyEpisodes + " aggregated anomaly episode(s) occurred in the recent stream, indicating measurable shifts "
                    + "relative to the rolling 30-frame baseline (not a confirmed mechanical fault without physical inspection).";
        } else if (s.getLowBandEnergyRatio() >= 0.70) {
            why = String.format(Locale.US,
                    "%.0f%% of spectral energy is concentrated in the low-frequency band (typical of continuous hum, room airflow, or steady oscillation).",
                    s.getLowBandEnergyRatio() * 100.0);
        } else if (s.getHighBandEnergyRatio() >= 0.45) {
            why = String.format(Locale.US,
                    "Elevated high-frequency energy (%.0f%%) points to broadband airflow/friction/impulsive acoustic content rather than pure low-frequency hum.",
                    s.getHighBandEnergyRatio() * 100.0);
        } else {
            why = String.format(Locale.US,
                    "Amplitude and spectral centroid (%.1f Hz) remained bounded within normal relative variation (RMS std %.4f).",
                    s.getMeanSpectralCentroidHz(), s.getRmsStdDev());
        }

        String rec;
        if (s.getMaxPeak() >= 0.90) {
            rec = "Increase microphone distance or reduce acoustic gain at the source to prevent clipping, then re-verify spectral balance.";
        } else if (anomalyEpisodes >= 3 || s.getStabilityScore() < 45.0) {
            rec = "Inspect physical acoustic surroundings and record a normal-state baseline profile to quantify sustained deviation over a 30s-60s window.";
        } else if (s.getDataOrigin() == DataOrigin.RECORDED_DATASET) {
            rec = "Comparison dataset replay active; connect the ESP32 via Wi-Fi (or USB fallback) to evaluate live ambient/equipment signals.";
        } else {
            rec = "Signal behaves steadily over normalized uncalibrated units; save a reference baseline when operating in normal steady state for ongoing drift checks.";
        }

        return new Interpretation(detected, why, rec);
    }

    public List<String> buildFindings(
            WindowAnalysisSummary s,
            List<AggregatedAnomalyEvent> anomalies,
            BaselineComparison baseline) {
        List<String> out = new ArrayList<>();
        if (s == null || s.getFrameCount() == 0) {
            out.add("No frames processed inside the requested analysis window.");
            return out;
        }
        out.add(String.format(Locale.US,
                "Window Metrics (%ds, %d frames, Origin=%s): Mean RMS=%.4f (range %.4f–%.4f), Max Peak=%.4f.",
                s.getWindowSeconds(), s.getFrameCount(), s.getDataOrigin(),
                s.getMeanRms(), s.getMinRms(), s.getMaxRms(), s.getMaxPeak()));
        out.add(String.format(Locale.US,
                "Spectral Profile: Mean Dominant Freq=%.1f Hz (std %.1f Hz), Centroid=%.1f Hz, Flatness=%.3f, Rolloff85=%.1f Hz, Bands Low=%.1f%% / Mid=%.1f%% / High=%.1f%%.",
                s.getMeanDominantFreqHz(), s.getDominantFreqStdDev(), s.getMeanSpectralCentroidHz(),
                s.getMeanSpectralFlatness(), s.getMeanSpectralRolloffHz(),
                s.getLowBandEnergyRatio() * 100.0, s.getMidBandEnergyRatio() * 100.0, s.getHighBandEnergyRatio() * 100.0));
        if (s.getXaiTopDriversSummary() != null && !s.getXaiTopDriversSummary().isBlank()) {
            out.add("Explainable AI Drivers (Saabas Tree Path Attribution): " + s.getXaiTopDriversSummary() + ".");
        }
        out.add(String.format(Locale.US,
                "Classification & Stability: Dominant class '%s' (mean confidence %.1f%%), Signal Stability Score=%.1f/100, Label distribution=%s.",
                s.getDominantLabel(), s.getMeanConfidence() * 100.0, s.getStabilityScore(), s.getLabelCounts()));
        out.add("Anomaly Episodes: " + (anomalies == null ? 0 : anomalies.size()) + " aggregated episode(s) observed.");
        if (baseline != null) {
            out.add(String.format(Locale.US,
                    "Baseline Comparison vs '%s': Shift=%s (RMS %+.1f%%, Peak %+.1f%%, DomFreq %+.1f%%, Centroid %+.1f%%, Stability %+.1f pts).",
                    baseline.getProfileName(), baseline.getShiftLevel(),
                    baseline.getRmsDeviationPct(), baseline.getPeakDeviationPct(),
                    baseline.getDomFreqDeviationPct(), baseline.getCentroidDeviationPct(), baseline.getStabilityDelta()));
        } else {
            out.add("Baseline Comparison: No active reference baseline selected.");
        }
        return out;
    }

    public List<String> buildConclusions(
            WindowAnalysisSummary s,
            List<AggregatedAnomalyEvent> anomalies,
            BaselineComparison baseline) {
        List<String> out = new ArrayList<>();
        if (s == null || s.getFrameCount() == 0) {
            out.add("Insufficient signal samples for automated conclusions.");
            return out;
        }
        out.add(s.getInterpretationSummary());
        out.add(s.getWhyItMatters());
        if (baseline != null) {
            out.add(baseline.isPatternChanged()
                    ? "Observed measurements show a " + baseline.getShiftLevel() + " deviation compared to baseline '" + baseline.getProfileName() + "'."
                    : "Observed acoustic characteristics remain broadly consistent with saved baseline '" + baseline.getProfileName() + "'.");
        }
        if (anomalies != null && !anomalies.isEmpty()) {
            AggregatedAnomalyEvent top = anomalies.get(0);
            out.add(String.format(Locale.US,
                    "Most prominent anomaly episode: %s (%s, %d frames, peak score %.2f).",
                    top.getAnomalyType(), top.getSeverity(), top.getFrameCount(), top.getPeakScore()));
        }
        return out;
    }

    public List<String> buildRecommendations(
            WindowAnalysisSummary s,
            List<AggregatedAnomalyEvent> anomalies,
            BaselineComparison baseline) {
        List<String> out = new ArrayList<>();
        if (s == null || s.getFrameCount() == 0) {
            out.add("Acquire live ESP32 data or replay a recorded clip before generating conclusions.");
            return out;
        }
        out.add(s.getRecommendation());
        if (baseline == null) {
            out.add("Capture a reference baseline during confirmed normal operating conditions to enable percentage-deviation monitoring.");
        } else if (baseline.isPatternChanged()) {
            out.add("Verify sensor mounting position, ambient interference, and operating load before concluding equipment drift from baseline '"
                    + baseline.getProfileName() + "'.");
        }
        if (anomalies != null && anomalies.stream().anyMatch(a -> a.getSeverity().getRank() >= 3)) {
            out.add("Review HIGH/CRITICAL aggregated anomaly timestamps against external logs or physical environment events.");
        }
        return out;
    }

    private String dominantSpectralBand(WindowAnalysisSummary s) {
        if (s.getLowBandEnergyRatio() >= s.getMidBandEnergyRatio() && s.getLowBandEnergyRatio() >= s.getHighBandEnergyRatio()) {
            return "low frequencies (<500 Hz acoustic / <5 Hz seismic)";
        }
        if (s.getMidBandEnergyRatio() >= s.getHighBandEnergyRatio()) {
            return "mid-band frequencies";
        }
        return "high frequencies";
    }

    private String classifyAmplitudeTier(double meanRms, double maxPeak) {
        if (maxPeak >= 0.90) return "near full-scale clipping";
        if (meanRms >= 0.20) return "elevated signal energy";
        if (meanRms >= 0.04) return "moderate steady signal energy";
        return "low-amplitude / quiet signal energy";
    }

    private String fmt4(double v) {
        return String.format(Locale.US, "%.4f", v);
    }
}
