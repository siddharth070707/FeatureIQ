import {
  analyzeSpectrum,
  extractFeatures,
  DecisionTreeEvaluator,
  SafeguardedAnomalyGuard,
  summarizeWindow,
  createBaselineProfile,
  compareBaseline,
  generateAnalysisReport
} from "./dsp-engine.js";
import {
  upsertSession,
  listSessions,
  clearSessions,
  saveBaseline,
  listBaselines,
  deleteBaseline
} from "./db.js";
import { checkWebSerialSupport, Esp32WebSerialClient } from "./serial-client.js";

const FEATURE_DESCRIPTIONS = {
  mean: "DC signal offset",
  rms_amplitude: "Root-mean-square energy",
  peak_amplitude: "Absolute max amplitude",
  std_deviation: "Waveform standard deviation",
  zero_crossing_rate: "Sign flips per sample (DC-centered)",
  crest_factor: "Peak / RMS impulsiveness",
  dominant_frequency_hz: "FFT peak bin frequency",
  spectral_centroid_hz: "Power-weighted center frequency",
  spectral_bandwidth_hz: "Spectral spread around centroid",
  band_energy_low_ratio: "Low energy (<500Hz ac / <5Hz seis)",
  band_energy_mid_ratio: "Mid energy (500-2kHz / 5-15Hz)",
  band_energy_high_ratio: "High energy (>=2kHz / >=15Hz)",
  subband_1_ratio: "Sub-band 1 (<250 Hz / lowest oct)",
  subband_2_ratio: "Sub-band 2 (250-500 Hz)",
  subband_3_ratio: "Sub-band 3 (500-1000 Hz)",
  subband_4_ratio: "Sub-band 4 (1000-2000 Hz)",
  subband_5_ratio: "Sub-band 5 (2000-4000 Hz)",
  subband_6_ratio: "Sub-band 6 (>=4000 Hz)",
  spectral_flatness: "Wiener geometric/arithmetic ratio",
  spectral_rolloff_hz: "85% cumulative energy frequency"
};

const state = {
  activeMode: "RECORDED_ACOUSTIC", // LIVE_ESP32 | RECORDED_ACOUSTIC | RECORDED_SEISMIC
  replayPlaying: true,
  windowSeconds: 30,
  clips: null,
  fallbackCache: null,
  benchmarks: null,
  models: { acoustic: null, seismic: null },
  selectedDataset: { RECORDED_ACOUSTIC: "", RECORDED_SEISMIC: "" },
  frameCursor: 0,
  replayTimer: null,
  guard: new SafeguardedAnomalyGuard(30, 3.0),
  rollingRecords: [],
  sessionId: "",
  frameCounter: 0,
  baselines: [],
  activeBaselineId: "",
  latestPayload: null,
  buzzerEnabled: false,
  serialSupport: checkWebSerialSupport(),
  serialClient: null,
  serialStatusMsg: ""
};

const $ = (id) => document.getElementById(id);

async function init() {
  state.serialClient = new Esp32WebSerialClient({
    onConnectionChange: handleSerialConnectionChange,
    onStatus: handleSerialStatus,
    onDeviceError: handleSerialDeviceError,
    onFrame: handleSerialFrame
  });

  bindUiEvents();
  updateSerialSupportUi();

  await loadInitialAssets();
  startRecordedSession(state.activeMode, state.selectedDataset[state.activeMode]);
  startReplayLoop();

  // Do not block initial signal visualization on IndexedDB or serial auto-reconnect
  refreshBaselinesUi().catch(() => {});
  refreshHistoryCountBadge().catch(() => {});
  if (state.serialSupport.supported) {
    state.serialClient.tryAutoReconnect().catch(() => {});
  }
}

function bindUiEvents() {
  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
      btn.classList.add("active");
      $("tab-" + btn.dataset.tab).classList.add("active");
      if (state.latestPayload) {
        drawWaveform(state.latestPayload.waveformSamples || []);
        drawSpectrum(state.latestPayload.fftBinsHz || [], state.latestPayload.fftMagnitudes || [], state.latestPayload.previewSampleRateHz || state.latestPayload.sampleRateHz || 16000);
      }
      if (btn.dataset.tab === "history") loadHistoryTable();
    });
  });

  document.querySelectorAll(".btn-mode").forEach((btn) => {
    btn.addEventListener("click", () => switchMode(btn.dataset.mode));
  });

  $("datasetSelect").addEventListener("change", () => {
    if (state.activeMode === "LIVE_ESP32") return;
    state.selectedDataset[state.activeMode] = $("datasetSelect").value;
    startRecordedSession(state.activeMode, $("datasetSelect").value);
  });

  $("replayToggleBtn").addEventListener("click", () => {
    state.replayPlaying = !state.replayPlaying;
    $("replayToggleBtn").textContent = state.replayPlaying ? "Pause" : "Play";
  });

  $("windowSelect").addEventListener("change", () => {
    state.windowSeconds = Number($("windowSelect").value || 30);
    recomputeWindowSummaryAndPaint();
  });

  $("connectEsp32Btn").addEventListener("click", handleConnectEsp32Click);
  $("toggleBuzzerBtn").addEventListener("click", handleToggleBuzzer);
  $("recordBaselineBtn").addEventListener("click", handleRecordBaseline);
  $("baselineSelect").addEventListener("change", () => {
    state.activeBaselineId = $("baselineSelect").value;
    recomputeWindowSummaryAndPaint();
  });
  $("deleteBaselineBtn").addEventListener("click", handleDeleteBaseline);
  $("exportTxtBtn").addEventListener("click", () => downloadReport("txt"));
  $("exportCsvBtn").addEventListener("click", () => downloadReport("csv"));
  $("refreshHistoryBtn").addEventListener("click", loadHistoryTable);
  $("historyFilterOrigin").addEventListener("change", loadHistoryTable);
  $("exportHistoryCsvBtn").addEventListener("click", exportHistoryCsv);
  $("clearHistoryBtn").addEventListener("click", handleClearHistory);

  window.addEventListener("resize", () => {
    if (state.latestPayload) {
      drawWaveform(state.latestPayload.waveformSamples || []);
      drawSpectrum(state.latestPayload.fftBinsHz || [], state.latestPayload.fftMagnitudes || [], state.latestPayload.previewSampleRateHz || state.latestPayload.sampleRateHz || 16000);
    }
  });
}

