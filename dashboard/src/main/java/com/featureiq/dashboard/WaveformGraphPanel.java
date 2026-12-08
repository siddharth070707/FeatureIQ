package com.featureiq.dashboard;

import com.featureiq.model.DataOrigin;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/**
 * High-contrast dark-themed live time-domain waveform graph with zoom-responsive typography.
 */
public class WaveformGraphPanel extends JPanel {

    private double[] samples = new double[0];
    private String subtitle = "Awaiting waveform frames...";
    private DataOrigin origin = DataOrigin.RECORDED_DATASET;

    public WaveformGraphPanel() {
        setBackground(Theme.BG_CARD);
        applyZoom();
    }

    public void applyZoom() {
        setPreferredSize(new Dimension(Theme.scaled(640), Theme.scaled(190)));
        setMinimumSize(new Dimension(Theme.scaled(360), Theme.scaled(145)));
        revalidate();
        repaint();
    }

    public void updateWaveform(double[] newSamples, String subtitle, DataOrigin origin) {
        this.samples = newSamples == null ? new double[0] : newSamples;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.origin = origin;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        Font hdrFont = Theme.fontHeading();
        Font monoFont = Theme.fontMono();
        FontMetrics hdrFm = g2.getFontMetrics(hdrFont);
        FontMetrics monoFm = g2.getFontMetrics(monoFont);

        int w = getWidth();
        int h = getHeight();
        int marginX = Theme.scaled(16);
        int padL = Math.max(Theme.scaled(64), monoFm.stringWidth("-1.50") + Theme.scaled(16));
        int padR = marginX;
        int titleBaseline = Theme.scaled(10) + hdrFm.getAscent();
        int padT = titleBaseline + hdrFm.getDescent() + Theme.scaled(10);
        int padB = Theme.scaled(22);
        int plotW = Math.max(10, w - padL - padR);
        int plotH = Math.max(10, h - padT - padB);

        // Section Header + non-overlapping source tag
        String headerText = "TIME-DOMAIN WAVEFORM";
        g2.setColor(Theme.TEXT_PRIMARY);
        g2.setFont(hdrFont);
        g2.drawString(headerText, marginX, titleBaseline);

        int subX = marginX + hdrFm.stringWidth(headerText) + Theme.scaled(16);
        String tag = origin != null ? origin.name() : "IDLE";
        String fullSub = "[" + tag + "] " + subtitle;
        int availSubW = w - subX - marginX;
        if (availSubW > Theme.scaled(80)) {
            g2.setColor(Theme.ACCENT_TEAL);
            g2.setFont(monoFont);
            g2.drawString(ellipsize(fullSub, monoFm, availSubW), subX, titleBaseline);
        }

        // Plot grid
        g2.setColor(Theme.BG_WINDOW);
        g2.fillRect(padL, padT, plotW, plotH);
        g2.setColor(Theme.BORDER);
        g2.drawRect(padL, padT, plotW, plotH);

        int midY = padT + plotH / 2;
        g2.setColor(new Color(0x28, 0x35, 0x48));
        g2.drawLine(padL, midY, padL + plotW, midY);
        g2.drawLine(padL, padT + plotH / 4, padL + plotW, padT + plotH / 4);
        g2.drawLine(padL, padT + (3 * plotH) / 4, padL + plotW, padT + (3 * plotH) / 4);

        double maxAbs = 0.25;
        for (double s : samples) {
            double a = Math.abs(s);
            if (a > maxAbs) {
                maxAbs = a;
            }
        }
        maxAbs = Math.min(1.5, maxAbs * 1.15);

        g2.setColor(Theme.TEXT_SECONDARY);
        g2.setFont(monoFont);
        int labelX = Theme.scaled(8);
        g2.drawString(String.format("+%.2f", maxAbs), labelX, padT + monoFm.getAscent());
        g2.drawString(" 0.00", labelX, midY + monoFm.getAscent() / 2 - 2);
        g2.drawString(String.format("-%.2f", maxAbs), labelX, padT + plotH - 2);

        if (samples.length >= 2) {
            Path2D path = new Path2D.Double();
            int n = samples.length;
            for (int i = 0; i < n; i++) {
                double x = padL + ((double) i / (n - 1)) * plotW;
                double normY = samples[i] / maxAbs;
                double y = midY - normY * (plotH * 0.48);
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            g2.setColor(Theme.ACCENT_TEAL);
            g2.setStroke(new BasicStroke((float) Math.max(1.6, 1.8 * Theme.getZoomScale())));
            g2.draw(path);
        } else {
            g2.setColor(Theme.TEXT_SECONDARY);
            g2.drawString("Start acquisition or replay to render live waveform samples",
                    padL + Theme.scaled(18), midY - Theme.scaled(6));
        }

        g2.dispose();
    }

    private static String ellipsize(String text, FontMetrics fm, int maxWidth) {
        if (fm.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        int limit = Math.max(0, maxWidth - fm.stringWidth(ellipsis));
        int end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end)) > limit) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }
}
