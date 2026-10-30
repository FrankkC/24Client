package it.comi.a24client.calib;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The protocol contract with the Master, exercised against a fake that replies the way
 * Master.ino does (verified in the 24Clocks repo on 2026-09-21).
 */
public class ClockLinkTest {

    /** Replies to commands the way the Master does, on its own thread. */
    private static final class FakeMaster implements ClockLink.Sender {
        final List<String> sent = new ArrayList<>();
        ClockLink link;
        boolean knowsSetcal = true;
        boolean knowsSetnum = true;
        boolean posAfterFinetune = true;
        double[] logical = HandGeometry.zeroPose();
        int animType = 1;
        int animEvery = 60;

        @Override
        public void send(String command) {
            sent.add(command);
            new Thread(() -> {
                try {
                    Thread.sleep(20);
                    reply(command);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }).start();
        }

        private void reply(String command) {
            if (command.startsWith("SETCAL=")) {
                if (!knowsSetcal) {
                    link.onMessage("ERR UNKNOWN " + command);
                    return;
                }
                String[] ab = command.substring(7).split(",");
                logical = HandGeometry.uniformPose(Double.parseDouble(ab[0]), Double.parseDouble(ab[1]));
                link.onMessage("OK SETCAL");
            } else if (command.startsWith("SETNUM=")) {
                if (!knowsSetnum) {
                    link.onMessage("ERR UNKNOWN " + command);
                    return;
                }
                String digits = command.substring(7);
                logical = HandGeometry.timePose(digits);
                link.onMessage("LOG setDisplayTime: " + digits);
                link.onMessage("OK SETNUM");
            } else if (command.equals("SETZERO")) {
                logical = HandGeometry.zeroPose();
                link.onMessage("LOG setDisplayTime: 0000");
                link.onMessage("OK SETZERO");
            } else if (command.equals("GETPOS")) {
                link.onMessage("OK GETPOS");
                emitPositions();
            } else if (command.startsWith("FINETUNE=")) {
                link.onMessage("OK FINETUNE");          // printed BEFORE the slave moves
                link.onMessage("LOG [SLAVE 1] MSG_Fine tune executed");
                if (posAfterFinetune) {
                    emitPositions();                    // the real completion signal
                }
            } else if (command.equals("ANIMCFG") || command.startsWith("ANIMCFG=")) {
                if (command.startsWith("ANIMCFG=")) {
                    for (String pair : command.substring(8).split(",")) {
                        String[] kv = pair.split("=");
                        if (kv[0].equals("type")) {
                            animType = Integer.parseInt(kv[1]);
                        } else if (kv[0].equals("every")) {
                            animEvery = Integer.parseInt(kv[1]);
                        }
                    }
                }
                link.onMessage("STATUS anim=type:" + animType + ",every:" + animEvery
                        + ",angle:315,phase1:3000,phase2:3000,turnsmin:1,turnsmax:4,"
                        + "duration:20000,rampin:0,rampout:25,minspeed:15");
                link.onMessage("OK ANIMCFG");
            } else if (command.equals("SETNTP")) {
                link.onMessage("OK SETNTP");
            } else {
                link.onMessage("ERR UNKNOWN " + command);
            }
        }

        void emitPositions() {
            for (int slave = 1; slave <= 2; slave++) {
                StringBuilder sb = new StringBuilder("POS " + slave + " ");
                for (int i = 0; i < 24; i++) {
                    int[] crh = HandGeometry.fromSlaveIndex(slave, i);
                    sb.append(i > 0 ? "," : "").append(String.format(Locale.US, "%.2f",
                            logical[HandGeometry.handId(crh[0], crh[1], crh[2])]));
                }
                link.onMessage(sb.toString());
            }
        }
    }

    private static ClockLink linkFor(FakeMaster master) {
        ClockLink link = new ClockLink(master, text -> { });
        master.link = link;
        return link;
    }

