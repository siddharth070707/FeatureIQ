/**
 * Direct browser-to-ESP32 USB Serial client using the Web Serial API.
 * Supports FeatureIQ's FIQ1 line-delimited JSON protocol at 115200 baud
 * (see firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino).
 */

export const ESP32_USB_FILTERS = [
  { usbVendorId: 0x303a }, // Espressif USB JTAG / Serial
  { usbVendorId: 0x10c4 }, // Silicon Labs CP210x
  { usbVendorId: 0x1a86 }, // WCH CH340 / CH341
  { usbVendorId: 0x0403 }  // FTDI FT232
];

export function checkWebSerialSupport() {
  const hasApi = typeof navigator !== "undefined" && "serial" in navigator;
  const secure = typeof window !== "undefined" && (window.isSecureContext || location.hostname === "localhost" || location.hostname === "127.0.0.1");
  return {
    supported: Boolean(hasApi && secure),
    hasApi,
    secure,
    reason: !hasApi
      ? "Web Serial API is not supported in this browser. Use desktop Google Chrome or Microsoft Edge (or explore Recorded Acoustic / Seismic demonstrations)."
      : (!secure ? "Web Serial requires HTTPS or localhost." : "Web Serial API ready (Chrome / Edge).")
  };
}

export class Esp32WebSerialClient {
  constructor(callbacks = {}) {
    this.cb = callbacks;
    this.port = null;
    this.reader = null;
    this.writer = null;
    this.pipeDone = null;
    this.connected = false;
    this.streaming = false;
    this.keepReading = false;
    this.userDisconnected = false;
    this.deviceId = "ESP32-INMP441-01";
    this.firmwareVersion = "";
    this.lastStatus = "OFFLINE";
    this.i2sOk = true;
    this.framesReceived = 0;

    if (typeof navigator !== "undefined" && "serial" in navigator) {
      navigator.serial.addEventListener("disconnect", (ev) => {
        if (this.port && ev.target === this.port) {
          this._handleUnexpectedDisconnect("ESP32 USB cable disconnected.");
        }
      });
      navigator.serial.addEventListener("connect", () => {
        if (!this.connected && !this.userDisconnected) {
          this.tryAutoReconnect();
        }
      });
    }
    if (typeof window !== "undefined") {
      window.addEventListener("pagehide", () => {
        this.disconnect({ sendStop: false }).catch(() => {});
      });
    }
  }

  async tryAutoReconnect() {
    const sup = checkWebSerialSupport();
    if (!sup.supported || this.connected) return false;
    try {
      const ports = await navigator.serial.getPorts();
      if (ports && ports.length > 0) {
        await this._openPort(ports[0], true);
        return true;
      }
    } catch (_) {
      // Do not surface noisy errors during silent auto-reconnect attempts
    }
    return false;
  }

  async connectInteractive() {
    const sup = checkWebSerialSupport();
    if (!sup.supported) {
      throw new Error(sup.reason);
    }
    this.userDisconnected = false;

    let selectedPort;
    try {
      selectedPort = await navigator.serial.requestPort({ filters: ESP32_USB_FILTERS });
    } catch (err) {
      if (err?.name === "NotFoundError") {
        // User canceled the serial device chooser dialog
        return false;
      }
      if (err?.name === "TypeError") {
        selectedPort = await navigator.serial.requestPort();
      } else {
        throw err;
      }
    }

    if (!selectedPort) return false;
    await this._openPort(selectedPort, false);
    return true;
  }

  async _openPort(port, isAuto) {
    await this.disconnect({ sendStop: false });
    try {
      await port.open({ baudRate: 115200 });
    } catch (err) {
      const msg = String(err?.message || err || "");
      if (err?.name === "NetworkError" || err?.name === "InvalidStateError" || /failed to open|already open|busy/i.test(msg)) {
        throw new Error(
          "Serial port is busy or locked by another process (such as Docker featureiq-backend, Arduino Serial Monitor, or Java SerialBridge). " +
          "Stop Docker ('docker compose down') or close the other serial client before connecting Web Serial."
        );
      }
      throw err;
    }

    this.port = port;
    this.connected = true;
    this.keepReading = true;
    this.framesReceived = 0;
    this.lastStatus = "HANDSHAKING";
    this.cb.onConnectionChange?.({ connected: true, streaming: false, status: "HANDSHAKING", deviceId: this.deviceId, isAuto });

    const encoder = new TextEncoder();
    if (port.writable) {
      this.writer = port.writable.getWriter();
      try {
        await this.writer.write(encoder.encode("PING\n"));
        await new Promise((r) => setTimeout(r, 150));
        await this.writer.write(encoder.encode("START\n"));
      } catch (_) {}
    }

    const decoder = new TextDecoderStream();
    this.pipeDone = port.readable.pipeTo(decoder.writable).catch(() => {});
    this.reader = decoder.readable.getReader();

    this._readLoop();
  }

