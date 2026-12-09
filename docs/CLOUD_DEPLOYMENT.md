# FeatureIQ — Public Cloud Deployment Guide

This guide documents how FeatureIQ deploys publicly over HTTPS while preserving 100% of the existing local Java Swing + RMI + Docker Compose + ESP32 academic system.

---

## 1. Selected Free Cloud Stack (Verified No-Credit-Card Tiers)

| Layer | Provider / Runtime | Plan Limits & Persistence | Estimated Cost |
|---|---|---|---|
| **Public Web Dashboard** | **GitHub Pages** (`https://siddharth070707.github.io/FeatureIQ/`) | Static HTTPS via GitHub Actions (`.github/workflows/deploy-pages.yml`), global CDN, stays online 24/7 regardless of laptop state | **$0 / month** |
| **Java Cloud Backend** | **Render Free Web Service** (`docker/Dockerfile.cloud` via `render.yaml`) | Docker (`eclipse-temurin:21-jre`), 512 MB RAM (`-Xmx288m`), 750 free hours/month, managed HTTPS (`*.onrender.com`); auto-sleeps after 15 min idle (~30–60s cold start) | **$0 / month** |
| **Persistent Cloud Database** | **TiDB Cloud Starter (Serverless)** *(MySQL 8.0 compatible TLS)* | No credit card required (`$0` spend limit), **5 GiB** persistent row storage per cluster, 50M RUs/month; JDBC TLS (`sslMode=VERIFY_CA&useSSL=true`) via `AutoReconnectingRepository` | **$0 / month** |

> **Native MySQL Alternative:** **Filess.io** offers native MySQL 8 without a credit card (`10 MB` storage / 5 concurrent connections), which is tight for high-frame telemetry logs compared to TiDB Cloud Starter (`5 GiB`). **Oracle Always Free MySQL HeatWave** (`50 GB`) requires card verification at signup.

---

## 2. Cloud Architecture & Security Boundaries

```text
  [Visitor Browser: Desktop / Mobile]
        │ HTTPS (GitHub Pages: https://siddharth070707.github.io/FeatureIQ/)
        ▼
  [Render HTTPS Ingress] ──► [FeatureIQCloudServer :8080 (Java 21 Core)]
                                 ├── Read-Only GET API (/api/health, /api/state, /api/history, /api/benchmarks, /api/reports/export)
                                 ├── Public Demo Switcher (POST /api/demo/replay: Acoustic / Seismic / Window)
                                 ├── Auth Bearer Telemetry (POST /api/telemetry/ingest -> DataOrigin=LIVE_HARDWARE)
                                 ├── Auth Bearer Admin (POST /api/admin/baseline -> Protected baseline writes)
                                 └── AutoReconnectingRepository ──TLS 4000──► [TiDB Cloud / MySQL 9 Tables]

  [Local ESP32-INMP441 (/dev/ttyACM0 USB or Wi-Fi 47891)]
        └── CloudTelemetryUplink / CloudTelemetryBridgeMain (./scripts/cloud-bridge.sh)
              ──Outbound HTTPS POST + Bearer Token──► /api/telemetry/ingest  (Zero router port forwarding)
```

### Key Security Rules Enforced
1. **No Exposed Internal Ports:** MySQL (`3306`/`3307`/`4000`), Java RMI (`1099`/`11099`), noVNC (`6080`), and local Wi-Fi provisioning (`18443`) are **never** exposed on public cloud endpoints.
2. **Privilege Separation:** `FEATUREIQ_TELEMETRY_TOKEN` (live ESP32 ingest only) and `FEATUREIQ_ADMIN_TOKEN` (baseline/report mutations) are independent Bearer secrets validated in constant time (`MessageDigest.isEqual`). Unconfigured tokens fail closed (`503`/`401`).
3. **Database Reliability (`AutoReconnectingRepository` + `DbConfig`):** Supports both JDBC and `mysql://user:pass@host:4000/db` TLS URIs, retries transient startup delays, evicts idle cloud sockets, and automatically promotes temporary in-memory buffering back to MySQL without remaining trapped in `IN_MEMORY_FALLBACK`.
4. **Scientific Integrity:** When hardware is offline (`hardwareOnline=false`), the dashboard clearly indicates offline status, serves authentic recorded `ESC-50`, `MIMII`, or `EarthScope` replay (plus verified fallback snapshots during Render cold starts), and never fabricates sensor readings.

---

## 3. Dataset Redistribution & Attribution Verification

- **ESC-50 Subset:** `CC BY-NC 3.0` (Non-Commercial Attribution — suitable for open academic demos with attribution).
- **MIMII `0 dB` Industrial Subset (Zenodo `3384388`):** `CC BY-SA 4.0` (Attribution-ShareAlike — Hitachi, Ltd., DCASE 2019).
- **EarthScope / IRIS FDSN Seismograms:** `CC0` / FDSN Open Access (historical playback only; not earthquake prediction).

---

## 4. Connecting Your Real ESP32 to the Cloud Backend

No router port forwarding is required because your local bridge makes outbound HTTPS requests over port `443`:

```bash
cp .env.cloud.example .env.cloud
# Set FEATUREIQ_CLOUD_URL=https://<your-render-service>.onrender.com
# Set FEATUREIQ_TELEMETRY_TOKEN=<matching Render FEATUREIQ_TELEMETRY_TOKEN>
./scripts/cloud-bridge.sh
```

Or add `FEATUREIQ_CLOUD_URL` and `FEATUREIQ_TELEMETRY_TOKEN` directly to your local `.env` when running Docker Compose so `FeatureIQServiceImpl` forwards `LIVE_HARDWARE` frames automatically while keeping `/dev/ttyACM0` and your local Swing dashboard running simultaneously.
