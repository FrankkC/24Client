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
 * Are the hubs centred in the black surface after all?
 *
 * Francesco's reading of the build says they should be, and that the off-centre look was
 * parallax from the recess. With the parallax corrected, this asks the photos directly:
 * does forcing the grid back to the middle of the panel cost anything?
 */
public class SymmetryStudyTest {

    @Test
    public void centredOrNot() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        // Each photo is 12 MB as floats, so they are re-read rather than all held at once.
        List<File> usable = new ArrayList<>();
        for (File f : files) {
            if (FaceFinder.find(RealPhotoParityTest.readPgm(f)).ok()) {
                usable.add(f);
            }
        }
        Assume.assumeTrue(usable.size() >= 20);

        double midX = (FaceFinder.INSET_LEFT + FaceFinder.INSET_RIGHT) / 2;
        double midY = (FaceFinder.INSET_TOP + FaceFinder.INSET_BOTTOM) / 2;
        System.out.printf(Locale.US, "%d foto%n", usable.size());
        System.out.printf(Locale.US, "  misurati:  sinistra %.4f destra %.4f | sopra %.4f sotto %.4f  -> errore %.4f di passo%n",
                FaceFinder.INSET_LEFT, FaceFinder.INSET_RIGHT, FaceFinder.INSET_TOP, FaceFinder.INSET_BOTTOM,
                median(usable, FaceFinder.INSET_LEFT, FaceFinder.INSET_RIGHT,
                        FaceFinder.INSET_TOP, FaceFinder.INSET_BOTTOM));
        System.out.printf(Locale.US, "  centrati:  sinistra %.4f destra %.4f | sopra %.4f sotto %.4f  -> errore %.4f di passo%n",
                midX, midX, midY, midY,
                median(usable, midX, midX, midY, midY));
    }

    private static double median(List<File> files, double l, double r, double t, double b)
            throws Exception {
        List<Double> errors = new ArrayList<>();
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            double[][] panel = FaceFinder.find(photo).corners;
            double[] slide = FaceFinder.parallax(panel);
            double[][] corners = FaceFinder.hubCornersFrom(panel,
                    l + slide[0], r - slide[0], t + slide[1], b - slide[1]);
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            opt.refineCorners = false;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, corners, HandGeometry.uniformPose(0, 90), opt);
            double pitch = Math.min(res.rect.canonical.pitch, res.rect.canonical.pitchV());
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.hubNote.isEmpty() && det.hubShift > 0) {
                    errors.add(det.hubShift / pitch);
                }
            }
        }
        Collections.sort(errors);
        return errors.isEmpty() ? Double.NaN : errors.get(errors.size() / 2);
    }
}