async function fetchLocalJson(path) {
  const res = await fetch(path);
  if (!res.ok) throw new Error(`Failed to load ${path} (${res.status})`);
  return await res.json();
}

async function loadInitialAssets() {
  const [fb, bm, acTree, seTree, clips] = await Promise.allSettled([
    fetchLocalJson("./data/fallback_preview.json"),
    fetchLocalJson("./data/benchmarks.json"),
    fetchLocalJson("./models/acoustic_enhanced_tree.json"),
    fetchLocalJson("./models/seismic_tree.json"),
    fetchLocalJson("./data/recorded_clips.json")
  ]);

  if (fb.status === "fulfilled") state.fallbackCache = fb.value;
  if (bm.status === "fulfilled") state.benchmarks = bm.value;
  else if (state.fallbackCache?.benchmarks) state.benchmarks = state.fallbackCache.benchmarks;

  if (acTree.status === "fulfilled") state.models.acoustic = new DecisionTreeEvaluator(acTree.value);
  if (seTree.status === "fulfilled") state.models.seismic = new DecisionTreeEvaluator(seTree.value);
  if (clips.status === "fulfilled") {
    state.clips = clips.value;
    const acNames = Object.keys(state.clips.acoustic || {});
    const seNames = Object.keys(state.clips.seismic || {});
    state.selectedDataset.RECORDED_ACOUSTIC =
      acNames.find((n) => n.includes("MIMII_fan_abnormal")) || acNames[0] || "";
    state.selectedDataset.RECORDED_SEISMIC =
      seNames.find((n) => n.includes("eq_anmo_hualien_body")) || seNames[0] || "";
  }

  renderBenchmarksTable();
}

function updateSerialSupportUi() {
  const sup = state.serialSupport;
  if (sup.supported) {
    setPill("serialSupportPill", "ok", "WEB SERIAL: CHROME/EDGE READY");
    $("browserCompatBox").innerHTML =
      `<div class="insight-label">Browser Compatibility: Supported</div>` +
      `Web Serial API is available in this browser (${escapeHtml(sup.reason)}). Click <strong>Connect ESP32</strong> to pair your device at 115200 baud.`;
  } else {
    setPill("serialSupportPill", "warn", "WEB SERIAL: UNSUPPORTED BROWSER");
    $("browserCompatBox").innerHTML =
      `<div class="insight-label" style="color:var(--amber);">Browser Compatibility: Web Serial Unavailable</div>` +
      `${escapeHtml(sup.reason)}<br />All 12 acoustic and 6 seismic recorded demonstrations, 18-feature DSP, Saabas XAI, baselines, and IndexedDB history remain fully operational in this browser.`;
  }
}

async function handleConnectEsp32Click() {
  if (!state.serialSupport.supported) {
    switchMode("LIVE_ESP32");
    showBanner(state.serialSupport.reason, true);
    return;
  }
  if (state.serialClient.connected) {
    await state.serialClient.disconnect({ sendStop: true, userInitiated: true });
    return;
  }
  try {
    const connected = await state.serialClient.connectInteractive();
    if (connected) {
      switchMode("LIVE_ESP32");
    }
  } catch (err) {
    switchMode("LIVE_ESP32");
    showBanner(err.message || "Could not open USB serial port.", true);
  }
}

