package it.comi.a24client.calib;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class HandGeometryTest {

    /** What Master.ino does with FINETUNE=R,C,L,D: {slave, board*4 + motor}. */
    private static int[] masterParse(int r, int c, int l) {
        return new int[]{c < 2 ? 1 : 2, r * 4 + (c % 2) * 2 + l};
    }

    @Test
    public void slaveIndexRoundTrip() {
        Set<String> seen = new HashSet<>();
        for (int row = 0; row < HandGeometry.ROWS; row++) {
            for (int col = 0; col < HandGeometry.COLS; col++) {
                for (int hand = 0; hand < HandGeometry.HANDS; hand++) {
                    int slave = HandGeometry.slaveOf(col);
                    int index = HandGeometry.posIndexOf(col, row, hand);
                    assertTrue(slave == 1 || slave == 2);
                    assertTrue(index >= 0 && index < 24);
                    assertArrayEquals(new int[]{col, row, hand}, HandGeometry.fromSlaveIndex(slave, index));
                    seen.add(slave + ":" + index);
                }
            }
        }
        assertEquals(48, seen.size());
    }

    @Test
    public void finetuneAgreesWithMaster() {
        for (int row = 0; row < HandGeometry.ROWS; row++) {
            for (int col = 0; col < HandGeometry.COLS; col++) {
                for (int hand = 0; hand < HandGeometry.HANDS; hand++) {
                    int[] rcl = HandGeometry.toFinetune(col, row, hand);
                    assertArrayEquals("c" + col + " r" + row + " h" + hand,
                            new int[]{HandGeometry.slaveOf(col), HandGeometry.posIndexOf(col, row, hand)},
                            masterParse(rcl[0], rcl[1], rcl[2]));
                }
            }
        }
    }

    @Test
    public void handIdRoundTrip() {
        for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
            assertEquals(id, HandGeometry.handId(HandGeometry.colOf(id), HandGeometry.rowOf(id), HandGeometry.handOf(id)));
        }
    }

    @Test
    public void examples() {
        assertArrayEquals(new int[]{4, 3, 1}, HandGeometry.toFinetune(3, 4, 1));
        // The value sent is not the value asked for: it is aimed at the nearest whole step
        // (41 steps here, 3.4167 deg) plus a quarter of a step, so the slave lands on 41.
        assertEquals("FINETUNE=4,3,1,-3.44", HandGeometry.finetuneCommand(3, 4, 1, -3.456));
        assertEquals(-41 / 12.0, HandGeometry.quantizeDelta(-3.44), 1e-9);
        assertEquals("FINETUNE=2,1,0,-2.35", HandGeometry.finetuneCommand(1, 2, 0, -2.35));
        assertEquals(-28 / 12.0, HandGeometry.quantizeDelta(-2.35), 1e-9);
        assertEquals(1, HandGeometry.slaveOf(0));
        assertEquals(2, HandGeometry.slaveOf(3));
        assertEquals(19, HandGeometry.posIndexOf(3, 4, 1));
        assertArrayEquals(new int[]{3, 0, 1}, HandGeometry.digitOf(2, 4));
    }

    @Test
    public void zeroPoseMatchesFont() {
        double[] z = HandGeometry.zeroPose();
        assertEquals(180, z[HandGeometry.handId(0, 0, 0)], 0);
        assertEquals(90, z[HandGeometry.handId(0, 0, 1)], 0);
        assertEquals(270, z[HandGeometry.handId(1, 0, 1)], 0);
        assertEquals(0, z[HandGeometry.handId(2, 4, 0)], 0);
        assertEquals(180, z[HandGeometry.handId(2, 4, 1)], 0);
        assertEquals(270, z[HandGeometry.handId(3, 5, 1)], 0);
        for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
            int twin = HandGeometry.handId(HandGeometry.colOf(id) % 2, HandGeometry.rowOf(id) % 3, HandGeometry.handOf(id));
            assertEquals(z[twin], z[id], 0);   // the same glyph in the four digits
        }
    }

    @Test
    public void timeAndUniformPose() {
        double[] t = HandGeometry.timePose("1637");
        assertEquals(225, t[HandGeometry.handId(0, 0, 0)], 0);      // digit 1
        assertEquals(270, t[HandGeometry.handId(3, 0, 1)], 0);      // digit 6
        assertEquals(90, t[HandGeometry.handId(0, 5, 0)], 0);       // digit 3
        assertEquals(0, t[HandGeometry.handId(3, 5, 1)], 0);        // digit 7
        assertArrayEquals(HandGeometry.zeroPose(), HandGeometry.timePose("0000"), 0);
        double[] u = HandGeometry.uniformPose(0, 90);
        for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
            assertEquals(HandGeometry.handOf(id) == 0 ? 0 : 90, u[id], 0);
        }
    }

    @Test
    public void parsePos() {
        double[] z = HandGeometry.zeroPose();
        List<String> lines = new ArrayList<>();
        lines.add("OK GETPOS");
        for (int slave = 1; slave <= 2; slave++) {
            StringBuilder sb = new StringBuilder("POS " + slave + " ");
            for (int i = 0; i < 24; i++) {
                int[] crh = HandGeometry.fromSlaveIndex(slave, i);
                sb.append(i > 0 ? "," : "").append(String.format(java.util.Locale.US, "%.2f", z[HandGeometry.handId(crh[0], crh[1], crh[2])]));
            }
            lines.add(sb.toString());
        }
        lines.add("LOG something");
        assertArrayEquals(z, HandGeometry.parsePosLines(lines), 1e-9);
        assertTrue(HandGeometry.checkPose(HandGeometry.parsePosLines(lines), z, 0.01).isEmpty());
        assertNull(HandGeometry.parsePosLines(lines.subList(0, 2)));   // only one slave
        assertNull(HandGeometry.parsePosLine("POS 3 1,2,3"));
        assertNull(HandGeometry.parsePosLine("LOG POS 1 x"));
    }

    @Test
    public void checkPoseReportsMismatches() {
        double[] pose = HandGeometry.uniformPose(0, 90);
        double[] actual = pose.clone();
        actual[HandGeometry.handId(2, 3, 1)] = 85.0;
        assertEquals(1, HandGeometry.checkPose(actual, pose, 0.5).size());
        assertTrue(HandGeometry.checkPose(actual, pose, 6.0).isEmpty());
    }

    @Test
    public void wrapAndQuantize() {
        assertEquals(-170, HandGeometry.wrap(190), 1e-9);
        assertEquals(170, HandGeometry.wrap(-190), 1e-9);
        assertEquals(180, HandGeometry.wrap(180), 1e-9);
        assertEquals(180, HandGeometry.wrap(-180), 1e-9);
        assertEquals(0.5, HandGeometry.wrap(360.5), 1e-9);
        assertEquals(28 / 12.0, HandGeometry.quantizeDelta(2.37), 1e-9);
        assertEquals(-28 / 12.0, HandGeometry.quantizeDelta(-2.37), 1e-9);
    }

    /**
     * The slave truncates degrees to steps toward zero, so a plain request always falls
     * short. What we send must survive that truncation as the step we meant.
     */
    @Test
    public void commandsSurviveTheSlavesTruncation() {
        for (double want = -45.0; want <= 45.0; want += 0.01) {
            String cmd = HandGeometry.finetuneCommand(0, 0, 0, want);
            double sent = Double.parseDouble(cmd.substring(cmd.lastIndexOf(',') + 1));
            double moved = HandGeometry.quantizeDelta(sent);
            assertEquals("asked " + want + " sent " + sent, HandGeometry.appliedDelta(want), moved, 1e-9);
            assertTrue("asked " + want + " moved " + moved,
                    Math.abs(moved - want) <= 0.5 / HandGeometry.STEPS_PER_DEGREE + 1e-9);
            // Also correct if the firmware ever rounds to the nearest step instead.
            long rounded = Math.round(sent * HandGeometry.STEPS_PER_DEGREE);
            assertEquals("rounding firmware, asked " + want + " sent " + sent,
                    HandGeometry.appliedDelta(want), rounded / (double) HandGeometry.STEPS_PER_DEGREE, 1e-9);
        }
        assertEquals(0.0, HandGeometry.quantizeDelta(
                Double.parseDouble(HandGeometry.finetuneCommand(0, 0, 0, 0.03).replaceAll(".*,", ""))), 1e-9);
        assertEquals(350.0, HandGeometry.norm360(-10), 1e-9);
    }

    @Test
    public void homographyMapsCornersAndInverts() {
        double[][] src = {{0, 0}, {100, 0}, {100, 50}, {0, 50}};
        double[][] dst = {{10, 12}, {210, 20}, {190, 130}, {5, 120}};
        Homography h = Homography.solve(src, dst);
        for (int i = 0; i < 4; i++) {
            assertArrayEquals(dst[i], h.map(src[i][0], src[i][1]), 1e-6);
            assertArrayEquals(src[i], h.invert().map(dst[i][0], dst[i][1]), 1e-6);
        }
    }

    @Test
    public void bilinearMatchesPlane() {
        GrayImage img = new GrayImage(30, 20);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 30; x++) {
                img.set(x, y, 0.02f * x + 0.03f * y);
            }
        }
        assertEquals(0.02 * 1.5 + 0.03 * 2.5, img.bilinear(1.5, 2.5), 1e-5);
        assertEquals(0.02 * 10.25 + 0.03 * 7.75, img.bilinear(10.25, 7.75), 1e-5);
        assertEquals(0.0, img.bilinear(-1, 0), 0);
        assertEquals(0.0, img.bilinear(29.5, 0), 0);
    }
}
