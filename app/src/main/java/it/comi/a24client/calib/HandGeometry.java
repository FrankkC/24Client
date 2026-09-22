package it.comi.a24client.calib;

import java.util.List;
import java.util.Locale;

/**
 * Physical grid <-> firmware mapping and angle helpers for Clock 24.
 *
 * The face is portrait: 4 columns (0..3, left to right) x 6 rows (0..5, top to bottom).
 * The four HHMM digits are 2x2 blocks of 2 columns x 3 rows (HH on top, MM below).
 * Two coaxial hands per clock: hand 0 = A (proximal), hand 1 = B (distal).
 * Angles: 0 = 12 o'clock, clockwise, [0, 360).
 *
 * Firmware: slave = col/2 + 1, POS index = row*4 + (col%2)*2 + hand,
 * FINETUNE=R,C,L,D with R = row, C = col, L = hand.
 * Port of tools/handcal/handcal/geometry.py (validated on real photos, 2026-09-21).
 */
public final class HandGeometry {

    public static final int COLS = 4;
    public static final int ROWS = 6;
    public static final int HANDS = 2;
    public static final int HAND_COUNT = COLS * ROWS * HANDS;
    public static final int STEPS_PER_DEGREE = 12;
    /** Fraction of a step to aim past the target; see snapToStep. */
    private static final double STEP_AIM = 0.25;
    public static final String[] HAND_NAMES = {"A", "B"};

    /** Font from Slave/ClockPositions.h: FONT[digit][row][k][hand], k = 0 left clock of the digit. */
    static final int[][][][] FONT = {
            {{{180, 90}, {180, 270}}, {{0, 180}, {0, 180}}, {{0, 90}, {0, 270}}},         // 0
            {{{225, 225}, {180, 180}}, {{225, 225}, {180, 0}}, {{225, 225}, {0, 0}}},     // 1
            {{{90, 90}, {180, 270}}, {{180, 90}, {0, 270}}, {{0, 90}, {270, 270}}},       // 2
            {{{90, 90}, {180, 270}}, {{90, 90}, {0, 270}}, {{90, 90}, {0, 270}}},         // 3
            {{{180, 180}, {180, 180}}, {{90, 0}, {180, 0}}, {{225, 225}, {0, 0}}},        // 4
            {{{180, 90}, {270, 270}}, {{0, 90}, {180, 270}}, {{90, 90}, {0, 270}}},       // 5
            {{{180, 90}, {270, 270}}, {{0, 180}, {180, 270}}, {{0, 90}, {0, 270}}},       // 6
            {{{90, 90}, {180, 270}}, {{225, 225}, {0, 180}}, {{225, 225}, {0, 0}}},       // 7
            {{{180, 90}, {180, 270}}, {{0, 90}, {0, 270}}, {{0, 90}, {0, 270}}},          // 8
            {{{180, 90}, {180, 270}}, {{0, 90}, {0, 180}}, {{90, 90}, {0, 270}}},         // 9
    };

    private HandGeometry() {
    }

