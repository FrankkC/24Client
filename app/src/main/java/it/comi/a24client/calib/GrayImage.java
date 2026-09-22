package it.comi.a24client.calib;

/** Grey image as floats in [0,1] with bilinear sampling (0 outside). */
public final class GrayImage {

    public final int width;
    public final int height;
    public final float[] data;

    public GrayImage(int width, int height, float[] data) {
        this.width = width;
        this.height = height;
        this.data = data;
    }

    public GrayImage(int width, int height) {
        this(width, height, new float[width * height]);
    }

    /** From ARGB pixels as Bitmap.getPixels returns them. */
    public static GrayImage fromArgb(int[] px, int width, int height) {
        float[] d = new float[width * height];
        for (int i = 0; i < d.length; i++) {
            int p = px[i];
            int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
            d[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
        }
        return new GrayImage(width, height, d);
    }

    public float get(int x, int y) {
        return data[y * width + x];
    }

    public void set(int x, int y, float v) {
        data[y * width + x] = v;
    }

    public float bilinear(double x, double y) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        if (x0 < 0 || y0 < 0 || x0 >= width - 1 || y0 >= height - 1) {
            return 0f;
        }
        float fx = (float) (x - x0);
        float fy = (float) (y - y0);
        int i = y0 * width + x0;
        float p00 = data[i], p01 = data[i + 1], p10 = data[i + width], p11 = data[i + width + 1];
        return p00 * (1 - fx) * (1 - fy) + p01 * fx * (1 - fy) + p10 * (1 - fx) * fy + p11 * fx * fy;
    }
}
