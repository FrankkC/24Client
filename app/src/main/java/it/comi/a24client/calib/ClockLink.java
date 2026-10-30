package it.comi.a24client.calib;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The calibration conversation with the Master, on a background thread.
 *
 * Firmware facts this class exists to respect (verified in the 24Clocks repo):
 * - `OK FINETUNE` is printed before the slave moves; the slave executes the move blocking
 *   (360 us per step, 12 steps/deg) and only then answers the GETPOS the Master queued.
 *   The completion signal is therefore the POS lines, not the OK, so corrections are sent
 *   one at a time and each waits for a fresh pair of POS lines.
 * - The GETPOS the Master sends right after a pose command is answered before the hands
 *   move, so those POS values are stale: we wait, then ask again ourselves.
 */
public final class ClockLink {

    /** Milliseconds to let the hands settle after a pose command before trusting GETPOS. */
    public static final long POSE_SETTLE_MS = 2500;

    public interface Sender {
        void send(String command);
    }

    public interface Log {
        void log(String text);
    }

    private final Sender sender;
    private final Log log;
    private final BlockingQueue<String> inbox = new LinkedBlockingQueue<>();

    public ClockLink(Sender sender, Log log) {
        this.sender = sender;
        this.log = log;
    }

    /** Feed every line received from the Master (call from the TcpClient listener). */
    public void onMessage(String line) {
        if (line != null) {
            inbox.offer(line);
        }
    }

    public void send(String command) {
        inbox.clear();
        log.log("> " + command);
        sender.send(command);
    }

    /** Next line starting with one of the prefixes, or null on timeout. */
    public String awaitPrefix(long timeoutMs, String... prefixes) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return null;
            }
            String line = inbox.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) {
                return null;
            }
            for (String p : prefixes) {
                if (line.startsWith(p)) {
                    return line;
                }
            }
        }
    }

    /**
     * Put the clock in the calibration pose: hand A at a, hand B at b for every clock.
     * Uses SETCAL=a,b and falls back to SETZERO when the firmware does not know it.
     * Returns the pose actually applied (by hand id), or null when neither worked.
     */
    public double[] applyPose(double a, double b) throws InterruptedException {
        send(String.format(Locale.US, "SETCAL=%.2f,%.2f", a, b));
        String reply = awaitPrefix(4000, "OK SETCAL", "ERR SETCAL", "ERR UNKNOWN");
        if (reply != null && reply.startsWith("OK SETCAL")) {
            return HandGeometry.uniformPose(a, b);
        }
        log.log(reply == null ? "SETCAL: nessuna risposta, uso SETZERO"
                : "SETCAL non disponibile (" + reply + "), uso SETZERO");
        send("SETZERO");
        reply = awaitPrefix(4000, "OK SETZERO", "ERR");
        if (reply == null || !reply.startsWith("OK")) {
            return null;
        }
        return HandGeometry.zeroPose();
    }

    /**
     * Draw four digits and freeze the display there, with SETNUM=dddd. Falls back to
     * SETZERO, which is SETNUM=0000 by another name, when the firmware does not know
     * SETNUM. Returns the digits actually on the face, or null when neither worked.
     */
    public String applyNumberPose(String digits) throws InterruptedException {
        send("SETNUM=" + digits);
        String reply = awaitPrefix(4000, "OK SETNUM", "ERR SETNUM", "ERR UNKNOWN");
        if (reply != null && reply.startsWith("OK SETNUM")) {
            return digits;
        }
        log.log(reply == null ? "SETNUM: nessuna risposta, uso SETZERO"
                : "SETNUM non disponibile (" + reply + "), uso SETZERO");
        send("SETZERO");
        reply = awaitPrefix(4000, "OK SETZERO", "ERR");
        if (reply == null || !reply.startsWith("OK")) {
            return null;
        }
        return "0000";
    }

    /**
     * Ask for the logical positions and wait for both POS lines. Call it at least
     * POSE_SETTLE_MS after a pose command, otherwise the values are the old ones.
     */
    public double[] requestPositions(long timeoutMs) throws InterruptedException {
        send("GETPOS");
        return collectPositions(timeoutMs);
    }

    /** Collect POS 1 and POS 2 from lines already arriving (no command sent). */
    public double[] collectPositions(long timeoutMs) throws InterruptedException {
        List<String> lines = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean one = false, two = false;
        while (!(one && two)) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return null;
            }
            String line = inbox.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) {
                return null;
            }
            if (line.startsWith("POS 1")) {
                one = true;
                lines.add(line);
            } else if (line.startsWith("POS 2")) {
                two = true;
                lines.add(line);
            }
        }
        return HandGeometry.parsePosLines(lines);
    }

    /**
     * Move one hand by delta degrees without changing its logical position, then wait for the
     * POS lines that follow, which is when the slave has actually finished moving.
     */
    public boolean applyCorrection(int col, int row, int hand, double delta) throws InterruptedException {
        send(HandGeometry.finetuneCommand(col, row, hand, delta));
        String ok = awaitPrefix(4000, "OK FINETUNE", "ERR");
        if (ok == null || !ok.startsWith("OK")) {
            log.log(ok == null ? "FINETUNE: nessuna risposta" : ok);
            return false;
        }
        // The Master queues a GETPOS right after; the slave answers it once the move is done.
        long moveMs = (long) (Math.abs(delta) * 4.4) + 2000;
        double[] pos = collectPositions(Math.max(6000, moveMs));
        if (pos == null) {
            log.log("FINETUNE: nessun POS dopo il movimento, attendo comunque");
            return false;
        }
        return true;
    }

    /** The Master's current choreography settings, or null if it does not answer. */
    public AnimSettings readAnimSettings() throws InterruptedException {
        send("ANIMCFG");
        return awaitAnimStatus();
    }

    /**
     * Change the choreography type and how often it plays, leaving the other settings
     * (angle, durations, turns) as they are: the Master merges the keys it is given.
     * Returns the settings it reports back, or null on error.
     */
    public AnimSettings writeAnimSettings(int type, int every) throws InterruptedException {
        send(AnimSettings.command(type, every));
        return awaitAnimStatus();
    }

    private AnimSettings awaitAnimStatus() throws InterruptedException {
        String line = awaitPrefix(4000, "STATUS anim=", "ERR ANIMCFG", "ERR UNKNOWN");
        if (line == null || !line.startsWith("STATUS")) {
            log.log(line == null ? "ANIMCFG: nessuna risposta" : line);
            return null;
        }
        AnimSettings settings = AnimSettings.parse(line);
        awaitPrefix(1500, "OK ANIMCFG");
        return settings;
    }

    /**
     * Play the choreography once, right now. The Master refuses while the clock is
     * stopped, which is the case during a calibration.
     */
    public String playAnimation() throws InterruptedException {
        send("ANIM");
        String line = awaitPrefix(4000, "OK ANIM", "ERR ANIM");
        return line == null ? "ANIM: nessuna risposta" : line;
    }

    /** Resume normal operation (NTP time). */
    public boolean resumeClock() throws InterruptedException {
        send("SETNTP");
        String reply = awaitPrefix(8000, "OK SETNTP", "ERR SETNTP");
        return reply != null && reply.startsWith("OK");
    }
}
