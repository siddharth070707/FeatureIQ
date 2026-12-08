# FeatureIQ Return Checklist

Complete these steps when you return with the ESP32-WROOM-32 and INMP441 hardware:

## 1. Hardware Wiring Verification
Confirm all jumper wire connections between the **INMP441 I2S Microphone** and **ESP32-WROOM-32**:

| INMP441 Pin | ESP32-WROOM-32 Pin | Notes |
|---|---|---|
| `VDD` | `3.3V` | Do NOT connect to 5V |
| `GND` | `GND` | Common ground |
| `SCK` (BCLK) | `GPIO26` | I2S bit clock |
| `WS` (LRCLK) | `GPIO25` | I2S word select |
| `SD` (DOUT) | `GPIO33` | I2S serial data |
| `L/R` | `GND` | Selects Left channel |

## 2. Database Setup (MySQL)
1. Start MySQL if not running: `sudo systemctl status mysql`
2. Configure credentials in `.env` or `database/db.properties` (copied from `database/db.properties.template`).
3. Run `./scripts/init-db.sh` to create the `featureiq` database, tables, and application user.

## 3. Serial Port Selection & Permissions
1. Plug the ESP32 into USB.
2. Check detected serial port: `ls -l /dev/ttyUSB* /dev/ttyACM*`
3. Verify your user is in the `dialout` group (`groups` — if not, `sudo usermod -aG dialout $USER`).

## 4. Firmware Upload (Do Not Upload Blindly)
1. Review `firmware/FeatureIQ_ESP32/FeatureIQ_ESP32.ino`.
2. Upload using Arduino IDE or:
   `/opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli upload -p /dev/ttyUSB0 --fqbn esp32:esp32:esp32 firmware/FeatureIQ_ESP32`
3. Verify serial output at `115200` baud shows `STATUS` and `FRAME` JSON packets.

## 5. Physical Hardware & End-to-End Testing
1. Launch FeatureIQ (`./scripts/run.sh`) or start RMI server + Dashboard.
2. Select **Live Acoustic Acquisition** mode and choose `/dev/ttyUSB0`.
3. Speak, clap, or play a test tone near the INMP441 and confirm live waveform, FFT spectrum, Edge AI label, and MySQL persistence.

## 6. Final Demonstration & Submission Screenshots
1. Capture live hardware screenshots if required (offline recorded-mode dashboard screenshots are already prepared in `docs/screenshots/`).
2. Verify PO1–PO11 and PSO1–PSO3 mappings in `docs/PROJECT_REPORT.md` against your institution's official syllabus sheet.
