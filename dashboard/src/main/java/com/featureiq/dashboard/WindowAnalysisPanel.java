package com.featureiq.dashboard;

import com.featureiq.model.WindowAnalysisSummary;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.function.IntConsumer;

/**
 * Tab panel displaying 10/30/60-second window statistical/spectral summaries, stability scores,
 * and dynamic data-grounded interpretation ("What Was Detected", "Why It Matters", "Recommended").
 */
public class WindowAnalysisPanel extends JPanel {

    private final IntConsumer windowSelector;
    private final JButton btn10s = new JButton("10s Window");
    private final JButton btn30s = new JButton("30s Window");
    private final JButton btn60s = new JButton("60s Window");
    private final JLabel headerMetricsLabel = new JLabel("Awaiting window frames...");
    private final JLabel bandMetricsLabel = new JLabel("Bands: Low -- | Mid -- | High -- | Stability: --");

    private final JLabel lblDetected = new JLabel("WHAT WAS DETECTED");
    private final JLabel lblWhy = new JLabel("WHY IT MATTERS");
    private final JLabel lblRec = new JLabel("RECOMMENDED INVESTIGATION");

    private final JTextArea detectedArea = DashboardUiHelper.createWrappingReadOnlyArea(
            "Start acquisition or replay to analyze signal statistics, dominant frequency, stability, and Edge AI class counts.");
    private final JTextArea whyArea = DashboardUiHelper.createWrappingReadOnlyArea(
            "Spectral energy distribution and variance determine whether acoustic/seismic activity is steady or shifting.");
    private final JTextArea recommendationArea = DashboardUiHelper.createWrappingReadOnlyArea(
            "Record a normal baseline once the expected sound pattern is steady.");

    private int activeWindowSeconds = 30;
    private String lastSignature = "";

    public WindowAnalysisPanel(IntConsumer windowSelector) {
        super(new BorderLayout(10, 10));
        this.windowSelector = windowSelector;
        setBackground(Theme.BG_CARD);
        buildUi();
        applyZoom();
    }

    private void buildUi() {
        JPanel topBar = new JPanel(new BorderLayout(10, 6));
        topBar.setOpaque(false);

        JPanel btnGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        btnGroup.setOpaque(false);
        btnGroup.add(btn10s);
        btnGroup.add(btn30s);
        btnGroup.add(btn60s);

        JPanel metricsStack = new JPanel(new GridLayout(2, 1, 2, 2));
        metricsStack.setOpaque(false);
        headerMetricsLabel.setForeground(Theme.ACCENT_TEAL);
        bandMetricsLabel.setForeground(Theme.TEXT_SECONDARY);
        metricsStack.add(headerMetricsLabel);
        metricsStack.add(bandMetricsLabel);

        topBar.add(btnGroup, BorderLayout.WEST);
        topBar.add(metricsStack, BorderLayout.CENTER);
        add(topBar, BorderLayout.NORTH);

        JPanel cards = new JPanel(new GridLayout(1, 3, 10, 10));
        cards.setOpaque(false);
        cards.add(wrapInterpretationCard(lblDetected, detectedArea, Theme.ACCENT_BLUE));
        cards.add(wrapInterpretationCard(lblWhy, whyArea, Theme.ACCENT_PURPLE));
        cards.add(wrapInterpretationCard(lblRec, recommendationArea, Theme.ACCENT_TEAL));
        add(cards, BorderLayout.CENTER);

        btn10s.addActionListener(e -> selectWindow(10));
        btn30s.addActionListener(e -> selectWindow(30));
        btn60s.addActionListener(e -> selectWindow(60));
    }

