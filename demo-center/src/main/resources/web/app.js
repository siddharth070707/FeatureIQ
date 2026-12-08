const state = {
  view: "live",
  runtimeMode: "detecting", // "live-server", "docker-bridge", "static-pages"
  apiBase: "",
  staticFilesCache: null,
  staticDemoFrames: null,
  overview: null,
  catalog: null,
  tests: null,
  selectedFilesByView: {},
  mysqlTables: null,
  selectedMysqlTable: "waveform_sessions",
  mysqlOffset: 0,
  mysqlSessionFilter: "",
  // Live telemetry & Web Serial state
  telemetry: null,
  demoReplayRunning: false,
  demoFrameIdx: 0,
  serial: {
    supported: typeof navigator !== "undefined" && "serial" in navigator,
    port: null,
    reader: null,
    writer: null,
    connected: false,
    streaming: false,
    portLabel: "",
    deviceId: "",
    framesProcessed: 0,
    waveBuffer: [],
    anomalies: [],
    labelCounts: {},
    rmsHistory: [],
    latestTelemetry: null,
    keepReading: false
  }
};

const VIEW_META = {
  live: ["Live Hardware & Waveform Monitor", "Streams live FIQ1 telemetry automatically from local Docker Compose or direct Chrome/Edge Web Serial USB."],
  overview: ["Overview & System Status", "Live Docker container health probes, RMI telemetry, MySQL connectivity, and hardware readiness."],
  dashboard: ["Live Swing Dashboard (noVNC)", "Interactive Java Swing waveform visualizer streamed over browser noVNC on port 6080."],
  mysql: ["MySQL Tables & Records (Read-Only)", "Inspect schema columns, row counts, and persisted waveform/classification records cleanly."],
  "java-all": ["Java Source Code Explorer (Read-Only)", "Browse DSP, Serial, RMI, JDBC, and Swing client classes with line numbers."],
  "data-structures": ["Core Java Data Structures", "CircularWaveformBuffer, AnomalyPriorityQueue, ClassificationFeatureLookup, WaveformHistoryStore, FrameProcessingQueue."],
  rmi: ["Java RMI Server & Client Architecture", "Remote contract, registry binding, async worker thread, and live RMI status snapshot."],
  jdbc: ["Java JDBC & MySQL Schema", "Pooled transactional JDBC repository, DbConfig external credentials, fallback repository, and schema.sql."],
  firmware: ["ESP32 Firmware & Edge AI", "ESP32-WROOM-32 + INMP441 I2S acquisition, local C++ FFT, FIQ1 protocol, and Edge AI tree parity."],
  docker: ["Docker Status & Plug-and-Play Compose", "Non-privileged USB cgroup configuration, multi-stage Dockerfiles, health checks, and deployment docs."],
  tests: ["Automated Test Results & ML Metrics", "Actual Maven Surefire XML reports and held-out ESC-50 / EarthScope model metrics."],
  diagrams: ["Architecture Diagrams & Screenshots", "Print-ready SVG/PNG system diagrams and genuine captured dashboard/MySQL screenshots."],
  docs: ["Documentation & Faculty Viva Guide", "Formatted technical reports, compliance checklist, Docker deployment guide, and Viva Q&A."]
};

function esc(value) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

async function fetchWithTimeout(url, timeoutMs = 2200) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function fetchJson(pathOrUrl) {
  const url = pathOrUrl.startsWith("http") ? pathOrUrl : `${state.apiBase}${pathOrUrl}`;
  const res = await fetchWithTimeout(url, 4000);
  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.error || `HTTP ${res.status}`);
  }
  return data;
}

function isLiveApiActive() {
  return state.runtimeMode === "live-server" || state.runtimeMode === "docker-bridge";
}

function getNoVncUrl() {
  const port = state.overview?.dashboardPublicPort || 6080;
  const host = window.location.hostname || "localhost";
  const proto = state.runtimeMode === "static-pages" ? "http:" : window.location.protocol;
  return `${proto}//${host === "localhost" || host === "127.0.0.1" ? host : "localhost"}:${port}/vnc.html?autoconnect=true&resize=scale`;
}

async function detectRuntimeAndBridge() {
  // 1. Check same-origin Java HTTP API (e.g. Docker :8080)
  try {
    const res = await fetchWithTimeout("api/overview", 1600);
    const ct = res.headers.get("content-type") || "";
    if (res.ok && ct.includes("application/json")) {
      state.runtimeMode = "live-server";
      state.apiBase = "";
      state.overview = await res.json();
      return;
    }
  } catch (_) {}

  // 2. Check localhost Docker Demo Center bridge (works from https://*.github.io to http://localhost:8080)
  const localCandidates = ["http://127.0.0.1:8080/", "http://localhost:8080/"];
  for (const base of localCandidates) {
    try {
      const res = await fetchWithTimeout(`${base}api/overview`, 1400);
      const ct = res.headers.get("content-type") || "";
      if (res.ok && ct.includes("application/json")) {
        state.runtimeMode = "docker-bridge";
        state.apiBase = base;
        state.overview = await res.json();
        return;
      }
    } catch (_) {}
  }

  // 3. Fallback to bundled static GitHub Pages snapshot JSONs
  state.runtimeMode = "static-pages";
  state.apiBase = "";
  try {
    state.overview = await fetchJson("data/overview.json");
  } catch (e) {
    state.overview = { readOnlyMode: true, dashboardPublicPort: 6080, services: [], hardware: {}, rmi: {}, mysql: {} };
  }
}

function updateTopStatusChips() {
  const ov = state.overview || {};
  const rmi = ov.rmi || {};
  const mysql = ov.mysql || {};
  const hw = ov.hardware || {};

  const pillText = document.getElementById("modePillText");
  const serialStreaming = state.serial.connected && state.serial.framesProcessed > 0;
  if (serialStreaming) {
    pillText.textContent = "WEB SERIAL LIVE • READ-ONLY PORTAL";
  } else if (state.runtimeMode === "live-server") {
    pillText.textContent = "DOCKER LOCAL • READ-ONLY INSPECTION";
  } else if (state.runtimeMode === "docker-bridge") {
    pillText.textContent = "GITHUB.IO -> DOCKER LIVE BRIDGE";
  } else {
    pillText.textContent = "GITHUB PAGES + WEB SERIAL READY";
  }

  const chipRmi = document.getElementById("chipRmi");
  if (serialStreaming) {
    chipRmi.textContent = `Web Serial: LIVE (${state.serial.framesProcessed} frames)`;
    chipRmi.className = "status-chip ok";
  } else if (isLiveApiActive() && rmi.connected) {
    chipRmi.textContent = `Docker RMI: ACTIVE (${rmi.framesProcessed ?? 0} frames)`;
    chipRmi.className = "status-chip ok";
  } else if (state.serial.connected) {
    chipRmi.textContent = "Web Serial: PROBING FIQ1...";
    chipRmi.className = "status-chip warn";
  } else {
    chipRmi.textContent = state.runtimeMode === "static-pages" ? "Docker Bridge: Offline" : "RMI: UNREACHABLE";
    chipRmi.className = "status-chip warn";
  }

  const chipMysql = document.getElementById("chipMysql");
  if (isLiveApiActive() && mysql.connected) {
    chipMysql.textContent = "MySQL: READ-ONLY CONNECTED";
    chipMysql.className = "status-chip ok";
  } else if (state.runtimeMode === "static-pages") {
    chipMysql.textContent = "MySQL: Snapshot View";
    chipMysql.className = "status-chip warn";
  } else {
    chipMysql.textContent = "MySQL: OFFLINE";
    chipMysql.className = "status-chip err";
  }

  const chipHw = document.getElementById("chipHw");
  const liveConnected = serialStreaming || Boolean(hw.esp32Connected);
  const portName = serialStreaming ? state.serial.portLabel : hw.serialPort;
  if (liveConnected) {
    chipHw.textContent = `ESP32: LIVE (${portName || "FIQ1"})`;
    chipHw.className = "status-chip ok";
  } else if (state.serial.connected) {
    chipHw.textContent = "ESP32: PROBING WEB SERIAL...";
    chipHw.className = "status-chip warn";
  } else {
    chipHw.textContent = "ESP32: WAITING FOR HARDWARE";
    chipHw.className = "status-chip warn";
  }

  document.getElementById("sidebarNoVncLink").href = getNoVncUrl();
  document.getElementById("sidebarHwBadge").textContent = liveConnected
    ? `Streaming: ${portName || "ESP32-INMP441-01"}`
    : "Connect ESP32 via Docker or Web Serial";

  const banner = document.getElementById("hardwareBanner");
  banner.classList.remove("hidden", "live");
  if (serialStreaming) {
    banner.classList.add("live");
    banner.innerHTML = `<strong>Direct USB Web Serial Connected</strong> (<code>${esc(state.serial.deviceId || "ESP32-INMP441-01")}</code> @ 115200 baud) — streaming live INMP441 telemetry directly into the browser.`;
  } else if (isLiveApiActive() && hw.esp32Connected) {
    banner.classList.add("live");
    const bridgeLabel = state.runtimeMode === "docker-bridge" ? "via Local Docker Bridge (127.0.0.1:8080)" : "in Docker Backend";
    banner.innerHTML = `<strong>ESP32 Live Hardware Connected ${esc(bridgeLabel)}</strong> on <code>${esc(hw.serialPort)}</code> — automatic plug-and-play streaming active.`;
  } else if (state.serial.connected) {
    banner.innerHTML = `<strong>Web Serial Port Opened</strong> — awaiting FIQ1 frames (if Docker <code>featureiq-backend</code> is also running on <code>ttyACM0</code>, click Disconnect Web Serial so Docker keeps exclusive serial access).`;
  } else {
    banner.innerHTML = state.runtimeMode === "static-pages"
      ? `<strong>GitHub Pages Live Mode:</strong> Start <code>docker compose up -d</code> locally (automatic bridge) <strong>or</strong> click <strong>Connect ESP32 USB (Web Serial)</strong> in Chrome/Edge to stream live hardware directly here.`
      : `<strong>Physical Hardware Status: Waiting for USB Connection</strong> — plug in your ESP32-WROOM-32 + INMP441 board via USB and streaming starts automatically.`;
  }
}

