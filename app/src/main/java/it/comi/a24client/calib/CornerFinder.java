package it.comi.a24client.calib;

import it.comi.a24client.L;

/**
 * Where the four corner hubs are in a photo, which is what every later step is built on.
 *
 * Two independent ways to get there, tried in that order:
 *
 * 1. From the panel. The dark rectangle inside the wooden frame does not move, so the grid
 *    it gives is the same whatever the hands are doing. This is the one to trust.
 * 2. From the hands. Each clock in the calibration pose is a compact bright blob, and a
 *    grid can be fitted to their centres. Fast and accurate, but it fails exactly when the
 *    hands are far out of place, which is when calibration is most needed.
 *
 * Measured over 26 photos of the real clock: where the panel is found it reads 23.3 of the
 * 24 clocks on average against 20.9 for the hands, and on the worst photo 20 against 7. The
 * panel is not found when the clock is not fully inside the frame, and there the hands
 * still work, so the two together cover more than either alone.
 */
public final class CornerFinder {

    public enum Source { PANEL, HANDS, NONE }

    public static final class Result {
        public double[][] corners;
        public Source source = Source.NONE;
        public String note = "";
        /** How far the two methods disagreed, in pixels, when both had an answer. */
        public double disagreementPx = Double.NaN;

        public boolean ok() {
            return corners != null;
        }
    }

    /** Above this the two methods are telling different stories and the photo is suspect. */
    private static final double DISAGREEMENT_LIMIT_FRACTION = 0.25;

    private CornerFinder() {
    }

    /**
     * The grid from the panel alone, for a clock that is showing the time.
     *
     * The hand-derived grid cannot be used then: it locates a hub by correcting each blob's
     * centroid for how the two hands lie, which needs one pose shared by every clock. Showing
     * the time, each clock has its own pair of angles and that correction does not exist.
     */
    public static Result findFromPanel(GrayImage photo) {
        Result res = new Result();
        FaceFinder.Result panel = FaceFinder.find(photo);
        if (!panel.ok()) {
            res.note = panel.note;
            return res;
        }
        res.corners = FaceFinder.hubCorners(panel.corners);
        res.source = Source.PANEL;
        res.note = L.t("centri dal quadrante", "centres from the panel");
        return res;
    }

    /** Every clock with hand A at poseA and hand B at poseB (the SETCAL pose). */
    public static Result find(GrayImage photo, double poseA, double poseB) {
        return find(photo, HandGeometry.uniformPose(poseA, poseB));
    }

    /** Both ways, for a face whose hands are where `expectedPose` says (by hand id). */
    public static Result find(GrayImage photo, double[] expectedPose) {
        Result res = new Result();
        FaceFinder.Result panel = FaceFinder.find(photo);
        AutoCorners.Result hands = AutoCorners.find(photo, expectedPose);

        double[][] fromPanel = panel.ok() ? FaceFinder.hubCorners(panel.corners) : null;
        double[][] fromHands = hands.ok() ? hands.corners : null;

        if (fromPanel == null && fromHands == null) {
            res.note = panel.note + "; " + hands.note;
            return res;
        }
        if (fromPanel == null) {
            res.corners = fromHands;
            res.source = Source.HANDS;
            res.note = L.t("centri dalle lancette: ", "centres from the hands: ") + panel.note;
            return res;
        }
        if (fromHands == null) {
            res.corners = fromPanel;
            res.source = Source.PANEL;
            res.note = L.t("centri dal quadrante", "centres from the panel");
            return res;
        }

        // Two answers. Rather than trusting one on principle, ask each what it can read:
        // a geometry that is even slightly wrong loses clocks straight away, so counting
        // the clocks whose two hands are found says which one is right without any
        // assumption about why the other failed.
        res.disagreementPx = maxDistance(fromPanel, fromHands);
        if (res.disagreementPx < 0.08 * pitchOf(fromPanel)) {
            res.corners = fromPanel;
            res.source = Source.PANEL;
            res.note = L.t("centri dal quadrante, confermati dalle lancette", "centres from the panel, confirmed by the hands");
            return res;
        }
        int panelScore = readableClocks(photo, fromPanel, expectedPose);
        int handsScore = readableClocks(photo, fromHands, expectedPose);
        boolean panelWins = panelScore >= handsScore;
        res.corners = panelWins ? fromPanel : fromHands;
        res.source = panelWins ? Source.PANEL : Source.HANDS;
        res.note = String.format(java.util.Locale.US,
                L.t("centri %s (%d orologi contro %d, scarto %.0f px)",
                "centres %s (%d clocks against %d, %.0f px apart)"),
                panelWins ? L.t("dal quadrante", "from the panel") : L.t("dalle lancette", "from the hands"),
                Math.max(panelScore, handsScore), Math.min(panelScore, handsScore), res.disagreementPx);
        return res;
    }

    /**
     * How many clocks show their two hands with this geometry. Coarse on purpose: it only
     * has to rank two candidates, not measure anything.
     */
    static int readableClocks(GrayImage photo, double[][] corners, double[] expectedPose) {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.detect.stepDeg = 2.0;
        opt.detect.rStepPx = 2.0;
        opt.pitchRatio = 1.0;
        opt.maxPitch = 220;
        opt.refineCorners = false;
        try {
            CalibrationPipeline.Result res = CalibrationPipeline.run(photo, corners, expectedPose, opt);
            int n = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.peaks.size() >= 2) {
                    n++;
                }
            }
            return n;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static double pitchOf(double[][] corners) {
        return Math.hypot(corners[1][0] - corners[0][0], corners[1][1] - corners[0][1])
                / (HandGeometry.COLS - 1);
    }

    private static double maxDistance(double[][] a, double[][] b) {
        double worst = 0;
        for (int i = 0; i < 4; i++) {
            worst = Math.max(worst, Math.hypot(a[i][0] - b[i][0], a[i][1] - b[i][1]));
        }
        return worst;
    }
}
