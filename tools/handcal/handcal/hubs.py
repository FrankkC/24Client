"""Find the hub (axis) of a clock from a rough position.

The hands have a rounded end centred on the axis and a square tip. Given a
rough hub (a tap, or the grid position), the hands are detected from there and
the hub is re-estimated:
- two hands at different angles: intersection of their fitted axes;
- one bar (hands overlapping or opposite): along the bar's axis, either the
  centre of the gap between the two hands (opposite) or the rounded base end
  plus half a hand width (overlapping).
`search_hub` first scans a small grid of candidate centres for the one whose
polar profile has the sharpest hands, to survive taps off by ~0.2 pitch.
"""
from __future__ import annotations

import numpy as np

from .detect import DetectConfig, detect_clock, polar_samples
from .geometry import wrap
from .imageops import bilinear


def search_hub(gray, cx, cy, pitch, cfg: DetectConfig, side_px, radius=0.2, step=0.04):
    """Coarse grid search around (cx, cy); returns the best (x, y, score)."""
    best = (cx, cy, -1.0)
    offs = np.arange(-radius, radius + 1e-9, step) * pitch
    coarse = DetectConfig(**{**cfg.__dict__, "step_deg": 2.0, "r_step_px": 2.0})
    for dy in offs:
        for dx in offs:
            det = detect_clock(gray, 0, 0, cx + dx, cy + dy, pitch, coarse, side_px=side_px)
            if not det.peaks:
                continue
            score = sum(p.strength for p in det.peaks[:2])
            if score > best[2]:
                best = (cx + dx, cy + dy, score)
    return best


def refine_hub(gray, cx, cy, pitch, cfg: DetectConfig, side_px, iterations=2):
    """Fine refinement from a rough hub. Returns (x, y, note)."""
    hand_w = max(4.0, (side_px - 1.5) / 1.3 * 2.0)
    x, y = float(cx), float(cy)
    note = ""
    for _ in range(iterations):
        det = detect_clock(gray, 0, 0, x, y, pitch, cfg, side_px=side_px)
        lines = [p.line for p in det.peaks[:2] if p.line is not None]
        if not lines:
            return float(cx), float(cy), "hub: no hand found, tap kept"
        if len(lines) == 2 and abs(wrap(det.peaks[0].angle - det.peaks[1].angle)) > 25.0 \
                and abs(abs(wrap(det.peaks[0].angle - det.peaks[1].angle)) - 180.0) > 25.0:
            nx, ny = _intersect(lines[0], lines[1])
        else:
            nx, ny, note = _along_bar(gray, lines[0], x, y, pitch, det.bg, det.fg, hand_w)
        if np.hypot(nx - x, ny - y) > 0.3 * pitch:
            return float(cx), float(cy), "hub: refinement moved too far, tap kept"
        x, y = nx, ny
    return x, y, note


def _intersect(l1, l2):
    (x1, y1, u1x, u1y), (x2, y2, u2x, u2y) = l1, l2
    # x1 + t*u1 = x2 + s*u2
    a = np.array([[u1x, -u2x], [u1y, -u2y]])
    b = np.array([x2 - x1, y2 - y1])
    t, _ = np.linalg.solve(a, b)
    return float(x1 + t * u1x), float(y1 + t * u1y)


def _along_bar(gray, line, x, y, pitch, bg, fg, hand_w):
    """Hub on a single bar, using the tap as a prior (it is within ~0.2 pitch of the hub).

    Along the bar axis, bright runs are hands. A run about one pitch long is a
    pair of opposite hands: the hub is its middle. A run about half a pitch
    long is one bar (one hand, or two overlapping): the rounded base is the
    end nearest to the tap and the hub is half a hand width inside it. A tap
    inside a short gap between two half-pitch runs is on the hub of opposite
    hands whose rounded ends do not quite meet.
    """
    mx, my, ux, uy = line
    t0 = (x - mx) * ux + (y - my) * uy
    ss = np.arange(-0.8 * pitch, 0.8 * pitch, 1.0)
    px = mx + (t0 + ss) * ux
    py = my + (t0 + ss) * uy
    vals = np.zeros_like(ss)
    for k in (-0.2, 0.0, 0.2):
        vals += bilinear(gray, px - k * hand_w * uy, py + k * hand_w * ux)
    vals /= 3.0
    bright = vals > (bg + 0.5 * (fg - bg))
    runs = [(ss[a], ss[b - 1]) for a, b in _runs(bright)]
    if not runs:
        return x, y, "hub: bar not found"

    def at(s):
        return float(mx + (t0 + s) * ux), float(my + (t0 + s) * uy)

    inside = [r for r in runs if r[0] <= 0.0 <= r[1]]
    if inside:
        lo, hi = inside[0]
        length = hi - lo
        if length > 0.75 * pitch:
            return (*at((lo + hi) / 2.0), "")
        if length < 0.25 * pitch:
            return x, y, "hub: bar too short"
        s_hub = lo + hand_w / 2.0 if abs(lo) <= abs(hi) else hi - hand_w / 2.0
        return (*at(s_hub), "")
    # tap in a gap: hub of opposite hands if both neighbours are hands
    before = [r for r in runs if r[1] < 0.0]
    after = [r for r in runs if r[0] > 0.0]
    if before and after:
        b, a = before[-1], after[0]
        if (a[0] - b[1]) < 0.15 * pitch and (b[1] - b[0]) > 0.3 * pitch and (a[1] - a[0]) > 0.3 * pitch:
            return (*at((b[1] + a[0]) / 2.0), "")
    # tap just outside the base of a single bar
    nearest = min(runs, key=lambda r: min(abs(r[0]), abs(r[1])))
    lo, hi = nearest
    if (hi - lo) < 0.25 * pitch or (hi - lo) > 0.75 * pitch:
        return x, y, "hub: no bar at the tap"
    s_hub = lo + hand_w / 2.0 if abs(lo) <= abs(hi) else hi - hand_w / 2.0
    return (*at(s_hub), "")


def _runs(mask):
    runs = []
    start = None
    for i, m in enumerate(mask):
        if m and start is None:
            start = i
        elif not m and start is not None:
            runs.append((start, i))
            start = None
    if start is not None:
        runs.append((start, len(mask)))
    return [r for r in runs if r[1] - r[0] >= 5]
