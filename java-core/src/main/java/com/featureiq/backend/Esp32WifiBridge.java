package com.featureiq.backend;

import com.featureiq.model.ClassificationResult;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.util.FeatureIQLogger;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Primary wireless Wi-Fi TCP bridge + UDP discovery client for ESP32-WROOM-32 + INMP441.
 * Supports automatic LAN UDP discovery (port 47890), manual IP fallback (port 47891),
 * FIQ1 PING handshake verification, and resilient disconnect/reconnect recovery.
 */
public class Esp32WifiBridge {

    private static final Logger LOG = FeatureIQLogger.getLogger(Esp32WifiBridge.class);

    public static final int DEFAULT_DISCOVERY_PORT = 47890;
    public static final int DEFAULT_STREAM_PORT = 47891;
    private static final long BEACON_TTL_MS = 9_000L;

    private final int discoveryPort;
    private final Map<String, Fiq1ProtocolParser.DiscoveryBeacon> discoveredDevices = new ConcurrentHashMap<>();

    private volatile DatagramSocket discoverySocket;
    private volatile Thread discoveryThread;
    private volatile boolean discoveryRunning = false;

    private volatile Socket activeSocket;
    private volatile OutputStream activeOutput;
    private volatile Thread readerThread;
    private volatile boolean streamingRunning = false;

    private volatile String connectedEndpoint = "";
    private volatile String lastStatus = "WAITING_FOR_DEVICE";
    private volatile String lastError = "";
    private volatile int lastRssi = 0;
    private volatile Fiq1ProtocolParser.StatusInfo latestStatusInfo;
    private volatile String manualIpOverride = "";
    private volatile int manualPortOverride = DEFAULT_STREAM_PORT;

    public Esp32WifiBridge() {
        this(parsePortEnv("FEATUREIQ_ESP32_DISCOVERY_PORT", DEFAULT_DISCOVERY_PORT));
        String envHost = System.getenv("FEATUREIQ_ESP32_WIFI_HOST");
        int envPort = parsePortEnv("FEATUREIQ_ESP32_WIFI_PORT", DEFAULT_STREAM_PORT);
        if (envHost != null && !envHost.isBlank()) {
            this.manualIpOverride = envHost.trim();
            this.manualPortOverride = envPort;
        }
    }

    public Esp32WifiBridge(int discoveryPort) {
        this.discoveryPort = discoveryPort;
    }