async function refreshOverview(renderCurrent = false) {
  const prevMode = state.runtimeMode;
  await detectRuntimeAndBridge();
  updateTopStatusChips();
  if (prevMode !== state.runtimeMode) {
    state.catalog = null;
    state.tests = null;
    state.mysqlTables = null;
  }
  if (renderCurrent && ["overview", "docker", "rmi", "live"].includes(state.view)) {
    await renderView(state.view);
  }
}

async function ensureCatalog() {
  if (!state.catalog) {
    state.catalog = isLiveApiActive()
      ? await fetchJson("api/catalog")
      : await fetchJson("data/catalog.json");
  }
  return state.catalog;
}

async function ensureTests() {
  if (!state.tests) {
    state.tests = isLiveApiActive()
      ? await fetchJson("api/tests")
      : await fetchJson("data/tests.json");
  }
  return state.tests;
}

async function loadTextFileData(path) {
  if (isLiveApiActive()) {
    return await fetchJson(`api/file?path=${encodeURIComponent(path)}`);
  }
  if (!state.staticFilesCache) {
    state.staticFilesCache = await fetchJson("data/files.json");
  }
  const f = state.staticFilesCache[path];
  if (!f) throw new Error(`File not bundled in static snapshot: ${path}`);
  return f;
}

function getAssetUrl(relPath) {
  if (isLiveApiActive()) {
    return `${state.apiBase}api/asset?path=${encodeURIComponent(relPath)}`;
  }
  return `assets/${relPath}`;
}

function setActiveNav(view) {
  state.view = view;
  document.querySelectorAll(".nav-btn").forEach((b) => {
    b.classList.toggle("active", b.dataset.view === view);
  });
  const [title, sub] = VIEW_META[view] || ["FeatureIQ", ""];
  document.getElementById("viewTitle").textContent = title;
  document.getElementById("viewSubtitle").textContent = sub;
}

async function renderView(view) {
  setActiveNav(view);
  const ws = document.getElementById("workspace");
  ws.innerHTML = `<div class="card"><p class="muted">Loading ${esc(VIEW_META[view]?.[0] || view)}...</p></div>`;

  try {
    if (view === "live") return await renderLiveMonitorView(ws);
    if (view === "overview") return await renderOverview(ws);
    if (view === "dashboard") return renderDashboardEmbed(ws);
    if (view === "mysql") return await renderMysqlView(ws);
    if (view === "tests") return await renderTestsView(ws);
    if (view === "diagrams") return await renderDiagramsView(ws);
    if (["java-all", "data-structures", "rmi", "jdbc", "firmware", "docker", "docs"].includes(view)) {
      return await renderCatalogFileBrowser(ws, view);
    }
  } catch (err) {
    ws.innerHTML = `<div class="card"><h3>Error</h3><p class="muted">${esc(err.message)}</p></div>`;
  }
}

// =========================================================================
// LIVE WAVEFORM, FFT, WEB SERIAL & DOCKER BRIDGE MONITOR
// =========================================================================
function computeSmallFft(samples, sampleRateHz) {
  if (!samples || samples.length < 32) {
    return { frequenciesHz: [], magnitudes: [], dominantFrequencyHz: 0 };
  }
  let n = 1;
  while (n * 2 <= samples.length) n *= 2;
  const mean = samples.slice(0, n).reduce((a, b) => a + b, 0) / n;
  const re = new Float64Array(n);
  const im = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const win = 0.5 * (1 - Math.cos((2 * Math.PI * i) / n));
    re[i] = (samples[i] - mean) * win;
  }
  // Bit reversal
  let j = 0;
  for (let i = 0; i < n; i++) {
    if (i < j) {
      [re[i], re[j]] = [re[j], re[i]];
      [im[i], im[j]] = [im[j], im[i]];
    }
    let m = n >> 1;
    while (m >= 1 && j >= m) { j -= m; m >>= 1; }
    j += m;
  }
  for (let s = 2; s <= n; s <<= 1) {
    const ang = (-2 * Math.PI) / s;
    const wRe = Math.cos(ang), wIm = Math.sin(ang);
    for (let k = 0; k < n; k += s) {
      let cRe = 1, cIm = 0;
      for (let off = 0; off < s / 2; off++) {
        const a = k + off, b = a + s / 2;
        const tRe = cRe * re[b] - cIm * im[b];
        const tIm = cRe * im[b] + cIm * re[b];
        re[b] = re[a] - tRe; im[b] = im[a] - tIm;
        re[a] += tRe; im[a] += tIm;
        const nxtRe = cRe * wRe - cIm * wIm;
        cIm = cRe * wIm + cIm * wRe;
        cRe = nxtRe;
      }
    }
  }
  const bins = n / 2;
  const freqs = [];
  const mags = [];
  let maxMag = -1, domFreq = 0;
  for (let k = 1; k < bins; k++) {
    const mag = (2 * Math.hypot(re[k], im[k])) / n;
    const hz = (k * sampleRateHz) / n;
    freqs.push(hz);
    mags.push(mag);
    if (mag > maxMag) { maxMag = mag; domFreq = hz; }
  }
  return { frequenciesHz: freqs, magnitudes: mags, dominantFrequencyHz: domFreq };
}

