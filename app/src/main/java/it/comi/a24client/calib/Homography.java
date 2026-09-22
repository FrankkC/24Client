package it.comi.a24client.calib;

/**
 * 3x3 projective mapping fixed by 4 point pairs, the same mapping that
 * android.graphics.Matrix.setPolyToPoly(src, 0, dst, 0, 4) computes. Pure Java so
 * that it can be unit-tested on the JVM.
 */
public final class Homography {

    /** Row-major, h[8] == 1. */
    public final double[] h;

    public Homography(double[] h) {
        this.h = h;
    }

    /** dst ~ H * [src, 1] for the four pairs; src/dst are {x, y}. */
    public static Homography solve(double[][] src, double[][] dst) {
        double[][] a = new double[8][8];
        double[] b = new double[8];
        for (int i = 0; i < 4; i++) {
            double u = src[i][0], v = src[i][1], x = dst[i][0], y = dst[i][1];
            a[2 * i] = new double[]{u, v, 1, 0, 0, 0, -x * u, -x * v};
            b[2 * i] = x;
            a[2 * i + 1] = new double[]{0, 0, 0, u, v, 1, -y * u, -y * v};
            b[2 * i + 1] = y;
        }
        double[] s = solveLinear(a, b);
        return new Homography(new double[]{s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7], 1.0});
    }

    public double[] map(double x, double y) {
        double w = h[6] * x + h[7] * y + h[8];
        return new double[]{(h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w};
    }

    public Homography invert() {
        double a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], k = h[7], l = h[8];
        double det = a * (e * l - f * k) - b * (d * l - f * g) + c * (d * k - e * g);
        double[] m = {
                (e * l - f * k) / det, (c * k - b * l) / det, (b * f - c * e) / det,
                (f * g - d * l) / det, (a * l - c * g) / det, (c * d - a * f) / det,
                (d * k - e * g) / det, (b * g - a * k) / det, (a * e - b * d) / det};
        double n = m[8];
        for (int i = 0; i < 9; i++) {
            m[i] /= n;
        }
        return new Homography(m);
    }

    /** Gaussian elimination with partial pivoting. */
    static double[] solveLinear(double[][] a, double[] b) {
        int n = b.length;
        for (int col = 0; col < n; col++) {
            int piv = col;
            for (int r = col + 1; r < n; r++) {
                if (Math.abs(a[r][col]) > Math.abs(a[piv][col])) {
                    piv = r;
                }
            }
            double[] t = a[col];
            a[col] = a[piv];
            a[piv] = t;
            double tb = b[col];
            b[col] = b[piv];
            b[piv] = tb;
            if (Math.abs(a[col][col]) < 1e-12) {
                throw new IllegalArgumentException("degenerate point set");
            }
            for (int r = col + 1; r < n; r++) {
                double f = a[r][col] / a[col][col];
                for (int c = col; c < n; c++) {
                    a[r][c] -= f * a[col][c];
                }
                b[r] -= f * b[col];
            }
        }
        double[] x = new double[n];
        for (int r = n - 1; r >= 0; r--) {
            double s = b[r];
            for (int c = r + 1; c < n; c++) {
                s -= a[r][c] * x[c];
            }
            x[r] = s / a[r][r];
        }
        return x;
    }
}
