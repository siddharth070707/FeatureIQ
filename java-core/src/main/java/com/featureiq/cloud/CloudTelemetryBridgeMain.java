package com.featureiq.cloud;

import com.featureiq.backend.Esp32SerialBridge;
import com.featureiq.backend.Esp32WifiBridge;
import com.featureiq.backend.Fiq1ProtocolParser;
import com.featureiq.util.FeatureIQLogger;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Lightweight standalone USB/Wi-Fi ESP32-to-Cloud HTTPS telemetry bridge.
 * Connects to a local ESP32 over USB serial ({@code /dev/ttyACM*}) or LAN Wi-Fi
 * and forwards real hardware frames securely over outbound HTTPS without port forwarding.
 */
public class CloudTelemetryBridgeMain {

    private static final Logger LOG = FeatureIQLogger.getLogger(CloudTelemetryBridgeMain.class);

    public static void main(String[] args) {
        String cloudUrl = System.getenv("FEATUREIQ_CLOUD_URL");
        String token = System.getenv("FEATUREIQ_TELEMETRY_TOKEN");
        if (cloudUrl == null || cloudUrl.isBlank() || token == null || token.isBlank()) {
            System.err.println("ERROR: Set FEATUREIQ_CLOUD_URL and FEATUREIQ_TELEMETRY_TOKEN before launching CloudTelemetryBridgeMain.");
            System.exit(1);
        }

        CloudTelemetryUplink uplink = CloudTelemetryUplink.fromEnvironment();
        Esp32WifiBridge wifi = new Esp32WifiBridge();
        Esp32SerialBridge serial = new Esp32SerialBridge();
        AtomicBoolean running = new AtomicBoolean(true);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            running.set(false);
            wifi.shutdown();
            serial.disconnect();
            uplink.close();
        }));

        wifi.startDiscovery();
        LOG.info("Standalone FeatureIQ ESP32 -> Cloud bridge started. Target: " + cloudUrl);

        while (running.get()) {
            try {
                if (!wifi.isConnected() && !serial.isConnected()) {
                    boolean attached = false;
                    for (Fiq1ProtocolParser.DiscoveryBeacon b : wifi.getDiscoveredDevices()) {
                        if (wifi.connect(b.ip(), b.tcpPort(), "CLOUD-WIFI",
                                (f, cls) -> uplink.enqueueIfLive(f, "WIFI_TO_CLOUD", wifi.getLastRssi()),
                                s -> {}, () -> LOG.info("Wi-Fi ESP32 disconnected; awaiting reconnect."))) {
                            LOG.info("Connected to ESP32 over Wi-Fi (" + b.endpoint() + ") -> forwarding to cloud.");
                            attached = true;
                            break;
                        }
                    }
                    if (!attached) {
                        String manualIp = wifi.getManualIpOverride();
                        if (manualIp != null && !manualIp.isBlank()
                                && wifi.probeEndpoint(manualIp, wifi.getManualPortOverride(), 900) != null) {
                            attached = wifi.connect(manualIp, wifi.getManualPortOverride(), "CLOUD-WIFI",
                                    (f, cls) -> uplink.enqueueIfLive(f, "WIFI_TO_CLOUD", wifi.getLastRssi()),
                                    s -> {}, () -> LOG.info("Manual Wi-Fi ESP32 disconnected."));
                        }
                    }
                    if (!attached) {
                        for (String port : serial.listAvailablePorts()) {
                            Esp32SerialBridge.ProbeResult probe = serial.probeFiq1Port(port);
                            if (probe.status() == Esp32SerialBridge.ProbeStatus.MATCHED_FIQ1
                                    && serial.connect(probe.portName(), "CLOUD-USB",
                                    (f, cls) -> uplink.enqueueIfLive(f, "USB_TO_CLOUD", 0),
                                    s -> {}, () -> LOG.info("USB ESP32 disconnected; awaiting hot-plug."))) {
                                LOG.info("Connected to ESP32 over USB (" + probe.portName() + ") -> forwarding to cloud.");
                                break;
                            }
                        }
                    }
                }
                Thread.sleep(2000L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
