package com.featureiq.dsp;

import com.featureiq.backend.Esp32SerialBridge;
import com.featureiq.backend.Esp32WifiBridge;
import com.featureiq.backend.Fiq1ProtocolParser;
import com.featureiq.backend.LocalManagementClient;
import com.featureiq.backend.LocalManagementServer;
import com.featureiq.backend.ManagementCrypto;
import com.featureiq.backend.WifiManagementModels;
import com.featureiq.db.InMemoryWaveformRepository;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.rmi.FeatureIQService;
import com.featureiq.rmi.FeatureIQServiceImpl;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class WifiProvisioningAndSecurityTest {

    @Test
    void redactionZerosBuffersAndPreventsPasswordLeakageInLogsAndRmi() throws Exception {
        String secret = "SuperS3cret\"Pass\\123!";
        byte[] cmdBytes = Fiq1ProtocolParser.buildSetWifiCommandBytes("LabAP", secret.toCharArray());
        String rawJson = new String(cmdBytes, StandardCharsets.UTF_8);
        assertTrue(rawJson.contains("\"cmd\":\"SET_WIFI\""));
        assertTrue(rawJson.contains("\"ssid\":\"LabAP\""));

        String redacted = Fiq1ProtocolParser.redactSensitiveCommand(rawJson);
        assertFalse(redacted.contains("SuperS3cret"));
        assertTrue(redacted.contains("\"[REDACTED]\""));

        Logger bridgeLogger = Logger.getLogger(Esp32SerialBridge.class.getName());
        List<String> capturedLogs = new ArrayList<>();
        Handler captureHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record != null && record.getMessage() != null) {
                    capturedLogs.add(record.getMessage());
                }
            }

            @Override public void flush() {}
            @Override public void close() {}
        };
        bridgeLogger.addHandler(captureHandler);
        try {
            Esp32SerialBridge failingBridge = new Esp32SerialBridge() {
                @Override
                public synchronized void sendCommand(String jsonCommand) {
                    // Simulate logging path using exact redaction helper on exception
                    Logger.getLogger(Esp32SerialBridge.class.getName()).warning(
                            "Simulated error: " + Fiq1ProtocolParser.redactSensitiveCommand(jsonCommand));
                }
            };
            failingBridge.sendCommand(rawJson);
            assertTrue(failingBridge.sendSensitiveCommand(cmdBytes) == false);
            // Sensitive buffer must be wiped to zero after sendSensitiveCommand
            for (byte b : cmdBytes) {
                assertEquals(0, b);
            }
            for (String msg : capturedLogs) {
                assertFalse(msg.contains("SuperS3cret"), "Logs must never contain plaintext passwords");
            }
        } finally {
            bridgeLogger.removeHandler(captureHandler);
        }

        // Verify unauthenticated RMI interface exposes zero password parameters
        for (Method m : FeatureIQService.class.getMethods()) {
            String name = m.getName().toLowerCase();
            assertFalse(name.contains("password") || name.contains("provision"),
                    "Credentials/provisioning must not traverse unauthenticated RMI: " + m.getName());
        }
    }

    @Test
    void localManagementChannelEncryptsAuthenticatesAndRestrictsRemoteHosts() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);

        assertTrue(ManagementCrypto.isTrustedSourceAddress(InetAddress.getByName("127.0.0.1"), false));
        assertFalse(ManagementCrypto.isTrustedSourceAddress(InetAddress.getByName("8.8.8.8"), false));
        assertFalse(ManagementCrypto.isTrustedSourceAddress(InetAddress.getByName("8.8.8.8"), true));
        assertFalse(ManagementCrypto.isTrustedSourceAddress(InetAddress.getByName("172.18.0.5"), false));
        assertTrue(ManagementCrypto.isTrustedSourceAddress(InetAddress.getByName("172.18.0.5"), true));

        ManagementCrypto crypto = new ManagementCrypto(key);
        long now = System.currentTimeMillis();
        assertTrue(crypto.acceptTimestampAndNonce(now, "nonce-1"));
        assertFalse(crypto.acceptTimestampAndNonce(now, "nonce-1"), "Duplicate nonce replay must fail");
        assertFalse(crypto.acceptTimestampAndNonce(now - 300_000L, "nonce-2"), "Stale timestamp must fail");

        FeatureIQServiceImpl service = new FeatureIQServiceImpl(new InMemoryWaveformRepository("mgmt-test"), false);
        LocalManagementServer server = LocalManagementServer.start("127.0.0.1", 0, false, key, service);
        try {
            LocalManagementClient client = new LocalManagementClient("127.0.0.1", server.getPort(), key);
            WifiManagementModels.WifiManagementStatus status = client.fetchStatus();
            assertNotNull(status);
            assertEquals("NONE", status.transportMode());

            // Wrong key must be rejected with HTTP 401
            byte[] wrongKey = new byte[32];
            new SecureRandom().nextBytes(wrongKey);
            LocalManagementClient badClient = new LocalManagementClient("127.0.0.1", server.getPort(), wrongKey);
            assertThrows(IllegalStateException.class, badClient::fetchStatus);
        } finally {
            server.stop();
            service.shutdown();
        }
    }

    @Test
    void usbProvisioningKeepsUsbAliveOnInvalidCredentialsAndHandsOverOnlyAfterEndpointVerify() throws Exception {
        try (ServerSocket tcpServer = new ServerSocket(0)) {
            int tcpPort = tcpServer.getLocalPort();
            AtomicBoolean associateWithWifi = new AtomicBoolean(false);

            Thread wirelessResponder = new Thread(() -> {
                while (!tcpServer.isClosed()) {
                    try (Socket client = tcpServer.accept();
                         BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream()));
                         PrintWriter out = new PrintWriter(client.getOutputStream(), true)) {
                        String line;
                        while ((line = in.readLine()) != null) {
                            if (line.contains("PING") || line.contains("START")) {
                                out.println("{\"proto\":\"FIQ1\",\"type\":\"STATUS\",\"deviceId\":\"ESP32-INMP441-01\","
                                        + "\"status\":\"STREAMING\",\"streaming\":true,\"wifiConnected\":true,"
                                        + "\"ip\":\"127.0.0.1\",\"tcpPort\":" + tcpPort + ",\"rssi\":-46}");
                            }
                            if (line.contains("START")) {
                                Thread.sleep(450);
                                break;
                            }
                        }
                    } catch (Exception ignored) {
                        if (tcpServer.isClosed()) break;
                    }
                }
            }, "Test-MockEsp32Wifi");
            wirelessResponder.setDaemon(true);
            wirelessResponder.start();

            FakeSerialBridge fakeUsb = new FakeSerialBridge("ttyACM0", tcpPort, associateWithWifi);
            Esp32WifiBridge wifiBridge = new Esp32WifiBridge(0);
            FeatureIQServiceImpl service = new FeatureIQServiceImpl(
                    new InMemoryWaveformRepository("handover-test"), false, wifiBridge, fakeUsb);

            try {
                // Start live USB acquisition first
                assertTrue(service.startLiveAcquisition("ttyACM0"));
                assertTrue(fakeUsb.isConnected());

                // 1. Simulate wrong credentials -> USB MUST remain connected uninterrupted
                associateWithWifi.set(false);
                WifiManagementModels.WifiActionOutcome failCreds =
                        service.provisionWifiOverUsb("LabNet", "WrongPass".toCharArray(), 1100L);
                assertFalse(failCreds.success());
                assertEquals("WIFI_ASSOC_TIMEOUT", failCreds.code());
                assertTrue(fakeUsb.isConnected(), "USB streaming must remain active on failed Wi-Fi association");

                // 2. Simulate valid association -> StatusInfo populates, endpoint probed, switches cleanly to Wi-Fi
                associateWithWifi.set(true);
                WifiManagementModels.WifiActionOutcome okHandover =
                        service.provisionWifiOverUsb("LabNet", "GoodPass123".toCharArray(), 2500L);
                assertTrue(okHandover.success(), "Expected successful handover: " + okHandover.message());
                assertEquals("WIFI_CONNECTED", okHandover.code());
                assertTrue(wifiBridge.isConnected());
                assertFalse(fakeUsb.isConnected());

                // 3. Disconnect Wi-Fi gracefully -> restores USB fallback automatically
                WifiManagementModels.WifiActionOutcome disc = service.disconnectWifiGracefully();
                assertTrue(disc.success());
                assertEquals("WIFI_DISCONNECTED_USB_RESTORED", disc.code());
                assertTrue(fakeUsb.isConnected(), "USB fallback must be restored automatically on Wi-Fi disconnect");

                // 4. CLEAR_WIFI -> transmits CLEAR_WIFI over active USB without dropping USB
                WifiManagementModels.WifiActionOutcome cleared = service.clearSavedWifiOverUsb();
                assertTrue(cleared.success());
                assertEquals("WIFI_CLEARED", cleared.code());
                assertTrue(fakeUsb.sawClearWifi.get());
                assertTrue(fakeUsb.isConnected(), "CLEAR_WIFI must not interrupt USB acquisition");
            } finally {
                service.shutdown();
            }
        }
    }

    @Test
    void failedWirelessHandoverRestoresActiveUsbFallbackAutomatically() throws Exception {
        int mockPort = 47995;
        FakeSerialBridge fakeUsb = new FakeSerialBridge("ttyACM0", mockPort, new AtomicBoolean(true));
        AtomicInteger connectCalls = new AtomicInteger(0);

        Esp32WifiBridge probeOkHandoverFailWifi = new Esp32WifiBridge(0) {
            @Override
            public Fiq1ProtocolParser.StatusInfo probeEndpoint(String ip, int port, int timeoutMs) {
                return new Fiq1ProtocolParser.StatusInfo(
                        "ESP32-INMP441-01", "READY", true, true, ip, port, -52);
            }

            @Override
            public synchronized boolean connect(
                    String hostIp,
                    int port,
                    String sessionId,
                    BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
                    Consumer<String> onStatusUpdate,
                    Runnable onDisconnected) {
                connectCalls.incrementAndGet();
                return false; // Simulate handover failure right at stream switch
            }
        };

        FeatureIQServiceImpl service = new FeatureIQServiceImpl(
                new InMemoryWaveformRepository("rollback-test"), false, probeOkHandoverFailWifi, fakeUsb);
        try {
            assertTrue(service.startLiveAcquisition("ttyACM0"));
            assertTrue(fakeUsb.isConnected());

            WifiManagementModels.WifiActionOutcome outcome =
                    service.connectWifiWithVerification("192.168.1.77", mockPort);
            assertFalse(outcome.success());
            assertEquals("HANDOVER_RESTORED_USB", outcome.code());
            assertEquals(1, connectCalls.get());
            assertTrue(fakeUsb.isConnected(), "USB acquisition must be restored automatically on failed handover");
        } finally {
            service.shutdown();
        }
    }

    private static final class FakeSerialBridge extends Esp32SerialBridge {
        private final String portName;
        private final int wifiPort;
        private final AtomicBoolean wifiAssociateFlag;
        private final AtomicBoolean connected = new AtomicBoolean(false);
        final AtomicBoolean sawClearWifi = new AtomicBoolean(false);
        private volatile Fiq1ProtocolParser.StatusInfo statusInfo;

        FakeSerialBridge(String portName, int wifiPort, AtomicBoolean wifiAssociateFlag) {
            this.portName = portName;
            this.wifiPort = wifiPort;
            this.wifiAssociateFlag = wifiAssociateFlag;
        }

        @Override
        public List<String> listAvailablePorts() {
            return List.of(portName);
        }

        @Override
        public ProbeResult probeFiq1Port(String portSpec) {
            return new ProbeResult(ProbeStatus.MATCHED_FIQ1, portName, "ESP32-INMP441-01");
        }

        @Override
        public synchronized boolean connect(
                String portName,
                String sessionId,
                BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
                Consumer<String> onStatusUpdate,
                Runnable onDisconnected) {
            this.connected.set(true);
            refreshStatus();
            return true;
        }

        @Override
        public synchronized boolean sendSensitiveCommand(byte[] utf8JsonCommandWithNewline) {
            try {
                return connected.get();
            } finally {
                java.util.Arrays.fill(utf8JsonCommandWithNewline, (byte) 0);
            }
        }

        @Override
        public synchronized void sendCommand(String jsonCommand) {
            if (jsonCommand != null && jsonCommand.contains("CLEAR_WIFI")) {
                sawClearWifi.set(true);
                wifiAssociateFlag.set(false);
            }
            refreshStatus();
        }

        @Override
        public void requestStatusRefresh() {
            refreshStatus();
        }

        private void refreshStatus() {
            boolean up = wifiAssociateFlag.get();
            this.statusInfo = new Fiq1ProtocolParser.StatusInfo(
                    "ESP32-INMP441-01",
                    "STREAMING",
                    true,
                    up,
                    up ? "127.0.0.1" : "",
                    wifiPort,
                    up ? -46 : 0
            );
        }

        @Override
        public synchronized void disconnect() {
            this.connected.set(false);
        }

        @Override
        public boolean isConnected() {
            return connected.get();
        }

        @Override
        public String getConnectedPortName() {
            return connected.get() ? portName : "";
        }

        @Override
        public Fiq1ProtocolParser.StatusInfo getLatestStatusInfo() {
            return statusInfo;
        }
    }
}