function handleSerialConnectionChange(info) {
  if (info.connected) {
    $("connectEsp32Btn").textContent = "Disconnect ESP32";
    $("connectEsp32Btn").className = "btn btn-danger";
    $("toggleBuzzerBtn").disabled = false;
    setPill(
      "hardwarePill",
      info.streaming ? "live" : "warn",
      `ESP32: ${info.streaming ? "LIVE USB" : info.status} (${info.deviceId || "ESP32"})`
    );
    $("deviceFwMeta").textContent = `Device: ${info.deviceId || "--"} | FW ${info.fw || "FIQ1"} | ${info.transport || "USB"}`;
    if (state.activeMode !== "LIVE_ESP32") {
      switchMode("LIVE_ESP32");
    } else {
      hideBanner();
    }
  } else {
    $("connectEsp32Btn").textContent = "Connect ESP32";
    $("connectEsp32Btn").className = "btn btn-teal";
    $("toggleBuzzerBtn").disabled = true;
    state.buzzerEnabled = false;
    $("toggleBuzzerBtn").textContent = "Enable Hardware Buzzer (GPIO27)";
    setPill("hardwarePill", "warn", "ESP32: DISCONNECTED");
    $("deviceFwMeta").textContent = "Device: Offline";
    if (state.activeMode === "LIVE_ESP32") {
      renderAwaitingEsp32(info.reason || "ESP32 USB disconnected. Connect hardware or switch to Recorded Acoustic / Seismic demos.");
    }
  }
}

function handleSerialStatus(pkt) {
  if (pkt.status === "WIFI_ACTIVE_PRIMARY") {
    showBanner("ESP32 firmware reported WIFI_ACTIVE_PRIMARY: Wi-Fi TCP currently holds acquisition priority on the device. Disconnect the Wi-Fi client to stream directly over USB Web Serial.", true);
  } else if (pkt.i2sOk === false) {
    showBanner("ESP32 reported I2S initialization error on INMP441 pins (SCK=26, WS=25, SD=33). Check wiring and reset ESP32.", true);
  }
}

function handleSerialDeviceError(pkt) {
  showBanner(`ESP32 Device Error [${pkt.code || "ERR"}]: ${pkt.message || "Unknown hardware error"}`, true);
}

async function handleToggleBuzzer() {
  if (!state.serialClient?.connected) return;
  const next = !state.buzzerEnabled;
  const ok = await state.serialClient.sendCommand(JSON.stringify({ cmd: "SET_BUZZER", enabled: next }));
  if (ok) {
    state.buzzerEnabled = next;
    $("toggleBuzzerBtn").textContent = next ? "Disable Hardware Buzzer (GPIO27)" : "Enable Hardware Buzzer (GPIO27)";
  }
}

function switchMode(mode) {
  state.activeMode = mode;
  document.querySelectorAll(".btn-mode").forEach((b) => b.classList.toggle("active", b.dataset.mode === mode));
  const isLive = mode === "LIVE_ESP32";
  $("datasetSelect").disabled = isLive;
  $("replayToggleBtn").disabled = isLive;

  if (isLive) {
    state.rollingRecords = [];
    state.frameCounter = 0;
    state.sessionId = `LIVE-USB-${Math.random().toString(16).slice(2, 10).toUpperCase()}`;
    state.guard.reset("ACOUSTIC");
    if (!state.serialClient?.connected) {
      renderAwaitingEsp32(
        state.serialSupport.supported
          ? "Live ESP32 mode selected: Click Connect ESP32 above to open the USB serial chooser (115200 baud, FIQ1). Never fabricating readings while hardware is offline."
          : state.serialSupport.reason
      );
    } else {
      hideBanner();
    }
    return;
  }

  // Recorded Acoustic or Seismic
  populateDatasetSelect(mode);
  const chosen = state.selectedDataset[mode] || $("datasetSelect").value;
  startRecordedSession(mode, chosen);
}

function populateDatasetSelect(mode) {
  const sel = $("datasetSelect");
  const key = mode === "RECORDED_SEISMIC" ? "seismic" : "acoustic";
  const list = state.clips
    ? Object.keys(state.clips[key] || {})
    : (state.fallbackCache?.datasets?.[key] || []);
  sel.innerHTML = list.map((name) => `<option value="${escapeHtml(name)}">${escapeHtml(name)}</option>`).join("");
  if (state.selectedDataset[mode] && list.includes(state.selectedDataset[mode])) {
    sel.value = state.selectedDataset[mode];
  } else if (list.length > 0) {
    state.selectedDataset[mode] = list[0];
    sel.value = list[0];
  }
}

function startRecordedSession(mode, datasetName) {
  populateDatasetSelect(mode);
  state.rollingRecords = [];
  state.frameCounter = 0;
  state.frameCursor = 0;
  state.sessionId = `DEMO-${mode === "RECORDED_SEISMIC" ? "SEIS" : "ACOU"}-${Math.random().toString(16).slice(2, 8).toUpperCase()}`;
  const pipe = mode === "RECORDED_SEISMIC" ? "SEISMIC" : "ACOUSTIC";
  state.guard.reset(pipe);
  hideBanner();

  const key = mode === "RECORDED_SEISMIC" ? "seismic" : "acoustic";
  const clip = state.clips?.[key]?.[datasetName];
  if (clip && Array.isArray(clip.frames) && clip.frames.length > 0) {
    const preload = Math.min(8, clip.frames.length);
    for (let i = 0; i < preload; i++) {
      stepRecordedFrame(false);
    }
    renderCurrentState(true);
    persistActiveSession();
    return;
  }

  // Fallback to Java reference preview if recorded_clips.json has not loaded yet
  const snap = mode === "RECORDED_SEISMIC" ? state.fallbackCache?.seismic : state.fallbackCache?.acoustic;
  if (snap) {
    renderPayload(snap);
  }
}

