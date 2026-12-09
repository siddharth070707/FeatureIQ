const FEATURE_DESCRIPTIONS = {
  mean: "DC signal offset",
  rms_amplitude: "Root-mean-square energy",
  peak_amplitude: "Absolute max amplitude",
  std_deviation: "Waveform standard deviation",
  zero_crossing_rate: "Sign flips per sample",
  crest_factor: "Peak / RMS impulsiveness",
  dominant_frequency_hz: "FFT peak bin frequency",
  spectral_centroid_hz: "Power-weighted center freq",
  spectral_bandwidth_hz: "Spectral spread around centroid",
  band_energy_low_ratio: "Low energy (<500Hz ac / <5Hz seis)",
  band_energy_mid_ratio: "Mid energy (500-2kHz / 5-15Hz)",
  band_energy_high_ratio: "High energy (>=2kHz / >=15Hz)",
  subband_1_ratio: "Sub-band 1 (<250 Hz)",
  subband_2_ratio: "Sub-band 2 (250-500 Hz)",
  subband_3_ratio: "Sub-band 3 (500-1000 Hz)",
  subband_4_ratio: "Sub-band 4 (1000-2000 Hz)",
  subband_5_ratio: "Sub-band 5 (2000-4000 Hz)",
  subband_6_ratio: "Sub-band 6 (>=4000 Hz)",
  spectral_flatness: "Wiener geometric/arith ratio",
  spectral_rolloff_hz: "85% cumulative energy freq"
};

const state = {
  apiBase: localStorage.getItem("featureiq_api_base") || (window.FEATUREIQ_CONFIG?.defaultApiBase || ""),
  adminToken: sessionStorage.getItem("featureiq_admin_token") || "",
  activeMode: "RECORDED_ACOUSTIC",
  cloudOnline: false,
  fallbackCache: null,
  latestPayload: null,
  pollHandle: null
};

const $ = (id) => document.getElementById(id);

function init() {
  if (location.protocol === "http:" && (location.hostname === "127.0.0.1" || location.hostname === "localhost") && !localStorage.getItem("featureiq_api_base")) {
    state.apiBase = location.origin;
  }
  $("apiBaseInput").value = state.apiBase;
  $("adminTokenInput").value = state.adminToken;

  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
      btn.classList.add("active");
      $("tab-" + btn.dataset.tab).classList.add("active");
      if (state.latestPayload) {
        drawWaveform(state.latestPayload.waveformSamples || []);
        drawSpectrum(state.latestPayload.fftBinsHz || [], state.latestPayload.fftMagnitudes || [], state.latestPayload.sampleRateHz || 16000);
      }
      if (btn.dataset.tab === "history") loadHistory();
    });
  });

  document.querySelectorAll(".btn-mode").forEach((btn) => {
    btn.addEventListener("click", () => switchMode(btn.dataset.mode));
  });
  $("datasetSelect").addEventListener("change", () => switchMode(state.activeMode, $("datasetSelect").value));
  $("windowSelect").addEventListener("change", () => switchMode(state.activeMode, $("datasetSelect").value));
  $("refreshHistoryBtn").addEventListener("click", loadHistory);
  $("historyFilterOrigin").addEventListener("change", loadHistory);
  $("exportTxtBtn").addEventListener("click", () => downloadReport("txt"));
  $("exportCsvBtn").addEventListener("click", () => downloadReport("csv"));
  $("adminBaselineBtn").addEventListener("click", captureAdminBaseline);

  $("openCloudSettingsBtn").addEventListener("click", () => $("cloudModal").classList.add("open"));
  $("closeModalBtn").addEventListener("click", () => $("cloudModal").classList.remove("open"));
  $("saveCloudBtn").addEventListener("click", () => {
    state.apiBase = $("apiBaseInput").value.trim().replace(/\/+$/, "");
    state.adminToken = $("adminTokenInput").value.trim();
    localStorage.setItem("featureiq_api_base", state.apiBase);
    if (state.adminToken) sessionStorage.setItem("featureiq_admin_token", state.adminToken);
    else sessionStorage.removeItem("featureiq_admin_token");
    $("cloudModal").classList.remove("open");
    pollNow();
  });

  window.addEventListener("resize", () => {
    if (state.latestPayload) {
      drawWaveform(state.latestPayload.waveformSamples || []);
      drawSpectrum(state.latestPayload.fftBinsHz || [], state.latestPayload.fftMagnitudes || [], state.latestPayload.sampleRateHz || 16000);
    }
  });

  loadFallbackJson().then(() => {
    pollNow();
    loadBenchmarks();
    state.pollHandle = setInterval(pollNow, 1500);
  });
}