    private static int parsePortEnv(String name, int fallback) {
        String raw = System.getenv(name);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public synchronized void startDiscovery() {
        if (discoveryRunning) {
            return;
        }
        discoveryRunning = true;
        discoveryThread = new Thread(this::discoveryLoop, "FeatureIQ-WifiDiscovery");
        discoveryThread.setDaemon(true);
        discoveryThread.start();
    }

    public synchronized void stopDiscovery() {
        discoveryRunning = false;
        DatagramSocket ds = discoverySocket;
        discoverySocket = null;
        if (ds != null) {
            ds.close();
        }
        if (discoveryThread != null) {
            discoveryThread.interrupt();
        }
    }

    private void discoveryLoop() {
        byte[] buf = new byte[1024];
        while (discoveryRunning) {
            try (DatagramSocket sock = new DatagramSocket(null)) {
                sock.setReuseAddress(true);
                sock.setBroadcast(true);
                sock.bind(new InetSocketAddress(discoveryPort));
                sock.setSoTimeout(1000);
                this.discoverySocket = sock;

                while (discoveryRunning && !sock.isClosed()) {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    try {
                        sock.receive(pkt);
                        String payload = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                        String senderIp = pkt.getAddress() != null ? pkt.getAddress().getHostAddress() : "";
                        Fiq1ProtocolParser.DiscoveryBeacon beacon =
                                Fiq1ProtocolParser.parseDiscoveryBeacon(payload, senderIp);
                        if (beacon != null) {
                            discoveredDevices.put(beacon.endpoint(), beacon);
                        }
                    } catch (SocketTimeoutException ignored) {
                        pruneExpiredBeacons();
                    }
                }
            } catch (Exception e) {
                if (discoveryRunning) {
                    LOG.log(Level.FINE, "Wi-Fi UDP discovery listener retry on port " + discoveryPort, e);
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } finally {
                this.discoverySocket = null;
            }
        }
    }

    private void pruneExpiredBeacons() {
        long cutoff = System.currentTimeMillis() - BEACON_TTL_MS;
        discoveredDevices.entrySet().removeIf(e -> e.getValue().seenAtMillis() < cutoff);
    }

    public void clearDiscoveredDevices() {
        discoveredDevices.clear();
    }

    public List<Fiq1ProtocolParser.DiscoveryBeacon> getDiscoveredDevices() {
        pruneExpiredBeacons();
        List<Fiq1ProtocolParser.DiscoveryBeacon> list = new ArrayList<>(discoveredDevices.values());
        list.sort(Comparator.comparingInt(Fiq1ProtocolParser.DiscoveryBeacon::rssi).reversed()
                .thenComparing(Fiq1ProtocolParser.DiscoveryBeacon::endpoint));
        return list;
    }

    public void setManualEndpoint(String ip, int port) {
        this.manualIpOverride = ip == null ? "" : ip.trim();
        this.manualPortOverride = port > 0 ? port : DEFAULT_STREAM_PORT;
    }

    public String getManualIpOverride() {
        return manualIpOverride;
    }

    public int getManualPortOverride() {
        return manualPortOverride;
    }

    /**
     * Probes an IP:port over TCP using the FIQ1 PING handshake without leaving the socket open.
     */
    public Fiq1ProtocolParser.StatusInfo probeEndpoint(String ip, int port, int timeoutMs) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        int effectivePort = port > 0 ? port : DEFAULT_STREAM_PORT;
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress(ip.trim(), effectivePort), timeoutMs);
            sock.setSoTimeout(timeoutMs);
            OutputStream os = sock.getOutputStream();
            os.write("{\"cmd\":\"PING\"}\n".getBytes(StandardCharsets.UTF_8));
            os.flush();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))) {
                long deadline = System.currentTimeMillis() + timeoutMs;
                while (System.currentTimeMillis() < deadline) {
                    String line = reader.readLine();
                    if (line == null) {
                        break;
                    }
                    Fiq1ProtocolParser.StatusInfo info = Fiq1ProtocolParser.parseHandshakeLine(line);
                    if (info != null) {
                        return info;
                    }
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    public synchronized boolean connect(
            String hostIp,
            int port,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate,
            Runnable onDisconnected) {
        disconnect();
        if (hostIp == null || hostIp.isBlank()) {
            lastError = "No ESP32 Wi-Fi IP address provided";
            return false;
        }
        String cleanIp = hostIp.trim();
        int effectivePort = port > 0 ? port : DEFAULT_STREAM_PORT;

        try {
            Socket sock = new Socket();
            sock.connect(new InetSocketAddress(cleanIp, effectivePort), 2500);
            sock.setTcpNoDelay(true);
            sock.setSoTimeout(1500);
            OutputStream os = sock.getOutputStream();

            this.activeSocket = sock;
            this.activeOutput = os;
            this.connectedEndpoint = cleanIp + ":" + effectivePort;
            this.streamingRunning = true;
            this.lastStatus = "CONNECTED";
            this.lastError = "";

            sendCommand("{\"cmd\":\"START\"}");

            this.readerThread = new Thread(
                    () -> readLoop(sock, sessionId, onFrameReceived, onStatusUpdate, onDisconnected),
                    "FeatureIQ-WifiReader");
            this.readerThread.setDaemon(true);
            this.readerThread.start();
            return true;
        } catch (Exception e) {
            lastError = "Unable to connect ESP32 Wi-Fi at " + cleanIp + ":" + effectivePort + " (" + e.getMessage() + ")";
            lastStatus = "WIFI_CONNECT_FAILED";
            LOG.warning(lastError);
            return false;
        }
    }

    private void readLoop(
            Socket sock,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate,
            Runnable onDisconnected) {
        int consecutiveTimeouts = 0;
        String sourceLabel = "ESP32_INMP441_WIFI_" + connectedEndpoint;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))) {
            while (streamingRunning && !sock.isClosed()) {
                try {
                    String line = reader.readLine();
                    if (line == null) {
                        LOG.warning("ESP32 Wi-Fi TCP EOF detected (" + connectedEndpoint + "); disconnecting.");
                        break;
                    }
                    consecutiveTimeouts = 0;
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                        continue;
                    }
                    Fiq1ProtocolParser.parsePacket(
                            trimmed,
                            sessionId,
                            sourceLabel,
                            streamingRunning,
                            s -> this.lastStatus = s,
                            err -> this.lastError = err,
                            rssi -> this.lastRssi = rssi,
                            info -> this.latestStatusInfo = info,
                            () -> sendCommand("{\"cmd\":\"START\"}"),
                            onFrameReceived,
                            onStatusUpdate
                    );
                } catch (SocketTimeoutException timeoutEx) {
                    consecutiveTimeouts++;
                    if (consecutiveTimeouts == 2) {
                        sendCommand("{\"cmd\":\"PING\"}");
                    } else if (consecutiveTimeouts >= 4) {
                        LOG.warning("ESP32 Wi-Fi stream timed out (" + connectedEndpoint + "); disconnecting.");
                        break;
                    }
                }
            }
        } catch (Exception e) {
            if (streamingRunning) {
                lastError = "Wi-Fi stream interrupted: " + e.getMessage();
                lastStatus = "DISCONNECTED";
                LOG.log(Level.WARNING, lastError, e);
            }
        } finally {
            disconnect();
            if (onDisconnected != null) {
                onDisconnected.run();
            }
        }
    }

    public synchronized void sendCommand(String jsonCommand) {
        OutputStream os = this.activeOutput;
        if (os == null) {
            return;
        }
        try {
            os.write((jsonCommand + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Exception e) {
            LOG.log(Level.FINE, "Failed sending Wi-Fi command: " + Fiq1ProtocolParser.redactSensitiveCommand(jsonCommand), e);
        }
    }

    public synchronized void disconnect() {
        streamingRunning = false;
        Socket sock = this.activeSocket;
        OutputStream os = this.activeOutput;
        this.activeSocket = null;
        this.activeOutput = null;
        if (os != null) {
            try {
                os.write("{\"cmd\":\"STOP\"}\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception ignored) {
            }
        }
        if (sock != null) {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
        this.connectedEndpoint = "";
        this.lastRssi = 0;
        this.latestStatusInfo = null;
        if (!"WIFI_CONNECT_FAILED".equals(lastStatus)) {
            this.lastStatus = "WAITING_FOR_DEVICE";
        }
    }

    public boolean isConnected() {
        Socket sock = this.activeSocket;
        return sock != null && !sock.isClosed() && streamingRunning;
    }

    public String getConnectedEndpoint() {
        return connectedEndpoint;
    }

    public String getLastStatus() {
        return lastStatus;
    }

    public String getLastError() {
        return lastError;
    }

    public int getLastRssi() {
        return lastRssi;
    }

    public Fiq1ProtocolParser.StatusInfo getLatestStatusInfo() {
        return latestStatusInfo;
    }

    public void shutdown() {
        disconnect();
        stopDiscovery();
    }
}
