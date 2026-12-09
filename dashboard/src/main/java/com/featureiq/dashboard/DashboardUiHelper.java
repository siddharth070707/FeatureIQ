package com.featureiq.dashboard;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.border.Border;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;

/**
 * Shared dark-theme UI styling helpers with HiDPI zoom support for FeatureIQ dashboard panels.
 */
public final class DashboardUiHelper {

    private DashboardUiHelper() {
    }

    public static JTable createDarkTable(DefaultTableModel model) {
        JTable table = new JTable(model);
        table.setBackground(Theme.BG_WINDOW);
        table.setForeground(Theme.TEXT_PRIMARY);
        table.setGridColor(Theme.BORDER);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.setDefaultRenderer(Object.class, new PaddedDarkCellRenderer());
        return table;
    }

    public static JScrollPane createDarkScroll(JComponent comp) {
        JScrollPane scroll = new JScrollPane(comp);
        scroll.getViewport().setBackground(Theme.BG_WINDOW);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        return scroll;
    }

    public static JTextArea createWrappingReadOnlyArea(String initialText) {
        JTextArea area = new JTextArea(initialText);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBackground(Theme.BG_WINDOW);
        area.setForeground(Theme.TEXT_PRIMARY);
        area.setCaretColor(Theme.ACCENT_TEAL);
        area.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        return area;
    }

    public static void styleButton(JButton btn, Color accent, int hPadBase) {
        btn.setBackground(Theme.BG_ELEVATED);
        btn.setForeground(accent);
        btn.setFont(Theme.fontUiBold());
        btn.setFocusPainted(false);
        int vPad = Theme.scaled(7);
        int hPad = Theme.scaled(hPadBase);
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(accent, Math.max(1, Theme.scaled(1))),
                BorderFactory.createEmptyBorder(vPad, hPad, vPad, hPad)
        ));
    }

    public static void styleCombo(JComboBox<?> combo, int baseWidth) {
        combo.setBackground(Theme.BG_ELEVATED);
        combo.setForeground(Theme.TEXT_PRIMARY);
        combo.setFont(Theme.fontUi());
        combo.setPreferredSize(new Dimension(Theme.scaled(baseWidth), Theme.scaled(40)));
        combo.setMinimumSize(new Dimension(Theme.scaled(120), Theme.scaled(38)));
        combo.setRenderer(new PaddedComboRenderer());
    }

    public static void styleTable(JTable table) {
        table.setFont(Theme.fontMono());
        table.setRowHeight(Theme.scaled(30));
        table.setIntercellSpacing(new Dimension(Theme.scaled(10), Theme.scaled(4)));
        JTableHeader hdr = table.getTableHeader();
        hdr.setBackground(Theme.BG_ELEVATED);
        hdr.setForeground(Theme.TEXT_PRIMARY);
        hdr.setFont(Theme.fontUiBold());
        hdr.setPreferredSize(new Dimension(hdr.getPreferredSize().width, Theme.scaled(36)));
    }

    public static void setTextIfChanged(JTextArea area, String text) {
        String target = text == null ? "" : text;
        if (!target.equals(area.getText())) {
            area.setText(target);
            area.setCaretPosition(0);
        }
    }

    public static final class PaddedComboRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            JLabel lbl = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            lbl.setFont(Theme.fontUi());
            lbl.setBorder(BorderFactory.createEmptyBorder(
                    Theme.scaled(5), Theme.scaled(10), Theme.scaled(5), Theme.scaled(10)));
            lbl.setBackground(isSelected ? Theme.ACCENT_BLUE.darker().darker() : Theme.BG_ELEVATED);
            lbl.setForeground(Theme.TEXT_PRIMARY);
            return lbl;
        }
    }

    public static final class PaddedDarkCellRenderer extends DefaultTableCellRenderer {
        private static final Color ALT_ROW = new Color(0x13, 0x1A, 0x24);
        private double cachedScale = -1.0;
        private Border cachedBorder;
        private Font cachedFont;

        @Override
        public Component getTableCellRendererComponent(
                JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            JLabel lbl = (JLabel) super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            double scale = Theme.getZoomScale();
            if (scale != cachedScale || cachedBorder == null) {
                cachedScale = scale;
                cachedBorder = BorderFactory.createEmptyBorder(
                        Theme.scaled(4), Theme.scaled(10), Theme.scaled(4), Theme.scaled(10));
                cachedFont = Theme.fontMono();
            }
            lbl.setFont(cachedFont);
            lbl.setBorder(cachedBorder);
            if (isSelected) {
                lbl.setBackground(Theme.BG_ELEVATED);
                lbl.setForeground(Theme.ACCENT_TEAL);
            } else {
                lbl.setBackground(row % 2 == 0 ? Theme.BG_WINDOW : ALT_ROW);
                lbl.setForeground(Theme.TEXT_PRIMARY);
            }
            if (value != null) {
                String text = value.toString();
                if ("CRITICAL".equals(text) || "SIGNIFICANT_SHIFT".equals(text)) {
                    lbl.setForeground(Theme.STATUS_ERR);
                } else if ("HIGH".equals(text) || "MODERATE_SHIFT".equals(text)) {
                    lbl.setForeground(Theme.STATUS_WARN);
                }
            }
            return lbl;
        }
    }
}
