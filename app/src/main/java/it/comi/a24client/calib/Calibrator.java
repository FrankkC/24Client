package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import it.comi.a24client.L;

/** Match detected peaks to expected hands, compute errors, propose FINETUNEs. Port of calibrate.py. */
public final class Calibrator {

    public enum Status {
        OK, CORRECT, CONFIRM, AMBIGUOUS, OVERLAP, MISSING, NODATA;

        /** What this status is called on screen. */
        public String text() {
            switch (this) {
                case OK:
                    return L.t("a posto", "fine");
                case CORRECT:
                    return L.t("da correggere", "to correct");
                case CONFIRM:
                    return L.t("da confermare", "to confirm");
                case AMBIGUOUS:
                    return L.t("ambigua", "ambiguous");
                case OVERLAP:
                    return L.t("sovrapposta, lasciata ferma", "overlapping, left alone");
                case MISSING:
                    return L.t("non trovata", "not found");
                default:
                    return L.t("illeggibile", "unreadable");
            }
        }

        /** Plural, for counting them. */
        public String plural() {
            switch (this) {
                case OK:
                    return L.t("a posto", "fine");
                case CORRECT:
                    return L.t("da correggere", "to correct");
                case CONFIRM:
                    return L.t("da confermare", "to confirm");
                case AMBIGUOUS:
                    return L.t("ambigue", "ambiguous");
                case OVERLAP:
                    return L.t("sovrapposte, lasciate ferme", "overlapping, left alone");
                case MISSING:
                    return L.t("non trovate", "not found");
                default:
                    return L.t("illeggibili", "unreadable");
            }
        }
    }

    public static final class Config {
        public double tolDeg = 2.0;
        public double maxAutoDeg = 45.0;
        /**
         * Small corrections overshoot: measured on the clock, a hand asked for 2.19 degrees
         * moved 4.40, while one asked for 20.85 moved 22.1. That is roughly a fixed extra
         * of a degree or two whatever the size, so a correction of the full error makes a
         * small one flip sign and the loop never settles. Below `dampBelowDeg` the app asks
         * for only part of the error, which converges whether the extra is there or not.
         */
        public double dampBelowDeg = 6.0;
        public double damping = 0.6;
        /** Below this difference between the two pairings, the clock is genuinely ambiguous. */
        public double pairingMarginDeg = 15.0;
    }

    public static final class HandResult {
        public int col, row, hand;
        public double expected;
        public double detected = Double.NaN;
        public double error = Double.NaN;
        public Status status = Status.NODATA;
        public double delta = Double.NaN;
        public String command;
        public String note = "";
        public boolean selected;   // UI: apply this correction

        public int id() {
            return HandGeometry.handId(col, row, hand);
        }

        public String label() {
            return HandGeometry.label(id());
        }
    }

    private Calibrator() {
    }

    public static List<HandResult> evaluate(List<HandDetector.ClockDetection> dets, double[] expected, Config cfg) {
        return evaluate(dets, expected, null, cfg);
    }

    /**
     * @param seen where each hand was last actually observed, or NaN where it has never
     *             been seen. Detected strokes are matched to those positions instead of to
     *             the nominal ones, which is what keeps a hand that is far out of place
     *             attached to its own identity from one photo to the next. Errors are still
     *             measured against `expected`.
     */
    public static List<HandResult> evaluate(List<HandDetector.ClockDetection> dets, double[] expected,
                                            double[] seen, Config cfg) {
        List<HandResult> out = new ArrayList<>();
        for (HandDetector.ClockDetection det : dets) {
            int idA = HandGeometry.handId(det.col, det.row, 0);
            int idB = HandGeometry.handId(det.col, det.row, 1);
            double[] exp = {expected[idA], expected[idB]};
            boolean known = seen != null && !Double.isNaN(seen[idA]) && !Double.isNaN(seen[idB]);
            double[] target = known ? new double[]{seen[idA], seen[idB]} : exp;
            out.addAll(evaluateClock(det, exp, target, cfg, known));
        }
        return out;
    }

    private static double pick(double seen, double fallback) {
        return Double.isNaN(seen) ? fallback : seen;
    }

    private static HandResult make(HandDetector.ClockDetection det, int hand, double exp, double detected,
                                   double error, Status status, String note) {
        return make(det, hand, exp, detected, error, status, note, new Config(), false);
    }

    private static HandResult make(HandDetector.ClockDetection det, int hand, double exp, double detected,
                                   double error, Status status, String note, Config cfg) {
        return make(det, hand, exp, detected, error, status, note, cfg, false);
    }

