/**
 * Browser-side DSP, Edge AI Decision Tree + Saabas XAI, Safeguarded Adaptive Anomaly Guard,
 * Window Analyzer, Baseline Comparison, and Report Generator.
 * Implemented to match com.featureiq.dsp.* (Java) and firmware/FeatureIQ_ESP32/feature_extractor.h.
 */

export const ML_FEATURE_NAMES = [
  "rms_amplitude",
  "peak_amplitude",
  "std_deviation",
  "zero_crossing_rate",
  "crest_factor",
  "dominant_frequency_hz",
  "spectral_centroid_hz",
  "spectral_bandwidth_hz",
  "band_energy_low_ratio",
  "band_energy_high_ratio"
];

export const ENHANCED_ML_FEATURE_NAMES = [
  ...ML_FEATURE_NAMES,
  "subband_1_ratio",
  "subband_2_ratio",
  "subband_3_ratio",
  "subband_4_ratio",
  "subband_5_ratio",
  "subband_6_ratio",
  "spectral_flatness",
  "spectral_rolloff_hz"
];

export const SCIENTIFIC_DISCLAIMER =
  "Scientific Note: Amplitudes reflect normalized I2S/dataset waveform units (not calibrated dB SPL). " +
  "Model confidence reflects decision-tree leaf proportions; anomalies and baseline deviations indicate signal changes and not verified mechanical faults. " +
  "Live acoustic ESP32 data and recorded acoustic/seismic datasets are tracked separately via DataOrigin.";

export function nextPowerOfTwo(n) {
  let p = 1;
  while (p < n) p <<= 1;
  return p;
}

/**
 * In-place radix-2 Cooley-Tukey FFT matching FastFourierTransform.java.
 */
export function fft(real, imag) {
  const n = real.length;
  if (n === 0 || (n & (n - 1)) !== 0 || imag.length !== n) {
    throw new Error("FFT length must be a positive power of two");
  }
  let j = 0;
  for (let i = 0; i < n; i++) {
    if (i < j) {
      const tr = real[j];
      const ti = imag[j];
      real[j] = real[i];
      imag[j] = imag[i];
      real[i] = tr;
      imag[i] = ti;
    }
    let m = n >>> 1;
    while (m >= 1 && j >= m) {
      j -= m;
      m >>>= 1;
    }
    j += m;
  }

  for (let size = 2; size <= n; size <<= 1) {
    const half = size >>> 1;
    const angleStep = (-2.0 * Math.PI) / size;
    for (let start = 0; start < n; start += size) {
      for (let k = 0; k < half; k++) {
        const angle = angleStep * k;
        const wr = Math.cos(angle);
        const wi = Math.sin(angle);
        const evenIdx = start + k;
        const oddIdx = evenIdx + half;
        const tr = wr * real[oddIdx] - wi * imag[oddIdx];
        const ti = wr * imag[oddIdx] + wi * real[oddIdx];
        real[oddIdx] = real[evenIdx] - tr;
        imag[oddIdx] = imag[evenIdx] - ti;
        real[evenIdx] += tr;
        imag[evenIdx] += ti;
      }
    }
  }
}

/**
 * One-sided Hann-windowed magnitude spectrum matching FastFourierTransform.analyzeSpectrum.
 */
export function analyzeSpectrum(samples, sampleRateHz) {
  if (!samples || samples.length < 4) {
    return {
      sampleRateHz,
      fftSize: 0,
      frequenciesHz: [],
      magnitudes: [],
      dominantFrequencyHz: 0,
      dominantMagnitude: 0,
      spectralCentroidHz: 0,
      spectralBandwidthHz: 0,
      spectralEnergy: 0,
      bandEnergyLowRatio: 0,
      bandEnergyMidRatio: 0,
      bandEnergyHighRatio: 0,
      subBandEnergyRatios: [0, 0, 0, 0, 0, 0],
      spectralFlatness: 0,
      spectralRolloffHz: 0
    };
  }

  const fftSize = nextPowerOfTwo(samples.length);
  const real = new Float64Array(fftSize);
  const imag = new Float64Array(fftSize);

  let mean = 0;
  for (let i = 0; i < samples.length; i++) mean += samples[i];
  mean /= samples.length;

  let windowSum = 0;
  for (let i = 0; i < samples.length; i++) {
    const hann = 0.5 * (1.0 - Math.cos((2.0 * Math.PI * i) / samples.length));
    real[i] = (samples[i] - mean) * hann;
    windowSum += hann;
  }
  if (windowSum <= 0) windowSum = 1.0;

  fft(real, imag);

  const numBins = fftSize / 2;
  const frequenciesHz = new Array(numBins);
  const magnitudes = new Array(numBins);
  const freqStep = sampleRateHz / fftSize;

  let dominantFrequencyHz = 0;
  let dominantMagnitude = 0;
  let magSum = 0;
  let weightedFreqSum = 0;
  let totalEnergy = 0;
  let lowEnergy = 0;
  let midEnergy = 0;
  let highEnergy = 0;

  const nyquist = sampleRateHz * 0.5;
  const lowCutoff = sampleRateHz >= 1000.0 ? 500.0 : nyquist * 0.10;
  const midCutoff = sampleRateHz >= 1000.0 ? 2000.0 : nyquist * 0.40;
  const subBandEdges = sampleRateHz >= 1000.0
    ? [0.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, Infinity]
    : [0.0, nyquist * 0.03125, nyquist * 0.0625, nyquist * 0.125, nyquist * 0.25, nyquist * 0.50, Infinity];
  const subBandEnergies = [0, 0, 0, 0, 0, 0];

  for (let k = 0; k < numBins; k++) {
    const freq = k * freqStep;
    frequenciesHz[k] = freq;
    const rawMag = Math.hypot(real[k], imag[k]);
    const scaledMag = k === 0 ? rawMag / windowSum : (2.0 * rawMag) / windowSum;
    magnitudes[k] = scaledMag;

    if (k >= 1) {
      if (scaledMag > dominantMagnitude) {
        dominantMagnitude = scaledMag;
        dominantFrequencyHz = freq;
      }
      magSum += scaledMag;
      weightedFreqSum += freq * scaledMag;

      const binEnergy = scaledMag * scaledMag;
      totalEnergy += binEnergy;
      if (freq < lowCutoff) lowEnergy += binEnergy;
      else if (freq < midCutoff) midEnergy += binEnergy;
      else highEnergy += binEnergy;

      for (let b = 0; b < 6; b++) {
        if (freq >= subBandEdges[b] && freq < subBandEdges[b + 1]) {
          subBandEnergies[b] += binEnergy;
          break;
        }
      }
    }
  }

  const spectralCentroidHz = magSum > 1e-12 ? weightedFreqSum / magSum : 0.0;
  let varianceFreqSum = 0;
  let logMagSum = 0;
  const posBins = Math.max(1, numBins - 1);
  if (magSum > 1e-12) {
    for (let k = 1; k < numBins; k++) {
      const diff = frequenciesHz[k] - spectralCentroidHz;
      varianceFreqSum += diff * diff * magnitudes[k];
      logMagSum += Math.log(Math.max(magnitudes[k], 1e-12));
    }
  }
  const spectralBandwidthHz = magSum > 1e-12 ? Math.sqrt(varianceFreqSum / magSum) : 0.0;
  let spectralFlatness = 0.0;
  if (magSum > 1e-12) {
    const geomMean = Math.exp(logMagSum / posBins);
    const arithMean = magSum / posBins;
    spectralFlatness = Math.min(1.0, Math.max(0.0, geomMean / arithMean));
  }

  let spectralRolloffHz = 0.0;
  if (totalEnergy > 1e-12) {
    const target = 0.85 * totalEnergy;
    let cumEnergy = 0.0;
    for (let k = 1; k < numBins; k++) {
      cumEnergy += magnitudes[k] * magnitudes[k];
      if (cumEnergy >= target) {
        spectralRolloffHz = frequenciesHz[k];
        break;
      }
    }
    if (spectralRolloffHz === 0.0) {
      spectralRolloffHz = frequenciesHz[numBins - 1];
    }
  }

  const bandEnergyLowRatio = totalEnergy > 1e-12 ? lowEnergy / totalEnergy : 0.0;
  const bandEnergyMidRatio = totalEnergy > 1e-12 ? midEnergy / totalEnergy : 0.0;
  const bandEnergyHighRatio = totalEnergy > 1e-12 ? highEnergy / totalEnergy : 0.0;
  const subBandEnergyRatios = subBandEnergies.map((e) => (totalEnergy > 1e-12 ? e / totalEnergy : 0.0));

  return {
    sampleRateHz,
    fftSize,
    frequenciesHz,
    magnitudes,
    dominantFrequencyHz,
    dominantMagnitude,
    spectralCentroidHz,
    spectralBandwidthHz,
    spectralEnergy: totalEnergy,
    bandEnergyLowRatio,
    bandEnergyMidRatio,
    bandEnergyHighRatio,
    subBandEnergyRatios,
    spectralFlatness,
    spectralRolloffHz
  };
}

