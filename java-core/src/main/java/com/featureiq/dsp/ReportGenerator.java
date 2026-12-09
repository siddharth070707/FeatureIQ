package com.featureiq.dsp;

import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WindowAnalysisSummary;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Generates structured AnalysisReport instances and deterministic Text / CSV exports.
 */
public class ReportGenerator {

    public static final String SCIENTIFIC_DISCLAIMER =
            "Scientific Note: Amplitudes reflect normalized I2S/dataset waveform units (not calibrated dB SPL). "
                    + "Model confidence reflects decision-tree leaf proportions; anomalies and baseline deviations indicate signal changes and not verified mechanical faults. "
                    + "Live acoustic ESP32 data and recorded acoustic/seismic datasets are tracked separately via DataOrigin.";

    private final IntelligentInterpreter interpreter = new IntelligentInterpreter();

    public AnalysisReport generate(
            String sessionId,
            String sourceName,
            String generationMode,
            WindowAnalysisSummary summary,
            List<AggregatedAnomalyEvent> anomalies,
            BaselineComparison baselineComparison) {
        PipelineType pipeline = summary != null && summary.getPipelineType() != null
                ? summary.getPipelineType() : PipelineType.ACOUSTIC;
        DataOrigin origin = summary != null && summary.getDataOrigin() != null
                ? summary.getDataOrigin() : DataOrigin.LIVE_HARDWARE;
        int windowSec = summary != null ? summary.getWindowSeconds() : WaveformWindowAnalyzer.DEFAULT_WINDOW_SECONDS;

        List<String> findings = interpreter.buildFindings(summary, anomalies, baselineComparison);
        List<String> conclusions = interpreter.buildConclusions(summary, anomalies, baselineComparison);
        List<String> recommendations = interpreter.buildRecommendations(summary, anomalies, baselineComparison);

        return new AnalysisReport(
                "RPT-" + UUID.randomUUID().toString().substring(0, 8),
                sessionId,
                System.currentTimeMillis(),
                generationMode,
                windowSec,
                pipeline,
                origin,
                sourceName,
                summary,
                anomalies,
                baselineComparison,
                findings,
                conclusions,
                recommendations,
                SCIENTIFIC_DISCLAIMER
        );
    }

    public String formatAsText(AnalysisReport r) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z");
        WindowAnalysisSummary s = r.getWindowSummary();
        StringBuilder sb = new StringBuilder();
        sb.append("====================================================================\n");
        sb.append("FeatureIQ Waveform & Edge AI Analysis Report\n");
        sb.append("====================================================================\n");
        sb.append("Report ID       : ").append(r.getReportId()).append('\n');
        sb.append("Generated At    : ").append(fmt.format(new Date(r.getGeneratedAtMillis()))).append('\n');
        sb.append("Mode / Origin   : ").append(r.getGenerationMode()).append(" | ")
                .append(r.getPipelineType()).append(" | ").append(r.getDataOrigin()).append('\n');
        sb.append("Session / Src   : ").append(r.getSessionId()).append(" | ").append(r.getSourceName()).append('\n');
        sb.append("Analysis Window : ").append(r.getWindowSeconds()).append(" seconds\n\n");

        if (s != null) {
            sb.append("--- SIGNAL & CLASSIFICATION SUMMARY ---\n");
            sb.append(String.format(Locale.US, "Frames Analyzed : %d%n", s.getFrameCount()));
            sb.append(String.format(Locale.US, "RMS Amplitude   : mean=%.4f, min=%.4f, max=%.4f, std=%.4f%n",
                    s.getMeanRms(), s.getMinRms(), s.getMaxRms(), s.getRmsStdDev()));
            sb.append(String.format(Locale.US, "Peak Amplitude  : mean=%.4f, max=%.4f%n",
                    s.getMeanPeak(), s.getMaxPeak()));
            sb.append(String.format(Locale.US, "Dominant Freq   : mean=%.1f Hz (std %.1f Hz), Centroid=%.1f Hz%n",
                    s.getMeanDominantFreqHz(), s.getDominantFreqStdDev(), s.getMeanSpectralCentroidHz()));
            sb.append(String.format(Locale.US, "Band Ratios     : Low=%.1f%%, Mid=%.1f%%, High=%.1f%% | Flatness=%.3f | Rolloff85=%.0f Hz%n",
                    s.getLowBandEnergyRatio() * 100.0, s.getMidBandEnergyRatio() * 100.0,
                    s.getHighBandEnergyRatio() * 100.0, s.getMeanSpectralFlatness(), s.getMeanSpectralRolloffHz()));
            sb.append(String.format(Locale.US, "Stability Score : %.1f / 100.0%n", s.getStabilityScore()));
            sb.append(String.format(Locale.US, "Dominant Class  : %s (mean conf %.1f%%) | Counts: %s%n",
                    s.getDominantLabel(), s.getMeanConfidence() * 100.0, s.getLabelCounts()));
            if (s.getXaiTopDriversSummary() != null && !s.getXaiTopDriversSummary().isBlank()) {
                sb.append("XAI Drivers     : ").append(s.getXaiTopDriversSummary()).append("\n");
            }
            sb.append('\n');
        }

