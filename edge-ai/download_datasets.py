"""
Downloads manageable, legitimate public datasets for FeatureIQ's two independent pipelines:
1. Acoustic Pipeline: ESC-50 subset (karolpiczak/ESC-50, CC BY-NC 3.0) resampled to 16 kHz mono WAV.
2. Seismic Pipeline: EarthScope/IRIS FDSN real 100 Hz HHZ station traces (Public Domain) around
   USGS-cataloged seismic events and quiet background windows.
"""

import csv
import io
import json
import os
import urllib.request
from pathlib import Path

import numpy as np
from obspy import read as obspy_read
from scipy.io import wavfile
from scipy.signal import resample_poly

ROOT = Path(__file__).resolve().parent.parent
ACOUSTIC_DIR = ROOT / "datasets" / "acoustic"
SEISMIC_DIR = ROOT / "datasets" / "seismic"

ESC50_CSV_URL = "https://raw.githubusercontent.com/karolpiczak/ESC-50/master/meta/esc50.csv"
ESC50_AUDIO_BASE = "https://raw.githubusercontent.com/karolpiczak/ESC-50/master/audio/"

# 4 distinct acoustic classes matching real microphone monitoring scenarios
ESC50_CATEGORY_MAP = {
    "clapping": "IMPULSIVE_EVENT",
    "engine": "MACHINERY_HUM",
    "siren": "TONAL_ALARM",
    "rain": "AMBIENT_NOISE",
}

TARGET_ACOUSTIC_SR = 16000

