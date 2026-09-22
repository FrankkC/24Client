package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import it.comi.a24client.L;

/**
 * Photo -> hand angles. Rectify from the 4 corner taps, refine the corner hubs in the
 * rectified image and re-rectify (twice), then refine every hub and detect the hands.
 * Port of run_pipeline in tools/handcal/handcal/__main__.py.
 */
public final class CalibrationPipeline {

    public static final class Options {
        public HandDetector.Config detect = new HandDetector.Config();
        public Calibrator.Config calib = new Calibrator.Config();
        public double pitchRatio = 1.0;     // Clock 24: square pitch
        public double maxPitch = 500.0;     // canonical px per clock, caps the work
        public boolean refineCorners = true;
        public boolean refineHubs = true;
        /**
         * Where each hand was last actually seen, or NaN where unknown. Lets a hand that is
         * far out of place keep its identity from one photo to the next; see
         * {@link Calibrator#evaluate(java.util.List, double[], double[], Calibrator.Config)}.
         */
        public double[] seen;
    }

    public static final class Result {
        public double[][] corners;                  // refined corner hubs in photo pixels
        public Rectifier.Result rect;
        public List<HandDetector.ClockDetection> detections;
        public List<Calibrator.HandResult> results;
        public final StringBuilder log = new StringBuilder();
    }

    private CalibrationPipeline() {
    }

    public static Result run(GrayImage photo, double[][] taps, double[] expected, Options opt) {
        Result res = new Result();
        double[][] corners = new double[4][];
        for (int i = 0; i < 4; i++) {
            corners[i] = taps[i].clone();
        }
        int[][] cornerIds = {{0, 0}, {HandGeometry.COLS - 1, 0}, {HandGeometry.COLS - 1, HandGeometry.ROWS - 1}, {0, HandGeometry.ROWS - 1}};
        if (opt.refineCorners) {
            for (int pass = 0; pass < 2; pass++) {
                Rectifier.Result rect = Rectifier.rectify(photo, corners, 0, opt.pitchRatio, opt.maxPitch);
                double pitch = Math.min(rect.canonical.pitch, rect.canonical.pitchV());
                double sidePx = opt.detect.ridgeOffsetPx(pitch);
                double[][] fresh = new double[4][];
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < 4; i++) {
                    double cx = rect.canonical.hubX(cornerIds[i][0]), cy = rect.canonical.hubY(cornerIds[i][1]);
                    HubRefiner.Result hr = HubRefiner.refine(rect.image, cx, cy, pitch, opt.detect, sidePx);
                    fresh[i] = rect.toImage.map(hr.x, hr.y);
                    sb.append(String.format(Locale.US, "%s(%.0f,%.0f)->(%.1f,%.1f) %.1fpx%s", i > 0 ? "; " : "",
                            corners[i][0], corners[i][1], fresh[i][0], fresh[i][1],
                            Math.hypot(fresh[i][0] - corners[i][0], fresh[i][1] - corners[i][1]),
                            hr.note.isEmpty() ? "" : " " + hr.note));
                }
                res.log.append(String.format(Locale.US, L.t("giro mirini %d (passo %.0f): %s%n", "marker pass %d (pitch %.0f): %s%n"), pass + 1, pitch, sb));
                corners = fresh;
            }
        }
        res.corners = corners;
        res.rect = Rectifier.rectify(photo, corners, 0, opt.pitchRatio, opt.maxPitch);
        Rectifier.Canonical can = res.rect.canonical;
        double pitch = Math.min(can.pitch, can.pitchV());
        double sidePx = opt.detect.ridgeOffsetPx(pitch);
        res.detections = new ArrayList<>();
        double maxShift = 0;
        for (int row = 0; row < HandGeometry.ROWS; row++) {
            for (int col = 0; col < HandGeometry.COLS; col++) {
                double cx = can.hubX(col), cy = can.hubY(row);
                String hubNote = "";
                if (opt.refineHubs) {
                    HubRefiner.Result hr = HubRefiner.refine(res.rect.image, cx, cy, pitch, opt.detect, sidePx);
                    cx = hr.x;
                    cy = hr.y;
                    hubNote = hr.note;
                }
                HandDetector.ClockDetection det = HandDetector.detectClock(res.rect.image, col, row, cx, cy, pitch, opt.detect, sidePx);
                det.hubShift = Math.hypot(cx - can.hubX(col), cy - can.hubY(row));
                det.hubNote = hubNote;
                maxShift = Math.max(maxShift, det.hubShift);
                res.detections.add(det);
            }
        }
        res.log.append(String.format(Locale.US, L.t("passo %.0f px, scarto massimo del mozzo %.1f px%n", "pitch %.0f px, worst hub shift %.1f px%n"), can.pitch, maxShift));
        res.results = Calibrator.evaluate(res.detections, expected, opt.seen, opt.calib);
        res.log.append(L.t("riepilogo: ", "summary: ")).append(Calibrator.summary(res.results)).append('\n');
        return res;
    }
}
