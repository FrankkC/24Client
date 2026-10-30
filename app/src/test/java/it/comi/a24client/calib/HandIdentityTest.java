package it.comi.a24client.calib;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A hand far out of place must keep its identity from one photo to the next.
 *
 * This is the failure seen on the clock on 2026-09-21: hand A of one clock sat at 181.6
 * degrees while the pose wanted it at 0. Matching the two strokes to the nominal positions
 * gave hand A the other stroke, 20 degrees from its target, so the app sent a 20 degree
 * correction to the motor of the hand that was actually half a turn away, pushing it
 * further out. Matching to where each hand was last seen keeps them apart.
 */
public class HandIdentityTest {

    private static HandDetector.ClockDetection clock(int col, int row, double... angles) {
        HandDetector.ClockDetection det = new HandDetector.ClockDetection();
        det.col = col;
        det.row = row;
        for (double a : angles) {
            HandDetector.Peak p = new HandDetector.Peak();
            p.angle = a;
            p.strength = 1.0;
            det.peaks.add(p);
        }
        return det;
    }

    private static double[] noneSeen() {
        double[] seen = new double[HandGeometry.HAND_COUNT];
        Arrays.fill(seen, Double.NaN);
        return seen;
    }

    @Test
    public void anUnknownClockWithOneHandFarOutIsNeverAutoCorrected() {
        // This is the trap: pairing by nominal position gives hand A a tidy 20 degree
        // error, which looks worth applying, while hand B lands 61 degrees out. The large
        // one says the pairing cannot be trusted, so neither hand may be applied blindly.
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(1, 3, 181.6, 339.4));
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), new Calibrator.Config());
        for (Calibrator.HandResult r : out) {
            assertEquals(Calibrator.Status.CONFIRM, r.status);
            org.junit.Assert.assertFalse("must not be ticked by default", r.selected);
        }
        // They are still offered, so a person can decide to make the big move; what must
        // never happen is the app making it on its own.
        assertEquals(2, Calibrator.proposals(out).size());
        for (Calibrator.HandResult r : Calibrator.proposals(out)) {
            org.junit.Assert.assertFalse(r.selected);
        }
    }

    @Test
    public void pairsTheStrokesAsAWholeInsteadOfOneAtATime() {
        // The clock that stayed stuck on 2026-09-21: strokes at 70.4 and 119.6 against a
        // 0/120 pose. Taking each stroke's nearest hand sends both to B and answers
        // nothing; comparing the two pairings gives 70.8 against 169.2, a clear winner.
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 3, 70.4, 119.6));
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), new Calibrator.Config());
        assertEquals(70.4, out.get(0).detected, 1e-9);
        assertEquals(119.6, out.get(1).detected, 1e-9);
        assertEquals(70.4, out.get(0).error, 1e-6);
        assertEquals(-0.4, out.get(1).error, 1e-6);
    }

    @Test
    public void stillRefusesWhenBothPairingsAreEquallyGood() {
        // Only strokes sitting either side of the midway point between the two targets
        // fit both ways. With a pose 120 degrees wide that means they are almost on top
        // of each other, which is the one case worth refusing.
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 3, 63.0, 57.0));
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), new Calibrator.Config());
        for (Calibrator.HandResult r : out) {
            assertEquals(Calibrator.Status.AMBIGUOUS, r.status);
        }
    }

    @Test
    public void aWideSpreadIsAlwaysDecidable() {
        // The pairing is in doubt only near that midway point, so a pose 120 degrees wide
        // settles nearly everything by itself. Both these used to come back ambiguous.
        for (double[] pair : new double[][]{{70.4, 119.6}, {40.0, 80.0}, {300.0, 180.0}}) {
            List<HandDetector.ClockDetection> dets = new ArrayList<>();
            dets.add(clock(0, 3, pair[0], pair[1]));
            for (Calibrator.HandResult r : Calibrator.evaluate(
                    dets, HandGeometry.uniformPose(0, 120), new Calibrator.Config())) {
                org.junit.Assert.assertNotEquals("strokes " + pair[0] + "/" + pair[1],
                        Calibrator.Status.AMBIGUOUS, r.status);
            }
        }
    }

    @Test
    public void aLargeCorrectionIsReadyToGoOnceTheIdentityIsKnown() {
        HandDetector.ClockDetection det = clock(1, 3, 117.5, 70.0);
        List<Calibrator.HandResult> out = Calibrator.evaluateWithAssignment(
                det, new double[]{0, 120}, new Calibrator.Config(), 1);
        assertEquals(Calibrator.Status.CONFIRM, out.get(0).status);
        org.junit.Assert.assertTrue("a big move is pre-ticked when we know which hand it is",
                out.get(0).selected);
    }

    @Test
    public void bothHandsAreMeasuredFromTheOneStrokeTheyShare() {
        // The clock from the 22:31 run: the second pose drove B onto A, and the photo shows a
        // single stroke at 55 where the pose expects A at 0 and B at 120. Knowing they are on
        // top of each other, each hand is measured against its own target: A is 55 out, B is
        // 65 the other way, and neither is guesswork.
        HandDetector.ClockDetection det = clock(3, 5, 55.0);
        List<Calibrator.HandResult> out = Calibrator.evaluateOverlapping(
                det, new double[]{0, 120}, new Calibrator.Config(), "sovrapposte");
        assertEquals(2, out.size());
        assertEquals(55.0, out.get(0).error, 0.01);
        assertEquals(-65.0, out.get(1).error, 0.01);
        for (Calibrator.HandResult r : out) {
            org.junit.Assert.assertNotEquals(Calibrator.Status.AMBIGUOUS, r.status);
            org.junit.Assert.assertTrue("a known identity means the correction is offered ready",
                    r.selected);
        }
    }

    /**
     * Hands commanded to the same angle, as in half the cells of the digits, are left alone
     * when their one stroke is out of place. The error is almost always one hand's, and the
     * photo cannot say which: spreading it over both would move the hand that was right.
     */
    @Test
    public void overlappingHandsOutOfPlaceAreLeftAlone() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 0, 230.0));
        double[] pose = new double[HandGeometry.HAND_COUNT];
        pose[HandGeometry.handId(0, 0, 0)] = 225;
        pose[HandGeometry.handId(0, 0, 1)] = 225;
        List<Calibrator.HandResult> out = Calibrator.evaluate(dets, pose, noneSeen(), new Calibrator.Config());
        assertEquals(2, out.size());
        for (Calibrator.HandResult r : out) {
            assertEquals(Calibrator.Status.OVERLAP, r.status);
            org.junit.Assert.assertNull("nothing is sent for a hand that cannot be told from its twin", r.command);
            org.junit.Assert.assertFalse(r.selected);
        }
        assertEquals(2, Calibrator.unreadable(out).size());
        assertEquals(0, Calibrator.proposals(out).size());
    }

    @Test
    public void overlappingHandsInPlaceAreFine() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 0, 226.0));
        double[] pose = new double[HandGeometry.HAND_COUNT];
        pose[HandGeometry.handId(0, 0, 0)] = 225;
        pose[HandGeometry.handId(0, 0, 1)] = 225;
        List<Calibrator.HandResult> out = Calibrator.evaluate(dets, pose, noneSeen(), new Calibrator.Config());
        assertEquals(Calibrator.Status.OK, out.get(0).status);
        assertEquals(Calibrator.Status.OK, out.get(1).status);
    }

    @Test
    public void overlappingHandsSeenApartAreLeftAlone() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 0, 225.0, 250.0));
        double[] pose = new double[HandGeometry.HAND_COUNT];
        pose[HandGeometry.handId(0, 0, 0)] = 225;
        pose[HandGeometry.handId(0, 0, 1)] = 225;
        List<Calibrator.HandResult> out = Calibrator.evaluate(dets, pose, noneSeen(), new Calibrator.Config());
        assertEquals(Calibrator.Status.OVERLAP, out.get(0).status);
        assertEquals(Calibrator.Status.OVERLAP, out.get(1).status);
        assertEquals(0, Calibrator.proposals(out).size());
    }

    @Test
    public void overlappingIsOnlyClaimedForASingleStroke() {
        List<Calibrator.HandResult> out = Calibrator.evaluateOverlapping(
                clock(3, 5, 55.0, 25.0), new double[]{0, 120}, new Calibrator.Config(), "x");
        assertEquals(Calibrator.Status.AMBIGUOUS, out.get(0).status);
    }

    @Test
    public void withoutMemoryTheStrokesSwap() {
        // pose A=0 B=120; A is really at 181.6, B at 339.4
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(1, 3, 181.6, 339.4));
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), new Calibrator.Config());
        // nearest-to-nominal hands the 339.4 stroke to A and calls it a 20 degree error
        assertEquals(339.4, out.get(0).detected, 1e-9);
        assertEquals(-20.6, out.get(0).error, 1e-6);
    }

    @Test
    public void withMemoryEachHandKeepsItsOwnStroke() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(1, 3, 181.6, 339.4));
        double[] seen = noneSeen();
        seen[HandGeometry.handId(1, 3, 0)] = 183.2;      // where A was last actually seen
        seen[HandGeometry.handId(1, 3, 1)] = 310.3;      // and B
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), seen, new Calibrator.Config());
        assertEquals(181.6, out.get(0).detected, 1e-9);
        assertEquals(-178.4, out.get(0).error, 1e-6);   // wrapped: nearly half a turn out
        assertEquals(Calibrator.Status.CONFIRM, out.get(0).status);   // needs a human, not a 20 deg nudge
        assertEquals(339.4, out.get(1).detected, 1e-9);
        assertEquals(-140.6, out.get(1).error, 1e-6);
        assertEquals(Calibrator.Status.CONFIRM, out.get(1).status);
    }

    @Test
    public void memoryDoesNotDisturbHealthyClocks() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(2, 3, 359.9, 120.9));
        double[] seen = noneSeen();
        seen[HandGeometry.handId(2, 3, 0)] = 0.1;
        seen[HandGeometry.handId(2, 3, 1)] = 120.4;
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), seen, new Calibrator.Config());
        assertEquals(-0.1, out.get(0).error, 1e-6);
        assertEquals(0.9, out.get(1).error, 1e-6);
        assertEquals(Calibrator.Status.OK, out.get(0).status);
        assertEquals(Calibrator.Status.OK, out.get(1).status);
    }

    @Test
    public void ahandNeverSeenFallsBackToTheNominalPosition() {
        List<HandDetector.ClockDetection> dets = new ArrayList<>();
        dets.add(clock(0, 0, 1.0, 119.0));
        double[] seen = noneSeen();
        List<Calibrator.HandResult> out =
                Calibrator.evaluate(dets, HandGeometry.uniformPose(0, 120), seen, new Calibrator.Config());
        assertEquals(1.0, out.get(0).error, 1e-6);
        assertEquals(-1.0, out.get(1).error, 1e-6);
    }

    @Test
    public void appliedCorrectionMovesTheRememberedPosition() {
        // what the screen does after a correction lands: the hand is now delta further on
        double before = 181.6;
        double delta = 19.19;
        double after = HandGeometry.norm360(before + HandGeometry.appliedDelta(delta));
        assertEquals(200.8, after, 0.1);
    }
}
