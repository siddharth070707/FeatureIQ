/*
 * FeatureIQ ESP32-WROOM-32 + INMP441 Edge AI Firmware
 * Protocol: FIQ1 line-delimited JSON over Wi-Fi TCP (primary) or USB Serial @ 115200 baud (fallback)
 *
 * Wiring:
 *   INMP441 VDD -> 3.3V
 *   INMP441 GND -> GND
 *   INMP441 SCK -> GPIO26
 *   INMP441 WS  -> GPIO25
 *   INMP441 SD  -> GPIO33
 *   INMP441 L/R -> GND (Left channel)
 *
 * Optional Anomaly Buzzer (Disabled by default; opt-in via SET_BUZZER):
 *   PIN_BUZZER -> GPIO27 (3.3V CMOS output: <= 12 mA continuous recommended, 40 mA abs max).
 *   Electrical compatibility: drive ONLY a low-current 3.3V active piezo (<=15 mA), OR use an
 *   NPN transistor / MOSFET stage (2N2222 + 1k base resistor + 1N4148 flyback diode for coils).
 *   Feedback suppression: masks acoustic anomaly triggers during beep (120 ms) + room decay (500 ms)
 *   plus 8000 ms cooldown so buzzer self-tone never loops infinitely on INMP441.
 *
 * Wi-Fi Configuration (no hardcoded passwords in repository):
 *   1. Optional gitignored wifi_secrets.h copied from wifi_secrets.h.template, OR
 *   2. Runtime USB Serial command persisted to ESP32 NVS (Preferences):
 *      {"cmd":"SET_WIFI","ssid":"YourSSID","pass":"YourPassword"}
 */

#include <Arduino.h>
#include <ESP_I2S.h>
#include <Preferences.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include "feature_extractor.h"
#include "edge_ai_model.h"

#if __has_include("wifi_secrets.h")
#include "wifi_secrets.h"
#else
#include "wifi_secrets.h.template"
#endif

static const char* DEVICE_ID = "ESP32-INMP441-01";
static const char* FIRMWARE_VERSION = "2.0.0";

static const uint16_t FIQ_UDP_DISCOVERY_PORT = 47890;
static const uint16_t FIQ_TCP_STREAM_PORT = 47891;

// I2S GPIO pins matching project hardware specification
static const int8_t PIN_I2S_SCK = 26;
static const int8_t PIN_I2S_WS  = 25;
static const int8_t PIN_I2S_SD  = 33;
static const int8_t PIN_BUZZER  = 27;

static const uint32_t BUZZER_PULSE_MS = 120;
static const uint32_t BUZZER_TAIL_SUPPRESS_MS = 500;
static const uint32_t BUZZER_COOLDOWN_MS = 8000;

enum ActiveTransport {
    TRANSPORT_NONE = 0,
    TRANSPORT_WIFI = 1,
    TRANSPORT_SERIAL = 2
};

I2SClass i2s;
Preferences prefs;
WiFiUDP udpBeacon;
WiFiServer tcpServer(FIQ_TCP_STREAM_PORT);
WiFiClient tcpClient;

static int32_t raw_i2s_buf[FIQ_FRAME_SIZE];
static float norm_samples[FIQ_FRAME_SIZE];
static bool i2s_ready = false;
static bool network_services_ready = false;
static bool streaming_enabled = false;
static bool waveform_preview_enabled = true;
static bool buzzer_enabled = false;
static bool buzzer_ringing = false;
static uint32_t buzzer_off_ms = 0;
static uint32_t buzzer_suppress_until_ms = 0;
static uint32_t last_buzzer_ms = 0;
static ActiveTransport active_transport = TRANSPORT_NONE;
static uint32_t frame_seq = 0;
static uint32_t last_status_ms = 0;
static uint32_t last_beacon_ms = 0;
static uint32_t last_wifi_retry_ms = 0;

static String wifi_ssid = "";
static String wifi_pass = "";

static String jsonEscape(const String& s) {
    String out;
    out.reserve(s.length() + 4);
    for (size_t i = 0; i < s.length(); i++) {
        char c = s.charAt(i);
        if (c == '"' || c == '\\') {
            out += '\\';
        }
        if (c >= 32) {
            out += c;
        }
    }
    return out;
}

