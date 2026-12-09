"""
Downloads a genuine, strictly leakage-free benchmark subset of the official MIMII 0 dB
Industrial Machinery Acoustic Dataset (Purohit et al., DCASE 2019, Zenodo 3384388)
via HTTP Range ZIP Central Directory parsing.

Downloads only selected 16 kHz WAV entries across all 4 machine types (fan, pump, slider, valve),
storing single-channel (channel 0) mono 16 kHz WAVs so total disk footprint stays compact (~38 MB)
with disjoint machine-ID/recording train vs test splits (normal-only train, normal + abnormal test).
"""

import csv
import io
import os
import struct
import subprocess
import urllib.request
import zipfile
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Dict, List, Tuple

import numpy as np
from scipy.io import wavfile

ROOT = Path(__file__).resolve().parent.parent
MIMII_DIR = ROOT / "datasets" / "mimii"

ZENODO_BASE = "https://zenodo.org/records/3384388/files"
MACHINES = ["fan", "pump", "slider", "valve"]

# Disjoint machine-ID evaluation protocol (zero file/ID leakage for normal baseline calibration)
TRAIN_NORMAL_IDS = {"id_00", "id_02"}
TEST_NORMAL_IDS = {"id_04", "id_06"}
TRAIN_NORMAL_PER_MACHINE = 6
TEST_NORMAL_PER_MACHINE = 4
TEST_ABNORMAL_PER_MACHINE = 6


def _curl_range(url: str, start: int, end: int) -> bytes:
    return subprocess.check_output(
        ["curl", "-4", "-sL", "-m", "60", "--retry", "3", "-r", f"{start}-{end}", url]
    )


def _get_final_url_and_size(url: str) -> Tuple[str, int]:
    out = subprocess.check_output(
        ["curl", "-4", "-sL", "-m", "30", "--retry", "3", "-r", "0-0", "-D", "-", "-o", "/dev/null",
         "-w", "\nEFFECTIVE_URL:%{url_effective}\n", url]
    ).decode("latin-1")
    total_size = None
    final_url = url
    for line in out.splitlines():
        low = line.lower()
        if low.startswith("content-range:") and "/" in line:
            try:
                total_size = int(line.rsplit("/", 1)[1].strip())
            except ValueError:
                pass
        elif line.startswith("EFFECTIVE_URL:"):
            final_url = line.split(":", 1)[1].strip() or url
    if total_size is None:
        raise RuntimeError(f"Could not determine Content-Range size for {url}")
    return final_url, total_size


def _parse_zip64_central_dir(url: str, size: int) -> List[dict]:
    tail_start = max(0, size - 262144)
    tail = _curl_range(url, tail_start, size - 1)
    eocd = tail.rfind(b"PK\x05\x06")
    if eocd < 0:
        raise RuntimeError("Zip EOCD signature not found")
    cd_size, cd_offset = struct.unpack("<II", tail[eocd + 12 : eocd + 20])
    if cd_offset == 0xFFFFFFFF or cd_size == 0xFFFFFFFF:
        loc = tail.rfind(b"PK\x06\x07", 0, eocd)
        if loc < 0:
            raise RuntimeError("Zip64 EOCD locator not found")
        zip64_eocd_offset = struct.unpack("<Q", tail[loc + 8 : loc + 16])[0]
        rel = zip64_eocd_offset - tail_start
        if rel < 0:
            z64 = _curl_range(url, zip64_eocd_offset, zip64_eocd_offset + 56)
        else:
            z64 = tail[rel : rel + 56]
        cd_size, cd_offset = struct.unpack("<QQ", z64[40:56])

    cd_bytes = _curl_range(url, cd_offset, cd_offset + cd_size - 1)
    entries = []
    pos = 0
    while pos + 46 <= len(cd_bytes):
        if cd_bytes[pos : pos + 4] != b"PK\x01\x02":
            break
        comp_method, _, _, _, comp_sz, uncomp_sz, fn_len, ex_len, cm_len = struct.unpack(
            "<HHHIIIHHH", cd_bytes[pos + 10 : pos + 34]
        )
        local_hdr_off = struct.unpack("<I", cd_bytes[pos + 42 : pos + 46])[0]
        fn_start = pos + 46
        filename = cd_bytes[fn_start : fn_start + fn_len].decode("utf-8", errors="replace")
        extra = cd_bytes[fn_start + fn_len : fn_start + fn_len + ex_len]

        # Parse Zip64 extra field (0x0001) if needed
        ep = 0
        while ep + 4 <= len(extra):
            tag, dlen = struct.unpack("<HH", extra[ep : ep + 4])
            val = extra[ep + 4 : ep + 4 + dlen]
            if tag == 0x0001:
                vp = 0
                if uncomp_sz == 0xFFFFFFFF and vp + 8 <= len(val):
                    uncomp_sz = struct.unpack("<Q", val[vp : vp + 8])[0]
                    vp += 8
                if comp_sz == 0xFFFFFFFF and vp + 8 <= len(val):
                    comp_sz = struct.unpack("<Q", val[vp : vp + 8])[0]
                    vp += 8
                if local_hdr_off == 0xFFFFFFFF and vp + 8 <= len(val):
                    local_hdr_off = struct.unpack("<Q", val[vp : vp + 8])[0]
                    vp += 8
            ep += 4 + dlen

        if filename.lower().endswith(".wav"):
            entries.append({
                "filename": filename,
                "method": comp_method,
                "comp_size": comp_sz,
                "uncomp_size": uncomp_sz,
                "local_header_offset": local_hdr_off,
            })
        pos = fn_start + fn_len + ex_len + cm_len
    return entries


