# FeatureIQ — Portable Docker Deployment & Wireless Discovery Guide

This guide explains how to deploy **FeatureIQ** as a portable 3-container Docker Compose stack (`featureiq-mysql`, `featureiq-backend`, `featureiq-dashboard` noVNC) without installing Java, Maven, MySQL, Python, or Arduino IDE on the evaluator's machine.

---

## 1. Architecture & Containers (`docker-compose.yml`)

1. **`featureiq-mysql` (`mysql:8.4`)**:
   - Initializes database `featureiq` cleanly from `database/schema.sql` and persists all 8 tables in named volume `featureiq_mysql_data`.
   - Mapped to host port **`3307 -> 3306`** so it does not collide with an existing local MySQL server on port `3306`.
   - Non-destructive startup schema migrations (`CREATE TABLE IF NOT EXISTS`) add `anomaly_episodes`, `baseline_profiles`, and `analysis_reports` without deleting or altering prior records.
2. **`featureiq-backend` (`featureiq-backend:1.0.0`)**:
   - Connects to MySQL over Docker bridge network `featureiq-net`, exports `FeatureIQService` over Java RMI (`11099 -> 1099`, object port `1100`), and binds UDP discovery port `47890 -> 47890/udp`.
   - Supports optional pre-configured ESP32 Wi-Fi IP via `FEATUREIQ_ESP32_WIFI_HOST` / `FEATUREIQ_ESP32_WIFI_PORT` (`47891`) and runtime connection via the dashboard's **Wi-Fi IP...** dialog.
   - Retains non-privileged USB serial fallback (`/dev` mapped read/write to `/host-dev`, `device_cgroup_rules: ["c 166:* rwm", "c 188:* rwm"]`, `cap_drop: [ALL]`, `no-new-privileges:true`).
3. **`featureiq-dashboard` (`featureiq-dashboard:1.0.0`)**:
   - Renders the full Java Swing GUI (`FeatureIQDashboardFrame`) via `Xvfb` + `openbox` + `x11vnc` + `noVNC` at **[http://localhost:6080](http://localhost:6080)**.

---

## 2. Quick Start

```bash
cp -n .env.docker.example .env
docker compose up -d --build
```

Verify container health and persistent tables:
```bash
docker compose ps
```
Open **[http://localhost:6080](http://localhost:6080)** in any browser.

---

## 3. Wireless ESP32 Networking & Platform Limitations

Understanding Docker network behavior is essential for wireless hardware discovery:

| Connection Mode | Default Bridge (`docker-compose.yml`) | Linux Host Network Override (`docker-compose.wifi-host.yml`) | Platform Limitations |
|---|---|---|---|
| **Manual Wi-Fi IP (`FEATUREIQ_ESP32_WIFI_HOST` or UI `Wi-Fi IP...`)** | **Works out of the box** (container initiates outbound TCP to `<esp32-ip>:47891` through NAT) | Works | Works on **Linux, macOS, and Windows** as long as host & ESP32 share an accessible Wi-Fi/LAN subnet. |
| **Directed UDP Unicast Beacon -> Host `:47890`** | Supported (`47890:47890/udp` port mapping) | Supported | Requires knowing host IP if not broadcasting. |
| **LAN UDP Broadcast Auto-Discovery (`255.255.255.255:47890`)** | **Not forwarded across Docker bridge NAT** | **Supported on Linux** via `docker compose -f docker-compose.yml -f docker-compose.wifi-host.yml up -d` | Docker Desktop on **macOS / Windows** runs inside a Linux VM where `network_mode: host` does not bridge L2 LAN broadcasts from host Wi-Fi interfaces; use **Manual Wi-Fi IP** or run native JVM (`./scripts/run.sh`). |
| **USB Serial Fallback (`/dev/ttyACM*` / `/dev/ttyUSB*`)** | Supported on **Linux Docker Engine** via `/host-dev` + cgroup rules | Supported on Linux | **macOS Docker Desktop** cannot pass `/dev/tty.*` into Linux containers; **Windows WSL2** requires `usbipd-win` attachment. |
| **Hospitality / Campus Guest Wi-Fi** | Blocked if **AP/Client Isolation** is active | Blocked if **AP/Client Isolation** is active | Many campus routers block peer-to-peer LAN TCP/UDP between devices; use a personal mobile hotspot, private router, ESP32 SoftAP, or USB serial fallback. |

---

## 4. Offline Image Packaging

On a machine with internet access:
```bash
docker compose build
docker compose pull featureiq-mysql
docker save -o featureiq-docker-images.tar \
  mysql:8.4 \
  featureiq-backend:1.0.0 \
  featureiq-dashboard:1.0.0
```

On an offline evaluation machine:
```bash
docker load -i featureiq-docker-images.tar
cd FeatureIQ
docker compose up -d --no-build
```

---

## 5. Useful Operations

| Action | Command |
|---|---|
| Check container health & ports | `docker compose ps` |
| Tail backend & discovery logs | `docker compose logs -f featureiq-backend` |
| Inspect persistent MySQL row counts | `docker exec featureiq-mysql env MYSQL_PWD=featureiq_demo_pass mysql -u featureiq_user -D featureiq -t -e "SHOW TABLES; SELECT COUNT(*) FROM waveform_features; SELECT COUNT(*) FROM analysis_reports;"` |
| Stop stack while preserving DB volume | `docker compose down` |
| Full reset including DB volume (**destructive**) | `docker compose down -v` |