static String extractJsonStringField(const String& json, const char* key) {
    String pat = String("\"") + key + "\":\"";
    int idx = json.indexOf(pat);
    if (idx < 0) {
        return "";
    }
    int start = idx + pat.length();
    String val;
    for (int i = start; i < (int)json.length(); i++) {
        char c = json.charAt(i);
        if (c == '\\' && i + 1 < (int)json.length()) {
            val += json.charAt(i + 1);
            i++;
            continue;
        }
        if (c == '"') {
            return val;
        }
        val += c;
    }
    return "";
}

void writePacketLine(Stream& target, const String& line) {
    target.println(line);
}

String buildStatusPacket(const char* status_str) {
    String ipStr = WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : "";
    int rssiVal = WiFi.status() == WL_CONNECTED ? WiFi.RSSI() : 0;
    const char* transportName = active_transport == TRANSPORT_WIFI ? "WIFI"
            : (active_transport == TRANSPORT_SERIAL ? "USB" : "IDLE");
    char buf[420];
    snprintf(
        buf, sizeof(buf),
        "{\"proto\":\"FIQ1\",\"type\":\"STATUS\",\"deviceId\":\"%s\",\"fw\":\"%s\","
        "\"uptimeMs\":%lu,\"sampleRateHz\":16000,\"frameSize\":%d,"
        "\"i2sOk\":%s,\"edgeAiLoaded\":true,\"streaming\":%s,\"status\":\"%s\","
        "\"transport\":\"%s\",\"wifiConnected\":%s,\"ip\":\"%s\",\"tcpPort\":%u,\"rssi\":%d}",
        DEVICE_ID,
        FIRMWARE_VERSION,
        (unsigned long)millis(),
        FIQ_FRAME_SIZE,
        i2s_ready ? "true" : "false",
        streaming_enabled ? "true" : "false",
        status_str,
        transportName,
        WiFi.status() == WL_CONNECTED ? "true" : "false",
        ipStr.c_str(),
        (unsigned)FIQ_TCP_STREAM_PORT,
        rssiVal
    );
    return String(buf);
}

void sendStatusPacket(const char* status_str, Stream* specificTarget = nullptr) {
    String pkt = buildStatusPacket(status_str);
    if (specificTarget != nullptr) {
        writePacketLine(*specificTarget, pkt);
        return;
    }
    if (tcpClient && tcpClient.connected()) {
        writePacketLine(tcpClient, pkt);
    }
    if (active_transport != TRANSPORT_WIFI) {
        writePacketLine(Serial, pkt);
    }
}

void sendErrorPacket(const char* code, const char* msg) {
    char buf[280];
    snprintf(
        buf, sizeof(buf),
        "{\"proto\":\"FIQ1\",\"type\":\"ERROR\",\"deviceId\":\"%s\",\"code\":\"%s\",\"message\":\"%s\"}",
        DEVICE_ID, code, msg
    );
    String pkt(buf);
    if (tcpClient && tcpClient.connected()) {
        writePacketLine(tcpClient, pkt);
    }
    if (active_transport != TRANSPORT_WIFI) {
        writePacketLine(Serial, pkt);
    }
}

void stopNetworkServices() {
    if (network_services_ready) {
        tcpClient.stop();
        tcpServer.end();
        udpBeacon.stop();
        network_services_ready = false;
    }

    if (active_transport == TRANSPORT_WIFI) {
        streaming_enabled = false;
        active_transport = TRANSPORT_NONE;
    }
}

void serviceNetworkLifecycle() {
    if (WiFi.status() != WL_CONNECTED) {
        stopNetworkServices();
        return;
    }

    if (!network_services_ready) {
        tcpServer.begin();
        tcpServer.setNoDelay(true);

        if (!udpBeacon.begin(FIQ_UDP_DISCOVERY_PORT)) {
            tcpServer.end();
            return;
        }

        network_services_ready = true;
    }
}

void startWifiConnection() {
    if (wifi_ssid.length() == 0) {
        return;
    }
    WiFi.mode(WIFI_STA);
    WiFi.setAutoReconnect(true);
    WiFi.setSleep(false);
    WiFi.begin(wifi_ssid.c_str(), wifi_pass.c_str());
    last_wifi_retry_ms = millis();
}