  async sendCommand(cmdLine) {
    if (!this.writer) return false;
    try {
      const line = cmdLine.endsWith("\n") ? cmdLine : `${cmdLine}\n`;
      await this.writer.write(new TextEncoder().encode(line));
      return true;
    } catch (_) {
      return false;
    }
  }

  async _readLoop() {
    let buffer = "";
    try {
      while (this.keepReading && this.reader) {
        const { value, done } = await this.reader.read();
        if (done) break;
        if (!value) continue;
        buffer += value;
        let nl;
        while ((nl = buffer.indexOf("\n")) >= 0) {
          const line = buffer.slice(0, nl).trim();
          buffer = buffer.slice(nl + 1);
          if (line.startsWith("{")) {
            this._handleLine(line);
          }
        }
      }
    } catch (_) {
      if (this.keepReading) {
        this._handleUnexpectedDisconnect("ESP32 USB stream interrupted or unplugged.");
        return;
      }
    }
    if (this.keepReading) {
      this._handleUnexpectedDisconnect("ESP32 USB stream closed.");
    }
  }

  _handleLine(jsonLine) {
    let pkt;
    try {
      pkt = JSON.parse(jsonLine);
    } catch (_) {
      return;
    }
    if (pkt.proto !== "FIQ1") return;
    if (pkt.deviceId) this.deviceId = pkt.deviceId;
    if (pkt.fw) this.firmwareVersion = pkt.fw;

    if (pkt.type === "STATUS") {
      this.streaming = Boolean(pkt.streaming);
      this.i2sOk = pkt.i2sOk !== false;
      this.lastStatus = pkt.status || (this.streaming ? "STREAMING" : "READY");
      this.cb.onStatus?.(pkt);
      this.cb.onConnectionChange?.({
        connected: this.connected,
        streaming: this.streaming,
        status: this.lastStatus,
        deviceId: this.deviceId,
        fw: this.firmwareVersion,
        i2sOk: this.i2sOk,
        transport: pkt.transport || "USB",
        rssi: pkt.rssi || 0
      });
      return;
    }

    if (pkt.type === "ERROR") {
      this.lastStatus = pkt.code || "DEVICE_ERROR";
      this.cb.onDeviceError?.(pkt);
      return;
    }

    if (pkt.type === "FRAME") {
      this.framesReceived++;
      this.streaming = true;
      this.lastStatus = "STREAMING";
      this.cb.onFrame?.(pkt);
    }
  }

  async _handleUnexpectedDisconnect(reason) {
    await this.disconnect({ sendStop: false });
    this.cb.onConnectionChange?.({
      connected: false,
      streaming: false,
      status: "DISCONNECTED",
      reason,
      deviceId: this.deviceId
    });
  }

  async disconnect({ sendStop = true, userInitiated = false } = {}) {
    if (userInitiated) this.userDisconnected = true;
    this.keepReading = false;
    if (sendStop && this.writer) {
      try {
        await this.writer.write(new TextEncoder().encode("STOP\n"));
      } catch (_) {}
    }
    if (this.writer) {
      try { this.writer.releaseLock(); } catch (_) {}
      this.writer = null;
    }
    if (this.reader) {
      try { await this.reader.cancel(); } catch (_) {}
      try { this.reader.releaseLock(); } catch (_) {}
      this.reader = null;
    }
    if (this.pipeDone) {
      try { await this.pipeDone; } catch (_) {}
      this.pipeDone = null;
    }
    if (this.port) {
      try { await this.port.close(); } catch (_) {}
      this.port = null;
    }
    this.connected = false;
    this.streaming = false;
    this.lastStatus = "OFFLINE";
    if (userInitiated) {
      this.cb.onConnectionChange?.({
        connected: false,
        streaming: false,
        status: "OFFLINE",
        reason: "Disconnected by user.",
        deviceId: this.deviceId
      });
    }
  }
}
