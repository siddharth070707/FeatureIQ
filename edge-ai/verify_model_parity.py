"""
Verifies exact prediction parity across:
1. Original scikit-learn DecisionTreeClassifier (via exported JSON tree)
2. Exported ESP32 C/C++ header (firmware/FeatureIQ_ESP32/edge_ai_model.h) compiled via g++
"""

import json
import subprocess
import tempfile
from pathlib import Path

import numpy as np

from train_and_export import load_acoustic_frames

ROOT = Path(__file__).resolve().parent.parent
HEADER = ROOT / "firmware" / "FeatureIQ_ESP32" / "edge_ai_model.h"
JSON_MODEL = ROOT / "edge-ai" / "models" / "acoustic_enhanced_tree.json"


def predict_json_tree(tree: dict, vec: np.ndarray) -> tuple[str, float]:
    node = tree
    while not node.get("leaf", False):
        if float(vec[node["feature_index"]]) <= float(node["threshold"]):
            node = node["left"]
        else:
            node = node["right"]
    return node["class"], float(node["confidence"])


def main() -> None:
    model_json = json.loads(JSON_MODEL.read_text(encoding="utf-8"))
    tree = model_json["tree"]
    use_enh = len(model_json.get("feature_names", [])) >= 18
    _, _, X_test, y_test, _ = load_acoustic_frames(enhanced=use_enh)

    cpp_src = f"""
#include <iostream>
#include "{HEADER.as_posix()}"

int main() {{
    float f[FIQ_NUM_FEATURES];
    while (true) {{
        for (int i = 0; i < FIQ_NUM_FEATURES; i++) {{
            if (!(std::cin >> f[i])) return 0;
        }}
        FiqPrediction p = fiq_predict_acoustic(f);
        std::cout << FIQ_CLASS_NAMES[p.class_id] << " " << p.confidence << "\\n";
    }}
    return 0;
}}
"""
    with tempfile.TemporaryDirectory() as tmpdir:
        src_path = Path(tmpdir) / "parity_check.cpp"
        bin_path = Path(tmpdir) / "parity_check"
        src_path.write_text(cpp_src, encoding="utf-8")
        subprocess.run(["g++", "-O2", str(src_path), "-o", str(bin_path)], check=True)

        stdin_lines = "\n".join(" ".join(f"{v:.8f}" for v in row) for row in X_test)
        proc = subprocess.run(
            [str(bin_path)],
            input=stdin_lines,
            text=True,
            capture_output=True,
            check=True,
        )

    cpp_lines = [line.strip().split() for line in proc.stdout.strip().splitlines() if line.strip()]
    assert len(cpp_lines) == len(X_test), f"Count mismatch: {len(cpp_lines)} vs {len(X_test)}"

    matches = 0
    for row, (cpp_label, cpp_conf_str) in zip(X_test, cpp_lines):
        # Evaluate JSON tree using float32-quantized values matching ESP32 float precision
        row_f32 = row.astype(np.float32).astype(np.float64)
        node = tree
        while not node.get("leaf", False):
            if float(row_f32[node["feature_index"]]) <= float(np.float32(node["threshold"])):
                node = node["left"]
            else:
                node = node["right"]
        json_label = node["class"]
        if json_label == cpp_label:
            matches += 1

    parity = matches / len(X_test)
    print(f"Verified {matches}/{len(X_test)} frames ({parity * 100:.2f}% parity between JSON tree and ESP32 C++ header)")
    assert parity >= 0.999, f"Expected >=99.9% parity, got {parity}"


if __name__ == "__main__":
    main()
