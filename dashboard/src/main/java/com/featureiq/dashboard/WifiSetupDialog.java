package com.featureiq.dashboard;

import com.featureiq.backend.Fiq1ProtocolParser;
import com.featureiq.backend.LocalManagementClient;
import com.featureiq.backend.WifiManagementModels;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Dark-themed, HiDPI-aware Swing Wi-Fi Setup Dialog for FeatureIQ.
 * Provisions ESP32 credentials via SET_WIFI over USB using an AES-256-GCM authenticated
 * local management endpoint (never exposing passwords over unauthenticated RMI), displays
 * live {@link Fiq1ProtocolParser.StatusInfo} (connection state, IP, RSSI, TCP port),
 * preserves UDP discovery & manual IP connect, and coordinates safe USB fallback/rollback.
 */
public class WifiSetupDialog extends JDialog {

    private final LocalManagementClient mgmtClient;
    private final Runnable onStateChanged;

    private final JLabel statusValueLabel = new JLabel("Checking ESP32 & Wi-Fi state...");
    private final JLabel ipValueLabel = new JLabel("--");
    private final JLabel rssiPortValueLabel = new JLabel("--");
    private final JLabel usbValueLabel = new JLabel("--");

    private final JTextField ssidField = new JTextField(22);
    private final JPasswordField passwordField = new JPasswordField(22);
    private final JCheckBox showPasswordCheck = new JCheckBox("Show password");

    private final JComboBox<String> discoveredCombo = new JComboBox<>();
    private final JTextField manualIpField = new JTextField("192.168.4.1", 16);
    private final JTextField portField = new JTextField("47891", 6);

    private final JTextArea logArea = new JTextArea(4, 40);

    private final JButton connectProvisionBtn = new JButton("Provision & Connect Wi-Fi");
    private final JButton connectIpBtn = new JButton("Connect Selected / Manual IP");
    private final JButton disconnectBtn = new JButton("Disconnect Wi-Fi");
    private final JButton clearWifiBtn = new JButton("Clear Saved Wi-Fi");
    private final JButton refreshBtn = new JButton("Refresh");
    private final JButton closeBtn = new JButton("Close");

    private final char defaultEchoChar;

