# FeatureIQ — Academic Submission Visual Assets Index

All files in this directory are genuine captures from the live running FeatureIQ system or high-resolution vector (`SVG`) and print-ready (`PNG`, 150+ DPI from exact vector canvas) diagrams generated directly from the implemented codebase.

## 1. Genuine Application & Database Screenshots

| File | Description | Resolution |
|---|---|---|
| [01_dashboard_acoustic_waveform.png](01_dashboard_acoustic_waveform.png) | FeatureIQ Java Swing Dashboard in **Recorded Acoustic Waveform Replay** (`ESC-50` 16 kHz WAV), showing `DB: MYSQL CONNECTED`, `TONAL_ALARM` (`90.7%`), live waveform, FFT spectrum (`437.5 Hz`), 16 extracted features, and prioritized anomalies. | `1480 x 978` |
| [02_dashboard_seismic_waveform.png](02_dashboard_seismic_waveform.png) | FeatureIQ Java Swing Dashboard in **Recorded Seismic Waveform Analysis** (`EarthScope FDSN` 100 Hz trace, `150%` UI zoom), showing `DB: MYSQL CONNECTED`, `SEISMIC_BODY_ARRIVAL` (`93.9%`), and seismic waveform/spectrum. | `2220 x 1448` |
| [03_mysql_table_structure.png](03_mysql_table_structure.png) | Live `MySQL 8.4` CLI `SHOW TABLES` and `DESCRIBE` output for all 5 tables (`devices`, `waveform_sessions`, `waveform_features`, `classification_results`, `anomaly_events`). | `1850 x 2376` |
| [04_mysql_stored_records.png](04_mysql_stored_records.png) | Live `MySQL 8.4` CLI query output showing row counts and persisted records across `devices`, `waveform_sessions`, `waveform_features`, `classification_results`, and `anomaly_events`. | `1850 x 1375` |
| [05_dashboard_database_session_history.png](05_dashboard_database_session_history.png) | FeatureIQ Swing Dashboard (`125%` zoom) after JVM restart showing `DB: MYSQL CONNECTED` and persisted cross-session records loaded from MySQL in **Database / Session History**. | `1850 x 1212` |
| [06_demo_launcher_ui.png](06_demo_launcher_ui.png) | FeatureIQ Faculty Demonstration Launcher (`125%` default zoom) displaying all 10 demo options and high-contrast source preview (`CircularWaveformBuffer.java`). | `1826 x 1188` |
| [docker_novnc_waiting.png](docker_novnc_waiting.png) | Docker Compose Swing + noVNC browser UI (`http://localhost:6080`) in **Live Acoustic Acquisition** waiting state (`ESP32: WAITING FOR DEVICE`, `RMI: ACTIVE`, `DB: MYSQL CONNECTED`). | `1920 x 937` |
| [docker_novnc_replay.png](docker_novnc_replay.png) | Docker Compose Swing + noVNC browser UI running **Recorded Acoustic Waveform Replay** (`AMBIENT_NOISE__4-160999-A-10.wav`, `130` frames, `93.3%`, persistent in `featureiq-mysql`). | `1920 x 937` |
| [docker_demo_center_overview.png](docker_demo_center_overview.png) | Browser Faculty Demonstration Center (`http://localhost:8080`) showing live 4-container health probes, RMI telemetry, read-only MySQL ping, and pending ESP32 notice. | `1600 x 1020` |
| [docker_demo_center_mysql.png](docker_demo_center_mysql.png) | Browser Faculty Demonstration Center **MySQL Tables & Records** read-only inspector displaying schema columns and live row counts across all 5 tables. | `1600 x 1020` |
| [docker_demo_center_code.png](docker_demo_center_code.png) | Browser Faculty Demonstration Center **Core Java Data Structures** view displaying complexity table and line-numbered source inspection (`CircularWaveformBuffer.java`). | `1600 x 1020` |
| [docker_demo_center_diagrams.png](docker_demo_center_diagrams.png) | Browser Faculty Demonstration Center **Architecture Diagrams & Screenshots** interactive gallery. | `1600 x 1020` |
| [docker_novnc_live_esp32.png](docker_novnc_live_esp32.png) | Docker Compose Swing + noVNC (`http://localhost:6080`) automatically streaming **Live Acoustic Acquisition** from plugged-in `ESP32-INMP441-01` (`ttyACM0`), showing `MACHINERY_HUM` (`97.2% \| EDGE_AI_ESP32`), live waveform, `125.0 Hz` FFT peak, and `DB: MYSQL CONNECTED`. | `1920 x 1080` |
| [docker_demo_center_live_esp32.png](docker_demo_center_live_esp32.png) | Browser Faculty Demonstration Center (`http://localhost:8080`) with green `ESP32 Live Hardware Connected on ttyACM0` status and live streamed telemetry. | `1600 x 1020` |
| [docker_demo_center_live_monitor.png](docker_demo_center_live_monitor.png) | Browser **Live Hardware & Waveform Monitor** rendering time-domain waveform, FFT peak (`125.0 Hz`), DSP features table, and `MACHINERY_HUM` predictions. | `1600 x 1040` |
| [github_io_live_bridge.png](github_io_live_bridge.png) | Live **`https://siddharth070707.github.io/FeatureIQ/`** bridged to local Docker (`127.0.0.1:8080`), streaming live ESP32 `ttyACM0` audio frames (`16,176` frames, `97.2%` `EDGE_AI_ESP32`). | `1600 x 1040` |