async function loadFallbackJson() {
  try {
    const res = await fetch("./data/fallback_preview.json");
    if (res.ok) state.fallbackCache = await res.json();
  } catch (_) {}
}

async function fetchJsonWithTimeout(url, opts = {}, timeoutMs = 4500) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...opts, signal: ctrl.signal });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return await res.json();
  } finally {
    clearTimeout(timer);
  }
}

async function pollNow() {
  if (!state.apiBase) {
    renderFallbackMode();
    return;
  }
  try {
    const data = await fetchJsonWithTimeout(`${state.apiBase}/api/state`, {}, 4500);
    state.cloudOnline = true;
    renderLivePayload(data, false);
  } catch (err) {
    state.cloudOnline = false;
    renderFallbackMode(err?.message);
  }
}

function renderFallbackMode(reason) {
  setPill("backendPill", "warn", state.apiBase ? "BACKEND: WAKING / STANDBY" : "BACKEND: UNCONFIGURED");
  setPill("dbPill", "warn", "DB: CLOUD SLEEP STANDBY");
  if (!state.fallbackCache) return;

  if (state.activeMode === "LIVE_ESP32") {
    setPill("hardwarePill", "warn", "ESP32: OFFLINE (CLOUD STANDBY)");
    setPill("originPill", "warn", "DATA ORIGIN: AWAITING_LIVE_HARDWARE");
    showBanner("Cloud backend is currently sleeping or offline. Live ESP32 stream cannot be shown until backend & hardware uplink are active. Switch to Recorded Acoustic/Seismic Analysis or wait ~40s for Render cold start.");
    renderLivePayload({
      activeMode: "LIVE_ESP32",
      hardwareOnline: false,
      awaitingHardware: true,
      dataOrigin: "LIVE_HARDWARE",
      activeSource: "ESP32 Not Connected",
      waveformSamples: [],
      fftBinsHz: [],
      fftMagnitudes: [],
      features18: {},
      classification: { label: "AWAITING_ESP32", confidence: 0, modelName: "Offline", explanationSummary: "No fabricated sensor readings generated." }
    }, true);
    return;
  }

  const snap = state.activeMode === "RECORDED_SEISMIC" ? state.fallbackCache.seismic : state.fallbackCache.acoustic;
  if (snap) {
    showBanner(`Cloud Java backend standby (${reason || "cold start"}). Displaying verified local snapshot from real FeatureIQ Java DSP output on recorded datasets.`);
    renderLivePayload(snap, true);
  }
}

