package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Per-clock hand angle detection on the rectified image.
 * Port of tools/handcal/handcal/detect.py (see its docstring for the method):
 * polar sampling around the hub, ridge measure per sample, polar profile, peaks,
 * centroid refinement, then a weighted principal-axis line fit per hand.
 */
public final class HandDetector {

    public static final class Config {
        public double rIn = 0.14;
        public double rOut = 0.38;
        public double stepDeg = 0.5;
        public double rStepPx = 1.0;
        public double minStrength = 0.5;
        public double minSepDeg = 8.0;
        public double minContrast = 0.12;
        public double handWidth = 0.11;    // fraction of the pitch
        public double ridgeOffset = -1;    // fraction of the pitch, <= 0: from the hand width
        public double ridgeGain = 0.5;
        public double sectorDeg = 15.0;
        public int smoothBins = 3;

        public double ridgeOffsetPx(double pitch) {
            if (ridgeOffset > 0) {
                return ridgeOffset * pitch;
            }
            return 1.3 * handWidth * pitch / 2.0 + 1.5;
        }

        public double handWidthPx(double pitch) {
            return handWidth * pitch;
        }
    }

    public static final class Peak {
        public double angle;
        public double strength;
        public double angleProfile;
        public double angleFit = Double.NaN;
        public double axisOffsetPx = Double.NaN;
        public double widthDeg;
        /** {mx, my, ux, uy}: a point on the hand axis and the unit direction towards the tip; null if no fit. */
        public double[] line;
        public double fitRMin;
    }

    public static final class ClockDetection {
        public int col, row;
        public double cx, cy;
        public final List<Peak> peaks = new ArrayList<>();
        public double bg, fg;
        public String note = "";
        public double hubShift;
        public String hubNote = "";
        public double[] thetas = new double[0];
        public double[] profile = new double[0];
    }

    /** Polar samples: values[t][r], sides[t][r] (max of the two sideways samples), coordinates. */
    static final class Polar {
        double[] thetas;
        double[] radii;
        double[][] xs, ys, values, sides;
    }

    private HandDetector() {
    }

    static Polar polarSamples(GrayImage g, double cx, double cy, double rInPx, double rOutPx,
                              double stepDeg, double rStepPx, double sidePx) {
        Polar p = new Polar();
        int nt = (int) Math.floor(360.0 / stepDeg);
        int nr = (int) Math.ceil((rOutPx - rInPx) / rStepPx);
        p.thetas = new double[nt];
        p.radii = new double[nr];
        for (int t = 0; t < nt; t++) {
            p.thetas[t] = t * stepDeg;
        }
        for (int r = 0; r < nr; r++) {
            p.radii[r] = rInPx + r * rStepPx;
        }
        p.xs = new double[nt][nr];
        p.ys = new double[nt][nr];
        p.values = new double[nt][nr];
        p.sides = sidePx > 0 ? new double[nt][nr] : null;
        for (int t = 0; t < nt; t++) {
            double th = Math.toRadians(p.thetas[t]);
            double s = Math.sin(th), c = Math.cos(th);
            for (int r = 0; r < nr; r++) {
                double rad = p.radii[r];
                double x = cx + rad * s, y = cy - rad * c;
                p.xs[t][r] = x;
                p.ys[t][r] = y;
                p.values[t][r] = g.bilinear(x, y);
                if (p.sides != null) {
                    double dth = sidePx / rad;
                    double v1 = g.bilinear(cx + rad * Math.sin(th - dth), cy - rad * Math.cos(th - dth));
                    double v2 = g.bilinear(cx + rad * Math.sin(th + dth), cy - rad * Math.cos(th + dth));
                    p.sides[t][r] = Math.max(v1, v2);
                }
            }
        }
        return p;
    }

