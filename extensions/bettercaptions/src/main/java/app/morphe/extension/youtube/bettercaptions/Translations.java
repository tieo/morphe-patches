package app.morphe.extension.youtube.bettercaptions;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which language the line under the video's own captions is translated into.
 *
 * A pick is made in the captions menu for the video on screen. With "Always for …" on,
 * it becomes the rule for every video spoken in the same language; with it off, it holds
 * for this video only and is forgotten with it. A language nobody has picked for yet
 * translates into whatever was picked last, anywhere: the viewer who reads German
 * underneath Spanish wants German underneath the first French video too. A video that is
 * already in the language it would be translated into shows no translation, since the
 * same sentence twice says nothing.
 *
 * Pure: what is remembered goes through {@link Store}, so the rules are tested here
 * without a device.
 */
final class Translations {

    /**
     * Where the rules, the last pick and the switch are kept.
     */
    interface Store {
        /** Every rule, written as {@link #encode} writes them. */
        String rules();

        void saveRules(String rules);

        /** The last target picked, anywhere; empty before the first pick. */
        String lastTarget();

        void saveLastTarget(String target);

        /** Whether a pick is kept for the whole language. */
        boolean always();

        void saveAlways(boolean always);
    }

    /** A pick that means no translation line at all. */
    static final String OFF = "";

    private final Store store;

    /**
     * Picks made for one video only, by video. Kept for as long as the app runs, which is
     * as long as a viewer can go back to the video they made it on.
     */
    private final Map<String, String> thisVideoOnly = new HashMap<>();

    /**
     * Counts every change, so that whatever was loaded under an older answer can tell it
     * is out of date.
     */
    private int changes;

    Translations(Store store) {
        this.store = store;
    }

    /**
     * @param videoId       The video on screen.
     * @param spoken        The language it is spoken in.
     * @param fallback      What to translate into where nothing was ever picked: the
     *                      language of the app.
     * @return The language to translate it into, or {@link #OFF}.
     */
    synchronized String targetFor(String videoId, String spoken, String fallback) {
        String target = thisVideoOnly.get(videoId);
        if (target == null) target = decode(store.rules()).get(primary(spoken));
        if (target == null) {
            target = store.lastTarget();
            if (target.isEmpty()) target = fallback;
        }
        return !target.isEmpty() && sameLanguage(target, spoken) ? OFF : target;
    }

    /**
     * A pick in the captions menu.
     *
     * @param always Whether it is for every video spoken in {@code spoken}, which is also
     *               remembered as how the switch starts next time.
     */
    synchronized void choose(String videoId, String spoken, String target, boolean always) {
        store.saveAlways(always);
        if (!target.isEmpty()) store.saveLastTarget(target);

        if (always) {
            thisVideoOnly.remove(videoId);
            Map<String, String> rules = decode(store.rules());
            rules.put(primary(spoken), target);
            store.saveRules(encode(rules));
        } else {
            thisVideoOnly.put(videoId, target);
        }
        changes++;
    }

    /**
     * @return What a translation switched back on goes into: the last target picked,
     *         anywhere, or {@code fallback} before the first pick.
     */
    synchronized String lastPick(String fallback) {
        final String last = store.lastTarget();
        return last.isEmpty() ? fallback : last;
    }

    /** @return How the "Always for …" switch starts: as it was last left. */
    synchronized boolean always() {
        return store.always();
    }

    /** @return A number that changes whenever any answer might have. */
    synchronized int changes() {
        return changes;
    }

    /** @return Every rule as {@code source=target}, comma separated, sources in order. */
    static String encode(Map<String, String> rules) {
        StringBuilder written = new StringBuilder();
        for (Map.Entry<String, String> rule : rules.entrySet()) {
            if (written.length() > 0) written.append(',');
            written.append(rule.getKey()).append('=').append(rule.getValue());
        }
        return written.toString();
    }

    /** @return The rules {@link #encode} wrote, skipping anything it could not have. */
    static Map<String, String> decode(@Nullable String written) {
        Map<String, String> rules = new LinkedHashMap<>();
        if (written == null || written.isEmpty()) return rules;
        for (String rule : written.split(",")) {
            final int equals = rule.indexOf('=');
            if (equals <= 0) continue;
            rules.put(rule.substring(0, equals), rule.substring(equals + 1));
        }
        return rules;
    }

    static String primary(String languageCode) {
        final int dash = languageCode.indexOf('-');
        return dash < 0 ? languageCode : languageCode.substring(0, dash);
    }

    private static boolean sameLanguage(String one, String other) {
        return primary(one).equals(primary(other));
    }
}