async function renderLiveMonitorView(ws) {
  ws.innerHTML = `
    <div class="card" style="margin-bottom:16px;">
      <div class="toolbar-row" style="justify-content:space-between; margin-bottom:0;">
        <div>
          <strong id="liveSourceHeading">Source: Initializing...</strong>
          <div class="muted-small" id="liveSourceSub">Checking local Docker Compose bridge and Web Serial ports</div>
        </div>
        <div style="display:flex; gap:8px; flex-wrap:wrap;">
          ${state.runtimeMode === "static-pages"
            ? `<button id="dockerBridgeBtn" class="btn btn-primary">Connect Local Docker Bridge (:8080)</button>`
            : ""}
          ${state.serial.supported && !(isLiveApiActive() && state.overview?.hardware?.esp32Connected && !state.serial.connected)
            ? `<button id="wsConnectBtn" class="btn ${state.serial.connected ? "btn-danger" : "btn-emerald"}">
                ${state.serial.connected ? "Disconnect Web Serial" : "Connect ESP32 USB (Web Serial)"}
               </button>`
            : (state.serial.supported ? "" : `<span class="badge badge-warn">Web Serial requires Chrome/Edge on HTTPS</span>`)}
          <button id="demoToggleBtn" class="btn btn-primary">${state.demoReplayRunning ? "■ Stop Sample Replay" : "▶ Play Sample Acoustic Demo"}</button>
        </div>
      </div>
    </div>

    <div class="grid-cards">
      <div class="card"><h3>RMS AMPLITUDE</h3><div class="kpi-value" id="kpiRms">0.0000</div><p class="muted">Normalized signal energy</p></div>
      <div class="card"><h3>PEAK AMPLITUDE</h3><div class="kpi-value" id="kpiPeak">0.0000</div><p class="muted">Absolute frame maximum</p></div>
      <div class="card"><h3>DOMINANT FREQ</h3><div class="kpi-value" id="kpiFreq">0.0 Hz</div><p class="muted">FFT spectral peak</p></div>
      <div class="card"><h3>AI CLASSIFICATION</h3><div class="kpi-value" id="kpiClass" style="font-size:21px;">AWAITING DATA</div><p class="muted" id="kpiClassSub">Conf: -- | Source: --</p></div>
    </div>

    <div class="live-graphs-grid">
      <div>
        <div class="canvas-box">
          <div style="display:flex; justify-content:space-between; margin-bottom:6px;">
            <strong style="font-size:13.5px;">TIME-DOMAIN WAVEFORM</strong>
            <span class="muted-small" id="waveMeta">16000 Hz</span>
          </div>
          <canvas id="waveCanvas" width="820" height="220"></canvas>
        </div>
        <div class="canvas-box" style="margin-bottom:0;">
          <div style="display:flex; justify-content:space-between; margin-bottom:6px;">
            <strong style="font-size:13.5px;">FFT FREQUENCY SPECTRUM</strong>
            <span class="muted-small" id="fftMeta">Dom: -- Hz</span>
          </div>
          <canvas id="fftCanvas" width="820" height="220"></canvas>
        </div>
      </div>

      <div class="card" style="padding:12px 14px;">
        <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:8px;">
          <h3 style="margin:0;">Extracted DSP Features</h3>
          <span class="badge badge-info" id="framesCountBadge">0 frames</span>
        </div>
        <div class="table-wrap" style="max-height:390px;">
          <table>
            <thead><tr><th>Feature</th><th>Value</th></tr></thead>
            <tbody id="liveFeaturesBody"></tbody>
          </table>
        </div>
        <p class="muted-small" id="liveLabelsSummary" style="margin-top:8px;">Label Counts: {}</p>
      </div>
    </div>

    <div class="card">
      <h3 style="margin-bottom:10px;">Live Priority Anomaly History</h3>
      <div class="table-wrap" style="max-height:240px;">
        <table>
          <thead><tr><th>Severity</th><th>Type</th><th>Origin</th><th>Score</th><th>Metric vs Threshold</th><th>Description</th></tr></thead>
          <tbody id="liveAnomalyBody"><tr><td colspan="6" class="muted">No anomalies detected yet.</td></tr></tbody>
        </table>
      </div>
    </div>
  `;

  const bridgeBtn = document.getElementById("dockerBridgeBtn");
  if (bridgeBtn) {
    bridgeBtn.addEventListener("click", async () => {
      await refreshOverview(true);
      if (!isLiveApiActive()) {
        alert("Could not reach local Docker Demo Center at http://127.0.0.1:8080.\n\n1. Ensure `docker compose up -d` is running locally.\n2. If Chrome/Edge prompted for Local Network Access permission, click Allow.");
      }
    });
  }

  const wsBtn = document.getElementById("wsConnectBtn");
  if (wsBtn) {
    wsBtn.addEventListener("click", async () => {
      if (state.serial.connected) {
        await disconnectWebSerial();
      } else {
        await connectWebSerialInteractive();
      }
      renderLiveMonitorView(ws);
    });
  }

  document.getElementById("demoToggleBtn").addEventListener("click", async () => {
    state.demoReplayRunning = !state.demoReplayRunning;
    if (state.demoReplayRunning && !state.staticDemoFrames) {
      state.staticDemoFrames = await fetchJson("data/demo-frames.json");
    }
    await renderLiveMonitorView(ws);
  });

  await pollAndPaintLiveMonitor();
}

