package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.List;
import it.comi.a24client.L;

/**
 * Finds the face of the clock: the dark panel inside the wooden frame.
 *
 * This exists because the grid of hubs used to be derived from the hands themselves, by
 * clustering their bright blobs. That works only while the hands are near the pose: once
 * several are badly out of place, the hands of neighbouring clocks touch, the clusters
 * merge, the grid comes out wrong and every measurement built on it is wrong too. Deriving
 * the geometry from the thing being measured is circular.
 *
 * The panel does not move. It is a large dark quadrilateral, much darker than the frame
 * around it and than the wall, and the hands sit inside it as bright marks that do not
 * change its outline. Finding it gives the grid without looking at a single hand.
 */
public final class FaceFinder {

    public static final class Result {
        /** Panel corners in photo pixels: top-left, top-right, bottom-right, bottom-left. */
        public double[][] corners;
        public String note = "";
        public double areaFraction;

        public boolean ok() {
            return corners != null;
        }
    }

    private static final int MAX_SIDE = 700;
    /**
     * Where the outer hubs sit inside the panel, as a fraction of its side.
     *
     * The four are not symmetric. Measured over 1465 clocks in 71 photos against the point the
     * hands actually turn about, the hubs sit 0.023 of a pitch right and 0.044 of a pitch low
     * of the middle of the dark region, and taking them as centred cost a constant 0.050-pitch
     * error on every clock of every photo.
     *
     * That is a statement about where the hubs are relative to what the camera sees as dark,
     * which is not the same as where they are on the panel: the panel may sit slightly
     * off-centre in the frame's aperture, or finding the dark edge may be biased to one side.
     * These photos cannot separate the two, and for predicting hub positions it does not
     * matter. The span itself was already right, to 0.003 per pitch, so these four numbers
     * move the grid and barely resize it.
     */
    public static final double INSET_LEFT = 0.1606;
    public static final double INSET_RIGHT = 0.1533;
    public static final double INSET_TOP = 0.1136;
    public static final double INSET_BOTTOM = 0.1036;

    /**
     * The black surface is recessed behind the frame, so what we see as its edge is really the
     * frame's aperture, on a plane in front of the one the hubs sit on. Head on the two line up;
     * from an angle they slide apart, and the hubs appear where they are not. Measured over 68
     * photos, the slide is proportional to how oblique the shot is and accounts for 93% of the
     * error in x: across the angles in that set it moves a hub by a ninth of a pitch, which is
     * far more than the 0.015 the grid is otherwise good to.
     *
     * These say how many pitches the hub grid appears to move per unit of tilt: -0.6615 and
     * -0.5433 fitted the photo set, and taking them out improved the median error from 0.0163
     * to 0.0125 of a pitch.
     *
     * Corroborated on a separate set: the same clock in one pose shot from six directions gives
     * -0.70 in x, against the -0.6615 the 81 photos give. Two independent measurements of one
     * depth. Those six are all level, so they say nothing about y, which rests on the 81 alone.
     *
     * The relation holds while the shot is not wildly oblique. At tilt +0.270 the measured error
     * is a third of what the line predicts, because by then the dark region is no longer the
     * panel: the shadow inside the recess has joined it along one edge, which moves the detected
     * boundary the other way. That is a change of shape, not of position, and no coefficient
     * fixes it - see MAX_TILT, past which the photo is refused instead.
     */
    public static final double PARALLAX_X = -0.6615;
    public static final double PARALLAX_Y = -0.5433;

    /**
     * How oblique a shot may be. Past this the recess shadow merges into the panel and the
     * geometry stops being trustworthy, so it is better to ask for a straighter photo than to
     * return an answer that looks fine and is not. The measured range covers 0.125 either way.
     */
    public static final double MAX_TILT_X = 0.15;
    public static final double MAX_TILT_Y = 0.12;

    private FaceFinder() {
    }

