"""Per-clock hand angle detection on the rectified image.

1. Sample the grey image on a polar grid around the hub: angles 0..360 in
   `step_deg` steps, radii r_in..r_out (fractions of the pitch), 1 px apart.
2. Per sample "hand-ness": a ridge measure, sample minus the brighter of the
   two samples `ridge_offset` px to either side (same radius). A hand is a
   bright ridge, so it scores its full contrast; any smooth background
   (lighting gradient, specular blob on the plexiglass) scores about zero
   because both sides are as bright as the centre. The ridge is normalised
   by the clock's contrast (median vs 99.5th percentile of the samples) and
   clipped to [0,1].
3. Polar profile = mean hand-ness along each ray. Hands are peaks of height
   about 1. Keep local maxima above `min_strength` at least `min_sep_deg` apart.
4. Refine each peak twice: centroid of the half-max region of the profile
   (`angle_profile`), then a weighted principal-axis fit of the hand pixels in
   a sector around the peak (`angle_fit`). The line fit does not depend on
   the exact hub centre, which is the dominant error source of the polar
   method (1 px of centre error is about 1 deg at these radii).
"""
from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

from .geometry import COLS, ROWS, wrap
from .imageops import bilinear, circular_smooth

DEG = np.pi / 180.0


@dataclass
class DetectConfig:
    r_in: float = 0.14          # fraction of the pitch, start of the ray (beyond the hub cap)
    r_out: float = 0.42         # fraction of the pitch, end of the ray (inside the hand tip)
    step_deg: float = 0.5
    r_step_px: float = 1.0
    min_strength: float = 0.5   # peak height (0..1) to count as a hand
    min_sep_deg: float = 8.0
    min_contrast: float = 0.12  # foreground - background below this -> no data
    hand_width: float | None = 0.11    # hand width as a fraction of the pitch (Clock 24: 0.11 measured);
                                       # None = estimate it on the photo (needs a decent grid)
    ridge_offset: float | None = None  # sideways offset of the ridge test as a fraction of the pitch;
                                       # None = 1.3 x the hand half-width + 1.5 px
    ridge_gain: float = 0.5     # ridge equal to this fraction of the contrast counts as a full hand
    sector_deg: float = 15.0    # half-width of the sector used by the line fit
    smooth_bins: int = 3


@dataclass
class Peak:
    angle: float                     # final estimate (fit when available, else profile)
    strength: float
    angle_profile: float
    angle_fit: float | None
    axis_offset_px: float | None     # signed distance hub centre -> fitted hand line
    width_deg: float
    line: tuple | None = None        # (mx, my, ux, uy): a point on the hand axis and its unit direction (towards the tip)
    fit_r_min: float = 0.0           # inner radius used by the line fit (px)
    fit_n: int = 0                   # polar samples used by the line fit


@dataclass
class ClockDetection:
    col: int
    row: int
    cx: float
    cy: float
    peaks: list = field(default_factory=list)
    thetas: np.ndarray = field(default_factory=lambda: np.zeros(0))
    profile: np.ndarray = field(default_factory=lambda: np.zeros(0))
    bg: float = 0.0
    fg: float = 0.0
    note: str = ""
    side_px: float = 0.0
    hub_shift: float = 0.0           # px moved by the hub refinement
    hub_note: str = ""


def polar_samples(gray, cx, cy, r_in_px, r_out_px, step_deg, r_step_px, side_px=0.0):
    """Sample on the polar grid; with side_px also at +-side_px sideways (same radius)."""
    thetas = np.arange(0.0, 360.0, step_deg)
    radii = np.arange(r_in_px, r_out_px, r_step_px)
    th = (thetas * DEG)[:, None]
    x = cx + radii[None, :] * np.sin(th)
    y = cy - radii[None, :] * np.cos(th)
    centre = bilinear(gray, x, y)
    if side_px <= 0:
        return thetas, radii, x, y, centre, None
    dth = side_px / radii[None, :]
    sides = []
    for sign in (-1.0, 1.0):
        sx = cx + radii[None, :] * np.sin(th + sign * dth)
        sy = cy - radii[None, :] * np.cos(th + sign * dth)
        sides.append(bilinear(gray, sx, sy))
    return thetas, radii, x, y, centre, np.maximum(sides[0], sides[1])