void loadWifiCredentials() {
    prefs.begin("featureiq", true);
    wifi_ssid = prefs.getString("wifi_ssid", "");
    wifi_pass = prefs.getString("wifi_pass", "");
    prefs.end();

    if (wifi_ssid.length() == 0 && strlen(FIQ_DEFAULT_WIFI_SSID) > 0) {
        wifi_ssid = FIQ_DEFAULT_WIFI_SSID;
        wifi_pass = FIQ_DEFAULT_WIFI_PASS;
    }
}

void saveWifiCredentials(const String& ssid, const String& pass) {
    prefs.begin("featureiq", false);
    prefs.putString("wifi_ssid", ssid);
    prefs.putString("wifi_pass", pass);
    prefs.end();
    wifi_ssid = ssid;
    wifi_pass = pass;
}

void sendUdpDiscoveryBeacon() {
    if (!network_services_ready ||
        WiFi.status() != WL_CONNECTED) {
        return;
    }
    String ipStr = WiFi.localIP().toString();
    char buf[340];
    snprintf(
        buf, sizeof(buf),
        "{\"proto\":\"FIQ1\",\"type\":\"DISCOVER\",\"deviceId\":\"%s\",\"fw\":\"%s\","
        "\"ip\":\"%s\",\"tcpPort\":%u,\"rssi\":%d,\"i2sOk\":%s,\"streaming\":%s}",
        DEVICE_ID,
        FIRMWARE_VERSION,
        ipStr.c_str(),
        (unsigned)FIQ_TCP_STREAM_PORT,
        WiFi.RSSI(),
        i2s_ready ? "true" : "false",
        (streaming_enabled && active_transport == TRANSPORT_WIFI) ? "true" : "false"
    );
    IPAddress bcast(255, 255, 255, 255);
    udpBeacon.beginPacket(bcast, FIQ_UDP_DISCOVERY_PORT);
    udpBeacon.print(buf);
    udpBeacon.endPacket();

    // Also emit directed subnet broadcast for routers blocking limited broadcast
    IPAddress local = WiFi.localIP();
    IPAddress mask = WiFi.subnetMask();
    IPAddress subnetBcast(
        local[0] | (~mask[0]),
        local[1] | (~mask[1]),
        local[2] | (~mask[2]),
        local[3] | (~mask[3])
    );
    if (subnetBcast != bcast) {
        udpBeacon.beginPacket(subnetBcast, FIQ_UDP_DISCOVERY_PORT);
        udpBeacon.print(buf);
        udpBeacon.endPacket();
    }
}

void handleCommandLine(const String& rawCmd, ActiveTransport sourceTransport, Stream& replyStream) {
    String cmd = rawCmd;
    cmd.trim();
    if (cmd.length() == 0) {
        return;
    }
    if (cmd.indexOf("\"SET_WIFI\"") >= 0 && sourceTransport == TRANSPORT_SERIAL) {
        String newSsid = extractJsonStringField(cmd, "ssid");
        String newPass = extractJsonStringField(cmd, "pass");
        if (newSsid.length() > 0) {
            stopNetworkServices();
            saveWifiCredentials(newSsid, newPass);
            WiFi.disconnect(true);
            delay(100);
            startWifiConnection();
            sendStatusPacket("WIFI_CONFIG_SAVED", &replyStream);
        } else {
            sendErrorPacket("WIFI_CONFIG_INVALID", "SET_WIFI requires non-empty ssid");
        }
        return;
    }
    if (cmd.indexOf("\"CLEAR_WIFI\"") >= 0 && sourceTransport == TRANSPORT_SERIAL) {
        stopNetworkServices();
        saveWifiCredentials("", "");
        WiFi.disconnect(true);
        sendStatusPacket("WIFI_CLEARED", &replyStream);
        return;
    }
    if (cmd.indexOf("\"START\"") >= 0 || cmd.equalsIgnoreCase("START")) {
        // Wi-Fi takes priority; USB Serial starts only if no active Wi-Fi client holds acquisition
        if (sourceTransport == TRANSPORT_SERIAL && tcpClient && tcpClient.connected()
                && active_transport == TRANSPORT_WIFI && streaming_enabled) {
            sendStatusPacket("WIFI_ACTIVE_PRIMARY", &replyStream);
            return;
        }
        active_transport = sourceTransport;
        streaming_enabled = true;
        sendStatusPacket("STREAMING", &replyStream);
    } else if (cmd.indexOf("\"STOP\"") >= 0 || cmd.equalsIgnoreCase("STOP")) {
        if (sourceTransport == active_transport || active_transport == TRANSPORT_NONE) {
            streaming_enabled = false;
            active_transport = TRANSPORT_NONE;
        }
        sendStatusPacket("PAUSED", &replyStream);
    } else if (cmd.indexOf("\"PING\"") >= 0 || cmd.equalsIgnoreCase("PING")) {
        sendStatusPacket(streaming_enabled ? "STREAMING" : "READY", &replyStream);
    } else if (cmd.indexOf("SET_WAVEFORM_STREAM") >= 0) {
        waveform_preview_enabled = (cmd.indexOf("false") < 0);
        sendStatusPacket("CONFIG_UPDATED", &replyStream);
    } else if (cmd.indexOf("\"SET_BUZZER\"") >= 0) {
        buzzer_enabled = (cmd.indexOf("true") >= 0);
        if (!buzzer_enabled) {
            noTone(PIN_BUZZER);
            digitalWrite(PIN_BUZZER, LOW);
            buzzer_ringing = false;
        }
        sendStatusPacket(buzzer_enabled ? "BUZZER_ENABLED" : "BUZZER_DISABLED", &replyStream);
    } else if (cmd.indexOf("\"BUZZER_ALERT\"") >= 0) {
        uint32_t now = millis();
        if (buzzer_enabled && !buzzer_ringing && (now - last_buzzer_ms) >= BUZZER_COOLDOWN_MS) {
            buzzer_ringing = true;
            last_buzzer_ms = now;
            buzzer_off_ms = now + BUZZER_PULSE_MS;
            buzzer_suppress_until_ms = buzzer_off_ms + BUZZER_TAIL_SUPPRESS_MS;
            tone(PIN_BUZZER, 2400);
        }
    }
}

