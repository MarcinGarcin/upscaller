"""Verification of exported models against PyTorch on a sample image.

Standalone use:  python verify_onnx.py models/manifest.json [--sample samples/checkerboard.png]
"""
import argparse
import json
import os
import sys
import time

import numpy as np
import onnxruntime as ort
import torch
from PIL import Image

MAX_ABS_DIFF = {"fp32": 2e-3, "fp16": 5e-2, "int8": 1.0}  # int8: only sanity (range 0..1)


def load_sample(path: str, size: int = 96) -> np.ndarray:
    """Centre crop of the sample image as NCHW float32 in 0..1."""
    img = Image.open(path).convert("RGB")
    w, h = img.size
    s = (min(size, w, h) // 8) * 8
    left, top = (w - s) // 2, (h - s) // 2
    arr = np.asarray(img.crop((left, top, left + s, top + s)), dtype=np.float32) / 255.0
    return arr.transpose(2, 0, 1)[None].copy()


def laplacian_var(chw: np.ndarray) -> float:
    g = chw[0].mean(axis=0)
    lap = -4 * g[1:-1, 1:-1] + g[:-2, 1:-1] + g[2:, 1:-1] + g[1:-1, :-2] + g[1:-1, 2:]
    return float(lap.var())


def bicubic(x: np.ndarray, scale: int) -> np.ndarray:
    t = torch.from_numpy(x)
    return torch.nn.functional.interpolate(t, scale_factor=scale, mode="bicubic", align_corners=False).clamp(0, 1).numpy()


def check(model_path: str, scale: int, sample: np.ndarray, reference=None, precision="fp32") -> dict:
    """Runs the ONNX model; compares with the torch `reference` module if given. Returns metrics."""
    sess = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
    name = sess.get_inputs()[0].name
    sess.run(None, {name: sample})  # warm-up: the first run pays for allocations / graph setup
    t0 = time.perf_counter()
    out = sess.run(None, {name: sample})[0]
    elapsed_ms = (time.perf_counter() - t0) * 1000

    h, w = sample.shape[2:]
    if out.shape != (1, 3, h * scale, w * scale):
        raise AssertionError(f"{model_path}: expected {(1, 3, h * scale, w * scale)}, got {out.shape}")
    if not np.isfinite(out).all():
        raise AssertionError(f"{model_path}: non-finite output")

    result = {"outputShape": list(out.shape), "ms": elapsed_ms,
              "mpPerSec": (h * w / 1e6) / (elapsed_ms / 1000)}
    if reference is not None:
        with torch.no_grad():
            ref = reference(torch.from_numpy(sample)).numpy()
        diff = float(np.abs(ref - out).max())
        limit = MAX_ABS_DIFF[precision]
        if diff > limit:
            raise AssertionError(f"{model_path}: max abs diff vs PyTorch {diff:.5f} > {limit}")
        result["maxAbsDiff"] = diff
    result["sharpnessVsBicubic"] = laplacian_var(np.clip(out, 0, 1)) / max(laplacian_var(bicubic(sample, scale)), 1e-12)
    return result


def main():
    p = argparse.ArgumentParser()
    p.add_argument("manifest")
    p.add_argument("--sample", default=os.path.join(os.path.dirname(__file__), "..", "..", "samples", "checkerboard.png"))
    args = p.parse_args()
    with open(args.manifest) as f:
        manifest = json.load(f)
    base = os.path.dirname(os.path.abspath(args.manifest))
    sample = load_sample(args.sample)
    ok = True
    for m in manifest["models"]:
        if not m["file"]:
            continue
        try:
            r = check(os.path.join(base, m["file"]), m["scale"], sample, precision=m["precision"])
            print(f"OK   {m['id']}: sharpness x{r['sharpnessVsBicubic']:.2f} vs bicubic, {r['mpPerSec']:.2f} MP/s")
        except Exception as e:
            ok = False
            print(f"FAIL {m['id']}: {e}")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
