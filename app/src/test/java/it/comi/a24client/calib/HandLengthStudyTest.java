package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Are the two hands of a clock optically different? If one were reliably longer, the app
 * could tell A from B in a single photo and the assignment would never be ambiguous,
 * whatever the drift.
 *
 * Answer, measured on 72 clocks across three clean photos of 2026-09-21: no. The reach of
 * B over A averages 1.011 with a spread of 0.015, and B is the longer of the two in only
 * 49 cases out of 72. That 1% is the magnification of being a few millimetres closer to
 * the camera, not a difference in the hands. So the two hands are optically identical and
 * a single photo cannot label them: when a hand is more than 45 degrees from where the
 * firmware believes it is, the app reports the clock as ambiguous rather than guessing.
 *
 * Two other free ways to tell them apart were measured on the same photos and also fail:
 * the hands are the same width (median difference 0.002 of a pitch), and the hub gives no
 * directional clue either. The distal hand does lie on top of the proximal one, but both
 * rounded ends are centred on the axis with the same radius, so the bright disc at the hub
 * is the same seen from any direction: brightness just behind a hand picked the upper one
 * in 40% of 72 clocks, which is chance. The step between the two hands is visible to the
 * eye only as a shading line, which depends on the light, so it is not something the
 * calibration should rely on.
 *
 * Kept as the evidence for that design decision. Run with -Dhandcal.replay=<dir of pgm>.
 */
public class HandLengthStudyTest {

    /** Photos that measured 48/48, so the A/B assignment they gave can be trusted. */
    private static final String[] CLEAN = {
            "calib_1790007527309.pgm", "calib_1790007564264.pgm", "calib_1790007711949.pgm"};

    @Test
    public void compareHandLengths() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        List<Double> ratios = new ArrayList<>();
        List<Double> diffs = new ArrayList<>();
        for (String name : CLEAN) {
            File f = new File(dir, name);
            if (!f.isFile()) {
                continue;
            }
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            AutoCorners.Result auto = AutoCorners.find(photo, 0, 90);
            if (!auto.ok()) {
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, auto.corners, HandGeometry.uniformPose(0, 90), opt);
            double pitch = Math.min(res.rect.canonical.pitch, res.rect.canonical.pitchV());
            System.out.println("=== " + name + " (pitch " + Math.round(pitch) + " px)");
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.peaks.size() < 2) {
                    continue;
                }
                // peak nearest 0 is hand A, nearest 90 is hand B
                HandDetector.Peak a = null, b = null;
                for (HandDetector.Peak p : det.peaks) {
                    if (Math.abs(HandGeometry.wrap(p.angle)) < 45) {
                        a = p;
                    } else if (Math.abs(HandGeometry.wrap(p.angle - 90)) < 45) {
                        b = p;
                    }
                }
                if (a == null || b == null) {
                    continue;
                }
                double la = tipRadius(res.rect.image, det.cx, det.cy, a.angle, pitch, det.bg, det.fg);
                double lb = tipRadius(res.rect.image, det.cx, det.cy, b.angle, pitch, det.bg, det.fg);
                if (la <= 0 || lb <= 0) {
                    continue;
                }
                ratios.add(lb / la);
                diffs.add((lb - la) / pitch);
                System.out.printf(Locale.US, "  c%d r%d  A %.1f px (%.3f pitch)  B %.1f px (%.3f pitch)  B/A %.3f%n",
                        det.col, det.row, la, la / pitch, lb, lb / pitch, lb / la);
            }
        }
        if (ratios.isEmpty()) {
            System.out.println("nessun dato");
            return;
        }
        Collections.sort(ratios);
        Collections.sort(diffs);
        double mean = 0;
        for (double r : ratios) {
            mean += r;
        }
        mean /= ratios.size();
        double sd = 0;
        for (double r : ratios) {
            sd += (r - mean) * (r - mean);
        }
        sd = Math.sqrt(sd / ratios.size());
        System.out.printf(Locale.US,
                "%nrapporto B/A su %d orologi: media %.4f, deviazione %.4f, minimo %.3f, mediana %.3f, massimo %.3f%n",
                ratios.size(), mean, sd, ratios.get(0), ratios.get(ratios.size() / 2), ratios.get(ratios.size() - 1));
        System.out.printf(Locale.US, "differenza B-A in frazioni di passo: mediana %.4f, minimo %.4f, massimo %.4f%n",
                diffs.get(diffs.size() / 2), diffs.get(0), diffs.get(diffs.size() - 1));
        int longerB = 0;
        for (double r : ratios) {
            if (r > 1) {
                longerB++;
            }
        }
        System.out.printf("B piu' lunga di A in %d casi su %d%n", longerB, ratios.size());
    }

    /** How far the bright stroke reaches along a hand's direction, from the hub. */
    private static double tipRadius(GrayImage g, double cx, double cy, double angleDeg,
                                    double pitch, double bg, double fg) {
        double t = Math.toRadians(angleDeg);
        double sx = Math.sin(t), sy = -Math.cos(t);
        double thr = bg + 0.5 * (fg - bg);
        double last = -1;
        for (double r = 0.10 * pitch; r <= 0.60 * pitch; r += 0.5) {
            // average across the stroke so a slightly wrong angle does not end it early
            double v = 0;
            for (double k : new double[]{-0.02, 0.0, 0.02}) {
                v += g.bilinear(cx + r * sx - k * pitch * sy, cy + r * sy + k * pitch * sx);
            }
            if (v / 3.0 > thr) {
                last = r;
            }
        }
        return last;
    }
}
