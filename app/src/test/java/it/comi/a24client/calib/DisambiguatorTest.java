package it.comi.a24client.calib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Going from pose (0, 90) to (0, 120) leaves hand A where it is and moves hand B by 30
 * degrees, whatever each hand's error happens to be. These are the readings that produces.
 */
public class DisambiguatorTest {

    private static final double MOVED = 30;

    @Test
    public void picksTheHandThatDidNotMove() {
        // A at 2 deg (error +2), B at 88 then 118 (error -2)
        assertEquals(0, Disambiguator.handAIndex(new double[]{2, 88}, new double[]{2, 118}, MOVED));
        // same clock, peaks reported in the other order
        assertEquals(1, Disambiguator.handAIndex(new double[]{88, 2}, new double[]{118, 2}, MOVED));
    }

    @Test
    public void worksWhenTheErrorIsBiggerThanTheAssignmentMargin() {
        // A drifted to 70 deg, well past the 45 deg frontier: nearest-expected would call
        // it B. The move settles it, because A is the one that stayed at 70.
        assertEquals(0, Disambiguator.handAIndex(new double[]{70, 91}, new double[]{70, 121}, MOVED));
        assertEquals(1, Disambiguator.handAIndex(new double[]{91, 70}, new double[]{121, 70}, MOVED));
    }

    @Test
    public void rescuesAClockWhoseHandsOverlapped() {
        // In the first pose both hands sat at 89: a single peak, nothing to assign.
        // The second pose pulls them apart and the one still at 89 is A.
        assertEquals(0, Disambiguator.handAIndex(new double[]{89}, new double[]{89, 119}, MOVED));
        assertEquals(1, Disambiguator.handAIndex(new double[]{89}, new double[]{119, 89}, MOVED));
    }

    @Test
    public void readsTheClockWhoseHandsCollapsedOntoEachOther() {
        // The case from the real clock: A at 55, B 30 deg behind at 25. The second pose moves
        // B by +30 and lands it on A, so the photo shows one stroke where there were two.
        // That can only happen if B was exactly 30 deg behind, which names both strokes.
        assertTrue(Disambiguator.collapsedOntoA(new double[]{55, 25}, new double[]{55}, MOVED));
        assertTrue(Disambiguator.collapsedOntoA(new double[]{25, 55}, new double[]{55}, MOVED));
        // with noise on every reading
        assertTrue(Disambiguator.collapsedOntoA(new double[]{54.4, 25.7}, new double[]{55.2}, MOVED));
        // across 0
        assertTrue(Disambiguator.collapsedOntoA(new double[]{10, 340}, new double[]{10.4}, MOVED));
    }

    @Test
    public void doesNotCallItACollapseWhenAHandIsSimplyMissing() {
        // one stroke, but the other was nowhere near 30 deg behind it: a hand has gone
        // missing rather than moved onto its neighbour
        assertFalse(Disambiguator.collapsedOntoA(new double[]{55, 200}, new double[]{55}, MOVED));
        // the remaining stroke is at neither of the earlier angles
        assertFalse(Disambiguator.collapsedOntoA(new double[]{55, 25}, new double[]{140}, MOVED));
        // nothing seen before, so the story cannot be checked
        assertFalse(Disambiguator.collapsedOntoA(new double[]{55}, new double[]{55}, MOVED));
        assertFalse(Disambiguator.collapsedOntoA(null, new double[]{55}, MOVED));
        // two strokes still visible: this is the ordinary case, not a collapse
        assertFalse(Disambiguator.collapsedOntoA(new double[]{55, 25}, new double[]{55, 55}, MOVED));
    }

    @Test
    public void copesWithMeasurementNoise() {
        assertEquals(0, Disambiguator.handAIndex(new double[]{1.6, 88.4}, new double[]{2.1, 117.3}, MOVED));
    }

    @Test
    public void handlesTheWrapAround() {
        // A near 12 o'clock reading just below 360, B moving across 0
        assertEquals(0, Disambiguator.handAIndex(new double[]{359.2, 340}, new double[]{359.6, 10.1}, MOVED));
    }

    @Test
    public void refusesWhenTheReadingsDoNotTellAStory() {
        // nothing moved: the pose change did not take effect
        assertEquals(-1, Disambiguator.handAIndex(new double[]{0, 90}, new double[]{0, 90}, MOVED));
        // both moved: something else disturbed the clock between the photos
        assertEquals(-1, Disambiguator.handAIndex(new double[]{0, 90}, new double[]{30, 120}, MOVED));
        // only one hand visible in the second photo
        assertEquals(-1, Disambiguator.handAIndex(new double[]{0, 90}, new double[]{0}, MOVED));
        assertEquals(-1, Disambiguator.handAIndex(null, new double[]{0, 30}, MOVED));
        assertEquals(-1, Disambiguator.handAIndex(new double[]{0, 90}, null, MOVED));
    }

    @Test
    public void refusesWhenBothReadingsFitEquallyWell() {
        // hands 30 deg apart and the move is also 30: either one could have moved
        assertEquals(-1, Disambiguator.handAIndex(new double[]{0, 30}, new double[]{0, 30}, MOVED));
    }

    @Test
    public void forcedAssignmentProducesTheRightCorrections() {
        HandDetector.ClockDetection det = new HandDetector.ClockDetection();
        det.col = 1;
        det.row = 2;
        det.peaks.add(peak(117.5));     // index 0: the hand that moved, so B
        det.peaks.add(peak(70.0));      // index 1: the hand that stayed, so A
        double[] exp = {0, 120};        // the second pose
        java.util.List<Calibrator.HandResult> out =
                Calibrator.evaluateWithAssignment(det, exp, new Calibrator.Config(), 1);
        assertEquals(2, out.size());
        assertEquals(70.0, out.get(0).error, 1e-9);      // hand A is 70 deg past its target
        assertEquals(-2.5, out.get(1).error, 1e-9);      // hand B is 2.5 deg short of 120
        assertEquals(Calibrator.Status.CONFIRM, out.get(0).status);
        assertEquals(Calibrator.Status.CORRECT, out.get(1).status);
        // 2.5 deg of error, damped to 1.5, then aimed a quarter step past 18 steps
        assertEquals("FINETUNE=2,1,1,+1.52", out.get(1).command);
    }

    private static HandDetector.Peak peak(double angle) {
        HandDetector.Peak p = new HandDetector.Peak();
        p.angle = angle;
        p.strength = 1.0;
        return p;
    }
}