function renderLivePayload(data, isStaticPreview) {
  state.latestPayload = data;
  if (!isStaticPreview) {
    setPill("backendPill", "ok", "BACKEND: CLOUD ONLINE");
    const db = data.database || {};
    setPill("dbPill", db.persistent ? "ok" : "warn", db.persistent ? `DB: MYSQL/TIDB (${db.totalFrames || 0})` : `DB: ${db.mode || "RETRYING"}`);
    if (data.hardwareOnline) {
      setPill("hardwarePill", "live", `ESP32: LIVE (${data.hardware?.transport || "HTTPS"} | ${data.hardware?.rssi || 0} dBm)`);
    } else {
      setPill("hardwarePill", "warn", "ESP32: OFFLINE (DEMO FALLBACK ACTIVE)");
    }
    hideBanner();
    if (data.awaitingHardware) {
      showBanner("Live ESP32 mode selected: Hardware is currently offline. Connect your ESP32 via ./scripts/cloud-bridge.sh to stream real measurements (never fabricated).");
    }
  }

  const mode = data.activeMode || state.activeMode;
  state.activeMode = mode;
  document.querySelectorAll(".btn-mode").forEach((b) => b.classList.toggle("active", b.dataset.mode === mode));

  const isLiveOrigin = data.dataOrigin === "LIVE_HARDWARE" && data.hardwareOnline;
  setPill("originPill", isLiveOrigin ? "live" : "recorded", `DATA ORIGIN: ${data.dataOrigin || "RECORDED_DATASET"}`);
  $("sourceMetaPill").textContent = `SOURCE: ${data.activeSource || "--"}`;

  // Populate datasets list cleanly
  if (data.datasets) {
    const list = mode === "RECORDED_SEISMIC" ? data.datasets.seismic : data.datasets.acoustic;
    const sel = $("datasetSelect");
    if (Array.isArray(list) && list.length > 0 && sel.dataset.modeLoaded !== mode) {
      sel.innerHTML = list.map((name) => `<option value="${escapeHtml(name)}">${escapeHtml(name)}</option>`).join("");
      sel.dataset.modeLoaded = mode;
    }
    if (data.activeSource && list?.includes(data.activeSource)) sel.value = data.activeSource;
  }

  const f18 = data.features18 || {};
  $("kpiRms").textContent = fmt(f18.rms_amplitude, 4);
  $("kpiPeak").textContent = fmt(f18.peak_amplitude, 4);
  $("kpiFreq").textContent = f18.dominant_frequency_hz != null ? `${Number(f18.dominant_frequency_hz).toFixed(1)} Hz` : "0.0 Hz";
  const cls = data.classification || {};
  $("kpiClass").textContent = cls.label || "AWAITING";
  $("kpiClassSub").textContent = `Conf: ${cls.confidence ? (cls.confidence * 100).toFixed(1) + "%" : "--"} | ${cls.modelSource || "--"}`;

  $("waveMeta").textContent = `N=${(data.waveformSamples || []).length} | Fs=${data.sampleRateHz || 16000} Hz`;
  $("fftMeta").textContent = `Dom=${fmt(f18.dominant_frequency_hz, 1)} Hz | Centroid=${fmt(f18.spectral_centroid_hz, 1)} Hz`;
  drawWaveform(data.waveformSamples || []);
  drawSpectrum(data.fftBinsHz || [], data.fftMagnitudes || [], data.sampleRateHz || 16000);

  // Saabas XAI
  $("xaiModelLbl").textContent = cls.modelName || "--";
  $("xaiSummary").textContent = cls.explanationSummary || "No XAI attribution available for empty frame.";
  const contrib = Object.entries(cls.featureContributions || {}).slice(0, 6);
  const maxAbs = Math.max(0.01, ...contrib.map(([, v]) => Math.abs(v)));
  $("xaiBars").innerHTML = contrib.length
    ? contrib.map(([k, v]) => `
      <div class="bar-row">
        <div class="bar-name" title="${escapeHtml(k)}">${escapeHtml(k)}</div>
        <div class="bar-track"><div class="bar-fill ${v < 0 ? "neg" : ""}" style="width:${Math.min(100, (Math.abs(v) / maxAbs) * 100).toFixed(1)}%"></div></div>
        <div class="bar-val">${v >= 0 ? "+" : ""}${Number(v).toFixed(3)}</div>
      </div>`).join("")
    : `<div style="color:var(--text-muted);font-size:12.5px;">Awaiting active frame attribution.</div>`;

  // Intelligent Window Summary
  const win = data.windowSummary || {};
  $("stabilityScoreBadge").textContent = win.stabilityScore != null ? `Stability: ${Number(win.stabilityScore).toFixed(1)} / 100 (${win.windowSeconds || 30}s)` : "Stability: --";
  $("interpDetected").textContent = win.interpretationSummary || "--";
  $("interpMatters").textContent = win.whyItMatters || "--";
  $("interpRec").textContent = win.recommendation || "--";

  // 18 Features Table & Sub-Bands
  $("features18Body").innerHTML = Object.entries(f18).map(([k, v]) => `
    <tr>
      <td class="mono">${escapeHtml(k)}</td>
      <td class="mono" style="color:var(--teal);">${fmt(v, 5)}</td>
      <td style="color:var(--text-secondary);">${escapeHtml(FEATURE_DESCRIPTIONS[k] || "DSP metric")}</td>
    </tr>`).join("");

  const bandLabels = [
    ["< 250 Hz", f18.subband_1_ratio],
    ["250 - 500 Hz", f18.subband_2_ratio],
    ["500 - 1k Hz", f18.subband_3_ratio],
    ["1k - 2k Hz", f18.subband_4_ratio],
    ["2k - 4k Hz", f18.subband_5_ratio],
    [">= 4k Hz", f18.subband_6_ratio]
  ];
  $("subbandBars").innerHTML = bandLabels.map(([lbl, val]) => `
    <div class="bar-row">
      <div class="bar-name">${lbl}</div>
      <div class="bar-track"><div class="bar-fill" style="width:${Math.min(100, (Number(val || 0) * 100)).toFixed(1)}%"></div></div>
      <div class="bar-val">${((Number(val || 0)) * 100).toFixed(1)}%</div>
    </div>`).join("");
  $("spectralShapeInfo").textContent = `Wiener Spectral Flatness: ${fmt(f18.spectral_flatness, 4)}  |  85% Spectral Rolloff: ${fmt(f18.spectral_rolloff_hz, 1)} Hz  |  Crest: ${fmt(f18.crest_factor, 2)}`;

  // Guard & Anomalies
  const g = data.guardDiagnostics || {};
  $("guardFrames").textContent = g.baselineFrames ?? 0;
  $("guardBlocked").textContent = g.poisoningBlockedCount ?? 0;
  $("guardSuppressed").textContent = g.suppressedTransientCount ?? 0;
  $("guardScore").textContent = fmt(g.lastCompositeScore, 2);
  $("guardStatusLbl").textContent = g.baselineFrozen ? "FROZEN (ANOMALOUS DRIFT BLOCKED)" : "SAFE ADAPTIVE LEARNING";
  $("guardStatusLbl").style.color = g.baselineFrozen ? "var(--amber)" : "var(--emerald)";

  const eps = data.episodes && data.episodes.length ? data.episodes : (data.anomalies || []);
  $("anomaliesBody").innerHTML = eps.length
    ? eps.map((e) => `
      <tr>
        <td class="mono" style="color:${sevColor(e.severity)};">${escapeHtml(e.severity)}</td>
        <td class="mono">${escapeHtml(e.anomalyType)}</td>
        <td class="mono">${e.frameCount || 1}</td>
        <td class="mono">${fmt(e.peakScore || e.severityScore, 2)}</td>
        <td>${escapeHtml(e.explanation || e.description || "")}</td>
      </tr>`).join("")
    : `<tr><td colspan="5" style="color:var(--text-muted);">No active anomaly episodes detected.</td></tr>`;

  // Baselines & Report
  const bc = data.baselineComparison;
  if (bc) {
    $("shiftBadge").textContent = `${bc.shiftLevel} (${fmt(bc.overallShiftScore, 2)})`;
    $("shiftBadge").className = "pill " + (bc.patternChanged ? "warn" : "ok");
    $("baselineSummary").textContent = bc.summary || `Compared vs ${bc.profileName}`;
  } else {
    $("shiftBadge").textContent = "NO ACTIVE BASELINE";
    $("baselineSummary").textContent = "No reference baseline selected yet for this cloud window.";
  }

  if (data.latestReport) {
    $("reportMeta").textContent = `${data.latestReport.reportId} | ${data.latestReport.generationMode}`;
    $("reportPreview").textContent = data.reportTxt || formatClientReportSummary(data.latestReport);
  }
}

