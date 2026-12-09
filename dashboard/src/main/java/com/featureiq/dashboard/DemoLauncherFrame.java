package com.featureiq.dashboard;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Dark-themed, HiDPI-aware FeatureIQ Faculty Demonstration Launcher with 10 curated demo actions,
 * live 100%–200% UI zoom (default 125%), high-contrast typography, and an integrated preview console.
 */
public class DemoLauncherFrame extends JFrame {

    private static final Color HIGH_CONTRAST_TEXT = new Color(0xF8, 0xFA, 0xFC);
    private static final Color HIGH_CONTRAST_SUBTITLE = new Color(0xCB, 0xD5, 0xE1);
    private static final Color CODE_BG = new Color(0x0B, 0x10, 0x16);
    private static final Color BTN_BG = new Color(0x18, 0x22, 0x30);

    private static final Color ACCENT_GREEN_BRIGHT = new Color(0x6E, 0xE7, 0xB7);
    private static final Color ACCENT_TEAL_BRIGHT = new Color(0x5E, 0xEA, 0xD4);
    private static final Color ACCENT_BLUE_BRIGHT = new Color(0x7D, 0xD3, 0xFC);
    private static final Color ACCENT_PURPLE_BRIGHT = new Color(0xDD, 0xD6, 0xFE);
    private static final Color ACCENT_AMBER_BRIGHT = new Color(0xFC, 0xD3, 0x4D);

    private static final int BASE_BUTTON_FONT_PX = 17; // 16-18 px base requirement
    private static final int BASE_CODE_FONT_PX = 16;   // Enlarged source code preview font

    private final Path projectRoot;
    private final JTextArea outputArea = new JTextArea();
    private final JLabel statusLabel = new JLabel("Ready for Faculty Demonstration");
    private final JLabel titleLabel = new JLabel("FeatureIQ — Faculty Demonstration Launcher");
    private final JLabel subtitleLabel = new JLabel(
            "One-click access to live dashboard, data structures, RMI, MySQL JDBC, ESP32 firmware, tests & docs");
    private final JLabel previewHdrLabel = new JLabel("DEMO CONSOLE & SOURCE PREVIEW");
    private final JLabel zoomLabel = new JLabel("UI Zoom:");

    private final JButton zoomOutButton = new JButton("−");
    private final JComboBox<String> zoomCombo = new JComboBox<>(HiDpiSupport.ZOOM_OPTIONS);
    private final JButton zoomInButton = new JButton("+");

    private final List<ButtonSpec> demoButtons = new ArrayList<>();
    private JPanel headerPanel;
    private JPanel rootWrap;
    private JPanel buttonsPanel;
    private JPanel rightPanel;
    private JScrollPane buttonsScroll;
    private JSplitPane splitPane;
    private boolean updatingZoomUi = false;

    public DemoLauncherFrame(Path projectRoot, double initialZoom) {
        super("FeatureIQ — Faculty Demonstration Launcher");
        this.projectRoot = projectRoot;
        Theme.setZoomScale(initialZoom);

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        getContentPane().setBackground(Theme.BG_WINDOW);
        setLayout(new BorderLayout());

        buildUi();
        syncZoomComboToCurrentScale();
        applyZoomStyling();
        sizeWindowToScreen();
        setLocationRelativeTo(null);
        installKeyboardZoomShortcuts();
    }

    private void sizeWindowToScreen() {
        GraphicsConfiguration gc = getGraphicsConfiguration();
        Rectangle bounds = gc != null ? gc.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        int maxW = Math.max(960, bounds.width - 64);
        int maxH = Math.max(680, bounds.height - 90);
        int prefW = Math.min(maxW, Math.max(1320, Theme.scaled(1460)));
        int prefH = Math.min(maxH, Math.max(820, Theme.scaled(920)));
        setPreferredSize(new Dimension(prefW, prefH));
        setMinimumSize(new Dimension(Math.min(960, maxW), Math.min(640, maxH)));
        pack();
    }

