package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * Replays the photos the app saved during a session through the real pipeline, to see how
 * each hand moved from photo to photo. Not an assertion test: a measurement tool. Point it
 * at a directory of PGM copies with -Dhandcal.replay=/path.
 */
public class SessionReplayTest {

    @Test
    public void replay() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue("set -Dhandcal.replay=<dir of pgm>", dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        double[] pose = HandGeometry.uniformPose(0, 90);
        double[][] errors = new double[files.length][];
        for (int i = 0; i < files.length; i++) {
            GrayImage photo = RealPhotoParityTest.readPgm(files[i]);
            AutoCorners.Result auto = AutoCorners.find(photo, 0, 90);
            if (!auto.ok()) {
                System.out.printf("%-28s  mozzi non trovati: %s%n", files[i].getName(), auto.note);
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(photo, auto.corners, pose, opt);
            double[] e = new double[HandGeometry.HAND_COUNT];
            int measured = 0;
            double worst = 0;
            String worstLabel = "";
            for (Calibrator.HandResult r : res.results) {
                e[r.id()] = r.error;
                if (!Double.isNaN(r.error)) {
                    measured++;
                    if (Math.abs(r.error) > Math.abs(worst)) {
                        worst = r.error;
                        worstLabel = r.label();
                    }
                } else {
                    e[r.id()] = Double.NaN;
                }
            }
            errors[i] = e;
            System.out.printf(Locale.US, "%-28s %s | misurate %d/48 | peggiore %s %+.2f%n",
                    files[i].getName(), Calibrator.summary(res.results), measured, worstLabel, worst);
        }

        // Follow a few hands across the session.
        int[] watch = {HandGeometry.handId(1, 2, 0), HandGeometry.handId(1, 2, 1),
                HandGeometry.handId(0, 4, 0), HandGeometry.handId(2, 2, 0)};
        System.out.println();
        System.out.print("foto                        ");
        for (int id : watch) {
            System.out.printf("%12s", HandGeometry.label(id));
        }
        System.out.println();
        for (int i = 0; i < files.length; i++) {
            if (errors[i] == null) {
                continue;
            }
            System.out.printf("%-28s", files[i].getName().replace("calib_", "").replace(".pgm", ""));
            for (int id : watch) {
                double v = errors[i][id];
                System.out.printf(Locale.US, "%12s", Double.isNaN(v) ? "-" : String.format(Locale.US, "%+.2f", v));
            }
            System.out.println();
        }
    }
}
