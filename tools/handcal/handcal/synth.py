"""Synthetic 'photos' of the clock in SETZERO pose with known hand errors.

Used to measure the precision of the pipeline before real photos exist:
white capsule hands with a short tail, dark hub cap, soft shadows, matte
anthracite face, perspective, lighting gradient, specular blobs, blur, sensor
noise and JPEG compression. Every number here is a guess to be replaced by
measurements on real photos; the pipeline itself takes them from the taps.
"""
from __future__ import annotations

import json
from dataclasses import asdict, dataclass, field

import numpy as np
from PIL import Image, ImageFilter

from .geometry import COLS, ROWS, all_hands, wrap, zero_pose
from .imageops import apply_homography, bilinear, solve_homography


@dataclass
class SynthSpec:
    name: str = "frontal"
    seed: int = 1
    frame_mm: tuple = (733.0, 533.0)
    pitch_x: float = 91.6
    pitch_y: float = 91.6
    hand_len: float = 40.0          # mm hub -> tip
    hand_tail: float = 6.0          # mm behind the hub
    hand_w: float = 4.0             # mm
    hub_r: float = 5.0              # mm, dark cap under the hands
    tip_r: float = 1.5              # mm, shaft tip over the hands
    world_scale: float = 3.0        # world raster px per mm
    photo_size: tuple = (3000, 2000)
    cam_yaw: float = 0.0            # deg, camera to the side of the face
    cam_pitch: float = 0.0          # deg, camera above/below
    cam_roll: float = 0.0           # deg, phone rotated about the optical axis
    cam_fill: float = 0.8           # frame width as a fraction of the photo width (frontal)
    cam_dist_mm: float = 2000.0
    gradient: tuple = (0.85, 0.25, -0.1)   # L = a + b*x/W + c*y/H
    n_blobs: int = 0
    blob_amp: float = 0.35
    blob_sigma: tuple = (60.0, 160.0)
    exposure: float = 1.0
    noise: float = 0.02
    blur: float = 0.8
    jpeg_q: int = 88
    tap_noise_px: float = 3.0
    jitter_deg: float = 0.7
    n_drift: int = 12
    drift_range: tuple = (3.0, 40.0)
    big_error: tuple | None = ((2, 4, 1), 120.0)   # ((col,row,hand), error)
    overlap_clock: tuple | None = (1, 2)           # hand B moved onto hand A


SCENARIOS = {
    "frontal": SynthSpec(name="frontal", seed=1, cam_yaw=3.0, cam_pitch=2.0, cam_roll=1.0, tap_noise_px=2.0),
    "tilted-reflections": SynthSpec(
        name="tilted-reflections", seed=2, cam_yaw=22.0, cam_pitch=12.0, cam_roll=3.0,
        gradient=(0.7, 0.45, 0.05), n_blobs=6, blob_amp=0.45, tap_noise_px=4.0),
    "dim-noisy": SynthSpec(
        name="dim-noisy", seed=3, cam_yaw=-8.0, cam_pitch=5.0, cam_roll=-2.0,
        exposure=0.5, noise=0.05, blur=1.5, jpeg_q=75, tap_noise_px=3.0),
    "lowres": SynthSpec(
        name="lowres", seed=4, photo_size=(1536, 2040), cam_fill=0.7,
        cam_yaw=5.0, cam_pitch=-4.0, cam_roll=1.5, tap_noise_px=2.0),
    "nonsquare-pitch": SynthSpec(
        name="nonsquare-pitch", seed=5, pitch_y=110.0, cam_yaw=6.0, cam_pitch=3.0, tap_noise_px=3.0),
}


def frame_corners_px(spec: SynthSpec) -> np.ndarray:
    """Pinhole projection of the frame corners: TL, TR, BR, BL in photo pixels."""
    fw, fh = spec.frame_mm
    pw, ph = spec.photo_size
    corners = np.array([[-fw / 2, -fh / 2, 0], [fw / 2, -fh / 2, 0], [fw / 2, fh / 2, 0], [-fw / 2, fh / 2, 0]])
    y, pt, r = np.radians([spec.cam_yaw, spec.cam_pitch, spec.cam_roll])
    ry = np.array([[np.cos(y), 0, np.sin(y)], [0, 1, 0], [-np.sin(y), 0, np.cos(y)]])
    rx = np.array([[1, 0, 0], [0, np.cos(pt), -np.sin(pt)], [0, np.sin(pt), np.cos(pt)]])
    rz = np.array([[np.cos(r), -np.sin(r), 0], [np.sin(r), np.cos(r), 0], [0, 0, 1]])
    cam = corners @ (rz @ rx @ ry).T + np.array([0, 0, spec.cam_dist_mm])
    f = spec.cam_fill * ph * spec.cam_dist_mm / fh
    return np.stack([pw / 2 + f * cam[:, 0] / cam[:, 2], ph / 2 + f * cam[:, 1] / cam[:, 2]], axis=1)


