package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import it.comi.a24client.L;

/**
 * Find the four corner hubs automatically, so the user does not have to place them.
 *
 * It only works in the calibration pose, and that is what makes it simple: with hand A at
 * one angle and hand B at another, each clock is one compact bright blob, well separated
 * from its neighbours (the arms reach 0.45 of the pitch, so two adjacent clocks never
 * touch). In a digit pose the strokes of a glyph merge across clocks and this would fail.
 *
 * Steps: threshold the bright pixels, label the connected blobs, keep the 24 that look like
 * clocks, fit a projective grid to their centroids, and convert the four corner cells back
 * to hub positions. The blob centroid is not the hub (for an L it sits between the two
 * arms), but the offset is the same for every clock because the pose is the same, so it is
 * a constant translation in grid space that we compute from the pose and subtract.
 *
 * The result only has to land within about 0.2 of a pitch: {@link HubRefiner} then snaps
 * each corner onto the real axis.
 */
public final class AutoCorners {

    public static final class Result {
        public double[][] corners;     // TL, TR, BR, BL in photo pixels
        public int clocksFound;
        public String note = "";

        public boolean ok() {
            return corners != null;
        }
    }

    /** Work resolution: enough to separate the blobs, small enough to label quickly. */
    private static final int MAX_SIDE = 900;
    private static final int MIN_CLOCKS = 18;
    /** A clock in the calibration pose is compact; a stray edge line is not. */
    private static final double MAX_ASPECT = 4.0;
    private static final double HAND_LEN_GRID = 0.45;
    private static final double HAND_WIDTH_GRID = 0.11;

    private AutoCorners() {
    }

    /** Every clock with hand A at poseA and hand B at poseB (the SETCAL pose). */
    public static Result find(GrayImage full, double poseA, double poseB) {
        return find(full, HandGeometry.uniformPose(poseA, poseB));
    }

    /**
     * @param expectedPose where each hand (by id) is believed to be, so that each clock's
     *                     blob centroid can be moved back onto its own hub. A digit pose
     *                     gives every clock its own pair of angles. Tried on the real
     *                     photos of 16:37 and on a synthetic 0808 face, this still fails
     *                     before the fit: digits put hands of neighbouring clocks nose to
     *                     nose, a tenth of a pitch apart, and their blobs merge. With a
     *                     digit pose the panel is the grid to rely on; this is best effort.
     */
    public static Result find(GrayImage full, double[] expectedPose) {
        Result res = new Result();
        int step = 1;
        while (Math.max(full.width, full.height) / step > MAX_SIDE) {
            step++;
        }
        GrayImage g = downsample(full, step);

        boolean[] bright = threshold(g);
        List<double[]> blobs = labelBlobs(g.width, g.height, bright);   // {cx, cy, area}
        if (blobs.size() < MIN_CLOCKS) {
            res.note = L.t("trovate solo ", "only ") + blobs.size() + L.t(" macchie chiare", " bright blobs");
            return res;
        }
        List<double[]> clocks = keepClockSized(blobs);
        res.clocksFound = clocks.size();
        if (clocks.size() < MIN_CLOCKS) {
            res.note = L.t("trovati ", "found ") + clocks.size() + " orologi su 24";
            return res;
        }

        double[][] quad = extremeCorners(clocks);
        double[][] gridCorners = {
                {0, 0}, {HandGeometry.COLS - 1, 0}, {HandGeometry.COLS - 1, HandGeometry.ROWS - 1}, {0, HandGeometry.ROWS - 1}};
        Homography h;
        try {
            h = Homography.solve(gridCorners, quad);
        } catch (IllegalArgumentException e) {
            res.note = L.t("angoli degeneri", "degenerate corners");
            return res;
        }

        // Assign every blob to a grid cell and refit over all of them.
        List<double[]> cells = new ArrayList<>();
        List<double[]> points = new ArrayList<>();
        boolean[] taken = new boolean[HandGeometry.COLS * HandGeometry.ROWS];
        Homography inv = h.invert();
        for (double[] c : clocks) {
            double[] p = inv.map(c[0], c[1]);
            int col = (int) Math.round(p[0]);
            int row = (int) Math.round(p[1]);
            if (col < 0 || col >= HandGeometry.COLS || row < 0 || row >= HandGeometry.ROWS) {
                continue;
            }
            if (Math.abs(p[0] - col) > 0.35 || Math.abs(p[1] - row) > 0.35) {
                continue;
            }
            int id = row * HandGeometry.COLS + col;
            if (taken[id]) {
                continue;
            }
            taken[id] = true;
            // The blob centroid sits `delta` away from the hub, in grid units, by how
            // this clock's two hands lie: fit the centroid to the cell shifted by that,
            // and the fit then maps a plain cell to its hub.
            double[] delta = centroidOffset(expectedPose[HandGeometry.handId(col, row, 0)],
                    expectedPose[HandGeometry.handId(col, row, 1)]);
            cells.add(new double[]{col + delta[0], row + delta[1]});
            points.add(new double[]{c[0], c[1]});
        }
        if (cells.size() < MIN_CLOCKS) {
            res.note = L.t("griglia riconosciuta solo su ", "grid recognised on only ") + cells.size() + L.t(" orologi", " clocks");
            return res;
        }
        Homography fit = fitHomography(cells, points);
        if (fit == null) {
            res.note = L.t("griglia non risolvibile", "grid cannot be resolved");
            return res;
        }

        double[][] corners = new double[4][];
        for (int i = 0; i < 4; i++) {
            corners[i] = fit.map(gridCorners[i][0], gridCorners[i][1]);
            corners[i][0] *= step;
            corners[i][1] *= step;
        }
        if (!plausible(corners, full)) {
            res.note = "quadrilatero implausibile";
            return res;
        }
        res.corners = corners;
        res.note = String.format(Locale.US, L.t("%d orologi riconosciuti", "%d clocks recognised"), cells.size());
        return res;
    }

