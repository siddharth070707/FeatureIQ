package com.featureiq.dashboard;

import com.featureiq.backend.LocalManagementClient;
import com.featureiq.backend.LocalManagementServer;
import com.featureiq.backend.ManagementCrypto;
import com.featureiq.model.AggregatedAnomalyEvent;
import com.featureiq.model.AnalysisReport;
import com.featureiq.model.AnomalyEvent;
import com.featureiq.model.BaselineComparison;
import com.featureiq.model.BaselineProfile;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.OperatingMode;
import com.featureiq.model.SystemStatusSnapshot;
import com.featureiq.model.WaveformAnalysisRecord;
import com.featureiq.model.WaveformFeatures;
import com.featureiq.model.WindowAnalysisSummary;
import com.featureiq.rmi.FeatureIQService;
import com.featureiq.rmi.FeatureIQServiceImpl;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Modern dark-themed, HiDPI-aware Java Swing dashboard for FeatureIQ with live 100%–200% UI zoom.
 * Communicates with the backend strictly through {@link FeatureIQService} over Java RMI.
 */
public class FeatureIQDashboardFrame extends JFrame {

    private static final String[] ZOOM_OPTIONS = {"100%", "125%", "150%", "175%", "200%"};

    private final String rmiHost;
    private final int rmiPort;
    private volatile FeatureIQService service;
    private volatile FeatureIQServiceImpl embeddedServer;
    private volatile LocalManagementServer embeddedMgmtServer;

    private final JComboBox<OperatingMode> modeCombo = new JComboBox<>(OperatingMode.values());
    private final JComboBox<String> sourceCombo = new JComboBox<>();
    private final JButton startButton = new JButton("▶ Start");
    private final JButton stopButton = new JButton("■ Stop");
    private final JButton refreshButton = new JButton("↻ Refresh Sources");
    private final JButton connectWifiButton = new JButton("Wi-Fi Setup...");
    private final JButton buzzerButton = new JButton("Buzzer: OFF");
    private volatile boolean buzzerUiEnabled = false;
    private volatile String lastXaiText = "";

    private final JButton zoomOutButton = new JButton("−");
    private final JComboBox<String> zoomCombo = new JComboBox<>(ZOOM_OPTIONS);
    private final JButton zoomInButton = new JButton("+");

    private final StatusBadge esp32Badge = new StatusBadge("ESP32: CHECKING");
    private final StatusBadge wifiBadge = new StatusBadge("WIFI: DISCOVERY");
    private final StatusBadge rmiBadge = new StatusBadge("RMI: CONNECTING");
    private final StatusBadge dbBadge = new StatusBadge("DB: CHECKING");
    private final JLabel sessionInfoLabel = new JLabel("Session: Idle");

    private final JLabel titleLabel = new JLabel("FeatureIQ");
    private final JLabel subtitleLabel = new JLabel("Intelligent Waveform Analysis, Edge AI & Seismic Replay Console");
    private final JLabel modeLbl = new JLabel("Mode:");
    private final JLabel srcLbl = new JLabel("Source:");
    private final JLabel zoomLbl = new JLabel("UI Zoom:");
    private final JLabel featTitleLabel = new JLabel("EXTRACTED WAVEFORM FEATURES");

    private final JLabel kpiRmsValue = createKpiValueLabel("0.0000");
    private final JLabel kpiPeakValue = createKpiValueLabel("0.0000");
    private final JLabel kpiFreqValue = createKpiValueLabel("0.0 Hz");
    private final JLabel kpiClassValue = createKpiValueLabel("AWAITING DATA");
    private final JLabel kpiClassSub = new JLabel("Confidence: -- | Source: --");

    private final List<JLabel> kpiHeaderLabels = new ArrayList<>();
    private final List<JLabel> kpiSubLabels = new ArrayList<>();
    private final List<JPanel> kpiCards = new ArrayList<>();

    private final WaveformGraphPanel waveformPanel = new WaveformGraphPanel();
    private final SpectrumGraphPanel spectrumPanel = new SpectrumGraphPanel();

