package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.List;
import it.comi.a24client.L;

/**
 * Find the hub (axis) of a clock from a rough position. Port of tools/handcal/handcal/hubs.py.
 * Two hands at different angles: intersection of their fitted axes. One bar (hands overlapping
 * or opposite): along the bar axis, a run about one pitch long is a pair of opposite hands
 * (hub at its middle), a run about half a pitch long is a single bar (hub = rounded end nearest
 * the tap + half a hand width), a tap in a short gap between two runs is on the hub of opposite hands.
 */
public final class HubRefiner {

    public static final class Result {
        public final double x, y;
        public final String note;

        Result(double x, double y, String note) {
            this.x = x;
            this.y = y;
            this.note = note;
        }
    }

    private HubRefiner() {
    }

    public static Result refine(GrayImage g, double cx, double cy, double pitch, HandDetector.Config cfg, double sidePx) {
        double handW = Math.max(4.0, cfg.handWidthPx(pitch));
        double x = cx, y = cy;
        String note = "";
        for (int it = 0; it < 2; it++) {
            HandDetector.ClockDetection det = HandDetector.detectClock(g, 0, 0, x, y, pitch, cfg, sidePx);
            List<double[]> lines = new ArrayList<>();
            for (int i = 0; i < Math.min(2, det.peaks.size()); i++) {
                if (det.peaks.get(i).line != null) {
                    lines.add(det.peaks.get(i).line);
                }
            }
            if (lines.isEmpty()) {
                return new Result(cx, cy, L.t("mozzo: nessuna lancetta, tengo il mirino", "hub: no hand found, keeping the marker"));
            }
            double nx, ny;
            if (lines.size() == 2) {
                double d = Math.abs(HandGeometry.wrap(det.peaks.get(0).angle - det.peaks.get(1).angle));
                if (d > 25.0 && Math.abs(d - 180.0) > 25.0) {
                    double[] p = intersect(lines.get(0), lines.get(1));
                    nx = p[0];
                    ny = p[1];
                } else {
                    double[] r = alongBar(g, lines.get(0), x, y, pitch, det.bg, det.fg, handW);
                    nx = r[0];
                    ny = r[1];
                    note = r[2] == 0 ? "" : BAR_NOTES[(int) r[2]];
                }
            } else {
                double[] r = alongBar(g, lines.get(0), x, y, pitch, det.bg, det.fg, handW);
                nx = r[0];
                ny = r[1];
                note = r[2] == 0 ? "" : BAR_NOTES[(int) r[2]];
            }
            if (Math.hypot(nx - x, ny - y) > 0.3 * pitch) {
                return new Result(cx, cy, L.t("mozzo: correzione troppo grande, tengo il mirino", "hub: correction too large, keeping the marker"));
            }
            x = nx;
            y = ny;
        }
        return new Result(x, y, note);
    }

    private static final String[] BAR_NOTES = {"", L.t("mozzo: riga non trovata", "hub: bar not found"), L.t("mozzo: riga troppo corta", "hub: bar too short"), L.t("mozzo: nessuna riga dove hai messo il mirino", "hub: no bar where you put the marker")};

    static double[] intersect(double[] l1, double[] l2) {
        double x1 = l1[0], y1 = l1[1], u1x = l1[2], u1y = l1[3];
        double x2 = l2[0], y2 = l2[1], u2x = l2[2], u2y = l2[3];
        double det = u1x * (-u2y) - (-u2x) * u1y;
        double bx = x2 - x1, by = y2 - y1;
        double t = (bx * (-u2y) - (-u2x) * by) / det;
        return new double[]{x1 + t * u1x, y1 + t * u1y};
    }

    /** {x, y, noteCode}. */
    static double[] alongBar(GrayImage g, double[] line, double x, double y, double pitch, double bg, double fg, double handW) {
        double mx = line[0], my = line[1], ux = line[2], uy = line[3];
        double t0 = (x - mx) * ux + (y - my) * uy;
        int n = (int) (1.6 * pitch);
        double[] ss = new double[n];
        boolean[] bright = new boolean[n];
        double thr = bg + 0.5 * (fg - bg);
        for (int i = 0; i < n; i++) {
            double s = -0.8 * pitch + i;
            ss[i] = s;
            double px = mx + (t0 + s) * ux, py = my + (t0 + s) * uy;
            double v = 0;
            for (double k : new double[]{-0.2, 0.0, 0.2}) {
                v += g.bilinear(px - k * handW * uy, py + k * handW * ux);
            }
            bright[i] = v / 3.0 > thr;
        }
        List<double[]> runs = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= n; i++) {
            boolean b = i < n && bright[i];
            if (b && start < 0) {
                start = i;
            } else if (!b && start >= 0) {
                if (i - start >= 5) {
                    runs.add(new double[]{ss[start], ss[i - 1]});
                }
                start = -1;
            }
        }
        if (runs.isEmpty()) {
            return new double[]{x, y, 1};
        }
        double[] inside = null;
        for (double[] r : runs) {
            if (r[0] <= 0.0 && 0.0 <= r[1]) {
                inside = r;
                break;
            }
        }
        if (inside != null) {
            double lo = inside[0], hi = inside[1], len = hi - lo;
            if (len > 0.75 * pitch) {
                return at(mx, my, ux, uy, t0, (lo + hi) / 2.0);
            }
            if (len < 0.25 * pitch) {
                return new double[]{x, y, 2};
            }
            double sHub = Math.abs(lo) <= Math.abs(hi) ? lo + handW / 2.0 : hi - handW / 2.0;
            return at(mx, my, ux, uy, t0, sHub);
        }
        double[] before = null, after = null;
        for (double[] r : runs) {
            if (r[1] < 0.0) {
                before = r;
            }
            if (r[0] > 0.0 && after == null) {
                after = r;
            }
        }
        if (before != null && after != null && (after[0] - before[1]) < 0.15 * pitch
                && (before[1] - before[0]) > 0.3 * pitch && (after[1] - after[0]) > 0.3 * pitch) {
            return at(mx, my, ux, uy, t0, (before[1] + after[0]) / 2.0);
        }
        double[] nearest = runs.get(0);
        double best = Double.MAX_VALUE;
        for (double[] r : runs) {
            double d = Math.min(Math.abs(r[0]), Math.abs(r[1]));
            if (d < best) {
                best = d;
                nearest = r;
            }
        }
        double lo = nearest[0], hi = nearest[1];
        if ((hi - lo) < 0.25 * pitch || (hi - lo) > 0.75 * pitch) {
            return new double[]{x, y, 3};
        }
        double sHub = Math.abs(lo) <= Math.abs(hi) ? lo + handW / 2.0 : hi - handW / 2.0;
        return at(mx, my, ux, uy, t0, sHub);
    }

    private static double[] at(double mx, double my, double ux, double uy, double t0, double s) {
        return new double[]{mx + (t0 + s) * ux, my + (t0 + s) * uy, 0};
    }
}
