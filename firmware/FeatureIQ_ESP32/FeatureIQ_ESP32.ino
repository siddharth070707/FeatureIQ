/*
 * FeatureIQ ESP32-WROOM-32 + INMP441 Edge AI Firmware
 * Protocol: FIQ1 line-delimited JSON over USB Serial @ 115200 baud
 *
 * Wiring:
 *   INMP441 VDD -> 3.3V
 *   INMP441 GND -> GND
 *   INMP441 SCK -> GPIO26
 *   INMP441 WS  -> GPIO25
 *   INMP441 SD  -> GPIO33
 *   INMP441 L/R -> GND (Left channel)
 */

#include <Arduino.h>
#include <ESP_I2S.h>
#include "feature_extractor.h"
#include "edge_ai_model.h"

static const char* DEVICE_ID = "ESP32-INMP441-01";
static const char* FIRMWARE_VERSION = "1.0.0";

// I2S GPIO pins matching project hardware specification
static const int8_t PIN_I2S_SCK = 26;
static const int8_t PIN_I2S_WS  = 25;
static const int8_t PIN_I2S_SD  = 33;

I2SClass i2s;

static int32_t raw_i2s_buf[FIQ_FRAME_SIZE];
static float norm_samples[FIQ_FRAME_SIZE];
static bool i2s_ready = false;
static bool streaming_enabled = false;
static bool waveform_preview_enabled = true;
static uint32_t frame_seq = 0;
static uint32_t last_status_ms = 0;

void sendStatusPacket(const char* status_str) {
    Serial.printf(
        "{\"proto\":\"FIQ1\",\"type\":\"STATUS\",\"deviceId\":\"%s\",\"fw\":\"%s\","
        "\"uptimeMs\":%lu,\"sampleRateHz\":16000,\"frameSize\":%d,"
        "\"i2sOk\":%s,\"edgeAiLoaded\":true,\"streaming\":%s,\"status\":\"%s\"}\n",
        DEVICE_ID,
        FIRMWARE_VERSION,
        (unsigned long)millis(),
        FIQ_FRAME_SIZE,
        i2s_ready ? "true" : "false",
        streaming_enabled ? "true" : "false",
        status_str
    );
}

void sendErrorPacket(const char* code, const char* msg) {
    Serial.printf(
        "{\"proto\":\"FIQ1\",\"type\":\"ERROR\",\"deviceId\":\"%s\",\"code\":\"%s\",\"message\":\"%s\"}\n",
        DEVICE_ID, code, msg
    );
}

void processSerialCommands() {
    while (Serial.available() > 0) {
        String cmd = Serial.readStringUntil('\n');
        cmd.trim();
        if (cmd.length() == 0) {
            continue;
        }
        if (cmd.indexOf("\"START\"") >= 0 || cmd.equalsIgnoreCase("START")) {
            streaming_enabled = true;
            sendStatusPacket("STREAMING");
        } else if (cmd.indexOf("\"STOP\"") >= 0 || cmd.equalsIgnoreCase("STOP")) {
            streaming_enabled = false;
            sendStatusPacket("PAUSED");
        } else if (cmd.indexOf("\"PING\"") >= 0 || cmd.equalsIgnoreCase("PING")) {
            sendStatusPacket(streaming_enabled ? "STREAMING" : "READY");
        } else if (cmd.indexOf("SET_WAVEFORM_STREAM") >= 0) {
            waveform_preview_enabled = (cmd.indexOf("false") < 0);
            sendStatusPacket("CONFIG_UPDATED");
        }
    }
}

void setup() {
    Serial.begin(115200);
    delay(300);

    i2s.setPins(PIN_I2S_SCK, PIN_I2S_WS, -1, PIN_I2S_SD);
    i2s_ready = i2s.begin(
        I2S_MODE_STD,
        (uint32_t)FIQ_SAMPLE_RATE_HZ,
        I2S_DATA_BIT_WIDTH_32BIT,
        I2S_SLOT_MODE_MONO
    );

    if (!i2s_ready) {
        sendErrorPacket("I2S_INIT_FAILED", "Failed to initialize I2S peripheral for INMP441");
        sendStatusPacket("ERROR");
    } else {
        sendStatusPacket("READY");
    }
}

void loop() {
    processSerialCommands();

    uint32_t now = millis();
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
        delay(500);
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
    Serial.printf(
        "{\"proto\":\"FIQ1\",\"type\":\"FRAME\",\"deviceId\":\"%s\",\"seq\":%lu,"
        "\"tsMs\":%lu,\"sampleRateHz\":16000,\"frameSize\":%d,"
        "\"mean\":%.5f,\"rms\":%.5f,\"peak\":%.5f,\"var\":%.6f,\"std\":%.5f,"
        "\"zcr\":%.4f,\"crest\":%.3f,\"domFreq\":%.2f,\"domMag\":%.5f,"
        "\"centroid\":%.2f,\"bw\":%.2f,\"eLow\":%.3f,\"eHigh\":%.3f,"
        "\"edgeClassId\":%d,\"edgeLabel\":\"%s\",\"edgeConf\":%.3f",
        DEVICE_ID,
        (unsigned long)frame_seq,
        (unsigned long)now,
        FIQ_FRAME_SIZE,
        feat.mean, feat.rms, feat.peak, feat.variance, feat.std_dev,
        feat.zcr, feat.crest, feat.dom_freq, feat.dom_mag,
        feat.centroid, feat.bandwidth, feat.e_low_ratio, feat.e_high_ratio,
        pred.class_id, FIQ_CLASS_NAMES[pred.class_id], pred.confidence
    );

    if (waveform_preview_enabled) {
        // Send 128-point decimated waveform preview (step=4) to keep 115200 baud latency smooth
        Serial.print(",\"samples\":[");
        for (int i = 0; i < FIQ_FRAME_SIZE; i += 4) {
            if (i > 0) {
                Serial.print(',');
            }
            Serial.printf("%.4f", norm_samples[i]);
        }
        Serial.print(']');
    }
    Serial.println("}");
}