/**
 * Extracts all 18+ features matching WaveformProcessor.extractFeatures.
 */
export function extractFeatures(samples, sampleRateHz, spectrum = null) {
  const spec = spectrum || analyzeSpectrum(samples, sampleRateHz);
  const n = samples.length;
  let sum = 0;
  let sumSq = 0;
  let peak = 0;
  for (let i = 0; i < n; i++) {
    const x = samples[i];
    sum += x;
    sumSq += x * x;
    const ax = Math.abs(x);
    if (ax > peak) peak = ax;
  }
  const mean = n > 0 ? sum / n : 0;
  const rms = n > 0 ? Math.sqrt(sumSq / n) : 0;

  let varSum = 0;
  for (let i = 0; i < n; i++) {
    const diff = samples[i] - mean;
    varSum += diff * diff;
  }
  const variance = n > 0 ? varSum / n : 0;
  const stdDeviation = Math.sqrt(variance);

  let crossings = 0;
  if (n > 1) {
    let prev = samples[0] - mean;
    for (let i = 1; i < n; i++) {
      const curr = samples[i] - mean;
      if ((curr >= 0.0 && prev < 0.0) || (curr < 0.0 && prev >= 0.0)) {
        crossings++;
      }
      prev = curr;
    }
  }
  const zcr = n > 1 ? crossings / (n - 1) : 0.0;
  const crestFactor = rms > 1e-12 ? peak / rms : 0.0;
  const sb = spec.subBandEnergyRatios || [0, 0, 0, 0, 0, 0];

  return {
    mean,
    rms_amplitude: rms,
    peak_amplitude: peak,
    std_deviation: stdDeviation,
    zero_crossing_rate: zcr,
    crest_factor: crestFactor,
    dominant_frequency_hz: spec.dominantFrequencyHz,
    spectral_centroid_hz: spec.spectralCentroidHz,
    spectral_bandwidth_hz: spec.spectralBandwidthHz,
    band_energy_low_ratio: spec.bandEnergyLowRatio,
    band_energy_mid_ratio: spec.bandEnergyMidRatio,
    band_energy_high_ratio: spec.bandEnergyHighRatio,
    subband_1_ratio: sb[0] ?? 0,
    subband_2_ratio: sb[1] ?? 0,
    subband_3_ratio: sb[2] ?? 0,
    subband_4_ratio: sb[3] ?? 0,
    subband_5_ratio: sb[4] ?? 0,
    subband_6_ratio: sb[5] ?? 0,
    spectral_flatness: spec.spectralFlatness,
    spectral_rolloff_hz: spec.spectralRolloffHz
  };
}

/**
 * Evaluates a trained JSON decision tree with exact path-based Saabas feature attributions.
 */
export class DecisionTreeEvaluator {
  constructor(modelJson) {
    this.modelName = modelJson.model_name || "DecisionTree";
    this.featureNames = Array.isArray(modelJson.feature_names) ? modelJson.feature_names : [];
    this.root = modelJson.tree;
    this._ensureProbabilities(this.root);
  }

  _ensureProbabilities(node) {
    if (!node || node.leaf || (!node.left && !node.right)) return;
    this._ensureProbabilities(node.left);
    this._ensureProbabilities(node.right);
    if (!node.probabilities || Object.keys(node.probabilities).length === 0) {
      const lw = node.left ? Math.max(1, node.left.samples || 1) : 0;
      const rw = node.right ? Math.max(1, node.right.samples || 1) : 0;
      const total = Math.max(1, lw + rw);
      const merged = {};
      if (node.left?.probabilities) {
        for (const [k, v] of Object.entries(node.left.probabilities)) {
          merged[k] = (merged[k] || 0) + v * (lw / total);
        }
      }
      if (node.right?.probabilities) {
        for (const [k, v] of Object.entries(node.right.probabilities)) {
          merged[k] = (merged[k] || 0) + v * (rw / total);
        }
      }
      node.probabilities = merged;
    }
  }