def _download_zip_entry(url: str, entry: dict) -> bytes:
    off = entry["local_header_offset"]
    # Fetch local header + compressed payload cleanly in one range request
    max_hdr_pad = 512
    blob = _curl_range(url, off, off + max_hdr_pad + entry["comp_size"])
    if blob[:4] != b"PK\x03\x04":
        raise RuntimeError(f"Bad local header for {entry['filename']}")
    fn_len, ex_len = struct.unpack("<HH", blob[26:30])
    data_start = 30 + fn_len + ex_len
    comp_data = blob[data_start : data_start + entry["comp_size"]]
    if entry["method"] == 0:
        return comp_data
    if entry["method"] == 8:
        return zlib.decompress(comp_data, -zlib.MAX_WBITS)
    raise RuntimeError(f"Unsupported compression method {entry['method']}")


def _select_entries(entries: List[dict]) -> List[Tuple[str, str, str, dict]]:
    selected = []
    train_norm = []
    test_norm = []
    test_abn = []

    # Sort canonically by filename for deterministic selection
    for e in sorted(entries, key=lambda x: x["filename"]):
        parts = Path(e["filename"]).parts
        # Expected pattern: fan/id_00/normal/00000000.wav
        if len(parts) < 4:
            continue
        machine_id = parts[-3]
        cond = parts[-2]
        if cond == "normal":
            if machine_id in TRAIN_NORMAL_IDS:
                train_norm.append((machine_id, cond, "train", e))
            elif machine_id in TEST_NORMAL_IDS:
                test_norm.append((machine_id, cond, "test", e))
        elif cond == "abnormal":
            test_abn.append((machine_id, cond, "test", e))

    # Balanced round-robin pick across machine IDs
    def take_balanced(pool: List[Tuple[str, str, str, dict]], count: int) -> List[Tuple[str, str, str, dict]]:
        by_id: Dict[str, List[Tuple[str, str, str, dict]]] = {}
        for item in pool:
            by_id.setdefault(item[0], []).append(item)
        picked = []
        idx = 0
        ids = sorted(by_id.keys())
        while len(picked) < count and any(idx < len(by_id[k]) for k in ids):
            for k in ids:
                if idx < len(by_id[k]) and len(picked) < count:
                    picked.append(by_id[k][idx])
            idx += 1
        return picked

    selected.extend(take_balanced(train_norm, TRAIN_NORMAL_PER_MACHINE))
    selected.extend(take_balanced(test_norm, TEST_NORMAL_PER_MACHINE))
    selected.extend(take_balanced(test_abn, TEST_ABNORMAL_PER_MACHINE))
    return selected


def download_mimii_subset() -> dict:
    MIMII_DIR.mkdir(parents=True, exist_ok=True)
    replay_dir = MIMII_DIR / "replay"
    replay_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = MIMII_DIR / "mimii_manifest.csv"

    manifest_rows = []
    for machine in MACHINES:
        zip_url = f"{ZENODO_BASE}/0_dB_{machine}.zip?download=1"
        print(f"[MIMII] Inspecting {zip_url} ...")
        final_url, total_size = _get_final_url_and_size(zip_url)
        entries = _parse_zip64_central_dir(final_url, total_size)
        picked = _select_entries(entries)
        print(f"[MIMII] Selected {len(picked)} clips from {len(entries)} entries for machine={machine}")

        def fetch_one(item):
            mid, cond, split, entry = item
            rel_name = f"{machine}/{cond}/{mid}_{Path(entry['filename']).name}"
            out_path = MIMII_DIR / rel_name
            out_path.parent.mkdir(parents=True, exist_ok=True)
            if not out_path.exists():
                wav_raw = _download_zip_entry(final_url, entry)
                sr, data = wavfile.read(io.BytesIO(wav_raw))
                ch0 = data[:, 0] if data.ndim > 1 else data
                if ch0.dtype != np.int16:
                    max_v = float(np.max(np.abs(ch0))) or 1.0
                    ch0 = np.clip((ch0.astype(np.float64) / max_v) * 32767.0, -32768, 32767).astype(np.int16)
                wavfile.write(out_path, int(sr), ch0)
            return {
                "filename": rel_name,
                "machine_type": machine,
                "machine_id": mid,
                "condition": cond,
                "binary_label": 0 if cond == "normal" else 1,
                "split": split,
                "source_entry": entry["filename"],
            }

        with ThreadPoolExecutor(max_workers=6) as pool:
            for row in pool.map(fetch_one, picked):
                manifest_rows.append(row)

        # Copy 1 test normal and 1 test abnormal sample per machine into replay/ for dashboard replay
        for target_cond in ("normal", "abnormal"):
            match = next((r for r in manifest_rows
                          if r["machine_type"] == machine and r["condition"] == target_cond and r["split"] == "test"), None)
            if match:
                replay_out = replay_dir / f"MIMII_{machine}_{target_cond}_{Path(match['filename']).name}"
                if not replay_out.exists():
                    replay_out.write_bytes((MIMII_DIR / match["filename"]).read_bytes())

    with open(manifest_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(
            f,
            fieldnames=["filename", "machine_type", "machine_id", "condition", "binary_label", "split", "source_entry"],
        )
        writer.writeheader()
        writer.writerows(manifest_rows)

    summary = {
        "total_clips": len(manifest_rows),
        "train_normal": sum(1 for r in manifest_rows if r["split"] == "train"),
        "test_normal": sum(1 for r in manifest_rows if r["split"] == "test" and r["condition"] == "normal"),
        "test_abnormal": sum(1 for r in manifest_rows if r["split"] == "test" and r["condition"] == "abnormal"),
        "manifest": str(manifest_path),
    }
    print("[MIMII] Done:", summary)
    return summary


if __name__ == "__main__":
    download_mimii_subset()
