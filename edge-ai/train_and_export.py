"""
Trains genuine DecisionTreeClassifier models for FeatureIQ's two separated pipelines:
1. Acoustic pipeline (16 kHz ESC-50 subset -> exported to JSON + ESP32 C++ header)
2. Seismic pipeline (100 Hz EarthScope FDSN traces -> exported to JSON for Java backend)

Strictly separates train vs test by source clip/recording window to prevent data leakage.
"""

import csv
import json
from pathlib import Path
from typing import Dict, List, Tuple

import numpy as np
from scipy.io import wavfile
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix,
    precision_recall_fscore_support,
)
from sklearn.tree import DecisionTreeClassifier

from feature_extraction import ENHANCED_FEATURE_NAMES, FEATURE_NAMES, extract_enhanced_frame_features, extract_frame_features

ROOT = Path(__file__).resolve().parent.parent
ACOUSTIC_DIR = ROOT / "datasets" / "acoustic"
SEISMIC_DIR = ROOT / "datasets" / "seismic"
MODELS_DIR = ROOT / "edge-ai" / "models"
JAVA_RESOURCES_MODELS_DIR = ROOT / "java-core" / "src" / "main" / "resources" / "models"
FIRMWARE_HEADER_PATH = ROOT / "firmware" / "FeatureIQ_ESP32" / "edge_ai_model.h"

FRAME_SIZE = 512
HOP_SIZE = 512


def load_acoustic_frames(enhanced: bool = False) -> Tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray, List[str]]:
    meta_path = ACOUSTIC_DIR / "esc50_subset_metadata.csv"
    with open(meta_path, "r", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))

    X_train, y_train, X_test, y_test = [], [], [], []
    test_clip_ids = []

    for row in rows:
        wav_path = ACOUSTIC_DIR / row["filename"]
        if not wav_path.exists():
            continue
        sr, pcm = wavfile.read(wav_path)
        samples = pcm.astype(np.float64) / 32768.0
        label = row["label"]
        split = row["split"]

        for start in range(0, len(samples) - FRAME_SIZE + 1, HOP_SIZE):
            chunk = samples[start : start + FRAME_SIZE]
            # Skip pure digital silence tail frames for active event classes so labels stay meaningful
            rms = float(np.sqrt(np.mean(chunk * chunk)))
            if label != "AMBIENT_NOISE" and rms < 0.008:
                continue
            vec, _ = extract_enhanced_frame_features(chunk, float(sr)) if enhanced else extract_frame_features(chunk, float(sr))
            if split == "train":
                X_train.append(vec)
                y_train.append(label)
            else:
                X_test.append(vec)
                y_test.append(label)
                test_clip_ids.append(row["filename"])

    return (
        np.array(X_train, dtype=np.float64),
        np.array(y_train),
        np.array(X_test, dtype=np.float64),
        np.array(y_test),
        test_clip_ids,
    )


