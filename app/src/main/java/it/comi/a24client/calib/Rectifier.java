package it.comi.a24client.calib;

/**
 * Canonical face space and 4-point rectification. Hub of clock (col,row) sits at
 * (P/2 + col*P, Pv/2 + row*Pv), Pv = P * ratio. Port of tools/handcal/handcal/rectify.py.
 */
public final class Rectifier {

    public static final class Canonical {
        public final double pitch;
        public final double ratio;

        public Canonical(double pitch, double ratio) {
            this.pitch = pitch;
            this.ratio = ratio;
        }

        public double pitchV() {
            return pitch * ratio;
        }

        public int width() {
            return (int) Math.round(HandGeometry.COLS * pitch);
        }

        public int height() {
            return (int) Math.round(HandGeometry.ROWS * pitchV());
        }

        public double hubX(int col) {
            return 0.5 * pitch + col * pitch;
        }

        public double hubY(int row) {
            return 0.5 * pitchV() + row * pitchV();
        }

        /** TL, TR, BR, BL corner hubs. */
        public double[][] corners() {
            int c = HandGeometry.COLS - 1, r = HandGeometry.ROWS - 1;
            return new double[][]{{hubX(0), hubY(0)}, {hubX(c), hubY(0)}, {hubX(c), hubY(r)}, {hubX(0), hubY(r)}};
        }
    }

    public static final class Result {
        public final GrayImage image;
        public final Canonical canonical;
        /** canonical -> photo pixels. */
        public final Homography toImage;

        Result(GrayImage image, Canonical canonical, Homography toImage) {
            this.image = image;
            this.canonical = canonical;
            this.toImage = toImage;
        }
    }

    private Rectifier() {
    }

    /** Photo pixels per pitch {horizontal, vertical} from the 4 corner taps (TL, TR, BR, BL). */
    public static double[] pitchFromTaps(double[][] c) {
        double h = (dist(c[1], c[0]) + dist(c[2], c[3])) / 2.0 / (HandGeometry.COLS - 1);
        double v = (dist(c[3], c[0]) + dist(c[2], c[1])) / 2.0 / (HandGeometry.ROWS - 1);
        return new double[]{h, v};
    }

    private static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    /**
     * @param pitch canonical pitch in px, or <= 0 for the photo pitch (capped at maxPitch)
     * @param ratio vertical/horizontal pitch (1.0 for Clock 24), or <= 0 to take it from the taps
     */
    public static Result rectify(GrayImage src, double[][] corners, double pitch, double ratio, double maxPitch) {
        double[] hv = pitchFromTaps(corners);
        if (ratio <= 0) {
            ratio = hv[1] / hv[0];
        }
        if (pitch <= 0) {
            pitch = Math.min(Math.round(hv[0]), maxPitch);
        }
        Canonical can = new Canonical(pitch, ratio);
        Homography hom = Homography.solve(can.corners(), corners);
        int w = can.width(), h = can.height();
        GrayImage out = new GrayImage(w, h);
        double[] m = hom.h;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double wq = m[6] * x + m[7] * y + m[8];
                double px = (m[0] * x + m[1] * y + m[2]) / wq;
                double py = (m[3] * x + m[4] * y + m[5]) / wq;
                out.data[y * w + x] = src.bilinear(px, py);
            }
        }
        return new Result(out, can, hom);
    }
}
