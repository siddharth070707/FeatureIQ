package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Live status snapshot exposed over Java RMI to the dashboard and CLI monitors.
 */
public class SystemStatusSnapshot implements Serializable {
    @Serial
    private static final long serialVersionUID = 3L;

    private final boolean esp32Connected;
    private final String serialPort;
    private final boolean rmiServerRunning;
    private final boolean databaseConnected;
    private final String databaseMode;
    private final OperatingMode activeMode;
    private final boolean acquisitionRunning;
    private final long framesProcessed;
    private final long anomaliesDetected;
    private final String activeSessionId;
    private final String activeDatasetName;
    private final String lastDeviceStatus;
    private final String lastError;
    private final String transportMode;
    private final boolean wifiConnected;
    private final String wifiEndpoint;
    private final int wifiRssi;
    private final long poisoningBlockedCount;
    private final long suppressedTransientCount;
    private final boolean baselineFrozen;
    private final double avgProcessingMicros;
    private final boolean buzzerEnabled;

    public SystemStatusSnapshot(
            boolean esp32Connected,
            String serialPort,
            boolean rmiServerRunning,
            boolean databaseConnected,
            String databaseMode,
            OperatingMode activeMode,
            boolean acquisitionRunning,
            long framesProcessed,
            long anomaliesDetected,
            String activeSessionId,
            String activeDatasetName,
            String lastDeviceStatus,
            String lastError) {
        this(esp32Connected, serialPort, rmiServerRunning, databaseConnected, databaseMode,
                activeMode, acquisitionRunning, framesProcessed, anomaliesDetected,
                activeSessionId, activeDatasetName, lastDeviceStatus, lastError,
                esp32Connected ? "USB" : "NONE", false, "", 0,
                0L, 0L, false, 0.0, false);
    }

    public SystemStatusSnapshot(
            boolean esp32Connected,
            String serialPort,
            boolean rmiServerRunning,
            boolean databaseConnected,
            String databaseMode,
            OperatingMode activeMode,
            boolean acquisitionRunning,
            long framesProcessed,
            long anomaliesDetected,
            String activeSessionId,
            String activeDatasetName,
            String lastDeviceStatus,
            String lastError,
            String transportMode,
            boolean wifiConnected,
            String wifiEndpoint,
            int wifiRssi) {
        this(esp32Connected, serialPort, rmiServerRunning, databaseConnected, databaseMode,
                activeMode, acquisitionRunning, framesProcessed, anomaliesDetected,
                activeSessionId, activeDatasetName, lastDeviceStatus, lastError,
                transportMode, wifiConnected, wifiEndpoint, wifiRssi,
                0L, 0L, false, 0.0, false);
    }

    public SystemStatusSnapshot(
            boolean esp32Connected,
            String serialPort,
            boolean rmiServerRunning,
            boolean databaseConnected,
            String databaseMode,
            OperatingMode activeMode,
            boolean acquisitionRunning,
            long framesProcessed,
            long anomaliesDetected,
            String activeSessionId,
            String activeDatasetName,
            String lastDeviceStatus,
            String lastError,
            String transportMode,
            boolean wifiConnected,
            String wifiEndpoint,
            int wifiRssi,
            long poisoningBlockedCount,
            long suppressedTransientCount,
            boolean baselineFrozen,
            double avgProcessingMicros,
            boolean buzzerEnabled) {
        this.esp32Connected = esp32Connected;
        this.serialPort = serialPort;
        this.rmiServerRunning = rmiServerRunning;
        this.databaseConnected = databaseConnected;
        this.databaseMode = databaseMode;
        this.activeMode = activeMode;
        this.acquisitionRunning = acquisitionRunning;
        this.framesProcessed = framesProcessed;
        this.anomaliesDetected = anomaliesDetected;
        this.activeSessionId = activeSessionId;
        this.activeDatasetName = activeDatasetName;
        this.lastDeviceStatus = lastDeviceStatus;
        this.lastError = lastError;
        this.transportMode = transportMode == null ? "NONE" : transportMode;
        this.wifiConnected = wifiConnected;
        this.wifiEndpoint = wifiEndpoint == null ? "" : wifiEndpoint;
        this.wifiRssi = wifiRssi;
        this.poisoningBlockedCount = poisoningBlockedCount;
        this.suppressedTransientCount = suppressedTransientCount;
        this.baselineFrozen = baselineFrozen;
        this.avgProcessingMicros = avgProcessingMicros;
        this.buzzerEnabled = buzzerEnabled;
    }

    public boolean isEsp32Connected() { return esp32Connected; }
    public String getSerialPort() { return serialPort; }
    public boolean isRmiServerRunning() { return rmiServerRunning; }
    public boolean isDatabaseConnected() { return databaseConnected; }
    public String getDatabaseMode() { return databaseMode; }
    public OperatingMode getActiveMode() { return activeMode; }
    public boolean isAcquisitionRunning() { return acquisitionRunning; }
    public long getFramesProcessed() { return framesProcessed; }
    public long getAnomaliesDetected() { return anomaliesDetected; }
    public String getActiveSessionId() { return activeSessionId; }
    public String getActiveDatasetName() { return activeDatasetName; }
    public String getLastDeviceStatus() { return lastDeviceStatus; }
    public String getLastError() { return lastError; }
    public String getTransportMode() { return transportMode; }
    public boolean isWifiConnected() { return wifiConnected; }
    public String getWifiEndpoint() { return wifiEndpoint; }
    public int getWifiRssi() { return wifiRssi; }
    public long getPoisoningBlockedCount() { return poisoningBlockedCount; }
    public long getSuppressedTransientCount() { return suppressedTransientCount; }
    public boolean isBaselineFrozen() { return baselineFrozen; }
    public double getAvgProcessingMicros() { return avgProcessingMicros; }
    public boolean isBuzzerEnabled() { return buzzerEnabled; }
}