def load_seismic_frames() -> Tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    meta_path = SEISMIC_DIR / "seismic_manifest.csv"
    with open(meta_path, "r", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))

    X_train, y_train, X_test, y_test = [], [], [], []
    for row in rows:
        csv_path = SEISMIC_DIR / row["filename"]
        if not csv_path.exists():
            continue
        sr = float(row["sample_rate_hz"])
        label = row["label"]
        split = row["split"]
        amps = []
        with open(csv_path, "r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or line.startswith("sample_index"):
                    continue
                parts = line.strip().split(",")
                if len(parts) >= 2:
                    amps.append(float(parts[1]))
        samples = np.array(amps, dtype=np.float64)

        for start in range(0, len(samples) - FRAME_SIZE + 1, HOP_SIZE):
            chunk = samples[start : start + FRAME_SIZE]
            vec, _ = extract_frame_features(chunk, sr)
            if split == "train":
                X_train.append(vec)
                y_train.append(label)
            else:
                X_test.append(vec)
                y_test.append(label)

    return (
        np.array(X_train, dtype=np.float64),
        np.array(y_train),
        np.array(X_test, dtype=np.float64),
        np.array(y_test),
    )


def tree_to_dict(clf: DecisionTreeClassifier, node_id: int = 0, feature_names: List[str] = None) -> dict:
    names = feature_names or FEATURE_NAMES
    tree = clf.tree_
    classes = [str(c) for c in clf.classes_]
    left = int(tree.children_left[node_id])
    right = int(tree.children_right[node_id])
    counts = tree.value[node_id][0]
    total = float(np.sum(counts))
    probs = {classes[i]: float(counts[i] / total) if total > 0 else 0.0 for i in range(len(classes))}
    if left == -1 and right == -1:
        best_idx = int(np.argmax(counts))
        return {
            "leaf": True,
            "class": classes[best_idx],
            "confidence": float(counts[best_idx] / total) if total > 0 else 1.0,
            "samples": int(tree.n_node_samples[node_id]),
            "probabilities": probs,
        }
    feat_idx = int(tree.feature[node_id])
    return {
        "leaf": False,
        "feature_index": feat_idx,
        "feature_name": names[feat_idx],
        "threshold": float(tree.threshold[node_id]),
        "samples": int(tree.n_node_samples[node_id]),
        "probabilities": probs,
        "left": tree_to_dict(clf, left, names),
        "right": tree_to_dict(clf, right, names),
    }


def export_esp32_header(clf: DecisionTreeClassifier, header_path: Path, feature_names: List[str] = None) -> None:
    names = feature_names or FEATURE_NAMES
    header_path.parent.mkdir(parents=True, exist_ok=True)
    tree = clf.tree_
    classes = [str(c) for c in clf.classes_]

    lines: List[str] = []
    lines.append("#ifndef FEATUREIQ_EDGE_AI_MODEL_H")
    lines.append("#define FEATUREIQ_EDGE_AI_MODEL_H")
    lines.append("")
    lines.append("// Auto-generated by edge-ai/train_and_export.py from trained scikit-learn DecisionTreeClassifier")
    lines.append(f"// Feature order ({len(names)}): " + ", ".join(names))
    lines.append("")
    lines.append(f"#define FIQ_NUM_CLASSES {len(classes)}")
    lines.append(f"#define FIQ_NUM_FEATURES {len(names)}")
    lines.append("")
    lines.append("static const char* FIQ_CLASS_NAMES[FIQ_NUM_CLASSES] = {")
    for idx, cls_name in enumerate(classes):
        comma = "," if idx < len(classes) - 1 else ""
        lines.append(f'    "{cls_name}"{comma}')
    lines.append("};")
    lines.append("")
    lines.append("typedef struct {")
    lines.append("    int class_id;")
    lines.append("    float confidence;")
    lines.append("} FiqPrediction;")
    lines.append("")
    lines.append("static inline FiqPrediction fiq_predict_acoustic(const float* f) {")

    def emit_node(node_id: int, indent: int) -> None:
        pad = "    " * indent
        left = int(tree.children_left[node_id])
        right = int(tree.children_right[node_id])
        if left == -1 and right == -1:
            counts = tree.value[node_id][0]
            total = float(np.sum(counts))
            best_idx = int(np.argmax(counts))
            conf = float(counts[best_idx] / total) if total > 0 else 1.0
            lines.append(f"{pad}return (FiqPrediction){{ {best_idx}, {conf:.6f}f }};")
            return
        feat_idx = int(tree.feature[node_id])
        thresh = float(tree.threshold[node_id])
        lines.append(f"{pad}if (f[{feat_idx}] <= {thresh:.8f}f) {{ // {names[feat_idx]}")
        emit_node(left, indent + 1)
        lines.append(f"{pad}}} else {{")
        emit_node(right, indent + 1)
        lines.append(f"{pad}}}")

    emit_node(0, 1)
    lines.append("}")
    lines.append("")
    lines.append("#endif // FEATUREIQ_EDGE_AI_MODEL_H")
    header_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def evaluate_and_save(
    pipeline_name: str,
    model_name: str,
    X_train: np.ndarray,
    y_train: np.ndarray,
    X_test: np.ndarray,
    y_test: np.ndarray,
    max_depth: int,
    min_samples_leaf: int,
    json_out_paths: List[Path],
    test_clip_ids: List[str] = None,
    feature_names: List[str] = None,
) -> dict:
    names = feature_names or FEATURE_NAMES
    clf = DecisionTreeClassifier(
        max_depth=max_depth,
        min_samples_leaf=min_samples_leaf,
        class_weight="balanced",
        random_state=42,
    )
    clf.fit(X_train, y_train)
    y_pred = clf.predict(X_test)
    labels = sorted(list(set(y_train) | set(y_test)))

    acc = float(accuracy_score(y_test, y_pred))
    prec, rec, f1, _ = precision_recall_fscore_support(y_test, y_pred, average="weighted", zero_division=0)
    cm = confusion_matrix(y_test, y_pred, labels=labels).tolist()
    report = classification_report(y_test, y_pred, labels=labels, output_dict=True, zero_division=0)

    clip_acc = None
    if test_clip_ids:
        clip_preds: Dict[str, List[str]] = {}
        clip_truth: Dict[str, str] = {}
        for cid, truth, pred in zip(test_clip_ids, y_test, y_pred):
            clip_preds.setdefault(cid, []).append(str(pred))
            clip_truth[cid] = str(truth)
        correct_clips = 0
        for cid, preds in clip_preds.items():
            majority = max(set(preds), key=preds.count)
            if majority == clip_truth[cid]:
                correct_clips += 1
        clip_acc = float(correct_clips / len(clip_preds)) if clip_preds else None

    exported = {
        "model_name": model_name,
        "pipeline": pipeline_name,
        "feature_names": names,
        "classes": [str(c) for c in clf.classes_],
        "max_depth": int(clf.get_depth()),
        "num_leaves": int(clf.get_n_leaves()),
        "tree": tree_to_dict(clf, 0, names),
    }
    for path in json_out_paths:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(exported, indent=2), encoding="utf-8")

    return {
        "pipeline": pipeline_name,
        "model_name": model_name,
        "train_frames": int(len(X_train)),
        "test_frames": int(len(X_test)),
        "tree_depth": int(clf.get_depth()),
        "num_leaves": int(clf.get_n_leaves()),
        "labels": labels,
        "accuracy": acc,
        "clip_level_majority_accuracy": clip_acc,
        "weighted_precision": float(prec),
        "weighted_recall": float(rec),
        "weighted_f1": float(f1),
        "confusion_matrix": cm,
        "classification_report": report,
        "_clf": clf,
    }


