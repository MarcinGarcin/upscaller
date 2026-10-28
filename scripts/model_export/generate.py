"""CLI: download pretrained weights, export/import ONNX models, verify them, write models/manifest.json.

Usage: python generate.py [--output-dir models] [--cache-dir .weights] [--only ID_OR_FAMILY ...] [--skip-existing]
                          [--fp16] [--int8]

--skip-existing keeps models that are already in the output dir (same sha256 as recorded in the manifest) and only
creates the missing ones, so that upgrading an existing models volume adds new families without re-exporting.
"""
import argparse
import json
import os
import shutil
import sys
from dataclasses import dataclass, field

import export_onnx
import verify_onnx
import weights as W


@dataclass(frozen=True)
class NeuralSpec:
    family: str
    name: str
    description: str
    content: str                 
    tile: int
    keys: dict                   
    multiple: int = 1            


@dataclass(frozen=True)
class ClassicalSpec:
    family: str
    name: str
    description: str
    cost_ms_per_mp: float        


NEURAL = [
    NeuralSpec("compact", "Real-ESRGAN general (SRVGG compact)",
               "Small convolutional network (VGG-style, PReLU) trained for real-world degradations. Fast; good default.",
               "any", 256, {2: "general-x4v3", 4: "general-x4v3"}),
    NeuralSpec("anime", "Real-ESRGAN anime (SRVGG compact)",
               "Smaller SRVGG network tuned for illustrations, anime and flat colours.",
               "illustration", 256, {2: "animevideov3", 4: "animevideov3"}),
    NeuralSpec("quality", "Real-ESRGAN RRDB (GAN)",
               "Large residual-in-residual dense network (23 RRDB blocks), GAN-trained: the sharpest and slowest result.",
               "photo", 192, {2: "x2plus", 4: "x4plus"}),
    NeuralSpec("edsr", "EDSR baseline",
               "Enhanced Deep Residual Network: plain residual CNN without batch norm, PSNR-oriented (faithful, no hallucinated texture).",
               "any", 256, {2: "edsr-x2", 4: "edsr-x4"}),
    NeuralSpec("swin2sr", "Swin2SR classical (SwinV2 transformer)",
               "Transformer (Swin V2) restoration network, PSNR-oriented. Imported as a ready-made ONNX file; slowest, best fidelity.",
               "any", 128, {2: "swin2sr-x2", 4: "swin2sr-x4"}, multiple=8),
]

CLASSICAL = [
    ClassicalSpec("nearest", "Nearest neighbour", "Pixel replication: fastest, blocky; keeps pixel art crisp.", 5.0),
    ClassicalSpec("bilinear", "Bilinear", "Linear interpolation of the 2x2 neighbourhood: fast, soft.", 20.0),
    ClassicalSpec("bicubic", "Bicubic", "Keys cubic convolution over 4x4 pixels (a = -0.5): the usual baseline.", 30.0),
    ClassicalSpec("lanczos", "Lanczos-3", "Windowed sinc over 6x6 pixels: sharpest classical filter, may ring at edges.", 50.0),
]

CALIBRATION_KEYS = ("costA", "costB", "costError", "costThreads")


def load_previous(path):
    try:
        with open(path) as f:
            return {m["id"]: m for m in json.load(f).get("models", [])}
    except (OSError, ValueError):
        return {}


def wanted(only, mid, family):
    return not only or mid in only or family in only


def conversion(spec: NeuralSpec, scale: int) -> str:
    w = W.WEIGHTS[spec.keys[scale]]
    if w.kind == "onnx":
        return "imported-onnx"
    return "pytorch-export" if w.native_scale == scale else "pytorch-export+area-downscale"


def neural_entry(spec: NeuralSpec, scale: int, mid: str, fname: str, precision: str, sha: str, cost) -> dict:
    w = W.WEIGHTS[spec.keys[scale]]
    entry = {
        "id": mid, "name": spec.name, "type": "neural", "family": spec.family, "description": spec.description,
        "file": fname, "scale": scale, "inputRange": 1.0, "tileSize": spec.tile, "expectedCost": cost,
        "precision": precision, "device": "cpu", "contentType": spec.content, "supportsAlpha": True,
        "sha256": sha, "source": w.name, "sourceUrl": w.url, "license": w.license, "paper": w.paper,
        "trainedOn": w.trained_on, "conversion": conversion(spec, scale),
    }
    if spec.multiple > 1:
        entry["inputMultiple"] = spec.multiple
    return entry


