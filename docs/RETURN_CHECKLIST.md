# FeatureIQ Return Checklist (Physical ESP32 Wi-Fi & USB Verification)

Complete these steps when you connect your **ESP32-WROOM-32 + INMP441** hardware on an accessible Wi-Fi network:

## 1. Verified Hardware Baseline (`ttyACM0`, Firmware v2.0.0)
- **Physical ESP32-WROOM-32 + INMP441**: `v2.0.0` uploaded and running at `/dev/ttyACM0`, with deferred TCP/UDP lifecycle fix (`serviceNetworkLifecycle()` / `stopNetworkServices()`), live USB streaming (`16 kHz`, 18 DSP features, optional GPIO 27 buzzer disabled by default), Docker Compose health, and automatic USB hot-plug reconnection physically verified.

| INMP441 Pin | ESP32-WROOM-32 Pin | Notes |
|---|---|---|
| `VDD` | `3.3V` | Do NOT connect to 5V |
| `GND` | `GND` | Common ground |
| `SCK` (BCLK) | `GPIO26` | I2S bit clock |
| `WS` (LRCLK) | `GPIO25` | I2S word select |
| `SD` (DOUT) | `GPIO33` | I2S serial data |
| `L/R` | `GND` | Selects Left channel |

## 2. Secure Wi-Fi Provisioning Over Active USB (`SET_WIFI` / `CLEAR_WIFI`)
1. Open the Swing Dashboard (`http://localhost:6080` in Docker noVNC or native `./scripts/run.sh`) and click **Wi-Fi Setup...**.
2. Enter your Wi-Fi **SSID** and masked **Password**, then click **Provision & Connect Wi-Fi**:
   - Credentials are encrypted (`AES-256-GCM`) to `LocalManagementServer` (bound strictly to trusted local/internal container interfaces; never sent over unauthenticated RMI or logged) and sent over USB (`SET_WIFI` `"pass"` field) **without interrupting active USB acquisition**.
   - FeatureIQ polls `Fiq1ProtocolParser.StatusInfo` (`wifiConnected`, `ip`, `tcpPort`, `rssi`) and verifies the wireless `FIQ1` TCP endpoint (`47891`) before switching transport—automatically keeping or restoring USB fallback if association fails (invalid credentials) or handover fails.
3. Ensure your laptop/Docker host and ESP32 share an accessible Wi-Fi network without AP/Client Isolation.

## 3. Wireless Acquisition, Disconnect, Router Restart & USB Fallback Checks
1. Confirm `WIFI: STANDBY (USB ACTIVE)` transitions cleanly after provisioning/verification to `ESP32: CONNECTED (WIFI | <ip>:47891)` and `WIFI: LIVE (<ip> | <rssi> dBm)`.
2. Confirm live waveforms, FFT spectrum, `10s / 30s / 60s` window summaries, baselines, aggregated anomalies, and auto/on-demand reports populate with `DataOrigin=LIVE_HARDWARE`.
3. **Router Restart / Disconnect Test**: Power-cycle the ESP32 or Wi-Fi AP and confirm clean TCP disconnect followed by automatic USB fallback restore (if USB connected) or automatic Wi-Fi reconnect when the router returns.
4. **Disconnect & Clear Test**: In **Wi-Fi Setup...**, test **Disconnect Wi-Fi** (restores USB fallback if attached) and **Clear Saved Wi-Fi** (`CLEAR_WIFI` via USB without interrupting live USB acquisition).