    public WifiSetupDialog(JFrame owner, LocalManagementClient mgmtClient, Runnable onStateChanged) {
        super(owner, "FeatureIQ — ESP32 Wi-Fi Provisioning & Wireless Setup", true);
        this.mgmtClient = mgmtClient;
        this.onStateChanged = onStateChanged;
        this.defaultEchoChar = passwordField.getEchoChar();

        buildUi();
        wireActions();
        setMinimumSize(new Dimension(Theme.scaled(640), Theme.scaled(540)));
        pack();
        setLocationRelativeTo(owner);
        refreshStatusAsync();
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBackground(Theme.BG_WINDOW);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        // Top Live Status Card
        JPanel statusCard = new JPanel(new GridBagLayout());
        statusCard.setBackground(Theme.BG_CARD);
        statusCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)));
        GridBagConstraints sc = new GridBagConstraints();
        sc.insets = new Insets(4, 6, 4, 10);
        sc.anchor = GridBagConstraints.WEST;
        sc.fill = GridBagConstraints.HORIZONTAL;

        addStatusRow(statusCard, sc, 0, "Connection Status:", statusValueLabel);
        addStatusRow(statusCard, sc, 1, "Detected ESP32 IP:", ipValueLabel);
        addStatusRow(statusCard, sc, 2, "TCP Port / RSSI:", rssiPortValueLabel);
        addStatusRow(statusCard, sc, 3, "USB Serial Channel:", usbValueLabel);

        // Center Form Panel
        JPanel formCard = new JPanel(new GridBagLayout());
        formCard.setBackground(Theme.BG_CARD);
        formCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        GridBagConstraints fc = new GridBagConstraints();
        fc.insets = new Insets(5, 6, 5, 6);
        fc.anchor = GridBagConstraints.WEST;
        fc.fill = GridBagConstraints.HORIZONTAL;

        JLabel provHeader = new JLabel("1. USB Wi-Fi Provisioning (SET_WIFI via AES-256-GCM Local Endpoint)");
        provHeader.setFont(Theme.fontUiBold());
        provHeader.setForeground(Theme.ACCENT_TEAL);
        fc.gridx = 0; fc.gridy = 0; fc.gridwidth = 3;
        formCard.add(provHeader, fc);

        fc.gridwidth = 1;
        fc.gridy = 1; fc.gridx = 0; fc.weightx = 0;
        formCard.add(styledLabel("Wi-Fi SSID:"), fc);
        fc.gridx = 1; fc.gridwidth = 2; fc.weightx = 1.0;
        styleTextField(ssidField);
        formCard.add(ssidField, fc);

        fc.gridwidth = 1;
        fc.gridy = 2; fc.gridx = 0; fc.weightx = 0;
        formCard.add(styledLabel("Wi-Fi Password:"), fc);
        fc.gridx = 1; fc.weightx = 1.0;
        styleTextField(passwordField);
        formCard.add(passwordField, fc);

        fc.gridx = 2; fc.weightx = 0;
        showPasswordCheck.setOpaque(false);
        showPasswordCheck.setForeground(Theme.TEXT_SECONDARY);
        showPasswordCheck.setFont(Theme.fontUi());
        formCard.add(showPasswordCheck, fc);

        JPanel provActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        provActions.setOpaque(false);
        styleButton(connectProvisionBtn, Theme.STATUS_OK);
        styleButton(disconnectBtn, Theme.STATUS_WARN);
        styleButton(clearWifiBtn, Theme.STATUS_ERR);
        provActions.add(connectProvisionBtn);
        provActions.add(disconnectBtn);
        provActions.add(clearWifiBtn);
        fc.gridy = 3; fc.gridx = 0; fc.gridwidth = 3;
        formCard.add(provActions, fc);

        fc.gridy = 4; fc.gridx = 0; fc.gridwidth = 3;
        JSeparator sep = new JSeparator(SwingConstants.HORIZONTAL);
        sep.setForeground(Theme.BORDER);
        formCard.add(sep, fc);

        JLabel directHeader = new JLabel("2. UDP Discovery & Direct Manual IP Connect (Preserved Fallback)");
        directHeader.setFont(Theme.fontUiBold());
        directHeader.setForeground(Theme.ACCENT_BLUE);
        fc.gridy = 5; fc.gridx = 0; fc.gridwidth = 3;
        formCard.add(directHeader, fc);

        fc.gridwidth = 1;
        fc.gridy = 6; fc.gridx = 0; fc.weightx = 0;
        formCard.add(styledLabel("Discovered Beacons:"), fc);
        fc.gridx = 1; fc.gridwidth = 2; fc.weightx = 1.0;
        discoveredCombo.setBackground(Theme.BG_ELEVATED);
        discoveredCombo.setForeground(Theme.TEXT_PRIMARY);
        discoveredCombo.setFont(Theme.fontMono());
        formCard.add(discoveredCombo, fc);

        fc.gridwidth = 1;
        fc.gridy = 7; fc.gridx = 0; fc.weightx = 0;
        formCard.add(styledLabel("Manual IP / Port:"), fc);
        JPanel ipPortRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        ipPortRow.setOpaque(false);
        styleTextField(manualIpField);
        styleTextField(portField);
        styleButton(connectIpBtn, Theme.ACCENT_PURPLE);
        ipPortRow.add(manualIpField);
        ipPortRow.add(styledLabel(":"));
        ipPortRow.add(portField);
        ipPortRow.add(connectIpBtn);
        fc.gridx = 1; fc.gridwidth = 2; fc.weightx = 1.0;
        formCard.add(ipPortRow, fc);

        // Activity & Feedback Box
        logArea.setEditable(false);
        logArea.setLineWrap(true);
        logArea.setWrapStyleWord(true);
        logArea.setBackground(Theme.BG_ELEVATED);
        logArea.setForeground(Theme.TEXT_PRIMARY);
        logArea.setFont(Theme.fontMono());
        javax.swing.border.TitledBorder logBorder = BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                "Provisioning & Handover Status (Credentials Redacted)");
        logBorder.setTitleColor(Theme.TEXT_SECONDARY);
        logBorder.setTitleFont(Theme.fontUiBold());
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(logBorder);

        JPanel centerWrap = new JPanel(new BorderLayout(0, 10));
        centerWrap.setOpaque(false);
        centerWrap.add(formCard, BorderLayout.NORTH);
        centerWrap.add(logScroll, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 2));
        footer.setOpaque(false);
        styleButton(refreshBtn, Theme.ACCENT_BLUE);
        styleButton(closeBtn, Theme.TEXT_SECONDARY);
        footer.add(refreshBtn);
        footer.add(closeBtn);

        root.add(statusCard, BorderLayout.NORTH);
        root.add(centerWrap, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);
        setContentPane(root);
    }

    private void addStatusRow(JPanel panel, GridBagConstraints gc, int row, String label, JLabel valueLbl) {
        gc.gridy = row;
        gc.gridx = 0;
        gc.weightx = 0;
        panel.add(styledLabel(label), gc);
        gc.gridx = 1;
        gc.weightx = 1.0;
        valueLbl.setForeground(Theme.TEXT_PRIMARY);
        valueLbl.setFont(Theme.fontMonoBold());
        panel.add(valueLbl, gc);
    }

    private JLabel styledLabel(String text) {
        JLabel lbl = new JLabel(text);
        lbl.setForeground(Theme.TEXT_SECONDARY);
        lbl.setFont(Theme.fontUiBold());
        return lbl;
    }

    private void styleTextField(JTextField field) {
        field.setBackground(Theme.BG_ELEVATED);
        field.setForeground(Theme.TEXT_PRIMARY);
        field.setCaretColor(Theme.TEXT_PRIMARY);
        field.setFont(Theme.fontMono());
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
    }

    private void styleButton(JButton btn, Color accent) {
        btn.setBackground(Theme.BG_ELEVATED);
        btn.setForeground(accent);
        btn.setFont(Theme.fontUiBold());
        btn.setFocusPainted(false);
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(accent),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)));
    }

    private void wireActions() {
        showPasswordCheck.addActionListener(e ->
                passwordField.setEchoChar(showPasswordCheck.isSelected() ? (char) 0 : defaultEchoChar));

        discoveredCombo.addActionListener(e -> {
            Object sel = discoveredCombo.getSelectedItem();
            if (sel instanceof String s && !s.startsWith("(")) {
                String cleaned = s.replaceFirst("^WIFI(?:_MANUAL)?:\\s*", "");
                String hostPort = cleaned.split("\\s+")[0];
                String[] parts = hostPort.split(":");
                if (parts.length >= 1 && !parts[0].isBlank()) {
                    manualIpField.setText(parts[0].trim());
                }
                if (parts.length >= 2) {
                    portField.setText(parts[1].trim());
                }
            }
        });

        refreshBtn.addActionListener(e -> refreshStatusAsync());
        closeBtn.addActionListener(e -> dispose());

        connectProvisionBtn.addActionListener(e -> {
            String ssid = ssidField.getText().trim();
            char[] passChars = passwordField.getPassword();
            if (ssid.isEmpty()) {
                Arrays.fill(passChars, '\0');
                setFeedback("Enter a non-empty Wi-Fi SSID to provision via USB.", Theme.STATUS_WARN);
                return;
            }
            setBusy(true, "Sending SET_WIFI over USB and verifying FIQ1 wireless endpoint...");
            new SwingWorker<WifiManagementModels.WifiActionOutcome, Void>() {
                @Override
                protected WifiManagementModels.WifiActionOutcome doInBackground() throws Exception {
                    try {
                        return mgmtClient.provisionWifi(ssid, passChars);
                    } finally {
                        Arrays.fill(passChars, '\0');
                    }
                }

                @Override
                protected void done() {
                    handleOutcome(this);
                }
            }.execute();
        });

        connectIpBtn.addActionListener(e -> {
            String ip = manualIpField.getText().trim();
            int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (NumberFormatException ex) {
                setFeedback("Invalid TCP port number.", Theme.STATUS_ERR);
                return;
            }
            setBusy(true, "Probing FIQ1 endpoint at " + ip + ":" + port + " before switching transport...");
            new SwingWorker<WifiManagementModels.WifiActionOutcome, Void>() {
                @Override
                protected WifiManagementModels.WifiActionOutcome doInBackground() throws Exception {
                    return mgmtClient.connectIp(ip, port);
                }

                @Override
                protected void done() {
                    handleOutcome(this);
                }
            }.execute();
        });

        disconnectBtn.addActionListener(e -> {
            setBusy(true, "Disconnecting wireless stream and restoring USB fallback if attached...");
            new SwingWorker<WifiManagementModels.WifiActionOutcome, Void>() {
                @Override
                protected WifiManagementModels.WifiActionOutcome doInBackground() throws Exception {
                    return mgmtClient.disconnectWifi();
                }

                @Override
                protected void done() {
                    handleOutcome(this);
                }
            }.execute();
        });

        clearWifiBtn.addActionListener(e -> {
            setBusy(true, "Clearing saved ESP32 NVS Wi-Fi credentials via CLEAR_WIFI...");
            new SwingWorker<WifiManagementModels.WifiActionOutcome, Void>() {
                @Override
                protected WifiManagementModels.WifiActionOutcome doInBackground() throws Exception {
                    return mgmtClient.clearSavedWifi();
                }

                @Override
                protected void done() {
                    handleOutcome(this);
                }
            }.execute();
        });
    }

    private void refreshStatusAsync() {
        setBusy(true, "Querying trusted local management endpoint...");
        new SwingWorker<WifiManagementModels.WifiManagementStatus, Void>() {
            @Override
            protected WifiManagementModels.WifiManagementStatus doInBackground() throws Exception {
                return mgmtClient.fetchStatus();
            }

            @Override
            protected void done() {
                setBusy(false, null);
                try {
                    applyStatus(get());
                } catch (Exception ex) {
                    setFeedback("Management endpoint unavailable: " + ex.getMessage(), Theme.STATUS_ERR);
                }
            }
        }.execute();
    }

    private void handleOutcome(SwingWorker<WifiManagementModels.WifiActionOutcome, Void> worker) {
        setBusy(false, null);
        try {
            WifiManagementModels.WifiActionOutcome out = worker.get();
            if (out.status() != null) {
                applyStatus(out.status());
            }
            setFeedback(out.message(), out.success() ? Theme.STATUS_OK : Theme.STATUS_WARN);
            if (onStateChanged != null) {
                onStateChanged.run();
            }
        } catch (Exception ex) {
            setFeedback("Operation failed: " + ex.getMessage(), Theme.STATUS_ERR);
        }
    }

    private void applyStatus(WifiManagementModels.WifiManagementStatus st) {
        if (st == null) {
            return;
        }
        Fiq1ProtocolParser.StatusInfo dev = st.deviceStatusInfo();
        boolean devWifiUp = dev != null && dev.wifiConnected();
        String detectedIp = (dev != null && dev.ip() != null && !dev.ip().isBlank()) ? dev.ip() : "--";
        int tcpPort = dev != null && dev.tcpPort() > 0 ? dev.tcpPort() : 47891;
        int rssi = dev != null ? dev.rssi() : 0;

        String statusSummary;
        Color statusColor;
        if (st.wifiStreamConnected()) {
            statusSummary = "CONNECTED (Wi-Fi Live: " + st.wifiStreamEndpoint() + ")";
            statusColor = Theme.STATUS_OK;
        } else if (devWifiUp && st.usbConnected()) {
            statusSummary = "WIFI READY ON ESP32 (USB Streaming Active)";
            statusColor = Theme.ACCENT_BLUE;
        } else if (st.usbConnected()) {
            statusSummary = "USB CONNECTED (" + st.usbPort() + " | Wi-Fi Standby/Unassociated)";
            statusColor = Theme.STATUS_WARN;
        } else {
            statusSummary = "DISCONNECTED / WAITING FOR ESP32";
            statusColor = Theme.TEXT_SECONDARY;
        }
        statusValueLabel.setText(statusSummary);
        statusValueLabel.setForeground(statusColor);

        ipValueLabel.setText(detectedIp);
        if (!"--".equals(detectedIp)) {
            manualIpField.setText(detectedIp);
        }
        rssiPortValueLabel.setText(tcpPort + (rssi != 0 ? (" | RSSI " + rssi + " dBm") : " | RSSI --"));
        usbValueLabel.setText(st.usbConnected() ? ("ACTIVE (" + st.usbPort() + ")") : "NOT CONNECTED");

        List<String> items = new ArrayList<>();
        if (st.discoveredEndpoints() != null && !st.discoveredEndpoints().isEmpty()) {
            items.addAll(st.discoveredEndpoints());
        } else {
            items.add("(No UDP discovery beacons received yet)");
        }
        discoveredCombo.setModel(new DefaultComboBoxModel<>(items.toArray(String[]::new)));
    }

    private void setBusy(boolean busy, String statusMsg) {
        connectProvisionBtn.setEnabled(!busy);
        connectIpBtn.setEnabled(!busy);
        disconnectBtn.setEnabled(!busy);
        clearWifiBtn.setEnabled(!busy);
        refreshBtn.setEnabled(!busy);
        if (statusMsg != null) {
            setFeedback(statusMsg, Theme.ACCENT_BLUE);
        }
    }

    private void setFeedback(String message, Color color) {
        logArea.setForeground(color);
        logArea.setText(message == null ? "" : message);
    }
}
