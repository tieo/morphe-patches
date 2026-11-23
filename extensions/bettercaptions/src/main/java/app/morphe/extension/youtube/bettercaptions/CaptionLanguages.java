package app.morphe.extension.youtube.bettercaptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The languages a video can be translated into.
 *
 * The list is the same whatever the video carries. YouTube translates any track into any
 * of these on demand, and answers a request for one it has not made yet with a refusal
 * until it is ready, so a language the video has no track for is a wait rather than a
 * refusal. Asking the video what it offers gives a different, much shorter list per
 * video: for a video with automatic captions the app is offered only the language of the
 * phone, which is no use to someone learning a third one. Every language is named in the
 * language of the phone.
 */
public final class CaptionLanguages {

    /**
     * Every language YouTube will translate captions into.
     */
    private static final String[] CODES = {
            "ab", "af", "ak", "sq", "am", "ar", "hy", "as", "ay", "az", "bn", "ba", "eu",
            "be", "bho", "bs", "br", "bg", "my", "ca", "ceb", "zh-Hans", "zh-Hant", "co",
            "hr", "cs", "da", "dv", "doi", "nl", "en", "eo", "et", "ee", "fo", "fj",
            "fil", "fi", "fr", "gaa", "gl", "lg", "ka", "de", "el", "gn", "gu", "ht",
            "ha", "haw", "iw", "hi", "hmn", "hu", "is", "ig", "id", "ga", "it", "ja",
            "jv", "kn", "kk", "km", "rw", "ko", "kri", "ku", "ky", "lo", "la", "lv",
            "ln", "lt", "lb", "mk", "mai", "mg", "ms", "ml", "mt", "mi", "mr", "mn",
            "ne", "nso", "no", "ny", "oc", "or", "om", "ps", "fa", "pl", "pt", "pa",
            "qu", "ro", "rn", "ru", "sm", "sg", "sa", "gd", "sr", "crs", "sn", "sd",
            "si", "sk", "sl", "so", "st", "es", "su", "sw", "sv", "tg", "ta", "tt",
            "te", "th", "ti", "ts", "tr", "tk", "uk", "ur", "ug", "uz", "vi", "cy",
            "fy", "wo", "xh", "yi", "yo", "zu",
    };

    /**
     * Names for the languages Android cannot name itself, written the way YouTube writes
     * them.
     */
    private static String fallbackName(String code) {
        switch (code) {
            case "zh-Hans": return "Chinese (Simplified)";
            case "zh-Hant": return "Chinese (Traditional)";
            case "bho": return "Bhojpuri";
            case "ceb": return "Cebuano";
            case "crs": return "Seselwa Creole";
            case "doi": return "Dogri";
            case "ee": return "Ewe";
            case "fil": return "Filipino";
            case "gaa": return "Ga";
            case "haw": return "Hawaiian";
            case "hmn": return "Hmong";
            case "kri": return "Krio";
            case "lg": return "Luganda";
            case "mai": return "Maithili";
            case "nso": return "Northern Sotho";
            case "iw": return "Hebrew";
            default: return code;
        }
    }

    /**
     * One entry of the translation picker.
     */
    public static final class Choice {
        /** Language code, or {@link Translations#OFF} for no translation. */
        public final String code;
        public final String label;

        Choice(String code, String label) {
            this.code = code;
            this.label = label;
        }
    }

    /**
     * @param spoken      The language the video is spoken in, left out: it is the line
     *                    above, not something to translate it into. Empty where not known.
     * @param appLanguage The language of the app, listed right after Off because it is
     *                    the one most picked.
     * @param offLabel    What the entry for no translation is called.
     * @return Every language a video can be translated into, in picking order.
     */
    public static List<Choice> translationChoices(String spoken, String appLanguage, String offLabel) {
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice(Translations.OFF, offLabel));

        final String skipped = spoken.isEmpty() ? "" : primary(spoken);
        final String first = primary(appLanguage);
        final boolean firstListed = !first.equals(skipped) && isOffered(first);
        if (firstListed) choices.add(new Choice(first, name(first)));

        List<Choice> rest = new ArrayList<>();
        for (String code : CODES) {
            final String language = primary(code);
            if (language.equals(skipped)) continue;
            if (firstListed && code.equals(first)) continue;
            rest.add(new Choice(code, name(code)));
        }
        Collections.sort(rest, new Comparator<Choice>() {
            @Override
            public int compare(Choice one, Choice other) {
                return one.label.compareToIgnoreCase(other.label);
            }
        });
        choices.addAll(rest);
        return choices;
    }

    private static boolean isOffered(String code) {
        for (String offered : CODES) {
            if (offered.equals(code)) return true;
        }
        return false;
    }

    private static String primary(String languageCode) {
        final int dash = languageCode.indexOf('-');
        return dash < 0 ? languageCode : languageCode.substring(0, dash);
    }

    /**
     * @return The language named in the language of the phone.
     */
    public static String name(String code) {
        if (code.isEmpty()) return "";

        final String name = Locale.forLanguageTag(code).getDisplayName();
        // An unknown code is handed back unchanged, which is no name at all.
        if (!name.isEmpty() && !name.equalsIgnoreCase(code)) {
            return Character.toUpperCase(name.charAt(0)) + name.substring(1);
        }
        return fallbackName(code);
    }

    private CaptionLanguages() {
    }
}