    /** Wrap an angle difference into (-180, 180]. */
    public static double wrap(double deg) {
        double r = ((deg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return r == -180.0 ? 180.0 : r;
    }

    public static double norm360(double deg) {
        double r = deg % 360.0;
        return r < 0 ? r + 360.0 : r;
    }

    /** Dense id 0..47 of a hand, used to index the expected/result arrays. */
    public static int handId(int col, int row, int hand) {
        check(col, row, hand);
        return (row * COLS + col) * HANDS + hand;
    }

    public static int colOf(int id) {
        return (id / HANDS) % COLS;
    }

    public static int rowOf(int id) {
        return (id / HANDS) / COLS;
    }

    public static int handOf(int id) {
        return id % HANDS;
    }

    public static String label(int id) {
        return "c" + colOf(id) + " r" + rowOf(id) + " " + HAND_NAMES[handOf(id)];
    }

    /** (digit 0..3, k 0 = left clock of the digit, glyph row 0..2). */
    public static int[] digitOf(int col, int row) {
        return new int[]{(row / 3) * 2 + col / 2, col % 2, row % 3};
    }

    public static int slaveOf(int col) {
        return col / 2 + 1;
    }

    /** Position of the hand in the POS line of its slave. */
    public static int posIndexOf(int col, int row, int hand) {
        check(col, row, hand);
        return row * 4 + (col % 2) * 2 + hand;
    }

    /** Inverse of slaveOf/posIndexOf: {col, row, hand}. */
    public static int[] fromSlaveIndex(int slave, int index) {
        int board = index / 4;
        int motor = index % 4;
        return new int[]{(slave - 1) * 2 + motor / 2, board, motor % 2};
    }

    /** R, C, L as the Master parses FINETUNE=R,C,L,D. */
    public static int[] toFinetune(int col, int row, int hand) {
        check(col, row, hand);
        return new int[]{row, col, hand};
    }

    public static String finetuneCommand(int col, int row, int hand, double deltaDeg) {
        int[] rcl = toFinetune(col, row, hand);
        return String.format(Locale.US, "FINETUNE=%d,%d,%d,%+.2f", rcl[0], rcl[1], rcl[2], snapToStep(deltaDeg));
    }

    /**
     * The degrees to send so that the hand moves the nearest whole step.
     *
     * The slave converts degrees to steps with a cast to int, which truncates toward zero
     * rather than rounding, so asking for 2.35 degrees moves 28 steps (2.333) and the
     * correction always falls slightly short. Aiming past the step by a quarter of a step
     * makes the truncation land on the step we meant, which halves the worst-case error
     * from 1/12 to 1/24 of a degree, with no firmware change.
     *
     * A quarter and not a half: half a step sits exactly on the rounding boundary, so it
     * would give N with truncation but N+1 if the firmware ever switched to rounding to the
     * nearest step. A quarter gives N under both rules, so this stays correct whichever
     * conversion the slave uses.
     */
    public static double snapToStep(double deltaDeg) {
        long steps = Math.round(deltaDeg * STEPS_PER_DEGREE);
        return (steps + (steps >= 0 ? STEP_AIM : -STEP_AIM)) / (double) STEPS_PER_DEGREE;
    }

    /** What the slave does with the value it receives: truncate toward zero. */
    public static double quantizeDelta(double sentDeg) {
        return ((int) (sentDeg * STEPS_PER_DEGREE)) / (double) STEPS_PER_DEGREE;
    }

    /** How far the hand actually moves when we ask for deltaDeg through finetuneCommand. */
    public static double appliedDelta(double deltaDeg) {
        return Math.round(deltaDeg * STEPS_PER_DEGREE) / (double) STEPS_PER_DEGREE;
    }

    /** Expected angles (by hand id) while the face shows the 4 digits of hhmm. */
    public static double[] timePose(String hhmm) {
        if (hhmm == null || hhmm.length() != 4) {
            throw new IllegalArgumentException("time must be 4 digits");
        }
        double[] out = new double[HAND_COUNT];
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int[] d = digitOf(col, row);
                int digit = hhmm.charAt(d[0]) - '0';
                if (digit < 0 || digit > 9) {
                    throw new IllegalArgumentException("time must be 4 digits");
                }
                for (int hand = 0; hand < HANDS; hand++) {
                    out[handId(col, row, hand)] = FONT[digit][d[2]][d[1]][hand];
                }
            }
        }
        return out;
    }

    public static double[] zeroPose() {
        return timePose("0000");
    }

    /** Every clock with hand A at a and hand B at b (the SETCAL=a,b pose). */
    public static double[] uniformPose(double a, double b) {
        double[] out = new double[HAND_COUNT];
        for (int id = 0; id < HAND_COUNT; id++) {
            out[id] = handOf(id) == 0 ? norm360(a) : norm360(b);
        }
        return out;
    }

    /**
     * Parse the `POS 1 a0,...,a23` and `POS 2 ...` lines. Returns null unless both
     * slaves are present; later lines override earlier ones.
     */
    public static double[] parsePosLines(List<String> lines) {
        double[] out = new double[HAND_COUNT];
        boolean[] seen = new boolean[3];
        for (String raw : lines) {
            Double[] parsed = parsePosLine(raw);
            if (parsed == null) {
                continue;
            }
            int slave = parsed[0].intValue();
            for (int i = 0; i < 24; i++) {
                int[] crh = fromSlaveIndex(slave, i);
                out[handId(crh[0], crh[1], crh[2])] = norm360(parsed[i + 1]);
            }
            seen[slave] = true;
        }
        return seen[1] && seen[2] ? out : null;
    }

    /** {slave, a0..a23} or null if the line is not a valid POS line. */
    public static Double[] parsePosLine(String raw) {
        if (raw == null) {
            return null;
        }
        String line = raw.trim();
        if (!line.startsWith("POS ")) {
            return null;
        }
        String[] parts = line.split("\\s+", 3);
        if (parts.length < 3) {
            return null;
        }
        try {
            int slave = Integer.parseInt(parts[1]);
            String[] values = parts[2].split(",");
            if ((slave != 1 && slave != 2) || values.length != 24) {
                return null;
            }
            Double[] out = new Double[25];
            out[0] = (double) slave;
            for (int i = 0; i < 24; i++) {
                out[i + 1] = Double.parseDouble(values[i].trim());
            }
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Hands whose value differs from the pose by more than tol; empty when the pose matches. */
    public static java.util.List<String> checkPose(double[] actual, double[] pose, double tol) {
        java.util.List<String> bad = new java.util.ArrayList<>();
        for (int id = 0; id < HAND_COUNT; id++) {
            if (Math.abs(wrap(actual[id] - pose[id])) > tol) {
                bad.add(String.format(Locale.US, "%s: GETPOS %.2f, pose %.0f", label(id), actual[id], pose[id]));
            }
        }
        return bad;
    }

    private static void check(int col, int row, int hand) {
        if (col < 0 || col >= COLS || row < 0 || row >= ROWS || hand < 0 || hand >= HANDS) {
            throw new IllegalArgumentException("bad hand (" + col + "," + row + "," + hand + ")");
        }
    }
}