  predictWithExplanation(featuresMap, modelSource = "BROWSER_JS_PARITY") {
    const orderedNames = this.featureNames.length >= 18 ? ENHANCED_ML_FEATURE_NAMES : ML_FEATURE_NAMES;
    const vec = orderedNames.map((name) => Number(featuresMap[name] ?? 0));

    let cur = this.root;
    const steps = [];
    while (cur && !cur.leaf && cur.left && cur.right) {
      const idx = cur.feature_index;
      const fName = this.featureNames[idx] || orderedNames[idx] || cur.feature_name || `feature_${idx}`;
      const val = vec[idx] ?? 0;
      const next = val <= cur.threshold ? cur.left : cur.right;
      steps.push({ featureName: fName, value: val, parent: cur, child: next });
      cur = next;
    }

    const target = cur?.class || "UNKNOWN";
    const confidence = cur?.confidence ?? 1.0;
    const rawContribs = {};
    const valLookup = {};
    for (const st of steps) {
      const pParent = st.parent.probabilities?.[target] ?? 0;
      const pChild = st.child.probabilities?.[target] ?? 0;
      rawContribs[st.featureName] = (rawContribs[st.featureName] || 0) + (pChild - pParent);
      valLookup[st.featureName] = st.value;
    }

    const sorted = Object.entries(rawContribs).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1]));
    const featureContributions = {};
    const parts = [];
    for (const [k, v] of sorted) {
      featureContributions[k] = v;
      if (parts.length < 3 && Math.abs(v) >= 1e-4) {
        const sign = v >= 0 ? "+" : "";
        parts.push(`${k}=${Number(valLookup[k] ?? 0).toFixed(3)} (${sign}${v.toFixed(2)})`);
      }
    }

    const explanationSummary = parts.length
      ? `Key drivers for ${target}: ${parts.join(", ")}`
      : "Leaf decision depth 0 (prior class boundary)";

    return {
      label: target,
      confidence,
      modelName: this.modelName,
      modelSource,
      probabilities: cur?.probabilities || {},
      featureContributions,
      explanationSummary
    };
  }
}

/**
 * Safeguarded Adaptive Baseline Guard + M-of-N (3-of-5) temporal persistence filter
 * matching AnomalyDetector.java.
 */
export class SafeguardedAnomalyGuard {
  constructor(baselineWindowSize = 30, zScoreThreshold = 3.0) {
    this.baselineWindowSize = Math.max(5, baselineWindowSize);
    this.zScoreThreshold = zScoreThreshold;
    this.pipelines = {
      ACOUSTIC: this._emptyState(),
      SEISMIC: this._emptyState()
    };
  }

  _emptyState() {
    return {
      rmsWindow: [],
      peakWindow: [],
      freqWindow: [],
      flatnessWindow: [],
      subBandWindow: [],
      recentCandidateFlags: [],
      cleanStreak: 0,
      baselineFrozen: false,
      poisoningBlockedCount: 0,
      suppressedTransientCount: 0,
      lastCompositeScore: 0,
      episodes: []
    };
  }

  reset(pipelineType) {
    if (pipelineType) this.pipelines[pipelineType] = this._emptyState();
    else {
      this.pipelines.ACOUSTIC = this._emptyState();
      this.pipelines.SEISMIC = this._emptyState();
    }
  }

