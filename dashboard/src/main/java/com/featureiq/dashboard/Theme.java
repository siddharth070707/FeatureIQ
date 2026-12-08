package com.featureiq.dashboard;

import java.awt.Color;
import java.awt.Font;

/**
 * Modern dark-theme color palette and zoom-scalable typography constants
 * for the FeatureIQ Swing Dashboard.
 */
public final class Theme {

    public static final Color BG_WINDOW = new Color(0x0F, 0x14, 0x1B);
    public static final Color BG_CARD = new Color(0x18, 0x20, 0x2B);
    public static final Color BG_ELEVATED = new Color(0x1E, 0x28, 0x36);
    public static final Color BORDER = new Color(0x2B, 0x37, 0x48);

    public static final Color TEXT_PRIMARY = new Color(0xE6, 0xED, 0xF3);
    public static final Color TEXT_SECONDARY = new Color(0x94, 0xA3, 0xB8);

    public static final Color ACCENT_TEAL = new Color(0x00, 0xD1, 0xB2);
    public static final Color ACCENT_BLUE = new Color(0x38, 0xBD, 0xF8);
    public static final Color ACCENT_PURPLE = new Color(0xA7, 0x8B, 0xFA);

    public static final Color STATUS_OK = new Color(0x10, 0xB9, 0x81);
    public static final Color STATUS_WARN = new Color(0xF5, 0x9E, 0x0B);
    public static final Color STATUS_ERR = new Color(0xEF, 0x44, 0x44);

    // Base 100% typography sizes aligned with readability requirements:
    // - Default UI/Mono text: 15 px (14-16 px)
    // - Section headings: 19 px (18-20 px)
    // - Metric KPI values: 28 px (26-32 px)
    public static final int BASE_TITLE_PX = 26;
    public static final int BASE_HEADING_PX = 19;
    public static final int BASE_KPI_VALUE_PX = 28;
    public static final int BASE_BODY_PX = 15;
    public static final int BASE_SUBTITLE_PX = 14;

    private static volatile double zoomScale = 1.0;

    public static final Font FONT_TITLE = new Font("SansSerif", Font.BOLD, BASE_TITLE_PX);
    public static final Font FONT_SUBTITLE = new Font("SansSerif", Font.PLAIN, BASE_SUBTITLE_PX);
    public static final Font FONT_CARD_HEADER = new Font("SansSerif", Font.BOLD, BASE_HEADING_PX);
    public static final Font FONT_KPI_VALUE = new Font("Monospaced", Font.BOLD, BASE_KPI_VALUE_PX);
    public static final Font FONT_MONO = new Font("Monospaced", Font.PLAIN, BASE_BODY_PX);
    public static final Font FONT_MONO_BOLD = new Font("Monospaced", Font.BOLD, BASE_BODY_PX);
    public static final Font FONT_UI = new Font("SansSerif", Font.PLAIN, BASE_BODY_PX);
    public static final Font FONT_UI_BOLD = new Font("SansSerif", Font.BOLD, BASE_BODY_PX);

    private Theme() {
    }

    public static double getZoomScale() {
        return zoomScale;
    }

    public static void setZoomScale(double scale) {
        zoomScale = Math.max(1.0, Math.min(2.0, scale));
    }

    public static int scaled(int basePx) {
        return Math.max(1, (int) Math.round(basePx * zoomScale));
    }

    public static Font fontTitle() {
        return FONT_TITLE.deriveFont((float) scaled(BASE_TITLE_PX));
    }

    public static Font fontHeading() {
        return FONT_CARD_HEADER.deriveFont((float) scaled(BASE_HEADING_PX));
    }

    public static Font fontKpiValue() {
        return FONT_KPI_VALUE.deriveFont((float) scaled(BASE_KPI_VALUE_PX));
    }

    public static Font fontSubtitle() {
        return FONT_SUBTITLE.deriveFont((float) scaled(BASE_SUBTITLE_PX));
    }

    public static Font fontUi() {
        return FONT_UI.deriveFont((float) scaled(BASE_BODY_PX));
    }

    public static Font fontUiBold() {
        return FONT_UI_BOLD.deriveFont((float) scaled(BASE_BODY_PX));
    }

    public static Font fontMono() {
        return FONT_MONO.deriveFont((float) scaled(BASE_BODY_PX));
    }

    public static Font fontMonoBold() {
        return FONT_MONO_BOLD.deriveFont((float) scaled(BASE_BODY_PX));
    }
}
