package com.featureiq.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * Live status snapshot exposed over Java RMI to the dashboard and CLI monitors.
 */
public class SystemStatusSnapshot implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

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
}
