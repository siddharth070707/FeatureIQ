package com.featureiq.backend;

import com.fazecast.jSerialComm.SerialPort;
import com.fazecast.jSerialComm.SerialPortTimeoutException;
import com.featureiq.model.ClassificationResult;
import com.featureiq.model.WaveformSampleFrame;
import com.featureiq.util.FeatureIQLogger;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * USB Serial Bridge for ESP32-WROOM-32 + INMP441 using the FIQ1 line-delimited JSON protocol.
 * Supports automatic port discovery across ttyACM* and ttyUSB* devices (both bare-metal /dev
 * and Docker /host-dev) and safe hot-plug disconnect/reconnect handling.
 */
public class Esp32SerialBridge {

    private static final Logger LOG = FeatureIQLogger.getLogger(Esp32SerialBridge.class);
    public static final int DEFAULT_BAUD_RATE = 115200;

    public enum ProbeStatus {
        MATCHED_FIQ1,
        NOT_FIQ1,
        UNAVAILABLE
    }

    public record ProbeResult(ProbeStatus status, String portName, String deviceId) {
    }

    private volatile SerialPort activePort;
    private volatile Thread readerThread;
    private volatile boolean running = false;
    private volatile String lastStatus = "WAITING_FOR_DEVICE";
    private volatile String lastError = "";
    private volatile String connectedPortName = "";
    private volatile Fiq1ProtocolParser.StatusInfo latestStatusInfo;

    public static Path resolveSerialDirectory() {
        String override = System.getenv("FEATUREIQ_SERIAL_DEV_DIR");
        if (override != null && !override.isBlank() && Files.isDirectory(Path.of(override.trim()))) {
            return Path.of(override.trim());
        }
        Path hostDev = Path.of("/host-dev");
        if (Files.isDirectory(hostDev)) {
            return hostDev;
        }
        return Path.of("/dev");
    }

    public List<String> listAvailablePorts() {
        Map<String, String> portsByShortName = new LinkedHashMap<>();

        for (SerialPort sp : SerialPort.getCommPorts()) {
            String shortName = sp.getSystemPortName();
            if (isCandidateSerialName(shortName)) {
                String desc = sp.getDescriptivePortName();
                String label = (desc != null && !desc.isBlank()) ? shortName + " (" + desc + ")" : shortName;
                portsByShortName.putIfAbsent(shortName, label);
            }
        }

        Path devDir = resolveSerialDirectory();
        if (Files.isDirectory(devDir)) {
            try (Stream<Path> stream = Files.list(devDir)) {
                stream.map(p -> p.getFileName().toString())
                        .filter(Esp32SerialBridge::isCandidateSerialName)
                        .sorted()
                        .forEach(name -> portsByShortName.putIfAbsent(name, name));
            } catch (Exception e) {
                LOG.log(Level.FINE, "Unable to scan serial directory " + devDir, e);
            }
        }
        return new ArrayList<>(portsByShortName.values());
    }

    public static boolean isCandidateSerialName(String name) {
        if (name == null) {
            return false;
        }
        String base = extractShortPortName(name);
        return base.startsWith("ttyACM") || base.startsWith("ttyUSB");
    }

    public static String extractShortPortName(String portSpec) {
        if (portSpec == null) {
            return "";
        }
        String trimmed = portSpec.trim();
        int spaceIdx = trimmed.indexOf(' ');
        String raw = spaceIdx > 0 ? trimmed.substring(0, spaceIdx) : trimmed;
        int slashIdx = raw.lastIndexOf('/');
        return slashIdx >= 0 ? raw.substring(slashIdx + 1) : raw;
    }

    private String resolveSystemPortPath(String portSpec) {
        String trimmed = portSpec.trim();
        int spaceIdx = trimmed.indexOf(' ');
        String raw = spaceIdx > 0 ? trimmed.substring(0, spaceIdx) : trimmed;
        if (raw.startsWith("/")) {
            return raw;
        }
        Path devDir = resolveSerialDirectory();
        Path candidate = devDir.resolve(raw);
        if (Files.exists(candidate)) {
            return candidate.toAbsolutePath().toString();
        }
        return raw;
    }