void serviceIncomingCommands() {
    while (Serial.available() > 0) {
        String cmd = Serial.readStringUntil('\n');
        handleCommandLine(cmd, TRANSPORT_SERIAL, Serial);
    }

    if (!network_services_ready) {
        return;
    }

    if (tcpServer.hasClient()) {
        WiFiClient nextClient = tcpServer.available();
        if (tcpClient && tcpClient.connected()) {
            tcpClient.stop();
        }
        tcpClient = nextClient;
        tcpClient.setNoDelay(true);
        sendStatusPacket(streaming_enabled ? "STREAMING" : "READY", &tcpClient);
    }

    if (tcpClient && !tcpClient.connected()) {
        tcpClient.stop();
        if (active_transport == TRANSPORT_WIFI) {
            streaming_enabled = false;
            active_transport = TRANSPORT_NONE;
        }
    }

    while (tcpClient && tcpClient.connected() && tcpClient.available() > 0) {
        String cmd = tcpClient.readStringUntil('\n');
        handleCommandLine(cmd, TRANSPORT_WIFI, tcpClient);
    }
}

void setup() {
    Serial.begin(115200);
    pinMode(PIN_BUZZER, OUTPUT);
    digitalWrite(PIN_BUZZER, LOW);
    delay(300);

    i2s.setPins(PIN_I2S_SCK, PIN_I2S_WS, -1, PIN_I2S_SD);
    i2s_ready = i2s.begin(
        I2S_MODE_STD,
        (uint32_t)FIQ_SAMPLE_RATE_HZ,
        I2S_DATA_BIT_WIDTH_32BIT,
        I2S_SLOT_MODE_MONO
    );

    loadWifiCredentials();
    if (wifi_ssid.length() > 0) {
        startWifiConnection();
    }
    // Network services start after Wi-Fi connects.

    if (!i2s_ready) {
        sendErrorPacket("I2S_INIT_FAILED", "Failed to initialize I2S peripheral for INMP441");
        sendStatusPacket("ERROR");
    } else {
        sendStatusPacket("READY");
    }
}

