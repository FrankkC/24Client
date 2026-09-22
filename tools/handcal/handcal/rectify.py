"""4-point rectification of the photo into a canonical face space.

The user taps the hub (axis cap) of the four corner clocks, in the order
top-left (0,0), top-right (7,0), bottom-right (7,2), bottom-left (0,2).
Because the taps are on the hub caps, the mapped plane is the plane of the
hands, so parallax between face and hands does not enter the geometry.

Canonical space: hub of clock (col,row) at (P/2 + col*P, Pv/2 + row*Pv) where
P is the horizontal pitch in canonical pixels and Pv = P * ratio. The ratio
defaults to the one measured from the taps (exact for a frontal shot; in the
SETZERO pose all hands sit at multiples of 90 deg, where a small aspect error
has no first-order effect on the measured angle).
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from .geometry import COLS, ROWS
from .imageops import apply_homography, bilinear, solve_homography


@dataclass
class Canonical:
    pitch: float
    ratio: float = 1.0

    @property
    def pitch_v(self) -> float:
        return self.pitch * self.ratio

    @property
    def width(self) -> int:
        return int(round(COLS * self.pitch))

    @property
    def height(self) -> int:
        return int(round(ROWS * self.pitch_v))

    def hub(self, col: int, row: int) -> tuple[float, float]:
        return 0.5 * self.pitch + col * self.pitch, 0.5 * self.pitch_v + row * self.pitch_v

    def corners(self) -> np.ndarray:
        return np.array([self.hub(0, 0), self.hub(COLS - 1, 0),
                         self.hub(COLS - 1, ROWS - 1), self.hub(0, ROWS - 1)], dtype=np.float64)


def pitch_from_taps(corners) -> tuple[float, float]:
    """Image pixels per pitch (horizontal, vertical) from the 4 corner taps."""
    c = np.asarray(corners, dtype=np.float64)
    h = (np.linalg.norm(c[1] - c[0]) + np.linalg.norm(c[2] - c[3])) / 2.0 / (COLS - 1)
    v = (np.linalg.norm(c[3] - c[0]) + np.linalg.norm(c[2] - c[1])) / 2.0 / (ROWS - 1)
    return float(h), float(v)


def rectify(rgb: np.ndarray, corners, pitch: float | None = None,
            ratio: float | None = None, max_pitch: float = 600.0):
    """Return (rectified RGB float image, Canonical, H canonical->image)."""
    h_px, v_px = pitch_from_taps(corners)
    if ratio is None:
        ratio = v_px / h_px
    if pitch is None:
        pitch = float(min(round(h_px), max_pitch))
    can = Canonical(pitch, ratio)
    hom = solve_homography(can.corners(), np.asarray(corners, dtype=np.float64))
    gx, gy = np.meshgrid(np.arange(can.width, dtype=np.float64),
                         np.arange(can.height, dtype=np.float64))
    pts = apply_homography(hom, np.stack([gx, gy], axis=-1))
    rect = bilinear(rgb, pts[..., 0], pts[..., 1])
    return rect, can, hom
