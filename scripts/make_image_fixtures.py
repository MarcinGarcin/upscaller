"""Tiny image fixtures covering the input formats the upscaler must accept (T-023).

Written to inference-worker/src/test/resources/images and (a subset) task-service/src/test/resources/images.
Usage: python scripts/make_image_fixtures.py       (needs Pillow with WebP + JPEG support, numpy)

 quad_<fmt>      16x8 image with four flat quadrants: red | green on top, blue | yellow below
 orient_N.jpg    the same JPEG (stored 16x8) with EXIF orientation N = 1..8
 orient_N_expected.png   what a viewer shows for orient_N.jpg (Pillow's ImageOps.exif_transpose)
 gray.png        8-bit grayscale ramp (values must NOT be shifted by a colour-space conversion)
 gray16.png      16-bit grayscale ramp (8-bit value = high byte)
 rgb16.png       16-bit RGB (written by hand, Pillow cannot)
 rgba.png / la.png / palette_alpha.png / alpha.webp  transparency
"""
import os
import struct
import zlib

import numpy as np
from PIL import Image, ImageOps

ROOT = os.path.join(os.path.dirname(__file__), "..")
OUT = os.path.join(ROOT, "inference-worker", "src", "test", "resources", "images")
OUT_TASK = os.path.join(ROOT, "task-service", "src", "test", "resources", "images")
COLORS = {"tl": (255, 0, 0), "tr": (0, 200, 0), "bl": (0, 0, 255), "br": (255, 255, 0)}


def quad(w=16, h=8):
    a = np.zeros((h, w, 3), dtype=np.uint8)
    a[: h // 2, : w // 2] = COLORS["tl"]
    a[: h // 2, w // 2:] = COLORS["tr"]
    a[h // 2:, : w // 2] = COLORS["bl"]
    a[h // 2:, w // 2:] = COLORS["br"]
    return Image.fromarray(a, "RGB")


def png16_rgb(path, w, h):
    """16-bit RGB PNG whose 8-bit equivalent is the quad() image (value = byte * 257)."""
    q = np.asarray(quad(w, h)).astype(np.uint16) * 257
    raw = b"".join(b"\x00" + q[y].astype(">u2").tobytes() for y in range(h))

    def chunk(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 16, 2, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def main():
    for d in (OUT, OUT_TASK):
        os.makedirs(d, exist_ok=True)
    q = quad()
    q.save(os.path.join(OUT, "quad.png"))
    q.save(os.path.join(OUT, "quad.jpg"), quality=100, subsampling=0)
    q.save(os.path.join(OUT, "quad.webp"), lossless=True)
    q.save(os.path.join(OUT_TASK, "quad.webp"), lossless=True)
    q.save(os.path.join(OUT_TASK, "quad.jpg"), quality=100, subsampling=0)

    # CMYK JPEG (Adobe): the decoder must convert it to RGB
    cmyk = q.convert("CMYK")
    cmyk.save(os.path.join(OUT, "quad_cmyk.jpg"), quality=100)
    cmyk.save(os.path.join(OUT_TASK, "quad_cmyk.jpg"), quality=100)
    q.convert("RGB").save(os.path.join(OUT, "quad_cmyk_expected.png"))

    # EXIF orientation 1..8
    for n in range(1, 9):
        exif = Image.Exif()
        exif[0x0112] = n
        q.save(os.path.join(OUT, f"orient_{n}.jpg"), quality=100, subsampling=0, exif=exif)
        ImageOps.exif_transpose(Image.open(os.path.join(OUT, f"orient_{n}.jpg"))).convert("RGB") \
            .save(os.path.join(OUT, f"orient_{n}_expected.png"))

    ramp = np.tile(np.linspace(0, 255, 16).astype(np.uint8), (8, 1))
    Image.fromarray(ramp, "L").save(os.path.join(OUT, "gray.png"))
    ramp16 = (np.tile(np.linspace(0, 65535, 16), (8, 1))).astype(np.uint16)
    Image.fromarray(ramp16, "I;16").save(os.path.join(OUT, "gray16.png"))
    png16_rgb(os.path.join(OUT, "rgb16.png"), 16, 8)

    rgba = np.asarray(q.convert("RGBA")).copy()
    rgba[..., 3] = np.tile(np.linspace(0, 255, 16).astype(np.uint8), (8, 1))
    Image.fromarray(rgba, "RGBA").save(os.path.join(OUT, "rgba.png"))
    Image.fromarray(rgba, "RGBA").save(os.path.join(OUT, "alpha.webp"), lossless=True)
    la = np.stack([ramp, ramp[:, ::-1]], axis=-1)
    Image.fromarray(la, "LA").save(os.path.join(OUT, "la.png"))
    pal = q.convert("P", palette=Image.ADAPTIVE, colors=4)
    pal.info["transparency"] = 0
    pal.save(os.path.join(OUT, "palette_alpha.png"), transparency=0)
    print("wrote", len(os.listdir(OUT)), "+", len(os.listdir(OUT_TASK)), "files")


if __name__ == "__main__":
    main()