void loop() {
    serviceNetworkLifecycle();
    serviceIncomingCommands();

    uint32_t now = millis();
    if (buzzer_ringing && (int32_t)(now - buzzer_off_ms) >= 0) {
        noTone(PIN_BUZZER);
        digitalWrite(PIN_BUZZER, LOW);
        buzzer_ringing = false;
    }
    if (wifi_ssid.length() > 0 && WiFi.status() != WL_CONNECTED && (now - last_wifi_retry_ms) >= 15000) {
        last_wifi_retry_ms = now;
        WiFi.reconnect();
    }

    if (now - last_beacon_ms >= 1500) {
        last_beacon_ms = now;
        sendUdpDiscoveryBeacon();
    }

    if (!streaming_enabled) {
        if (now - last_status_ms >= 2000) {
            last_status_ms = now;
            sendStatusPacket(i2s_ready ? "READY" : "I2S_ERROR");
        }
        delay(20);
        return;
    }

    if (!i2s_ready) {
        sendErrorPacket("I2S_NOT_READY", "Cannot acquire audio because I2S init failed");
        streaming_enabled = false;
        active_transport = TRANSPORT_NONE;
        delay(500);
        return;
    }

    Stream* outStream = nullptr;
    if (active_transport == TRANSPORT_WIFI) {
        if (!tcpClient || !tcpClient.connected()) {
            streaming_enabled = false;
            active_transport = TRANSPORT_NONE;
            delay(20);
            return;
        }
        outStream = &tcpClient;
    } else if (active_transport == TRANSPORT_SERIAL) {
        outStream = &Serial;
    } else {
        streaming_enabled = false;
        delay(20);
        return;
    }

    const size_t expected_bytes = FIQ_FRAME_SIZE * sizeof(int32_t);
    size_t bytes_read = i2s.readBytes((char*)raw_i2s_buf, expected_bytes);
    if (bytes_read < expected_bytes) {
        sendErrorPacket("I2S_SHORT_READ", "Incomplete I2S DMA frame received");
        delay(20);
        return;
    }

    // INMP441 delivers 24-bit left-justified two's complement inside 32-bit I2S slot
    for (int i = 0; i < FIQ_FRAME_SIZE; i++) {
        int32_t s24 = raw_i2s_buf[i] >> 8;
        norm_samples[i] = (float)s24 / 8388608.0f;
    }

    FiqFeatureSummary feat;
    fiq_extract_features(norm_samples, &feat);
    FiqPrediction pred = fiq_predict_acoustic(feat.ml_features);

    frame_seq++;
    bool fbSuppressed = buzzer_ringing || ((int32_t)(buzzer_suppress_until_ms - now) > 0);
    String frameJson;
    frameJson.reserve(1150);
    char hdr[480];
    snprintf(
        hdr, sizeof(hdr),
        "{\"proto\":\"FIQ1\",\"type\":\"FRAME\",\"deviceId\":\"%s\",\"seq\":%lu,"
        "\"tsMs\":%lu,\"sampleRateHz\":16000,\"frameSize\":%d,"
        "\"mean\":%.5f,\"rms\":%.5f,\"peak\":%.5f,\"var\":%.6f,\"std\":%.5f,"
        "\"zcr\":%.4f,\"crest\":%.3f,\"domFreq\":%.2f,\"domMag\":%.5f,"
        "\"centroid\":%.2f,\"bw\":%.2f,\"eLow\":%.3f,\"eHigh\":%.3f,"
        "\"flatness\":%.4f,\"rolloffHz\":%.1f,\"feedbackSuppressed\":%s,"
        "\"edgeClassId\":%d,\"edgeLabel\":\"%s\",\"edgeConf\":%.3f,\"transport\":\"%s\"",
        DEVICE_ID,
        (unsigned long)frame_seq,
        (unsigned long)now,
        FIQ_FRAME_SIZE,
        feat.mean, feat.rms, feat.peak, feat.variance, feat.std_dev,
        feat.zcr, feat.crest, feat.dom_freq, feat.dom_mag,
        feat.centroid, feat.bandwidth, feat.e_low_ratio, feat.e_high_ratio,
        feat.spectral_flatness, feat.spectral_rolloff_hz,
        fbSuppressed ? "true" : "false",
        pred.class_id, FIQ_CLASS_NAMES[pred.class_id], pred.confidence,
        active_transport == TRANSPORT_WIFI ? "WIFI" : "USB"
    );
    frameJson += hdr;

    if (waveform_preview_enabled) {
        frameJson += ",\"samples\":[";
        char numBuf[16];
        for (int i = 0; i < FIQ_FRAME_SIZE; i += 4) {
            if (i > 0) {
                frameJson += ',';
            }
            snprintf(numBuf, sizeof(numBuf), "%.4f", norm_samples[i]);
            frameJson += numBuf;
        }
        frameJson += ']';
    }
    frameJson += '}';
    outStream->println(frameJson);
}
