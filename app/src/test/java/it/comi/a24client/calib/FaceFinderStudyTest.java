package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * Layer 1, on its own: can the panel be found in every photo, whatever the hands are doing?
 * Prints the panel corners so they can be compared with the hub grid the old hand-based
 * detector produced on the photos where that one worked.
 */
public class FaceFinderStudyTest {

    @Test
    public void findPanelEverywhere() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);
        int found = 0, agreed = 0, both = 0;
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result face = FaceFinder.find(photo);
            AutoCorners.Result hands = AutoCorners.find(photo, 0, 90);
            AutoCorners.Result hands120 = AutoCorners.find(photo, 0, 120);
            AutoCorners.Result best = hands.ok() ? hands : hands120;
            StringBuilder sb = new StringBuilder(String.format(Locale.US, "%-16s panel:%-34s",
                    f.getName().replace("calib_", "").replace(".pgm", ""),
                    face.ok() ? corners(face.corners) : "NO (" + face.note + ")"));
            if (face.ok()) {
                found++;
            }
            if (best.ok() && face.ok()) {
                both++;
                // inset of the hub grid inside the panel, as a fraction of the panel
                double[] inset = insetOf(face.corners, best.corners);
                sb.append(String.format(Locale.US, " inset x %.4f y %.4f", inset[0], inset[1]));
                if (inset[0] > 0 && inset[0] < 0.3 && inset[1] > 0 && inset[1] < 0.3) {
                    agreed++;
                }
            } else if (best.ok()) {
                sb.append(" (solo mani)");
            }
            System.out.println(sb);
        }
        System.out.printf("%npannello trovato in %d foto su %d; confronto possibile su %d, coerente su %d%n",
                found, files.length, both, agreed);
    }

    private static String corners(double[][] c) {
        StringBuilder sb = new StringBuilder();
        for (double[] p : c) {
            sb.append(String.format(Locale.US, "(%.0f,%.0f)", p[0], p[1]));
        }
        return sb.toString();
    }

    /** Where the hub grid sits inside the panel, in panel-relative coordinates. */
    private static double[] insetOf(double[][] panel, double[][] hubs) {
        Homography toUnit = Homography.solve(panel, new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}});
        double sx = 0, sy = 0;
        for (int i = 0; i < 4; i++) {
            double[] u = toUnit.map(hubs[i][0], hubs[i][1]);
            sx += (i == 0 || i == 3) ? u[0] : 1 - u[0];
            sy += (i <= 1) ? u[1] : 1 - u[1];
        }
        return new double[]{sx / 4, sy / 4};
    }
}
