package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** What every hand of the troubled clocks reads, photo by photo, in the 0/120 pose. */
public class Row3StudyTest {

    @Test
    public void followRow3() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            AutoCorners.Result auto = AutoCorners.find(photo, 0, 120);
            if (!auto.ok()) {
                System.out.println(f.getName() + ": mozzi non trovati (" + auto.note + ")");
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, auto.corners, HandGeometry.uniformPose(0, 120), opt);
            StringBuilder sb = new StringBuilder(f.getName().replace("calib_", "").replace(".pgm", ""));
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.row != 3 && !(det.row == 1 && det.col == 0)) {
                    continue;
                }
                sb.append(String.format(Locale.US, " | c%dr%d picchi:", det.col, det.row));
                for (HandDetector.Peak p : det.peaks) {
                    sb.append(String.format(Locale.US, " %.1f", p.angle));
                }
            }
            System.out.println(sb);
        }
    }
}
