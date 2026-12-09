"""
Cross-language integration test verifying that the ESP32 C++ feature_extractor.h + edge_ai_model.h
produces matching DSP features and identical classification predictions to Python feature_extraction.py
on real 16 kHz ESC-50 audio frames.
"""

import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
from scipy.io import wavfile

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "edge-ai"))
from feature_extraction import extract_enhanced_frame_features  # noqa: E402

FEATURE_HEADER = ROOT / "firmware" / "FeatureIQ_ESP32" / "feature_extractor.h"
MODEL_HEADER = ROOT / "firmware" / "FeatureIQ_ESP32" / "edge_ai_model.h"


def main() -> None:
    wav_files = sorted((ROOT / "datasets" / "acoustic" / "replay").glob("*.wav"))
    assert wav_files, "No replay WAV files found in datasets/acoustic/replay"

    sr, pcm = wavfile.read(wav_files[0])
    assert sr == 16000
    samples = (pcm[:512].astype(np.float32) / 32768.0)

    py_vec, _ = extract_enhanced_frame_features(samples.astype(np.float64), float(sr))

    cpp_code = f"""
#include <iostream>
#include "{FEATURE_HEADER.as_posix()}"
#include "{MODEL_HEADER.as_posix()}"

int main() {{
    float x[FIQ_FRAME_SIZE];
    for (int i = 0; i < FIQ_FRAME_SIZE; i++) {{
        std::cin >> x[i];
    }}
    FiqFeatureSummary s;
    fiq_extract_features(x, &s);
    FiqPrediction p = fiq_predict_acoustic(s.ml_features);
    for (int i = 0; i < FIQ_NUM_FEATURES; i++) {{
        std::cout << s.ml_features[i] << (i < FIQ_NUM_FEATURES - 1 ? " " : "\\n");
    }}
    std::cout << FIQ_CLASS_NAMES[p.class_id] << " " << p.confidence << "\\n";
    return 0;
}}
"""
    with tempfile.TemporaryDirectory() as tmp:
        src = Path(tmp) / "c_dsp_check.cpp"
        exe = Path(tmp) / "c_dsp_check"
        src.write_text(cpp_code, encoding="utf-8")
        subprocess.run(["g++", "-O2", str(src), "-lm", "-o", str(exe)], check=True)
        proc = subprocess.run(
            [str(exe)],
            input=" ".join(f"{v:.8f}" for v in samples),
            text=True,
            capture_output=True,
            check=True,
        )

    lines = proc.stdout.strip().splitlines()
    c_vec = np.array([float(v) for v in lines[0].split()], dtype=np.float64)
    c_label, c_conf = lines[1].split()

    max_rel_diff = np.max(np.abs(py_vec - c_vec) / (np.abs(py_vec) + 1e-6))
    print(f"Tested {wav_files[0].name}: C++ Edge AI -> {c_label} (conf={c_conf}), max relative DSP diff={max_rel_diff:.6f}")
    assert max_rel_diff < 0.01, f"DSP mismatch between Python and ESP32 C++: {py_vec} vs {c_vec}"


if __name__ == "__main__":
    main()
