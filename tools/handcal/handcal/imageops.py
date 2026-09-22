"""Minimal image primitives (numpy only) that port directly to Android.

- solve_homography: the 4-point mapping Matrix.setPolyToPoly computes.
- bilinear: Bitmap.getPixel with bilinear interpolation.
"""
from __future__ import annotations

import numpy as np
from PIL import Image


def load_gray_and_rgb(path: str):
    im = Image.open(path)
    im = _apply_exif_orientation(im).convert("RGB")
    rgb = np.asarray(im, dtype=np.float32) / 255.0
    return to_gray(rgb), rgb


def _apply_exif_orientation(im: Image.Image) -> Image.Image:
    try:
        from PIL import ImageOps
        return ImageOps.exif_transpose(im)
    except Exception:
        return im


def to_gray(rgb: np.ndarray) -> np.ndarray:
    return (0.299 * rgb[..., 0] + 0.587 * rgb[..., 1] + 0.114 * rgb[..., 2]).astype(np.float32)


def save_rgb(path: str, rgb: np.ndarray, quality: int = 92):
    arr = np.clip(rgb * 255.0 + 0.5, 0, 255).astype(np.uint8)
    Image.fromarray(arr).save(path, quality=quality)


def solve_homography(src, dst) -> np.ndarray:
    """3x3 H such that dst ~ H @ [src, 1] for the 4 point pairs.

    Same mapping as android.graphics.Matrix.setPolyToPoly(src, 0, dst, 0, 4).
    """
    src = np.asarray(src, dtype=np.float64)
    dst = np.asarray(dst, dtype=np.float64)
    a = []
    b = []
    for (u, v), (x, y) in zip(src, dst):
        a.append([u, v, 1, 0, 0, 0, -x * u, -x * v])
        b.append(x)
        a.append([0, 0, 0, u, v, 1, -y * u, -y * v])
        b.append(y)
    h = np.linalg.solve(np.array(a), np.array(b))
    return np.array([[h[0], h[1], h[2]], [h[3], h[4], h[5]], [h[6], h[7], 1.0]])


def apply_homography(h: np.ndarray, pts: np.ndarray) -> np.ndarray:
    pts = np.asarray(pts, dtype=np.float64)
    ones = np.ones(pts.shape[:-1] + (1,))
    q = np.concatenate([pts, ones], axis=-1) @ h.T
    return q[..., :2] / q[..., 2:3]


def bilinear(img: np.ndarray, x: np.ndarray, y: np.ndarray) -> np.ndarray:
    """Sample img (H,W) or (H,W,C) at float coords; outside the image -> 0."""
    hgt, wid = img.shape[:2]
    x0 = np.floor(x).astype(np.int64)
    y0 = np.floor(y).astype(np.int64)
    fx = (x - x0).astype(np.float32)
    fy = (y - y0).astype(np.float32)
    valid = (x0 >= 0) & (y0 >= 0) & (x0 < wid - 1) & (y0 < hgt - 1)
    x0 = np.clip(x0, 0, wid - 2)
    y0 = np.clip(y0, 0, hgt - 2)
    if img.ndim == 3:
        fx = fx[..., None]
        fy = fy[..., None]
        valid = valid[..., None]
    p00 = img[y0, x0]
    p01 = img[y0, x0 + 1]
    p10 = img[y0 + 1, x0]
    p11 = img[y0 + 1, x0 + 1]
    out = (p00 * (1 - fx) * (1 - fy) + p01 * fx * (1 - fy)
           + p10 * (1 - fx) * fy + p11 * fx * fy)
    return np.where(valid, out, 0).astype(np.float32)


def circular_smooth(v: np.ndarray, width: int) -> np.ndarray:
    """Box filter on a circular 1-D array."""
    if width <= 1:
        return v.copy()
    k = width // 2
    out = np.zeros_like(v)
    for d in range(-k, k + 1):
        out += np.roll(v, d)
    return out / (2 * k + 1)


def save_pgm(path: str, gray: np.ndarray):
    """Write a binary 8-bit PGM, the simplest format a JVM test can read without AWT."""
    arr = np.clip(gray * 255.0 + 0.5, 0, 255).astype(np.uint8)
    with open(path, "wb") as f:
        f.write(b"P5\n%d %d\n255\n" % (arr.shape[1], arr.shape[0]))
        f.write(arr.tobytes())
