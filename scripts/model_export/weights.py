"""Pretrained weight registry (pinned URLs + sha256), download + verification, model construction."""
import hashlib
import os
import sys
from dataclasses import dataclass

import requests
import torch

from archs import EDSR, RRDBNet, SRVGGNetCompact, Downscale

BASE = "https://github.com/xinntao/Real-ESRGAN/releases/download"

HF = "https://huggingface.co"


@dataclass(frozen=True)
class Weights:
    name: str          
    url: str
    sha256: str
    arch: str          
    native_scale: int
    license: str
    paper: str
    trained_on: str
    kind: str = "pth"  


_RESRGAN_PAPER = "arXiv:2107.10833 (Real-ESRGAN)"
_SWIN_PAPER = "arXiv:2209.11345 (Swin2SR)"
_EDSR_PAPER = "arXiv:1707.02921 (EDSR)"

WEIGHTS = {
    "general-x4v3": Weights("realesr-general-x4v3.pth", f"{BASE}/v0.2.5.0/realesr-general-x4v3.pth",
                            "8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292", "compact32", 4,
                            "BSD-3-Clause", _RESRGAN_PAPER, "synthetic degradations, general scenes (Real-ESRGAN repository)"),
    "animevideov3": Weights("realesr-animevideov3.pth", f"{BASE}/v0.2.5.0/realesr-animevideov3.pth",
                            "b8a8376811077954d82ca3fcf476f1ac3da3e8a68a4f4d71363008000a18b75d", "compact16", 4,
                            "BSD-3-Clause", _RESRGAN_PAPER, "anime / illustration frames (Real-ESRGAN repository)"),
    "x4plus": Weights("RealESRGAN_x4plus.pth", f"{BASE}/v0.1.0/RealESRGAN_x4plus.pth",
                      "4fa0d38905f75ac06eb49a7951b426670021be3018265fd191d2125df9d682f1", "rrdb_x4", 4,
                      "BSD-3-Clause", _RESRGAN_PAPER, "DF2K + OST with synthetic degradations"),
    "x2plus": Weights("RealESRGAN_x2plus.pth", f"{BASE}/v0.2.1/RealESRGAN_x2plus.pth",
                      "49fafd45f8fd7aa8d31ab2a22d14d91b536c34494a5cfe31eb5d89c2fa266abb", "rrdb_x2", 2,
                      "BSD-3-Clause", _RESRGAN_PAPER, "DF2K + OST with synthetic degradations"),
    # --- EDSR-baseline: PyTorch checkpoints from Hugging Face (eugenesiow/edsr-base), exported by us ---
    "edsr-x2": Weights("edsr-base_pytorch_model_2x.pt",
                       f"{HF}/eugenesiow/edsr-base/resolve/d622f68a86f11af7c1c6add1a8fa3790a1173d97/pytorch_model_2x.pt",
                       "b709bea0d3e3a7a1c84eb1eaa6e5e777f176edcfca00b3b5acde5320eb630211", "edsr_x2", 2,
                       "Apache-2.0", _EDSR_PAPER, "DIV2K (bicubic degradation)"),
    "edsr-x4": Weights("edsr-base_pytorch_model_4x.pt",
                       f"{HF}/eugenesiow/edsr-base/resolve/d622f68a86f11af7c1c6add1a8fa3790a1173d97/pytorch_model_4x.pt",
                       "9302a679cf3e656a8aefd4ae7cfae4dd86ca60b2e1c50fbe9e06dde9767d32ad", "edsr_x4", 4,
                       "Apache-2.0", _EDSR_PAPER, "DIV2K (bicubic degradation)"),
    # --- Swin2SR (SwinV2 transformer): ready-made ONNX files (Xenova / transformers.js exports), imported unchanged ---
    "swin2sr-x2": Weights("swin2SR-classical-sr-x2-64.onnx",
                          f"{HF}/Xenova/swin2SR-classical-sr-x2-64/resolve/93dfc9089abda257351d3a58d5771e2c1ff69442/onnx/model.onnx",
                          "6dde3fe2440543ccae7c40d175609f83c18aeaa3d8456745c4329ef97ae744bd", "onnx", 2,
                          "Apache-2.0", _SWIN_PAPER, "DIV2K + Flickr2K (classical SR, bicubic degradation)", "onnx"),
    "swin2sr-x4": Weights("swin2SR-classical-sr-x4-64.onnx",
                          f"{HF}/Xenova/swin2SR-classical-sr-x4-64/resolve/c60eac19ef391153929330791f241a7c861b3214/onnx/model.onnx",
                          "95c8b7c898a6d08c788e5d9e7c7e78cfb2956f2cbbabe78264002f9704554992", "onnx", 4,
                          "Apache-2.0", _SWIN_PAPER, "DIV2K + Flickr2K (classical SR, bicubic degradation)", "onnx"),
}


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def fetch(key: str, cache_dir: str) -> str:
    """Downloads the weights (if missing/corrupt) and verifies the checksum."""
    w = WEIGHTS[key]
    os.makedirs(cache_dir, exist_ok=True)
    path = os.path.join(cache_dir, w.name)
    if os.path.exists(path) and sha256_of(path) == w.sha256:
        return path
    print(f"Downloading {w.url}", file=sys.stderr)
    tmp = path + ".part"
    with requests.get(w.url, stream=True, timeout=60) as r:
        r.raise_for_status()
        with open(tmp, "wb") as f:
            for chunk in r.iter_content(1 << 20):
                f.write(chunk)
    actual = sha256_of(tmp)
    if actual != w.sha256:
        os.remove(tmp)
        raise RuntimeError(f"Checksum mismatch for {w.name}: expected {w.sha256}, got {actual}")
    os.replace(tmp, path)
    return path