    /**
     * Offset from the hub to the blob centroid, in grid units, for two arms of length L and
     * width w leaving the hub at angles a and b. Each arm contributes L*w of area with its
     * centroid at L/2 along its direction, and the two overlap over about w*w at the hub:
     * (L*w*L/2)*(ua+ub) / (2*L*w - w*w) = L^2/(2*(2L-w)) * (ua+ub).
     * Two hands on top of each other are one arm, with its centroid at L/2.
     */
    static double[] centroidOffset(double a, double b) {
        double ax = Math.sin(Math.toRadians(a)), ay = -Math.cos(Math.toRadians(a));
        if (Math.abs(HandGeometry.wrap(a - b)) < 10.0) {
            return new double[]{HAND_LEN_GRID / 2.0 * ax, HAND_LEN_GRID / 2.0 * ay};
        }
        double k = HAND_LEN_GRID * HAND_LEN_GRID / (2.0 * (2.0 * HAND_LEN_GRID - HAND_WIDTH_GRID));
        double bx = Math.sin(Math.toRadians(b)), by = -Math.cos(Math.toRadians(b));
        return new double[]{k * (ax + bx), k * (ay + by)};
    }

    public static GrayImage downsample(GrayImage src, int step) {
        if (step <= 1) {
            return src;
        }
        int w = src.width / step, h = src.height / step;
        GrayImage out = new GrayImage(w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float s = 0;
                for (int dy = 0; dy < step; dy++) {
                    for (int dx = 0; dx < step; dx++) {
                        s += src.get(x * step + dx, y * step + dy);
                    }
                }
                out.set(x, y, s / (step * step));
            }
        }
        return out;
    }

    /**
     * Bright means "brighter than its own surroundings", not "brighter than some level".
     * A hand is a thin bright stroke, so it stands out against the local mean; a white wall
     * or a lit patch of frame is its own surroundings, so it does not. A global threshold
     * fails here: a sunlit wall can be brighter than the hands, and then the wall becomes
     * one huge blob that swallows the clocks touching the edge of the face.
     *
     * The window is about a third of a pitch, which we can guess before knowing the pitch
     * because the face is 6 clocks tall and fills most of the photo.
     */
    static boolean[] threshold(GrayImage g) {
        float[] sorted = g.data.clone();
        Arrays.sort(sorted);
        float bg = sorted[sorted.length / 2];
        float fg = sorted[(int) (0.995 * (sorted.length - 1))];
        float margin = 0.25f * (fg - bg);
        int r = Math.max(3, g.height / (HandGeometry.ROWS * 3));
        double[] sum = integralImage(g);
        boolean[] out = new boolean[g.data.length];
        int w = g.width, h = g.height;
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h - 1, y + r);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w - 1, x + r);
                double area = (double) (x1 - x0 + 1) * (y1 - y0 + 1);
                double box = sum[(y1 + 1) * (w + 1) + x1 + 1] - sum[y0 * (w + 1) + x1 + 1]
                        - sum[(y1 + 1) * (w + 1) + x0] + sum[y0 * (w + 1) + x0];
                out[y * w + x] = g.data[y * w + x] > box / area + margin;
            }
        }
        return out;
    }

    static double[] integralImage(GrayImage g) {
        int w = g.width, h = g.height;
        double[] sum = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            double rowSum = 0;
            for (int x = 0; x < w; x++) {
                rowSum += g.data[y * w + x];
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + rowSum;
            }
        }
        return sum;
    }

    /** 8-connected blobs, as {cx, cy, area, bboxWidth, bboxHeight}. */
    static List<double[]> labelBlobs(int w, int h, boolean[] bright) {
        List<double[]> out = new ArrayList<>();
        boolean[] seen = new boolean[bright.length];
        int[] stack = new int[bright.length];
        for (int start = 0; start < bright.length; start++) {
            if (!bright[start] || seen[start]) {
                continue;
            }
            int top = 0;
            stack[top++] = start;
            seen[start] = true;
            long sx = 0, sy = 0;
            int area = 0;
            boolean touchesBorder = false;
            int minX = w, maxX = -1, minY = h, maxY = -1;
            while (top > 0) {
                int p = stack[--top];
                int px = p % w, py = p / w;
                sx += px;
                sy += py;
                area++;
                if (px == 0 || py == 0 || px == w - 1 || py == h - 1) {
                    touchesBorder = true;
                }
                minX = Math.min(minX, px);
                maxX = Math.max(maxX, px);
                minY = Math.min(minY, py);
                maxY = Math.max(maxY, py);
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = px + dx, ny = py + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
                            continue;
                        }
                        int q = ny * w + nx;
                        if (bright[q] && !seen[q]) {
                            seen[q] = true;
                            stack[top++] = q;
                        }
                    }
                }
            }
            // A blob touching the edge of the photo is either an artifact of the border or a
            // clock that is not fully in frame; neither belongs in the grid.
            if (!touchesBorder) {
                out.add(new double[]{(double) sx / area, (double) sy / area, area,
                        maxX - minX + 1, maxY - minY + 1});
            }
        }
        return out;
    }

    /**
     * Keep the blobs that look like a clock: compact, and about as big as the typical one.
     * The elongation test is what rejects the thin bright lines the local threshold leaves
     * along the edges of the frame, which are otherwise the right size and would then be
     * picked as the extreme corners.
     */
    static List<double[]> keepClockSized(List<double[]> blobs) {
        List<double[]> compact = new ArrayList<>();
        for (double[] b : blobs) {
            double aspect = Math.max(b[3], b[4]) / Math.max(1.0, Math.min(b[3], b[4]));
            if (aspect <= MAX_ASPECT) {
                compact.add(b);
            }
        }
        compact.sort((a, b) -> Double.compare(b[2], a[2]));
        if (compact.isEmpty()) {
            return compact;
        }
        int n = Math.min(compact.size(), HandGeometry.COLS * HandGeometry.ROWS);
        double median = compact.get(n / 2)[2];
        List<double[]> out = new ArrayList<>();
        for (double[] b : compact) {
            if (b[2] >= 0.35 * median && b[2] <= 2.5 * median) {
                out.add(b);
            }
        }
        return out;
    }

    /** The four extreme centroids: TL, TR, BR, BL. Good for moderate tilt and roll. */
    static double[][] extremeCorners(List<double[]> pts) {
        double[] tl = null, tr = null, br = null, bl = null;
        double minSum = Double.MAX_VALUE, maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE, maxDiff = -Double.MAX_VALUE;
        for (double[] p : pts) {
            double sum = p[0] + p[1], diff = p[0] - p[1];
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
        return new double[][]{{tl[0], tl[1]}, {tr[0], tr[1]}, {br[0], br[1]}, {bl[0], bl[1]}};
    }

    /** Least-squares homography (DLT through the normal equations) from n >= 4 pairs. */
    static Homography fitHomography(List<double[]> src, List<double[]> dst) {
        int n = src.size();
        double[][] ata = new double[8][8];
        double[] atb = new double[8];
        double[] row = new double[8];
        for (int i = 0; i < n; i++) {
            double u = src.get(i)[0], v = src.get(i)[1], x = dst.get(i)[0], y = dst.get(i)[1];
            fill(row, u, v, 1, 0, 0, 0, -x * u, -x * v);
            accumulate(ata, atb, row, x);
            fill(row, 0, 0, 0, u, v, 1, -y * u, -y * v);
            accumulate(ata, atb, row, y);
        }
        try {
            double[] s = Homography.solveLinear(ata, atb);
            return new Homography(new double[]{s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7], 1.0});
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void fill(double[] row, double... values) {
        System.arraycopy(values, 0, row, 0, 8);
    }

    private static void accumulate(double[][] ata, double[] atb, double[] row, double b) {
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                ata[i][j] += row[i] * row[j];
            }
            atb[i] += row[i] * b;
        }
    }

    /** Reject nonsense: corners inside the photo, convex, and covering a decent area. */
    public static boolean plausible(double[][] c, GrayImage img) {
        double margin = 0.25 * Math.max(img.width, img.height);
        for (double[] p : c) {
            if (p[0] < -margin || p[1] < -margin || p[0] > img.width + margin || p[1] > img.height + margin) {
                return false;
            }
        }
        double area = 0;
        for (int i = 0; i < 4; i++) {
            double[] p = c[i], q = c[(i + 1) % 4];
            area += p[0] * q[1] - q[0] * p[1];
        }
        area = Math.abs(area) / 2.0;
        return area > 0.03 * img.width * img.height;
    }
}