# Real USGS-cataloged earthquake & background windows from EarthScope FDSN (100 Hz HHZ)
SEISMIC_QUERIES = [
    # Quiet background windows (pre-event / non-seismic windows on 100 Hz HHZ stations)
    {"id": "quiet_anmo_1", "net": "IU", "sta": "ANMO", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T02:00:00", "end": "2024-01-01T02:04:00", "label": "QUIET_BACKGROUND", "split": "train"},
    {"id": "quiet_hrv_1", "net": "IU", "sta": "HRV", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T03:00:00", "end": "2024-01-01T03:04:00", "label": "QUIET_BACKGROUND", "split": "train"},
    {"id": "quiet_majo_1", "net": "IU", "sta": "MAJO", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T05:00:00", "end": "2024-01-01T05:04:00", "label": "QUIET_BACKGROUND", "split": "train"},
    {"id": "quiet_cor_1", "net": "IU", "sta": "COR", "loc": "00", "cha": "HHZ",
     "start": "2024-04-02T19:00:00", "end": "2024-04-02T19:04:00", "label": "QUIET_BACKGROUND", "split": "test"},
    {"id": "quiet_anmo_2", "net": "IU", "sta": "ANMO", "loc": "00", "cha": "HHZ",
     "start": "2024-04-02T20:00:00", "end": "2024-04-02T20:04:00", "label": "QUIET_BACKGROUND", "split": "test"},

    # Body-wave (P/S) arrival windows (Noto M7.5 2024-01-01 07:10:09 UTC & Hualien M7.4 2024-04-02 23:58:12 UTC)
    {"id": "eq_majo_noto_body", "net": "IU", "sta": "MAJO", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:10:00", "end": "2024-01-01T07:11:20", "label": "SEISMIC_BODY_ARRIVAL", "split": "train"},
    {"id": "eq_cor_noto_body", "net": "IU", "sta": "COR", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:20:30", "end": "2024-01-01T07:24:00", "label": "SEISMIC_BODY_ARRIVAL", "split": "train"},
    {"id": "eq_hrv_noto_body", "net": "IU", "sta": "HRV", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:23:00", "end": "2024-01-01T07:27:00", "label": "SEISMIC_BODY_ARRIVAL", "split": "test"},
    {"id": "eq_anmo_hualien_body", "net": "IU", "sta": "ANMO", "loc": "00", "cha": "HHZ",
     "start": "2024-04-03T00:11:30", "end": "2024-04-03T00:15:30", "label": "SEISMIC_BODY_ARRIVAL", "split": "test"},

    # Strong surface-wave / coda windows
    {"id": "eq_majo_noto_surface", "net": "IU", "sta": "MAJO", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:11:30", "end": "2024-01-01T07:15:30", "label": "SURFACE_WAVE_CODA", "split": "train"},
    {"id": "eq_cor_noto_surface", "net": "IU", "sta": "COR", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:35:00", "end": "2024-01-01T07:42:00", "label": "SURFACE_WAVE_CODA", "split": "train"},
    {"id": "eq_anmo_noto_surface", "net": "IU", "sta": "ANMO", "loc": "00", "cha": "HHZ",
     "start": "2024-01-01T07:40:00", "end": "2024-01-01T07:46:00", "label": "SURFACE_WAVE_CODA", "split": "test"},
    {"id": "eq_hrv_hualien_surface", "net": "IU", "sta": "HRV", "loc": "00", "cha": "HHZ",
     "start": "2024-04-03T00:38:00", "end": "2024-04-03T00:45:00", "label": "SURFACE_WAVE_CODA", "split": "test"},
]


def download_acoustic_esc50() -> dict:
    ACOUSTIC_DIR.mkdir(parents=True, exist_ok=True)
    replay_dir = ACOUSTIC_DIR / "replay"
    replay_dir.mkdir(parents=True, exist_ok=True)

    meta_path = ACOUSTIC_DIR / "esc50_subset_metadata.csv"
    with urllib.request.urlopen(ESC50_CSV_URL, timeout=30) as resp:
        csv_text = resp.read().decode("utf-8")

    rows = list(csv.DictReader(io.StringIO(csv_text)))
    selected = [r for r in rows if r["category"] in ESC50_CATEGORY_MAP]

    # Cap to 20 clips per category (4 per fold x 5 folds = 20 clips/class, 80 total) for fast reliable download
    by_cat_fold = {}
    capped = []
    for r in selected:
        key = (r["category"], r["fold"])
        cnt = by_cat_fold.get(key, 0)
        if cnt < 4:
            by_cat_fold[key] = cnt + 1
            capped.append(r)

    manifest = []
    for r in capped:
        fname = r["filename"]
        cat = r["category"]
        label = ESC50_CATEGORY_MAP[cat]
        fold = int(r["fold"])
        split = "train" if fold <= 3 else "test"
        out_wav = ACOUSTIC_DIR / f"{label}__{fname}"

        if not out_wav.exists():
            url = ESC50_AUDIO_BASE + fname
            with urllib.request.urlopen(url, timeout=30) as audio_resp:
                raw_bytes = audio_resp.read()
            sr, data = wavfile.read(io.BytesIO(raw_bytes))
            if data.ndim > 1:
                data = np.mean(data, axis=1)
            data = data.astype(np.float64)
            max_abs = np.max(np.abs(data))
            if max_abs > 0:
                if data.dtype == np.int16 or max_abs > 1.5:
                    data = data / 32768.0
            # Resample 44100 -> 16000 using rational factor (160 / 441)
            if sr != TARGET_ACOUSTIC_SR:
                data = resample_poly(data, 160, 441)
            pcm16 = np.clip(data * 32767.0, -32768, 32767).astype(np.int16)
            wavfile.write(out_wav, TARGET_ACOUSTIC_SR, pcm16)

        manifest.append({
            "filename": out_wav.name,
            "esc50_source": fname,
            "esc50_category": cat,
            "label": label,
            "fold": fold,
            "split": split,
            "sample_rate_hz": TARGET_ACOUSTIC_SR,
        })

    # Copy one test-split clip per class into datasets/acoustic/replay/ for Java dashboard replay
    copied_labels = set()
    for item in manifest:
        if item["split"] == "test" and item["label"] not in copied_labels:
            src = ACOUSTIC_DIR / item["filename"]
            dst = replay_dir / item["filename"]
            dst.write_bytes(src.read_bytes())
            copied_labels.add(item["label"])

    with open(meta_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(manifest[0].keys()))
        writer.writeheader()
        writer.writerows(manifest)

    return {"clips_downloaded": len(manifest), "classes": sorted(set(m["label"] for m in manifest))}


def download_seismic_earthscope() -> dict:
    SEISMIC_DIR.mkdir(parents=True, exist_ok=True)
    replay_dir = SEISMIC_DIR / "replay"
    replay_dir.mkdir(parents=True, exist_ok=True)

    manifest = []
    for q in SEISMIC_QUERIES:
        out_csv = SEISMIC_DIR / f"{q['id']}.csv"
        if not out_csv.exists():
            url = (
                "https://service.earthscope.org/fdsnws/dataselect/1/query"
                f"?net={q['net']}&sta={q['sta']}&loc={q['loc']}&cha={q['cha']}"
                f"&starttime={q['start']}&endtime={q['end']}"
            )
            try:
                with urllib.request.urlopen(url, timeout=45) as resp:
                    raw_mseed = resp.read()
                st = obspy_read(io.BytesIO(raw_mseed))
                st.merge(method=1, fill_value="interpolate")
                tr = st[0]
                sr = float(tr.stats.sampling_rate)
                # Detrend & normalize per-trace robustly to preserve relative wave packet dynamics
                data = tr.data.astype(np.float64)
                data = data - np.mean(data)
                scale = np.percentile(np.abs(data), 99.5)
                if scale < 1e-12:
                    scale = np.max(np.abs(data)) + 1e-12
                norm = np.clip(data / (scale * 1.25), -1.0, 1.0)
                with open(out_csv, "w", encoding="utf-8") as f:
                    f.write(f"# source=EarthScope_FDSN\n")
                    f.write(f"# station={q['net']}.{q['sta']}.{q['loc']}.{q['cha']}\n")
                    f.write(f"# starttime={q['start']}\n")
                    f.write(f"# sample_rate_hz={sr}\n")
                    f.write(f"# label={q['label']}\n")
                    f.write("sample_index,amplitude\n")
                    for idx, val in enumerate(norm):
                        f.write(f"{idx},{val:.6f}\n")
            except Exception as exc:
                print(f"[WARN] Seismic query {q['id']} skipped: {exc}")
                continue

        # Read sample_rate from header
        sr = 100.0
        with open(out_csv, "r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("# sample_rate_hz="):
                    sr = float(line.split("=", 1)[1].strip())
                    break

        manifest.append({
            "filename": out_csv.name,
            "station": f"{q['net']}.{q['sta']}.{q['loc']}.{q['cha']}",
            "starttime": q["start"],
            "endtime": q["end"],
            "label": q["label"],
            "split": q["split"],
            "sample_rate_hz": sr,
        })

    # Copy test-split traces into datasets/seismic/replay/ for Java dashboard replay
    for item in manifest:
        if item["split"] == "test":
            src = SEISMIC_DIR / item["filename"]
            dst = replay_dir / item["filename"]
            dst.write_bytes(src.read_bytes())

    meta_path = SEISMIC_DIR / "seismic_manifest.csv"
    with open(meta_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(manifest[0].keys()))
        writer.writeheader()
        writer.writerows(manifest)

    return {"traces_downloaded": len(manifest), "classes": sorted(set(m["label"] for m in manifest))}


if __name__ == "__main__":
    print("Downloading ESC-50 acoustic subset (16 kHz)...")
    ac_info = download_acoustic_esc50()
    print("Acoustic:", json.dumps(ac_info))
    print("Downloading EarthScope FDSN seismic traces (100 Hz)...")
    se_info = download_seismic_earthscope()
    print("Seismic:", json.dumps(se_info))
