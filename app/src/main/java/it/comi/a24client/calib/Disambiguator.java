package it.comi.a24client.calib;

/**
 * Tells the two hands of a clock apart when their positions alone cannot.
 *
 * The hands are optically identical, so a single photo cannot say which detected stroke is
 * hand A and which is B. It can only be guessed from how far each is from where the
 * firmware believes it to be, which breaks down once a hand is more than half the pose
 * separation away.
 *
 * The way out is mechanical. The slave moves each hand by exactly the difference between
 * its old and new target, whatever the hand's error happens to be. So when the two hands
 * of a clock are sent on moves of different sizes, the second photo names them: the stroke
 * that shifted by A's amount is A, the one that shifted by B's amount is B. The simplest
 * case is a move that leaves A alone (a distance of zero is zero steps) and moves B only.
 * It also rescues the clocks whose hands overlapped in the first pose, since the second
 * pose pulls them apart.
 */
public final class Disambiguator {

    /** How far a hand may appear to have shifted and still count as having stood still. */
    private static final double STILL_TOLERANCE_DEG = 8.0;
    /** How far the moved hand may miss its expected shift. */
    private static final double MOVED_TOLERANCE_DEG = 12.0;

    private Disambiguator() {
    }

    /**
     * Which of `after` is hand A, given the angles seen before hand B was moved by
     * `movedByDeg`. Returns the index into `after`, or -1 when the two readings do not
     * tell a clear story (nothing moved, everything moved, or both fit equally well).
     */
    public static int handAIndex(double[] before, double[] after, double movedByDeg) {
        return handAIndex(before, after, 0.0, movedByDeg);
    }

    /**
     * Same, when both hands were commanded to move: hand A by `shiftA` degrees and hand B
     * by `shiftB`. The two shifts must differ, or the move says nothing.
     */
    public static int handAIndex(double[] before, double[] after, double shiftA, double shiftB) {
        if (before == null || after == null || after.length != 2 || before.length == 0) {
            return -1;
        }
        if (Math.abs(HandGeometry.wrap(shiftA - shiftB)) < STILL_TOLERANCE_DEG) {
            return -1;
        }
        double best = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        int bestIndex = -1;
        for (int i = 0; i < 2; i++) {
            double score = pairingCost(before, after[i], after[1 - i], shiftA, shiftB);
            if (score < best) {
                second = best;
                best = score;
                bestIndex = i;
            } else if (score < second) {
                second = score;
            }
        }
        // Both readings fitting equally well means the move did not separate this clock.
        if (bestIndex < 0 || best == Double.MAX_VALUE || second - best < STILL_TOLERANCE_DEG) {
            return -1;
        }
        return bestIndex;
    }

    /**
     * True when the move put hand B exactly on top of hand A, so the second photo shows one
     * stroke where the first showed two.
     *
     * This looks like a failure and is the opposite: it can only happen if B was sitting
     * `movedByDeg` behind A, which names both strokes of the first photo. Both hands are now
     * at the one angle seen, so both can be measured from it.
     */
    public static boolean collapsedOntoA(double[] before, double[] after, double movedByDeg) {
        return collapsedOntoA(before, after, 0.0, movedByDeg);
    }

    /** Same, with hand A commanded to move by `shiftA` and hand B by `shiftB`. */
    public static boolean collapsedOntoA(double[] before, double[] after, double shiftA, double shiftB) {
        if (before == null || after == null || after.length != 1 || before.length != 2) {
            return false;
        }
        if (Math.abs(HandGeometry.wrap(shiftA - shiftB)) < STILL_TOLERANCE_DEG) {
            return false;
        }
        double now = after[0];
        for (int j = 0; j < 2; j++) {
            boolean aArrived = Math.abs(HandGeometry.wrap(now - (before[j] + shiftA))) <= tolerance(shiftA);
            boolean bArrived = Math.abs(HandGeometry.wrap(now - (before[1 - j] + shiftB))) <= tolerance(shiftB);
            if (aArrived && bArrived) {
                return true;
            }
        }
        return false;
    }

    /** A hand that was not asked to move is held to the tighter tolerance. */
    private static double tolerance(double shift) {
        return Math.abs(HandGeometry.wrap(shift)) < 0.5 ? STILL_TOLERANCE_DEG : MOVED_TOLERANCE_DEG;
    }

    /**
     * Cost of the story "asA came from one earlier stroke moved by shiftA, and asB from
     * another moved by shiftB". The two must come from different strokes, unless only one
     * was seen before, which is the case where the hands overlapped and the move has just
     * pulled them apart.
     */
    private static double pairingCost(double[] before, double asA, double asB, double shiftA, double shiftB) {
        double best = Double.MAX_VALUE;
        for (int j = 0; j < before.length; j++) {
            double aCost = Math.abs(HandGeometry.wrap(asA - (before[j] + shiftA)));
            if (aCost > tolerance(shiftA)) {
                continue;
            }
            for (int k = 0; k < before.length; k++) {
                if (j == k && before.length > 1) {
                    continue;
                }
                double bCost = Math.abs(HandGeometry.wrap(asB - (before[k] + shiftB)));
                if (bCost > tolerance(shiftB)) {
                    continue;
                }
                best = Math.min(best, aCost + bCost);
            }
        }
        return best;
    }

}
