package com.featureiq.dashboard;

import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.SystemStatusSnapshot;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Tab panel for recording normal reference baselines, selecting an active baseline,
 * and viewing percentage deviations against the live analysis window.
 */
public class BaselineComparisonPanel extends JPanel {

    private final BiConsumer<String, String> recordHandler;
    private final Consumer<String> selectBaselineHandler;
    private final JButton recordButton = new JButton("+ Record Current Window as Baseline");
    private final JLabel activeLbl = new JLabel("Active Reference:");
    private final JComboBox<BaselineItem> baselineCombo = new JComboBox<>();
    private final StatusBadge shiftBadge = new StatusBadge("SHIFT: NO BASELINE");
    private final StatusBadge guardBadge = new StatusBadge("GUARD: ADAPTIVE SAFE");
    private final JTextArea comparisonArea = DashboardUiHelper.createWrappingReadOnlyArea(
            "Record a steady normal reference baseline (e.g., quiet ambient or normal fan hum) to track amplitude, frequency, and band percentage deviations.");

    private final DefaultTableModel baselineTableModel = new DefaultTableModel(
            new Object[]{"Name", "Mode", "Frames", "RMS", "Peak", "Hz", "Stab", "Class", "Created"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable baselineTable = DashboardUiHelper.createDarkTable(baselineTableModel);
    private final SimpleDateFormat dtFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    private boolean programmaticComboUpdate = false;
    private String lastListSignature = "";
    private String lastCompSignature = "";

    public BaselineComparisonPanel(
            BiConsumer<String, String> recordHandler,
            Consumer<String> selectBaselineHandler) {
        super(new BorderLayout(10, 10));
        this.recordHandler = recordHandler;
        this.selectBaselineHandler = selectBaselineHandler;
        setBackground(Theme.BG_CARD);
        buildUi();
        applyZoom();
    }

    private void buildUi() {
        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        topRow.setOpaque(false);
        activeLbl.setForeground(Theme.TEXT_SECONDARY);
        topRow.add(recordButton);
        topRow.add(activeLbl);
        topRow.add(baselineCombo);
        topRow.add(shiftBadge);
        topRow.add(guardBadge);
        add(topRow, BorderLayout.NORTH);

        JPanel centerGrid = new JPanel(new GridLayout(1, 2, 10, 10));
        centerGrid.setOpaque(false);
        centerGrid.add(DashboardUiHelper.createDarkScroll(comparisonArea));
        centerGrid.add(DashboardUiHelper.createDarkScroll(baselineTable));
        add(centerGrid, BorderLayout.CENTER);

        recordButton.addActionListener(e -> promptRecordBaseline());
        baselineCombo.addActionListener(e -> {
            if (programmaticComboUpdate) {
                return;
            }
            BaselineItem item = (BaselineItem) baselineCombo.getSelectedItem();
            if (item != null && item.profileId != null) {
                selectBaselineHandler.accept(item.profileId);
            }
        });
    }

    private void promptRecordBaseline() {
        JTextField nameField = new JTextField("Normal Reference " + dtFmt.format(new Date()), 24);
        JTextField notesField = new JTextField("Steady normal operating condition", 24);
        JPanel form = new JPanel(new GridLayout(4, 1, 4, 4));
        form.add(new JLabel("Baseline Profile Name:"));
        form.add(nameField);
        form.add(new JLabel("Notes (environment / sensor setup):"));
        form.add(notesField);
        int res = JOptionPane.showConfirmDialog(
                this, form, "Record Reference Baseline", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (res == JOptionPane.OK_OPTION) {
            String name = nameField.getText().trim();
            if (name.isEmpty()) {
                name = "Baseline " + dtFmt.format(new Date());
            }
            recordHandler.accept(name, notesField.getText().trim());
        }
    }

    public void updateState(List<BaselineProfile> profiles, BaselineComparison comparison) {
        updateState(profiles, comparison, null);
    }

    public void updateState(List<BaselineProfile> profiles, BaselineComparison comparison, SystemStatusSnapshot st) {
        if (st != null) {
            if (st.isBaselineFrozen()) {
                guardBadge.setStatus(
                        "GUARD: FROZEN (Blocked " + st.getPoisoningBlockedCount() + ")",
                        Theme.STATUS_WARN);
            } else {
                guardBadge.setStatus(
                        "GUARD: SAFE (Blocked " + st.getPoisoningBlockedCount()
                                + " | Suppr " + st.getSuppressedTransientCount() + ")",
                        Theme.STATUS_OK);
            }
        }
        if (profiles != null) {
            StringBuilder sig = new StringBuilder();
            for (BaselineProfile p : profiles) {
                sig.append(p.getProfileId()).append(':').append(p.getFrameCount()).append(';');
            }
            String currentSig = sig.toString();
            if (!currentSig.equals(lastListSignature)) {
                lastListSignature = currentSig;
                String activeId = comparison != null ? comparison.getProfileId() : null;
                programmaticComboUpdate = true;
                try {
                    DefaultComboBoxModel<BaselineItem> model = new DefaultComboBoxModel<>();
                    BaselineItem selected = null;
                    for (BaselineProfile p : profiles) {
                        BaselineItem item = new BaselineItem(p.getProfileId(),
                                p.getProfileName() + " (" + p.getPipelineType() + ")");
                        model.addElement(item);
                        if (p.getProfileId().equals(activeId)) {
                            selected = item;
                        }
                    }
                    baselineCombo.setModel(model);
                    if (selected != null) {
                        baselineCombo.setSelectedItem(selected);
                    }
                } finally {
                    programmaticComboUpdate = false;
                }

                baselineTableModel.setRowCount(0);
                for (BaselineProfile p : profiles) {
                    baselineTableModel.addRow(new Object[]{
                            p.getProfileName(),
                            p.getPipelineType().name(),
                            p.getFrameCount(),
                            String.format("%.4f", p.getMeanRms()),
                            String.format("%.4f", p.getMeanPeak()),
                            String.format("%.1f", p.getMeanDomFreqHz()),
                            String.format("%.1f", p.getStabilityScore()),
                            p.getDominantLabel(),
                            dtFmt.format(new Date(p.getCreatedAtMillis()))
                    });
                }
            }
        }

        if (comparison == null) {
            if (!"NONE".equals(lastCompSignature)) {
                lastCompSignature = "NONE";
                shiftBadge.setStatus("SHIFT: NO ACTIVE BASELINE", Theme.TEXT_SECONDARY);
                DashboardUiHelper.setTextIfChanged(comparisonArea,
                        "No active baseline selected. Click '+ Record Current Window as Baseline' during normal operation.");
            }
            return;
        }

        String compSig = comparison.getProfileId() + ":" + comparison.getShiftLevel() + ":"
                + String.format("%.2f:%.2f", comparison.getOverallShiftScore(), comparison.getRmsDeviationPct());
        if (!compSig.equals(lastCompSignature)) {
            lastCompSignature = compSig;
            String level = comparison.getShiftLevel();
            java.awt.Color badgeColor = "SIGNIFICANT_SHIFT".equals(level)
                    ? Theme.STATUS_ERR
                    : ("MODERATE_SHIFT".equals(level) ? Theme.STATUS_WARN : Theme.STATUS_OK);
            shiftBadge.setStatus("SHIFT: " + level + String.format(" (%.1f)", comparison.getOverallShiftScore()), badgeColor);

            String text = String.format(
                    "Baseline: %s (%ds comparison window)%n"
                            + "Status: %s (Overall Shift Score: %.1f, Pattern Changed: %s)%n%n"
                            + "RMS Deviation:      %+.1f%%%n"
                            + "Peak Deviation:     %+.1f%%%n"
                            + "Dom Freq Deviation: %+.1f%%%n"
                            + "Centroid Deviation: %+.1f%%%n"
                            + "Low/High Band Diff: %+.1f%% / %+.1f%%%n"
                            + "Stability Change:   %+.1f pts%n%n"
                            + "Assessment: %s",
                    comparison.getProfileName(),
                    comparison.getComparedWindowSeconds(),
                    level,
                    comparison.getOverallShiftScore(),
                    comparison.isPatternChanged() ? "YES" : "NO",
                    comparison.getRmsDeviationPct(),
                    comparison.getPeakDeviationPct(),
                    comparison.getDomFreqDeviationPct(),
                    comparison.getCentroidDeviationPct(),
                    comparison.getLowBandDeltaPct(),
                    comparison.getHighBandDeltaPct(),
                    comparison.getStabilityDelta(),
                    comparison.getSummary());
            DashboardUiHelper.setTextIfChanged(comparisonArea, text);
        }
    }

    public void applyZoom() {
        int pad = Theme.scaled(10);
        setBorder(BorderFactory.createEmptyBorder(pad, pad, pad, pad));
        DashboardUiHelper.styleButton(recordButton, Theme.ACCENT_TEAL, 14);
        activeLbl.setFont(Theme.fontUiBold());
        DashboardUiHelper.styleCombo(baselineCombo, 280);
        shiftBadge.applyZoom();
        guardBadge.applyZoom();
        comparisonArea.setFont(Theme.fontMono());
        DashboardUiHelper.styleTable(baselineTable);
        baselineTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = {145, 78, 64, 78, 78, 72, 64, 145, 130};
        for (int i = 0; i < widths.length && i < baselineTable.getColumnModel().getColumnCount(); i++) {
            baselineTable.getColumnModel().getColumn(i).setPreferredWidth(Theme.scaled(widths[i]));
        }
    }

    private record BaselineItem(String profileId, String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}