def detect_clock(gray, col, row, cx, cy, pitch_px, cfg: DetectConfig, side_px=None) -> ClockDetection:
    if side_px is None:
        side_px = ridge_offset_px(cfg, pitch_px)
    thetas, radii, xs, ys, samples, sides = polar_samples(
        gray, cx, cy, cfg.r_in * pitch_px, cfg.r_out * pitch_px, cfg.step_deg, cfg.r_step_px,
        side_px=side_px)
    flat = samples.ravel()
    bg = float(np.median(flat))
    fg = float(np.percentile(flat, 99.5))
    det = ClockDetection(col, row, cx, cy, [], thetas, np.zeros_like(thetas), bg, fg)
    if fg - bg < cfg.min_contrast:
        det.note = "low contrast (%.2f)" % (fg - bg)
        return det
    soft = np.clip((samples - sides) / (cfg.ridge_gain * (fg - bg)), 0.0, 1.0)
    prof = soft.mean(axis=1)
    det.profile = prof
    smooth = circular_smooth(prof, cfg.smooth_bins)
    idx = find_peaks(smooth, cfg.min_strength, cfg.min_sep_deg / cfg.step_deg)
    peak_angles = [float(thetas[i]) for i in idx]
    for i in idx:
        others = [a for a in peak_angles if a != thetas[i]]
        det.peaks.append(refine_peak(i, thetas, radii, smooth, soft, xs, ys, cx, cy, others, cfg, side_px))
    det.peaks.sort(key=lambda p: -p.strength)
    return det


def detect_all(gray, canonical, cfg: DetectConfig, centres=None, refine_hubs=False) -> list[ClockDetection]:
    """Detect every clock. `centres` may override hub positions {(col,row): (x,y)}."""
    pitch = min(canonical.pitch, canonical.pitch_v)
    hubs = {}
    for row in range(ROWS):
        for col in range(COLS):
            hubs[(col, row)] = centres[(col, row)] if centres and (col, row) in centres else canonical.hub(col, row)
    side_px = ridge_offset_px(cfg, pitch, gray, hubs)
    out = []
    for row in range(ROWS):
        for col in range(COLS):
            cx, cy = hubs[(col, row)]
            if refine_hubs:
                from .hubs import refine_hub
                cx, cy, note = refine_hub(gray, cx, cy, pitch, cfg, side_px)
            det = detect_clock(gray, col, row, cx, cy, pitch, cfg, side_px=side_px)
            det.side_px = side_px
            det.hub_shift = float(np.hypot(cx - hubs[(col, row)][0], cy - hubs[(col, row)][1]))
            det.hub_note = note if refine_hubs else ""
            out.append(det)
    return out


def ridge_offset_px(cfg: DetectConfig, pitch_px, gray=None, hubs=None) -> float:
    """Sideways offset of the ridge test in px: explicit, from the hand width, or estimated."""
    if cfg.ridge_offset is not None:
        return cfg.ridge_offset * pitch_px
    if cfg.hand_width is not None:
        return 1.3 * cfg.hand_width * pitch_px / 2.0 + 1.5
    if gray is None:
        return 0.035 * pitch_px
    return 1.3 * estimate_hand_width(gray, hubs, pitch_px, cfg) / 2.0 + 1.5


def estimate_hand_width(gray, hubs, pitch_px, cfg: DetectConfig) -> float:
    """Median hand width in px over all clocks, from the ring at r_out (2 hands per clock)."""
    widths = []
    r = cfg.r_out * pitch_px
    for cx, cy in hubs.values():
        thetas, radii, xs, ys, samples, _ = polar_samples(gray, cx, cy, r, r + 1.0, cfg.step_deg, 1.0)
        ring = samples[:, 0]
        bg = float(np.median(ring))
        fg = float(np.percentile(ring, 99.0))
        if fg - bg < cfg.min_contrast:
            continue
        bright = (ring - bg) / (fg - bg) > 0.5
        if bright.all() or not bright.any():
            continue
        # rotate so that the ring starts on a dark bin, then measure each bright run
        start = int(np.argmin(bright))
        rolled = np.roll(bright, -start)
        run = 0
        for b in rolled:
            if b:
                run += 1
            elif run:
                widths.append(run * np.radians(cfg.step_deg) * r)
                run = 0
        if run:
            widths.append(run * np.radians(cfg.step_deg) * r)
    widths = [w for w in widths if w > 2.0]
    return float(np.median(widths)) if widths else 0.04 * pitch_px


def find_peaks(smooth, min_strength, min_sep_bins):
    n = len(smooth)
    left = np.roll(smooth, 1)
    right = np.roll(smooth, -1)
    cand = np.where((smooth >= left) & (smooth >= right) & (smooth >= min_strength))[0]
    cand = sorted(cand.tolist(), key=lambda i: -smooth[i])
    kept = []
    for i in cand:
        if all(_circ_dist(i, j, n) >= min_sep_bins for j in kept):
            kept.append(i)
    return kept


