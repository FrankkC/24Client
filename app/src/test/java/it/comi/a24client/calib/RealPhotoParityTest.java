package it.comi.a24client.calib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Parity with the Python prototype on the real photos of 2026-09-21
 * (24Client/foto_esempio_per_auto_finetune, clock showing 16:37). Reference values come from
 * tools/handcal/out/real/p2/result.json and p5 (agreement there was 0.2 deg std).
 *
 * Android unit tests have no AWT, so the test reads 8-bit PGM copies of the photos. Neither
 * the photos nor the PGMs are in git; the test skips when they are missing. Regenerate with:
 *   cd tools/handcal && .venv/bin/python -m handcal pgm ../../foto_esempio_per_auto_finetune/X.jpg --out ...X.pgm
 */
public class RealPhotoParityTest {

    private static final File PHOTO_DIR = new File("../foto_esempio_per_auto_finetune");

    /** Binary 8-bit PGM (P5). */
    public static GrayImage readPgm(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            DataInputStream din = new DataInputStream(new java.io.BufferedInputStream(in, 1 << 16));
            if (!"P5".equals(readToken(din))) {
                throw new IOException("not a binary PGM: " + f);
            }
            int w = Integer.parseInt(readToken(din));
            int h = Integer.parseInt(readToken(din));
            int max = Integer.parseInt(readToken(din));
            if (max != 255) {
                throw new IOException("only 8-bit PGM supported");
            }
            byte[] raw = new byte[w * h];
            din.readFully(raw);
            float[] data = new float[w * h];
            for (int i = 0; i < data.length; i++) {
                data[i] = (raw[i] & 0xff) / 255f;
            }
            return new GrayImage(w, h, data);
        }
    }

    private static String readToken(DataInputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        do {
            c = in.read();
            if (c == '#') {
                while (c != '\n' && c != -1) {
                    c = in.read();
                }
            }
        } while (c == ' ' || c == '\n' || c == '\r' || c == '\t');
        while (c != -1 && !Character.isWhitespace(c)) {
            sb.append((char) c);
            c = in.read();
        }
        return sb.toString();
    }

    private static GrayImage load(String name) throws Exception {
        return readPgm(new File(PHOTO_DIR, name));
    }

    private static CalibrationPipeline.Result run(String name, double[][] taps) throws Exception {
        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        return CalibrationPipeline.run(load(name), taps, HandGeometry.timePose("1637"), opt);
    }

    @Test
    public void frontalPhotoMatchesThePythonPrototype() throws Exception {
        Assume.assumeTrue("real photos not present (see the class comment)", new File(PHOTO_DIR, "PXL_20260921_143715293.pgm").isFile());
        double[][] taps = {{757, 862}, {2195, 830}, {2280, 3318}, {792, 3312}};
        CalibrationPipeline.Result res = run("PXL_20260921_143715293.pgm", taps);
        // Python: ok=43, correct=5; the five hands beyond 2 deg are these, errors within 0.5 deg.
        double[][] expected = {
                {1, 1, 0, -2.1}, {1, 4, 1, -2.1}, {2, 1, 0, -3.1}, {2, 1, 1, -3.3}, {2, 2, 0, -3.9},
        };
        int measured = 0;
        for (Calibrator.HandResult r : res.results) {
            if (!Double.isNaN(r.error)) {
                measured++;
            }
        }
        assertEquals("every hand measured", HandGeometry.HAND_COUNT, measured);
        for (double[] e : expected) {
            Calibrator.HandResult r = find(res.results, (int) e[0], (int) e[1], (int) e[2]);
            assertEquals(String.format(Locale.US, "%s error", r.label()), e[3], r.error, 0.6);
            assertEquals(Calibrator.Status.CORRECT, r.status);
        }
        for (Calibrator.HandResult r : res.results) {
            boolean known = false;
            for (double[] e : expected) {
                known |= r.col == (int) e[0] && r.row == (int) e[1] && r.hand == (int) e[2];
            }
            if (!known) {
                assertTrue(r.label() + " should be within tolerance, got " + r.error, Math.abs(r.error) < 2.6);
            }
        }
    }

    @Test
    public void twoFrontalPhotosAgree() throws Exception {
        Assume.assumeTrue("real photos not present (see the class comment)", new File(PHOTO_DIR, "PXL_20260921_143715293.pgm").isFile());
        CalibrationPipeline.Result a = run("PXL_20260921_143715293.pgm",
                new double[][]{{757, 862}, {2195, 830}, {2280, 3318}, {792, 3312}});
        CalibrationPipeline.Result b = run("PXL_20260921_143724588.pgm",
                new double[][]{{768, 985}, {2186, 972}, {2275, 3368}, {810, 3355}});
        double max = 0, sum = 0;
        int n = 0;
        for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
            Calibrator.HandResult ra = a.results.get(id), rb = b.results.get(id);
            if (Double.isNaN(ra.error) || Double.isNaN(rb.error)) {
                continue;
            }
            double d = Math.abs(HandGeometry.wrap(ra.error - rb.error));
            max = Math.max(max, d);
            sum += d * d;
            n++;
        }
        assertEquals(HandGeometry.HAND_COUNT, n);
        double rms = Math.sqrt(sum / n);
        assertTrue("rms " + rms, rms < 0.5);
        assertTrue("max " + max, max < 1.5);
    }

    @Test
    public void tiltedPhotoAgreesWithTheFrontalOne() throws Exception {
        Assume.assumeTrue("real photos not present (see the class comment)", new File(PHOTO_DIR, "PXL_20260921_143715293.pgm").isFile());
        CalibrationPipeline.Result a = run("PXL_20260921_143715293.pgm",
                new double[][]{{757, 862}, {2195, 830}, {2280, 3318}, {792, 3312}});
        CalibrationPipeline.Result b = run("PXL_20260921_143717541.pgm",
                new double[][]{{942, 1240}, {1797, 1095}, {1730, 3082}, {855, 2870}});
        double max = 0;
        int n = 0;
        for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
            Calibrator.HandResult ra = a.results.get(id), rb = b.results.get(id);
            if (Double.isNaN(ra.error) || Double.isNaN(rb.error)) {
                continue;
            }
            max = Math.max(max, Math.abs(HandGeometry.wrap(ra.error - rb.error)));
            n++;
        }
        assertTrue("measured only " + n + " hands", n >= 44);
        assertTrue("max " + max, max < 2.5);
    }

    private static Calibrator.HandResult find(List<Calibrator.HandResult> rs, int col, int row, int hand) {
        for (Calibrator.HandResult r : rs) {
            if (r.col == col && r.row == row && r.hand == hand) {
                return r;
            }
        }
        throw new IllegalArgumentException("not found");
    }
}
