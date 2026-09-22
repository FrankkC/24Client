import unittest

import numpy as np

from handcal import imageops as io
from handcal.detect import DetectConfig, detect_clock
from handcal.synth import _capsule, _disc, _blend


class HomographyTest(unittest.TestCase):
    def test_maps_corners(self):
        src = [(0, 0), (100, 0), (100, 50), (0, 50)]
        dst = [(10, 12), (210, 20), (190, 130), (5, 120)]
        h = io.solve_homography(src, dst)
        got = io.apply_homography(h, np.array(src, dtype=float))
        np.testing.assert_allclose(got, np.array(dst, dtype=float), atol=1e-9)

    def test_bilinear_plane(self):
        img = np.fromfunction(lambda y, x: 2.0 * x + 3.0 * y, (20, 30), dtype=np.float32)
        x = np.array([1.5, 10.25, 28.0])
        y = np.array([2.5, 7.75, 18.0])
        np.testing.assert_allclose(io.bilinear(img, x, y), 2 * x + 3 * y, rtol=1e-5)
        self.assertEqual(io.bilinear(img, np.array([-1.0]), np.array([0.0]))[0], 0.0)
        self.assertEqual(io.bilinear(img, np.array([29.5]), np.array([0.0]))[0], 0.0)


class DetectTest(unittest.TestCase):
    def _clock(self, angles, pitch=160, offset=(0.0, 0.0)):
        n = pitch
        img = np.full((n, n), 0.25, dtype=np.float32)
        yy, xx = np.mgrid[0:n, 0:n].astype(np.float32)
        cx, cy = n / 2 + offset[0], n / 2 + offset[1]
        rgb = img[..., None].repeat(3, axis=-1)
        _blend(rgb, _disc(xx, yy, cx, cy, 0.055 * pitch), (0.14, 0.14, 0.14))
        for a in angles:
            t = np.radians(a)
            tip = (cx + 0.44 * pitch * np.sin(t), cy - 0.44 * pitch * np.cos(t))
            tail = (cx - 0.06 * pitch * np.sin(t), cy + 0.06 * pitch * np.cos(t))
            _blend(rgb, _capsule(xx, yy, tail[0], tail[1], tip[0], tip[1], 0.022 * pitch), (0.92, 0.92, 0.92))
        return rgb[..., 0], n / 2, n / 2

    def test_two_hands(self):
        for angles in ((180, 90), (0, 180), (7.3, 274.6), (0, 20), (359.2, 89.5)):
            g, cx, cy = self._clock(angles)
            det = detect_clock(g, 0, 0, cx, cy, 160, DetectConfig(), side_px=6.0)
            self.assertEqual(len(det.peaks), 2, angles)
            got = [p.angle for p in det.peaks]
            for a in angles:
                d = min(abs((b - a + 180) % 360 - 180) for b in got)
                self.assertLess(d, 0.3, (angles, got))

    def test_close_hands_never_wrong(self):
        # Hands closer than the ridge blind zone may merge or vanish (the clock
        # is then flagged), but any reported angle must still be a real hand.
        for angles in ((0, 12), (0, 8), (45, 47)):
            g, cx, cy = self._clock(angles)
            det = detect_clock(g, 0, 0, cx, cy, 160, DetectConfig(), side_px=6.0)
            self.assertLessEqual(len(det.peaks), 2)
            for p in det.peaks:
                d = min(abs((p.angle - a + 180) % 360 - 180) for a in angles)
                self.assertLess(d, 1.5, (angles, p.angle))

    def test_overlapping_hands_give_one_peak(self):
        g, cx, cy = self._clock((45, 47))
        det = detect_clock(g, 0, 0, cx, cy, 160, DetectConfig(), side_px=6.0)
        self.assertEqual(len(det.peaks), 1)

    def test_offcentre_line_fit_beats_profile(self):
        g, cx, cy = self._clock((90, 180), offset=(2.5, -2.0))
        det = detect_clock(g, 0, 0, cx, cy, 160, DetectConfig(), side_px=6.0)
        self.assertEqual(len(det.peaks), 2)
        for p in det.peaks:
            want = 90 if abs(p.angle - 90) < 20 else 180
            self.assertLess(abs(p.angle_fit - want), 0.4)
            self.assertLess(abs(p.angle_fit - want), abs(p.angle_profile - want))


if __name__ == "__main__":
    unittest.main()