  evaluate(features18, pipelineType = "ACOUSTIC", nowMs = Date.now()) {
    const b = this.pipelines[pipelineType] || this.pipelines.ACOUSTIC;
    const clipLimit = pipelineType === "ACOUSTIC" ? 0.92 : 0.95;
    const rms = Number(features18.rms_amplitude ?? 0);
    const peak = Number(features18.peak_amplitude ?? 0);
    const crest = Number(features18.crest_factor ?? 0);
    const domFreq = Number(features18.dominant_frequency_hz ?? 0);
    const flatness = Number(features18.spectral_flatness ?? 0);

    const candidates = [];
    let compositeScore = 0;
    let criticalImmediate = false;

    if (peak >= clipLimit) {
      criticalImmediate = true;
      candidates.push({
        severity: "CRITICAL",
        anomalyType: "AMPLITUDE_SPIKE",
        severityScore: peak * 10,
        explanation: `Peak amplitude ${peak.toFixed(4)} reached saturation threshold ${clipLimit.toFixed(2)}`,
        timestampMillis: nowMs
      });
    } else if (crest > 7.5 && peak > 0.15) {
      candidates.push({
        severity: "MEDIUM",
        anomalyType: "SUDDEN_IMPULSE",
        severityScore: crest,
        explanation: `High crest factor ${crest.toFixed(2)} indicates sharp impulsive transient`,
        timestampMillis: nowMs
      });
    }

    if (b.rmsWindow.length >= 8) {
      const rmsStats = this._robustStats(b.rmsWindow, 0.004);
      const effectiveScale = Math.max(rmsStats.madScale, Math.max(rmsStats.median * 0.05, 1e-4));
      const zRms = (rms - rmsStats.median) / effectiveScale;
      const curLogBands = this._toLogBands(features18, rms);
      const subBandDist = this._subBandDist(b.subBandWindow, curLogBands);
      const flatStats = this._robustStats(b.flatnessWindow, 0.025);
      const zFlat = Math.abs(flatness - flatStats.median) / flatStats.madScale;

      compositeScore = 0.45 * Math.max(0, zRms) + 0.40 * subBandDist + 0.15 * zFlat;

      if (zRms > this.zScoreThreshold) {
        candidates.push({
          severity: zRms > 5.0 ? "CRITICAL" : "HIGH",
          anomalyType: "ENERGY_BURST",
          severityScore: zRms,
          explanation: `RMS ${rms.toFixed(4)} exceeded robust baseline median ${rmsStats.median.toFixed(4)} (Z=${zRms.toFixed(2)}, bandDist=${subBandDist.toFixed(2)})`,
          timestampMillis: nowMs
        });
      } else if (subBandDist > 2.75 && rms > 0.005) {
        candidates.push({
          severity: subBandDist > 4.2 ? "HIGH" : "MEDIUM",
          anomalyType: "SPECTRAL_SUBBAND_DRIFT",
          severityScore: subBandDist,
          explanation: `6-band log-spectral profile shifted from normal reference (standardized L2=${subBandDist.toFixed(2)}, flatness=${flatness.toFixed(3)})`,
          timestampMillis: nowMs
        });
      }
    }

    if (b.freqWindow.length >= 8 && rms > 0.02) {
      const minFreqScale = pipelineType === "ACOUSTIC" ? 120.0 : 2.0;
      const freqStats = this._robustStats(b.freqWindow, minFreqScale);
      const zFreq = Math.abs(domFreq - freqStats.median) / freqStats.madScale;
      compositeScore = Math.max(compositeScore, zFreq * 0.75);
      if (zFreq > this.zScoreThreshold + 0.5) {
        candidates.push({
          severity: "MEDIUM",
          anomalyType: "SPECTRAL_SHIFT",
          severityScore: zFreq,
          explanation: `Dominant frequency ${domFreq.toFixed(1)} Hz shifted from baseline median ${freqStats.median.toFixed(1)} Hz (Z=${zFreq.toFixed(2)})`,
          timestampMillis: nowMs
        });
      }
    }

    b.lastCompositeScore = compositeScore;
    const hasCandidate = candidates.length > 0;
    b.recentCandidateFlags.push(hasCandidate);
    if (b.recentCandidateFlags.length > 5) b.recentCandidateFlags.shift();
    const recentPositives = b.recentCandidateFlags.filter(Boolean).length;

    const emitted = [];
    if (criticalImmediate) {
      emitted.push(...candidates);
    } else if (hasCandidate) {
      if (b.rmsWindow.length < 8 || recentPositives >= 3) {
        emitted.push(...candidates);
      } else {
        b.suppressedTransientCount++;
      }
    }

    const safeToAdapt = !hasCandidate && peak < clipLimit * 0.9 && (b.rmsWindow.length < 8 || compositeScore < 2.25);
    if (safeToAdapt) {
      b.cleanStreak++;
      if (b.rmsWindow.length < 8 || b.cleanStreak >= 3) {
        b.baselineFrozen = false;
        this._pushBounded(b.rmsWindow, rms);
        this._pushBounded(b.peakWindow, peak);
        this._pushBounded(b.flatnessWindow, flatness);
        this._pushBounded(b.subBandWindow, this._toLogBands(features18, rms));
        if (rms > 0.01) this._pushBounded(b.freqWindow, domFreq);
      }
    } else {
      b.cleanStreak = 0;
      b.baselineFrozen = true;
      b.poisoningBlockedCount++;
    }

    for (const ev of emitted) {
      const prev = b.episodes[0];
      if (prev && prev.anomalyType === ev.anomalyType && (nowMs - prev.lastSeenMillis) <= 5000) {
        prev.frameCount += 1;
        prev.lastSeenMillis = nowMs;
        prev.peakScore = Math.max(prev.peakScore, ev.severityScore);
        prev.severity = this._maxSeverity(prev.severity, ev.severity);
        prev.explanation = ev.explanation;
      } else {
        b.episodes.unshift({
          severity: ev.severity,
          anomalyType: ev.anomalyType,
          frameCount: 1,
          peakScore: ev.severityScore,
          firstSeenMillis: nowMs,
          lastSeenMillis: nowMs,
          explanation: ev.explanation
        });
        if (b.episodes.length > 15) b.episodes.pop();
      }
    }

    return {
      emitted,
      episodes: b.episodes,
      diagnostics: {
        baselineFrames: b.rmsWindow.length,
        cleanStreak: b.cleanStreak,
        baselineFrozen: b.baselineFrozen,
        poisoningBlockedCount: b.poisoningBlockedCount,
        suppressedTransientCount: b.suppressedTransientCount,
        lastCompositeScore: b.lastCompositeScore
      }
    };
  }

  _pushBounded(arr, val) {
    arr.push(val);
    if (arr.length > this.baselineWindowSize) arr.shift();
  }

  _toLogBands(f18, rms) {
    const rmsSq = Math.max(rms * rms, 1e-10);
    return [1, 2, 3, 4, 5, 6].map((i) => {
      const r = Number(f18[`subband_${i}_ratio`] ?? 0);
      return Math.log10(Math.max(r, 1e-6) * rmsSq + 1e-10);
    });
  }

  _subBandDist(history, curLogBands) {
    if (!history.length) return 0;
    let sumSq = 0;
    for (let b = 0; b < 6; b++) {
      const vals = history.map((arr) => arr[b]);
      const med = median(vals);
      const madScale = Math.max(mad(vals, med) * 1.4826, 0.12);
      const z = (curLogBands[b] - med) / madScale;
      sumSq += z * z;
    }
    return Math.sqrt(sumSq / 6.0);
  }

  _robustStats(values, minScale) {
    if (!values.length) return { median: 0, madScale: minScale };
    const med = median(values);
    const madScale = Math.max(mad(values, med) * 1.4826, minScale);
    return { median: med, madScale };
  }

  _maxSeverity(a, b) {
    const rank = { LOW: 1, MEDIUM: 2, HIGH: 3, CRITICAL: 4 };
    return (rank[b] || 0) > (rank[a] || 0) ? b : a;
  }
}

export function median(arr) {
  const copy = [...arr].sort((a, b) => a - b);
  const mid = Math.floor(copy.length / 2);
  return copy.length % 2 === 0 ? 0.5 * (copy[mid - 1] + copy[mid]) : copy[mid];
}

export function mad(arr, med) {
  return median(arr.map((v) => Math.abs(v - med)));
}

/**
 * Summarizes rolling 10s/30s/60s frames and generates IntelligentInterpreter insights.
 */
