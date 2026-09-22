package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The same clock photographed from one side and then the other.
 *
 * If the recess matters, the uncorrected geometry should be wrong in opposite directions in
 * the two shots, and correcting for the tilt should bring both back to the same answer.
 */
public class LeftRightTest {

    @Test
    public void bothSidesAgree() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result panel = FaceFinder.find(photo);
            System.out.println(f.getName().replace(".pgm", "") + ": " + panel.note);
            if (!panel.ok()) {
                continue;
            }
            Homography toPhoto = Homography.solve(
                    new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}, panel.corners);
            double[] slide = FaceFinder.parallax(panel.corners);
            System.out.printf(Locale.US,
                    "   inclinazione %+.3f in x, %+.3f in y  ->  sposto la griglia di %+.4f e %+.4f del lato%n",
                    toPhoto.h[6], toPhoto.h[7], slide[0], slide[1]);

            countStrokes(photo, FaceFinder.hubCorners(panel.corners));
            double[] raw = run(photo, FaceFinder.hubCornersFrom(panel.corners,
                    FaceFinder.INSET_LEFT, FaceFinder.INSET_RIGHT,
                    FaceFinder.INSET_TOP, FaceFinder.INSET_BOTTOM));
            double[] fixed = run(photo, FaceFinder.hubCorners(panel.corners));
            System.out.printf(Locale.US, "   senza correzione: %2.0f mozzi, errore mediano %.4f, scostamento medio %+.4f/%+.4f di passo%n",
                    raw[0], raw[1], raw[2], raw[3]);
            System.out.printf(Locale.US, "   con  correzione: %2.0f mozzi, errore mediano %.4f, scostamento medio %+.4f/%+.4f di passo%n",
                    fixed[0], fixed[1], fixed[2], fixed[3]);
        }
    }

    /**
     * How much of a clock showing the time can be corrected at all. Two strokes means both
     * hands can be measured; one means they are on top of each other and that clock is skipped.
     * This is what decides whether correcting the clock as it stands is worth doing.
     */
    private static void countStrokes(GrayImage photo, double[][] corners) {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                photo, corners, HandGeometry.uniformPose(0, 90), opt);
        int two = 0, one = 0, none = 0;
        for (HandDetector.ClockDetection det : res.detections) {
            if (det.peaks.size() >= 2) {
                two++;
            } else if (det.peaks.size() == 1) {
                one++;
            } else {
                none++;
            }
        }
        System.out.printf(Locale.US,
                "   mostrando l'ora: %2d orologi con due lancette distinte, %d con una sola, %d illeggibili%n",
                two, one, none);
    }

    /** {hubs used, median radial error, mean signed x, mean signed y} in pitches. */
    private static double[] run(GrayImage photo, double[][] corners) {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        opt.refineCorners = false;
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                photo, corners, HandGeometry.uniformPose(0, 90), opt);
        Rectifier.Canonical can = res.rect.canonical;
        List<Double> radial = new ArrayList<>();
        double sx = 0, sy = 0;
        for (HandDetector.ClockDetection det : res.detections) {
            if (!det.hubNote.isEmpty() || det.hubShift <= 0) {
                continue;
            }
            radial.add(det.hubShift / Math.min(can.pitch, can.pitchV()));
            sx += (det.cx - can.hubX(det.col)) / can.pitch;
            sy += (det.cy - can.hubY(det.row)) / can.pitchV();
        }
        if (radial.isEmpty()) {
            return new double[]{0, Double.NaN, Double.NaN, Double.NaN};
        }
        Collections.sort(radial);
        int n = radial.size();
        return new double[]{n, radial.get(n / 2), sx / n, sy / n};
    }
}
