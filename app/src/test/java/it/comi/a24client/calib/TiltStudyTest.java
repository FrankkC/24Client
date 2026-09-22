package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Does the black surface being recessed behind the frame make the geometry depend on where
 * the photo was taken from?
 *
 * If it does, the dark boundary we see is the frame's aperture, on a plane in front of the
 * one the hubs sit on. Two planes at different depths line up only head on; seen from an
 * angle they shift apart by roughly depth times the tilt. So the hub error should grow in
 * proportion to how oblique the shot is, with a slope that measures the depth.
 *
 * Obliquity is read straight off the panel quadrilateral: for the homography that takes the
 * unit square to it, the two perspective terms are zero for a head-on shot and grow with tilt.
 */
public class TiltStudyTest {

    /** Least squares for e = a + b*tx + c*ty, by Gaussian elimination on the normal equations. */
    private static final class Fit {
        final List<double[]> pts = new ArrayList<>();

        void add(double tx, double ty, double e) {
            pts.add(new double[]{tx, ty, e});
        }

        /** {a, b, c, fraction of the variation explained}. */
        double[] solve() {
            double[][] m = new double[3][4];
            for (double[] p : pts) {
                double[] x = {1, p[0], p[1]};
                for (int i = 0; i < 3; i++) {
                    for (int j = 0; j < 3; j++) {
                        m[i][j] += x[i] * x[j];
                    }
                    m[i][3] += x[i] * p[2];
                }
            }
            double[] c = gauss(m);
            double se = 0;
            for (double[] p : pts) {
                se += p[2];
            }
            double mean = se / pts.size(), ssTot = 0, ssRes = 0;
            for (double[] p : pts) {
                double pred = c[0] + c[1] * p[0] + c[2] * p[1];
                ssTot += (p[2] - mean) * (p[2] - mean);
                ssRes += (p[2] - pred) * (p[2] - pred);
            }
            return new double[]{c[0], c[1], c[2], ssTot <= 0 ? 0 : 1 - ssRes / ssTot};
        }

        private static double[] gauss(double[][] m) {
            int n = 3;
            for (int i = 0; i < n; i++) {
                int piv = i;
                for (int r = i + 1; r < n; r++) {
                    if (Math.abs(m[r][i]) > Math.abs(m[piv][i])) {
                        piv = r;
                    }
                }
                double[] t = m[i];
                m[i] = m[piv];
                m[piv] = t;
                if (Math.abs(m[i][i]) < 1e-12) {
                    return new double[]{0, 0, 0};
                }
                for (int r = 0; r < n; r++) {
                    if (r == i) {
                        continue;
                    }
                    double k = m[r][i] / m[i][i];
                    for (int cc = i; cc <= n; cc++) {
                        m[r][cc] -= k * m[i][cc];
                    }
                }
            }
            return new double[]{m[0][3] / m[0][0], m[1][3] / m[1][1], m[2][3] / m[2][2]};
        }
    }

    @Test
    public void tiltDoesNotMoveTheGrid() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        Fit fx = new Fit(), fy = new Fit();
        List<String> rows = new ArrayList<>();
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result panel = FaceFinder.find(photo);
            if (!panel.ok()) {
                continue;
            }
            // Obliquity, in units of "per panel width": 0 head on.
            Homography toPhoto = Homography.solve(
                    new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}, panel.corners);
            // h[6] and h[7] are the perspective terms of a unit-square-to-panel homography,
            // so they are already per panel width: dimensionless, and independent of how far
            // away the phone was. Zero for a head-on shot.
            double tiltX = toPhoto.h[6], tiltY = toPhoto.h[7];

            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            opt.refineCorners = false;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, FaceFinder.hubCorners(panel.corners), HandGeometry.uniformPose(0, 90), opt);
            Rectifier.Canonical can = res.rect.canonical;
            double sx = 0, sy = 0;
            int n = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                if (!det.hubNote.isEmpty() || det.hubShift <= 0) {
                    continue;
                }
                sx += (det.cx - can.hubX(det.col)) / can.pitch;
                sy += (det.cy - can.hubY(det.row)) / can.pitchV();
                n++;
            }
            if (n < 8) {
                continue;
            }
            double ex = sx / n, ey = sy / n;
            fx.add(tiltX, tiltY, ex);
            fy.add(tiltX, tiltY, ey);
            rows.add(String.format(Locale.US, "  %-42s inclinazione %+.3f/%+.3f   errore %+.3f/%+.3f di passo",
                    f.getName().replace(".pgm", ""), tiltX, tiltY, ex, ey));
        }
        Assume.assumeTrue(rows.size() > 20);

        double[] rx = fx.solve(), ry = fy.solve();
        double spanX = span(fx, 0), spanY = span(fy, 1);
        System.out.printf(Locale.US, "%d foto, inclinazioni da %+.3f a %+.3f in x, da %+.3f a %+.3f in y%n",
                rows.size(), lo(fx, 0), hi(fx, 0), lo(fy, 1), hi(fy, 1));
        System.out.printf(Locale.US,
                "  errore x = %+.4f %+.4f * inclX %+.4f * inclY   (spiega il %.0f%%)%n",
                rx[0], rx[1], rx[2], rx[3] * 100);
        System.out.printf(Locale.US,
                "  errore y = %+.4f %+.4f * inclX %+.4f * inclY   (spiega il %.0f%%)%n",
                ry[0], ry[1], ry[2], ry[3] * 100);
        System.out.printf(Locale.US,
                "  su tutto il campo di inclinazione i centri si spostano di %.3f di passo in x, %.3f in y%n",
                Math.abs(rx[1]) * spanX, Math.abs(ry[2]) * spanY);
        System.out.println();
        for (String r : rows) {
            System.out.println(r);
        }
    }

    private static double span(Fit f, int axis) {
        return hi(f, axis) - lo(f, axis);
    }

    private static double lo(Fit f, int axis) {
        double v = Double.MAX_VALUE;
        for (double[] p : f.pts) {
            v = Math.min(v, p[axis]);
        }
        return v;
    }

    private static double hi(Fit f, int axis) {
        double v = -Double.MAX_VALUE;
        for (double[] p : f.pts) {
            v = Math.max(v, p[axis]);
        }
        return v;
    }
}