    /**
     * @param identityKnown true when this hand has been told from its neighbour by
     *                      something better than a guess, which is what makes a large
     *                      correction safe to offer ready to go.
     */
    private static HandResult make(HandDetector.ClockDetection det, int hand, double exp, double detected,
                                   double error, Status status, String note, Config cfg, boolean identityKnown) {
        HandResult r = new HandResult();
        r.col = det.col;
        r.row = det.row;
        r.hand = hand;
        r.expected = exp;
        r.detected = detected;
        r.error = error;
        r.status = status;
        r.note = note == null ? "" : note;
        if (status == Status.CORRECT || status == Status.CONFIRM) {
            r.delta = -error * (Math.abs(error) < cfg.dampBelowDeg ? cfg.damping : 1.0);
            r.command = HandGeometry.finetuneCommand(det.col, det.row, hand, r.delta);
            r.selected = status == Status.CORRECT || identityKnown;
        }
        return r;
    }

    private static Status statusFor(double err, Config cfg) {
        double a = Math.abs(err);
        return a <= cfg.tolDeg ? Status.OK : (a <= cfg.maxAutoDeg ? Status.CORRECT : Status.CONFIRM);
    }

    private static List<HandResult> both(HandDetector.ClockDetection det, double[] exp, Status status, String note) {
        List<HandResult> out = new ArrayList<>();
        for (int h = 0; h < 2; h++) {
            out.add(make(det, h, exp[h], Double.NaN, Double.NaN, status, note));
        }
        return out;
    }

    public static List<HandResult> evaluateClock(HandDetector.ClockDetection det, double[] exp, Config cfg) {
        return evaluateClock(det, exp, exp, cfg, false);
    }

    public static List<HandResult> evaluateClock(HandDetector.ClockDetection det, double[] exp,
                                                 double[] target, Config cfg) {
        return evaluateClock(det, exp, target, cfg, target != exp);
    }

    /**
     * `target` is where each hand is expected to appear in this photo (the last place it
     * was seen, when that is known); `exp` is where it should be. They differ for a hand
     * that has drifted far: matching on `target` keeps the two hands from swapping
     * identities, while the correction is still computed against `exp`.
     */
    private static List<HandResult> evaluateClock(HandDetector.ClockDetection det, double[] exp,
                                                  double[] target, Config cfg, boolean identityKnown) {
        if (!det.note.isEmpty()) {
            return both(det, exp, Status.NODATA, det.note);
        }
        List<HandDetector.Peak> peaks = det.peaks;
        if (peaks.isEmpty()) {
            return both(det, exp, Status.MISSING, L.t("nessuna lancetta trovata", "no hand found"));
        }
        // Hands commanded to the same angle, which is how half the digits are drawn.
        // One stroke in the right place says both are fine. One stroke out of place says
        // nothing about which hand carries the error: the two merge into a single bar
        // whether one is out or both are, and almost always it is one. Spreading the
        // correction over both would move the hand that was right. So nothing is
        // proposed, and the clock is listed as left alone rather than corrected.
        if (Math.abs(HandGeometry.wrap(target[0] - target[1])) < 10.0) {
            if (peaks.size() == 1) {
                double err = HandGeometry.wrap(peaks.get(0).angle - exp[0]);
                if (statusFor(err, cfg) == Status.OK) {
                    List<HandResult> out = new ArrayList<>();
                    for (int h = 0; h < 2; h++) {
                        out.add(make(det, h, exp[h], peaks.get(0).angle, err, Status.OK, "", cfg));
                    }
                    return out;
                }
                return both(det, exp, Status.OVERLAP, String.format(Locale.US,
                        L.t("lancette previste sovrapposte: una riga sola a %+.1f gradi, "
                                        + "non si sa a quale delle due appartiene l'errore",
                                "hands expected on top of each other: one bar %+.1f degrees out, "
                                        + "no telling which hand carries the error"), err));
            }
            return both(det, exp, Status.OVERLAP,
                    L.f("lancette previste sovrapposte ma ne vedo %d separate: una e' fuori, non si sa quale",
                            "hands expected on top of each other but %d seen apart: one is out, no telling which",
                            peaks.size()));
        }
        if (peaks.size() < 2) {
            return both(det, exp, Status.AMBIGUOUS, L.t("trovata una lancetta sola invece di due: o sono sovrapposte, o una e' fuori di piu' di 45 gradi",
                            "one hand found where there should be two: either they overlap, or one is more than 45 deg out"));
        }
        // Pair the two strongest strokes with the two hands as a whole rather than one at
        // a time: taking each stroke's nearest hand can send both to the same one, which
        // says nothing, while comparing the two possible pairings always has an answer.
        List<HandDetector.Peak> two = new ArrayList<>(peaks);
        two.sort((x, y) -> Double.compare(y.strength, x.strength));
        HandDetector.Peak p0 = two.get(0);
        HandDetector.Peak p1 = two.get(1);
        double straight = Math.abs(HandGeometry.wrap(p0.angle - target[0]))
                + Math.abs(HandGeometry.wrap(p1.angle - target[1]));
        double crossed = Math.abs(HandGeometry.wrap(p1.angle - target[0]))
                + Math.abs(HandGeometry.wrap(p0.angle - target[1]));
        if (Math.abs(straight - crossed) < cfg.pairingMarginDeg) {
            return both(det, exp, Status.AMBIGUOUS, String.format(Locale.US,
                    "le due lancette a %.1f e %.1f stanno ugualmente bene in entrambi i versi: "
                            + "serve la seconda posa", p0.angle, p1.angle));
        }
        HandDetector.Peak forA = straight <= crossed ? p0 : p1;
        HandDetector.Peak forB = straight <= crossed ? p1 : p0;
        String extra = peaks.size() > 2 ? L.t("altri riflessi ignorati", "other glints ignored") : "";

        List<HandResult> out = new ArrayList<>();
        boolean doubtful = false;
        for (int h = 0; h < 2; h++) {
            HandDetector.Peak best = h == 0 ? forA : forB;
            double err = HandGeometry.wrap(best.angle - exp[h]);
            Status status = statusFor(err, cfg);
            doubtful |= status == Status.CONFIRM;
            out.add(make(det, h, exp[h], best.angle, err, status, extra, cfg, identityKnown));
        }
        // One hand beyond the automatic limit means the pairing itself is in doubt: the
        // other reading may belong to this hand and look reassuringly small while being
        // the wrong stroke. Until the identities are known, nothing here is applied on its
        // own. The second pose settles it by moving one hand and only one.
        if (doubtful && !identityKnown) {
            for (HandResult r : out) {
                r.selected = false;
                if (r.status == Status.CORRECT) {
                    r.status = Status.CONFIRM;
                    r.note = "l'altra lancetta di questo orologio e' molto fuori posto: "
                            + "usa la seconda posa prima di applicare";
                }
            }
        }
        return out;
    }