async function switchMode(mode, datasetName) {
  state.activeMode = mode;
  document.querySelectorAll(".btn-mode").forEach((b) => b.classList.toggle("active", b.dataset.mode === mode));
  if (!state.apiBase || !state.cloudOnline) {
    renderFallbackMode();
    return;
  }
  try {
    await fetchJsonWithTimeout(`${state.apiBase}/api/demo/replay`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        mode,
        dataset: datasetName || null,
        windowSeconds: Number($("windowSelect").value || 30)
      })
    }, 6000);
    await pollNow();
  } catch (err) {
    renderFallbackMode(err?.message);
  }
}

async function downloadReport(format) {
  const repId = state.latestPayload?.latestReport?.reportId || "";
  if (state.cloudOnline && state.apiBase) {
    window.open(`${state.apiBase}/api/reports/export?id=${encodeURIComponent(repId)}&format=${format}`, "_blank");
    return;
  }
  const snap = state.activeMode === "RECORDED_SEISMIC" ? state.fallbackCache?.seismic : state.fallbackCache?.acoustic;
  const content = format === "csv" ? snap?.reportCsv : snap?.reportTxt;
  if (!content) return;
  const blob = new Blob([content], { type: "text/plain;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = `featureiq_report.${format}`;
  a.click();
}

async function captureAdminBaseline() {
  if (!state.adminToken) {
    $("cloudModal").classList.add("open");
    return;
  }
  try {
    const out = await fetchJsonWithTimeout(`${state.apiBase}/api/admin/baseline`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "Authorization": `Bearer ${state.adminToken}`
      },
      body: JSON.stringify({ action: "record_baseline", name: "Cloud_Normal_Ref" })
    });
    alert(`Saved baseline ${out.profileName || out.profileId}`);
    pollNow();
  } catch (err) {
    alert(`Admin baseline capture failed: ${err.message}`);
  }
}