def make_truth(spec: SynthSpec, rng: np.random.Generator):
    """Ground-truth physical angles = zero pose + injected errors."""
    expected = zero_pose()
    truth = {k: (v + rng.normal(0.0, spec.jitter_deg)) % 360.0 for k, v in expected.items()}
    special = set()
    if spec.big_error:
        key, err = spec.big_error
        truth[key] = (expected[key] + err) % 360.0
        special.add(key)
    if spec.overlap_clock:
        c, r = spec.overlap_clock
        special.update({(c, r, 0), (c, r, 1)})
    pool = [k for k in all_hands() if k not in special]
    drift = [pool[i] for i in rng.choice(len(pool), size=spec.n_drift, replace=False)]
    for key in drift:
        mag = rng.uniform(*spec.drift_range)
        truth[key] = (expected[key] + mag * rng.choice([-1.0, 1.0])) % 360.0
    if spec.overlap_clock:
        c, r = spec.overlap_clock
        truth[(c, r, 1)] = (truth[(c, r, 0)] + rng.normal(0.0, 0.5)) % 360.0
    return expected, truth


def _capsule(xx, yy, x0, y0, x1, y1, half_w):
    dx, dy = x1 - x0, y1 - y0
    l2 = dx * dx + dy * dy
    t = np.clip(((xx - x0) * dx + (yy - y0) * dy) / l2, 0.0, 1.0)
    d = np.hypot(xx - (x0 + t * dx), yy - (y0 + t * dy))
    return np.clip(half_w + 0.5 - d, 0.0, 1.0)


def _disc(xx, yy, cx, cy, r):
    return np.clip(r + 0.5 - np.hypot(xx - cx, yy - cy), 0.0, 1.0)


def _blend(patch, cov, color, alpha=1.0):
    a = (cov * alpha)[..., None]
    patch[:] = patch * (1.0 - a) + np.asarray(color, dtype=np.float32) * a


def hub_mm(spec: SynthSpec, col: int, row: int):
    mx = (spec.frame_mm[0] - (COLS - 1) * spec.pitch_x) / 2.0
    my = (spec.frame_mm[1] - (ROWS - 1) * spec.pitch_y) / 2.0
    return mx + col * spec.pitch_x, my + row * spec.pitch_y


def render_world(spec: SynthSpec, truth: dict, rng: np.random.Generator) -> np.ndarray:
    s = spec.world_scale
    w = int(round(spec.frame_mm[0] * s))
    h = int(round(spec.frame_mm[1] * s))
    world = np.full((h, w, 3), 0.24, dtype=np.float32)
    world += rng.normal(0.0, 0.008, size=world.shape).astype(np.float32)
    ext = int((spec.hand_len + 12.0) * s)
    hand_colors = ((0.90, 0.90, 0.88), (0.94, 0.94, 0.92))
    shadow = np.array([1.2, 2.0]) * s
    for row in range(ROWS):
        for col in range(COLS):
            cx_mm, cy_mm = hub_mm(spec, col, row)
            cx, cy = cx_mm * s, cy_mm * s
            x0, y0 = max(0, int(cx) - ext), max(0, int(cy) - ext)
            x1, y1 = min(w, int(cx) + ext), min(h, int(cy) + ext)
            patch = world[y0:y1, x0:x1]
            yy, xx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
            segs = []
            for hand in range(2):
                t = np.radians(truth[(col, row, hand)])
                tip = (cx + spec.hand_len * s * np.sin(t), cy - spec.hand_len * s * np.cos(t))
                tail = (cx - spec.hand_tail * s * np.sin(t), cy + spec.hand_tail * s * np.cos(t))
                segs.append((tail, tip))
            for (tail, tip) in segs:
                cov = _capsule(xx, yy, tail[0] + shadow[0], tail[1] + shadow[1],
                               tip[0] + shadow[0], tip[1] + shadow[1], spec.hand_w * s / 2 + 1.0)
                _blend(patch, cov, (0.13, 0.13, 0.135), alpha=0.55)
            if spec.hub_r > 0:
                _blend(patch, _disc(xx, yy, cx, cy, spec.hub_r * s), (0.14, 0.14, 0.15))
            for hand, (tail, tip) in enumerate(segs):
                cov = _capsule(xx, yy, tail[0], tail[1], tip[0], tip[1], spec.hand_w * s / 2)
                _blend(patch, cov, hand_colors[hand])
            if spec.tip_r > 0:
                _blend(patch, _disc(xx, yy, cx, cy, spec.tip_r * s), (0.40, 0.40, 0.42))
    return world