## 2. Print-Ready Vector & High-Resolution Diagrams (SVG + PNG)

| Asset Pair | Description | PNG Resolution |
|---|---|---|
| [07_circuit_esp32_inmp441.svg](07_circuit_esp32_inmp441.svg) / [PNG](07_circuit_esp32_inmp441.png) | Hardware wiring diagram for **ESP32-WROOM-32 + INMP441 I2S MEMS Microphone** (`VDD->3.3V`, `GND->GND`, `L/R->GND`, `SCK->GPIO26`, `WS->GPIO25`, `SD->GPIO33`). | `2188 x 1282` |
| [08_system_architecture.svg](08_system_architecture.svg) / [PNG](08_system_architecture.png) | Complete 5-tier system architecture covering Edge Node, Recorded Acoustic/Seismic ML pipelines, Java Core & Data Structures, MySQL JDBC, and Java RMI Swing UI. | `2438 x 1438` |
| [09_java_rmi_interaction.svg](09_java_rmi_interaction.svg) / [PNG](09_java_rmi_interaction.png) | Java RMI sequence diagram illustrating `SwingWorker` polling, `LocateRegistry (1099)`, `FrameProcessingQueue`, and transactional JDBC persistence. | `2250 x 1344` |
| [10_database_er_diagram.svg](10_database_er_diagram.svg) / [PNG](10_database_er_diagram.png) | Complete Entity-Relationship diagram of the `featureiq` MySQL schema with PKs, FKs, unique keys, indexes, and cardinalities. | `2438 x 1532` |
| [11_docker_plug_and_play_architecture.svg](11_docker_plug_and_play_architecture.svg) / [PNG](11_docker_plug_and_play_architecture.png) | Portable Plug-and-Play Docker Compose System Architecture (`featureiq-mysql`, `featureiq-backend` with `/host-dev` `FIQ1` auto-detection, `featureiq-dashboard` Xvfb+x11vnc+noVNC). | `2400 x 1440` |

## 3. Wokwi Hardware Simulation Feasibility & Pending Physical Evidence

- **Wokwi Support Check**: Official Wokwi documentation supports `wokwi-esp32-devkit-v1` and audio output (`wokwi-buzzer`), **but does not provide a native built-in simulation part for the `INMP441` I2S digital MEMS microphone** (only generic/analog ADC microphone mocking or custom C chips). Per project integrity rules, **no synthetic Wokwi microphone simulation was fabricated**.
- **Physical Hardware Status**: Verified live inside Docker with physical `ESP32-WROOM-32 + INMP441` (`ESP32-INMP441-01` on `/host-dev/ttyACM0`, `115200` baud `FIQ1` protocol, `326,793` B flash / `32,672` B RAM), including automatic UI switch to `Live Acoustic Acquisition`, MySQL persistence, and USB unplug/replug hot-plug recovery.
