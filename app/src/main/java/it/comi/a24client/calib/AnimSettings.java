package it.comi.a24client.calib;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The Master's choreography settings, as reported by ANIMCFG.
 *
 * The reply is one line, `STATUS anim=type:1,every:60,angle:315,...`. Every key is kept,
 * not just the two the app edits, so that displaying or re-sending them never drops a
 * setting the app does not know about. Writing only sends the keys being changed: the
 * Master merges them into the current configuration.
 */
public final class AnimSettings {

    /** What the hands do on an animated minute change. */
    public static final int TYPE_DIRECT = 0;
    public static final int TYPE_SWEEP = 1;
    public static final int TYPE_SPIN = 2;

    /** Values the firmware accepts for `every`; it takes anything up to 720. */
    public static final int EVERY_OFF = 0;
    public static final int EVERY_MINUTE = 1;
    public static final int EVERY_TEN = 10;
    public static final int EVERY_HOUR = 60;

    private final Map<String, Integer> values = new LinkedHashMap<>();

    private AnimSettings() {
    }

    /** Parse a `STATUS anim=...` line, or null if that is not what this line is. */
    public static AnimSettings parse(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        int at = trimmed.indexOf("anim=");
        if (!trimmed.startsWith("STATUS") || at < 0) {
            return null;
        }
        AnimSettings out = new AnimSettings();
        for (String pair : trimmed.substring(at + 5).split(",")) {
            int colon = pair.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            try {
                out.values.put(pair.substring(0, colon).trim(), Integer.parseInt(pair.substring(colon + 1).trim()));
            } catch (NumberFormatException ignored) {
                // a key we cannot read is better skipped than fatal
            }
        }
        return out.values.containsKey("type") && out.values.containsKey("every") ? out : null;
    }

    public int type() {
        return get("type", TYPE_SWEEP);
    }

    public int every() {
        return get("every", EVERY_HOUR);
    }

    public int get(String key, int fallback) {
        Integer v = values.get(key);
        return v == null ? fallback : v;
    }

    public Map<String, Integer> all() {
        return values;
    }

    /** The command that sets just these two keys, leaving the rest untouched. */
    public static String command(int type, int every) {
        if (type < 0 || type > 2) {
            throw new IllegalArgumentException("type must be 0..2");
        }
        if (every < 0 || every > 720) {
            throw new IllegalArgumentException("every must be 0..720");
        }
        return String.format(Locale.US, "ANIMCFG=type=%d,every=%d", type, every);
    }

    public static String typeName(int type) {
        switch (type) {
            case TYPE_DIRECT:
                return "Diretta";
            case TYPE_SWEEP:
                return "Spazzata";
            case TYPE_SPIN:
                return "Giri";
            default:
                return "tipo " + type;
        }
    }

    public static String everyName(int every) {
        switch (every) {
            case EVERY_OFF:
                return "mai";
            case EVERY_MINUTE:
                return "ogni minuto";
            case EVERY_TEN:
                return "ogni 10 minuti";
            case EVERY_HOUR:
                return "ogni ora";
            default:
                return "ogni " + every + " minuti";
        }
    }

    public String describe() {
        return typeName(type()) + ", " + everyName(every());
    }
}
