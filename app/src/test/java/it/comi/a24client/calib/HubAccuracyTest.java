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
 * How right are the hub positions, judged without anyone saying where they should be?
 *
 * The axis of a clock is where the two hands cross, and each hand's axis is fitted from its
 * own pixels, so their intersection is an independent reading of the hub. The distance from
 * the grid's hub to that intersection is therefore a real error, not a comparison against
 * another guess. Reported in pixels and as a fraction of the spacing between clocks, which
 * is what matters: the detector tolerates about 0.2 of a pitch.
 */
public class HubAccuracyTest {

    @Test
    public void hubErrorPerPhoto() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        List<Double> allMedians = new ArrayList<>();
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            String name = f.getName().replace("calib_", "").replace(".pgm", "");
            FaceFinder.Result panel = FaceFinder.find(photo);
            AutoCorners.Result hands = AutoCorners.find(photo, 0, 90);
            if (!hands.ok()) {
                hands = AutoCorners.find(photo, 0, 120);
            }
            String panelLine = panel.ok() ? report(photo, FaceFinder.hubCorners(panel.corners), allMedians) : "  -  ";
            String handsLine = hands.ok() ? report(photo, hands.corners, null) : "  -  ";
            System.out.printf(Locale.US, "%-16s quadrante %-28s lancette %s%n", name, panelLine, handsLine);
        }
        if (!allMedians.isEmpty()) {
            Collections.sort(allMedians);
            System.out.printf(Locale.US, "%nerrore mediano del quadrante su %d foto: %.3f di passo (peggiore %.3f)%n",
                    allMedians.size(), allMedians.get(allMedians.size() / 2), allMedians.get(allMedians.size() - 1));
        }
    }

    /** Median and worst distance from the grid hub to the crossing of the two hand axes. */
    static String report(GrayImage photo, double[][] corners, List<Double> collect) {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        opt.refineCorners = false;      // judge the geometry as given, not after nudging it
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                photo, corners, HandGeometry.uniformPose(0, 90), opt);
        double pitch = Math.min(res.rect.canonical.pitch, res.rect.canonical.pitchV());
        List<Double> errors = new ArrayList<>();
        for (HandDetector.ClockDetection det : res.detections) {
            if (det.hubNote.isEmpty() && det.hubShift > 0) {
                errors.add(det.hubShift / pitch);
            }
        }
        if (errors.size() < 8) {
            return String.format(Locale.US, "solo %d mozzi leggibili", errors.size());
        }
        Collections.sort(errors);
        double median = errors.get(errors.size() / 2);
        if (collect != null) {
            collect.add(median);
        }
        return String.format(Locale.US, "%2d mozzi, mediana %.3f, peggiore %.3f di passo",
                errors.size(), median, errors.get(errors.size() - 1));
    }
}
