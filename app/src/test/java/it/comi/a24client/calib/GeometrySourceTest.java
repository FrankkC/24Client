package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * Layer 1 verified: does taking the geometry from the panel, which does not move, read more
 * clocks than taking it from the hands, which do? Counts the clocks where two strokes were
 * found, which is the precondition for everything above.
 */
public class GeometrySourceTest {

    @Test
    public void panelVersusHands() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        int panelTotal = 0, handsTotal = 0, panelOk = 0, handsOk = 0;
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result face = FaceFinder.find(photo);
            AutoCorners.Result hands = AutoCorners.find(photo, 0, 90);
            if (!hands.ok()) {
                hands = AutoCorners.find(photo, 0, 120);
            }
            int fromPanel = face.ok() ? readableClocks(photo, FaceFinder.hubCorners(face.corners)) : -1;
            int fromHands = hands.ok() ? readableClocks(photo, hands.corners) : -1;
            if (fromPanel >= 0) {
                panelTotal += fromPanel;
                panelOk++;
            }
            if (fromHands >= 0) {
                handsTotal += fromHands;
                handsOk++;
            }
            System.out.printf(Locale.US, "%-16s dal pannello %s   dalle lancette %s%n",
                    f.getName().replace("calib_", "").replace(".pgm", ""),
                    fromPanel < 0 ? "  -  (" + face.note + ")" : String.format("%2d/24", fromPanel),
                    fromHands < 0 ? "  -  (" + hands.note + ")" : String.format("%2d/24", fromHands));
        }
        System.out.printf(Locale.US,
                "%npannello: %d foto usabili, %.1f orologi letti in media%nlancette: %d foto usabili, %.1f in media%n",
                panelOk, panelOk == 0 ? 0 : panelTotal / (double) panelOk,
                handsOk, handsOk == 0 ? 0 : handsTotal / (double) handsOk);
    }

    /** Clocks where the detector found the two strokes it needs. */
    private static int readableClocks(GrayImage photo, double[][] corners) {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                photo, corners, HandGeometry.uniformPose(0, 90), opt);
        int n = 0;
        for (HandDetector.ClockDetection det : res.detections) {
            if (det.peaks.size() >= 2) {
                n++;
            }
        }
        return n;
    }
}
