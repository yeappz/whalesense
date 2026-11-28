# Yeapps code
"""Train an optional WhaleSense head from reviewed 32 kHz, 3-second PCM clips.

Install numpy and onnxruntime, then run:
    python tools/train_sound_head.py MODEL.onnx examples.csv whalesense-head.bin

CSV columns: path, split, labels, start_sample (optional, default 0).
Paths are relative to the CSV. Split is train or validation. Put semicolon-
separated labels in each row, or leave labels empty for a background clip.
Every selected 3-second interval must be reviewed. Keep clips of the same
original recording in one split, and include similar but unrelated sounds
in both splits. Install the output as the whalesense-head.bin app asset.
"""

import argparse
import csv
import hashlib
from pathlib import Path
import struct
import wave

import numpy as np


BASE_HASH = bytes.fromhex("d108d8d654dc74cce8384e9fa07075af96160b56482aea7a2ab5bf1fc4380bae")
FEATURES = 527
SAMPLES = 96_000


def load_examples(path):
    clips = []
    recording_splits = {}
    with path.open(encoding="utf-8-sig", newline="") as source:
        reader = csv.DictReader(source)
        if not {"path", "split", "labels"}.issubset(reader.fieldnames or []):
            raise ValueError("Required CSV columns: path, split, labels")
        for row in reader:
            audio_path = (path.parent / row["path"]).resolve()
            split = row["split"].strip()
            if split not in ("train", "validation"):
                raise ValueError(f"Invalid split on row {reader.line_num}")
            if recording_splits.setdefault(audio_path, split) != split:
                raise ValueError(f"Recording occurs in both splits: {audio_path}")
            labels = {label.strip() for label in row["labels"].split(";") if label.strip()}
            start = int(row.get("start_sample") or 0)
            if start < 0:
                raise ValueError(f"Negative sample offset on row {reader.line_num}")
            clips.append((audio_path, split, labels, start))
    return clips


def extract(session, path, offset):
    with wave.open(str(path), "rb") as audio:
        if (audio.getframerate(), audio.getnchannels(), audio.getsampwidth()) != (32_000, 1, 2):
            raise ValueError(f"Expected 32 kHz signed 16-bit mono PCM: {path}")
        if offset + SAMPLES > audio.getnframes():
            raise ValueError(f"Expected 3 seconds at sample {offset}: {path}")
        audio.setpos(offset)
        waveform = np.frombuffer(audio.readframes(SAMPLES), dtype="<i2").astype(np.float32)
    scores, = session.run(["probs"], {"waveform": (waveform / np.float32(32768)).reshape(1, SAMPLES)})
    if scores.shape != (1, FEATURES) or not np.isfinite(scores).all() or scores.min() < -1e-6 or scores.max() > 1.000001:
        raise ValueError("Unexpected base model scores")
    return scores[0].clip(0, 1)


def sigmoid(x):
    return 1 / (1 + np.exp(-np.clip(x, -80, 80)))


def fit(train, targets):
    mean = train.mean(axis=0)
    scale = train.std(axis=0).clip(.05)
    features = (train - mean) / scale
    features = np.column_stack((features, np.ones(len(train))))
    weights = np.zeros(features.shape[1])
    momentum = np.zeros_like(weights)
    variance = np.zeros_like(weights)
    balance = np.where(targets, .5 / targets.sum(), .5 / (~targets).sum())
    for step in range(1, 401):
        gradient = features.T @ ((sigmoid(features @ weights) - targets) * balance)
        gradient[:-1] += .02 * weights[:-1]
        momentum = .9 * momentum + .1 * gradient
        variance = .999 * variance + .001 * gradient**2
        weights -= .025 * (momentum / (1 - .9**step)) / (np.sqrt(variance / (1 - .999**step)) + 1e-8)
    converted = (weights[:-1] / scale).astype(np.float32)
    bias = np.float32(weights[-1] - converted @ mean)
    return converted, bias


def choose_threshold(scores, targets):
    best = None
    for threshold in np.unique(np.r_[np.float32(.5), scores[scores >= .5]]):
        selected = scores >= threshold
        hits = int((selected & targets).sum())
        precision = hits / max(1, selected.sum())
        recall = hits / targets.sum()
        if precision >= .8 and recall > 0:
            f1 = 2 * precision * recall / (precision + recall)
            trial = (f1, precision, float(threshold), recall)
            best = trial if best is None or trial > best else best
    if best is None:
        raise ValueError("No threshold reached 80% precision on the supplied validation clips")
    _, precision, threshold, recall = best
    return threshold, precision, recall


def pack(rows):
    data = bytearray(b"WSH1" + BASE_HASH + struct.pack(">II", FEATURES, len(rows)))
    for label, threshold, bias, weights in rows:
        name = label.encode("utf-8")
        if not 1 <= len(name) <= 200 or any(ord(c) < 32 or 127 <= ord(c) < 160 for c in label):
            raise ValueError(f"Invalid head label: {label!r}")
        data.extend(struct.pack(">H", len(name)))
        data.extend(name)
        data.extend(struct.pack(">ff", threshold, bias))
        data.extend(np.asarray(weights, dtype=">f4").tobytes())
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("examples", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if hashlib.sha256(args.model.read_bytes()).digest() != BASE_HASH:
        raise SystemExit("Use the unchanged EfficientAT model bundled with WhaleSense")
    examples = load_examples(args.examples)
    labels = sorted(set().union(*(clip[2] for clip in examples)))
    if not 1 <= len(labels) <= 64:
        raise SystemExit("Provide 1–64 labeled sound classes")

    import onnxruntime as ort

    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    session = ort.InferenceSession(str(args.model), options, providers=["CPUExecutionProvider"])
    features = np.asarray([extract(session, clip[0], clip[3]) for clip in examples], dtype=np.float64)
    train = np.array([clip[1] == "train" for clip in examples], dtype=bool)
    rows = []
    for label in labels:
        positive = np.array([label in clip[2] for clip in examples], dtype=bool)
        if min(positive[train].sum(), (~positive[train]).sum()) < 2 or min(positive[~train].sum(), (~positive[~train]).sum()) < 1:
            raise SystemExit(f"{label}: add at least two positive and two negative training clips, and one of each for validation")
        weights, bias = fit(features[train], positive[train])
        predictions = sigmoid(features[~train] @ weights + bias).astype(np.float32)
        try:
            threshold, precision, recall = choose_threshold(predictions, positive[~train])
        except ValueError as error:
            raise SystemExit(f"{label}: {error}") from error
        rows.append((label, threshold, bias, weights))
        print(f"{label}: threshold {threshold:.3f}, validation precision {precision:.2f}, recall {recall:.2f}, n={int((~train).sum())}")
    data = pack(rows)
    with args.output.open("xb") as destination:
        destination.write(data)
    print(f"Saved {args.output} ({len(data):,} bytes)")


if __name__ == "__main__":
    main()