function startReplayLoop() {
  if (state.replayTimer) clearInterval(state.replayTimer);
  state.replayTimer = setInterval(() => {
    if (state.activeMode === "LIVE_ESP32" || !state.replayPlaying) return;
    stepRecordedFrame(true);
  }, 420);
}

function stepRecordedFrame(shouldPaint) {
  const mode = state.activeMode;
  const pipe = mode === "RECORDED_SEISMIC" ? "SEISMIC" : "ACOUSTIC";
  const key = mode === "RECORDED_SEISMIC" ? "seismic" : "acoustic";
  const dsName = state.selectedDataset[mode];
  const clip = state.clips?.[key]?.[dsName];
  if (!clip || !clip.frames?.length) return;

  const samples = clip.frames[state.frameCursor % clip.frames.length];
  state.frameCursor = (state.frameCursor + 1) % clip.frames.length;
  const sr = clip.sampleRateHz || (pipe === "SEISMIC" ? 100 : 16000);
  const now = Date.now();

  const spectrum = analyzeSpectrum(samples, sr);
  const features18 = extractFeatures(samples, sr, spectrum);
  const model = pipe === "SEISMIC" ? state.models.seismic : state.models.acoustic;
  const classification = model
    ? model.predictWithExplanation(features18, pipe === "SEISMIC" ? "BROWSER_SEISMIC_TREE" : "BROWSER_ACOUSTIC_ENHANCED_TREE")
    : { label: "MODEL_LOADING", confidence: 0, modelName: "--", modelSource: "--", featureContributions: {}, explanationSummary: "" };

  const guardOut = state.guard.evaluate(features18, pipe, now);
  state.frameCounter++;

  const rec = {
    timestampMillis: now,
    samples,
    sampleRateHz: sr,
    previewSampleRateHz: sr,
    spectrum,
    features18,
    classification,
    pipelineType: pipe,
    dataOrigin: "RECORDED_DATASET",
    sourceName: dsName
  };
  pushRollingRecord(rec);

  if (shouldPaint) {
    renderCurrentState(false, guardOut);
    if (state.frameCounter % 10 === 0) persistActiveSession();
  }
}

function handleSerialFrame(pkt) {
  if (state.activeMode !== "LIVE_ESP32") {
    switchMode("LIVE_ESP32");
  }
  const now = Date.now();
  const sampleRateHz = Number(pkt.sampleRateHz || 16000);
  const samples = Array.isArray(pkt.samples) ? pkt.samples : [];
  const frameSize = Number(pkt.frameSize || 512);
  // Firmware decimates preview samples by 4 (128 points from 512-sample 16kHz frame => 4kHz preview span)
  const previewSr = samples.length > 0 && samples.length < frameSize
    ? sampleRateHz * (samples.length / frameSize)
    : sampleRateHz;

  const previewSpec = samples.length >= 4
    ? analyzeSpectrum(samples, previewSr)
    : { frequenciesHz: [], magnitudes: [], subBandEnergyRatios: [0, 0, 0, 0, 0, 0] };

  const eLow = Number(pkt.eLow ?? 0);
  const eHigh = Number(pkt.eHigh ?? 0);
  const eMid = Math.max(0, 1.0 - eLow - eHigh);
  const sb = previewSpec.subBandEnergyRatios || [0, 0, 0, 0, 0, 0];

  const features18 = {
    mean: Number(pkt.mean ?? 0),
    rms_amplitude: Number(pkt.rms ?? 0),
    peak_amplitude: Number(pkt.peak ?? 0),
    std_deviation: Number(pkt.std ?? 0),
    zero_crossing_rate: Number(pkt.zcr ?? 0),
    crest_factor: Number(pkt.crest ?? 0),
    dominant_frequency_hz: Number(pkt.domFreq ?? 0),
    spectral_centroid_hz: Number(pkt.centroid ?? 0),
    spectral_bandwidth_hz: Number(pkt.bw ?? 0),
    band_energy_low_ratio: eLow,
    band_energy_mid_ratio: eMid,
    band_energy_high_ratio: eHigh,
    subband_1_ratio: sb[0] ?? 0,
    subband_2_ratio: sb[1] ?? 0,
    subband_3_ratio: sb[2] ?? 0,
    subband_4_ratio: sb[3] ?? 0,
    subband_5_ratio: sb[4] ?? 0,
    subband_6_ratio: sb[5] ?? 0,
    spectral_flatness: Number(pkt.flatness ?? 0),
    spectral_rolloff_hz: Number(pkt.rolloffHz ?? 0)
  };

  const label = pkt.edgeLabel || "UNKNOWN";
  const conf = pkt.edgeConf != null ? Number(pkt.edgeConf) : 0;
  const classification = {
    label,
    confidence: conf,
    modelName: "AcousticDecisionTree_ESP32_C++",
    modelSource: "EDGE_AI_ESP32",
    featureContributions: {},
    explanationSummary:
      `On-chip ESP32 Edge AI prediction '${label}' (${(conf * 100).toFixed(1)}%). ` +
      `Measured drivers: RMS=${features18.rms_amplitude.toFixed(4)}, DomFreq=${features18.dominant_frequency_hz.toFixed(1)} Hz, ` +
      `eLow=${(eLow * 100).toFixed(0)}%, eHigh=${(eHigh * 100).toFixed(0)}%, Flatness=${features18.spectral_flatness.toFixed(3)}. ` +
      `(Full 6-subband Saabas leaf path attribution is shown when all 18 subband ratios are present.)`
  };

  const guardOut = pkt.feedbackSuppressed
    ? { episodes: state.guard.pipelines.ACOUSTIC.episodes, diagnostics: getGuardSnapshot("ACOUSTIC") }
    : state.guard.evaluate(features18, "ACOUSTIC", now);

  state.frameCounter++;
  const rec = {
    timestampMillis: now,
    samples,
    sampleRateHz,
    previewSampleRateHz: previewSr,
    spectrum: previewSpec,
    features18,
    classification,
    pipelineType: "ACOUSTIC",
    dataOrigin: "LIVE_HARDWARE",
    sourceName: `${pkt.deviceId || "ESP32-INMP441-01"} (USB FIQ1)`
  };
  pushRollingRecord(rec);
  renderCurrentState(false, guardOut);
  if (state.frameCounter % 15 === 0) persistActiveSession();
}

