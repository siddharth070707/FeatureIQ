package com.featureiq.dashboard;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;

/**
 * Shared Ubuntu HiDPI setup and zoom-aware component styling helpers used across
 * the main FeatureIQ Dashboard and the Faculty Demonstration Launcher.
 */
public final class HiDpiSupport {

    public static final String[] ZOOM_OPTIONS = {"100%", "125%", "150%", "175%", "200%"};

    private HiDpiSupport() {
    }

    public static void configureUbuntuHiDpiProperties() {
        if (System.getProperty("awt.useSystemAAFontSettings") == null) {
            System.setProperty("awt.useSystemAAFontSettings", "on");
        }
        if (System.getProperty("swing.aatext") == null) {
            System.setProperty("swing.aatext", "true");
        }
        if (System.getProperty("sun.java2d.uiScale.enabled") == null) {
            System.setProperty("sun.java2d.uiScale.enabled", "true");
        }
        if (System.getProperty("sun.java2d.uiScale") == null) {
            String envScale = System.getenv("FEATUREIQ_UI_SCALE");
            if (envScale == null || envScale.isBlank()) {
                envScale = System.getenv("GDK_SCALE");
            }
            if (envScale != null && !envScale.isBlank()) {
                System.setProperty("sun.java2d.uiScale", envScale.trim());
            }
        }
    }

    public static double detectDefaultDashboardZoom() {
        try {
            var gd = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
            double java2dScale = gd.getDefaultConfiguration().getDefaultTransform().getScaleX();
            int width = gd.getDisplayMode().getWidth();
            if (java2dScale <= 1.05 && width >= 2560) {
                return 1.25;
            }
        } catch (Exception ignored) {
        }
        return 1.0;
    }

    public static void styleZoomCombo(JComboBox<?> combo, int baseWidth) {
        combo.setBackground(Theme.BG_ELEVATED);
        combo.setForeground(Theme.TEXT_PRIMARY);
        combo.setFont(Theme.fontUi());
        combo.setPreferredSize(new Dimension(Theme.scaled(baseWidth), Theme.scaled(40)));
        combo.setMinimumSize(new Dimension(Theme.scaled(90), Theme.scaled(38)));
        combo.setRenderer(new DefaultListCellRenderer() {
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
        });
    }

    public static void styleActionButton(JButton btn, Color accent, int fontSizeBasePx, int vPadBase, int hPadBase) {
        btn.setBackground(Theme.BG_ELEVATED);
        btn.setForeground(accent);
        btn.setFont(Theme.FONT_UI_BOLD.deriveFont((float) Theme.scaled(fontSizeBasePx)));
        btn.setFocusPainted(false);
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(accent, Math.max(1, Theme.scaled(1))),
                BorderFactory.createEmptyBorder(
                        Theme.scaled(vPadBase), Theme.scaled(hPadBase),
                        Theme.scaled(vPadBase), Theme.scaled(hPadBase))
        ));
    }
}
