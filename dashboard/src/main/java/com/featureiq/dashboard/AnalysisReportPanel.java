package com.featureiq.dashboard;

import com.featureiq.dsp.ReportGenerator;
import com.featureiq.model.AnalysisReport;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Tab panel for inspecting automatic/on-demand AnalysisReports and exporting TXT or CSV files.
 */
public class AnalysisReportPanel extends JPanel {

    private final Runnable generateNowHandler;
    private final BiConsumer<String, Boolean> exportViaRmiHandler;

    private final JButton generateButton = new JButton("Generate Report Now");
    private final JButton exportTxtButton = new JButton("Export .TXT");
    private final JButton exportCsvButton = new JButton("Export .CSV");
    private final JLabel selectLbl = new JLabel("Saved Reports:");
    private final JComboBox<ReportItem> reportCombo = new JComboBox<>();
    private final JTextArea previewArea = DashboardUiHelper.createWrappingReadOnlyArea(
            "No analysis reports generated yet. Reports generate automatically every ~30s during acquisition or on demand.");

    private final ReportGenerator reportFormatter = new ReportGenerator();
    private final Map<String, AnalysisReport> reportCache = new LinkedHashMap<>();
    private final SimpleDateFormat tsFmt = new SimpleDateFormat("HH:mm:ss");
    private boolean programmaticSelect = false;
    private String lastListSig = "";
    private String selectedReportId = "";

    public AnalysisReportPanel(Runnable generateNowHandler, BiConsumer<String, Boolean> exportViaRmiHandler) {
        super(new BorderLayout(10, 10));
        this.generateNowHandler = generateNowHandler;
        this.exportViaRmiHandler = exportViaRmiHandler;
        setBackground(Theme.BG_CARD);
        buildUi();
        applyZoom();
    }

    private void buildUi() {
        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        topRow.setOpaque(false);
        selectLbl.setForeground(Theme.TEXT_SECONDARY);
        topRow.add(generateButton);
        topRow.add(selectLbl);
        topRow.add(reportCombo);
        topRow.add(exportTxtButton);
        topRow.add(exportCsvButton);
        add(topRow, BorderLayout.NORTH);

        previewArea.setLineWrap(false);
        add(DashboardUiHelper.createDarkScroll(previewArea), BorderLayout.CENTER);

        generateButton.addActionListener(e -> generateNowHandler.run());
        exportTxtButton.addActionListener(e -> triggerExport(false));
        exportCsvButton.addActionListener(e -> triggerExport(true));
        reportCombo.addActionListener(e -> {
            if (programmaticSelect) {
                return;
            }
            ReportItem item = (ReportItem) reportCombo.getSelectedItem();
            if (item != null) {
                selectedReportId = item.reportId;
                renderReport(reportCache.get(item.reportId));
            }
        });
    }

    private void triggerExport(boolean csv) {
        ReportItem item = (ReportItem) reportCombo.getSelectedItem();
        if (item == null || item.reportId == null) {
            JOptionPane.showMessageDialog(this, "Generate or select an analysis report first.",
                    "Export Report", JOptionPane.WARNING_MESSAGE);
            return;
        }
        exportViaRmiHandler.accept(item.reportId, csv);
    }

    public void saveExportedContentWithDialog(String reportId, boolean csv, String content) {
        String ext = csv ? "csv" : "txt";
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Export FeatureIQ Analysis Report (" + ext.toUpperCase() + ")");
        chooser.setSelectedFile(new File("featureiq_report_" + reportId + "." + ext));
        chooser.setFileFilter(new FileNameExtensionFilter(ext.toUpperCase() + " Files", ext));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File target = chooser.getSelectedFile();
            if (!target.getName().toLowerCase().endsWith("." + ext)) {
                target = new File(target.getParentFile(), target.getName() + "." + ext);
            }
            try {
                Files.writeString(target.toPath(), content, StandardCharsets.UTF_8);
                JOptionPane.showMessageDialog(this, "Exported report to:\n" + target.getAbsolutePath(),
                        "Export Complete", JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Failed to write file: " + ex.getMessage(),
                        "Export Error", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    public void updateReports(List<AnalysisReport> reports) {
        if (reports == null || reports.isEmpty()) {
            return;
        }
        StringBuilder sig = new StringBuilder();
        for (AnalysisReport r : reports) {
            sig.append(r.getReportId()).append(',');
        }
        String sigStr = sig.toString();
        if (sigStr.equals(lastListSig)) {
            return;
        }
        lastListSig = sigStr;

        reportCache.clear();
        DefaultComboBoxModel<ReportItem> model = new DefaultComboBoxModel<>();
        ReportItem toSelect = null;
        for (AnalysisReport r : reports) {
            reportCache.put(r.getReportId(), r);
            String label = String.format("%s | %s | %s (%ds)",
                    tsFmt.format(new Date(r.getGeneratedAtMillis())),
                    r.getGenerationMode(),
                    r.getPipelineType(),
                    r.getWindowSeconds());
            ReportItem item = new ReportItem(r.getReportId(), label);
            model.addElement(item);
            if (r.getReportId().equals(selectedReportId)) {
                toSelect = item;
            }
        }
        if (toSelect == null && model.getSize() > 0) {
            toSelect = model.getElementAt(0);
            selectedReportId = toSelect.reportId;
        }
        programmaticSelect = true;
        try {
            reportCombo.setModel(model);
            if (toSelect != null) {
                reportCombo.setSelectedItem(toSelect);
            }
        } finally {
            programmaticSelect = false;
        }
        if (toSelect != null) {
            renderReport(reportCache.get(toSelect.reportId));
        }
    }

    private void renderReport(AnalysisReport report) {
        if (report == null) {
            return;
        }
        DashboardUiHelper.setTextIfChanged(previewArea, reportFormatter.formatAsText(report));
    }

    public void applyZoom() {
        int pad = Theme.scaled(10);
        setBorder(BorderFactory.createEmptyBorder(pad, pad, pad, pad));
        DashboardUiHelper.styleButton(generateButton, Theme.ACCENT_TEAL, 14);
        DashboardUiHelper.styleButton(exportTxtButton, Theme.ACCENT_BLUE, 12);
        DashboardUiHelper.styleButton(exportCsvButton, Theme.ACCENT_PURPLE, 12);
        selectLbl.setFont(Theme.fontUiBold());
        DashboardUiHelper.styleCombo(reportCombo, 340);
        previewArea.setFont(Theme.fontMono());
    }

    private record ReportItem(String reportId, String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}