        if (r.getBaselineComparison() != null) {
            sb.append("--- BASELINE COMPARISON ---\n");
            sb.append(r.getBaselineComparison().getSummary()).append("\n\n");
        }

        sb.append("--- AGGREGATED ANOMALY EPISODES (").append(r.getAggregatedAnomalies().size()).append(") ---\n");
        if (r.getAggregatedAnomalies().isEmpty()) {
            sb.append("None observed.\n");
        } else {
            for (AggregatedAnomalyEvent ev : r.getAggregatedAnomalies()) {
                sb.append(" * [").append(ev.getSeverity()).append("] ")
                        .append(fmt.format(new Date(ev.getFirstSeenMillis()))).append(" - ")
                        .append(ev.getExplanation()).append('\n');
            }
        }
        sb.append('\n');

        appendBullets(sb, "FINDINGS", r.getFindings());
        appendBullets(sb, "CONCLUSIONS", r.getConclusions());
        appendBullets(sb, "RECOMMENDATIONS", r.getRecommendations());

        sb.append("--- SCIENTIFIC SCOPE & LIMITATIONS ---\n");
        sb.append(r.getScientificDisclaimer()).append('\n');
        return sb.toString();
    }

    public String formatAsCsv(AnalysisReport r) {
        WindowAnalysisSummary s = r.getWindowSummary();
        StringBuilder sb = new StringBuilder();
        sb.append("section,key,value,details\n");
        csvRow(sb, "metadata", "report_id", r.getReportId(), r.getGenerationMode());
        csvRow(sb, "metadata", "session_id", r.getSessionId(), r.getSourceName());
        csvRow(sb, "metadata", "pipeline_type", String.valueOf(r.getPipelineType()), String.valueOf(r.getDataOrigin()));
        csvRow(sb, "metadata", "window_seconds", String.valueOf(r.getWindowSeconds()), "");

        if (s != null) {
            csvRow(sb, "metrics", "frame_count", String.valueOf(s.getFrameCount()), "");
            csvRow(sb, "metrics", "mean_rms", fmt4(s.getMeanRms()), "normalized");
            csvRow(sb, "metrics", "max_rms", fmt4(s.getMaxRms()), "normalized");
            csvRow(sb, "metrics", "max_peak", fmt4(s.getMaxPeak()), "normalized");
            csvRow(sb, "metrics", "mean_dominant_freq_hz", String.format(Locale.US, "%.2f", s.getMeanDominantFreqHz()), "Hz");
            csvRow(sb, "metrics", "mean_spectral_centroid_hz", String.format(Locale.US, "%.2f", s.getMeanSpectralCentroidHz()), "Hz");
            csvRow(sb, "metrics", "mean_spectral_flatness", String.format(Locale.US, "%.4f", s.getMeanSpectralFlatness()), "Wiener entropy");
            csvRow(sb, "metrics", "mean_spectral_rolloff_hz", String.format(Locale.US, "%.2f", s.getMeanSpectralRolloffHz()), "Hz");
            csvRow(sb, "metrics", "stability_score", String.format(Locale.US, "%.2f", s.getStabilityScore()), "0-100");
            csvRow(sb, "metrics", "dominant_label", s.getDominantLabel(), String.format(Locale.US, "conf=%.3f", s.getMeanConfidence()));
            if (s.getXaiTopDriversSummary() != null && !s.getXaiTopDriversSummary().isBlank()) {
                csvRow(sb, "metrics", "xai_top_drivers", s.getXaiTopDriversSummary(), "Saabas path attribution");
            }
        }
        if (r.getBaselineComparison() != null) {
            BaselineComparison bc = r.getBaselineComparison();
            csvRow(sb, "baseline", bc.getProfileName(), bc.getShiftLevel(),
                    String.format(Locale.US, "rms=%+.1f%% freq=%+.1f%%", bc.getRmsDeviationPct(), bc.getDomFreqDeviationPct()));
        }
        for (AggregatedAnomalyEvent ev : r.getAggregatedAnomalies()) {
            csvRow(sb, "anomaly", ev.getAnomalyType(), ev.getSeverity().name(), ev.getExplanation());
        }
        for (int i = 0; i < r.getFindings().size(); i++) {
            csvRow(sb, "finding", "F" + (i + 1), "", r.getFindings().get(i));
        }
        for (int i = 0; i < r.getConclusions().size(); i++) {
            csvRow(sb, "conclusion", "C" + (i + 1), "", r.getConclusions().get(i));
        }
        for (int i = 0; i < r.getRecommendations().size(); i++) {
            csvRow(sb, "recommendation", "R" + (i + 1), "", r.getRecommendations().get(i));
        }
        return sb.toString();
    }

    private void appendBullets(StringBuilder sb, String title, List<String> lines) {
        sb.append("--- ").append(title).append(" ---\n");
        for (String line : lines) {
            sb.append(" - ").append(line).append('\n');
        }
        sb.append('\n');
    }

    private void csvRow(StringBuilder sb, String a, String b, String c, String d) {
        sb.append(csvEsc(a)).append(',').append(csvEsc(b)).append(',').append(csvEsc(c)).append(',').append(csvEsc(d)).append('\n');
    }

    private String csvEsc(String val) {
        String s = val == null ? "" : val;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private String fmt4(double v) {
        return String.format(Locale.US, "%.4f", v);
    }
}
