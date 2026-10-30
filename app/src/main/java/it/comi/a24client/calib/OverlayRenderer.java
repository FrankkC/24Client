package it.comi.a24client.calib;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.util.List;
import java.util.Locale;

/** Draws the rectified face with expected (cyan) and detected (orange) hands. */
public final class OverlayRenderer {

    private static final int EXPECTED = Color.rgb(0, 200, 255);
    private static final int DETECTED = Color.rgb(255, 150, 0);

    private OverlayRenderer() {
    }

    public static int statusColor(Calibrator.Status s) {
        switch (s) {
            case OK:
                return Color.rgb(90, 230, 90);
            case CORRECT:
                return Color.rgb(255, 170, 0);
            case CONFIRM:
            case MISSING:
                return Color.rgb(255, 60, 60);
            case AMBIGUOUS:
                return Color.rgb(255, 80, 255);
            case OVERLAP:
                return Color.rgb(120, 170, 255);
            default:
                return Color.LTGRAY;
        }
    }

    public static Bitmap render(CalibrationPipeline.Result res, HandDetector.Config cfg) {
        GrayImage g = res.rect.image;
        Rectifier.Canonical can = res.rect.canonical;
        Bitmap bm = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888);
        int[] px = new int[g.width * g.height];
        for (int i = 0; i < px.length; i++) {
            int v = Math.max(0, Math.min(255, Math.round(g.data[i] * 255f)));
            px[i] = 0xff000000 | (v << 16) | (v << 8) | v;
        }
        bm.setPixels(px, 0, g.width, 0, 0, g.width, g.height);

        Canvas c = new Canvas(bm);
        double pitch = Math.min(can.pitch, can.pitchV());
        float lw = (float) Math.max(2, pitch * 0.02);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStrokeWidth(lw);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextSize((float) Math.max(14, pitch * 0.11));
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1);
        ring.setColor(Color.argb(120, 200, 200, 200));

        for (HandDetector.ClockDetection det : res.detections) {
            double cx = det.cx, cy = det.cy;
            float rr = (float) (cfg.rOut * pitch);
            c.drawCircle((float) cx, (float) cy, rr, ring);
            List<Calibrator.HandResult> hands = handsOf(res.results, det.col, det.row);
            for (Calibrator.HandResult r : hands) {
                line.setColor(EXPECTED);
                drawHand(c, line, cx, cy, r.expected, rr + 0.06 * pitch);
            }
            for (Calibrator.HandResult r : hands) {
                if (!Double.isNaN(r.detected)) {
                    line.setColor(DETECTED);
                    drawHand(c, line, cx, cy, r.detected, rr);
                }
            }
            StringBuilder sb = new StringBuilder();
            Calibrator.Status worst = Calibrator.Status.OK;
            for (Calibrator.HandResult r : hands) {
                sb.append(sb.length() > 0 ? "  " : "").append(HandGeometry.HAND_NAMES[r.hand]).append(": ");
                sb.append(Double.isNaN(r.error) ? r.status.text()
                        : String.format(Locale.US, "%+.1f", r.error));
                if (severity(r.status) > severity(worst)) {
                    worst = r.status;
                }
            }
            text.setColor(statusColor(worst));
            float tx = (float) (cx - 0.48 * can.pitch);
            float ty = (float) (cy + 0.48 * can.pitchV()) - 4;
            c.drawText(sb.toString(), tx, ty, text);
            text.setColor(Color.argb(200, 220, 220, 220));
            c.drawText("c" + det.col + " r" + det.row, tx, (float) (cy - 0.48 * can.pitchV()) + text.getTextSize(), text);
        }
        return bm;
    }

    private static int severity(Calibrator.Status s) {
        switch (s) {
            case OK:
                return 0;
            case CORRECT:
                return 1;
            case NODATA:
            case OVERLAP:
                return 2;
            case MISSING:
                return 3;
            case CONFIRM:
                return 4;
            default:
                return 5;
        }
    }

    private static List<Calibrator.HandResult> handsOf(List<Calibrator.HandResult> all, int col, int row) {
        List<Calibrator.HandResult> out = new java.util.ArrayList<>();
        for (Calibrator.HandResult r : all) {
            if (r.col == col && r.row == row) {
                out.add(r);
            }
        }
        return out;
    }

    private static void drawHand(Canvas c, Paint p, double cx, double cy, double angleDeg, double len) {
        double t = Math.toRadians(angleDeg);
        c.drawLine((float) cx, (float) cy, (float) (cx + len * Math.sin(t)), (float) (cy - len * Math.cos(t)), p);
    }
}