    private void buildUi() {
        rootWrap = new JPanel(new BorderLayout(12, 12));
        rootWrap.setBackground(Theme.BG_WINDOW);

        // Header with Title/Subtitle on left and Status + UI Zoom Controls on right
        headerPanel = new JPanel(new BorderLayout(14, 8));
        headerPanel.setBackground(Theme.BG_CARD);

        JPanel titles = new JPanel(new GridLayout(2, 1, 0, 4));
        titles.setOpaque(false);
        titleLabel.setForeground(ACCENT_TEAL_BRIGHT);
        subtitleLabel.setForeground(HIGH_CONTRAST_SUBTITLE);
        titles.add(titleLabel);
        titles.add(subtitleLabel);

        JPanel rightHeader = new JPanel(new GridLayout(2, 1, 0, 6));
        rightHeader.setOpaque(false);

        JPanel zoomPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        zoomPanel.setOpaque(false);
        zoomLabel.setForeground(HIGH_CONTRAST_SUBTITLE);
        zoomOutButton.setToolTipText("Zoom Out (Ctrl + -)");
        zoomInButton.setToolTipText("Zoom In (Ctrl + +)");
        zoomCombo.setToolTipText("UI Zoom (100% - 200%)");
        zoomPanel.add(zoomLabel);
        zoomPanel.add(zoomOutButton);
        zoomPanel.add(zoomCombo);
        zoomPanel.add(zoomInButton);

        statusLabel.setHorizontalAlignment(JLabel.RIGHT);
        statusLabel.setForeground(ACCENT_BLUE_BRIGHT);
        rightHeader.add(zoomPanel);
        rightHeader.add(statusLabel);

        headerPanel.add(titles, BorderLayout.CENTER);
        headerPanel.add(rightHeader, BorderLayout.EAST);
        rootWrap.add(headerPanel, BorderLayout.NORTH);

        buttonsPanel = new JPanel(new GridLayout(12, 1, 8, 6));
        buttonsPanel.setBackground(Theme.BG_CARD);

        addDemoButton("1.  Launch FeatureIQ Dashboard", ACCENT_GREEN_BRIGHT, this::option1LaunchDashboard);
        addDemoButton("2.  DSP, Analysis, Interpreter & Reports Code", ACCENT_TEAL_BRIGHT, this::option2OpenBackendInAntigravity);
        addDemoButton("3.  Circular Buffer, PriorityQueue, HashMap & Wi-Fi", ACCENT_BLUE_BRIGHT, this::option3OpenDataStructures);
        addDemoButton("4.  Java RMI Server & Dashboard Client Code", ACCENT_BLUE_BRIGHT, this::option4OpenRmiCode);
        addDemoButton("5.  MySQL Tables, Records & Saved Reports", ACCENT_PURPLE_BRIGHT, this::option5OpenMySqlTablesAndSchema);
        addDemoButton("6.  Java JDBC & Non-Destructive Migrations", ACCENT_BLUE_BRIGHT, this::option6OpenJdbc);
        addDemoButton("7.  ESP32 Firmware (Wi-Fi/USB) & Edge AI Model", ACCENT_AMBER_BRIGHT, this::option7OpenFirmware);
        addDemoButton("8.  Run Automated Tests (scripts/test.sh)", ACCENT_GREEN_BRIGHT, this::option8RunAutomatedTests);
        addDemoButton("9.  Docker Status, Compose & Networking Docs", ACCENT_BLUE_BRIGHT, this::option9DockerStatus);
        addDemoButton("10. Architecture, Circuit, RMI & ER Diagrams", ACCENT_PURPLE_BRIGHT, this::option10OpenDiagrams);
        addDemoButton("11. Documentation, Project Report & Viva Guide", HIGH_CONTRAST_TEXT, this::option11OpenDocs);
        addDemoButton("12. Genuine Dashboard Screenshots", ACCENT_TEAL_BRIGHT, this::option12OpenScreenshots);

        buttonsScroll = new JScrollPane(buttonsPanel);
        buttonsScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        buttonsScroll.getViewport().setBackground(Theme.BG_CARD);
        buttonsScroll.getVerticalScrollBar().setUnitIncrement(18);

        outputArea.setEditable(false);
        outputArea.setBackground(CODE_BG);
        outputArea.setForeground(HIGH_CONTRAST_TEXT);
        outputArea.setCaretColor(ACCENT_TEAL_BRIGHT);
        outputArea.setSelectionColor(Theme.ACCENT_BLUE.darker().darker());
        outputArea.setSelectedTextColor(HIGH_CONTRAST_TEXT);
        outputArea.setText("Welcome to the FeatureIQ Faculty Demonstration Launcher.\n"
                + "Project Root: " + projectRoot + "\n\n"
                + "Select any option (1–12) on the left to launch the dashboard, inspect DSP/Edge AI/Wi-Fi code,\n"
                + "query live MySQL tables & analysis reports, check Docker status, run tests, or view diagrams.\n");

        JScrollPane consoleScroll = new JScrollPane(outputArea);
        consoleScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        consoleScroll.getViewport().setBackground(CODE_BG);
        consoleScroll.getVerticalScrollBar().setUnitIncrement(20);
        consoleScroll.getHorizontalScrollBar().setUnitIncrement(20);

        rightPanel = new JPanel(new BorderLayout(8, 8));
        rightPanel.setBackground(Theme.BG_CARD);
        previewHdrLabel.setForeground(HIGH_CONTRAST_TEXT);
        rightPanel.add(previewHdrLabel, BorderLayout.NORTH);
        rightPanel.add(consoleScroll, BorderLayout.CENTER);

        splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, buttonsScroll, rightPanel);
        splitPane.setResizeWeight(0.42);
        splitPane.setContinuousLayout(true);
        splitPane.setBackground(Theme.BG_WINDOW);
        rootWrap.add(splitPane, BorderLayout.CENTER);