function drawWaveformCanvas(samples) {
  const canvas = document.getElementById("waveCanvas");
  if (!canvas) return;
  const ctx = canvas.getContext("2d");
  const w = canvas.width, h = canvas.height;
  ctx.fillStyle = "#080d1a";
  ctx.fillRect(0, 0, w, h);

  ctx.strokeStyle = "#1e293b";
  ctx.lineWidth = 1;
  [0.25, 0.5, 0.75].forEach((f) => {
    ctx.beginPath();
    ctx.moveTo(0, h * f);
    ctx.lineTo(w, h * f);
    ctx.stroke();
  });

  if (!samples || samples.length < 2) {
    ctx.fillStyle = "#64748b";
    ctx.font = "13px monospace";
    ctx.fillText("Waiting for live ESP32 frames or sample replay...", 18, h / 2);
    return;
  }

  let peak = 0.05;
  for (const v of samples) peak = Math.max(peak, Math.abs(v));
  const scale = peak * 1.15;

  ctx.strokeStyle = "#22d3ee";
  ctx.lineWidth = 1.8;
  ctx.beginPath();
  for (let i = 0; i < samples.length; i++) {
    const x = (i / (samples.length - 1)) * w;
    const y = h / 2 - (samples[i] / scale) * (h * 0.44);
    if (i === 0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  }
  ctx.stroke();
}

function drawFftCanvas(spectrum) {
  const canvas = document.getElementById("fftCanvas");
  if (!canvas) return;
  const ctx = canvas.getContext("2d");
  const w = canvas.width, h = canvas.height;
  ctx.fillStyle = "#080d1a";
  ctx.fillRect(0, 0, w, h);

  const mags = spectrum?.magnitudes || [];
  const freqs = spectrum?.frequenciesHz || [];
  if (mags.length < 2) {
    ctx.fillStyle = "#64748b";
    ctx.font = "13px monospace";
    ctx.fillText("FFT spectrum awaits active frames...", 18, h / 2);
    return;
  }

  let maxMag = 1e-6;
  let maxIdx = 0;
  for (let i = 0; i < mags.length; i++) {
    if (mags[i] > maxMag) { maxMag = mags[i]; maxIdx = i; }
  }

  ctx.strokeStyle = "#38bdf8";
  ctx.fillStyle = "rgba(56, 189, 248, 0.16)";
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.moveTo(0, h - 18);
  for (let i = 0; i < mags.length; i++) {
    const x = (i / (mags.length - 1)) * w;
    const y = h - 18 - (mags[i] / maxMag) * (h - 36);
    ctx.lineTo(x, y);
  }
  ctx.lineTo(w, h - 18);
  ctx.closePath();
  ctx.fill();

  ctx.beginPath();
  for (let i = 0; i < mags.length; i++) {
    const x = (i / (mags.length - 1)) * w;
    const y = h - 18 - (mags[i] / maxMag) * (h - 36);
    if (i === 0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  }
  ctx.stroke();

  const px = (maxIdx / (mags.length - 1)) * w;
  const py = h - 18 - (mags[maxIdx] / maxMag) * (h - 36);
  ctx.fillStyle = "#f59e0b";
  ctx.beginPath();
  ctx.arc(px, py, 4.5, 0, Math.PI * 2);
  ctx.fill();
  ctx.font = "12px monospace";
  ctx.fillText(`${(freqs[maxIdx] ?? 0).toFixed(1)} Hz`, Math.min(w - 85, px + 8), Math.max(16, py - 4));
}

function paintTelemetrySnapshot(snap, heading, sub) {
  if (state.view !== "live") return;
  const headEl = document.getElementById("liveSourceHeading");
  if (!headEl) return;
  headEl.textContent = heading;
  document.getElementById("liveSourceSub").textContent = sub;

  const vals = snap?.latestFeatures?.values || {};
  const cls = snap?.classification || {};
  const spec = snap?.spectrum || {};

  document.getElementById("kpiRms").textContent = Number(vals.rms_amplitude ?? 0).toFixed(4);
  document.getElementById("kpiPeak").textContent = Number(vals.peak_amplitude ?? 0).toFixed(4);
  document.getElementById("kpiFreq").textContent = `${Number(vals.dominant_frequency_hz ?? spec.dominantFrequencyHz ?? 0).toFixed(1)} Hz`;
  document.getElementById("kpiClass").textContent = cls.label || "AWAITING DATA";
  document.getElementById("kpiClassSub").textContent = cls.label
    ? `Conf: ${((cls.confidence ?? 0) * 100).toFixed(1)}% | Source: ${cls.modelSource || "--"}`
    : "Conf: -- | Source: --";
  document.getElementById("framesCountBadge").textContent = `${snap?.framesProcessed ?? 0} frames`;
  document.getElementById("waveMeta").textContent = `${snap?.latestFeatures?.dataOrigin || "READY"} | Fs=${snap?.latestFeatures?.sampleRateHz ?? 16000} Hz`;
  document.getElementById("fftMeta").textContent = `Dom: ${Number(spec.dominantFrequencyHz ?? vals.dominant_frequency_hz ?? 0).toFixed(1)} Hz | Centroid: ${Number(spec.spectralCentroidHz ?? vals.spectral_centroid_hz ?? 0).toFixed(1)} Hz`;
  document.getElementById("liveLabelsSummary").textContent = `Label Counts: ${JSON.stringify(snap?.labelDistribution || {})}`;

  drawWaveformCanvas(snap?.waveformSamples || []);
  drawFftCanvas(spec);

  const fRows = Object.entries(vals);
  document.getElementById("liveFeaturesBody").innerHTML = fRows.length === 0
    ? `<tr><td colspan="2" class="muted">No feature vector yet.</td></tr>`
    : fRows.map(([k, v]) => `<tr><td>${esc(k)}</td><td><code>${Number(v).toFixed(5)}</code></td></tr>`).join("");

  const anomalies = snap?.anomalies || [];
  document.getElementById("liveAnomalyBody").innerHTML = anomalies.length === 0
    ? `<tr><td colspan="6" class="muted">No anomalies detected yet.</td></tr>`
    : anomalies.map((a) => `
      <tr>
        <td><span class="badge ${a.severity === "CRITICAL" ? "badge-err" : "badge-warn"}">${esc(a.severity)}</span></td>
        <td>${esc(a.type)}</td>
        <td>${esc(a.origin)}</td>
        <td>${Number(a.score).toFixed(2)}</td>
        <td>${Number(a.metricValue).toFixed(4)} &gt; ${Number(a.thresholdValue).toFixed(4)}</td>
        <td>${esc(a.description)}</td>
      </tr>
    `).join("");
}

async function pollAndPaintLiveMonitor() {
  if (state.serial.connected && state.serial.latestTelemetry) {
    paintTelemetrySnapshot(
      state.serial.latestTelemetry,
      `Source: Direct Web Serial USB (${state.serial.deviceId || "ESP32-INMP441-01"})`,
      `Browser Serial API @ 115200 baud | ${state.serial.streaming ? "STREAMING" : "CONNECTED"}`
    );
    return;
  }
  if (isLiveApiActive()) {
    try {
      const tel = await fetchJson("api/live-telemetry");
      state.telemetry = tel;
      const modeText = tel.esp32Connected
        ? `Source: Live ESP32 via ${state.runtimeMode === "docker-bridge" ? "Docker Bridge (127.0.0.1:8080)" : "Docker Backend"} -> ${tel.serialPort}`
        : `Source: ${state.runtimeMode === "docker-bridge" ? "Docker Bridge" : "Docker Backend"} (${tel.activeMode || "Waiting for ESP32"})`;
      paintTelemetrySnapshot(
        tel,
        modeText,
        `Session: ${tel.activeSessionId || "--"} | DB: ${tel.databaseConnected ? "MYSQL CONNECTED" : "FALLBACK"}`
      );
      return;
    } catch (_) {}
  }
  if (state.demoReplayRunning && Array.isArray(state.staticDemoFrames) && state.staticDemoFrames.length > 0) {
    const frame = state.staticDemoFrames[state.demoFrameIdx % state.staticDemoFrames.length];
    state.demoFrameIdx++;
    paintTelemetrySnapshot(
      frame,
      `Source: Offline Sample Replay (${frame.clipName || "ESC-50 WAV"})`,
      "GitHub Pages client-side demonstration replay (plug ESP32 or start Docker for live hardware)"
    );
    return;
  }
  paintTelemetrySnapshot(
    { framesProcessed: 0, waveformSamples: [], anomalies: [], labelDistribution: {} },
    "Source: Awaiting Docker Bridge or Web Serial USB",
    "Run docker compose up -d locally or click Connect ESP32 USB (Web Serial) above."
  );
}

// =========================================================================
// WEB SERIAL API (FIQ1 @ 115200 BAUD) FOR CHROME / EDGE ON GITHUB.IO
// =========================================================================
async function tryAutoConnectPairedSerial() {
  if (!state.serial.supported || state.serial.connected) return;
  if (isLiveApiActive() && state.overview?.hardware?.esp32Connected) return; // Do not contend with Docker backend
  try {
    const ports = await navigator.serial.getPorts();
    if (ports && ports.length > 0) {
      await openAndStreamSerialPort(ports[0], "Auto-Paired USB Port");
    }
  } catch (_) {}
}

async function connectWebSerialInteractive() {
  if (!state.serial.supported) return;
  if (isLiveApiActive() && state.overview?.hardware?.esp32Connected) {
    alert("Docker backend is already streaming live from " + state.overview.hardware.serialPort + ".\n\nStop Docker (`docker compose down`) before connecting Chrome Web Serial directly so two apps do not compete for the same USB serial port.");
    return;
  }
  try {
    const port = await navigator.serial.requestPort({
      filters: [
        { usbVendorId: 0x303a }, // Espressif USB JTAG/Serial
        { usbVendorId: 0x10c4 }, // Silicon Labs CP210x
        { usbVendorId: 0x1a86 }, // WCH CH340/CH341
        { usbVendorId: 0x0403 }  // FTDI
      ]
    }).catch(() => navigator.serial.requestPort());
    if (port) {
      await openAndStreamSerialPort(port, "Selected USB Serial");
    }
  } catch (err) {
    alert(`Web Serial connection canceled or failed: ${err.message}\n(If Docker featureiq-backend holds /dev/ttyACM0, stop Docker or use the automatic Docker Bridge stream.)`);
  }
}

async function openAndStreamSerialPort(port, label) {
  await disconnectWebSerial();
  await port.open({ baudRate: 115200 });
  state.serial.port = port;
  state.serial.connected = true;
  state.serial.portLabel = label;
  state.serial.keepReading = true;
  state.serial.waveBuffer = [];
  state.serial.anomalies = [];
  state.serial.rmsHistory = [];
  state.serial.labelCounts = {};
  state.serial.framesProcessed = 0;

  const encoder = new TextEncoder();
  state.serial.writer = port.writable.getWriter();
  await state.serial.writer.write(encoder.encode("PING\n"));
  await new Promise((r) => setTimeout(r, 150));
  await state.serial.writer.write(encoder.encode("START\n"));
  state.serial.streaming = true;
  updateTopStatusChips();

  const decoder = new TextDecoderStream();
  port.readable.pipeTo(decoder.writable).catch(() => {});
  const reader = decoder.readable.getReader();
  state.serial.reader = reader;

  (async () => {
    let buffer = "";
    try {
      while (state.serial.keepReading) {
        const { value, done } = await reader.read();
        if (done) break;
        if (!value) continue;
        buffer += value;
        let nl;
        while ((nl = buffer.indexOf("\n")) >= 0) {
          const line = buffer.slice(0, nl).trim();
          buffer = buffer.slice(nl + 1);
          if (line.startsWith("{")) {
            handleFiq1Packet(line);
          }
        }
      }
    } catch (_) {
      // Unplugged / EOF
    } finally {
      await disconnectWebSerial();
      updateTopStatusChips();
    }
  })();
}

function handleFiq1Packet(jsonLine) {
  let pkt;
  try { pkt = JSON.parse(jsonLine); } catch (_) { return; }
  if (pkt.proto !== "FIQ1") return;
  if (pkt.deviceId) state.serial.deviceId = pkt.deviceId;
  if (pkt.type === "STATUS") {
    state.serial.streaming = Boolean(pkt.streaming);
    return;
  }
  if (pkt.type !== "FRAME") return;

  state.serial.framesProcessed++;
  const incomingSamples = Array.isArray(pkt.samples) ? pkt.samples : [];
  if (incomingSamples.length > 0) {
    state.serial.waveBuffer.push(...incomingSamples);
    if (state.serial.waveBuffer.length > 512) {
      state.serial.waveBuffer = state.serial.waveBuffer.slice(-512);
    }
  }
  const label = pkt.edgeLabel || "UNKNOWN";
  state.serial.labelCounts[label] = (state.serial.labelCounts[label] || 0) + 1;

  // Lightweight rolling RMS anomaly check in Web Serial mode
  const rms = Number(pkt.rms ?? 0);
  const peak = Number(pkt.peak ?? 0);
  state.serial.rmsHistory.push(rms);
  if (state.serial.rmsHistory.length > 30) state.serial.rmsHistory.shift();
  if (state.serial.rmsHistory.length >= 8) {
    const avg = state.serial.rmsHistory.reduce((a, b) => a + b, 0) / state.serial.rmsHistory.length;
    const sd = Math.sqrt(state.serial.rmsHistory.reduce((a, b) => a + (b - avg) ** 2, 0) / state.serial.rmsHistory.length);
    const z = sd > 1e-6 ? (rms - avg) / sd : 0;
    if (z > 3.0 || peak >= 0.92) {
      state.serial.anomalies.unshift({
        severity: peak >= 0.92 || z > 5.0 ? "CRITICAL" : "HIGH",
        type: peak >= 0.92 ? "AMPLITUDE_SPIKE" : "ENERGY_BURST",
        origin: "LIVE_WEB_SERIAL",
        score: Math.max(z, peak * 10),
        metricValue: peak >= 0.92 ? peak : rms,
        thresholdValue: peak >= 0.92 ? 0.92 : avg + 3 * sd,
        description: "Detected live over FIQ1 Web Serial stream"
      });
      state.serial.anomalies = state.serial.anomalies.slice(0, 12);
    }
  }

  // Note: 128 decimated samples represent 4 kHz effective preview span for UI spectrum visualization
  const fftSpec = computeSmallFft(incomingSamples, 4000);
  state.serial.latestTelemetry = {
    framesProcessed: state.serial.framesProcessed,
    labelDistribution: { ...state.serial.labelCounts },
    waveformSamples: [...state.serial.waveBuffer],
    anomalies: [...state.serial.anomalies],
    latestFeatures: {
      dataOrigin: "LIVE_WEB_SERIAL",
      sampleRateHz: pkt.sampleRateHz || 16000,
      values: {
        mean: pkt.mean ?? 0,
        rms_amplitude: rms,
        peak_amplitude: peak,
        variance: pkt.var ?? 0,
        std_deviation: pkt.std ?? 0,
        zero_crossing_rate: pkt.zcr ?? 0,
        crest_factor: pkt.crest ?? 0,
        dominant_frequency_hz: pkt.domFreq ?? fftSpec.dominantFrequencyHz,
        dominant_magnitude: pkt.domMag ?? 0,
        spectral_centroid_hz: pkt.centroid ?? 0,
        spectral_bandwidth_hz: pkt.bw ?? 0,
        band_energy_low_ratio: pkt.eLow ?? 0,
        band_energy_high_ratio: pkt.eHigh ?? 0
      }
    },
    spectrum: {
      dominantFrequencyHz: pkt.domFreq ?? fftSpec.dominantFrequencyHz,
      spectralCentroidHz: pkt.centroid ?? 0,
      frequenciesHz: fftSpec.frequenciesHz,
      magnitudes: fftSpec.magnitudes
    },
    classification: {
      label,
      confidence: pkt.edgeConf ?? 0,
      modelSource: "EDGE_AI_ESP32"
    }
  };
}

async function disconnectWebSerial() {
  state.serial.keepReading = false;
  try { if (state.serial.writer) { await state.serial.writer.write(new TextEncoder().encode("STOP\n")); state.serial.writer.releaseLock(); } } catch (_) {}
  try { if (state.serial.reader) { await state.serial.reader.cancel(); state.serial.reader.releaseLock(); } } catch (_) {}
  try { if (state.serial.port) { await state.serial.port.close(); } } catch (_) {}
  state.serial.writer = null;
  state.serial.reader = null;
  state.serial.port = null;
  state.serial.connected = false;
  state.serial.streaming = false;
}

if (typeof navigator !== "undefined" && "serial" in navigator) {
  navigator.serial.addEventListener("connect", () => tryAutoConnectPairedSerial());
  navigator.serial.addEventListener("disconnect", async (e) => {
    if (state.serial.port && e.target === state.serial.port) {
      await disconnectWebSerial();
      updateTopStatusChips();
    }
  });
}

// =========================================================================
// EXISTING FACULTY DEMO VIEWS (OVERVIEW, DASHBOARD, MYSQL, CODE, TESTS, DOCS)
// =========================================================================
async function renderOverview(ws) {
  await refreshOverview(false);
  await ensureCatalog();
  const testsData = await ensureTests();
  const ov = state.overview || {};
  const rmi = ov.rmi || {};
  const mysql = ov.mysql || {};
  const services = ov.services || [];
  const tSum = testsData.summary || {};

  ws.innerHTML = `
    <div class="grid-cards">
      <div class="card">
        <h3>RMI Backend State</h3>
        <div class="kpi-value">${rmi.connected ? esc(rmi.framesProcessed) : "OFFLINE"}</div>
        <p class="muted">Mode: ${esc(rmi.activeMode || (state.serial.connected ? "Direct Web Serial" : "Static Snapshot"))}</p>
      </div>
      <div class="card">
        <h3>MySQL Database</h3>
        <div class="kpi-value">${mysql.connected ? "CONNECTED" : (state.runtimeMode === "static-pages" ? "SNAPSHOT" : "OFFLINE")}</div>
        <p class="muted">${mysql.connected ? `MySQL ${esc(mysql.serverVersion)} (${mysql.latencyMs} ms read-only)` : "Start Docker locally for live MySQL queries"}</p>
      </div>
      <div class="card">
        <h3>Automated JUnit Tests</h3>
        <div class="kpi-value">${tSum.totalTests ?? 0} Tests</div>
        <p class="muted">Failures: ${tSum.failures ?? 0} | Errors: ${tSum.errors ?? 0} | Skipped: ${tSum.skipped ?? 0}</p>
      </div>
      <div class="card">
        <h3>Swing Dashboard (noVNC)</h3>
        <div class="kpi-value">Port ${esc(ov.dashboardPublicPort || 6080)}</div>
        <p class="muted" style="margin-bottom:10px;">Docker local interactive Swing GUI</p>
        <a class="btn btn-primary" href="${esc(getNoVncUrl())}" target="_blank" rel="noopener">Launch Swing UI ↗</a>
      </div>
    </div>

    <div class="card" style="margin-bottom:16px;">
      <h3>Docker Compose Service Probes</h3>
      <div class="grid-cards" style="margin-top:12px; margin-bottom:0;">
        ${services.length === 0
          ? `<p class="muted">Running on static GitHub Pages. Launch <code>docker compose up -d</code> locally for live container bridge telemetry.</p>`
          : services.map((s) => `
          <div class="card" style="background:var(--panel-alt);">
            <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; margin-bottom:6px;">
              <strong>${esc(s.container)}</strong>
              <span class="badge ${s.healthy ? "badge-ok" : "badge-warn"}">${s.healthy ? "HEALTHY" : (state.runtimeMode === "static-pages" ? "LOCAL DOCKER" : "UNREACHABLE")}</span>
            </div>
            <div style="font-size:14px; color:#f8fafc; margin-bottom:4px;">${esc(s.role)}</div>
            <div class="muted-small">${esc(s.summary)}</div>
          </div>
        `).join("")}
      </div>
    </div>

    <div class="card">
      <h3>Quick Faculty Demonstration Jump Links</h3>
      <div class="toolbar-row" style="margin-top:12px;">
        <button class="btn btn-emerald" data-jump="live">Open Live Waveform Monitor</button>
        <button class="btn btn-primary" data-jump="mysql">Inspect MySQL Tables &amp; Rows</button>
        <button class="btn" data-jump="data-structures">Inspect Data Structures</button>
        <button class="btn" data-jump="rmi">Inspect Java RMI</button>
        <button class="btn" data-jump="jdbc">Inspect JDBC Layer</button>
        <button class="btn" data-jump="firmware">Inspect ESP32 Firmware</button>
        <button class="btn" data-jump="tests">Inspect Test Reports</button>
        <button class="btn" data-jump="diagrams">Inspect Architecture Diagrams</button>
        <button class="btn" data-jump="docs">Open Viva Guide</button>
      </div>
    </div>
  `;

  ws.querySelectorAll("[data-jump]").forEach((btn) => {
    btn.addEventListener("click", () => renderView(btn.dataset.jump));
  });
}

function renderDashboardEmbed(ws) {
  const url = getNoVncUrl();
  ws.innerHTML = `
    <div class="card" style="margin-bottom:14px;">
      <div class="toolbar-row" style="justify-content:space-between; margin-bottom:0;">
        <div>
          <strong>Embedded Docker Java Swing Dashboard</strong>
          <span class="muted-small" style="margin-left:8px;">(${esc(url)})</span>
        </div>
        <div style="display:flex; gap:8px;">
          <a class="btn btn-primary" href="${esc(url)}" target="_blank" rel="noopener">Open Full Screen Tab ↗</a>
          <button class="btn" id="reloadNoVncBtn">↻ Reload Viewer</button>
        </div>
      </div>
    </div>
    <iframe id="noVncIframe" class="novnc-frame" src="${esc(url)}" title="FeatureIQ Swing Dashboard noVNC"></iframe>
  `;
  document.getElementById("reloadNoVncBtn").addEventListener("click", () => {
    document.getElementById("noVncIframe").src = url;
  });
}

async function renderMysqlView(ws) {
  if (!isLiveApiActive()) {
    const snap = await fetchJson("data/mysql_snapshot.json").catch(() => null);
    if (!snap || !snap.tables) {
      ws.innerHTML = `<div class="card"><h3>MySQL Snapshot</h3><p class="muted">Run <code>docker compose up -d</code> locally for live read-only MySQL inspection.</p></div>`;
      return;
    }
    ws.innerHTML = `
      <div class="notice-banner">Showing static schema snapshot (start local Docker Compose to inspect live MySQL rows automatically).</div>
      <div class="grid-cards">
        ${snap.tables.map((t) => `
          <div class="card">
            <div style="display:flex; justify-content:space-between;"><strong>${esc(t.table)}</strong><span class="badge badge-info">${t.columns.length} cols</span></div>
            <p class="muted-small" style="margin-top:6px;">${esc(t.columns.map((c) => c.name).join(", "))}</p>
          </div>
        `).join("")}
      </div>`;
    return;
  }

  state.mysqlTables = await fetchJson("api/mysql/tables");
  const info = state.mysqlTables;
  if (!info.connected) {
    ws.innerHTML = `<div class="card"><h3>MySQL Unavailable</h3><p class="muted">${esc(info.error)}</p></div>`;
    return;
  }

  const tables = info.tables || [];
  if (!tables.some((t) => t.table === state.selectedMysqlTable) && tables.length > 0) {
    state.selectedMysqlTable = tables[0].table;
  }

  ws.innerHTML = `
    <div class="grid-cards">
      ${tables.map((t) => `
        <div class="card" style="cursor:pointer; border-color:${t.table === state.selectedMysqlTable ? "var(--cyan)" : "var(--border)"};" data-table="${esc(t.table)}">
          <div style="display:flex; justify-content:space-between; align-items:center;">
            <strong>${esc(t.table)}</strong>
            <span class="badge badge-info">${t.rowCount} rows</span>
          </div>
          <p class="muted-small" style="margin-top:6px;">${(t.columns || []).length} columns | Read-only SELECT</p>
        </div>
      `).join("")}
    </div>
    <div id="mysqlDetailArea"></div>
  `;

  ws.querySelectorAll("[data-table]").forEach((card) => {
    card.addEventListener("click", () => {
      state.selectedMysqlTable = card.dataset.table;
      state.mysqlOffset = 0;
      renderMysqlView(ws);
    });
  });

  await renderSelectedMysqlTable();
}

async function renderSelectedMysqlTable() {
  const detail = document.getElementById("mysqlDetailArea");
  const tables = state.mysqlTables?.tables || [];
  const meta = tables.find((t) => t.table === state.selectedMysqlTable);
  if (!meta) return;

  const limit = 30;
  const rowsData = await fetchJson(
    `api/mysql/rows?table=${encodeURIComponent(meta.table)}&limit=${limit}&offset=${state.mysqlOffset}&sessionId=${encodeURIComponent(state.mysqlSessionFilter)}`
  );

  const cols = meta.columns || [];
  const rowCols = rowsData.columns || [];
  const rows = rowsData.rows || [];
  const totalMatching = rowsData.totalMatching || 0;

  detail.innerHTML = `
    <div class="card" style="margin-bottom:14px;">
      <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px; margin-bottom:10px;">
        <h3>Table Structure: <code>${esc(meta.table)}</code></h3>
        <span class="badge badge-ok">JDBC READ-ONLY TRANSACTION</span>
      </div>
      <div class="table-wrap">
        <table>
          <thead><tr><th>Column</th><th>Type</th><th>Nullable</th><th>Key</th><th>Default</th><th>Extra</th></tr></thead>
          <tbody>
            ${cols.map((c) => `
              <tr>
                <td><strong>${esc(c.name)}</strong></td>
                <td><code>${esc(c.type)}</code></td>
                <td>${esc(c.nullable)}</td>
                <td>${esc(c.key)}</td>
                <td>${esc(c.defaultValue ?? "--")}</td>
                <td>${esc(c.extra || "--")}</td>
              </tr>
            `).join("")}
          </tbody>
        </table>
      </div>
    </div>

    <div class="card">
      <div class="toolbar-row" style="justify-content:space-between;">
        <h3 style="margin:0;">Stored Records (${totalMatching} matching)</h3>
        <div style="display:flex; gap:8px; flex-wrap:wrap; align-items:center;">
          ${meta.supportsSessionFilter ? `
            <input id="sessionFilterInput" class="search-input" style="margin:0; width:240px;" placeholder="Filter by session_id..." value="${esc(state.mysqlSessionFilter)}" />
            <button id="applyFilterBtn" class="btn btn-primary">Filter</button>
          ` : ""}
          <button id="prevRowsBtn" class="btn" ${state.mysqlOffset <= 0 ? "disabled" : ""}>← Prev</button>
          <span class="muted-small">Showing ${rows.length === 0 ? 0 : state.mysqlOffset + 1}–${state.mysqlOffset + rows.length}</span>
          <button id="nextRowsBtn" class="btn" ${state.mysqlOffset + rows.length >= totalMatching ? "disabled" : ""}>Next →</button>
        </div>
      </div>
      <div class="table-wrap">
        ${rows.length === 0 ? `<p class="muted" style="padding:14px;">No rows recorded yet for this query.</p>` : `
          <table>
            <thead><tr>${rowCols.map((cn) => `<th>${esc(cn)}</th>`).join("")}</tr></thead>
            <tbody>
              ${rows.map((r) => `<tr>${rowCols.map((cn) => `<td>${esc(r[cn] ?? "NULL")}</td>`).join("")}</tr>`).join("")}
            </tbody>
          </table>
        `}
      </div>
    </div>
  `;

  if (meta.supportsSessionFilter) {
    document.getElementById("applyFilterBtn").addEventListener("click", () => {
      state.mysqlSessionFilter = document.getElementById("sessionFilterInput").value.trim();
      state.mysqlOffset = 0;
      renderSelectedMysqlTable();
    });
  }
  document.getElementById("prevRowsBtn").addEventListener("click", () => {
    state.mysqlOffset = Math.max(0, state.mysqlOffset - limit);
    renderSelectedMysqlTable();
  });
  document.getElementById("nextRowsBtn").addEventListener("click", () => {
    state.mysqlOffset += limit;
    renderSelectedMysqlTable();
  });
}

async function renderCatalogFileBrowser(ws, categoryId) {
  const cat = (await ensureCatalog()).categories.find((c) => c.id === categoryId);
  if (!cat) {
    ws.innerHTML = `<div class="card"><p class="muted">Category not found.</p></div>`;
    return;
  }

  const files = cat.files || [];
  let selectedPath = state.selectedFilesByView[categoryId] || (files[0]?.path || "");

  let preamble = "";
  if (categoryId === "data-structures") {
    preamble = `
      <div class="card" style="margin-bottom:14px;">
        <h3>Implemented Data Structures Summary</h3>
        <div class="table-wrap">
          <table>
            <thead><tr><th>Class</th><th>Backing Structure</th><th>Complexity</th><th>Role in FeatureIQ</th></tr></thead>
            <tbody>
              <tr><td>CircularWaveformBuffer</td><td><code>double[16384]</code> ring array</td><td>O(1) write, O(n) snapshot</td><td>Bounded real-time sample window for waveform rendering</td></tr>
              <tr><td>AnomalyPriorityQueue</td><td><code>PriorityQueue&lt;AnomalyEvent&gt;</code></td><td>O(log N) insert/poll</td><td>Prioritizes CRITICAL &amp; high Z-score anomalies first</td></tr>
              <tr><td>ClassificationFeatureLookup</td><td><code>HashMap&lt;String, ...&gt;</code></td><td>O(1) lookup</td><td>Fast frame feature retrieval &amp; live class label counts</td></tr>
              <tr><td>WaveformHistoryStore</td><td>Bounded <code>ArrayList</code> (3000)</td><td>O(1) append, O(N) filter</td><td>Chronological session history &amp; label filtering</td></tr>
              <tr><td>FrameProcessingQueue</td><td><code>ArrayBlockingQueue(256)</code></td><td>O(1) lock-free/bounded</td><td>Thread-safe producer-consumer queue for DSP worker</td></tr>
            </tbody>
          </table>
        </div>
      </div>`;
  } else if (categoryId === "rmi" && state.overview?.rmi) {
    const rmi = state.overview.rmi;
    preamble = `
      <div class="card" style="margin-bottom:14px;">
        <h3>Live RMI Telemetry Snapshot (${esc(state.overview.rmiHost || "localhost")}:${esc(state.overview.rmiPort || 1099)})</h3>
        <p class="muted">Connected: <strong>${Boolean(rmi.connected)}</strong> | Mode: <strong>${esc(rmi.activeMode || "--")}</strong> | Frames: <strong>${rmi.framesProcessed ?? 0}</strong> | DB: <strong>${esc(rmi.databaseMode || "--")}</strong></p>
      </div>`;
  }

  ws.innerHTML = `
    ${preamble}
    <div class="split-view">
      <div class="list-panel">
        <input id="fileFilterInput" class="search-input" placeholder="Filter files..." />
        <div id="fileListContainer"></div>
      </div>
      <div class="viewer-panel" id="fileViewerPanel">
        <div class="viewer-header"><span class="muted">Select a file on the left</span></div>
      </div>
    </div>
  `;

  function renderFileButtons(query = "") {
    const q = query.trim().toLowerCase();
    const filtered = files.filter((f) => !q || f.label.toLowerCase().includes(q) || f.path.toLowerCase().includes(q) || f.summary.toLowerCase().includes(q));
    const listEl = document.getElementById("fileListContainer");
    listEl.innerHTML = filtered.map((f) => `
      <button class="file-btn ${f.path === selectedPath ? "active" : ""}" data-path="${esc(f.path)}">
        <div class="file-title">${esc(f.label)}</div>
        <div class="file-sub">${esc(f.summary)}</div>
      </button>
    `).join("");

    listEl.querySelectorAll(".file-btn").forEach((b) => {
      b.addEventListener("click", () => {
        selectedPath = b.dataset.path;
        state.selectedFilesByView[categoryId] = selectedPath;
        renderFileButtons(document.getElementById("fileFilterInput").value);
        loadAndRenderFile(selectedPath, categoryId === "docs");
      });
    });
  }

  document.getElementById("fileFilterInput").addEventListener("input", (e) => renderFileButtons(e.target.value));
  renderFileButtons();
  if (selectedPath) {
    await loadAndRenderFile(selectedPath, categoryId === "docs");
  }
}

async function loadAndRenderFile(path, preferMarkdown = false) {
  const panel = document.getElementById("fileViewerPanel");
  panel.innerHTML = `<div class="viewer-header"><span>Loading ${esc(path)}...</span></div>`;
  try {
    const file = await loadTextFileData(path);
    const isMd = file.language === "markdown";
    let renderMd = preferMarkdown && isMd;

    const renderBody = () => {
      panel.innerHTML = `
        <div class="viewer-header">
          <div>
            <strong>${esc(file.path)}</strong>
            <span class="muted-small" style="margin-left:10px;">${file.lineCount} lines • ${(file.sizeBytes / 1024).toFixed(1)} KB • READ-ONLY</span>
          </div>
          <div style="display:flex; gap:8px;">
            ${isMd ? `<button id="toggleMdBtn" class="btn btn-primary">${renderMd ? "View Raw Markdown" : "Render Formatted"}</button>` : ""}
            <button id="copyFileBtn" class="btn">Copy Source</button>
          </div>
        </div>
        ${renderMd
          ? `<div class="markdown-body">${renderMarkdown(file.content)}</div>`
          : `<div class="code-block">${formatLineNumbered(file.content)}</div>`
        }
      `;
      if (isMd) {
        document.getElementById("toggleMdBtn").addEventListener("click", () => {
          renderMd = !renderMd;
          renderBody();
        });
      }
      document.getElementById("copyFileBtn").addEventListener("click", async () => {
        await navigator.clipboard.writeText(file.content);
        document.getElementById("copyFileBtn").textContent = "Copied ✓";
      });
    };
    renderBody();
  } catch (err) {
    panel.innerHTML = `<div class="viewer-header"><span>Error loading ${esc(path)}: ${esc(err.message)}</span></div>`;
  }
}

function formatLineNumbered(content) {
  return content.split("\n").map((line, idx) => `
    <div class="code-line">
      <span class="line-num">${idx + 1}</span>
      <span class="line-text">${esc(line)}</span>
    </div>
  `).join("");
}

function renderMarkdown(md) {
  const lines = md.replaceAll("\r\n", "\n").split("\n");
  let html = "";
  let inCode = false;
  let inTable = false;
  let inList = false;

  const inline = (txt) => esc(txt)
    .replace(/`([^`]+)`/g, "<code>$1</code>")
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/\*([^*]+)\*/g, "<em>$1</em>")
    .replace(/\[([^\]]+)\]\(([^)]+)\)/g, `<span style="color:var(--cyan);">$1</span> <span class="muted-small">($2)</span>`);

  const closeOpen = () => {
    if (inTable) { html += "</tbody></table></div>"; inTable = false; }
    if (inList) { html += "</ul>"; inList = false; }
  };

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (line.startsWith("```")) {
      closeOpen();
      if (!inCode) { html += "<pre><code>"; inCode = true; }
      else { html += "</code></pre>"; inCode = false; }
      continue;
    }
    if (inCode) { html += esc(line) + "\n"; continue; }
    if (line.trim().startsWith("|")) {
      if (inList) { html += "</ul>"; inList = false; }
      const cells = line.trim().slice(1, -1).split("|").map((c) => c.trim());
      if (cells.every((c) => /^:?-{2,}:?$/.test(c))) continue;
      if (!inTable) {
        inTable = true;
        html += `<div class="table-wrap" style="margin:10px 0;"><table><thead><tr>${cells.map((c) => `<th>${inline(c)}</th>`).join("")}</tr></thead><tbody>`;
      } else {
        html += `<tr>${cells.map((c) => `<td>${inline(c)}</td>`).join("")}</tr>`;
      }
      continue;
    }
    closeOpen();
    if (!line.trim()) continue;
    if (line.startsWith("# ")) html += `<h1>${inline(line.slice(2))}</h1>`;
    else if (line.startsWith("## ")) html += `<h2>${inline(line.slice(3))}</h2>`;
    else if (line.startsWith("### ")) html += `<h3>${inline(line.slice(4))}</h3>`;
    else if (line.startsWith("> ")) html += `<blockquote>${inline(line.slice(2))}</blockquote>`;
    else if (/^[-*] /.test(line.trim())) {
      if (!inList) { html += "<ul>"; inList = true; }
      html += `<li>${inline(line.trim().slice(2))}</li>`;
    } else if (/^---+$/.test(line.trim())) html += "<hr/>";
    else html += `<p>${inline(line)}</p>`;
  }
  closeOpen();
  if (inCode) html += "</code></pre>";
  return html;
}