def _circ_dist(i, j, n):
    d = abs(i - j) % n
    return min(d, n - d)


def refine_peak(i, thetas, radii, smooth, soft, xs, ys, cx, cy, others, cfg: DetectConfig, side_px=0.0) -> Peak:
    n = len(smooth)
    step = float(thetas[1] - thetas[0])
    peak_val = float(smooth[i])
    half = 0.5 * peak_val
    lo = 0
    while lo < n // 4 and smooth[(i - lo - 1) % n] > half:
        lo += 1
    hi = 0
    while hi < n // 4 and smooth[(i + hi + 1) % n] > half:
        hi += 1
    offs = np.arange(-lo, hi + 1)
    vals = smooth[(i + offs) % n] - half
    centroid = float(np.sum(offs * vals) / np.sum(vals)) if np.sum(vals) > 0 else 0.0
    angle_profile = (float(thetas[i]) + centroid * step) % 360.0
    width = (lo + hi + 1) * step

    # Sector for the line fit: half way to the nearest other peak. When that
    # peak is close, the two hands share pixels near the hub, so only keep the
    # radii at which the hands are separated by more than the hand width.
    half_sector = cfg.sector_deg
    nearest = 360.0
    for a in others:
        d = abs(wrap(a - float(thetas[i])))
        nearest = min(nearest, d)
        half_sector = min(half_sector, max(d / 2.0 - 1.0, 2.0))
    k = int(round(half_sector / step))
    sel = (i + np.arange(-k, k + 1)) % n
    # Radii at which the sideways ridge samples of this hand could touch the
    # other hand are excluded from the fit (the ridge kills weight asymmetrically there).
    rad_mask = np.ones(radii.shape, dtype=bool)
    r_min = float(radii[0])
    if nearest < 90.0:
        outer = soft[sel][:, -1]
        half_w_px = 0.5 * float((outer > 0.5).sum()) * np.radians(step) * float(radii[-1])
        half_w_px = max(half_w_px, (side_px - 1.5) / 1.3)   # photo-wide estimate as a floor
        r_min = 1.5 * (side_px + half_w_px + 2.0) / max(np.sin(np.radians(nearest)), 1e-6)
        rad_mask = radii >= r_min
    # Two passes: the second re-centres the sector on the first fit so that the
    # sector clips the hand symmetrically (matters only when hands are close).
    angle_fit = offset = line = None
    centre = angle_profile
    if rad_mask.sum() >= max(5, 0.3 * len(radii)):   # else: too short a span, keep the profile estimate
        for _ in range(2):
            c_bin = int(round(centre / step)) % n
            sel = (c_bin + np.arange(-k, k + 1)) % n
            fit = fit_line(xs[sel][:, rad_mask].ravel(), ys[sel][:, rad_mask].ravel(),
                           soft[sel][:, rad_mask].ravel(), cx, cy, centre)
            if fit[0] is None:
                break
            angle_fit, offset, line = fit
            centre = angle_fit
    angle = angle_fit if angle_fit is not None else angle_profile
    return Peak(angle, peak_val, angle_profile, angle_fit, offset, width,
                fit_r_min=r_min, fit_n=int(rad_mask.sum()) * (2 * k + 1) if angle_fit is not None else 0,
                line=line)


def fit_line(xs, ys, w, cx, cy, ref_angle, min_weight=10.0):
    """Weighted principal axis of the points -> (clock angle, signed hub offset, line)."""
    sw = float(w.sum())
    if sw < min_weight:
        return None, None, None
    mx = float((w * xs).sum() / sw)
    my = float((w * ys).sum() / sw)
    dx = xs - mx
    dy = ys - my
    sxx = float((w * dx * dx).sum())
    syy = float((w * dy * dy).sum())
    sxy = float((w * dx * dy).sum())
    phi = 0.5 * np.arctan2(2.0 * sxy, sxx - syy)
    ux, uy = float(np.cos(phi)), float(np.sin(phi))
    angle = float(np.degrees(np.arctan2(ux, -uy))) % 360.0      # image x right, y down
    if abs(wrap(angle - ref_angle)) > 90.0:
        angle = (angle + 180.0) % 360.0
        ux, uy = -ux, -uy
    offset = (cx - mx) * uy - (cy - my) * ux
    return angle, float(offset), (mx, my, ux, uy)