function pushRollingRecord(rec) {
  state.rollingRecords.push(rec);
  if (state.rollingRecords.length > 180) state.rollingRecords.shift();
}

function getGuardSnapshot(pipe) {
  const b = state.guard.pipelines[pipe] || state.guard.pipelines.ACOUSTIC;
  return {
    baselineFrames: b.rmsWindow.length,
    cleanStreak: b.cleanStreak,
    baselineFrozen: b.baselineFrozen,
    poisoningBlockedCount: b.poisoningBlockedCount,
    suppressedTransientCount: b.suppressedTransientCount,
    lastCompositeScore: b.lastCompositeScore
  };
}

function recomputeWindowSummaryAndPaint() {
  if (state.activeMode === "LIVE_ESP32" && !state.serialClient?.connected) return;
  renderCurrentState(false);
}

function renderCurrentState(forceReport, guardOut = null) {
  const latest = state.rollingRecords[state.rollingRecords.length - 1];
  if (!latest) return;

  const pipe = latest.pipelineType;
  const gState = state.guard.pipelines[pipe] || state.guard.pipelines.ACOUSTIC;
  const episodes = guardOut?.episodes || gState.episodes || [];
  const guardDiag = guardOut?.diagnostics || getGuardSnapshot(pipe);

  const winRecords = state.rollingRecords.slice(-Math.max(1, Math.min(state.rollingRecords.length, Math.round(state.windowSeconds * 2))));
  const summary = summarizeWindow(winRecords, state.windowSeconds, pipe, latest.dataOrigin, episodes.length);
  const activeBase = state.baselines.find((b) => b.profileId === state.activeBaselineId) || null;
  const baselineComparison = activeBase && activeBase.pipelineType === pipe ? compareBaseline(activeBase, summary) : null;

  const rep = generateAnalysisReport({
    sessionId: state.sessionId,
    sourceName: latest.sourceName,
    generationMode: latest.dataOrigin === "LIVE_HARDWARE" ? "WEB_SERIAL_LIVE" : "RECORDED_DEMO",
    summary,
    anomalies: episodes,
    baselineComparison
  });

  renderPayload({
    activeMode: state.activeMode,
    hardwareOnline: state.serialClient?.connected || false,
    dataOrigin: latest.dataOrigin,
    activeSource: latest.sourceName,
    waveformSamples: latest.samples,
    sampleRateHz: latest.sampleRateHz,
    previewSampleRateHz: latest.previewSampleRateHz,
    fftBinsHz: latest.spectrum.frequenciesHz,
    fftMagnitudes: latest.spectrum.magnitudes,
    features18: latest.features18,
    classification: latest.classification,
    windowSummary: summary,
    guardDiagnostics: guardDiag,
    episodes,
    baselineComparison,
    latestReport: rep.report,
    reportTxt: rep.txt,
    reportCsv: rep.csv
  });
}

function renderAwaitingEsp32(bannerMsg) {
  showBanner(bannerMsg, !state.serialSupport.supported);
  setPill("originPill", "warn", "DATA ORIGIN: AWAITING_LIVE_HARDWARE");
  $("sourceMetaPill").textContent = "SOURCE: ESP32 Not Connected";
  renderPayload({
    activeMode: "LIVE_ESP32",
    hardwareOnline: false,
    dataOrigin: "LIVE_HARDWARE",
    activeSource: "ESP32 Not Connected",
    waveformSamples: [],
    sampleRateHz: 16000,
    previewSampleRateHz: 16000,
    fftBinsHz: [],
    fftMagnitudes: [],
    features18: {},
    classification: {
      label: "AWAITING_ESP32",
      confidence: 0,
      modelName: "Offline",
      modelSource: "NO_FABRICATED_SIGNAL",
      featureContributions: {},
      explanationSummary: "No sensor readings fabricated while ESP32 is disconnected. Connect hardware via USB or switch to Recorded Acoustic / Seismic demos."
    },
    windowSummary: summarizeWindow([], state.windowSeconds, "ACOUSTIC", "LIVE_HARDWARE", 0),
    guardDiagnostics: getGuardSnapshot("ACOUSTIC"),
    episodes: [],
    baselineComparison: null,
    latestReport: { reportId: "--", generationMode: "AWAITING_ESP32" },
    reportTxt: "Awaiting live ESP32 USB connection. Connect hardware or switch to Recorded Acoustic / Seismic datasets."
  });
}

