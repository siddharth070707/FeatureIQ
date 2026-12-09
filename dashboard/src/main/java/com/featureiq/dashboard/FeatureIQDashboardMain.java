package com.featureiq.dashboard;

import com.featureiq.model.OperatingMode;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.io.File;

/**
 * Entry point for the FeatureIQ dark-themed Java Swing Dashboard.
 * Configures Ubuntu HiDPI font/UI scaling before Swing initialization and supports
 * {@code --zoom=100|125|150|175|200} plus optional screenshot capture flags.
 */
public class FeatureIQDashboardMain {

    public static void main(String[] args) {
        HiDpiSupport.configureUbuntuHiDpiProperties();

        String rmiHost = System.getenv().getOrDefault("FEATUREIQ_RMI_HOST", "localhost");
        int rmiPort = Integer.parseInt(System.getenv().getOrDefault("FEATUREIQ_RMI_PORT", "1099"));

        String captureMode = null;
        String captureOut = null;
        Double requestedZoom = null;
        int captureTab = 0;
        boolean captureBaseline = false;
        boolean captureReport = false;

        for (String arg : args) {
            if (arg.startsWith("--capture-mode=")) {
                captureMode = arg.substring("--capture-mode=".length());
            } else if (arg.startsWith("--capture-out=")) {
                captureOut = arg.substring("--capture-out=".length());
            } else if (arg.startsWith("--zoom=")) {
                String val = arg.substring("--zoom=".length()).replace("%", "").trim();
                requestedZoom = Math.max(1.0, Math.min(2.0, Double.parseDouble(val) / 100.0));
            } else if (arg.startsWith("--capture-tab=")) {
                captureTab = Integer.parseInt(arg.substring("--capture-tab=".length()).trim());
            } else if ("--capture-baseline".equals(arg)) {
                captureBaseline = true;
            } else if ("--capture-report".equals(arg)) {
                captureReport = true;
            }
        }

        final String finalCaptureMode = captureMode;
        final String finalCaptureOut = captureOut;
        final int finalCaptureTab = captureTab;
        final boolean finalCaptureBaseline = captureBaseline;
        final boolean finalCaptureReport = captureReport;
        final double initialZoom = requestedZoom != null ? requestedZoom : HiDpiSupport.detectDefaultDashboardZoom();

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignored) {
            }

            FeatureIQDashboardFrame frame = new FeatureIQDashboardFrame(rmiHost, rmiPort, initialZoom);
            frame.setVisible(true);

            Runtime.getRuntime().addShutdownHook(new Thread(frame::shutdown));

            if (finalCaptureMode != null && finalCaptureOut != null) {
                Timer waitReady = new Timer(200, null);
                waitReady.addActionListener(evt -> {
                    if (frame.getService() == null) {
                        return;
                    }
                    ((Timer) evt.getSource()).stop();
                    OperatingMode mode = "SEISMIC".equalsIgnoreCase(finalCaptureMode)
                            ? OperatingMode.RECORDED_SEISMIC_ANALYSIS
                            : OperatingMode.RECORDED_ACOUSTIC_REPLAY;
                    String match = "SEISMIC".equalsIgnoreCase(finalCaptureMode)
                            ? "surface"
                            : ("MIMII".equalsIgnoreCase(finalCaptureMode) ? "MIMII_fan_abnormal" : "TONAL_ALARM");
                    frame.selectBottomTab(finalCaptureTab);
                    frame.selectModeAndDataset(mode, match);
                    frame.startAcquisitionAsync();

                    Timer snapTimer = new Timer(2200, snapEvt -> {
                        ((Timer) snapEvt.getSource()).stop();
                        new Thread(() -> {
                            try {
                                if (finalCaptureBaseline) {
                                    frame.getService().recordBaseline(
                                            "Normal_Reference", "Captured reference profile during automated demo check");
                                }
                                if (finalCaptureReport) {
                                    frame.getService().generateAnalysisReportNow();
                                }
                                if (finalCaptureBaseline || finalCaptureReport) {
                                    Thread.sleep(1500);
                                }
                            } catch (Exception ex) {
                                ex.printStackTrace();
                            }
                            SwingUtilities.invokeLater(() -> {
                                try {
                                    frame.captureScreenshot(new File(finalCaptureOut));
                                } catch (Exception ex) {
                                    ex.printStackTrace();
                                } finally {
                                    frame.stopAcquisitionAsync();
                                    frame.shutdown();
                                    frame.dispose();
                                    System.exit(0);
                                }
                            });
                        }, "CaptureHook").start();
                    });
                    snapTimer.setRepeats(false);
                    snapTimer.start();
                });
                waitReady.start();
            }
        });
    }
}