    public static Result find(GrayImage full) {
        Result res = new Result();
        int step = 1;
        while (Math.max(full.width, full.height) / step > MAX_SIDE) {
            step++;
        }
        GrayImage g = AutoCorners.downsample(full, step);
        int w = g.width, h = g.height;

        float[] sorted = g.data.clone();
        java.util.Arrays.sort(sorted);
        float dark = sorted[(int) (0.10 * (sorted.length - 1))];
        float bright = sorted[(int) (0.90 * (sorted.length - 1))];
        if (bright - dark < 0.10f) {
            res.note = L.t("poco contrasto fra quadrante e cornice", "too little contrast between panel and frame");
            return res;
        }

        // Where exactly to cut between panel and frame depends on the light: a frame in
        // shadow can be as dark as the panel, and then the dark region spills into it and
        // the corners come out well outside the glass. So try several cuts, from strict to
        // generous, and keep the first whose region actually fills its own quadrilateral.
        // A panel does; a panel welded to a shadow does not.
        // The cuts run from strict to generous, and the strict ones are the ones that isolate
        // the panel cleanly, so their complaint is the informative one. A later, sloppier cut
        // fails for its own reasons; letting it overwrite the first reason hides the real fault.
        String why = "";
        for (float cut : new float[]{0.22f, 0.30f, 0.38f, 0.45f}) {
            float threshold = dark + cut * (bright - dark);
            boolean[] isDark = new boolean[g.data.length];
            for (int i = 0; i < isDark.length; i++) {
                isDark[i] = g.data[i] < threshold;
            }
            int[] region = largestRegion(w, h, isDark, true);
            // If ignoring the border finds a big dark region but keeping it does not, the panel
            // itself runs off the edge of the photo. Say so: the dark region left over is some
            // speck, and reporting its size tells the photographer nothing they can act on.
            int[] spilling = largestRegion(w, h, isDark, false);
            boolean cutOff = spilling != null
                    && spilling.length >= 0.12 * w * h
                    && (region == null || region.length < spilling.length / 2);
            if (cutOff) {
                why = firstReason(why, L.t("la cornice di legno esce dalla foto: inquadrala tutta, con un po' di muro intorno",
                        "the wooden frame runs off the photo: get all of it in, with some wall around it"));
                continue;
            }
            if (region == null) {
                why = firstReason(why, L.t("il quadrante tocca il bordo della foto: inquadra tutta la cornice",
                        "the panel touches the edge of the photo: get the whole frame in"));
                continue;
            }
            double areaFraction = region.length / (double) (w * h);
            if (areaFraction < 0.12) {
                why = firstReason(why, String.format(java.util.Locale.US,
                        L.t("la zona scura e' solo il %.0f%% della foto", "the dark region is only %.0f%% of the photo"), areaFraction * 100));
                continue;
            }
            double[][] quad = quadFromEdges(region, w, h);
            if (quad == null) {
                why = firstReason(why, L.t("i bordi del quadrante non formano un rettangolo", "the panel edges do not make a rectangle"));
                continue;
            }
            // Too oblique to trust: past here the recess shadow merges into the panel, the
            // detected boundary stops being the panel's, and no correction recovers it.
            Homography toPhoto = Homography.solve(
                    new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}, quad);
            if (Math.abs(toPhoto.h[6]) > MAX_TILT_X || Math.abs(toPhoto.h[7]) > MAX_TILT_Y) {
                why = firstReason(why, L.t("foto troppo di sbieco: mettiti piu' davanti all'orologio",
                        "photo taken too far off to the side: stand more in front of the clock"));
                continue;
            }
            double fill = region.length / Math.max(1.0, quadArea(quad));
            if (fill < 0.85) {
                why = firstReason(why, String.format(java.util.Locale.US,
                        L.t("la zona scura sborda dal quadrante (riempie il %.0f%%)",
                        "the dark region spills out of the panel (it fills %.0f%%)"), fill * 100));
                continue;
            }
            for (double[] c : quad) {
                c[0] *= step;
                c[1] *= step;
            }
            if (!AutoCorners.plausible(quad, full)) {
                why = firstReason(why, L.t("quadrilatero implausibile", "implausible quadrilateral"));
                continue;
            }
            res.corners = quad;
            res.areaFraction = areaFraction;
            res.note = String.format(java.util.Locale.US, L.t("quadrante trovato (%.0f%% della foto, riempie il %.0f%%)",
                    "panel found (%.0f%% of the photo, fills %.0f%%)"),
                    areaFraction * 100, fill * 100);
            return res;
        }
        res.note = why.isEmpty() ? L.t("nessuna zona scura", "no dark region") : why;
        return res;
    }

    /** Keep the reason from the strictest cut that got far enough to have one. */
    private static String firstReason(String sofar, String reason) {
        return sofar.isEmpty() ? reason : sofar;
    }

    /** Area of a quadrilateral given in order. */
    static double quadArea(double[][] q) {
        double a = 0;
        for (int i = 0; i < 4; i++) {
            double[] p = q[i], n = q[(i + 1) % 4];
            a += p[0] * n[1] - n[0] * p[1];
        }
        return Math.abs(a) / 2.0;
    }

    /** Pixel indices of the largest 4-connected dark region. */
    static int[] largestRegion(int w, int h, boolean[] isDark, boolean rejectBorder) {
        boolean[] seen = new boolean[isDark.length];
        int[] stack = new int[isDark.length];
        int[] best = null;
        int[] region = new int[isDark.length];
        for (int start = 0; start < isDark.length; start++) {
            if (!isDark[start] || seen[start]) {
                continue;
            }
            int top = 0, size = 0;
            boolean touchesBorder = false;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int p = stack[--top];
                region[size++] = p;
                int px = p % w, py = p / w;
                if (px == 0 || py == 0 || px == w - 1 || py == h - 1) {
                    touchesBorder = true;
                }
                if (px > 0 && isDark[p - 1] && !seen[p - 1]) {
                    seen[p - 1] = true;
                    stack[top++] = p - 1;
                }
                if (px < w - 1 && isDark[p + 1] && !seen[p + 1]) {
                    seen[p + 1] = true;
                    stack[top++] = p + 1;
                }
                if (py > 0 && isDark[p - w] && !seen[p - w]) {
                    seen[p - w] = true;
                    stack[top++] = p - w;
                }
                if (py < h - 1 && isDark[p + w] && !seen[p + w]) {
                    seen[p + w] = true;
                    stack[top++] = p + w;
                }
            }
            if (rejectBorder && touchesBorder) {
                continue;
            }
            if (best == null || size > best.length) {
                best = java.util.Arrays.copyOf(region, size);
            }
        }
        return best;
    }

    /**
     * Corners from the four sides rather than from four pixels. For every row the leftmost
     * and rightmost pixel of the region are collected, and for every column the topmost and
     * bottommost; a line is fitted to each of those four sets and the corners are where
     * neighbouring lines meet. Thousands of points decide each side, so a shadow eating a
     * corner, a reflection, or a hand touching the edge moves the answer by almost nothing,
     * while picking extreme pixels puts the corner wherever the artefact is.
     */
    static double[][] quadFromEdges(int[] pixels, int w, int h) {
        int[] minX = filled(h), maxX = filled(h), minY = filled(w), maxY = filled(w);
        for (int p : pixels) {
            int x = p % w, y = p / w;
            if (minX[y] == Integer.MAX_VALUE || x < minX[y]) {
                minX[y] = x;
            }
            if (maxX[y] == Integer.MAX_VALUE || x > maxX[y]) {
                maxX[y] = x;
            }
            if (minY[x] == Integer.MAX_VALUE || y < minY[x]) {
                minY[x] = y;
            }
            if (maxY[x] == Integer.MAX_VALUE || y > maxY[x]) {
                maxY[x] = y;
            }
        }
        // Leave out the ends of each side, where it turns into the next one.
        double[] left = fitVertical(minX, h);
        double[] right = fitVertical(maxX, h);
        double[] top = fitHorizontal(minY, w);
        double[] bottom = fitHorizontal(maxY, w);
        if (left == null || right == null || top == null || bottom == null) {
            return null;
        }
        return new double[][]{
                crossVH(left, top), crossVH(right, top), crossVH(right, bottom), crossVH(left, bottom)};
    }

    private static int[] filled(int n) {
        int[] a = new int[n];
        java.util.Arrays.fill(a, Integer.MAX_VALUE);
        return a;
    }

    /** Fit x = a*y + b to the side samples, ignoring the outer fifth at each end. */
    private static double[] fitVertical(int[] xByY, int h) {
        return fitLine(xByY, h);
    }

    private static double[] fitHorizontal(int[] yByX, int w) {
        return fitLine(yByX, w);
    }

    /**
     * Least squares of value against index over the middle three fifths, then a second pass
     * dropping the samples more than three pixels off, so a bump on one side is ignored.
     */
    private static double[] fitLine(int[] value, int n) {
        int lo = n / 5, hi = n - n / 5;
        double[] fit = solve(value, lo, hi, null);
        if (fit == null) {
            return null;
        }
        return solve(value, lo, hi, fit);
    }

    private static double[] solve(int[] value, int lo, int hi, double[] reject) {
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        int n = 0;
        for (int i = lo; i < hi; i++) {
            if (value[i] == Integer.MAX_VALUE) {
                continue;
            }
            if (reject != null && Math.abs(value[i] - (reject[0] * i + reject[1])) > 3.0) {
                continue;
            }
            sx += i;
            sy += value[i];
            sxx += (double) i * i;
            sxy += (double) i * value[i];
            n++;
        }
        if (n < 10) {
            return null;
        }
        double denom = n * sxx - sx * sx;
        if (Math.abs(denom) < 1e-9) {
            return null;
        }
        double a = (n * sxy - sx * sy) / denom;
        double b = (sy - a * sx) / n;
        return new double[]{a, b};
    }

    /** Where x = a*y + b meets y = c*x + d. */
    private static double[] crossVH(double[] vertical, double[] horizontal) {
        double a = vertical[0], b = vertical[1], c = horizontal[0], d = horizontal[1];
        double y = (c * b + d) / (1 - c * a);
        double x = a * y + b;
        return new double[]{x, y};
    }

    /** The four extreme pixels of a region: TL, TR, BR, BL. */
    static double[][] extremeCorners(int[] pixels, int w) {
        int tl = -1, tr = -1, br = -1, bl = -1;
        double minSum = Double.MAX_VALUE, maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE, maxDiff = -Double.MAX_VALUE;
        for (int p : pixels) {
            int x = p % w, y = p / w;
            double sum = x + y, diff = x - y;
            if (sum < minSum) {
                minSum = sum;
                tl = p;
            }
            if (sum > maxSum) {
                maxSum = sum;
                br = p;
            }
            if (diff > maxDiff) {
                maxDiff = diff;
                tr = p;
            }
            if (diff < minDiff) {
                minDiff = diff;
                bl = p;
            }
        }
        return new double[][]{point(tl, w), point(tr, w), point(br, w), point(bl, w)};
    }

    private static double[] point(int p, int w) {
        return new double[]{p % w, p / w};
    }

    /** The four corner hubs implied by a panel, corrected for the angle the photo was taken at. */
    public static double[][] hubCorners(double[][] panel) {
        double[] slide = parallax(panel);
        return hubCornersFrom(panel,
                INSET_LEFT + slide[0], INSET_RIGHT - slide[0],
                INSET_TOP + slide[1], INSET_BOTTOM - slide[1]);
    }

    /**
     * How far the hub grid must move inside the panel to undo the parallax of this shot,
     * as a fraction of the panel side. Zero for a head-on photo.
     */
    static double[] parallax(double[][] panel) {
        // The perspective terms of a unit-square-to-panel homography are the obliquity of the
        // shot: dimensionless, zero head on, and independent of how far away the phone was.
        Homography toPhoto = Homography.solve(
                new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}, panel);
        double pitchU = (1 - INSET_LEFT - INSET_RIGHT) / (HandGeometry.COLS - 1);
        double pitchV = (1 - INSET_TOP - INSET_BOTTOM) / (HandGeometry.ROWS - 1);
        return new double[]{PARALLAX_X * toPhoto.h[6] * pitchU, PARALLAX_Y * toPhoto.h[7] * pitchV};
    }

    /**
     * The hub grid inside the panel. Each inset is how far that outer hub sits from its own
     * panel edge, as a fraction of the panel side; the four are independent because the grid
     * is not centred in the panel.
     */
    public static double[][] hubCornersFrom(double[][] panel,
                                            double left, double right, double top, double bottom) {
        Homography toPhoto = Homography.solve(
                new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}, panel);
        List<double[]> out = new ArrayList<>();
        double x0 = left, x1 = 1 - right, y0 = top, y1 = 1 - bottom;
        double[][] unit = {{x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}};
        for (double[] u : unit) {
            out.add(toPhoto.map(u[0], u[1]));
        }
        return out.toArray(new double[0][]);
    }
}