function renderPayload(data) {
  state.latestPayload = data;
  const isLive = data.dataOrigin === "LIVE_HARDWARE" && data.hardwareOnline;
  if (state.activeMode !== "LIVE_ESP32") {
    setPill("originPill", "recorded", `DATA ORIGIN: ${data.dataOrigin || "RECORDED_DATASET"}`);
  } else if (isLive) {
    setPill("originPill", "live", "DATA ORIGIN: LIVE_HARDWARE");
  }
  $("sourceMetaPill").textContent = `SOURCE: ${data.activeSource || "--"}`;

  const f18 = data.features18 || {};
  $("kpiRms").textContent = fmt(f18.rms_amplitude, 4);
  $("kpiPeak").textContent = fmt(f18.peak_amplitude, 4);
  $("kpiFreq").textContent = f18.dominant_frequency_hz != null ? `${Number(f18.dominant_frequency_hz).toFixed(1)} Hz` : "0.0 Hz";

  const cls = data.classification || {};
  $("kpiClass").textContent = cls.label || "AWAITING";
  $("kpiClassSub").textContent = `Conf: ${cls.confidence ? (cls.confidence * 100).toFixed(1) + "%" : "--"} | ${cls.modelSource || "--"}`;

  const sr = data.sampleRateHz || 16000;
  const previewSr = data.previewSampleRateHz || sr;
  $("waveMeta").textContent = `N=${(data.waveformSamples || []).length} | Fs=${sr} Hz`;
  $("fftMeta").textContent = `Dom=${fmt(f18.dominant_frequency_hz, 1)} Hz | Centroid=${fmt(f18.spectral_centroid_hz, 1)} Hz`;
  drawWaveform(data.waveformSamples || []);
  drawSpectrum(data.fftBinsHz || [], data.fftMagnitudes || [], previewSr);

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
    : `<div style="color:var(--text-muted);font-size:12.5px;">${
        isLive
          ? "Live ESP32 FIQ1 stream transmits firmware class, confidence, and 14 summary features; full 18-feature Saabas path attribution activates on Recorded Acoustic / Seismic datasets."
          : "Awaiting active frame attribution."
      }</div>`;

  const win = data.windowSummary || {};
  $("stabilityScoreBadge").textContent = win.stabilityScore != null ? `Stability: ${Number(win.stabilityScore).toFixed(1)} / 100 (${win.windowSeconds || state.windowSeconds}s)` : "Stability: --";
  $("interpDetected").textContent = win.interpretationSummary || "--";
  $("interpMatters").textContent = win.whyItMatters || "--";
  $("interpRec").textContent = win.recommendation || "--";

  $("features18Body").innerHTML = Object.keys(f18).length
    ? Object.entries(f18).map(([k, v]) => `
      <tr>
        <td class="mono">${escapeHtml(k)}</td>
        <td class="mono" style="color:var(--teal);">${fmt(v, 5)}</td>
        <td style="color:var(--text-secondary);">${escapeHtml(FEATURE_DESCRIPTIONS[k] || "DSP metric")}</td>
      </tr>`).join("")
    : `<tr><td colspan="3" style="color:var(--text-muted);">Awaiting waveform frame.</td></tr>`;

  const isSeismic = state.activeMode === "RECORDED_SEISMIC";
  $("subbandScopeLbl").textContent = isSeismic
    ? "0 – 50 Hz Seismic Bands"
    : (isLive ? "0 – 2 kHz Preview (Firmware eLow/eHigh at 16 kHz)" : "0 – 8 kHz Octaves");
  const bandLabels = isSeismic
    ? [["< 1.56 Hz", f18.subband_1_ratio], ["1.56 - 3.12 Hz", f18.subband_2_ratio], ["3.12 - 6.25 Hz", f18.subband_3_ratio], ["6.25 - 12.5 Hz", f18.subband_4_ratio], ["12.5 - 25 Hz", f18.subband_5_ratio], [">= 25 Hz", f18.subband_6_ratio]]
    : [["< 250 Hz", f18.subband_1_ratio], ["250 - 500 Hz", f18.subband_2_ratio], ["500 - 1k Hz", f18.subband_3_ratio], ["1k - 2k Hz", f18.subband_4_ratio], ["2k - 4k Hz", f18.subband_5_ratio], [">= 4k Hz", f18.subband_6_ratio]];
  $("subbandBars").innerHTML = bandLabels.map(([lbl, val]) => `
    <div class="bar-row">
      <div class="bar-name">${lbl}</div>
      <div class="bar-track"><div class="bar-fill" style="width:${Math.min(100, Number(val || 0) * 100).toFixed(1)}%"></div></div>
      <div class="bar-val">${(Number(val || 0) * 100).toFixed(1)}%</div>
    </div>`).join("");
  $("spectralShapeInfo").textContent = `Wiener Spectral Flatness: ${fmt(f18.spectral_flatness, 4)}  |  85% Spectral Rolloff: ${fmt(f18.spectral_rolloff_hz, 1)} Hz  |  Crest: ${fmt(f18.crest_factor, 2)}`;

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

  const bc = data.baselineComparison;
  if (bc) {
    $("shiftBadge").textContent = `${bc.shiftLevel} (${fmt(bc.overallShiftScore, 2)})`;
    $("shiftBadge").className = "pill " + (bc.patternChanged ? "warn" : "ok");
    $("baselineSummary").textContent = bc.summary;
  } else {
    $("shiftBadge").textContent = "NO ACTIVE BASELINE";
    $("shiftBadge").className = "pill";
    $("baselineSummary").textContent = "Record a normal-state baseline from the active window to quantify RMS, peak, dominant frequency, spectral centroid, and stability deviations in real time.";
  }

  if (data.latestReport) {
    $("reportMeta").textContent = `${data.latestReport.reportId} | ${data.latestReport.generationMode}`;
    $("reportPreview").textContent = data.reportTxt || "";
  }
}