async function loadHistory() {
  if (!state.apiBase || !state.cloudOnline) {
    $("historyBody").innerHTML = `<tr><td colspan="8" style="color:var(--text-muted);">History queries connect directly to live FeatureIQ MySQL/TiDB backend when awake.</td></tr>`;
    return;
  }
  const origin = $("historyFilterOrigin").value;
  try {
    const data = await fetchJsonWithTimeout(`${state.apiBase}/api/history?origin=${encodeURIComponent(origin)}&limit=25`);
    const rows = data.records || [];
    $("historyBody").innerHTML = rows.length
      ? rows.map((r) => `
        <tr>
          <td class="mono">${new Date(r.timestampMillis).toLocaleTimeString()}</td>
          <td class="mono">${escapeHtml(r.sessionId)}</td>
          <td class="mono">${escapeHtml(r.pipelineType)}</td>
          <td class="mono" style="color:${r.dataOrigin === "LIVE_HARDWARE" ? "var(--teal)" : "var(--sky)"};">${escapeHtml(r.dataOrigin)}</td>
          <td class="mono">${fmt(r.rms, 4)}</td>
          <td class="mono">${fmt(r.domFreqHz, 1)} Hz</td>
          <td class="mono">${escapeHtml(r.predictedLabel)}</td>
          <td class="mono" style="font-size:11.5px;">${escapeHtml(r.explanationSummary || "--")}</td>
        </tr>`).join("")
      : `<tr><td colspan="8" style="color:var(--text-muted);">No persisted rows found for filter.</td></tr>`;
  } catch (err) {
    $("historyBody").innerHTML = `<tr><td colspan="8" style="color:var(--amber);">Error loading history: ${escapeHtml(err.message)}</td></tr>`;
  }
}