def classical_entry(spec: ClassicalSpec, scale: int, previous: dict) -> dict:
    mid = f"{spec.family}-x{scale}"
    entry = {
        "id": mid, "name": spec.name, "type": "classical", "family": spec.family, "description": spec.description,
        "file": None, "scale": scale, "inputRange": 1.0, "tileSize": 0, "expectedCost": spec.cost_ms_per_mp,
        "precision": "fp32", "device": "cpu", "contentType": "any", "supportsAlpha": True,
        "license": "n/a (algorithm implemented in the worker)", "conversion": "none",
    }
    old = previous.get(mid, {})
    for k in CALIBRATION_KEYS:
        if k in old:
            entry[k] = old[k]
    return entry


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    p = argparse.ArgumentParser()
    p.add_argument("--output-dir", default=os.path.join(root, "models"))
    p.add_argument("--cache-dir", default=os.path.join(root, "models", ".weights"))
    p.add_argument("--sample", default=os.path.join(root, "samples", "checkerboard.png"))
    p.add_argument("--only", nargs="*", default=[], help="model ids or families (e.g. compact anime-x4)")
    p.add_argument("--skip-existing", action="store_true", help="keep models whose file is already present and unchanged")
    p.add_argument("--fp16", action="store_true", help="also write fp16 variants (needs onnxconverter-common)")
    p.add_argument("--int8", action="store_true", help="also write dynamic int8 variants")
    args = p.parse_args()

    os.makedirs(args.output_dir, exist_ok=True)
    manifest_path = os.path.join(args.output_dir, "manifest.json")
    previous = load_previous(manifest_path)
    sample = verify_onnx.load_sample(args.sample)
    models = []

    for spec in NEURAL:
        for scale in (2, 4):
            full_id = f"{spec.family}-x{scale}"
            if not wanted(args.only, full_id, spec.family):
                continue
            key = spec.keys[scale]
            w = W.WEIGHTS[key]
            fname = f"{full_id}.onnx"
            fpath = os.path.join(args.output_dir, fname)

            old = previous.get(full_id)
            if (args.skip_existing and old and os.path.exists(fpath) and old.get("sha256") == W.sha256_of(fpath)
                    and old.get("conversion") in (None, conversion(spec, scale))):
                print(f"== {full_id}: present, keeping")
                entry = neural_entry(spec, scale, full_id, fname, "fp32", old["sha256"], old.get("expectedCost"))
                for k in CALIBRATION_KEYS:
                    if k in old:
                        entry[k] = old[k]
                models.append(entry)
                for prec in ("fp16", "int8"):  # keep previously generated variants
                    vid = f"{full_id}-{prec}"
                    if vid in previous and os.path.exists(os.path.join(args.output_dir, previous[vid]["file"])):
                        models.append(neural_entry(spec, scale, vid, previous[vid]["file"], prec,
                                                   previous[vid]["sha256"], previous[vid].get("expectedCost")))
                continue

            print(f"== {full_id} ({w.name}, {conversion(spec, scale)})")
            path = W.fetch(key, args.cache_dir)
            net = None
            if w.kind == "onnx":
                shutil.copyfile(path, fpath)  
                net = W.build_for_scale(key, path, scale)
                export_onnx.export(net, fpath)

            variants = [("fp32", full_id, fname)]
            if args.fp16:
                export_onnx.to_fp16(fpath, os.path.join(args.output_dir, f"{full_id}-fp16.onnx"))
                variants.append(("fp16", f"{full_id}-fp16", f"{full_id}-fp16.onnx"))
            if args.int8:
                export_onnx.to_int8(fpath, os.path.join(args.output_dir, f"{full_id}-int8.onnx"))
                variants.append(("int8", f"{full_id}-int8", f"{full_id}-int8.onnx"))

            for precision, mid, f in variants:
                r = verify_onnx.check(os.path.join(args.output_dir, f), scale, sample, net, precision)
                diff = f"{r['maxAbsDiff']:.2e}" if "maxAbsDiff" in r else "n/a (imported ONNX, no PyTorch reference)"
                print(f"   {mid}: maxAbsDiff={diff} sharpness x{r['sharpnessVsBicubic']:.2f} vs bicubic")
                if r["sharpnessVsBicubic"] <= 1.0 and precision == "fp32":
                    print(f"   WARNING: {mid} is not sharper than bicubic on the sample", file=sys.stderr)
                entry = neural_entry(spec, scale, mid, f, precision, W.sha256_of(os.path.join(args.output_dir, f)),
                                     round(1000.0 / r["mpPerSec"], 1))  # ms per input megapixel (single run, indicative)
                # keep the fitted latency model (T-106) if the model file did not change
                old = previous.get(mid)
                if old and old.get("sha256") == entry["sha256"]:
                    for k in CALIBRATION_KEYS:
                        if k in old:
                            entry[k] = old[k]
                models.append(entry)

    for spec in CLASSICAL:
        for scale in (2, 4):
            if wanted(args.only, f"{spec.family}-x{scale}", spec.family):
                models.append(classical_entry(spec, scale, previous))

    if args.only:  
        touched = {m["id"] for m in models}
        models += [m for mid, m in previous.items() if mid not in touched]
    with open(manifest_path, "w") as f:
        json.dump({"version": 1, "models": models}, f, indent=2)
    print(f"Wrote {len(models)} entries to {manifest_path}")


if __name__ == "__main__":
    main()
