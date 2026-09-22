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
 * Where exactly does the panel-derived hub grid sit wrong?
 *
 * The truth is the refined hub: the point the hands actually turn about. For every clock this
 * measures the vector from the grid hub to that point, in units of a pitch, and fits
 *
 *     error = shift + stretch * (distance from the grid centre, in pitches)
 *
 * A shift means the hub grid is not centred in the panel; a stretch means the insets are wrong.
 * Both are read off directly, in one pass, rather than searched for.
 */
public class InsetDiagTest {

    /** Least squares for e = shift + stretch * u. */
    private static final class Fit {
        double n, su, suu, se, sue;

        void add(double u, double e) {
            n++;
            su += u;
            suu += u * u;
            se += e;
            sue += u * e;
        }

        double det() {
            return n * suu - su * su;
        }

        double shift() {
            return Math.abs(det()) < 1e-9 ? se / n : (se * suu - su * sue) / det();
        }

        double stretch() {
            return Math.abs(det()) < 1e-9 ? 0 : (n * sue - su * se) / det();
        }
    }

    @Test
    public void measureTheSystematicError() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        Fit fx = new Fit(), fy = new Fit();
        List<Double> radial = new ArrayList<>();
        int photos = 0;

        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result panel = FaceFinder.find(photo);
            if (!panel.ok()) {
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            opt.refineCorners = false;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo,
                    FaceFinder.hubCorners(panel.corners),
                    HandGeometry.uniformPose(0, 90), opt);
            Rectifier.Canonical can = res.rect.canonical;
            double pitch = can.pitch, pitchV = can.pitchV();
            double midX = (can.hubX(0) + can.hubX(HandGeometry.COLS - 1)) / 2;
            double midY = (can.hubY(0) + can.hubY(HandGeometry.ROWS - 1)) / 2;
            int used = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                if (!det.hubNote.isEmpty() || det.hubShift <= 0) {
                    continue;
                }
                double gx = can.hubX(det.col), gy = can.hubY(det.row);
                fx.add((gx - midX) / pitch, (det.cx - gx) / pitch);
                fy.add((gy - midY) / pitchV, (det.cy - gy) / pitchV);
                radial.add(det.hubShift / Math.min(pitch, pitchV));
                used++;
            }
            if (used > 0) {
                photos++;
            }
        }
        Assume.assumeTrue(radial.size() > 50);
        Collections.sort(radial);

        System.out.printf(Locale.US, "%d foto, %d orologi, errore radiale mediano %.4f di passo%n",
                photos, radial.size(), radial.get(radial.size() / 2));
        report("x", fx, HandGeometry.COLS - 1, FaceFinder.INSET_LEFT, FaceFinder.INSET_RIGHT);
        report("y", fy, HandGeometry.ROWS - 1, FaceFinder.INSET_TOP, FaceFinder.INSET_BOTTOM);
        System.out.println("(i bordi qui sono al netto della correzione di parallasse, che varia foto per foto)");
    }

    /**
     * Turn a fit into the insets it implies. The hub grid spans `span` pitches inside a panel of
     * width 1, currently from `near` to 1-`far`, so a stretch of s per pitch scales that span by
     * 1 + s and a shift of d pitches moves it by d/span of the span.
     */
    private static void report(String axis, Fit fit, int span, double near, double far) {
        double shift = fit.shift(), stretch = fit.stretch();
        System.out.printf(Locale.US, "  %s: spostamento %+.4f di passo, allargamento %+.5f per passo%n",
                axis, shift, stretch);
        double width = 1 - near - far;
        double newWidth = width * (1 + stretch);
        double newCentre = (near + 1 - far) / 2 + shift * width / span;
        System.out.printf(Locale.US, "     -> bordi %.4f e %.4f (ora %.4f e %.4f)%n",
                newCentre - newWidth / 2, 1 - (newCentre + newWidth / 2), near, far);
    }
}
