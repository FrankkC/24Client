"""Draw expected vs detected hands on the rectified image, plus profile plots."""
from __future__ import annotations

import numpy as np
from PIL import Image, ImageDraw, ImageFont

from .calibrate import AMBIGUOUS, CONFIRM, CORRECT, MISSING, NODATA, OK

EXPECTED_COLOR = (0, 200, 255)
DETECTED_COLOR = (255, 150, 0)
STATUS_COLOR = {OK: (90, 230, 90), CORRECT: (255, 170, 0), CONFIRM: (255, 60, 60),
                AMBIGUOUS: (255, 80, 255), MISSING: (255, 60, 60), NODATA: (160, 160, 160)}


def _font(size):
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def _tip(cx, cy, angle_deg, length):
    t = np.radians(angle_deg)
    return cx + length * np.sin(t), cy - length * np.cos(t)


def draw_overlay(rect_rgb: np.ndarray, canonical, results, r_out_frac=0.42, detections=None) -> Image.Image:
    body = Image.fromarray(np.clip(rect_rgb * 255 + 0.5, 0, 255).astype(np.uint8))
    pitch = min(canonical.pitch, canonical.pitch_v)
    font = _font(max(10, int(pitch * 0.07)))
    img = Image.new("RGB", (body.width, body.height + font.size + 8), (20, 20, 30))
    img.paste(body, (0, 0))
    draw = ImageDraw.Draw(img)
    lw = max(2, int(pitch * 0.015))
    by_clock = {}
    for r in results:
        by_clock.setdefault((r.col, r.row), []).append(r)
    hubs = {(d.col, d.row): (d.cx, d.cy) for d in (detections or [])}
    for (col, row), hands in by_clock.items():
        cx, cy = hubs.get((col, row), canonical.hub(col, row))
        rr = r_out_frac * pitch
        gx, gy = canonical.hub(col, row)
        draw.ellipse([gx - 3, gy - 3, gx + 3, gy + 3], outline=(255, 255, 255), width=1)
        draw.ellipse([cx - 4, cy - 4, cx + 4, cy + 4], outline=DETECTED_COLOR, width=2)
        draw.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], outline=(120, 120, 120), width=1)
        for r in hands:
            draw.line([(cx, cy), _tip(cx, cy, r.expected, rr + 0.06 * pitch)], fill=EXPECTED_COLOR, width=lw)
        for r in hands:
            if r.detected is not None:
                draw.line([(cx, cy), _tip(cx, cy, r.detected, rr)], fill=DETECTED_COLOR, width=lw)
        labels = []
        for r in hands:
            if r.error is None:
                labels.append("%s: %s" % (r.label.split()[-1], r.status))
            else:
                labels.append("%s: %+.1f" % (r.label.split()[-1], r.error))
        worst = max(hands, key=lambda r: _severity(r.status))
        color = STATUS_COLOR.get(worst.status, (255, 255, 255))
        x0 = cx - 0.5 * canonical.pitch + 3
        draw.text((x0, cy + 0.5 * canonical.pitch_v - font.size - 2), "  ".join(labels), fill=color, font=font)
        draw.text((x0, cy - 0.5 * canonical.pitch_v + 2), "c%d r%d" % (col, row), fill=(200, 200, 200), font=font)
    legend = "cyan = expected (GETPOS)   orange = detected   text = detected - expected [deg]"
    draw.text((8, body.height + 4), legend, fill=(255, 255, 255), font=font)
    return img


def _severity(status):
    return {OK: 0, CORRECT: 1, NODATA: 2, MISSING: 3, CONFIRM: 4, AMBIGUOUS: 5}.get(status, 0)


def draw_profiles(detections, expected: dict) -> Image.Image:
    """One strip per clock: the polar profile (0..360 deg) with peaks and expected angles."""
    strip_h, width, gap = 56, 720, 6
    img = Image.new("RGB", (width + 120, len(detections) * (strip_h + gap)), (20, 20, 30))
    draw = ImageDraw.Draw(img)
    font = _font(11)
    for n, det in enumerate(detections):
        y0 = n * (strip_h + gap)
        draw.text((4, y0 + 2), "c%d r%d" % (det.col, det.row), fill=(220, 220, 220), font=font)
        draw.text((4, y0 + 18), "bg %.2f fg %.2f" % (det.bg, det.fg), fill=(150, 150, 150), font=font)
        x0 = 100
        if len(det.profile):
            pts = [(x0 + width * th / 360.0, y0 + strip_h - 2 - (strip_h - 6) * float(v))
                   for th, v in zip(det.thetas, det.profile)]
            draw.line(pts, fill=(200, 200, 200), width=1)
        for h in range(2):
            e = expected[(det.col, det.row, h)]
            x = x0 + width * e / 360.0
            draw.line([(x, y0), (x, y0 + strip_h)], fill=EXPECTED_COLOR, width=1)
        for p in det.peaks:
            x = x0 + width * p.angle / 360.0
            draw.line([(x, y0), (x, y0 + strip_h)], fill=DETECTED_COLOR, width=1)
            draw.text((x + 2, y0 + 2), "%.1f" % p.angle, fill=DETECTED_COLOR, font=font)
        if det.note:
            draw.text((x0 + 4, y0 + strip_h - 14), det.note, fill=(255, 80, 80), font=font)
    return img