export function summarizeWindow(records, windowSeconds, pipelineType, dataOrigin, activeEpisodesCount) {
  if (!records || records.length === 0) {
    return {
      windowSeconds,
      frameCount: 0,
      pipelineType,
      dataOrigin,
      meanRms: 0,
      maxRms: 0,
      minRms: 0,
      rmsStdDev: 0,
      meanPeak: 0,
      maxPeak: 0,
      meanDominantFreqHz: 0,
      dominantFreqStdDev: 0,
      meanSpectralCentroidHz: 0,
      lowBandEnergyRatio: 0,
      midBandEnergyRatio: 0,
      highBandEnergyRatio: 0,
      meanSpectralFlatness: 0,
      meanSpectralRolloffHz: 0,
      stabilityScore: 0,
      dominantLabel: "AWAITING_DATA",
      meanConfidence: 0,
      labelCounts: {},
      xaiTopDriversSummary: "",
      interpretationSummary: `No waveform frames captured in the current ${windowSeconds}s analysis window.`,
      whyItMatters: "Continuous signal statistics and Edge AI context require active ESP32 USB streaming or recorded dataset replay.",
      recommendation: "Click Connect ESP32 to stream live INMP441 hardware or explore Recorded Acoustic / Seismic datasets."
    };
  }

  const n = records.length;
  let sumRms = 0, maxRms = 0, minRms = Infinity;
  let sumPeak = 0, maxPeak = 0;
  let sumFreq = 0, sumCentroid = 0, sumFlat = 0, sumRolloff = 0;
  let sumLow = 0, sumMid = 0, sumHigh = 0;
  let sumConf = 0, confCount = 0;
  const labelCounts = {};
  const sumAbsContrib = {};
  const sumSignedContrib = {};
  let explainedCount = 0;

  for (const r of records) {
    const f = r.features18;
    const rms = Number(f.rms_amplitude ?? 0);
    const peak = Number(f.peak_amplitude ?? 0);
    sumRms += rms;
    if (rms > maxRms) maxRms = rms;
    if (rms < minRms) minRms = rms;
    sumPeak += peak;
    if (peak > maxPeak) maxPeak = peak;
    sumFreq += Number(f.dominant_frequency_hz ?? 0);
    sumCentroid += Number(f.spectral_centroid_hz ?? 0);
    sumFlat += Number(f.spectral_flatness ?? 0);
    sumRolloff += Number(f.spectral_rolloff_hz ?? 0);
    sumLow += Number(f.band_energy_low_ratio ?? 0);
    sumMid += Number(f.band_energy_mid_ratio ?? 0);
    sumHigh += Number(f.band_energy_high_ratio ?? 0);

    const cls = r.classification;
    if (cls?.label) {
      labelCounts[cls.label] = (labelCounts[cls.label] || 0) + 1;
      if (cls.confidence != null) {
        sumConf += cls.confidence;
        confCount++;
      }
      const contribs = cls.featureContributions || {};
      const entries = Object.entries(contribs);
      if (entries.length > 0) {
        explainedCount++;
        for (const [k, v] of entries) {
          sumAbsContrib[k] = (sumAbsContrib[k] || 0) + Math.abs(v);
          sumSignedContrib[k] = (sumSignedContrib[k] || 0) + v;
        }
      }
    }
  }

  const meanRms = sumRms / n;
  const meanPeak = sumPeak / n;
  const meanFreq = sumFreq / n;
  const meanCentroid = sumCentroid / n;
  const meanFlatness = sumFlat / n;
  const meanRolloff = sumRolloff / n;
  const meanLow = sumLow / n;
  const meanMid = sumMid / n;
  const meanHigh = sumHigh / n;
  const meanConf = confCount > 0 ? sumConf / confCount : 0;

  let rmsSqDiff = 0, freqSqDiff = 0;
  for (const r of records) {
    rmsSqDiff += (Number(r.features18.rms_amplitude ?? 0) - meanRms) ** 2;
    freqSqDiff += (Number(r.features18.dominant_frequency_hz ?? 0) - meanFreq) ** 2;
  }
  const rmsStdDev = n > 1 ? Math.sqrt(rmsSqDiff / n) : 0;
  const dominantFreqStdDev = n > 1 ? Math.sqrt(freqSqDiff / n) : 0;
  const rmsCv = meanRms > 1e-6 ? Math.min(2.0, rmsStdDev / meanRms) : 0;
  const freqCv = meanFreq > 1e-3 ? Math.min(2.0, dominantFreqStdDev / meanFreq) : 0;
  const stabilityScore = Math.max(0, Math.min(100, 100.0 * Math.exp(-(0.65 * rmsCv + 0.35 * freqCv))));

  let dominantLabel = "UNKNOWN";
  let domCount = -1;
  for (const [lbl, cnt] of Object.entries(labelCounts)) {
    if (cnt > domCount) {
      domCount = cnt;
      dominantLabel = lbl;
    }
  }

  let xaiTopDriversSummary = "";
  if (explainedCount > 0) {
    const ranked = Object.entries(sumAbsContrib).sort((a, b) => b[1] - a[1]).slice(0, 3);
    xaiTopDriversSummary = ranked.map(([k]) => {
      const avg = (sumSignedContrib[k] || 0) / explainedCount;
      return `${k} (${avg >= 0 ? "+" : ""}${avg.toFixed(3)})`;
    }).join(", ");
  }

  const summaryDraft = {
    windowSeconds,
    frameCount: n,
    pipelineType,
    dataOrigin,
    meanRms,
    maxRms,
    minRms: minRms === Infinity ? 0 : minRms,
    rmsStdDev,
    meanPeak,
    maxPeak,
    meanDominantFreqHz: meanFreq,
    dominantFreqStdDev,
    meanSpectralCentroidHz: meanCentroid,
    lowBandEnergyRatio: meanLow,
    midBandEnergyRatio: meanMid,
    highBandEnergyRatio: meanHigh,
    meanSpectralFlatness: meanFlatness,
    meanSpectralRolloffHz: meanRolloff,
    stabilityScore,
    dominantLabel,
    meanConfidence: meanConf,
    labelCounts,
    xaiTopDriversSummary
  };

  const interp = interpretWindow(summaryDraft, activeEpisodesCount);
  return {
    ...summaryDraft,
    interpretationSummary: interp.whatWasDetected,
    whyItMatters: interp.whyItMatters,
    recommendation: interp.recommendation
  };
}