def load_edsr_state(weights_path: str) -> dict:
    """eugenesiow checkpoints are DataParallel dumps ('module.' prefix) that also hold unused mean-shift layers."""
    ckpt = torch.load(weights_path, map_location="cpu", weights_only=True)
    state = {k[len("module."):] if k.startswith("module.") else k: v for k, v in ckpt.items()}
    return {k: v for k, v in state.items() if not k.startswith(("sub_mean.", "add_mean."))}


def build_network(key: str, weights_path: str) -> torch.nn.Module:
    w = WEIGHTS[key]
    if w.kind == "onnx":
        raise ValueError(f"{key} is an ONNX import, there is no PyTorch network")
    if w.arch == "compact32":
        net = SRVGGNetCompact(num_conv=32, upscale=4)
    elif w.arch == "compact16":
        net = SRVGGNetCompact(num_conv=16, upscale=4)
    elif w.arch == "rrdb_x4":
        net = RRDBNet(scale=4)
    elif w.arch == "rrdb_x2":
        net = RRDBNet(scale=2)
    elif w.arch in ("edsr_x2", "edsr_x4"):
        net = EDSR(scale=w.native_scale)
        net.load_state_dict(load_edsr_state(weights_path), strict=True)
        return net.eval()
    else:
        raise ValueError(w.arch)
    ckpt = torch.load(weights_path, map_location="cpu", weights_only=True)
    state = ckpt.get("params_ema", ckpt.get("params", ckpt))
    net.load_state_dict(state, strict=True)
    return net.eval()


def build_for_scale(key: str, weights_path: str, scale: int) -> torch.nn.Module:
    """Network producing the requested output scale (x2 from an x4 net = x4 + 2x2 area downscale)."""
    net = build_network(key, weights_path)
    native = WEIGHTS[key].native_scale
    if scale == native:
        return net
    if native == 4 and scale == 2:
        return Downscale(net, 2).eval()
    raise ValueError(f"Cannot build x{scale} from {key} (native x{native})")
