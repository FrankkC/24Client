package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Locale;

/** Why does the panel search reject every cut on a photo that looks perfectly clear? */
public class PanelCutDiagTest {

    private static final String[] PHOTOS = {
            "calib_1790015297591", "calib_1790015760493",   // the two that fail
            "calib_1790017069174", "calib_1790016423246",   // two that work, for comparison
    };

    @Test
    public void traceEveryCut() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null);
        for (String name : PHOTOS) {
            File f = new File(dir, name + ".pgm");
            if (!f.isFile()) {
                continue;
            }
            GrayImage full = RealPhotoParityTest.readPgm(f);
            int step = 1;
            while (Math.max(full.width, full.height) / step > 700) {
                step++;
            }
            GrayImage g = AutoCorners.downsample(full, step);
            int w = g.width, h = g.height;
            float[] sorted = g.data.clone();
            java.util.Arrays.sort(sorted);
            float dark = sorted[(int) (0.10 * (sorted.length - 1))];
            float bright = sorted[(int) (0.90 * (sorted.length - 1))];
            System.out.printf(Locale.US, "%s  %dx%d passo %d  scuro %.3f chiaro %.3f%n",
                    name, w, h, step, dark, bright);
            for (float cut : new float[]{0.22f, 0.30f, 0.38f, 0.45f}) {
                float t = dark + cut * (bright - dark);
                boolean[] isDark = new boolean[g.data.length];
                int n = 0;
                for (int i = 0; i < isDark.length; i++) {
                    if (g.data[i] < t) {
                        isDark[i] = true;
                        n++;
                    }
                }
                int[] keep = largest(w, h, isDark, true);
                int[] any = largest(w, h, isDark, false);
                System.out.printf(Locale.US,
                        "   taglio %.2f (soglia %.3f): scuri %.0f%% | piu' grande che non tocca il bordo %.0f%% | piu' grande in assoluto %.0f%%%s%n",
                        cut, t, 100.0 * n / isDark.length,
                        keep == null ? 0.0 : 100.0 * keep.length / isDark.length,
                        any == null ? 0.0 : 100.0 * any.length / isDark.length,
                        (any != null && (keep == null || keep.length < any.length)) ? "  <-- il quadrante tocca il bordo" : "");
            }
        }
    }

    private static int[] largest(int w, int h, boolean[] isDark, boolean rejectBorder) {
        return FaceFinder.largestRegion(w, h, isDark, rejectBorder);
    }
}
