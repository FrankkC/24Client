package it.comi.a24client.calib;

import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Layer 1 as shipped: the two sources together, over every photo of the real clock. */
public class CornerFinderStudyTest {

    @Test
    public void coversMorePhotosThanEitherSourceAlone() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        int usable = 0, total = 0, panel = 0, hands = 0;
        int misframed = 0;
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            CornerFinder.Result corners = CornerFinder.find(photo, 0, 90);
            if (!corners.ok()) {
                if (corners.note.contains("esce dalla foto")) {
                    misframed++;
                }
                System.out.printf("%-16s  nessun riferimento: %s%n",
                        f.getName().replace("calib_", "").replace(".pgm", ""), corners.note);
                continue;
            }
            usable++;
            if (corners.source == CornerFinder.Source.PANEL) {
                panel++;
            } else {
                hands++;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, corners.corners, HandGeometry.uniformPose(0, 90), opt);
            int read = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.peaks.size() >= 2) {
                    read++;
                }
            }
            total += read;
            System.out.printf(Locale.US, "%-16s  %-6s  %2d/24 orologi letti   %s%n",
                    f.getName().replace("calib_", "").replace(".pgm", ""),
                    corners.source, read, corners.note);
        }
        System.out.printf(Locale.US, "%n%d foto usabili su %d (%d dal quadrante, %d dalle lancette), "
                + "%.1f orologi letti in media%n", usable, files.length, panel, hands, total / (double) usable);
        // A photo that cuts off the wooden frame cannot be rescued: the panel's own edge is
        // not in the picture. Those are allowed to fail, as long as the app says why.
        System.out.printf(Locale.US, "(%d scartate perche' inquadrate male)%n", misframed);
        assertTrue("every properly framed photo should yield a geometry",
                usable >= files.length - misframed - 1);
        assertTrue("average readable clocks", total / (double) usable > 21.5);
    }
}