async function renderTestsView(ws) {
  const data = await ensureTests();
  const s = data.summary || {};
  const suites = data.suites || [];
  const ml = data.mlMetrics || {};

  ws.innerHTML = `
    <div class="grid-cards">
      <div class="card"><h3>Total JUnit Tests</h3><div class="kpi-value">${s.totalTests ?? 0}</div><p class="muted">From Surefire XML reports</p></div>
      <div class="card"><h3>Failures &amp; Errors</h3><div class="kpi-value" style="color:${(s.failures + s.errors) === 0 ? "var(--emerald)" : "var(--rose)"}">${(s.failures ?? 0) + (s.errors ?? 0)}</div><p class="muted">Skipped: ${s.skipped ?? 0}</p></div>
      <div class="card"><h3>Suite Execution Time</h3><div class="kpi-value">${s.timeSec ?? 0}s</div><p class="muted">${suites.length} Surefire suites</p></div>
    </div>

    ${suites.map((suite) => `
      <div class="card" style="margin-bottom:14px;">
        <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px; margin-bottom:10px;">
          <div>
            <strong>${esc(suite.name)}</strong>
            <span class="muted-small" style="margin-left:8px;">(${esc(suite.reportSource)})</span>
          </div>
          <span class="badge ${(suite.failures + suite.errors) === 0 ? (suite.skipped > 0 ? "badge-warn" : "badge-ok") : "badge-err"}">
            ${(suite.tests - suite.failures - suite.errors - suite.skipped)}/${suite.tests} passed${suite.skipped ? ` • ${suite.skipped} skipped` : ""} • ${suite.timeSec}s
          </span>
        </div>
        <div class="table-wrap">
          <table>
            <thead><tr><th>Test Case</th><th>Status</th><th>Duration (s)</th></tr></thead>
            <tbody>
              ${(suite.testCases || []).map((tc) => `
                <tr>
                  <td><code>${esc(tc.name)}</code></td>
                  <td><span class="badge ${tc.status === "PASSED" ? "badge-ok" : "badge-warn"}">${esc(tc.status)}</span></td>
                  <td>${tc.timeSec}</td>
                </tr>
              `).join("")}
            </tbody>
          </table>
        </div>
      </div>
    `).join("")}

    <div class="card">
      <h3>Edge AI &amp; Seismic Evaluation Metrics (<code>edge-ai/models/evaluation_metrics.json</code>)</h3>
      <pre class="code-block" style="max-height:360px; border-radius:8px;">${esc(JSON.stringify(ml, null, 2))}</pre>
    </div>
  `;
}