async function handleRecordBaseline() {
  const win = state.latestPayload?.windowSummary;
  if (!win || !win.frameCount) {
    showBanner("Wait for active frames before recording a baseline.", true);
    return;
  }
  const name = $("baselineNameInput").value.trim() || `${win.pipelineType}_Ref_${new Date().toLocaleTimeString()}`;
  const profile = createBaselineProfile(name, win, state.latestPayload?.activeSource || "--");
  await saveBaseline(profile);
  state.activeBaselineId = profile.profileId;
  $("baselineNameInput").value = "";
  await refreshBaselinesUi();
  recomputeWindowSummaryAndPaint();
}

async function handleDeleteBaseline() {
  const id = $("baselineSelect").value;
  if (!id) return;
  await deleteBaseline(id);
  if (state.activeBaselineId === id) state.activeBaselineId = "";
  await refreshBaselinesUi();
  recomputeWindowSummaryAndPaint();
}

async function refreshBaselinesUi() {
  state.baselines = await listBaselines();
  const sel = $("baselineSelect");
  sel.innerHTML = `<option value="">No saved baseline active</option>` + state.baselines.map((b) =>
    `<option value="${escapeHtml(b.profileId)}">${escapeHtml(b.profileName)} (${escapeHtml(b.pipelineType)} | RMS ${Number(b.meanRms).toFixed(4)})</option>`
  ).join("");
  if (state.activeBaselineId && state.baselines.some((b) => b.profileId === state.activeBaselineId)) {
    sel.value = state.activeBaselineId;
  } else {
    state.activeBaselineId = "";
    sel.value = "";
  }
}

