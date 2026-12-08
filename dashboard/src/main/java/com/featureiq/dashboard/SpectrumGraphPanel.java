package com.featureiq.dashboard;

import com.featureiq.model.FrequencySpectrum;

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
 * High-contrast dark-themed FFT frequency spectrum panel with dominant peak annotation
 * and zoom-responsive typography.
 */
public class SpectrumGraphPanel extends JPanel {

    private FrequencySpectrum spectrum;

    public SpectrumGraphPanel() {
        setBackground(Theme.BG_CARD);
        applyZoom();
    }

    public void applyZoom() {
        setPreferredSize(new Dimension(Theme.scaled(640), Theme.scaled(190)));
        setMinimumSize(new Dimension(Theme.scaled(360), Theme.scaled(145)));
        revalidate();
        repaint();
    }

    public void updateSpectrum(FrequencySpectrum spectrum) {
        this.spectrum = spectrum;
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
        int padL = Math.max(Theme.scaled(64), monoFm.stringWidth("0.000") + Theme.scaled(16));
        int padR = marginX;
        int titleBaseline = Theme.scaled(10) + hdrFm.getAscent();
        int padT = titleBaseline + hdrFm.getDescent() + Theme.scaled(10);
        int padB = monoFm.getHeight() + Theme.scaled(12);
        int plotW = Math.max(10, w - padL - padR);
        int plotH = Math.max(10, h - padT - padB);

        String headerText = "FFT FREQUENCY SPECTRUM";
        g2.setColor(Theme.TEXT_PRIMARY);
        g2.setFont(hdrFont);
        g2.drawString(headerText, marginX, titleBaseline);

        g2.setColor(Theme.BG_WINDOW);
        g2.fillRect(padL, padT, plotW, plotH);
        g2.setColor(Theme.BORDER);
        g2.drawRect(padL, padT, plotW, plotH);

        if (spectrum == null || spectrum.getMagnitudes().length < 2) {
            g2.setColor(Theme.TEXT_SECONDARY);
            g2.setFont(monoFont);
            g2.drawString("No FFT spectrum computed yet", padL + Theme.scaled(18), padT + plotH / 2);
            g2.dispose();
            return;
        }

        double[] freqs = spectrum.getFrequenciesHz();
        double[] mags = spectrum.getMagnitudes();
        double nyquist = spectrum.getSampleRateHz() * 0.5;

        int subX = marginX + hdrFm.stringWidth(headerText) + Theme.scaled(16);
        int availSubW = w - subX - marginX;
        if (availSubW > Theme.scaled(80)) {
            g2.setColor(Theme.ACCENT_BLUE);
            g2.setFont(monoFont);
            String stats = String.format("Dom: %.1f Hz | Centroid: %.1f Hz | Fs: %.0f Hz",
                    spectrum.getDominantFrequencyHz(),
                    spectrum.getSpectralCentroidHz(),
                    spectrum.getSampleRateHz());
            g2.drawString(ellipsize(stats, monoFm, availSubW), subX, titleBaseline);
        }

        double maxMag = 0.05;
        for (int i = 1; i < mags.length; i++) {
            if (mags[i] > maxMag) {
                maxMag = mags[i];
            }
        }
        maxMag *= 1.12;

        g2.setFont(monoFont);
        for (int t = 0; t <= 4; t++) {
            int gx = padL + (t * plotW) / 4;
            g2.setColor(new Color(0x25, 0x31, 0x42));
            g2.drawLine(gx, padT, gx, padT + plotH);
            g2.setColor(Theme.TEXT_SECONDARY);
            double fTick = (t * nyquist) / 4.0;
            String tickStr = String.format("%.0fHz", fTick);
            int tw = monoFm.stringWidth(tickStr);
            int tx = Math.max(padL, Math.min(padL + plotW - tw, gx - tw / 2));
            g2.drawString(tickStr, tx, padT + plotH + monoFm.getAscent() + Theme.scaled(4));
        }

        g2.setColor(Theme.TEXT_SECONDARY);
        int labelX = Theme.scaled(8);
        g2.drawString(String.format("%.2f", maxMag), labelX, padT + monoFm.getAscent());
        g2.drawString("0.00", labelX, padT + plotH);

        Path2D area = new Path2D.Double();
        Path2D line = new Path2D.Double();
        int n = mags.length;
        int bottomY = padT + plotH;
        area.moveTo(padL, bottomY);

        for (int i = 1; i < n; i++) {
            double x = padL + (freqs[i] / nyquist) * plotW;
            double y = bottomY - (mags[i] / maxMag) * (plotH - 6);
            if (i == 1) {
                line.moveTo(x, y);
            } else {
                line.lineTo(x, y);
            }
            area.lineTo(x, y);
        }
        area.lineTo(padL + plotW, bottomY);
        area.closePath();

        g2.setColor(new Color(0x38, 0xBD, 0xF8, 45));
        g2.fill(area);
        g2.setColor(Theme.ACCENT_BLUE);
        g2.setStroke(new BasicStroke((float) Math.max(1.6, 1.8 * Theme.getZoomScale())));
        g2.draw(line);

        double domX = padL + (spectrum.getDominantFrequencyHz() / nyquist) * plotW;
        double domY = bottomY - (spectrum.getDominantMagnitude() / maxMag) * (plotH - 6);
        int dotSize = Theme.scaled(9);
        g2.setColor(Theme.STATUS_WARN);
        g2.fillOval((int) domX - dotSize / 2, (int) domY - dotSize / 2, dotSize, dotSize);
        String peakLbl = String.format("%.1f Hz", spectrum.getDominantFrequencyHz());
        int peakLblW = monoFm.stringWidth(peakLbl);
        int peakX = Math.min(padL + plotW - peakLblW - Theme.scaled(6), (int) domX + Theme.scaled(8));
        int peakY = Math.max(padT + monoFm.getAscent() + Theme.scaled(2), (int) domY - Theme.scaled(4));
        g2.drawString(peakLbl, peakX, peakY);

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