def render_photo(spec: SynthSpec, world: np.ndarray, rng: np.random.Generator):
    """Warp the world raster into a photo. Returns (uint8 RGB, exact taps, noisy taps)."""
    s = spec.world_scale
    wh, ww = world.shape[:2]
    h_wp = solve_homography([(0, 0), (ww, 0), (ww, wh), (0, wh)], frame_corners_px(spec))
    h_pw = np.linalg.inv(h_wp)
    pw, ph = spec.photo_size
    gx, gy = np.meshgrid(np.arange(pw, dtype=np.float64), np.arange(ph, dtype=np.float64))
    wpts = apply_homography(h_pw, np.stack([gx, gy], axis=-1))
    wx, wy = wpts[..., 0], wpts[..., 1]
    inside = (wx >= 0) & (wx < ww - 1) & (wy >= 0) & (wy < wh - 1)
    photo = bilinear(world, wx, wy)
    wall = 0.62 + 0.08 * (gy / ph)
    photo = np.where(inside[..., None], photo, np.stack([wall, wall * 0.98, wall * 0.95], axis=-1).astype(np.float32))
    a, b, c = spec.gradient
    light = (a + b * gx / pw + c * gy / ph).astype(np.float32)
    photo *= light[..., None]
    for _ in range(spec.n_blobs):
        bx = rng.uniform(0.1, 0.9) * ww
        by = rng.uniform(0.1, 0.9) * wh
        px, py = apply_homography(h_wp, np.array([[bx, by]]))[0]
        sig = rng.uniform(*spec.blob_sigma)
        g = np.exp(-((gx - px) ** 2 + (gy - py) ** 2) / (2 * sig * sig)).astype(np.float32)
        photo += (spec.blob_amp * g * inside)[..., None]
    photo *= spec.exposure
    img = Image.fromarray(np.clip(photo * 255.0 + 0.5, 0, 255).astype(np.uint8))
    if spec.blur > 0:
        img = img.filter(ImageFilter.GaussianBlur(radius=spec.blur))
    arr = np.asarray(img, dtype=np.float32) / 255.0
    arr += rng.normal(0.0, spec.noise, size=arr.shape).astype(np.float32)
    arr = np.clip(arr * 255.0 + 0.5, 0, 255).astype(np.uint8)
    taps = []
    for col, row in ((0, 0), (COLS - 1, 0), (COLS - 1, ROWS - 1), (0, ROWS - 1)):
        mx, my = hub_mm(spec, col, row)
        taps.append(apply_homography(h_wp, np.array([[mx * s, my * s]]))[0])
    taps = np.array(taps)
    noisy = taps + rng.uniform(-spec.tap_noise_px, spec.tap_noise_px, size=taps.shape)
    return arr, taps, noisy


def generate(spec: SynthSpec, out_dir: str):
    """Write photo.jpg, truth.json and taps.txt into out_dir; return their paths."""
    import os
    os.makedirs(out_dir, exist_ok=True)
    rng = np.random.default_rng(spec.seed)
    expected, truth = make_truth(spec, rng)
    world = render_world(spec, truth, rng)
    photo, taps, noisy = render_photo(spec, world, rng)
    photo_path = os.path.join(out_dir, "photo.jpg")
    Image.fromarray(photo).save(photo_path, quality=spec.jpeg_q)
    meta = {
        "spec": {k: (list(v) if isinstance(v, tuple) else v) for k, v in asdict(spec).items()},
        "truth": {"%d,%d,%d" % k: v for k, v in truth.items()},
        "expected": {"%d,%d,%d" % k: v for k, v in expected.items()},
        "taps_exact": taps.tolist(),
        "taps": noisy.tolist(),
    }
    with open(os.path.join(out_dir, "truth.json"), "w") as f:
        json.dump(meta, f, indent=1)
    with open(os.path.join(out_dir, "taps.txt"), "w") as f:
        f.write(" ".join("%.1f,%.1f" % (x, y) for x, y in noisy) + "\n")
    return photo_path, meta
