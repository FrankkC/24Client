package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Per-clock outcome laid out as the face is, to see whether failures cluster anywhere. */
public class GridMapTest {

    @Test
    public void map() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        for (double poseB : new double[]{90, 120}) {
            for (File f : files) {
                GrayImage photo = RealPhotoParityTest.readPgm(f);
                AutoCorners.Result auto = AutoCorners.find(photo, 0, poseB);
                if (!auto.ok()) {
                    continue;
                }
                CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
                opt.detect.rOut = 0.38;
                opt.pitchRatio = 1.0;
                CalibrationPipeline.Result res = CalibrationPipeline.run(
                        photo, auto.corners, HandGeometry.uniformPose(0, poseB), opt);
                int ok = 0;
                for (Calibrator.HandResult r : res.results) {
                    if (r.status == Calibrator.Status.OK) {
                        ok++;
                    }
                }
                System.out.printf("=== %s  posa 0/%.0f  %s%n", f.getName().replace("calib_", "").replace(".pgm", ""),
                        poseB, Calibrator.summary(res.results));
                if (ok < 8) {
                    continue;   // wrong pose for this photo, the map would say nothing
                }
                for (int row = 0; row < HandGeometry.ROWS; row++) {
                    StringBuilder sb = new StringBuilder("   ");
                    for (int col = 0; col < HandGeometry.COLS; col++) {
                        HandDetector.ClockDetection det = null;
                        for (HandDetector.ClockDetection d : res.detections) {
                            if (d.col == col && d.row == row) {
                                det = d;
                            }
                        }
                        double ea = Double.NaN, eb = Double.NaN;
                        for (Calibrator.HandResult r : res.results) {
                            if (r.col == col && r.row == row && r.hand == 0) {
                                ea = r.error;
                            }
                            if (r.col == col && r.row == row && r.hand == 1) {
                                eb = r.error;
                            }
                        }
                        sb.append(String.format(Locale.US, "| %d picchi A%s B%s ",
                                det == null ? 0 : det.peaks.size(), fmt(ea), fmt(eb)));
                    }
                    System.out.println(sb);
                }
            }
        }
    }

    private static String fmt(double v) {
        return Double.isNaN(v) ? "   -  " : String.format(Locale.US, "%+6.1f", v);
    }
}