export function interpretWindow(s, anomalyEpisodes) {
  const originDesc = s.dataOrigin === "LIVE_HARDWARE"
    ? "live ESP32+INMP441 Web Serial acquisition"
    : `offline recorded ${s.pipelineType === "SEISMIC" ? "EarthScope seismic dataset" : "ESC-50 / MIMII acoustic dataset"}`;

  const domBand = s.lowBandEnergyRatio >= s.midBandEnergyRatio && s.lowBandEnergyRatio >= s.highBandEnergyRatio
    ? "low frequencies (<500 Hz acoustic / <5 Hz seismic)"
    : (s.midBandEnergyRatio >= s.highBandEnergyRatio ? "mid-band frequencies" : "high frequencies");
  const ampTier = s.maxPeak >= 0.90
    ? "near full-scale clipping"
    : (s.meanRms >= 0.20 ? "elevated signal energy" : (s.meanRms >= 0.04 ? "moderate steady signal energy" : "low-amplitude / quiet signal energy"));
  const stabTier = s.stabilityScore >= 75.0
    ? "HIGH stability"
    : (s.stabilityScore >= 45.0 ? "MODERATE stability" : "LOW stability / transient variability");
  const xaiClause = s.xaiTopDriversSummary ? ` Explainable AI top drivers: ${s.xaiTopDriversSummary}.` : "";

  const whatWasDetected =
    `Over the ${s.windowSeconds}s window (${s.frameCount} frames) from ${originDesc}, Edge AI/ML predominantly classified '${s.dominantLabel}' (mean confidence ${(s.meanConfidence * 100).toFixed(1)}%). ` +
    `Mean RMS amplitude is ${s.meanRms.toFixed(4)} (max peak ${s.maxPeak.toFixed(4)}, ${ampTier}), dominant frequency averages ${s.meanDominantFreqHz.toFixed(1)} Hz, ` +
    `spectral flatness=${s.meanSpectralFlatness.toFixed(3)}, rolloff=${Math.round(s.meanSpectralRolloffHz)} Hz, energy centers in ${domBand} ` +
    `(low ${(s.lowBandEnergyRatio * 100).toFixed(0)}% / mid ${(s.midBandEnergyRatio * 100).toFixed(0)}% / high ${(s.highBandEnergyRatio * 100).toFixed(0)}%), ` +
    `with ${stabTier} (score ${s.stabilityScore.toFixed(1)}/100).${xaiClause}`;

  let whyItMatters;
  if (s.maxPeak >= 0.90) {
    whyItMatters = `Peak normalized amplitude reached near-clipping levels (${s.maxPeak.toFixed(4)}), which can distort FFT harmonic ratios and saturate INMP441 headroom.`;
  } else if (anomalyEpisodes > 0) {
    whyItMatters = `${anomalyEpisodes} aggregated anomaly episode(s) occurred in the recent stream, indicating measurable shifts relative to the rolling 30-frame baseline (not a confirmed mechanical fault without physical inspection).`;
  } else if (s.lowBandEnergyRatio >= 0.70) {
    whyItMatters = `${(s.lowBandEnergyRatio * 100).toFixed(0)}% of spectral energy is concentrated in the low-frequency band (typical of continuous hum, room airflow, or steady oscillation).`;
  } else if (s.highBandEnergyRatio >= 0.45) {
    whyItMatters = `Elevated high-frequency energy (${(s.highBandEnergyRatio * 100).toFixed(0)}%) points to broadband airflow/friction/impulsive acoustic content rather than pure low-frequency hum.`;
  } else {
    whyItMatters = `Amplitude and spectral centroid (${s.meanSpectralCentroidHz.toFixed(1)} Hz) remained bounded within normal relative variation (RMS std ${s.rmsStdDev.toFixed(4)}).`;
  }

  let recommendation;
  if (s.maxPeak >= 0.90) {
    recommendation = "Increase microphone distance or reduce acoustic gain at the source to prevent clipping, then re-verify spectral balance.";
  } else if (anomalyEpisodes >= 3 || s.stabilityScore < 45.0) {
    recommendation = "Inspect physical acoustic surroundings and record a normal-state baseline profile to quantify sustained deviation over a 30s-60s window.";
  } else if (s.dataOrigin === "RECORDED_DATASET") {
    recommendation = "Recorded dataset demonstration active; click Connect ESP32 (Web Serial USB) on desktop Chrome/Edge to stream live INMP441 measurements.";
  } else {
    recommendation = "Signal behaves steadily over normalized uncalibrated units; record a reference baseline when operating in normal steady state for ongoing drift checks.";
  }

  return { whatWasDetected, whyItMatters, recommendation };
}

export function createBaselineProfile(profileName, summary, sourceName) {
  return {
    profileId: `BASE-${Math.random().toString(16).slice(2, 10).toUpperCase()}`,
    profileName: (profileName || "").trim() || "Normal_Baseline",
    pipelineType: summary.pipelineType,
    sourceLabel: sourceName || "--",
    recordedAtMillis: Date.now(),
    frameCount: summary.frameCount,
    meanRms: summary.meanRms,
    rmsStdDev: summary.rmsStdDev,
    meanPeak: summary.meanPeak,
    meanDomFreqHz: summary.meanDominantFreqHz,
    meanCentroidHz: summary.meanSpectralCentroidHz,
    lowBandRatio: summary.lowBandEnergyRatio,
    midBandRatio: summary.midBandEnergyRatio,
    highBandRatio: summary.highBandEnergyRatio,
    stabilityScore: summary.stabilityScore,
    dominantLabel: summary.dominantLabel
  };
}

