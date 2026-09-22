package it.comi.a24client.calib;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Locale;

/**
 * Does a local run produce the same numbers as the phone?
 *
 * The phone logged, for photo 04 of the 18:13 session:
 *   corner pass 1 (pitch 230): (437,391)->(439.3,389.9) 2.9px; (1122,379)->(1127.1,377.4) 5.2px;
 *                              (1145,1531)->(1148.8,1530.7) 3.9px; (452,1541)->(455.2,1541.7) 3.3px
 *   canonical pitch 230 px, max hub shift 3.7 px
 *
 * This replays the same photo through the same calls the activity makes. The photo must be
 * decoded exactly as PhotoLoader does it (inSampleSize, then EXIF rotation, then BT.601 grey),
 * which is what tools/to_pgm_appres.py produces.
 */
public class PhoneParityTest {

    private static final String PHOTO = "04_18.13.31_43ok_5dacorreggere.pgm";

    @Test
    public void matchesThePhoneOnTheSamePhoto() throws Exception {
        String dir = System.getProperty("handcal.replay");
        Assume.assumeTrue(dir != null);
        File f = new File(dir, PHOTO);
        Assume.assumeTrue(f.isFile());

        GrayImage gray = RealPhotoParityTest.readPgm(f);
        System.out.printf(Locale.US, "foto %dx%d (telefono: 1536x2040)%n", gray.width, gray.height);

        CornerFinder.Result auto = CornerFinder.find(gray, 0.0, 90.0);
        System.out.println("mirini automatici: " + auto.note);
        if (auto.ok()) {
            for (double[] c : auto.corners) {
                System.out.printf(Locale.US, "  (%.0f,%.0f)%n", c[0], c[1]);
            }
            System.out.println("  telefono:  (437,391) (1122,379) (1145,1531) (452,1541)");
        }
        Assume.assumeTrue(auto.ok());

        CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
        opt.detect.rOut = 0.38;
        opt.pitchRatio = 1.0;
        CalibrationPipeline.Result res = CalibrationPipeline.run(
                gray, auto.corners, HandGeometry.uniformPose(0, 90), opt);
        for (String line : res.log.toString().split("\n")) {
            System.out.println("  " + line);
        }
        System.out.println("  telefono: passo 230 px, scarto massimo del mozzo 3.7 px");
    }
}
