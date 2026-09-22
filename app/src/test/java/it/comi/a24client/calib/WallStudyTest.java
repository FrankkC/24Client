package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Does framing wider — more white wall around the frame — hurt?
 *
 * Groups the photos by how much of the picture the panel takes up: a small fraction means the
 * shot is wide and full of wall, a large one means it is tight on the clock.
 */
public class WallStudyTest {

    @Test
    public void wallDoesNotHurt() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null && new File(dir).isDirectory());
        File[] files = new File(dir).listFiles((d, n) -> n.endsWith(".pgm"));
        Assume.assumeTrue(files != null && files.length > 0);
        Arrays.sort(files);

        List<double[]> rows = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (File f : files) {
            GrayImage photo = RealPhotoParityTest.readPgm(f);
            FaceFinder.Result panel = FaceFinder.find(photo);
            if (!panel.ok()) {
                continue;
            }
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            CalibrationPipeline.Result res = CalibrationPipeline.run(
                    photo, FaceFinder.hubCorners(panel.corners), HandGeometry.uniformPose(0, 90), opt);
            int read = 0;
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.peaks.size() >= 2) {
                    read++;
                }
            }
            rows.add(new double[]{panel.areaFraction, read, rows.size()});
            names.add(f.getName().replace(".pgm", ""));
        }
        Assume.assumeTrue(rows.size() > 20);
        Collections.sort(rows, (a, b) -> Double.compare(a[0], b[0]));

        System.out.println("le 10 foto con piu' muro attorno:");
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            System.out.printf(Locale.US, "  %-42s quadrante %2.0f%% della foto, %2.0f orologi letti%n",
                    names.get((int) rows.get(i)[2]), rows.get(i)[0] * 100, rows.get(i)[1]);
        }
        System.out.println();
        System.out.println("quanto il quadrante riempie la foto -> orologi letti");
        int band = Math.max(1, rows.size() / 4);
        for (int i = 0; i < rows.size(); i += band) {
            int end = Math.min(rows.size(), i + band);
            double sumRead = 0, lo = rows.get(i)[0], hi = rows.get(end - 1)[0];
            for (int j = i; j < end; j++) {
                sumRead += rows.get(j)[1];
            }
            System.out.printf(Locale.US, "  %2.0f%%-%2.0f%% della foto (%2d foto, piu' muro a sinistra): %.1f orologi su 24%n",
                    lo * 100, hi * 100, end - i, sumRead / (end - i));
        }
    }
}