async function renderDiagramsView(ws) {
  const cat = await ensureCatalog();
  const diagrams = cat.diagrams || [];
  const shots = cat.screenshots || [];

  const renderGrid = (items) => `
    <div class="gallery-grid">
      ${items.map((a) => `
        <div class="asset-card">
          <div class="asset-thumb" data-asset-path="${esc(a.path)}" data-asset-title="${esc(a.title)}">
            <img src="${esc(getAssetUrl(a.path))}" alt="${esc(a.title)}" loading="lazy" />
          </div>
          <div class="asset-meta">
            <div>
              <div style="font-weight:600; font-size:14px;">${esc(a.title)}</div>
              <div class="muted-small">${esc(a.name)} • ${(a.sizeBytes / 1024).toFixed(1)} KB</div>
            </div>
            <span class="badge badge-info">${esc(a.type)}</span>
          </div>
        </div>
      `).join("")}
    </div>
  `;

  ws.innerHTML = `
    <div class="card" style="margin-bottom:18px;">
      <h3>Submission Assets, Vector Diagrams &amp; Docker Browser Captures (<code>docs/submission_assets/</code>)</h3>
      <p class="muted" style="margin-bottom:14px;">Click any diagram or screenshot to open high-resolution zoom inspection.</p>
      ${renderGrid(diagrams)}
    </div>
    <div class="card">
      <h3>Captured Swing &amp; Database Screenshots (<code>docs/screenshots/</code>)</h3>
      <p class="muted" style="margin-bottom:14px;">Genuine desktop captures from FeatureIQ dashboard and MySQL verification.</p>
      ${renderGrid(shots)}
    </div>
  `;

  ws.querySelectorAll("[data-asset-path]").forEach((thumb) => {
    thumb.addEventListener("click", () => openAssetModal(thumb.dataset.assetTitle, thumb.dataset.assetPath));
  });
}