export function compareBaseline(baseline, current) {
  if (!baseline || !current || current.frameCount === 0) return null;
  const pct = (cur, ref, floor) => ((cur - ref) / Math.max(floor, Math.abs(ref))) * 100.0;
  const rmsPct = pct(current.meanRms, baseline.meanRms, 1e-4);
  const peakPct = pct(current.meanPeak, baseline.meanPeak, 1e-4);
  const freqPct = pct(current.meanDominantFreqHz, baseline.meanDomFreqHz, 1.0);
  const centroidPct = pct(current.meanSpectralCentroidHz, baseline.meanCentroidHz, 10.0);
  const lowDeltaPct = (current.lowBandEnergyRatio - baseline.lowBandRatio) * 100.0;
  const highDeltaPct = (current.highBandEnergyRatio - baseline.highBandRatio) * 100.0;
  const stabilityDelta = current.stabilityScore - baseline.stabilityScore;

  const shiftScore =
    0.40 * Math.abs(rmsPct) +
    0.25 * Math.abs(freqPct) +
    0.20 * Math.abs(centroidPct) +
    0.15 * (Math.abs(lowDeltaPct) + Math.abs(highDeltaPct));

  let shiftLevel = "NORMAL";
  let patternChanged = false;
  if (shiftScore >= 45.0 || Math.abs(rmsPct) >= 60.0 || Math.abs(freqPct) >= 40.0) {
    shiftLevel = "SIGNIFICANT_SHIFT";
    patternChanged = true;
  } else if (shiftScore >= 20.0 || Math.abs(rmsPct) >= 25.0 || Math.abs(freqPct) >= 20.0) {
    shiftLevel = "MODERATE_SHIFT";
    patternChanged = true;
  }

  const fmtSign = (v, d = 1) => `${v >= 0 ? "+" : ""}${v.toFixed(d)}`;
  const summary =
    `${shiftLevel} vs '${baseline.profileName}' (${current.windowSeconds}s window): ` +
    `RMS ${fmtSign(rmsPct)}% (${current.meanRms.toFixed(4)} vs ${baseline.meanRms.toFixed(4)}), ` +
    `Peak ${fmtSign(peakPct)}%, DomFreq ${fmtSign(freqPct)}% (${current.meanDominantFreqHz.toFixed(1)} vs ${baseline.meanDomFreqHz.toFixed(1)} Hz), ` +
    `Centroid ${fmtSign(centroidPct)}%, Stability ${fmtSign(stabilityDelta)} pts.`;

  return {
    profileId: baseline.profileId,
    profileName: baseline.profileName,
    windowSeconds: current.windowSeconds,
    rmsDeviationPct: rmsPct,
    peakDeviationPct: peakPct,
    domFreqDeviationPct: freqPct,
    centroidDeviationPct: centroidPct,
    lowDeltaPct,
    highDeltaPct,
    stabilityDelta,
    overallShiftScore: shiftScore,
    patternChanged,
    shiftLevel,
    summary
  };
}

export function generateAnalysisReport({ sessionId, sourceName, generationMode, summary, anomalies = [], baselineComparison = null }) {
  const findings = [];
  if (!summary || summary.frameCount === 0) {
    findings.push("No frames processed inside the requested analysis window.");
  } else {
    findings.push(`Window Metrics (${summary.windowSeconds}s, ${summary.frameCount} frames, Origin=${summary.dataOrigin}): Mean RMS=${summary.meanRms.toFixed(4)} (range ${summary.minRms.toFixed(4)}–${summary.maxRms.toFixed(4)}), Max Peak=${summary.maxPeak.toFixed(4)}.`);
    findings.push(`Spectral Profile: Mean Dominant Freq=${summary.meanDominantFreqHz.toFixed(1)} Hz (std ${summary.dominantFreqStdDev.toFixed(1)} Hz), Centroid=${summary.meanSpectralCentroidHz.toFixed(1)} Hz, Flatness=${summary.meanSpectralFlatness.toFixed(3)}, Rolloff85=${summary.meanSpectralRolloffHz.toFixed(1)} Hz, Bands Low=${(summary.lowBandEnergyRatio * 100).toFixed(1)}% / Mid=${(summary.midBandEnergyRatio * 100).toFixed(1)}% / High=${(summary.highBandEnergyRatio * 100).toFixed(1)}%.`);
    if (summary.xaiTopDriversSummary) {
      findings.push(`Explainable AI Drivers (Saabas Tree Path Attribution): ${summary.xaiTopDriversSummary}.`);
    }
    findings.push(`Classification & Stability: Dominant class '${summary.dominantLabel}' (mean confidence ${(summary.meanConfidence * 100).toFixed(1)}%), Signal Stability Score=${summary.stabilityScore.toFixed(1)}/100, Label distribution=${JSON.stringify(summary.labelCounts)}.`);
    findings.push(`Anomaly Episodes: ${anomalies.length} aggregated episode(s) observed.`);
    if (baselineComparison) {
      findings.push(`Baseline Comparison vs '${baselineComparison.profileName}': Shift=${baselineComparison.shiftLevel} (RMS ${baselineComparison.rmsDeviationPct >= 0 ? "+" : ""}${baselineComparison.rmsDeviationPct.toFixed(1)}%, Peak ${baselineComparison.peakDeviationPct >= 0 ? "+" : ""}${baselineComparison.peakDeviationPct.toFixed(1)}%, DomFreq ${baselineComparison.domFreqDeviationPct >= 0 ? "+" : ""}${baselineComparison.domFreqDeviationPct.toFixed(1)}%).`);
    } else {
      findings.push("Baseline Comparison: No active reference baseline selected.");
    }
  }

  const conclusions = [];
  if (summary && summary.frameCount > 0) {
    conclusions.push(summary.interpretationSummary);
    conclusions.push(summary.whyItMatters);
    if (baselineComparison) {
      conclusions.push(
        baselineComparison.patternChanged
          ? `Observed measurements show a ${baselineComparison.shiftLevel} deviation compared to baseline '${baselineComparison.profileName}'.`
          : `Observed characteristics remain broadly consistent with saved baseline '${baselineComparison.profileName}'.`
      );
    }
    if (anomalies.length > 0) {
      const top = anomalies[0];
      conclusions.push(`Most prominent anomaly episode: ${top.anomalyType} (${top.severity}, ${top.frameCount} frames, peak score ${Number(top.peakScore).toFixed(2)}).`);
    }
  } else {
    conclusions.push("Insufficient signal samples for automated conclusions.");
  }

  const recommendations = [];
  if (summary && summary.frameCount > 0) {
    recommendations.push(summary.recommendation);
    if (!baselineComparison) {
      recommendations.push("Record a reference baseline during confirmed normal operating conditions to enable percentage-deviation monitoring.");
    } else if (baselineComparison.patternChanged) {
      recommendations.push(`Verify sensor mounting position, ambient interference, and operating load before concluding drift from baseline '${baselineComparison.profileName}'.`);
    }
  } else {
    recommendations.push("Connect ESP32 via Web Serial or replay a recorded dataset before generating conclusions.");
  }

  const report = {
    reportId: `RPT-${Math.random().toString(16).slice(2, 10).toUpperCase()}`,
    sessionId,
    generatedAtMillis: Date.now(),
    generationMode,
    windowSeconds: summary?.windowSeconds ?? 30,
    pipelineType: summary?.pipelineType ?? "ACOUSTIC",
    dataOrigin: summary?.dataOrigin ?? "RECORDED_DATASET",
    sourceName,
    windowSummary: summary,
    aggregatedAnomalies: anomalies,
    baselineComparison,
    findings,
    conclusions,
    recommendations,
    scientificDisclaimer: SCIENTIFIC_DISCLAIMER
  };

  return {
    report,
    txt: formatReportTxt(report),
    csv: formatReportCsv(report)
  };
}

