package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Locale;

/** Why a photo of a badly disturbed face cannot be measured, clock by clock. */
public class AmbiguityStudyTest {

    @Test
    public void study() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        for (String name : new String[]{"calib_1790007472158.pgm", "calib_1790007482709.pgm"}) {
            File f = new File(dir, name);
            if (!f.isFile()) {
                continue;
            }
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            AutoCorners.Result auto = AutoCorners.find(photo, 0, 90);
            System.out.println("=== " + name + " mozzi: " + auto.note);
            if (!auto.ok()) {
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, auto.corners, HandGeometry.uniformPose(0, 90), opt);
            int twoPeaks = 0, onePeak = 0, noPeak = 0, resolvable = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                int n = det.peaks.size();
                if (n >= 2) {
                    twoPeaks++;
                } else if (n == 1) {
                    onePeak++;
                } else {
                    noPeak++;
                }
                StringBuilder sb = new StringBuilder();
                for (HandDetector.Peak p : det.peaks) {
                    sb.append(String.format(Locale.US, " %.0f(%.2f)", p.angle, p.strength));
                }
                // With the pose A=0 B=90 a peak is assignable only if it is clearly nearer
                // to one of the two; a move of hand A by 20 deg would settle every other case.
                boolean assignable = n >= 2;
                if (n >= 2) {
                    double d0 = Math.abs(HandGeometry.wrap(det.peaks.get(0).angle - 0));
                    double d1 = Math.abs(HandGeometry.wrap(det.peaks.get(1).angle - 90));
                    double e0 = Math.abs(HandGeometry.wrap(det.peaks.get(0).angle - 90));
                    double e1 = Math.abs(HandGeometry.wrap(det.peaks.get(1).angle - 0));
                    assignable = Math.min(d0, e0) < 45 && Math.min(d1, e1) < 45
                            && ((d0 < e0) != (d1 < e1));
                }
                if (!assignable) {
                    resolvable++;
                }
                System.out.printf("  c%d r%d peaks=%d%s %s%n", det.col, det.row, n, sb,
                        assignable ? "" : (n == 0 ? "<- nessun picco" : "<- ambiguo, servirebbe lo sblocco"));
            }
            System.out.printf("  totale: %d orologi con 2 picchi, %d con 1, %d con 0; %d risolvibili muovendo la lancetta A%n",
                    twoPeaks, onePeak, noPeak, resolvable - noPeak);
        }
    }
}