def main() -> None:
    MODELS_DIR.mkdir(parents=True, exist_ok=True)
    JAVA_RESOURCES_MODELS_DIR.mkdir(parents=True, exist_ok=True)

    X_ac_tr, y_ac_tr, X_ac_te, y_ac_te, test_clips = load_acoustic_frames(enhanced=False)
    ac_metrics = evaluate_and_save(
        pipeline_name="ACOUSTIC",
        model_name="AcousticDecisionTree_ESC50_v1",
        X_train=X_ac_tr,
        y_train=y_ac_tr,
        X_test=X_ac_te,
        y_test=y_ac_te,
        max_depth=6,
        min_samples_leaf=12,
        json_out_paths=[
            MODELS_DIR / "acoustic_tree.json",
            JAVA_RESOURCES_MODELS_DIR / "acoustic_tree.json",
        ],
        test_clip_ids=test_clips,
        feature_names=FEATURE_NAMES,
    )
    ac_metrics.pop("_clf")

    X_enh_tr, y_enh_tr, X_enh_te, y_enh_te, enh_clips = load_acoustic_frames(enhanced=True)
    enh_metrics = evaluate_and_save(
        pipeline_name="ACOUSTIC",
        model_name="AcousticEnhancedTree_ESC50_v2",
        X_train=X_enh_tr,
        y_train=y_enh_tr,
        X_test=X_enh_te,
        y_test=y_enh_te,
        max_depth=6,
        min_samples_leaf=12,
        json_out_paths=[
            MODELS_DIR / "acoustic_enhanced_tree.json",
            JAVA_RESOURCES_MODELS_DIR / "acoustic_enhanced_tree.json",
        ],
        test_clip_ids=enh_clips,
        feature_names=ENHANCED_FEATURE_NAMES,
    )
    export_esp32_header(enh_metrics.pop("_clf"), FIRMWARE_HEADER_PATH, ENHANCED_FEATURE_NAMES)

    X_se_tr, y_se_tr, X_se_te, y_se_te = load_seismic_frames()
    se_metrics = evaluate_and_save(
        pipeline_name="SEISMIC",
        model_name="SeismicDecisionTree_EarthScope_v1",
        X_train=X_se_tr,
        y_train=y_se_tr,
        X_test=X_se_te,
        y_test=y_se_te,
        max_depth=5,
        min_samples_leaf=8,
        json_out_paths=[
            MODELS_DIR / "seismic_tree.json",
            JAVA_RESOURCES_MODELS_DIR / "seismic_tree.json",
        ],
    )
    se_metrics.pop("_clf")

    metrics_out = {"acoustic": ac_metrics, "acoustic_enhanced": enh_metrics, "seismic": se_metrics}
    (MODELS_DIR / "evaluation_metrics.json").write_text(json.dumps(metrics_out, indent=2), encoding="utf-8")
    print(json.dumps(metrics_out, indent=2))


if __name__ == "__main__":
    main()