async function loadBenchmarks() {
  let bm = state.fallbackCache?.benchmarks;
  if (state.apiBase && state.cloudOnline) {
    try { bm = await fetchJsonWithTimeout(`${state.apiBase}/api/benchmarks`); } catch (_) {}
  }
  if (!bm) return;
  const rows = [];
  const esc = bm.esc50 || {};
  if (esc.Baseline_Tree_D6_10Feat) rows.push(["ESC-50 Baseline D6 (10 feats)", `Frame Acc ${(esc.Baseline_Tree_D6_10Feat.frame_accuracy * 100).toFixed(2)}% | Clip ${(esc.Baseline_Tree_D6_10Feat.clip_majority_accuracy * 100).toFixed(2)}%`, "1,456 B flash"]);
  if (esc.Enhanced_Tree_D6_18Feat) rows.push(["ESC-50 Enhanced D6 (18 feats, Deployed)", `Frame Acc ${(esc.Enhanced_Tree_D6_18Feat.frame_accuracy * 100).toFixed(2)}% | Clip ${(esc.Enhanced_Tree_D6_18Feat.clip_majority_accuracy * 100).toFixed(2)}%`, "+9.33 pp | 1,680 B flash"]);
  if (esc.Compact_RandomForest_8xD6_18Feat) rows.push(["Compact Random Forest (8xD6)", `Frame Acc ${(esc.Compact_RandomForest_8xD6_18Feat.frame_accuracy * 100).toFixed(2)}% | F1 ${esc.Compact_RandomForest_8xD6_18Feat.weighted_f1}`, "11,680 B (off-MCU comparison)"]);
  if (esc.Online_Centroid_Prototype_Continual) rows.push(["Online Centroid Continual Prototype", `Frame Acc ${(esc.Online_Centroid_Prototype_Continual.frame_accuracy * 100).toFixed(2)}% | Clip ${(esc.Online_Centroid_Prototype_Continual.clip_majority_accuracy * 100).toFixed(2)}%`, "432 B SRAM"]);
  const mimii = bm.mimii?.overall || {};
  if (mimii.Enhanced_MAD_SubBand_3of5) rows.push(["MIMII 0 dB Anomaly (MAD + 6-Band + 3-of-5)", `FAR ${(mimii.Enhanced_MAD_SubBand_3of5.normal_false_alarm_rate * 100).toFixed(2)}% | Precision ${(mimii.Enhanced_MAD_SubBand_3of5.precision * 100).toFixed(1)}% | AUC ${mimii.Enhanced_MAD_SubBand_3of5.clip_roc_auc}`, `${mimii.false_alarm_reduction_pct}% FAR vs Z-score`]);
  const pois = bm.adaptive_poisoning;
  if (pois) rows.push(["Adaptive Poisoning Gate (MIMII fan id_00)", `Unguarded +${pois.unguarded_drift_pct}% drift vs Guarded ${pois.guarded_drift_pct}% drift`, `${pois.blocked_anomalous_updates} anomalous frames blocked`]);
  $("benchmarksBody").innerHTML = rows.map(([a, b, c]) => `<tr><td class="mono">${escapeHtml(a)}</td><td class="mono">${escapeHtml(b)}</td><td class="mono" style="color:var(--teal);">${escapeHtml(c)}</td></tr>`).join("");
}