    @Test
    public void setCalAppliesTheRequestedPose() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        double[] pose = link.applyPose(0, 90);
        assertArrayEquals(HandGeometry.uniformPose(0, 90), pose, 1e-9);
        assertEquals("SETCAL=0.00,90.00", master.sent.get(0));
        double[] readBack = link.requestPositions(2000);
        assertArrayEquals(pose, readBack, 1e-9);
        assertTrue(HandGeometry.checkPose(readBack, pose, 0.01).isEmpty());
    }

    @Test
    public void setNumDrawsTheDigitsAsked() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        assertEquals("0808", link.applyNumberPose("0808"));
        assertEquals("SETNUM=0808", master.sent.get(0));
        double[] readBack = link.requestPositions(2000);
        assertArrayEquals(HandGeometry.timePose("0808"), readBack, 1e-9);
    }

    @Test
    public void firmwareWithoutSetNumFallsBackToSetZero() throws Exception {
        FakeMaster master = new FakeMaster();
        master.knowsSetnum = false;
        ClockLink link = linkFor(master);
        assertEquals("0000", link.applyNumberPose("0808"));
        assertEquals("SETNUM=0808", master.sent.get(0));
        assertEquals("SETZERO", master.sent.get(1));
        assertArrayEquals(HandGeometry.zeroPose(), link.requestPositions(2000), 1e-9);
    }

    @Test
    public void oldFirmwareFallsBackToSetZero() throws Exception {
        FakeMaster master = new FakeMaster();
        master.knowsSetcal = false;
        ClockLink link = linkFor(master);
        double[] pose = link.applyPose(0, 90);
        assertArrayEquals(HandGeometry.zeroPose(), pose, 1e-9);
        assertEquals("SETCAL=0.00,90.00", master.sent.get(0));
        assertEquals("SETZERO", master.sent.get(1));
        assertArrayEquals(pose, link.requestPositions(2000), 1e-9);
    }

    @Test
    public void correctionWaitsForThePositionsNotJustTheOk() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        assertTrue(link.applyCorrection(2, 3, 1, -4.25));
        // -4.25 deg is 51 steps exactly; the command aims a quarter of a step past it so
        // that the slave lands on 51 whether it truncates or rounds.
        assertEquals("FINETUNE=3,2,1,-4.27", master.sent.get(0));
        assertEquals(-4.25, HandGeometry.quantizeDelta(-4.27), 1e-9);

        // A Master that answers OK but whose slave never reports back must not look successful:
        // that is what tells the app the hand has actually finished moving.
        FakeMaster silent = new FakeMaster();
        silent.posAfterFinetune = false;
        ClockLink slow = new ClockLink(silent, text -> { });
        silent.link = slow;
        long t0 = System.currentTimeMillis();
        assertFalse(slow.applyCorrection(0, 0, 0, 1.0));
        assertTrue("should have waited for the POS lines", System.currentTimeMillis() - t0 >= 5000);
    }

    @Test
    public void readsAndWritesTheAnimationSettings() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        AnimSettings before = link.readAnimSettings();
        assertEquals("ANIMCFG", master.sent.get(0));
        assertEquals(1, before.type());
        assertEquals(60, before.every());

        AnimSettings after = link.writeAnimSettings(AnimSettings.TYPE_SPIN, AnimSettings.EVERY_TEN);
        assertEquals("ANIMCFG=type=2,every=10", master.sent.get(1));
        assertEquals(2, after.type());
        assertEquals(10, after.every());
        // the settings the app does not edit must survive the write
        assertEquals(315, after.get("angle", -1));
        assertEquals(20000, after.get("duration", -1));
    }

    @Test
    public void resumeSendsSetNtp() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        assertTrue(link.resumeClock());
        assertEquals("SETNTP", master.sent.get(0));
    }

    @Test
    public void positionsNeedBothSlaves() throws Exception {
        FakeMaster master = new FakeMaster();
        ClockLink link = linkFor(master);
        link.send("NOOP");
        new Thread(() -> {
            try {
                Thread.sleep(20);
                link.onMessage("POS 1 " + repeat("0.00", 24));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }).start();
        assertEquals(null, link.collectPositions(600));
    }

    private static String repeat(String v, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(i > 0 ? "," : "").append(v);
        }
        return sb.toString();
    }
}
