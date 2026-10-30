package it.comi.a24client.calib;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

/** Synthetic faces in the calibration pose, seen from various angles. */
public class AutoCornersTest {

    private static final double POSE_A = 0, POSE_B = 90;

    /** Renders a 4x6 face of L-shaped clocks through a homography, as a photo would see it. */
    private static GrayImage renderFace(int w, int h, double[][] photoCorners, double jitterDeg, long seed) {
        return renderFace(w, h, photoCorners, jitterDeg, seed, HandGeometry.uniformPose(POSE_A, POSE_B));
    }

    /** Same, with each hand drawn where `pose` (by hand id) puts it. */
    private static GrayImage renderFace(int w, int h, double[][] photoCorners, double jitterDeg, long seed,
                                        double[] pose) {
        java.util.Random rnd = new java.util.Random(seed);
        // The photoCorners frame the grid of hubs; the real face extends past them and sits
        // in a wooden frame, on a wall that can be brighter than the white hands.
        double pitch = 100;
        double margin = 0.75 * pitch;
        double faceW = (HandGeometry.COLS - 1) * pitch + 2 * margin;
        double faceH = (HandGeometry.ROWS - 1) * pitch + 2 * margin;
        Homography toPhoto = Homography.solve(
                new double[][]{{margin, margin}, {faceW - margin, margin},
                        {faceW - margin, faceH - margin}, {margin, faceH - margin}}, photoCorners);
        GrayImage face = new GrayImage((int) faceW, (int) faceH);
        for (int i = 0; i < face.data.length; i++) {
            face.data[i] = 0.22f;
        }
        for (int y = 0; y < face.height; y++) {
            for (int x = 0; x < face.width; x++) {
                if (x < 18 || y < 18 || x > face.width - 19 || y > face.height - 19) {
                    face.set(x, y, 0.55f);     // wooden frame
                }
            }
        }
        for (int row = 0; row < HandGeometry.ROWS; row++) {
            for (int col = 0; col < HandGeometry.COLS; col++) {
                double cx = margin + col * pitch, cy = margin + row * pitch;
                for (int hand = 0; hand < HandGeometry.HANDS; hand++) {
                    double base = pose[HandGeometry.handId(col, row, hand)];
                    double a = base + (rnd.nextDouble() * 2 - 1) * jitterDeg;
                    drawHand(face, cx, cy, a, 0.45 * pitch, 0.11 * pitch);
                }
            }
        }
        GrayImage photo = new GrayImage(w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                photo.set(x, y, 0.95f - 0.15f * y / h);    // sunlit wall, brighter than the hands
            }
        }
        Homography toFace = toPhoto.invert();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double[] p = toFace.map(x, y);
                if (p[0] >= 0 && p[1] >= 0 && p[0] < faceW - 1 && p[1] < faceH - 1) {
                    photo.set(x, y, face.bilinear(p[0], p[1]));
                }
            }
        }
        return photo;
    }

    private static void drawHand(GrayImage g, double cx, double cy, double angleDeg, double len, double width) {
        double t = Math.toRadians(angleDeg);
        double tipX = cx + len * Math.sin(t), tipY = cy - len * Math.cos(t);
        double half = width / 2;
        int x0 = (int) Math.floor(Math.min(cx, tipX) - width), x1 = (int) Math.ceil(Math.max(cx, tipX) + width);
        int y0 = (int) Math.floor(Math.min(cy, tipY) - width), y1 = (int) Math.ceil(Math.max(cy, tipY) + width);
        for (int y = Math.max(0, y0); y < Math.min(g.height, y1); y++) {
            for (int x = Math.max(0, x0); x < Math.min(g.width, x1); x++) {
                double dx = tipX - cx, dy = tipY - cy;
                double s = Math.max(0, Math.min(1, ((x - cx) * dx + (y - cy) * dy) / (dx * dx + dy * dy)));
                double d = Math.hypot(x - (cx + s * dx), y - (cy + s * dy));
                double cov = Math.max(0, Math.min(1, half + 0.5 - d));
                if (cov > 0) {
                    g.set(x, y, (float) (g.get(x, y) * (1 - cov) + 0.9 * cov));
                }
            }
        }
    }

    /**
     * Where the hub of a corner clock really is in the photo. photoCorners ARE the four
     * corner hubs, so this is just the projective map of the grid cell.
     */
    private static double[] trueHub(double[][] photoCorners, int col, int row) {
        Homography toPhoto = Homography.solve(
                new double[][]{{0, 0}, {HandGeometry.COLS - 1, 0},
                        {HandGeometry.COLS - 1, HandGeometry.ROWS - 1}, {0, HandGeometry.ROWS - 1}},
                photoCorners);
        return toPhoto.map(col, row);
    }

    private static void check(String name, double[][] photoCorners, int w, int h, double tolPitchFraction) {
        GrayImage photo = renderFace(w, h, photoCorners, 1.5, name.hashCode());
        AutoCorners.Result res = AutoCorners.find(photo, POSE_A, POSE_B);
        assertTrue(name + ": " + res.note, res.ok());
        int[][] cells = {{0, 0}, {HandGeometry.COLS - 1, 0},
                {HandGeometry.COLS - 1, HandGeometry.ROWS - 1}, {0, HandGeometry.ROWS - 1}};
        double pitchPx = Math.hypot(photoCorners[1][0] - photoCorners[0][0], photoCorners[1][1] - photoCorners[0][1])
                / (HandGeometry.COLS - 1);
        for (int i = 0; i < 4; i++) {
            double[] want = trueHub(photoCorners, cells[i][0], cells[i][1]);
            double d = Math.hypot(res.corners[i][0] - want[0], res.corners[i][1] - want[1]);
            assertTrue(String.format(Locale.US, "%s corner %d off by %.1f px (%.2f pitch, tol %.2f)",
                    name, i, d, d / pitchPx, tolPitchFraction), d < tolPitchFraction * pitchPx);
        }
    }

    @Test
    public void frontalFace() {
        check("frontale", new double[][]{{190, 250}, {610, 250}, {610, 950}, {190, 950}}, 800, 1240, 0.08);
    }

    @Test
    public void tiltedFace() {
        check("inclinata", new double[][]{{215, 290}, {600, 250}, {625, 960}, {190, 930}}, 800, 1240, 0.08);
    }

    @Test
    public void rolledAndOffCentreFace() {
        check("ruotata", new double[][]{{240, 330}, {620, 250}, {660, 960}, {250, 1030}}, 820, 1300, 0.08);
    }

    @Test
    public void refinementLandsOnTheRealHubs() {
        // The whole point of the auto corners: they only have to be close enough for the
        // hub refinement to snap onto the axes, which is what the pipeline then uses.
        double[][] photoCorners = {{215, 290}, {600, 250}, {625, 960}, {190, 930}};
        GrayImage photo = renderFace(800, 1240, photoCorners, 1.5, 7);
        AutoCorners.Result auto = AutoCorners.find(photo, POSE_A, POSE_B);
        assertTrue(auto.note, auto.ok());
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                photo, auto.corners, HandGeometry.uniformPose(POSE_A, POSE_B), opt);
        int measured = 0;
        double worst = 0;
        for (Calibrator.HandResult r : res.results) {
            if (!Double.isNaN(r.error)) {
                measured++;
                worst = Math.max(worst, Math.abs(r.error));
            }
        }
        assertTrue("measured " + measured + " hands", measured == HandGeometry.HAND_COUNT);
        assertTrue("worst error " + worst + " deg (hands were jittered by 1.5)", worst < 3.0);
    }

    @Test
    public void refusesAPhotoWithoutAFace() {
        GrayImage empty = new GrayImage(600, 800);
        for (int i = 0; i < empty.data.length; i++) {
            empty.data[i] = 0.5f;
        }
        assertTrue(!AutoCorners.find(empty, POSE_A, POSE_B).ok());
    }

    /** Two arms at right angles pull the centroid out along their bisector. */
    @Test
    public void twoArmsOffsetAlongTheBisector() {
        double[] d = AutoCorners.centroidOffset(0, 90);
        assertTrue(Math.abs(d[0] + d[1]) < 1e-9);          // up and to the right, equally
        double k = 0.45 * 0.45 / (2.0 * (2.0 * 0.45 - 0.11));
        assertTrue(Math.abs(d[0] - k) < 1e-9);
    }

    /** Two hands on top of each other are one arm, with its centroid halfway along it. */
    @Test
    public void overlappingHandsAreOneArm() {
        double[] d = AutoCorners.centroidOffset(225, 225);
        assertTrue(Math.abs(Math.hypot(d[0], d[1]) - 0.45 / 2.0) < 1e-9);
        assertTrue(d[0] < 0 && d[1] > 0);                   // down-left
    }
}
