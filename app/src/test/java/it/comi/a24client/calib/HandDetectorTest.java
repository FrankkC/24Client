package it.comi.a24client.calib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Synthetic clocks: two white capsule hands on a dark face, as in tools/handcal/tests. */
public class HandDetectorTest {

    private static final int PITCH = 160;

    private static GrayImage clock(double[] angles, double offX, double offY) {
        GrayImage g = new GrayImage(PITCH, PITCH);
        double cx = PITCH / 2.0 + offX, cy = PITCH / 2.0 + offY;
        for (int y = 0; y < PITCH; y++) {
            for (int x = 0; x < PITCH; x++) {
                g.set(x, y, 0.25f);
            }
        }
        // Antialiased capsules: coverage in [0,1] from the distance to the axis, as the
        // Python prototype renders them. A binary mask quantises the angle by ~1 deg.
        double halfW = 0.022 * PITCH;
        for (double a : angles) {
            double t = Math.toRadians(a);
            double tipX = cx + 0.44 * PITCH * Math.sin(t), tipY = cy - 0.44 * PITCH * Math.cos(t);
            double tailX = cx - 0.06 * PITCH * Math.sin(t), tailY = cy + 0.06 * PITCH * Math.cos(t);
            for (int y = 0; y < PITCH; y++) {
                for (int x = 0; x < PITCH; x++) {
                    double cov = Math.max(0, Math.min(1, halfW + 0.5 - distToSegment(x, y, tailX, tailY, tipX, tipY)));
                    if (cov > 0) {
                        g.set(x, y, (float) (g.get(x, y) * (1 - cov) + 0.92 * cov));
                    }
                }
            }
        }
        return g;
    }

    private static double distToSegment(double px, double py, double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0;
        double t = Math.max(0, Math.min(1, ((px - x0) * dx + (py - y0) * dy) / (dx * dx + dy * dy)));
        return Math.hypot(px - (x0 + t * dx), py - (y0 + t * dy));
    }

    private static HandDetector.Config cfg() {
        HandDetector.Config c = new HandDetector.Config();
        c.rOut = 0.42;
        return c;
    }

    @Test
    public void twoSeparatedHands() {
        double[][] cases = {{180, 90}, {0, 180}, {7.3, 274.6}, {0, 20}, {359.2, 89.5}};
        for (double[] angles : cases) {
            HandDetector.ClockDetection det = HandDetector.detectClock(clock(angles, 0, 0), 0, 0,
                    PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
            assertEquals("angles " + angles[0] + "/" + angles[1], 2, det.peaks.size());
            for (double a : angles) {
                double best = 360;
                for (HandDetector.Peak p : det.peaks) {
                    best = Math.min(best, Math.abs(HandGeometry.wrap(p.angle - a)));
                }
                assertTrue("angle " + a + " off by " + best, best < 0.3);
            }
        }
    }

    @Test
    public void overlappingHandsGiveOnePeak() {
        HandDetector.ClockDetection det = HandDetector.detectClock(clock(new double[]{45, 47}, 0, 0), 0, 0,
                PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
        assertEquals(1, det.peaks.size());
    }

    @Test
    public void closeHandsNeverReportAWrongAngle() {
        double[][] cases = {{0, 12}, {0, 8}, {45, 47}};
        for (double[] angles : cases) {
            HandDetector.ClockDetection det = HandDetector.detectClock(clock(angles, 0, 0), 0, 0,
                    PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
            assertTrue(det.peaks.size() <= 2);
            for (HandDetector.Peak p : det.peaks) {
                double best = 360;
                for (double a : angles) {
                    best = Math.min(best, Math.abs(HandGeometry.wrap(p.angle - a)));
                }
                assertTrue("reported " + p.angle + " for " + angles[0] + "/" + angles[1], best < 1.5);
            }
        }
    }

    @Test
    public void lineFitBeatsProfileWhenTheHubIsOff() {
        HandDetector.ClockDetection det = HandDetector.detectClock(clock(new double[]{90, 180}, 2.5, -2.0), 0, 0,
                PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
        assertEquals(2, det.peaks.size());
        for (HandDetector.Peak p : det.peaks) {
            double want = Math.abs(HandGeometry.wrap(p.angle - 90)) < 20 ? 90 : 180;
            assertTrue(Math.abs(HandGeometry.wrap(p.angleFit - want)) < 0.4);
            assertTrue(Math.abs(HandGeometry.wrap(p.angleFit - want)) <= Math.abs(HandGeometry.wrap(p.angleProfile - want)));
        }
    }

    @Test
    public void hubRefinementFindsTheAxisFromAnOffsetTap() {
        GrayImage g = clock(new double[]{0, 90}, 0, 0);
        HubRefiner.Result r = HubRefiner.refine(g, PITCH / 2.0 + 12, PITCH / 2.0 - 9, PITCH, cfg(), 6.0);
        assertTrue("note: " + r.note, r.note.isEmpty());
        assertTrue("moved to " + r.x + "," + r.y, Math.hypot(r.x - PITCH / 2.0, r.y - PITCH / 2.0) < 3.0);
    }

    @Test
    public void calibratorProposesTheCorrectFinetune() {
        HandDetector.ClockDetection det = HandDetector.detectClock(clock(new double[]{0, 95}, 0, 0), 1, 2,
                PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
        double[] exp = HandGeometry.uniformPose(0, 90);
        List<Calibrator.HandResult> out = Calibrator.evaluateClock(det,
                new double[]{exp[HandGeometry.handId(1, 2, 0)], exp[HandGeometry.handId(1, 2, 1)]}, new Calibrator.Config());
        assertEquals(2, out.size());
        assertEquals(Calibrator.Status.OK, out.get(0).status);
        assertEquals(Calibrator.Status.CORRECT, out.get(1).status);
        // A small correction is damped: the mechanism overshoots one by a degree or two.
        assertEquals(-5.0 * new Calibrator.Config().damping, out.get(1).delta, 0.3);
        assertTrue(out.get(1).command, out.get(1).command.startsWith("FINETUNE=2,1,1,-2.")
                || out.get(1).command.startsWith("FINETUNE=2,1,1,-3."));
    }

    /**
     * One bar where two overlapping hands were expected, 10 degrees out: the error is
     * almost always one hand's and the photo cannot say which, so neither is moved.
     */
    @Test
    public void overlappingExpectedHandsOutOfPlaceAreLeftAlone() {
        HandDetector.ClockDetection det = HandDetector.detectClock(clock(new double[]{100}, 0, 0), 0, 0,
                PITCH / 2.0, PITCH / 2.0, PITCH, cfg(), 6.0);
        List<Calibrator.HandResult> out = Calibrator.evaluateClock(det, new double[]{90, 90}, new Calibrator.Config());
        assertEquals(Calibrator.Status.OVERLAP, out.get(0).status);
        assertEquals(Calibrator.Status.OVERLAP, out.get(1).status);
        assertTrue(out.get(0).command == null && out.get(1).command == null);
        assertTrue(out.get(0).note, out.get(0).note.contains("+10."));
    }
}
