package com.featureiq.backend;

import java.util.List;

/**
 * Credential-free Wi-Fi management status and action outcomes shared between
 * {@link LocalManagementServer} and {@link LocalManagementClient}.
 */
public final class WifiManagementModels {

    private WifiManagementModels() {
    }

    public record WifiManagementStatus(
            String transportMode,
            boolean usbConnected,
            String usbPort,
            boolean wifiStreamConnected,
            String wifiStreamEndpoint,
            Fiq1ProtocolParser.StatusInfo deviceStatusInfo,
            List<String> discoveredEndpoints,
            String lastError) {
    }

    public record WifiActionOutcome(
            boolean success,
            String code,
            String message,
            WifiManagementStatus status) {
    }

    public interface WifiControlHandler {
        WifiManagementStatus getWifiManagementStatus();

        WifiActionOutcome provisionWifiOverUsb(String ssid, char[] password);

        WifiActionOutcome connectWifiWithVerification(String ip, int port);

        WifiActionOutcome disconnectWifiGracefully();

        WifiActionOutcome clearSavedWifiOverUsb();
    }
}