    private final DefaultTableModel featuresTableModel = new DefaultTableModel(
            new Object[]{"Feature", "Value", "Units / Notes"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel episodeTableModel = new DefaultTableModel(
            new Object[]{"First Seen", "Last Seen", "Severity", "Type", "Frames", "Peak Score", "Metric vs Threshold", "Explanation"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel anomalyTableModel = new DefaultTableModel(
            new Object[]{"Time", "Severity", "Type", "Origin", "Score", "Metric vs Threshold", "Description"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel historyTableModel = new DefaultTableModel(
            new Object[]{"Time", "Pipeline", "Origin", "Label", "Conf.", "RMS", "Peak", "Dom Freq (Hz)", "Model Source"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };

    private JTable featuresTable;
    private JTable episodeTable;
    private JTable anomalyTable;
    private JTable historyTable;
    private JTabbedPane bottomTabs;
    private final WindowAnalysisPanel windowAnalysisPanel = new WindowAnalysisPanel(this::setAnalysisWindowAsync);
    private final BaselineComparisonPanel baselinePanel = new BaselineComparisonPanel(
            this::recordBaselineAsync, this::selectBaselineAsync);
    private final AnalysisReportPanel reportPanel = new AnalysisReportPanel(
            this::generateReportNowAsync, this::exportReportAsync);
    private JPanel headerBar;
    private JPanel topContainer;
    private JPanel kpiRow;
    private JPanel graphsPanel;
    private JPanel rightCard;
    private JSplitPane centerSplit;
    private JSplitPane mainVerticalSplit;
    private ScrollableRootPanel rootContentPanel;

    private final JTextArea distributionLabel = createWrappingInfoArea("Label Counts: --");
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss.SSS");
    private final ExecutorService pollExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeatureIQ-DashboardPoller");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);
    private Timer pollTimer;
    private boolean updatingZoomUi = false;
    private boolean programmaticModeSync = false;

    private String lastSyncedLivePort = "";

    private String lastSessionInfoText = "";
    private String lastDistributionText = "";
    private String lastFeatureFrameId = "";
    private String lastEpisodeSignature = "";
    private String lastAnomalySignature = "";
    private String lastHistorySignature = "";
    private long lastHistoryFetchedFrames = -1L;
    private long lastHistoryFetchTimeMs = 0L;
    private volatile long lastReconnectAttemptMs = 0L;
    private volatile List<WaveformAnalysisRecord> cachedHistory = List.of();
    private volatile WindowAnalysisSummary cachedWindowSummary;
    private volatile List<AggregatedAnomalyEvent> cachedEpisodes = List.of();
    private volatile List<BaselineProfile> cachedBaselines = List.of();
    private volatile BaselineComparison cachedComparison;
    private volatile List<AnalysisReport> cachedReports = List.of();

    public FeatureIQDashboardFrame(String rmiHost, int rmiPort, double initialZoom) {
        super("FeatureIQ — Intelligent Waveform Analysis & Edge AI Classification");
        this.rmiHost = rmiHost;
        this.rmiPort = rmiPort;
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

        connectRmiAndInit();
        startPolling();
    }

    private void sizeWindowToScreen() {
        GraphicsConfiguration gc = getGraphicsConfiguration();
        Rectangle bounds = gc != null ? gc.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        int maxW = Math.max(960, bounds.width - 64);
        int maxH = Math.max(680, bounds.height - 90);
        int prefW = Math.min(maxW, Math.max(1280, Theme.scaled(1480)));
        int prefH = Math.min(maxH, Math.max(820, Theme.scaled(940)));
        setPreferredSize(new Dimension(prefW, prefH));
        setMinimumSize(new Dimension(Math.min(960, maxW), Math.min(640, maxH)));
        pack();
    }

    private void buildUi() {
        rootContentPanel = new ScrollableRootPanel(new BorderLayout(10, 10));
        rootContentPanel.setBackground(Theme.BG_WINDOW);

        topContainer = new JPanel(new BorderLayout(8, 8));
        topContainer.setBackground(Theme.BG_WINDOW);

        // Two-tier responsive header bar: Row 1 = Brand + Zoom Controls, Row 2 = Mode/Source/Action Controls
        headerBar = new JPanel(new BorderLayout(12, 10));
        headerBar.setBackground(Theme.BG_CARD);

        JPanel topHeaderRow = new JPanel(new BorderLayout(12, 6));
        topHeaderRow.setOpaque(false);

        JPanel brandPanel = new JPanel(new GridLayout(2, 1, 0, 2));
        brandPanel.setOpaque(false);
        titleLabel.setForeground(Theme.ACCENT_TEAL);
        subtitleLabel.setForeground(Theme.TEXT_SECONDARY);
        brandPanel.add(titleLabel);
        brandPanel.add(subtitleLabel);

        JPanel zoomPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
        zoomPanel.setOpaque(false);
        zoomLbl.setForeground(Theme.TEXT_SECONDARY);
        zoomOutButton.setToolTipText("Zoom Out (Ctrl + -)");
        zoomInButton.setToolTipText("Zoom In (Ctrl + +)");
        zoomCombo.setToolTipText("UI Zoom (100% - 200%)");
        zoomPanel.add(zoomLbl);
        zoomPanel.add(zoomOutButton);
        zoomPanel.add(zoomCombo);
        zoomPanel.add(zoomInButton);

        topHeaderRow.add(brandPanel, BorderLayout.WEST);
        topHeaderRow.add(zoomPanel, BorderLayout.EAST);

        JPanel controlsRow = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 6));
        controlsRow.setOpaque(false);
        modeLbl.setForeground(Theme.TEXT_SECONDARY);
        srcLbl.setForeground(Theme.TEXT_SECONDARY);
        controlsRow.add(modeLbl);
        controlsRow.add(modeCombo);
        controlsRow.add(srcLbl);
        controlsRow.add(sourceCombo);
        controlsRow.add(refreshButton);
        controlsRow.add(connectWifiButton);
        controlsRow.add(buzzerButton);
        controlsRow.add(startButton);
        controlsRow.add(stopButton);

        headerBar.add(topHeaderRow, BorderLayout.NORTH);
        headerBar.add(controlsRow, BorderLayout.SOUTH);

        // Responsive wrapping status strip
        JPanel statusStrip = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 6));
        statusStrip.setBackground(Theme.BG_WINDOW);
        sessionInfoLabel.setForeground(Theme.TEXT_SECONDARY);
        statusStrip.add(esp32Badge);
        statusStrip.add(wifiBadge);
        statusStrip.add(rmiBadge);
        statusStrip.add(dbBadge);
        statusStrip.add(sessionInfoLabel);

        // KPI Row (adapts 4x1 or 2x2 cleanly depending on available width vs zoom)
        kpiRow = new JPanel(new GridLayout(1, 4, 12, 12));
        kpiRow.setOpaque(false);
        kpiRow.add(buildKpiCard("RMS AMPLITUDE", kpiRmsValue, new JLabel("Normalized amplitude")));
        kpiRow.add(buildKpiCard("PEAK AMPLITUDE", kpiPeakValue, new JLabel("Absolute frame max")));
        kpiRow.add(buildKpiCard("DOMINANT FREQUENCY", kpiFreqValue, new JLabel("FFT spectral peak")));
        kpiRow.add(buildKpiCard("AI CLASSIFICATION", kpiClassValue, kpiClassSub));

        JPanel northStack = new JPanel(new BorderLayout(8, 8));
        northStack.setOpaque(false);
        northStack.add(headerBar, BorderLayout.NORTH);
        northStack.add(statusStrip, BorderLayout.CENTER);
        northStack.add(kpiRow, BorderLayout.SOUTH);
        topContainer.add(northStack, BorderLayout.CENTER);
        rootContentPanel.add(topContainer, BorderLayout.NORTH);

        // Center split: Left graphs, Right extracted features
        graphsPanel = new JPanel(new GridLayout(2, 1, 10, 10));
        graphsPanel.setOpaque(false);
        graphsPanel.add(waveformPanel);
        graphsPanel.add(spectrumPanel);

        rightCard = new JPanel(new BorderLayout(8, 8));
        rightCard.setBackground(Theme.BG_CARD);
        featTitleLabel.setForeground(Theme.TEXT_PRIMARY);
        rightCard.add(featTitleLabel, BorderLayout.NORTH);

        featuresTable = DashboardUiHelper.createDarkTable(featuresTableModel);
        JScrollPane featScroll = DashboardUiHelper.createDarkScroll(featuresTable);
        rightCard.add(featScroll, BorderLayout.CENTER);

        distributionLabel.setForeground(Theme.ACCENT_PURPLE);
        rightCard.add(distributionLabel, BorderLayout.SOUTH);

        centerSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, graphsPanel, rightCard);
        centerSplit.setResizeWeight(0.64);
        centerSplit.setContinuousLayout(true);
        centerSplit.setBackground(Theme.BG_WINDOW);

        // Bottom Tabs: Analysis & Interpretation, Aggregated/Frame Anomalies, Baselines, Reports, DB History
        UIManager.put("TabbedPane.selected", Theme.BG_ELEVATED);
        UIManager.put("TabbedPane.background", Theme.BG_CARD);
        UIManager.put("TabbedPane.foreground", Theme.TEXT_PRIMARY);
        UIManager.put("TabbedPane.contentAreaColor", Theme.BG_CARD);
        UIManager.put("TabbedPane.focus", Theme.ACCENT_TEAL);

        bottomTabs = new JTabbedPane();
        bottomTabs.setBackground(Theme.BG_CARD);
        bottomTabs.setForeground(Theme.TEXT_PRIMARY);
        bottomTabs.setOpaque(true);

        episodeTable = DashboardUiHelper.createDarkTable(episodeTableModel);
        anomalyTable = DashboardUiHelper.createDarkTable(anomalyTableModel);
        historyTable = DashboardUiHelper.createDarkTable(historyTableModel);

        JSplitPane anomalySplit = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                DashboardUiHelper.createDarkScroll(episodeTable),
                DashboardUiHelper.createDarkScroll(anomalyTable));
        anomalySplit.setResizeWeight(0.48);
        anomalySplit.setContinuousLayout(true);
        anomalySplit.setBackground(Theme.BG_WINDOW);

        bottomTabs.addTab("Analysis & Interpretation", windowAnalysisPanel);
        bottomTabs.addTab("Anomalies (Episodes & Priority)", anomalySplit);
        bottomTabs.addTab("Baselines & Deviations", baselinePanel);
        bottomTabs.addTab("Analysis Reports", reportPanel);
        bottomTabs.addTab("Database / Session History", DashboardUiHelper.createDarkScroll(historyTable));

        mainVerticalSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, centerSplit, bottomTabs);
        mainVerticalSplit.setResizeWeight(0.68);
        mainVerticalSplit.setContinuousLayout(true);
        mainVerticalSplit.setBackground(Theme.BG_WINDOW);
        rootContentPanel.add(mainVerticalSplit, BorderLayout.CENTER);

        JScrollPane outerScroll = new JScrollPane(rootContentPanel);
        outerScroll.setBorder(BorderFactory.createEmptyBorder());
        outerScroll.getViewport().setBackground(Theme.BG_WINDOW);
        outerScroll.getVerticalScrollBar().setUnitIncrement(20);
        outerScroll.getHorizontalScrollBar().setUnitIncrement(20);
        add(outerScroll, BorderLayout.CENTER);

        // Listeners
        modeCombo.addActionListener(e -> {
            if (!programmaticModeSync) {
                refreshSourcesAsync();
            }
        });
        refreshButton.addActionListener(e -> refreshSourcesAsync());
        connectWifiButton.addActionListener(e -> promptConnectWifiAsync());
        buzzerButton.addActionListener(e -> toggleBuzzerAsync());
        startButton.addActionListener(e -> startAcquisitionAsync());
        stopButton.addActionListener(e -> stopAcquisitionAsync());

        zoomCombo.addActionListener(e -> {
            if (updatingZoomUi) {
                return;
            }
            String selected = (String) zoomCombo.getSelectedItem();
            if (selected != null && selected.endsWith("%")) {
                double factor = Integer.parseInt(selected.replace("%", "").trim()) / 100.0;
                setUiZoom(factor);
            }
        });
        zoomOutButton.addActionListener(e -> stepZoom(-0.25));
        zoomInButton.addActionListener(e -> stepZoom(0.25));

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                updateResponsiveKpiGrid();
            }
        });
    }

    private JPanel buildKpiCard(String title, JLabel valueLabel, JLabel subLabel) {
        JPanel card = new JPanel(new BorderLayout(4, 6));
        card.setBackground(Theme.BG_CARD);
        JLabel hdr = new JLabel(title);
        hdr.setForeground(Theme.TEXT_SECONDARY);
        subLabel.setForeground(Theme.TEXT_SECONDARY);
        card.add(hdr, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        card.add(subLabel, BorderLayout.SOUTH);
        kpiHeaderLabels.add(hdr);
        kpiSubLabels.add(subLabel);
        kpiCards.add(card);
        return card;
    }

    private static JLabel createKpiValueLabel(String text) {
        JLabel lbl = new JLabel(text);
        lbl.setForeground(Theme.TEXT_PRIMARY);
        return lbl;
    }

    private static JTextArea createWrappingInfoArea(String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        return area;
    }

    private static void fitKpiLabelFont(JLabel lbl) {
        java.awt.Font base = Theme.fontKpiValue();
        int availW = lbl.getWidth();
        if (availW <= 20 || lbl.getText() == null) {
            lbl.setFont(base);
            return;
        }
        float size = base.getSize2D();
        float minSize = Math.max(14.0f, (float) Theme.scaled(18));
        while (size > minSize) {
            java.awt.Font candidate = base.deriveFont(size);
            int textW = lbl.getFontMetrics(candidate).stringWidth(lbl.getText());
            if (textW <= availW - 4) {
                lbl.setFont(candidate);
                return;
            }
            size -= 1.5f;
        }
        lbl.setFont(base.deriveFont(minSize));
    }

    private void styleCombo(JComboBox<?> combo, int baseWidth) {
        DashboardUiHelper.styleCombo(combo, baseWidth);
    }

    private void styleButton(JButton btn, Color accent, int hPadBase) {
        DashboardUiHelper.styleButton(btn, accent, hPadBase);
    }

    private void styleTable(JTable table) {
        DashboardUiHelper.styleTable(table);
    }

    public void setUiZoom(double zoomFactor) {
        double clamped = Math.max(1.0, Math.min(2.0, zoomFactor));
        Theme.setZoomScale(clamped);
        syncZoomComboToCurrentScale();
        applyZoomStyling();
    }

    private void stepZoom(double delta) {
        setUiZoom(Theme.getZoomScale() + delta);
    }

    private void syncZoomComboToCurrentScale() {
        updatingZoomUi = true;
        try {
            int pct = (int) Math.round(Theme.getZoomScale() * 100.0);
            String target = pct + "%";
            for (int i = 0; i < ZOOM_OPTIONS.length; i++) {
                if (ZOOM_OPTIONS[i].equals(target)) {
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

        topContainer.setBorder(BorderFactory.createEmptyBorder(padOuter, padOuter, 0, padOuter));
        headerBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(padCard, padCard, padCard, padCard)
        ));

        titleLabel.setFont(Theme.fontTitle());
        subtitleLabel.setFont(Theme.fontSubtitle());
        modeLbl.setFont(Theme.fontUiBold());
        srcLbl.setFont(Theme.fontUiBold());
        zoomLbl.setFont(Theme.fontUiBold());
        sessionInfoLabel.setFont(Theme.fontMono());
        featTitleLabel.setFont(Theme.fontHeading());
        distributionLabel.setFont(Theme.fontMono());

        styleCombo(modeCombo, 290);
        styleCombo(sourceCombo, 310);
        styleCombo(zoomCombo, 100);
        styleButton(zoomOutButton, Theme.TEXT_PRIMARY, 12);
        styleButton(zoomInButton, Theme.TEXT_PRIMARY, 12);
        styleButton(refreshButton, Theme.ACCENT_BLUE, 14);
        styleButton(connectWifiButton, Theme.ACCENT_PURPLE, 14);
        styleButton(buzzerButton, buzzerUiEnabled ? Theme.STATUS_WARN : Theme.TEXT_SECONDARY, 12);
        styleButton(startButton, Theme.STATUS_OK, 16);
        styleButton(stopButton, Theme.STATUS_ERR, 16);

        esp32Badge.applyZoom();
        wifiBadge.applyZoom();
        rmiBadge.applyZoom();
        dbBadge.applyZoom();

        for (JPanel card : kpiCards) {
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Theme.BORDER),
                    BorderFactory.createEmptyBorder(Theme.scaled(12), Theme.scaled(16), Theme.scaled(12), Theme.scaled(16))
            ));
        }
        for (JLabel h : kpiHeaderLabels) {
            h.setFont(Theme.fontUiBold());
        }
        for (JLabel s : kpiSubLabels) {
            s.setFont(Theme.fontMono());
        }
        kpiRmsValue.setFont(Theme.fontKpiValue());
        kpiPeakValue.setFont(Theme.fontKpiValue());
        kpiFreqValue.setFont(Theme.fontKpiValue());
        kpiClassValue.setFont(Theme.fontKpiValue());

        rightCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(Theme.scaled(12), Theme.scaled(12), Theme.scaled(12), Theme.scaled(12))
        ));
        rightCard.setPreferredSize(new Dimension(Theme.scaled(540), Theme.scaled(390)));
        rightCard.setMinimumSize(new Dimension(Theme.scaled(420), Theme.scaled(280)));

        centerSplit.setBorder(BorderFactory.createEmptyBorder(0, padOuter, 0, padOuter));
        mainVerticalSplit.setBorder(BorderFactory.createEmptyBorder(0, padOuter, padOuter, padOuter));
        bottomTabs.setFont(Theme.fontHeading());
        bottomTabs.setPreferredSize(new Dimension(Theme.scaled(1200), Theme.scaled(260)));
        bottomTabs.setMinimumSize(new Dimension(Theme.scaled(600), Theme.scaled(190)));

        waveformPanel.applyZoom();
        spectrumPanel.applyZoom();
        windowAnalysisPanel.applyZoom();
        baselinePanel.applyZoom();
        reportPanel.applyZoom();

        styleTable(featuresTable);
        styleTable(episodeTable);
        styleTable(anomalyTable);
        styleTable(historyTable);

        // Give features table comfortable column proportions so feature names never truncate
        if (featuresTable.getColumnModel().getColumnCount() >= 3) {
            featuresTable.getColumnModel().getColumn(0).setPreferredWidth(Theme.scaled(225));
            featuresTable.getColumnModel().getColumn(1).setPreferredWidth(Theme.scaled(125));
            featuresTable.getColumnModel().getColumn(2).setPreferredWidth(Theme.scaled(175));
        }

        updateResponsiveKpiGrid();
        rootContentPanel.revalidate();
        rootContentPanel.repaint();
        SwingUtilities.invokeLater(() -> {
            centerSplit.setDividerLocation(0.58);
            mainVerticalSplit.setDividerLocation(0.58);
        });
    }

    private void updateResponsiveKpiGrid() {
        int width = getWidth() > 0 ? getWidth() : Theme.scaled(1480);
        int cols = width < Theme.scaled(1280) ? 2 : 4;
        int rows = cols == 2 ? 2 : 1;
        GridLayout gl = (GridLayout) kpiRow.getLayout();
        if (gl.getColumns() != cols || gl.getRows() != rows) {
            kpiRow.setLayout(new GridLayout(rows, cols, Theme.scaled(12), Theme.scaled(12)));
            kpiRow.revalidate();
        }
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
                stepZoom(0.25);
            }
        });
        root.getActionMap().put("zoomOut", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                stepZoom(-0.25);
            }
        });
        root.getActionMap().put("zoomReset", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                setUiZoom(1.0);
            }
        });
    }

    public void connectRmiAndInit() {
        boolean allowEmbedded = !"false".equalsIgnoreCase(
                System.getenv("FEATUREIQ_RMI_EMBEDDED_FALLBACK"));
        new SwingWorker<FeatureIQService, Void>() {
            @Override
            protected FeatureIQService doInBackground() throws Exception {
                int maxAttempts = allowEmbedded ? 1 : 25;
                Exception lastErr = null;
                for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                    try {
                        Registry reg = LocateRegistry.getRegistry(rmiHost, rmiPort);
                        FeatureIQService remote = (FeatureIQService) reg.lookup(FeatureIQService.RMI_BIND_NAME);
                        remote.getStatus();
                        return remote;
                    } catch (Exception connectErr) {
                        lastErr = connectErr;
                        if (!allowEmbedded && attempt < maxAttempts) {
                            Thread.sleep(1500);
                        }
                    }
                }
                if (allowEmbedded) {
                    Registry reg = LocateRegistry.createRegistry(rmiPort);
                    FeatureIQServiceImpl impl = new FeatureIQServiceImpl();
                    reg.rebind(FeatureIQService.RMI_BIND_NAME, impl);
                    embeddedServer = impl;
                    try {
                        byte[] keyBytes = ManagementCrypto.loadOrCreateKeyBytes(ManagementCrypto.resolveKeyFile());
                        embeddedMgmtServer = LocalManagementServer.start("127.0.0.1", 0, false, keyBytes, impl);
                    } catch (Exception mgmtErr) {
                        mgmtErr.printStackTrace();
                    }
                    return impl;
                }
                throw lastErr != null ? lastErr : new IllegalStateException("Unable to reach RMI server");
            }

            @Override
            protected void done() {
                try {
                    service = get();
                    rmiBadge.setStatus("RMI: CONNECTED (" + rmiHost + ":" + rmiPort + ")", Theme.STATUS_OK);
                    syncInitialModeFromBackendAsync();
                } catch (Exception e) {
                    e.printStackTrace();
                    rmiBadge.setStatus("RMI: FAILED (" + e.getClass().getSimpleName() + ")", Theme.STATUS_ERR);
                }
            }
        }.execute();
    }

    private void syncInitialModeFromBackendAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<SystemStatusSnapshot, Void>() {
            @Override
            protected SystemStatusSnapshot doInBackground() throws Exception {
                return svc.getStatus();
            }

            @Override
            protected void done() {
                try {
                    SystemStatusSnapshot st = get();
                    programmaticModeSync = true;
                    try {
                        modeCombo.setSelectedItem(st.getActiveMode());
                    } finally {
                        programmaticModeSync = false;
                    }
                } catch (Exception ignored) {
                }
                refreshSourcesAsync();
            }
        }.execute();
    }

    public void refreshSourcesAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        OperatingMode mode = (OperatingMode) modeCombo.getSelectedItem();
        if (mode == null) {
            return;
        }
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                if (mode == OperatingMode.LIVE_ACOUSTIC) {
                    List<String> combined = new ArrayList<>();
                    for (String ep : svc.listDiscoveredWifiDevices()) {
                        combined.add(ep.startsWith("WIFI") ? ep : ("WIFI: " + ep));
                    }
                    combined.addAll(svc.listSerialPorts());
                    return combined;
                }
                return svc.listAvailableDatasets(mode.getPipelineType());
            }

            @Override
            protected void done() {
                try {
                    List<String> items = get();
                    if (items.isEmpty() && mode == OperatingMode.LIVE_ACOUSTIC) {
                        sourceCombo.setModel(new DefaultComboBoxModel<>(
                                new String[]{"(No ESP32 Wi-Fi or USB serial detected)"}));
                    } else {
                        sourceCombo.setModel(new DefaultComboBoxModel<>(items.toArray(String[]::new)));
                    }
                } catch (Exception ignored) {
                }
            }
        }.execute();
    }

    public void startAcquisitionAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        OperatingMode mode = (OperatingMode) modeCombo.getSelectedItem();
        String source = (String) sourceCombo.getSelectedItem();
        if (mode == null || source == null || source.startsWith("(No ")) {
            JOptionPane.showMessageDialog(this, "Select a valid dataset, Wi-Fi endpoint, or serial port first.",
                    "FeatureIQ", JOptionPane.WARNING_MESSAGE);
            return;
        }
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                if (mode == OperatingMode.LIVE_ACOUSTIC) {
                    if (source.startsWith("WIFI: ")) {
                        String endpoint = source.substring("WIFI: ".length()).trim();
                        int idx = endpoint.indexOf(':');
                        String host = idx > 0 ? endpoint.substring(0, idx) : endpoint;
                        int port = idx > 0 ? Integer.parseInt(endpoint.substring(idx + 1).split("\\s+")[0]) : 47891;
                        return svc.connectWifiDevice(host, port);
                    }
                    return svc.startLiveAcquisition(source);
                }
                svc.startRecordedReplay(mode, source);
                return true;
            }

            @Override
            protected void done() {
                try {
                    if (!get()) {
                        JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                                "Unable to connect to ESP32 source: " + source,
                                "ESP32 Connection", JOptionPane.ERROR_MESSAGE);
                    }
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                            "Acquisition error: " + e.getMessage(),
                            "FeatureIQ Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void promptConnectWifiAsync() {
        try {
            LocalManagementClient mgmtClient;
            if (embeddedMgmtServer != null) {
                byte[] keyBytes = ManagementCrypto.loadOrCreateKeyBytes(ManagementCrypto.resolveKeyFile());
                mgmtClient = new LocalManagementClient("127.0.0.1", embeddedMgmtServer.getPort(), keyBytes);
            } else {
                mgmtClient = LocalManagementClient.fromEnvironment(rmiHost);
            }
            WifiSetupDialog dialog = new WifiSetupDialog(this, mgmtClient, this::refreshSourcesAsync);
            dialog.setVisible(true);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(
                    this,
                    "Unable to initialize encrypted local Wi-Fi management channel: " + e.getMessage(),
                    "Wi-Fi Setup Error",
                    JOptionPane.ERROR_MESSAGE
            );
        }
    }

    private void toggleBuzzerAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        boolean next = !buzzerUiEnabled;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                svc.setBuzzerEnabled(next);
                return null;
            }
        }.execute();
    }

    private void setAnalysisWindowAsync(int seconds) {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                svc.setAnalysisWindowSeconds(seconds);
                cachedWindowSummary = svc.getWindowSummary();
                cachedComparison = svc.getActiveBaselineComparison();
                return null;
            }

            @Override
            protected void done() {
                lastHistoryFetchTimeMs = 0L;
            }
        }.execute();
    }

    private void recordBaselineAsync(String name, String notes) {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<BaselineProfile, Void>() {
            @Override
            protected BaselineProfile doInBackground() throws Exception {
                BaselineProfile profile = svc.recordBaseline(name, notes);
                cachedBaselines = svc.listBaselines();
                cachedComparison = svc.getActiveBaselineComparison();
                return profile;
            }

            @Override
            protected void done() {
                try {
                    BaselineProfile p = get();
                    JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                            "Recorded baseline '" + p.getProfileName() + "' from " + p.getFrameCount() + " frames.",
                            "Baseline Recorded", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                            "Unable to record baseline: " + ex.getMessage(),
                            "Baseline Error", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    private void selectBaselineAsync(String profileId) {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                svc.setActiveBaseline(profileId);
                cachedComparison = svc.getActiveBaselineComparison();
                return null;
            }
        }.execute();
    }

    private void generateReportNowAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<AnalysisReport, Void>() {
            @Override
            protected AnalysisReport doInBackground() throws Exception {
                AnalysisReport rep = svc.generateAnalysisReportNow();
                cachedReports = svc.getRecentAnalysisReports(25);
                return rep;
            }

            @Override
            protected void done() {
                try {
                    get();
                    reportPanel.updateReports(cachedReports);
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                            "Cannot generate report yet: " + ex.getMessage(),
                            "Analysis Report", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    private void exportReportAsync(String reportId, boolean csv) {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return csv ? svc.exportReportCsv(reportId) : svc.exportReportText(reportId);
            }

            @Override
            protected void done() {
                try {
                    reportPanel.saveExportedContentWithDialog(reportId, csv, get());
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(FeatureIQDashboardFrame.this,
                            "Report export failed: " + ex.getMessage(),
                            "Export Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    public void stopAcquisitionAsync() {
        FeatureIQService svc = service;
        if (svc == null) {
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                svc.stopAcquisition();
                return null;
            }
        }.execute();
    }

    private void startPolling() {
        pollTimer = new Timer(180, e -> pollBackendOnce());
        pollTimer.start();
    }

    private void pollBackendOnce() {
        FeatureIQService svc = service;
        if (svc == null || !pollInFlight.compareAndSet(false, true)) {
            return;
        }
        pollExecutor.submit(() -> {
            try {
                SystemStatusSnapshot status = svc.getStatus();
                double[] wave = svc.getCircularBufferSnapshot(1024);
                // Fetch only the latest record on the 180ms poll tick to keep RMI serialization lightweight
                List<WaveformAnalysisRecord> recent = svc.getRecentRecords(1);
                List<AnomalyEvent> anomalies = svc.getPrioritizedAnomalies(30);
                Map<String, Integer> dist = svc.getLabelDistribution();

                long now = System.currentTimeMillis();
                long totalFrames = status.getFramesProcessed();
                if (totalFrames != lastHistoryFetchedFrames || (now - lastHistoryFetchTimeMs) >= 1200L) {
                    cachedHistory = svc.queryDatabaseHistory(null, null, null, 30);
                    cachedWindowSummary = svc.getWindowSummary();
                    cachedEpisodes = svc.getAggregatedAnomalies(25);
                    cachedBaselines = svc.listBaselines();
                    cachedComparison = svc.getActiveBaselineComparison();
                    cachedReports = svc.getRecentAnalysisReports(20);
                    lastHistoryFetchedFrames = totalFrames;
                    lastHistoryFetchTimeMs = now;
                }

                DashboardSnapshot snap = new DashboardSnapshot(
                        status, wave, recent, anomalies, cachedHistory, dist,
                        cachedWindowSummary, cachedEpisodes, cachedBaselines, cachedComparison, cachedReports);
                SwingUtilities.invokeLater(() -> applySnapshot(snap));
            } catch (Exception err) {
                SwingUtilities.invokeLater(() -> rmiBadge.setStatus("RMI: RECONNECTING (" + err.getClass().getSimpleName() + ")", Theme.STATUS_WARN));
                long now = System.currentTimeMillis();
                if (embeddedServer == null && (now - lastReconnectAttemptMs) >= 1000L) {
                    lastReconnectAttemptMs = now;
                    try {
                        Registry reg = LocateRegistry.getRegistry(rmiHost, rmiPort);
                        FeatureIQService rebound = (FeatureIQService) reg.lookup(FeatureIQService.RMI_BIND_NAME);
                        rebound.getStatus();
                        this.service = rebound;
                        SwingUtilities.invokeLater(this::refreshSourcesAsync);
                    } catch (Exception ignored) {
                        // Retry on next poll cycle
                    }
                }
            } finally {
                pollInFlight.set(false);
            }
        });
    }

    private void applySnapshot(DashboardSnapshot snap) {
        SystemStatusSnapshot st = snap.status;
        if (st.isEsp32Connected()) {
            String transport = st.getTransportMode() == null ? "USB" : st.getTransportMode();
            String endpoint = "WIFI".equals(transport) ? st.getWifiEndpoint() : st.getSerialPort();
            esp32Badge.setStatus("ESP32: CONNECTED (" + transport + " | " + endpoint + ")", Theme.STATUS_OK);
            if ("WIFI".equals(transport)) {
                String rssiText = st.getWifiRssi() != 0 ? (" | " + st.getWifiRssi() + " dBm") : "";
                wifiBadge.setStatus("WIFI: LIVE (" + st.getWifiEndpoint() + rssiText + ")", Theme.STATUS_OK);
            } else {
                wifiBadge.setStatus("WIFI: STANDBY (USB ACTIVE)", Theme.TEXT_SECONDARY);
            }
            if (st.getActiveMode() == OperatingMode.LIVE_ACOUSTIC) {
                if (modeCombo.getSelectedItem() != OperatingMode.LIVE_ACOUSTIC) {
                    programmaticModeSync = true;
                    try {
                        modeCombo.setSelectedItem(OperatingMode.LIVE_ACOUSTIC);
                    } finally {
                        programmaticModeSync = false;
                    }
                    lastSyncedLivePort = "";
                }
                String portLabel = ("WIFI".equals(transport) ? "WIFI: " : "") + endpoint + " (Auto-Detected FIQ1)";
                if (!portLabel.equals(lastSyncedLivePort)) {
                    lastSyncedLivePort = portLabel;
                    sourceCombo.setModel(new DefaultComboBoxModel<>(new String[]{portLabel}));
                }
            }
        } else {
            boolean hadLivePort = !lastSyncedLivePort.isEmpty();
            lastSyncedLivePort = "";
            String devState = (st.getLastDeviceStatus() == null || st.getLastDeviceStatus().isBlank())
                    ? "WAITING_FOR_DEVICE"
                    : st.getLastDeviceStatus();
            esp32Badge.setStatus("ESP32: WAITING FOR DEVICE (" + devState + ")", Theme.STATUS_WARN);
            wifiBadge.setStatus("WIFI: LISTENING (UDP 47890)", Theme.ACCENT_BLUE);
            if (hadLivePort && modeCombo.getSelectedItem() == OperatingMode.LIVE_ACOUSTIC) {
                refreshSourcesAsync();
            }
        }

        rmiBadge.setStatus("RMI: ACTIVE (" + st.getFramesProcessed() + " frames)", Theme.STATUS_OK);

        if (st.isDatabaseConnected()) {
            dbBadge.setStatus("DB: MYSQL CONNECTED", Theme.STATUS_OK);
        } else {
            dbBadge.setStatus("DB: IN-MEMORY FALLBACK", Theme.STATUS_WARN);
        }

        String sessionText = String.format(Locale.US,
                "Mode: %s | Session: %s | Source: %s | Latency: %.0f us | Guard Blocked: %d | Suppressed: %d",
                st.getActiveMode().getDisplayName(),
                st.getActiveSessionId().isEmpty() ? "--" : st.getActiveSessionId(),
                st.getActiveDatasetName().isEmpty() ? "--" : st.getActiveDatasetName(),
                st.getAvgProcessingMicros(),
                st.getPoisoningBlockedCount(),
                st.getSuppressedTransientCount());
        if (!sessionText.equals(lastSessionInfoText)) {
            lastSessionInfoText = sessionText;
            sessionInfoLabel.setText(sessionText);
        }

        if (buzzerUiEnabled != st.isBuzzerEnabled()) {
            buzzerUiEnabled = st.isBuzzerEnabled();
            buzzerButton.setText(buzzerUiEnabled ? "Buzzer: ON" : "Buzzer: OFF");
            styleButton(buzzerButton, buzzerUiEnabled ? Theme.STATUS_WARN : Theme.TEXT_SECONDARY, 12);
        }

        if (!snap.recent.isEmpty()) {
            WaveformAnalysisRecord latest = snap.recent.get(snap.recent.size() - 1);
            WaveformFeatures f = latest.getFeatures();
            ClassificationResult c = latest.getClassification();

            waveformPanel.updateWaveform(
                    snap.waveSamples,
                    latest.getFrame().getSourceLabel() + " | Fs=" + (int) f.getSampleRateHz() + " Hz",
                    latest.getFrame().getDataOrigin()
            );
            spectrumPanel.updateSpectrum(latest.getSpectrum());

            if (!f.getFrameId().equals(lastFeatureFrameId)) {
                lastFeatureFrameId = f.getFrameId();
                kpiRmsValue.setText(String.format("%.4f", f.getRmsAmplitude()));
                kpiPeakValue.setText(String.format("%.4f", f.getPeakAmplitude()));
                kpiFreqValue.setText(String.format("%.1f Hz", f.getDominantFrequencyHz()));

                kpiClassValue.setText(c.getPredictedLabel());
                kpiClassValue.setForeground(Theme.ACCENT_TEAL);
                fitKpiLabelFont(kpiClassValue);
                String confText = c.getConfidence() != null
                        ? String.format("%.1f%%", c.getConfidence() * 100.0)
                        : "N/A";
                kpiClassSub.setText("Conf: " + confText + " | " + c.getModelSource());
                lastXaiText = (c.getExplanationSummary() != null && !c.getExplanationSummary().isBlank())
                        ? ("\n" + c.getExplanationSummary()) : "";

                updateFeaturesTable(f);
            }
        }

        String distText = "Label Counts: " + snap.labelDistribution + lastXaiText;
        if (!distText.equals(lastDistributionText)) {
            lastDistributionText = distText;
            distributionLabel.setText(distText);
        }

        String epSig = snap.episodes.isEmpty()
                ? "EMPTY"
                : snap.episodes.size() + ":" + snap.episodes.get(0).getEpisodeId() + ":" + snap.episodes.get(0).getFrameCount();
        if (!epSig.equals(lastEpisodeSignature)) {
            lastEpisodeSignature = epSig;
            episodeTableModel.setRowCount(0);
            for (AggregatedAnomalyEvent ep : snap.episodes) {
                episodeTableModel.addRow(new Object[]{
                        timeFmt.format(new Date(ep.getFirstSeenMillis())),
                        timeFmt.format(new Date(ep.getLastSeenMillis())),
                        ep.getSeverity().name(),
                        ep.getAnomalyType(),
                        ep.getFrameCount(),
                        String.format("%.2f", ep.getPeakScore()),
                        String.format("%.4f > %.4f", ep.getPeakMetricValue(), ep.getThresholdValue()),
                        ep.getExplanation()
                });
            }
        }

        String anomalySig = snap.anomalies.isEmpty()
                ? "EMPTY"
                : snap.anomalies.size() + ":" + snap.anomalies.get(0).getEventId();
        if (!anomalySig.equals(lastAnomalySignature)) {
            lastAnomalySignature = anomalySig;
            anomalyTableModel.setRowCount(0);
            for (AnomalyEvent ev : snap.anomalies) {
                anomalyTableModel.addRow(new Object[]{
                        timeFmt.format(new Date(ev.getTimestampMillis())),
                        ev.getSeverity().name(),
                        ev.getAnomalyType(),
                        ev.getDataOrigin().name(),
                        String.format("%.2f", ev.getSeverityScore()),
                        String.format("%.4f > %.4f", ev.getMetricValue(), ev.getThresholdValue()),
                        ev.getDescription()
                });
            }
        }

        windowAnalysisPanel.updateSummary(snap.windowSummary);
        baselinePanel.updateState(snap.baselines, snap.baselineComparison, st);
        reportPanel.updateReports(snap.reports);

        String historySig = snap.history.isEmpty()
                ? "EMPTY"
                : snap.history.size() + ":" + snap.history.get(0).getFrame().getFrameId()
                        + ":" + snap.history.get(snap.history.size() - 1).getFrame().getFrameId();
        if (!historySig.equals(lastHistorySignature)) {
            lastHistorySignature = historySig;
            historyTableModel.setRowCount(0);
            for (int i = snap.history.size() - 1; i >= 0; i--) {
                WaveformAnalysisRecord r = snap.history.get(i);
                WaveformFeatures f = r.getFeatures();
                ClassificationResult c = r.getClassification();
                historyTableModel.addRow(new Object[]{
                        timeFmt.format(new Date(f.getTimestampMillis())),
                        f.getPipelineType().name(),
                        f.getDataOrigin().name(),
                        c.getPredictedLabel(),
                        c.getConfidence() != null ? String.format("%.1f%%", c.getConfidence() * 100.0) : "--",
                        String.format("%.4f", f.getRmsAmplitude()),
                        String.format("%.4f", f.getPeakAmplitude()),
                        String.format("%.1f", f.getDominantFrequencyHz()),
                        c.getModelSource()
                });
            }
        }
    }

    private void updateFeaturesTable(WaveformFeatures f) {
        Object[][] rows = {
                {"Mean Amplitude", String.format("%.6f", f.getMean()), "DC offset"},
                {"RMS Amplitude", String.format("%.6f", f.getRmsAmplitude()), "Energy level"},
                {"Peak Amplitude", String.format("%.6f", f.getPeakAmplitude()), "Max |x|"},
                {"Variance", String.format("%.6f", f.getVariance()), "Signal power"},
                {"Std Deviation", String.format("%.6f", f.getStdDeviation()), "AC spread"},
                {"Zero-Crossing Rate", String.format("%.4f", f.getZeroCrossingRate()), "Normalized [0,1]"},
                {"Crest Factor", String.format("%.3f", f.getCrestFactor()), "Peak / RMS"},
                {"Dominant Frequency", String.format("%.2f Hz", f.getDominantFrequencyHz()), "FFT peak bin"},
                {"Dominant Magnitude", String.format("%.5f", f.getDominantMagnitude()), "Hann-corrected"},
                {"Spectral Centroid", String.format("%.2f Hz", f.getSpectralCentroidHz()), "Spectral CoM"},
                {"Spectral Bandwidth", String.format("%.2f Hz", f.getSpectralBandwidthHz()), "Spectral spread"},
                {"Spectral Energy", String.format("%.5f", f.getSpectralEnergy()), "Positive-bin sum"},
                {"Low Band Ratio", String.format("%.3f", f.getBandEnergyLowRatio()), "Low-freq share"},
                {"Mid Band Ratio", String.format("%.3f", f.getBandEnergyMidRatio()), "Mid-freq share"},
                {"High Band Ratio", String.format("%.3f", f.getBandEnergyHighRatio()), "High-freq share"},
                {"Spectral Flatness", String.format("%.4f", f.getSpectralFlatness()), "Wiener entropy"},
                {"Spectral Rolloff 85%", String.format("%.1f Hz", f.getSpectralRolloffHz()), "85% energy cutoff"},
                {"SubBand 1/2/3 Ratios", String.format("%.2f / %.2f / %.2f",
                        f.getSubBandEnergyRatios()[0], f.getSubBandEnergyRatios()[1], f.getSubBandEnergyRatios()[2]),
                        "Octaves <250/500/1k"},
                {"SubBand 4/5/6 Ratios", String.format("%.2f / %.2f / %.2f",
                        f.getSubBandEnergyRatios()[3], f.getSubBandEnergyRatios()[4], f.getSubBandEnergyRatios()[5]),
                        "Octaves 1k/2k/>4k"},
                {"Active Segments", f.getActiveSegmentCount() + " / " + f.getSegmentCount()
                        + String.format(" (%.0f%%)", f.getActiveSegmentRatio() * 100.0), "Segmented energy"}
        };
        if (featuresTableModel.getRowCount() != rows.length) {
            featuresTableModel.setRowCount(0);
            for (Object[] row : rows) {
                featuresTableModel.addRow(row);
            }
        } else {
            for (int r = 0; r < rows.length; r++) {
                featuresTableModel.setValueAt(rows[r][1], r, 1);
                featuresTableModel.setValueAt(rows[r][2], r, 2);
            }
        }
    }

    public FeatureIQService getService() {
        return service;
    }

    public void selectModeAndDataset(OperatingMode mode, String datasetSubstring) {
        modeCombo.setSelectedItem(mode);
        if (service == null) {
            return;
        }
        try {
            List<String> files = service.listAvailableDatasets(mode.getPipelineType());
            sourceCombo.setModel(new DefaultComboBoxModel<>(files.toArray(String[]::new)));
            for (String f : files) {
                if (datasetSubstring == null || f.contains(datasetSubstring)) {
                    sourceCombo.setSelectedItem(f);
                    break;
                }
            }
        } catch (Exception ignored) {
        }
    }

    public void captureScreenshot(File outFile) throws Exception {
        BufferedImage img = new BufferedImage(getWidth(), getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        paintAll(g2);
        g2.dispose();
        outFile.getParentFile().mkdirs();
        ImageIO.write(img, "png", outFile);
    }

    public void selectBottomTab(int index) {
        if (bottomTabs != null && index >= 0 && index < bottomTabs.getTabCount()) {
            bottomTabs.setSelectedIndex(index);
        }
    }

    public void shutdown() {
        if (pollTimer != null) {
            pollTimer.stop();
        }
        pollExecutor.shutdownNow();
        if (embeddedMgmtServer != null) {
            embeddedMgmtServer.stop();
        }
        if (embeddedServer != null) {
            embeddedServer.shutdown();
        }
    }

    /**
     * Root panel inside the outer JScrollPane: tracks viewport width and stretches to viewport height
     * when content fits, while allowing vertical scrolling when zoomed to 175%–200%.
     */
    private static final class ScrollableRootPanel extends JPanel implements Scrollable {
        ScrollableRootPanel(BorderLayout layout) {
            super(layout);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Theme.scaled(24);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Theme.scaled(120);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            if (getParent() == null) {
                return true;
            }
            return getParent().getHeight() >= getMinimumSize().height;
        }
    }

    private record DashboardSnapshot(
            SystemStatusSnapshot status,
            double[] waveSamples,
            List<WaveformAnalysisRecord> recent,
            List<AnomalyEvent> anomalies,
            List<WaveformAnalysisRecord> history,
            Map<String, Integer> labelDistribution,
            WindowAnalysisSummary windowSummary,
            List<AggregatedAnomalyEvent> episodes,
            List<BaselineProfile> baselines,
            BaselineComparison baselineComparison,
            List<AnalysisReport> reports
    ) {
    }
}