function openAssetModal(title, path) {
  document.getElementById("modalTitle").textContent = `${title} (${path})`;
  document.getElementById("modalBody").innerHTML = `<img src="${esc(getAssetUrl(path))}" alt="${esc(title)}" />`;
  document.getElementById("assetModal").classList.remove("hidden");
}

function closeAssetModal() {
  document.getElementById("assetModal").classList.add("hidden");
  document.getElementById("modalBody").innerHTML = "";
}

document.querySelectorAll(".nav-btn").forEach((btn) => {
  btn.addEventListener("click", () => renderView(btn.dataset.view));
});
document.getElementById("refreshBtn").addEventListener("click", () => refreshOverview(true));
document.getElementById("modalCloseBtn").addEventListener("click", closeAssetModal);
document.getElementById("modalCloseBg").addEventListener("click", closeAssetModal);

(async () => {
  await refreshOverview(false);
  await tryAutoConnectPairedSerial();
  await renderView("live");

  setInterval(() => {
    if (state.view === "live") {
      pollAndPaintLiveMonitor();
    }
  }, 450);

  // Periodically re-check if Docker bridge appeared or ESP32 plugged in while viewing github.io
  setInterval(async () => {
    await refreshOverview(false);
    await tryAutoConnectPairedSerial();
  }, 4000);
})();
