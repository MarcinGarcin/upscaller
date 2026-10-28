"""Reference outputs of the classical resamplers (Pillow) for the inference-worker unit tests.

The Java ClassicalUpscaleEngine implements the same algorithm as Pillow's Image.resize (pixel-centre mapping,
clipped + renormalised taps, 22-bit fixed point, 8-bit intermediate) and must reproduce these files
(exactly for RGB, +-2 levels for the alpha channel round trip).

Usage: python scripts/make_resample_fixtures.py   (needs Pillow, numpy; output: inference-worker/src/test/resources/resample)
"""
import os

import numpy as np
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "..", "inference-worker", "src", "test", "resources", "resample")
FILTERS = {"nearest": Image.NEAREST, "bilinear": Image.BILINEAR, "bicubic": Image.BICUBIC, "lanczos": Image.LANCZOS}


def main():
    os.makedirs(OUT, exist_ok=True)
    rng = np.random.default_rng(42)
    # smooth gradient + noise + hard edges: exercises overshoot clipping and border handling
    yy, xx = np.mgrid[0:11, 0:17]
    rgb = np.stack([xx * 15, yy * 23, (xx + yy) * 9], axis=-1) + rng.integers(0, 40, (11, 17, 3))
    rgb[3:7, 5:9] = [255, 0, 0]
    rgb[:, 0] = [0, 0, 0]
    rgb = np.clip(rgb, 0, 255).astype(np.uint8)
    Image.fromarray(rgb, "RGB").save(os.path.join(OUT, "in_rgb.png"))

    ya, xa = np.mgrid[0:7, 0:9]
    rgba = np.zeros((7, 9, 4), dtype=np.uint8)
    rgba[..., 0] = np.clip(xa * 28 + rng.integers(0, 30, (7, 9)), 0, 255)
    rgba[..., 1] = np.clip(ya * 36, 0, 255)
    rgba[..., 2] = 200
    rgba[..., 3] = np.clip(xa * 30 + ya * 5, 0, 255)  # 0 .. 255 ramp
    Image.fromarray(rgba, "RGBA").save(os.path.join(OUT, "in_rgba.png"))

    for name, flt in FILTERS.items():
        for s in (2, 4):
            Image.open(os.path.join(OUT, "in_rgb.png")).resize((17 * s, 11 * s), flt).save(os.path.join(OUT, f"rgb_{name}_x{s}.png"))
            Image.open(os.path.join(OUT, "in_rgba.png")).resize((9 * s, 7 * s), flt).save(os.path.join(OUT, f"rgba_{name}_x{s}.png"))
    print("wrote", len(os.listdir(OUT)), "files to", os.path.abspath(OUT))


if __name__ == "__main__":
    main()