    private JPanel wrapInterpretationCard(JLabel titleLbl, JTextArea area, java.awt.Color accent) {
        JPanel card = new JPanel(new BorderLayout(6, 6));
        card.setBackground(Theme.BG_WINDOW);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)
        ));
        titleLbl.setForeground(accent);
        card.add(titleLbl, BorderLayout.NORTH);
        card.add(DashboardUiHelper.createDarkScroll(area), BorderLayout.CENTER);
        return card;
    }

    private void selectWindow(int seconds) {
        activeWindowSeconds = seconds;
        updateWindowButtonHighlights();
        windowSelector.accept(seconds);
    }

    private void updateWindowButtonHighlights() {
        DashboardUiHelper.styleButton(btn10s, activeWindowSeconds == 10 ? Theme.ACCENT_TEAL : Theme.TEXT_SECONDARY, 12);
        DashboardUiHelper.styleButton(btn30s, activeWindowSeconds == 30 ? Theme.ACCENT_TEAL : Theme.TEXT_SECONDARY, 12);
        DashboardUiHelper.styleButton(btn60s, activeWindowSeconds == 60 ? Theme.ACCENT_TEAL : Theme.TEXT_SECONDARY, 12);
    }

    public void updateSummary(WindowAnalysisSummary summary) {
        if (summary == null) {
            return;
        }
        String sig = summary.getWindowSeconds() + ":" + summary.getFrameCount() + ":" + summary.getWindowEndMillis()
                + ":" + String.format("%.4f", summary.getMeanRms());
        if (sig.equals(lastSignature)) {
            return;
        }
        lastSignature = sig;
        if (summary.getWindowSeconds() == 10 || summary.getWindowSeconds() == 30 || summary.getWindowSeconds() == 60) {
            if (activeWindowSeconds != summary.getWindowSeconds()) {
                activeWindowSeconds = summary.getWindowSeconds();
                updateWindowButtonHighlights();
            }
        }
        headerMetricsLabel.setText(String.format(
                "%ds Window (%d frames | %s | %s) — Dom: %s (Mean Conf: %.1f%%) | Mean RMS: %.4f (Peak: %.4f) | Dom Freq: %.1f ± %.1f Hz",
                summary.getWindowSeconds(),
                summary.getFrameCount(),
                summary.getPipelineType(),
                summary.getDataOrigin(),
                summary.getDominantLabel(),
                summary.getMeanConfidence() * 100.0,
                summary.getMeanRms(),
                summary.getMaxPeak(),
                summary.getMeanDominantFreqHz(),
                summary.getDominantFreqStdDev()));
        bandMetricsLabel.setText(String.format(
                "Stability: %.1f/100 | Flatness: %.3f | Rolloff: %.0f Hz | Bands: Low %.1f%% / Mid %.1f%% / High %.1f%% | Counts: %s",
                summary.getStabilityScore(),
                summary.getMeanSpectralFlatness(),
                summary.getMeanSpectralRolloffHz(),
                summary.getLowBandEnergyRatio() * 100.0,
                summary.getMidBandEnergyRatio() * 100.0,
                summary.getHighBandEnergyRatio() * 100.0,
                summary.getLabelCounts()));

        DashboardUiHelper.setTextIfChanged(detectedArea, summary.getInterpretationSummary());
        DashboardUiHelper.setTextIfChanged(whyArea, summary.getWhyItMatters());
        DashboardUiHelper.setTextIfChanged(recommendationArea, summary.getRecommendation());
    }

    public void applyZoom() {
        int pad = Theme.scaled(10);
        setBorder(BorderFactory.createEmptyBorder(pad, pad, pad, pad));
        updateWindowButtonHighlights();
        headerMetricsLabel.setFont(Theme.fontMonoBold());
        bandMetricsLabel.setFont(Theme.fontMono());
        lblDetected.setFont(Theme.fontUiBold());
        lblWhy.setFont(Theme.fontUiBold());
        lblRec.setFont(Theme.fontUiBold());
        detectedArea.setFont(Theme.fontUi());
        whyArea.setFont(Theme.fontUi());
        recommendationArea.setFont(Theme.fontUi());
    }
}