function downloadReport(format) {
  const content = format === "csv" ? state.latestPayload?.reportCsv : state.latestPayload?.reportTxt;
  if (!content) return;
  const blob = new Blob([content], { type: format === "csv" ? "text/csv;charset=utf-8" : "text/plain;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = `featureiq_report_${state.latestPayload?.latestReport?.reportId || "analysis"}.${format}`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

async function persistActiveSession() {
  const latest = state.rollingRecords[state.rollingRecords.length - 1];
  const win = state.latestPayload?.windowSummary;
  if (!latest || !win || !win.frameCount) return;
  await upsertSession({
    sessionId: state.sessionId,
    updatedAtMillis: Date.now(),
    pipelineType: latest.pipelineType,
    dataOrigin: latest.dataOrigin,
    sourceName: latest.sourceName,
    frameCount: state.frameCounter,
    meanRms: win.meanRms,
    meanDomFreqHz: win.meanDominantFreqHz,
    dominantLabel: win.dominantLabel,
    stabilityScore: win.stabilityScore
  });
  await refreshHistoryCountBadge();
}

async function refreshHistoryCountBadge() {
  const rows = await listSessions("ALL", 200);
  setPill("historyPill", "ok", `INDEXEDDB: ${rows.length} SESSION${rows.length === 1 ? "" : "S"}`);
}

async function loadHistoryTable() {
  const origin = $("historyFilterOrigin").value;
  const rows = await listSessions(origin, 100);
  $("historyBody").innerHTML = rows.length
    ? rows.map((r) => `
      <tr>
        <td class="mono">${new Date(r.updatedAtMillis).toLocaleTimeString()}</td>
        <td class="mono">${escapeHtml(r.sessionId)}</td>
        <td class="mono">${escapeHtml(r.pipelineType)}</td>
        <td class="mono" style="color:${r.dataOrigin === "LIVE_HARDWARE" ? "var(--teal)" : "var(--sky)"};">${escapeHtml(r.dataOrigin)}</td>
        <td class="mono">${escapeHtml(r.sourceName)}</td>
        <td class="mono">${r.frameCount ?? 0}</td>
        <td class="mono">${fmt(r.meanRms, 4)}</td>
        <td class="mono">${fmt(r.meanDomFreqHz, 1)} Hz</td>
        <td class="mono">${escapeHtml(r.dominantLabel)}</td>
        <td class="mono">${fmt(r.stabilityScore, 1)} / 100</td>
      </tr>`).join("")
    : `<tr><td colspan="10" style="color:var(--text-muted);">No sessions recorded in browser IndexedDB yet for this filter.</td></tr>`;
}

async function exportHistoryCsv() {
  const rows = await listSessions($("historyFilterOrigin").value, 200);
  const esc = (v) => `"${String(v ?? "").replace(/"/g, '""')}"`;
  const header = "updated_iso,session_id,pipeline_type,data_origin,source_name,frame_count,mean_rms,mean_dom_freq_hz,dominant_label,stability_score";
  const lines = rows.map((r) => [
    new Date(r.updatedAtMillis).toISOString(), r.sessionId, r.pipelineType, r.dataOrigin,
    r.sourceName, r.frameCount, Number(r.meanRms).toFixed(5), Number(r.meanDomFreqHz).toFixed(2),
    r.dominantLabel, Number(r.stabilityScore).toFixed(2)
  ].map(esc).join(","));
  const blob = new Blob([[header, ...lines].join("\n")], { type: "text/csv;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = "featureiq_indexeddb_history.csv";
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

async function handleClearHistory() {
  await clearSessions();
  await refreshHistoryCountBadge();
  await loadHistoryTable();
}

function renderBenchmarksTable() {
  const bm = state.benchmarks;
  if (!bm) return;
  const rows = [];
  for (const m of bm.esc50_models || []) {
    const flash = m.cpp_profile?.compact_flash_bytes ?? m.compact_flash_bytes ?? m.estimated_flash_bytes;
    const resStr = m.sram_bytes
      ? `${m.sram_bytes} B SRAM`
      : (flash ? `${flash.toLocaleString()} B flash` : "--");
    rows.push([
      `ESC-50: ${m.model}`,
      `Frame ${(m.frame_accuracy * 100).toFixed(2)}% | Clip ${(m.clip_majority_accuracy * 100).toFixed(2)}% | F1 ${m.weighted_f1}`,
      resStr
    ]);
  }
  const mimii = bm.mimii_0db_benchmark?.overall;
  if (mimii?.enhanced) {
    rows.push([
      "MIMII 0 dB (MAD + 6-Band + 3-of-5)",
      `FAR ${(mimii.enhanced.normal_false_alarm_rate * 100).toFixed(2)}% | Precision ${(mimii.enhanced.precision * 100).toFixed(1)}% | AUC ${mimii.enhanced.clip_roc_auc}`,
      `-${mimii.false_alarm_reduction_pct}% FAR vs Z-score`
    ]);
  }
  const pois = bm.mimii_0db_benchmark?.poisoning_resistance_test;
  if (pois) {
    rows.push([
      "Adaptive Poisoning Gate (MIMII fan)",
      `Unguarded +${pois.unguarded_drift_pct}% drift vs Guarded ${pois.safeguarded_drift_pct}% drift`,
      `${pois.anomalous_updates_blocked} anomalous frames blocked`
    ]);
  }
  const wl = bm.wireless_telemetry_footprint;
  if (wl) {
    rows.push([
      "FIQ1 Telemetry Bandwidth",
      `Summary ${wl.summary_only_json_bytes} B (${wl.summary_only_kbps_at_31fps} kbps) vs Full ${wl.full_frame_json_bytes} B`,
      `${wl.bandwidth_reduction_pct}% bandwidth saved`
    ]);
  }
  $("benchmarksBody").innerHTML = rows.map(([a, b, c]) =>
    `<tr><td class="mono">${escapeHtml(a)}</td><td class="mono">${escapeHtml(b)}</td><td class="mono" style="color:var(--teal);">${escapeHtml(c)}</td></tr>`
  ).join("");
}

function drawWaveform(samples) {
  const { ctx, w, h } = prepareCanvas("waveCanvas");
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
  ctx.textAlign = "left";
  ctx.fillText("0 Hz", 8, h - 8);
  ctx.textAlign = "right";
  ctx.fillText(`${Math.round(sr / 2)} Hz`, w - 8, h - 8);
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

function showBanner(msg, isWarn = false) {
  const el = $("modeBanner");
  el.style.display = "flex";
  el.className = isWarn ? "notice-banner warn" : "notice-banner";
  el.textContent = msg;
}
function hideBanner() { $("modeBanner").style.display = "none"; }
function fmt(val, dec) { return val == null || Number.isNaN(Number(val)) ? "--" : Number(val).toFixed(dec); }
function sevColor(s) { return s === "CRITICAL" ? "var(--red)" : (s === "HIGH" ? "var(--amber)" : "var(--sky)"); }
function escapeHtml(s) { return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c])); }

window.addEventListener("DOMContentLoaded", init);