    /**
     * Evaluate a clock whose hands have been told apart by other means (see
     * {@link Disambiguator}), so the usual nearest-expected rule is not used.
     */
    public static List<HandResult> evaluateWithAssignment(HandDetector.ClockDetection det, double[] exp,
                                                          Config cfg, int handAIndex) {
        if (det.peaks.size() != 2 || handAIndex < 0 || handAIndex > 1) {
            return both(det, exp, Status.AMBIGUOUS, L.t("assegnazione non risolta", "identities not settled"));
        }
        List<HandResult> out = new ArrayList<>();
        for (int h = 0; h < 2; h++) {
            HandDetector.Peak p = det.peaks.get(h == 0 ? handAIndex : 1 - handAIndex);
            double err = HandGeometry.wrap(p.angle - exp[h]);
            out.add(make(det, h, exp[h], p.angle, err, statusFor(err, cfg), L.t("riconosciuta con la seconda posa", "told apart by the second pose"), cfg, true));
        }
        return out;
    }

    /**
     * Both hands measured from the one stroke they are known to be sharing. Used after the
     * second pose has driven B onto A: which is which no longer matters, since they are in
     * the same place, and each is compared with its own expected position.
     */
    public static List<HandResult> evaluateOverlapping(HandDetector.ClockDetection det, double[] exp,
                                                       Config cfg, String note) {
        if (det.peaks.size() != 1) {
            return both(det, exp, Status.AMBIGUOUS, L.t("assegnazione non risolta", "identities not settled"));
        }
        double angle = det.peaks.get(0).angle;
        List<HandResult> out = new ArrayList<>();
        for (int h = 0; h < 2; h++) {
            double err = HandGeometry.wrap(angle - exp[h]);
            out.add(make(det, h, exp[h], angle, err, statusFor(err, cfg), note, cfg, true));
        }
        return out;
    }

    /**
     * Everything the app knows how to move, in the order it should be looked at. Includes
     * the hands whose error is beyond the automatic limit: their correction is worked out
     * and offered, but the box is not ticked, so a big move is always a deliberate choice
     * rather than something the app does on its own.
     */
    public static List<HandResult> proposals(List<HandResult> results) {
        List<HandResult> out = new ArrayList<>();
        for (HandResult r : results) {
            if (r.status == Status.CONFIRM && r.command != null) {
                out.add(r);
            }
        }
        for (HandResult r : results) {
            if (r.status == Status.CORRECT && r.command != null) {
                out.add(r);
            }
        }
        return out;
    }

    /** Hands that cannot be corrected at all until they can be measured. */
    public static List<HandResult> unreadable(List<HandResult> results) {
        List<HandResult> out = new ArrayList<>();
        for (HandResult r : results) {
            if (r.status == Status.AMBIGUOUS || r.status == Status.OVERLAP
                    || r.status == Status.MISSING || r.status == Status.NODATA) {
                out.add(r);
            }
        }
        return out;
    }

    public static String summary(List<HandResult> results) {
        int[] counts = new int[Status.values().length];
        for (HandResult r : results) {
            counts[r.status.ordinal()]++;
        }
        StringBuilder sb = new StringBuilder();
        for (Status s : Status.values()) {
            if (counts[s.ordinal()] > 0) {
                sb.append(sb.length() > 0 ? ", " : "")
                        .append(counts[s.ordinal()]).append(" ").append(s.plural());
            }
        }
        return sb.toString();
    }
}