function drawWaveform(samples) {
  const { canvas, ctx, w, h } = prepareCanvas("waveCanvas");
  ctx.clearRect(0, 0, w, h);
  drawGrid(ctx, w, h);
  if (!samples || samples.length === 0) {
    drawEmpty(ctx, w, h, "Awaiting active signal stream");
    return;
  }
  const maxAbs = Math.max(0.05, ...samples.map((v) => Math.abs(v))) * 1.15;
  ctx.strokeStyle = "#00d1b2";
  ctx.lineWidth = 1.8;
  ctx.beginPath();
  for (let i = 0; i < samples.length; i++) {
    const x = (i / Math.max(1, samples.length - 1)) * w;
    const y = h / 2 - (samples[i] / maxAbs) * (h * 0.42);
    if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
  }
  ctx.stroke();
}

function drawSpectrum(binsHz, mags, sr) {
  const { ctx, w, h } = prepareCanvas("fftCanvas");
  ctx.clearRect(0, 0, w, h);
  drawGrid(ctx, w, h);
  if (!mags || mags.length === 0) {
    drawEmpty(ctx, w, h, "Awaiting FFT bins");
    return;
  }
  const maxMag = Math.max(1e-4, ...mags) * 1.1;
  const barW = Math.max(1.5, w / mags.length);
  ctx.fillStyle = "rgba(56, 189, 248, 0.85)";
  for (let i = 0; i < mags.length; i++) {
    const x = (i / mags.length) * w;
    const bh = (mags[i] / maxMag) * (h * 0.85);
    ctx.fillRect(x, h - bh, barW, bh);
  }
  ctx.fillStyle = "#98a9be";
  ctx.font = "11px monospace";
  ctx.fillText(`0 Hz`, 8, h - 8);
  ctx.fillText(`${Math.round(sr / 2)} Hz`, w - 58, h - 8);
}

function prepareCanvas(id) {
  const canvas = $(id);
  const dpr = Math.min(2, window.devicePixelRatio || 1);
  const rect = canvas.getBoundingClientRect();
  const w = Math.max(260, rect.width || 560);
  const h = Math.max(180, rect.height || 235);
  canvas.width = Math.round(w * dpr);
  canvas.height = Math.round(h * dpr);
  const ctx = canvas.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  return { canvas, ctx, w, h };
}

function drawGrid(ctx, w, h) {
  ctx.strokeStyle = "rgba(148, 163, 184, 0.12)";
  ctx.lineWidth = 1;
  for (let i = 1; i < 4; i++) {
    const y = (h * i) / 4;
    ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke();
  }
  for (let i = 1; i < 6; i++) {
    const x = (w * i) / 6;
    ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke();
  }
}

function drawEmpty(ctx, w, h, msg) {
  ctx.fillStyle = "#6c7f96";
  ctx.font = "13px sans-serif";
  ctx.textAlign = "center";
  ctx.fillText(msg, w / 2, h / 2);
}

function setPill(id, cls, text) {
  const el = $(id);
  el.className = "pill " + cls;
  el.innerHTML = `<span class="dot"></span>${escapeHtml(text)}`;
}
function showBanner(msg) { const el = $("modeBanner"); el.style.display = "flex"; el.textContent = msg; }
function hideBanner() { $("modeBanner").style.display = "none"; }
function fmt(val, dec) { return val == null || Number.isNaN(Number(val)) ? "--" : Number(val).toFixed(dec); }
function sevColor(s) { return s === "CRITICAL" ? "var(--red)" : (s === "HIGH" ? "var(--amber)" : "var(--sky)"); }
function escapeHtml(s) { return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c])); }
function formatClientReportSummary(r) {
  return [
    `Report ID: ${r.reportId} | ${r.generationMode}`,
    `Pipeline: ${r.pipelineType} | Origin: ${r.dataOrigin} | Source: ${r.sourceName}`,
    "",
    "FINDINGS:", ...(r.findings || []).map((x) => " - " + x),
    "",
    "CONCLUSIONS:", ...(r.conclusions || []).map((x) => " - " + x),
    "",
    "RECOMMENDATIONS:", ...(r.recommendations || []).map((x) => " - " + x)
  ].join("\n");
}

window.addEventListener("DOMContentLoaded", init);
