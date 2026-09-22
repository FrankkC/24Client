package it.comi.a24client.calib;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Shows a photo and lets the user place the four corner hubs, with a magnifier while
 * dragging (the taps must land near the rounded end of the hands; the refinement then
 * tolerates about 0.2 of a clock pitch).
 */
public class PhotoTapView extends View {

    public interface OnTapsChanged {
        void onTapsChanged(int activeIndex, int placed);
    }

    private static final String[] NAMES = {"in alto a sx", "in alto a dx", "in basso a dx", "in basso a sx"};

    private Bitmap bitmap;
    private final float[][] taps = new float[4][];   // image pixels
    private int active = 0;
    private boolean dragging;
    private boolean userEdited;
    private float touchX, touchY;
    private OnTapsChanged listener;

    private final Matrix imageToView = new Matrix();
    private final Matrix viewToImage = new Matrix();
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loupePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loupeBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public PhotoTapView(Context context) {
        super(context);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(3);
        textPaint.setTextSize(28);
        textPaint.setColor(Color.WHITE);
        loupeBorder.setStyle(Paint.Style.STROKE);
        loupeBorder.setStrokeWidth(3);
        loupeBorder.setColor(Color.WHITE);
        gridPaint.setColor(Color.argb(200, 255, 80, 80));
        gridPaint.setStrokeWidth(2);
    }

    public void setBitmap(Bitmap bm) {
        this.bitmap = bm;
        for (int i = 0; i < 4; i++) {
            taps[i] = null;
        }
        userEdited = false;
        active = 0;
        invalidate();
        notifyChanged();
    }

    public Bitmap getBitmap() {
        return bitmap;
    }

    public void setOnTapsChanged(OnTapsChanged l) {
        this.listener = l;
    }

    public void setActive(int index) {
        active = Math.max(0, Math.min(3, index));
        invalidate();
        notifyChanged();
    }

    public int getActive() {
        return active;
    }

    /** True once the user has dragged a marker, so the app stops overwriting the message. */
    public boolean isUserEdited() {
        return userEdited;
    }

    public String activeName() {
        return NAMES[active];
    }

    public int placedCount() {
        int n = 0;
        for (float[] t : taps) {
            if (t != null) {
                n++;
            }
        }
        return n;
    }

    /** Taps as {x,y} image pixels in the order TL, TR, BR, BL, or null when incomplete. */
    public double[][] getTaps() {
        double[][] out = new double[4][];
        for (int i = 0; i < 4; i++) {
            if (taps[i] == null) {
                return null;
            }
            out[i] = new double[]{taps[i][0], taps[i][1]};
        }
        return out;
    }

    /** Place the four hubs found automatically; the user can still drag them. */
    public void setTaps(double[][] corners) {
        for (int i = 0; i < 4; i++) {
            taps[i] = new float[]{(float) corners[i][0], (float) corners[i][1]};
        }
        userEdited = false;
        active = 0;
        invalidate();
        notifyChanged();
    }

    /** Sensible starting positions: a rectangle inset by a fifth of the photo. */
    public void presetTaps() {
        if (bitmap == null) {
            return;
        }
        float w = bitmap.getWidth(), h = bitmap.getHeight();
        taps[0] = new float[]{w * 0.22f, h * 0.18f};
        taps[1] = new float[]{w * 0.78f, h * 0.18f};
        taps[2] = new float[]{w * 0.78f, h * 0.82f};
        taps[3] = new float[]{w * 0.22f, h * 0.82f};
        active = 0;
        invalidate();
        notifyChanged();
    }

    private void notifyChanged() {
        if (listener != null) {
            listener.onTapsChanged(active, placedCount());
        }
    }

    private void updateMatrix() {
        if (bitmap == null) {
            return;
        }
        RectF src = new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight());
        RectF dst = new RectF(0, 0, getWidth(), getHeight());
        imageToView.setRectToRect(src, dst, Matrix.ScaleToFit.CENTER);
        imageToView.invert(viewToImage);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        if (bitmap == null) {
            canvas.drawText("Nessuna foto", 20, 60, textPaint);
            return;
        }
        updateMatrix();
        canvas.drawBitmap(bitmap, imageToView, null);
        float[] pt = new float[2];
        for (int i = 0; i < 4; i++) {
            if (taps[i] == null) {
                continue;
            }
            pt[0] = taps[i][0];
            pt[1] = taps[i][1];
            imageToView.mapPoints(pt);
            markerPaint.setColor(i == active ? Color.CYAN : Color.argb(200, 255, 170, 0));
            canvas.drawCircle(pt[0], pt[1], 18, markerPaint);
            canvas.drawLine(pt[0] - 26, pt[1], pt[0] + 26, pt[1], markerPaint);
            canvas.drawLine(pt[0], pt[1] - 26, pt[0], pt[1] + 26, markerPaint);
            textPaint.setColor(i == active ? Color.CYAN : Color.WHITE);
            canvas.drawText(String.valueOf(i + 1), pt[0] + 22, pt[1] - 22, textPaint);
        }
        if (dragging) {
            drawLoupe(canvas);
        }
    }

    private void drawLoupe(Canvas canvas) {
        float r = Math.min(getWidth(), getHeight()) * 0.18f;
        float cx = touchX < getWidth() / 2f ? getWidth() - r - 16 : r + 16;
        float cy = r + 16;
        float zoom = 4f;
        Matrix m = new Matrix(imageToView);
        m.postTranslate(-touchX, -touchY);
        m.postScale(zoom, zoom);
        m.postTranslate(cx, cy);
        BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setLocalMatrix(m);
        loupePaint.setShader(shader);
        canvas.drawCircle(cx, cy, r, loupePaint);
        loupePaint.setShader(null);
        canvas.drawCircle(cx, cy, r, loupeBorder);
        canvas.drawLine(cx - 20, cy, cx + 20, cy, gridPaint);
        canvas.drawLine(cx, cy - 20, cx, cy + 20, gridPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (bitmap == null) {
            return false;
        }
        updateMatrix();
        touchX = event.getX();
        touchY = event.getY();
        float[] pt = {touchX, touchY};
        viewToImage.mapPoints(pt);
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                active = nearestTapOr(active, touchX, touchY);
                dragging = true;
                userEdited = true;
                // fall through
            case MotionEvent.ACTION_MOVE:
                taps[active] = new float[]{pt[0], pt[1]};
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                taps[active] = new float[]{pt[0], pt[1]};
                if (placedCount() < 4) {
                    for (int i = 0; i < 4; i++) {
                        if (taps[i] == null) {
                            active = i;
                            break;
                        }
                    }
                }
                invalidate();
                notifyChanged();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    /** Grab an existing marker when the touch starts near it, so it can be nudged. */
    private int nearestTapOr(int fallback, float vx, float vy) {
        int best = -1;
        float bestD = 60;
        float[] pt = new float[2];
        for (int i = 0; i < 4; i++) {
            if (taps[i] == null) {
                continue;
            }
            pt[0] = taps[i][0];
            pt[1] = taps[i][1];
            imageToView.mapPoints(pt);
            float d = (float) Math.hypot(pt[0] - vx, pt[1] - vy);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best >= 0 ? best : fallback;
    }
}