        add(rootWrap, BorderLayout.CENTER);

        zoomCombo.addActionListener(e -> {
            if (updatingZoomUi) {
                return;
            }
            String selected = (String) zoomCombo.getSelectedItem();
            if (selected != null && selected.endsWith("%")) {
                setUiZoom(Integer.parseInt(selected.replace("%", "").trim()) / 100.0);
            }
        });
        zoomOutButton.addActionListener(e -> setUiZoom(Theme.getZoomScale() - 0.25));
        zoomInButton.addActionListener(e -> setUiZoom(Theme.getZoomScale() + 0.25));
    }

    private void addDemoButton(String label, Color accent, Runnable action) {
        JButton btn = new JButton(label);
        btn.setHorizontalAlignment(JButton.LEFT);
        btn.setFocusPainted(false);
        btn.addActionListener(e -> action.run());
        buttonsPanel.add(btn);
        demoButtons.add(new ButtonSpec(btn, accent));
    }

    public void setUiZoom(double zoomFactor) {
        double clamped = Math.max(1.0, Math.min(2.0, zoomFactor));
        Theme.setZoomScale(clamped);
        syncZoomComboToCurrentScale();
        applyZoomStyling();
    }

    private void syncZoomComboToCurrentScale() {
        updatingZoomUi = true;
        try {
            int pct = (int) Math.round(Theme.getZoomScale() * 100.0);
            String target = pct + "%";
            for (int i = 0; i < HiDpiSupport.ZOOM_OPTIONS.length; i++) {
                if (HiDpiSupport.ZOOM_OPTIONS[i].equals(target)) {
                    zoomCombo.setSelectedIndex(i);
                    return;
                }
            }
            zoomCombo.setSelectedItem(target);
        } finally {
            updatingZoomUi = false;
        }
    }

    private void applyZoomStyling() {
        int padOuter = Theme.scaled(14);
        int padCard = Theme.scaled(14);

        rootWrap.setBorder(BorderFactory.createEmptyBorder(padOuter, padOuter, padOuter, padOuter));
        headerPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(padCard, Theme.scaled(18), padCard, Theme.scaled(18))
        ));

        titleLabel.setFont(Theme.fontTitle());
        subtitleLabel.setFont(Theme.fontUi());
        zoomLabel.setFont(Theme.fontUiBold());
        statusLabel.setFont(Theme.fontMonoBold());
        previewHdrLabel.setFont(Theme.fontHeading());

        HiDpiSupport.styleZoomCombo(zoomCombo, 100);
        HiDpiSupport.styleActionButton(zoomOutButton, HIGH_CONTRAST_TEXT, 16, 6, 12);
        HiDpiSupport.styleActionButton(zoomInButton, HIGH_CONTRAST_TEXT, 16, 6, 12);

        buttonsPanel.setLayout(new GridLayout(12, 1, Theme.scaled(8), Theme.scaled(6)));
        buttonsPanel.setBorder(BorderFactory.createEmptyBorder(padCard, padCard, padCard, padCard));

        int btnBorderThickness = Math.max(1, Theme.scaled(1));
        int btnVPad = Theme.scaled(9);
        int btnHPad = Theme.scaled(16);
        for (ButtonSpec spec : demoButtons) {
            JButton btn = spec.button();
            btn.setBackground(BTN_BG);
            btn.setForeground(spec.accent());
            btn.setFont(Theme.FONT_UI_BOLD.deriveFont((float) Theme.scaled(BASE_BUTTON_FONT_PX)));
            btn.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(spec.accent(), btnBorderThickness),
                    BorderFactory.createEmptyBorder(btnVPad, btnHPad, btnVPad, btnHPad)
            ));
        }

        outputArea.setFont(Theme.FONT_MONO.deriveFont((float) Theme.scaled(BASE_CODE_FONT_PX)));
        outputArea.setBorder(BorderFactory.createEmptyBorder(
                Theme.scaled(12), Theme.scaled(14), Theme.scaled(12), Theme.scaled(14)));

        rightPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(padCard, padCard, padCard, padCard)
        ));

        buttonsScroll.setMinimumSize(new Dimension(Theme.scaled(380), Theme.scaled(360)));
        rightPanel.setMinimumSize(new Dimension(Theme.scaled(420), Theme.scaled(360)));

        rootWrap.revalidate();
        rootWrap.repaint();
        SwingUtilities.invokeLater(() -> splitPane.setDividerLocation(0.42));
    }

    private void installKeyboardZoomShortcuts() {
        JComponent root = getRootPane();
        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, mask), "zoomIn");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, mask), "zoomIn");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, mask), "zoomOut");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_0, mask), "zoomReset");

        root.getActionMap().put("zoomIn", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setUiZoom(Theme.getZoomScale() + 0.25);
            }
        });
        root.getActionMap().put("zoomOut", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setUiZoom(Theme.getZoomScale() - 0.25);
            }
        });
        root.getActionMap().put("zoomReset", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setUiZoom(1.25);
            }
        });
    }

    private void option1LaunchDashboard() {
        statusLabel.setText("Launching Dashboard...");
        outputArea.setText("Launching FeatureIQ Java RMI Server + Swing Dashboard via scripts/run.sh...\n");
        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                ProcessBuilder pb = new ProcessBuilder("bash", projectRoot.resolve("scripts/run.sh").toString());
                pb.directory(projectRoot.toFile());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                publish("Started scripts/run.sh (PID " + p.pid() + "). Dashboard window will appear shortly.");
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String s : chunks) {
                    outputArea.append(s + "\n");
                }
            }

            @Override
            protected void done() {
                statusLabel.setText("Dashboard Launched");
            }
        }.execute();
    }

    private void option2OpenBackendInAntigravity() {
        List<String> files = List.of(
                "java-core/src/main/java/com/featureiq/dsp/FastFourierTransform.java",
                "java-core/src/main/java/com/featureiq/dsp/WaveformProcessor.java",
                "java-core/src/main/java/com/featureiq/dsp/WaveformWindowAnalyzer.java",
                "java-core/src/main/java/com/featureiq/dsp/IntelligentInterpreter.java",
                "java-core/src/main/java/com/featureiq/dsp/AnomalyEpisodeAggregator.java",
                "java-core/src/main/java/com/featureiq/dsp/BaselineManager.java",
                "java-core/src/main/java/com/featureiq/dsp/ReportGenerator.java",
                "java-core/src/main/java/com/featureiq/dsp/WaveformClassifier.java"
        );
        openInAntigravityOrEditor("DSP, Intelligent Analysis & Reports", files, true);
    }

    private void option3OpenDataStructures() {
        openInAntigravityOrEditor("Core Data Structures & Wi-Fi/Serial Bridge", List.of(
                "java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java",
                "java-core/src/main/java/com/featureiq/backend/AnomalyPriorityQueue.java",
                "java-core/src/main/java/com/featureiq/backend/ClassificationFeatureLookup.java",
                "java-core/src/main/java/com/featureiq/backend/WaveformHistoryStore.java",
                "java-core/src/main/java/com/featureiq/backend/FrameProcessingQueue.java",
                "java-core/src/main/java/com/featureiq/backend/Esp32WifiBridge.java"
        ), false);
    }

    private void option4OpenRmiCode() {
        openInAntigravityOrEditor("Java RMI Server & Client Source Code", List.of(
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQService.java",
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServiceImpl.java",
                "java-core/src/main/java/com/featureiq/rmi/FeatureIQServerMain.java",
                "dashboard/src/main/java/com/featureiq/dashboard/FeatureIQDashboardFrame.java"
        ), false);
    }

    private void option5OpenMySqlTablesAndSchema() {
        statusLabel.setText("Querying MySQL...");
        openFilesInDesktop(List.of("database/schema.sql"));
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                StringBuilder sb = new StringBuilder();
                sb.append("=== LIVE MYSQL DATABASE (featureiq) ===\n\n");
                Path props = projectRoot.resolve("database/db.properties");
                if (Files.exists(props)) {
                    String cmd = "DB_USER=$(grep '^db.user=' database/db.properties | cut -d'=' -f2-); "
                            + "DB_PASS=$(grep '^db.password=' database/db.properties | cut -d'=' -f2-); "
                            + "MYSQL_PWD=\"$DB_PASS\" mysql -u \"$DB_USER\" -D featureiq -t -e \""
                            + "SHOW TABLES; "
                            + "SELECT 'devices' AS tbl, COUNT(*) AS rows_cnt FROM devices "
                            + "UNION ALL SELECT 'waveform_sessions', COUNT(*) FROM waveform_sessions "
                            + "UNION ALL SELECT 'waveform_features', COUNT(*) FROM waveform_features "
                            + "UNION ALL SELECT 'classification_results', COUNT(*) FROM classification_results "
                            + "UNION ALL SELECT 'anomaly_events', COUNT(*) FROM anomaly_events "
                            + "UNION ALL SELECT 'anomaly_episodes', COUNT(*) FROM anomaly_episodes "
                            + "UNION ALL SELECT 'baseline_profiles', COUNT(*) FROM baseline_profiles "
                            + "UNION ALL SELECT 'analysis_reports', COUNT(*) FROM analysis_reports; "
                            + "SELECT session_id, pipeline_type, data_origin, sample_rate_hz, source_name FROM waveform_sessions ORDER BY started_at DESC LIMIT 8; "
                            + "SELECT report_id, generation_mode, window_seconds, pipeline_type, LEFT(source_name, 28) AS src FROM analysis_reports ORDER BY generated_at DESC LIMIT 6;"
                            + "\"";
                    sb.append(runShellCommand(cmd));
                } else {
                    sb.append("[INFO] database/db.properties not configured yet.\n");
                }
                sb.append("\n=== database/schema.sql ===\n\n");
                sb.append(Files.readString(projectRoot.resolve("database/schema.sql")));
                return sb.toString();
            }

            @Override
            protected void done() {
                try {
                    outputArea.setText(get());
                    outputArea.setCaretPosition(0);
                    statusLabel.setText("MySQL Schema & Tables Loaded");
                } catch (Exception e) {
                    outputArea.setText("Error querying MySQL: " + e.getMessage());
                    statusLabel.setText("MySQL Query Error");
                }
            }
        }.execute();
    }

    private void option6OpenJdbc() {
        openInAntigravityOrEditor("Java JDBC Implementation", List.of(
                "java-core/src/main/java/com/featureiq/db/MySqlWaveformRepository.java",
                "java-core/src/main/java/com/featureiq/db/WaveformRepository.java",
                "java-core/src/main/java/com/featureiq/db/DbConfig.java",
                "java-core/src/main/java/com/featureiq/db/InMemoryWaveformRepository.java"
        ), false);
    }

    private void option7OpenFirmware() {
        openInAntigravityOrEditor("ESP32 Firmware (Wi-Fi/USB) & Edge AI Model", List.of(
                "firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino",
                "firmware/FeatureIQ_ESP32/wifi_secrets.h.template",
                "firmware/FeatureIQ_ESP32/feature_extractor.h",
                "firmware/FeatureIQ_ESP32/edge_ai_model.h",
                "edge-ai/MODEL_CARD.md"
        ), false);
    }

    private void option8RunAutomatedTests() {
        statusLabel.setText("Running Automated Tests...");
        outputArea.setText("Executing ./scripts/test.sh (Maven unit/integration tests + Edge AI parity + C++ DSP + ESP32 compile)...\n\n");
        new SwingWorker<Integer, String>() {
            @Override
            protected Integer doInBackground() throws Exception {
                ProcessBuilder pb = new ProcessBuilder("bash", projectRoot.resolve("scripts/test.sh").toString());
                pb.directory(projectRoot.toFile());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        publish(line);
                    }
                }
                return p.waitFor();
            }

            @Override
            protected void process(List<String> chunks) {
                for (String line : chunks) {
                    outputArea.append(line + "\n");
                }
                outputArea.setCaretPosition(outputArea.getDocument().getLength());
            }

            @Override
            protected void done() {
                try {
                    int code = get();
                    statusLabel.setText(code == 0 ? "All Tests Passed (Exit 0)" : "Tests Failed (Exit " + code + ")");
                } catch (Exception e) {
                    statusLabel.setText("Test Error");
                }
            }
        }.execute();
    }

    private void option9DockerStatus() {
        statusLabel.setText("Checking Docker Stack...");
        openFilesInDesktop(List.of("docker-compose.yml", "docs/DOCKER_DEPLOYMENT.md"));
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                StringBuilder sb = new StringBuilder("=== FEATUREIQ DOCKER COMPOSE STATUS ===\n\n");
                sb.append(runShellCommand("docker compose ps -a 2>&1 || true"));
                sb.append("\n=== docker-compose.yml ===\n\n");
                sb.append(Files.readString(projectRoot.resolve("docker-compose.yml")));
                return sb.toString();
            }

            @Override
            protected void done() {
                try {
                    outputArea.setText(get());
                    outputArea.setCaretPosition(0);
                    statusLabel.setText("Docker Status Loaded");
                } catch (Exception e) {
                    outputArea.setText("Docker inspect error: " + e.getMessage());
                    statusLabel.setText("Docker Error");
                }
            }
        }.execute();
    }

    private void option10OpenDiagrams() {
        List<String> diagrams = List.of(
                "docs/submission_assets/07_circuit_esp32_inmp441.png",
                "docs/submission_assets/08_system_architecture.png",
                "docs/submission_assets/09_java_rmi_interaction.png",
                "docs/submission_assets/10_database_er_diagram.png",
                "docs/submission_assets/11_docker_plug_and_play_architecture.png"
        );
        openFilesInDesktop(diagrams);
        StringBuilder sb = new StringBuilder("=== ARCHITECTURE, CIRCUIT, RMI, ER & DOCKER DIAGRAMS ===\n\n");
        for (String d : diagrams) {
            Path p = projectRoot.resolve(d);
            sb.append(Files.exists(p) ? "[OPENED] " : "[PENDING] ").append(p).append("\n");
        }
        outputArea.setText(sb.toString());
        statusLabel.setText("Opened Diagrams");
    }

    private void option11OpenDocs() {
        openInAntigravityOrEditor("Project Documentation & Viva Guide", List.of(
                "docs/VIVA_GUIDE.md",
                "docs/REQUIREMENTS_CHECKLIST.md",
                "docs/PROJECT_REPORT.md",
                "docs/DOCKER_DEPLOYMENT.md",
                "README.md",
                "edge-ai/MODEL_CARD.md"
        ), false);
    }

    private void option12OpenScreenshots() {
        List<String> shots = List.of(
                "docs/screenshots/dashboard_acoustic_replay.png",
                "docs/screenshots/dashboard_analysis_interpretation.png",
                "docs/screenshots/dashboard_anomalies_tab.png",
                "docs/screenshots/dashboard_baselines_tab.png",
                "docs/screenshots/dashboard_reports_tab.png",
                "docs/screenshots/dashboard_mysql_history_tab.png",
                "docs/screenshots/dashboard_seismic_analysis.png",
                "docs/screenshots/dashboard_zoom_200.png"
        );
        openFilesInDesktop(shots);
        StringBuilder sb = new StringBuilder("=== CAPTURED PROJECT SCREENSHOTS ===\n\n");
        for (String s : shots) {
            Path p = projectRoot.resolve(s);
            sb.append(Files.exists(p) ? "[OPENED] " : "[PENDING] ").append(p).append("\n");
        }
        outputArea.setText(sb.toString());
        statusLabel.setText("Opened Screenshots");
    }

    public void previewSourceFiles(String title, List<String> relativePaths) {
        StringBuilder sb = new StringBuilder("=== " + title.toUpperCase() + " ===\n\n");
        for (String rel : relativePaths) {
            sb.append("File: ").append(projectRoot.resolve(rel)).append("\n");
        }
        sb.append("\n--- Preview of ").append(relativePaths.get(0)).append(" ---\n\n");
        try {
            String content = Files.readString(projectRoot.resolve(relativePaths.get(0)));
            sb.append(content.length() > 8000 ? content.substring(0, 8000) + "\n\n[... truncated in preview ...]" : content);
        } catch (Exception e) {
            sb.append("Could not read file: ").append(e.getMessage());
        }
        outputArea.setText(sb.toString());
        outputArea.setCaretPosition(0);
    }

    private void openInAntigravityOrEditor(String title, List<String> relativePaths, boolean launchAgyTerminal) {
        statusLabel.setText("Opening: " + title);
        if (launchAgyTerminal) {
            launchAntigravityWorkspace();
        }
        openFilesInDesktop(relativePaths);
        previewSourceFiles(title, relativePaths);
    }

    private void launchAntigravityWorkspace() {
        try {
            if (commandExists("antigravity")) {
                new ProcessBuilder("antigravity", projectRoot.toString()).start();
                return;
            }
            if (commandExists("agy") && commandExists("x-terminal-emulator")) {
                new ProcessBuilder("x-terminal-emulator", "-e", "bash", "-lc",
                        "cd '" + projectRoot + "' && echo 'Antigravity CLI Workspace: " + projectRoot
                                + "' && agy --add-dir '" + projectRoot + "'").start();
            }
        } catch (Exception ignored) {
        }
    }

    private void openFilesInDesktop(List<String> relativePaths) {
        for (String rel : relativePaths) {
            File f = projectRoot.resolve(rel).toFile();
            if (!f.exists()) {
                continue;
            }
            try {
                if (commandExists("antigravity")) {
                    new ProcessBuilder("antigravity", f.getAbsolutePath()).start();
                } else if (commandExists("code")) {
                    new ProcessBuilder("code", f.getAbsolutePath()).start();
                } else if (commandExists("xdg-open")) {
                    new ProcessBuilder("xdg-open", f.getAbsolutePath()).start();
                } else if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(f);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean commandExists(String cmd) {
        try {
            Process p = new ProcessBuilder("bash", "-lc", "command -v " + cmd + " >/dev/null 2>&1").start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private String runShellCommand(String cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("bash", "-lc", cmd);
        pb.directory(projectRoot.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                out.append(line).append("\n");
            }
        }
        p.waitFor();
        return out.toString();
    }

    public static void main(String[] args) {
        HiDpiSupport.configureUbuntuHiDpiProperties();

        String captureOut = null;
        double initialZoom = 1.25; // Default 125% zoom for Faculty Demonstration Launcher
        boolean previewSampleCode = false;

        for (String arg : args) {
            if (arg.startsWith("--capture-out=")) {
                captureOut = arg.substring("--capture-out=".length());
            } else if (arg.startsWith("--zoom=")) {
                String val = arg.substring("--zoom=".length()).replace("%", "").trim();
                initialZoom = Math.max(1.0, Math.min(2.0, Double.parseDouble(val) / 100.0));
            } else if ("--preview-sample".equals(arg)) {
                previewSampleCode = true;
            }
        }

        Path root = Path.of("").toAbsolutePath();
        if (!Files.exists(root.resolve("scripts/test.sh"))) {
            root = Path.of(System.getProperty("user.home"), "FeatureIQ");
        }

        final String finalCaptureOut = captureOut;
        final double finalInitialZoom = initialZoom;
        final boolean finalPreviewSample = previewSampleCode;
        final Path finalRoot = root;

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignored) {
            }
            DemoLauncherFrame frame = new DemoLauncherFrame(finalRoot, finalInitialZoom);
            if (finalPreviewSample) {
                frame.previewSourceFiles(
                        "Core Data Structures (Circular Buffer, PriorityQueue, HashMap)",
                        List.of("java-core/src/main/java/com/featureiq/backend/CircularWaveformBuffer.java"));
                frame.statusLabel.setText("Preview: CircularWaveformBuffer.java");
            }
            frame.setVisible(true);

            if (finalCaptureOut != null) {
                Timer snap = new Timer(650, evt -> {
                    ((Timer) evt.getSource()).stop();
                    try {
                        BufferedImage img = new BufferedImage(
                                frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_INT_ARGB);
                        Graphics2D g2 = img.createGraphics();
                        frame.paintAll(g2);
                        g2.dispose();
                        File out = new File(finalCaptureOut);
                        out.getParentFile().mkdirs();
                        ImageIO.write(img, "png", out);
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    } finally {
                        frame.dispose();
                        System.exit(0);
                    }
                });
                snap.setRepeats(false);
                snap.start();
            }
        });
    }

    private record ButtonSpec(JButton button, Color accent) {
    }
}