    public static ClockDetection detectClock(GrayImage g, int col, int row, double cx, double cy,
                                             double pitch, Config cfg, double sidePx) {
        if (sidePx <= 0) {
            sidePx = cfg.ridgeOffsetPx(pitch);
        }
        Polar p = polarSamples(g, cx, cy, cfg.rIn * pitch, cfg.rOut * pitch, cfg.stepDeg, cfg.rStepPx, sidePx);
        int nt = p.thetas.length, nr = p.radii.length;
        double[] flat = new double[nt * nr];
        for (int t = 0; t < nt; t++) {
            System.arraycopy(p.values[t], 0, flat, t * nr, nr);
        }
        Arrays.sort(flat);
        double bg = flat[flat.length / 2];
        double fg = flat[Math.min(flat.length - 1, (int) Math.round(0.995 * (flat.length - 1)))];
        ClockDetection det = new ClockDetection();
        det.col = col;
        det.row = row;
        det.cx = cx;
        det.cy = cy;
        det.bg = bg;
        det.fg = fg;
        det.thetas = p.thetas;
        det.profile = new double[nt];
        if (fg - bg < cfg.minContrast) {
            det.note = String.format(java.util.Locale.US, "low contrast (%.2f)", fg - bg);
            return det;
        }
        double[][] soft = new double[nt][nr];
        double gain = cfg.ridgeGain * (fg - bg);
        for (int t = 0; t < nt; t++) {
            double sum = 0;
            for (int r = 0; r < nr; r++) {
                double v = (p.values[t][r] - p.sides[t][r]) / gain;
                v = v < 0 ? 0 : (v > 1 ? 1 : v);
                soft[t][r] = v;
                sum += v;
            }
            det.profile[t] = sum / nr;
        }
        double[] smooth = circularSmooth(det.profile, cfg.smoothBins);
        List<Integer> idx = findPeaks(smooth, cfg.minStrength, cfg.minSepDeg / cfg.stepDeg);
        double[] peakAngles = new double[idx.size()];
        for (int i = 0; i < idx.size(); i++) {
            peakAngles[i] = p.thetas[idx.get(i)];
        }
        for (int i = 0; i < idx.size(); i++) {
            List<Double> others = new ArrayList<>();
            for (int j = 0; j < idx.size(); j++) {
                if (j != i) {
                    others.add(peakAngles[j]);
                }
            }
            det.peaks.add(refinePeak(idx.get(i), p, smooth, soft, cx, cy, others, cfg, sidePx));
        }
        Collections.sort(det.peaks, (a, b) -> Double.compare(b.strength, a.strength));
        return det;
    }