export function formatReportTxt(r) {
  const s = r.windowSummary;
  const lines = [
    "====================================================================",
    "FeatureIQ Waveform & Edge AI Analysis Report",
    "====================================================================",
    `Report ID       : ${r.reportId}`,
    `Generated At    : ${new Date(r.generatedAtMillis).toISOString()}`,
    `Mode / Origin   : ${r.generationMode} | ${r.pipelineType} | ${r.dataOrigin}`,
    `Session / Src   : ${r.sessionId} | ${r.sourceName}`,
    `Analysis Window : ${r.windowSeconds} seconds`,
    ""
  ];
  if (s) {
    lines.push(
      "--- SIGNAL & CLASSIFICATION SUMMARY ---",
      `Frames Analyzed : ${s.frameCount}`,
      `RMS Amplitude   : mean=${s.meanRms.toFixed(4)}, min=${s.minRms.toFixed(4)}, max=${s.maxRms.toFixed(4)}, std=${s.rmsStdDev.toFixed(4)}`,
      `Peak Amplitude  : mean=${s.meanPeak.toFixed(4)}, max=${s.maxPeak.toFixed(4)}`,
      `Dominant Freq   : mean=${s.meanDominantFreqHz.toFixed(1)} Hz (std ${s.dominantFreqStdDev.toFixed(1)} Hz), Centroid=${s.meanSpectralCentroidHz.toFixed(1)} Hz`,
      `Band Ratios     : Low=${(s.lowBandEnergyRatio * 100).toFixed(1)}%, Mid=${(s.midBandEnergyRatio * 100).toFixed(1)}%, High=${(s.highBandEnergyRatio * 100).toFixed(1)}% | Flatness=${s.meanSpectralFlatness.toFixed(3)} | Rolloff85=${Math.round(s.meanSpectralRolloffHz)} Hz`,
      `Stability Score : ${s.stabilityScore.toFixed(1)} / 100.0`,
      `Dominant Class  : ${s.dominantLabel} (mean conf ${(s.meanConfidence * 100).toFixed(1)}%) | Counts: ${JSON.stringify(s.labelCounts)}`
    );
    if (s.xaiTopDriversSummary) lines.push(`XAI Drivers     : ${s.xaiTopDriversSummary}`);
    lines.push("");
  }
  if (r.baselineComparison) {
    lines.push("--- BASELINE COMPARISON ---", r.baselineComparison.summary, "");
  }
  lines.push(`--- AGGREGATED ANOMALY EPISODES (${r.aggregatedAnomalies.length}) ---`);
  if (!r.aggregatedAnomalies.length) lines.push("None observed.");
  else {
    for (const ev of r.aggregatedAnomalies) {
      lines.push(` * [${ev.severity}] ${new Date(ev.firstSeenMillis).toISOString()} - ${ev.explanation}`);
    }
  }
  lines.push("");
  for (const [title, arr] of [["FINDINGS", r.findings], ["CONCLUSIONS", r.conclusions], ["RECOMMENDATIONS", r.recommendations]]) {
    lines.push(`--- ${title} ---`);
    for (const item of arr) lines.push(` - ${item}`);
    lines.push("");
  }
  lines.push("--- SCIENTIFIC SCOPE & LIMITATIONS ---", r.scientificDisclaimer);
  return lines.join("\n");
}

export function formatReportCsv(r) {
  const esc = (v) => `"${String(v ?? "").replace(/"/g, '""')}"`;
  const row = (sec, k, v, d) => [sec, k, v, d].map(esc).join(",");
  const rows = [
    "section,key,value,details",
    row("metadata", "report_id", r.reportId, r.generationMode),
    row("metadata", "session_id", r.sessionId, r.sourceName),
    row("metadata", "pipeline_type", r.pipelineType, r.dataOrigin),
    row("metadata", "window_seconds", r.windowSeconds, "")
  ];
  const s = r.windowSummary;
  if (s) {
    rows.push(
      row("metrics", "frame_count", s.frameCount, ""),
      row("metrics", "mean_rms", s.meanRms.toFixed(4), "normalized"),
      row("metrics", "max_rms", s.maxRms.toFixed(4), "normalized"),
      row("metrics", "max_peak", s.maxPeak.toFixed(4), "normalized"),
      row("metrics", "mean_dominant_freq_hz", s.meanDominantFreqHz.toFixed(2), "Hz"),
      row("metrics", "mean_spectral_centroid_hz", s.meanSpectralCentroidHz.toFixed(2), "Hz"),
      row("metrics", "mean_spectral_flatness", s.meanSpectralFlatness.toFixed(4), "Wiener entropy"),
      row("metrics", "mean_spectral_rolloff_hz", s.meanSpectralRolloffHz.toFixed(2), "Hz"),
      row("metrics", "stability_score", s.stabilityScore.toFixed(2), "0-100"),
      row("metrics", "dominant_label", s.dominantLabel, `conf=${s.meanConfidence.toFixed(3)}`)
    );
    if (s.xaiTopDriversSummary) rows.push(row("metrics", "xai_top_drivers", s.xaiTopDriversSummary, "Saabas path attribution"));
  }
  if (r.baselineComparison) {
    const bc = r.baselineComparison;
    rows.push(row("baseline", bc.profileName, bc.shiftLevel, `rms=${bc.rmsDeviationPct.toFixed(1)}% freq=${bc.domFreqDeviationPct.toFixed(1)}%`));
  }
  for (const ev of r.aggregatedAnomalies) {
    rows.push(row("anomaly", ev.anomalyType, ev.severity, ev.explanation));
  }
  r.findings.forEach((f, i) => rows.push(row("finding", `F${i + 1}`, "", f)));
  r.conclusions.forEach((c, i) => rows.push(row("conclusion", `C${i + 1}`, "", c)));
  r.recommendations.forEach((rec, i) => rows.push(row("recommendation", `R${i + 1}`, "", rec)));
  rows.push(row("disclaimer", "scientific_note", "", r.scientificDisclaimer));
  return rows.join("\n");
}