    /**
     * Probes a candidate ttyACM/ttyUSB port for the FeatureIQ FIQ1 handshake without
     * interfering with unrelated serial peripherals.
     */
    public ProbeResult probeFiq1Port(String portSpec) {
        String shortName = extractShortPortName(portSpec);
        String resolvedPath = resolveSystemPortPath(portSpec);
        SerialPort sp = SerialPort.getCommPort(resolvedPath);
        sp.setBaudRate(DEFAULT_BAUD_RATE);
        sp.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 350, 0);

        if (!sp.openPort()) {
            return new ProbeResult(ProbeStatus.UNAVAILABLE, shortName, "");
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(sp.getInputStream(), StandardCharsets.UTF_8))) {
            // Phase 1: Passive listen (500ms) in case ESP32 is already emitting FIQ1 STATUS/FRAME
            long passiveDeadline = System.currentTimeMillis() + 500;
            String deviceId = findFiq1InStream(sp, reader, passiveDeadline);
            if (deviceId != null) {
                return new ProbeResult(ProbeStatus.MATCHED_FIQ1, shortName, deviceId);
            }

            // Phase 2: Send single FIQ1 PING and wait up to 1600ms for STATUS/FRAME reply
            try {
                OutputStream os = sp.getOutputStream();
                os.write("{\"cmd\":\"PING\"}\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception ignored) {
            }

            long activeDeadline = System.currentTimeMillis() + 1600;
            deviceId = findFiq1InStream(sp, reader, activeDeadline);
            if (deviceId != null) {
                return new ProbeResult(ProbeStatus.MATCHED_FIQ1, shortName, deviceId);
            }
            return new ProbeResult(ProbeStatus.NOT_FIQ1, shortName, "");
        } catch (Exception e) {
            return new ProbeResult(ProbeStatus.UNAVAILABLE, shortName, "");
        } finally {
            try {
                if (sp.isOpen()) {
                    sp.closePort();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private String findFiq1InStream(SerialPort sp, BufferedReader reader, long deadlineMs) {
        while (System.currentTimeMillis() < deadlineMs && sp.isOpen()) {
            try {
                String line = reader.readLine();
                if (line == null) {
                    if (sp.bytesAvailable() < 0) {
                        return null;
                    }
                    continue;
                }
                Fiq1ProtocolParser.StatusInfo info = Fiq1ProtocolParser.parseHandshakeLine(line);
                if (info != null) {
                    return info.deviceId();
                }
            } catch (SerialPortTimeoutException timeoutEx) {
                // Continue until deadline
            } catch (Exception e) {
                // Ignore noisy/non-JSON line during baud/boot settle
            }
        }
        return null;
    }

    public boolean connect(
            String portName,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate) {
        return connect(portName, sessionId, onFrameReceived, onStatusUpdate, null);
    }

    public synchronized boolean connect(
            String portName,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate,
            Runnable onDisconnected) {
        disconnect();
        if (portName == null || portName.isBlank()) {
            lastError = "No serial port specified";
            return false;
        }
        String shortName = extractShortPortName(portName);
        String resolvedPort = resolveSystemPortPath(portName);
        SerialPort sp = SerialPort.getCommPort(resolvedPort);
        sp.setBaudRate(DEFAULT_BAUD_RATE);
        sp.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 800, 0);

        if (!sp.openPort()) {
            lastError = "Unable to open serial port: " + shortName;
            lastStatus = "PORT_OPEN_FAILED";
            LOG.warning(lastError);
            return false;
        }

        this.activePort = sp;
        this.connectedPortName = shortName;
        this.running = true;
        this.lastStatus = "CONNECTED";
        this.lastError = "";

        sendCommand("{\"cmd\":\"START\"}");

        this.readerThread = new Thread(
                () -> readLoop(sp, sessionId, onFrameReceived, onStatusUpdate, onDisconnected),
                "FeatureIQ-SerialReader");
        this.readerThread.setDaemon(true);
        this.readerThread.start();
        return true;
    }

    private void readLoop(
            SerialPort sp,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate,
            Runnable onDisconnected) {
        int consecutiveNullReads = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(sp.getInputStream(), StandardCharsets.UTF_8))) {
            while (running && sp.isOpen()) {
                String line;
                try {
                    line = reader.readLine();
                } catch (SerialPortTimeoutException timeoutEx) {
                    if (sp.bytesAvailable() < 0) {
                        LOG.warning("ESP32 USB serial port disconnected during read timeout.");
                        break;
                    }
                    continue;
                }
                if (line == null) {
                    consecutiveNullReads++;
                    if (!sp.isOpen() || sp.bytesAvailable() < 0 || consecutiveNullReads >= 3) {
                        LOG.warning("ESP32 USB serial EOF detected; disconnecting.");
                        break;
                    }
                    continue;
                }
                consecutiveNullReads = 0;
                String trimmed = line.trim();
                if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                    continue;
                }
                parsePacket(trimmed, sessionId, onFrameReceived, onStatusUpdate);
            }
        } catch (Exception e) {
            if (running) {
                lastError = "Serial read interrupted: " + e.getMessage();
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

    /**
     * Parses a FIQ1 protocol JSON packet. Exposed publicly for protocol unit testing.
     */
    public void parsePacket(
            String jsonLine,
            String sessionId,
            BiConsumer<WaveformSampleFrame, ClassificationResult> onFrameReceived,
            Consumer<String> onStatusUpdate) {
        Fiq1ProtocolParser.parsePacket(
                jsonLine,
                sessionId,
                "ESP32_INMP441_" + connectedPortName,
                running,
                s -> this.lastStatus = s,
                err -> this.lastError = err,
                null,
                info -> this.latestStatusInfo = info,
                () -> sendCommand("{\"cmd\":\"START\"}"),
                onFrameReceived,
                onStatusUpdate
        );
    }

    public synchronized void sendCommand(String jsonCommand) {
        SerialPort sp = this.activePort;
        if (sp == null || !sp.isOpen()) {
            return;
        }
        try {
            OutputStream os = sp.getOutputStream();
            os.write((jsonCommand + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Exception e) {
            LOG.log(Level.WARNING,
                    "Failed sending serial command: " + Fiq1ProtocolParser.redactSensitiveCommand(jsonCommand), e);
        }
    }

    /**
     * Transmits an already UTF-8-encoded newline-terminated command byte array and zeros it afterwards.
     * Never logs credential contents if an I/O error occurs.
     */
    public synchronized boolean sendSensitiveCommand(byte[] utf8JsonCommandWithNewline) {
        if (utf8JsonCommandWithNewline == null || utf8JsonCommandWithNewline.length == 0) {
            return false;
        }
        try {
            SerialPort sp = this.activePort;
            if (sp == null || !sp.isOpen()) {
                return false;
            }
            OutputStream os = sp.getOutputStream();
            os.write(utf8JsonCommandWithNewline);
            os.flush();
            return true;
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed sending sensitive serial command [REDACTED]: " + e.getMessage());
            return false;
        } finally {
            Arrays.fill(utf8JsonCommandWithNewline, (byte) 0);
        }
    }

    public void requestStatusRefresh() {
        sendCommand("{\"cmd\":\"PING\"}");
    }

    public synchronized void disconnect() {
        running = false;
        SerialPort sp = this.activePort;
        this.activePort = null;
        if (sp != null) {
            try {
                if (sp.isOpen()) {
                    try {
                        OutputStream os = sp.getOutputStream();
                        os.write("{\"cmd\":\"STOP\"}\n".getBytes(StandardCharsets.UTF_8));
                        os.flush();
                    } catch (Exception ignored) {
                    }
                    sp.closePort();
                }
            } catch (Exception ignored) {
            }
        }
        this.connectedPortName = "";
        this.latestStatusInfo = null;
        if (!"PORT_OPEN_FAILED".equals(lastStatus)) {
            this.lastStatus = "WAITING_FOR_DEVICE";
        }
    }

    public boolean isConnected() {
        SerialPort sp = this.activePort;
        return sp != null && sp.isOpen() && running;
    }

    public String getConnectedPortName() {
        return connectedPortName;
    }

    public String getLastStatus() {
        return lastStatus;
    }

    public String getLastError() {
        return lastError;
    }

    public Fiq1ProtocolParser.StatusInfo getLatestStatusInfo() {
        return latestStatusInfo;
    }
}
