package com.featureiq.dashboard;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * Rounded pill status indicator badge for ESP32, RMI, and Database connectivity.
 * Scales cleanly with the active UI zoom factor.
 */
public class StatusBadge extends JLabel {

    private Color indicatorColor = Theme.STATUS_WARN;

    public StatusBadge(String initialText) {
        super("●  " + initialText);
        setOpaque(false);
        setForeground(Theme.TEXT_PRIMARY);
        applyZoom();
    }

    public void applyZoom() {
        setFont(Theme.fontUiBold());
        int vPad = Theme.scaled(7);
        int hPad = Theme.scaled(16);
        setBorder(BorderFactory.createEmptyBorder(vPad, hPad, vPad, hPad));
        revalidate();
        repaint();
    }

    public void setStatus(String text, Color color) {
        String formatted = "●  " + text;
        boolean textChanged = !formatted.equals(getText());
        boolean colorChanged = !color.equals(this.indicatorColor);
        if (!textChanged && !colorChanged) {
            return;
        }
        if (textChanged) {
            int oldLen = getText() == null ? 0 : getText().length();
            setText(formatted);
            if (Math.abs(formatted.length() - oldLen) > 2) {
                revalidate();
            }
        }
        this.indicatorColor = color;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int arc = Theme.scaled(18);
        float strokeW = (float) Math.max(1.5, 1.8 * Theme.getZoomScale());
        g2.setColor(Theme.BG_ELEVATED);
        g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
        g2.setColor(indicatorColor);
        g2.setStroke(new BasicStroke(strokeW));
        g2.drawRoundRect(1, 1, getWidth() - 2, getHeight() - 2, arc, arc);
        g2.dispose();
        super.paintComponent(g);
    }
}
