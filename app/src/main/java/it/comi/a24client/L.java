package it.comi.a24client;

import java.util.Locale;

/**
 * The app's two languages, kept next to the text they translate.
 *
 * Android's own string resources are not usable here: most of what the user reads is written
 * by the calibration engine, which is plain Java with no Context, and which runs in the JVM
 * tests where resource lookup returns null. This needs neither, and a translation sits beside
 * the sentence it renders instead of in a file that drifts out of step with it.
 *
 * Italian is the original, so it comes first at every call site.
 */
public final class L {

    public enum Lang { IT, EN }

    private static Lang lang = Lang.IT;

    private L() {
    }

    /** Follow the phone: Italian for an Italian phone, English for anything else. */
    public static void followDevice() {
        use("it".equalsIgnoreCase(Locale.getDefault().getLanguage()) ? Lang.IT : Lang.EN);
    }

    public static void use(Lang l) {
        lang = l;
    }

    public static Lang current() {
        return lang;
    }

    /** The Italian or the English, whichever is in force. */
    public static String t(String it, String en) {
        return lang == Lang.IT ? it : en;
    }

    /** Same, for a sentence with numbers in it. */
    public static String f(String it, String en, Object... args) {
        return String.format(Locale.US, t(it, en), args);
    }
}