    static double[] circularSmooth(double[] v, int width) {
        if (width <= 1) {
            return v.clone();
        }
        int n = v.length, k = width / 2;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (int d = -k; d <= k; d++) {
                s += v[((i + d) % n + n) % n];
            }
            out[i] = s / (2 * k + 1);
        }
        return out;
    }

    static List<Integer> findPeaks(double[] sm, double minStrength, double minSepBins) {
        int n = sm.length;
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double l = sm[(i - 1 + n) % n], r = sm[(i + 1) % n];
            if (sm[i] >= l && sm[i] >= r && sm[i] >= minStrength) {
                cand.add(i);
            }
        }
        Collections.sort(cand, (a, b) -> Double.compare(sm[b], sm[a]));
        List<Integer> kept = new ArrayList<>();
        for (int i : cand) {
            boolean ok = true;
            for (int j : kept) {
                if (circDist(i, j, n) < minSepBins) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                kept.add(i);
            }
        }
        return kept;
    }

    static int circDist(int i, int j, int n) {
        int d = Math.abs(i - j) % n;
        return Math.min(d, n - d);
    }

    static Peak refinePeak(int i, Polar p, double[] smooth, double[][] soft, double cx, double cy,
                           List<Double> others, Config cfg, double sidePx) {
        int n = smooth.length;
        double step = p.thetas[1] - p.thetas[0];
        double peakVal = smooth[i];
        double half = 0.5 * peakVal;
        int lo = 0;
        while (lo < n / 4 && smooth[((i - lo - 1) % n + n) % n] > half) {
            lo++;
        }
        int hi = 0;
        while (hi < n / 4 && smooth[(i + hi + 1) % n] > half) {
            hi++;
        }
        double num = 0, den = 0;
        for (int o = -lo; o <= hi; o++) {
            double v = smooth[((i + o) % n + n) % n] - half;
            num += o * v;
            den += v;
        }
        double centroid = den > 0 ? num / den : 0.0;
        Peak pk = new Peak();
        pk.strength = peakVal;
        pk.angleProfile = HandGeometry.norm360(p.thetas[i] + centroid * step);
        pk.widthDeg = (lo + hi + 1) * step;

        double halfSector = cfg.sectorDeg;
        double nearest = 360.0;
        for (double a : others) {
            double d = Math.abs(HandGeometry.wrap(a - p.thetas[i]));
            nearest = Math.min(nearest, d);
            halfSector = Math.min(halfSector, Math.max(d / 2.0 - 1.0, 2.0));
        }
        int k = (int) Math.round(halfSector / step);
        int nr = p.radii.length;
        boolean[] radMask = new boolean[nr];
        Arrays.fill(radMask, true);
        double rMin = p.radii[0];
        if (nearest < 90.0) {
            int cnt = 0;
            for (int o = -k; o <= k; o++) {
                if (soft[((i + o) % n + n) % n][nr - 1] > 0.5) {
                    cnt++;
                }
            }
            double halfW = 0.5 * cnt * Math.toRadians(step) * p.radii[nr - 1];
            halfW = Math.max(halfW, (sidePx - 1.5) / 1.3);
            rMin = 1.5 * (sidePx + halfW + 2.0) / Math.max(Math.sin(Math.toRadians(nearest)), 1e-6);
            for (int r = 0; r < nr; r++) {
                radMask[r] = p.radii[r] >= rMin;
            }
        }
        pk.fitRMin = rMin;
        int usable = 0;
        for (boolean b : radMask) {
            if (b) {
                usable++;
            }
        }
        double centre = pk.angleProfile;
        if (usable >= Math.max(5, 0.3 * nr)) {
            for (int pass = 0; pass < 2; pass++) {
                int cBin = ((int) Math.round(centre / step) % n + n) % n;
                double[] fit = fitLine(p, soft, cBin, k, radMask, cx, cy, centre);
                if (fit == null) {
                    break;
                }
                pk.angleFit = fit[0];
                pk.axisOffsetPx = fit[1];
                pk.line = new double[]{fit[2], fit[3], fit[4], fit[5]};
                centre = pk.angleFit;
            }
        }
        pk.angle = Double.isNaN(pk.angleFit) ? pk.angleProfile : pk.angleFit;
        return pk;
    }

    /** {angle, offset, mx, my, ux, uy} or null when there is too little weight. */
    static double[] fitLine(Polar p, double[][] soft, int cBin, int k, boolean[] radMask,
                            double cx, double cy, double refAngle) {
        int n = p.thetas.length, nr = p.radii.length;
        double sw = 0, mx = 0, my = 0;
        for (int o = -k; o <= k; o++) {
            int t = ((cBin + o) % n + n) % n;
            for (int r = 0; r < nr; r++) {
                if (!radMask[r]) {
                    continue;
                }
                double w = soft[t][r];
                sw += w;
                mx += w * p.xs[t][r];
                my += w * p.ys[t][r];
            }
        }
        if (sw < 10.0) {
            return null;
        }
        mx /= sw;
        my /= sw;
        double sxx = 0, syy = 0, sxy = 0;
        for (int o = -k; o <= k; o++) {
            int t = ((cBin + o) % n + n) % n;
            for (int r = 0; r < nr; r++) {
                if (!radMask[r]) {
                    continue;
                }
                double w = soft[t][r];
                double dx = p.xs[t][r] - mx, dy = p.ys[t][r] - my;
                sxx += w * dx * dx;
                syy += w * dy * dy;
                sxy += w * dx * dy;
            }
        }
        double phi = 0.5 * Math.atan2(2.0 * sxy, sxx - syy);
        double ux = Math.cos(phi), uy = Math.sin(phi);
        double angle = HandGeometry.norm360(Math.toDegrees(Math.atan2(ux, -uy)));
        if (Math.abs(HandGeometry.wrap(angle - refAngle)) > 90.0) {
            angle = HandGeometry.norm360(angle + 180.0);
            ux = -ux;
            uy = -uy;
        }
        double offset = (cx - mx) * uy - (cy - my) * ux;
        return new double[]{angle, offset, mx, my, ux, uy};
    }
}
