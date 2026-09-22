package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Locale;

/** Draws what each geometry source believes, so the two can be compared by eye. */
public class PanelDiagTest {

    @Test
    public void draw() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result panel = FaceFinder.find(photo);
            AutoCorners.Result hands = AutoCorners.find(photo, 0, 90);
            AutoCorners.Result hands120 = AutoCorners.find(photo, 0, 120);
            if (!hands.ok()) {
                hands = hands120;
            }
            System.out.printf("%s%n  panel %s%n  hands %s%n", f.getName(),
                    panel.ok() ? print(panel.corners) + " -> hubs " + print(FaceFinder.hubCorners(panel.corners)) : panel.note,
                    hands.ok() ? print(hands.corners) : hands.note);
            GrayImage canvas = new GrayImage(photo.width, photo.height, photo.data.clone());
            if (panel.ok()) {
                outline(canvas, panel.corners, 1.0f);
                outline(canvas, FaceFinder.hubCorners(panel.corners), 0.0f);
            }
            if (hands.ok()) {
                outline(canvas, hands.corners, 0.5f);
            }
            write(new File(dir, f.getName().replace(".pgm", "_diag.pgm")), canvas);
        }
    }

    private static String print(double[][] c) {
        StringBuilder sb = new StringBuilder();
        for (double[] p : c) {
            sb.append(String.format(Locale.US, "(%.0f,%.0f)", p[0], p[1]));
        }
        return sb.toString();
    }

    private static void outline(GrayImage g, double[][] quad, float shade) {
        for (int i = 0; i < 4; i++) {
            line(g, quad[i], quad[(i + 1) % 4], shade);
        }
    }

    private static void line(GrayImage g, double[] a, double[] b, float shade) {
        int steps = (int) Math.hypot(b[0] - a[0], b[1] - a[1]);
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            int x = (int) Math.round(a[0] + t * (b[0] - a[0]));
            int y = (int) Math.round(a[1] + t * (b[1] - a[1]));
            for (int dy = -3; dy <= 3; dy++) {
                for (int dx = -3; dx <= 3; dx++) {
                    int px = x + dx, py = y + dy;
                    if (px >= 0 && py >= 0 && px < g.width && py < g.height) {
                        g.set(px, py, shade);
                    }
                }
            }
        }
    }

    private static void write(File f, GrayImage g) throws Exception {
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(f))) {
            os.write(("P5\n" + g.width + " " + g.height + "\n255\n").getBytes("US-ASCII"));
            for (float v : g.data) {
                os.write(Math.max(0, Math.min(255, Math.round(v * 255))));
            }
        }
    }
}
