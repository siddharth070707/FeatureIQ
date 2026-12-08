# FeatureIQ — Plug-and-Play Docker Deployment Guide

This guide explains how to run **FeatureIQ** as a portable, multi-container Docker Compose stack so an evaluator or faculty member can launch the complete system without installing **Java, Maven, MySQL, Python, or Arduino IDE** on the host machine.

---

## 1. Prerequisites (Faculty Evaluation Machine)

- **Linux (Recommended — Full USB Hardware Plug-and-Play)**:
  - Docker Engine (`>= 24.x`) and Docker Compose v2 (`docker compose`)
  - Pre-flashed **ESP32-WROOM-32 + INMP441** module connected via USB data cable (either before or after `docker compose up -d`)
  - Web browser (Chrome, Firefox, Edge) for the noVNC dashboard UI at `http://localhost:6080`
- **Windows / macOS (Important OS Limitation)**:
  - **Linux Docker Engine** mounts host `/dev` and USB serial character device rules directly into the backend container.
  - **macOS (Docker Desktop)** runs Linux containers inside a macOS VM that does **not** expose `/dev/tty.*` / USB serial devices into containers. Recorded Acoustic & Recorded Seismic modes work normally, while physical ESP32 streaming on macOS requires running the native JVM build instead of a container.
  - **Windows (Docker Desktop + WSL2)** does **not** attach host COM ports by default; physical ESP32 passthrough into Linux containers requires attaching the USB adapter into WSL2 first using `usbipd-win` (`usbipd bind` + `usbipd attach --wsl`), or running the native Windows JVM build. **USB hardware passthrough has been verified on Ubuntu Linux; Windows/macOS USB passthrough is documented as an OS hypervisor limitation rather than claimed as tested.**

---

## 2. Quick Start (Ubuntu Linux)

From the `FeatureIQ/` root directory:

```bash
# Optional: verify host dialout group GID (default is 20 on Ubuntu/Debian)
cp -n .env.docker.example .env

# Build and start MySQL, Java RMI Backend, and Swing+noVNC Dashboard
docker compose up -d --build
```

Then open in any web browser:

- **FeatureIQ Swing Dashboard (via noVNC)**: [`http://localhost:6080`](http://localhost:6080)
- **Faculty Demonstration Center (Read-Only Web Portal)**: [`http://localhost:8080`](http://localhost:8080)

### What Happens Automatically

1. **`featureiq-mysql` (`mysql:8.4`)**:
   - Initializes database `featureiq` and creates application user `featureiq_user` automatically.
   - Executes [`database/schema.sql`](../database/schema.sql) on first boot to create `devices`, `waveform_sessions`, `waveform_features`, `classification_results`, and `anomaly_events`.
   - Persists all records in named Docker volume `featureiq_mysql_data` across container restarts (`docker compose restart` / `down` + `up -d`).
   - Host port defaults to **`3307 -> 3306`** so it never conflicts with an existing local MySQL server on port `3306`.
2. **`featureiq-backend` (`featureiq-backend:1.0.0`)**:
   - Waits for `featureiq-mysql` healthcheck, initializes `MySqlWaveformRepository` JDBC pool, and starts Java RMI Registry (`1099`, host mapped `11099 -> 1099`) and object export port (`1100`).
   - Runs background daemon `FeatureIQ-Esp32AutoDetector`, scanning `/host-dev` (`ttyACM*` and `ttyUSB*`) every ~2 seconds.
   - Safely identifies ESP32 hardware using a non-destructive `FIQ1` handshake at `115200` baud (`500 ms` passive listen, optional `PING`, `1600 ms` response check for `"proto":"FIQ1"`). Non-FIQ1 USB serial devices are put on a 20-second cooldown and never flooded.
   - As soon as a valid `FIQ1` ESP32 is detected (plugged in before OR after startup), the backend starts live acquisition immediately without manual port selection or clicking `Start`.
   - If the USB cable is unplugged (`EOF` / read failure), the bridge cleanly closes the serial port, records a disconnect status, and switches to `WAITING_FOR_DEVICE`. Plugging the ESP32 back in resumes live streaming automatically.
3. **`featureiq-dashboard` (`featureiq-dashboard:1.0.0`)**:
   - Launches the actual **Java Swing** dashboard (`FeatureIQDashboardFrame`) inside an `Xvfb` `:99` display + `openbox` + `x11vnc` + `noVNC`/`websockify` on port `6080`.
   - Retries RMI lookup until `featureiq-backend:1099` is ready (`FEATUREIQ_RMI_EMBEDDED_FALLBACK=false`).
   - Automatically synchronizes its UI `Mode` dropdown to **Live Acoustic Acquisition** and its `Source` dropdown to the active ESP32 port whenever live acquisition becomes active.
   - Remains interactive in the browser so the evaluator can inspect real-time waveforms, FFT spectrum, 16+ DSP features, Edge AI predictions, priority anomalies, and MySQL Session History, or switch between **Live Acoustic**, **Recorded Acoustic Replay**, and **Recorded Seismic Analysis**.
4. **`featureiq-demo-center` (`featureiq-demo-center:1.0.0`)**:
   - Runs a strictly read-only Java HTTP server (`DemoCenterHttpServer`) on port `8080` (`GET` only; `405` on mutations).
   - Provides browser tabs for Overview & Live Probes, Embedded Live Swing Dashboard (`:6080`), Read-Only MySQL Tables & Records (`SET SESSION TRANSACTION READ ONLY`), Java Source Code, Core Data Structures, Java RMI Architecture, JDBC Layer, ESP32 Firmware & Edge AI, Docker Compose Status, Test Results & ML Metrics, High-Res SVG/PNG Architecture Diagrams & Screenshots, and Formatted Documentation (`VIVA_GUIDE.md`, `PROJECT_REPORT.md`, etc.).

---

## 3. Non-Privileged Container Hardware Security

`featureiq-backend` avoids `privileged: true` while still supporting USB hot-plug across `/host-dev`:

```yaml
volumes:
  - /dev:/host-dev
device_cgroup_rules:
  - "c 166:* rwm"   # Linux USB CDC-ACM (ttyACM*)
  - "c 188:* rwm"   # Linux USB-to-Serial (ttyUSB* - CP210x, CH340, FTDI)
group_add:
  - "${DIALOUT_GID:-20}"
cap_drop:
  - ALL
security_opt:
  - no-new-privileges:true
```

---

## 4. Offline Image Packaging (No Internet Required During Demo)

To deliver FeatureIQ to a faculty computer that has no internet access:

### On the build machine (with internet):
```bash
docker compose build
docker compose pull featureiq-mysql
docker save -o featureiq-docker-images.tar \
  mysql:8.4 \
  featureiq-backend:1.0.0 \
  featureiq-dashboard:1.0.0 \
  featureiq-demo-center:1.0.0
```

Package `featureiq-docker-images.tar` alongside `FeatureIQ/` (`docker-compose.yml`, `.env.docker.example`, `database/schema.sql`, etc.).

### On the faculty machine (offline):
```bash
docker load -i featureiq-docker-images.tar
cd FeatureIQ
docker compose up -d --no-build
```

---

## 5. Useful Operations & Troubleshooting

| Task | Command / Action |
|---|---|
| Check container health & ports | `docker compose ps` |
| Stream live backend & ESP32 detector logs | `docker compose logs -f featureiq-backend` |
| Verify MySQL stored rows | `docker exec featureiq-mysql mysql -ufeatureiq_user -pfeatureiq_demo_pass -e "SELECT COUNT(*) FROM waveform_sessions; SELECT COUNT(*) FROM waveform_features;" featureiq` |
| Change host `dialout` GID (if not `20`) | Run `getent group dialout` on host and set `DIALOUT_GID=<gid>` in `.env` |
| Stop containers while keeping DB data | `docker compose down` |
| Full reset including MySQL volume | `docker compose down -v` |
