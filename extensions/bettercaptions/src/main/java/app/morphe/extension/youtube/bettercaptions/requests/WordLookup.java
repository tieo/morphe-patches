package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * What a word means, from Wiktionary.
 *
 * Wiktionary writes an entry per word with a section per language it exists in, and
 * hands that out as JSON: a list of senses per part of speech, each with the definition
 * and the examples printed under it. The page it came from is worth linking to, since it
 * carries the pronunciation, the inflections and the etymology this does not.
 */
public final class WordLookup {

    private static final String DEFINITION_URL =
            "https://en.wiktionary.org/api/rest_v1/page/definition/";
    public static final String PAGE_URL = "https://en.wiktionary.org/wiki/";

    private static final int HTTP_TIMEOUT_MILLISECONDS = 8 * 1000;

    /**
     * Looked up words, so that reading a caption twice costs one request.
     */
    private static final Map<String, Entry> looked =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(50));

    /**
     * A sentence using the word, and what it says in English where Wiktionary gives a
     * translation, which is what makes it worth reading in a language being learnt.
     */
    public static final class Example {
        public final String sentence;
        @Nullable
        public final String translation;

        Example(String sentence, @Nullable String translation) {
            this.sentence = sentence;
            this.translation = translation;
        }
    }

    /**
     * One sense of a word: what it means, and the sentences printed under it.
     */
    public static final class Sense {
        public final String definition;
        public final List<Example> examples;

        Sense(String definition, List<Example> examples) {
            this.definition = definition;
            this.examples = examples;
        }
    }

    /**
     * The senses of a word under one part of speech.
     */
    public static final class PartOfSpeech {
        public final String name;
        public final List<Sense> senses;

        PartOfSpeech(String name, List<Sense> senses) {
            this.name = name;
            this.senses = senses;
        }
    }

    /**
     * What Wiktionary has on a word in one language.
     */
    /**
     * A word this one is a form of, with what that word means: "vive" is a form of both
     * vivir and vivar, and only one of them is what was being said.
     */
    public static final class FormOf {
        /** As Wiktionary puts it: "feminine singular of grabado". */
        public final String note;
        public final String lemma;
        public final List<PartOfSpeech> partsOfSpeech;

        FormOf(String note, String lemma, List<PartOfSpeech> partsOfSpeech) {
            this.note = note;
            this.lemma = lemma;
            this.partsOfSpeech = partsOfSpeech;
        }
    }

    public static final class Entry {
        public final String word;
        public final String language;
        /** What the word means itself, which a word that is only a form of another has none of. */
        public final List<PartOfSpeech> partsOfSpeech;
        public final List<FormOf> formsOf;
        /**
         * Whether Wiktionary could not be asked at all - no network, a timeout, a server
         * error - rather than answering that it has no such word. Only an answer is
         * worth keeping: a failure kept as one told the word had no entry for the rest of
         * the session, however soon the network came back.
         */
        public final boolean unreachable;

        Entry(String word, String language, List<PartOfSpeech> partsOfSpeech) {
            this(word, language, partsOfSpeech, Collections.emptyList(), false);
        }

        Entry(String word, String language, List<PartOfSpeech> partsOfSpeech,
              List<FormOf> formsOf) {
            this(word, language, partsOfSpeech, formsOf, false);
        }

        Entry(String word, String language, List<PartOfSpeech> partsOfSpeech,
              List<FormOf> formsOf, boolean unreachable) {
            this.word = word;
            this.language = language;
            this.partsOfSpeech = partsOfSpeech;
            this.formsOf = formsOf;
            this.unreachable = unreachable;
        }

        public boolean isEmpty() {
            return partsOfSpeech.isEmpty() && formsOf.isEmpty();
        }
    }

    /**
     * @param word         The word as it appeared, which is looked up as written and, if
     *                     that finds nothing, in lower case: a word at the start of a
     *                     sentence is capitalised and Wiktionary is not.
     * @param languageCode The language the caption is in, which decides which section of
     *                     the entry is the right one.
     */
    public static Entry look(String word, String languageCode) {
        final String key = word + "|" + languageCode;

        Entry kept = looked.get(key);
        if (kept != null) return kept;

        Entry entry;
        try {
            // Both spellings are asked at once rather than the second only after the
            // first came back empty: a capitalised word at the start of a sentence is
            // almost always only in Wiktionary in lower case, and waiting for the first
            // answer put a whole round trip in front of the one that counts.
            final String lower = word.toLowerCase();
            Future<Entry> lowerCase = lower.equals(word) ? null
                    : Utils.submitOnBackgroundThread(() -> fetch(lower, languageCode));
            entry = fetch(word, languageCode);
            if (entry == null && lowerCase != null) entry = answerOf(lowerCase);
            if (entry != null) entry = throughToTheWordsThemselves(entry, languageCode);
        } catch (Unreachable ex) {
            Logger.printDebug(() -> "Could not reach Wiktionary for " + word + ": " + ex.getCause());
            return new Entry(word, languageCode, Collections.emptyList(),
                    Collections.emptyList(), true);
        }
        if (entry == null) entry = new Entry(word, languageCode, Collections.emptyList());

        looked.put(key, entry);
        return entry;
    }

    /**
     * @return What a {@link #fetch} running on another thread came back with.
     * @throws Unreachable Where it could not ask.
     */
    @Nullable
    private static Entry answerOf(Future<Entry> asked) throws Unreachable {
        try {
            return asked.get();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof Unreachable) throw (Unreachable) ex.getCause();
            throw new Unreachable("the request failed", ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new Unreachable("interrupted", ex);
        }
    }

    /**
     * Wiktionary could not be asked, as against answering that it has no such word.
     */
    private static final class Unreachable extends Exception {
        Unreachable(String why, @Nullable Throwable cause) {
            super(why, cause);
        }
    }

    /**
     * Follows a word that is a form of others to those words.
     *
     * "grabada" says nothing but "feminine singular of grabado", which is no use to
     * someone reading a caption; what they want is what grabado means. A form can belong
     * to more than one word, and which one was meant is the reader's to tell, so each is
     * looked up and shown.
     */
    private static Entry throughToTheWordsThemselves(Entry entry, String languageCode)
            throws Unreachable {
        List<PartOfSpeech> itsOwn = new ArrayList<>();
        List<String> followed = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        for (PartOfSpeech part : entry.partsOfSpeech) {
            boolean underAForm = false;

            for (Sense sense : part.senses) {
                final String lemma = formOfLink(sense.definition);
                if (lemma == null) {
                    // Under a "form of" heading the senses that follow say which form it
                    // is rather than what the word means, so they belong to that word.
                    if (!underAForm && !itsOwn.contains(part)) itsOwn.add(part);
                    continue;
                }
                underAForm = true;

                if (lemma.equalsIgnoreCase(entry.word) || followed.contains(lemma)) continue;
                if (followed.size() >= LEMMAS_AT_MOST) continue;
                followed.add(lemma);
                notes.add(sense.definition);
            }
        }

        // The words are asked for all at once; one after another, a form of three words
        // kept the sheet waiting three round trips.
        List<Future<Entry>> asked = new ArrayList<>(followed.size());
        for (String lemma : followed) {
            asked.add(Utils.submitOnBackgroundThread(() -> fetch(lemma, languageCode)));
        }

        List<FormOf> formsOf = new ArrayList<>();
        for (int index = 0; index < followed.size(); index++) {
            Entry itself = answerOf(asked.get(index));
            if (itself == null || itself.partsOfSpeech.isEmpty()) continue;
            formsOf.add(new FormOf(notes.get(index), followed.get(index), itself.partsOfSpeech));
        }

        if (formsOf.isEmpty()) return entry;
        return new Entry(entry.word, entry.language, itsOwn, formsOf);
    }

    /**
     * How many words a form is followed to. Beyond a couple the sheet is a list of
     * everything the letters could have been rather than an answer.
     */
    private static final int LEMMAS_AT_MOST = 3;

    /**
     * Wiktionary marks a definition that only names another word, and links the word it
     * names.
     */
    @Nullable
    private static String formOfLink(String definitionHtml) {
        final int marker = definitionHtml.indexOf("form-of-definition-link");
        if (marker < 0) return null;

        final int link = definitionHtml.indexOf("/wiki/", marker);
        if (link < 0) return null;

        final int end = definitionHtml.indexOf('"', link);
        if (end < 0) return null;

        String target = definitionHtml.substring(link + "/wiki/".length(), end);
        final int section = target.indexOf('#');
        if (section >= 0) target = target.substring(0, section);

        try {
            return java.net.URLDecoder.decode(target, StandardCharsets.UTF_8.name());
        } catch (Exception ex) {
            return target;
        }
    }

    /**
     * @return The entry, or null where Wiktionary has none for the word in this language.
     * @throws Unreachable Where it could not be asked.
     */
    @Nullable
    private static Entry fetch(String word, String languageCode) throws Unreachable {
        HttpURLConnection connection = null;
        try {
            final String url = DEFINITION_URL
                    + URLEncoder.encode(word, StandardCharsets.UTF_8.name()).replace("+", "%20");

            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            // Wikimedia asks callers to say who they are.
            connection.setRequestProperty("User-Agent",
                    "Better captions (https://github.com/tieo/morphe-patches)");
            connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);

            final int responseCode = connection.getResponseCode();
            if (responseCode == 404) {
                Logger.printDebug(() -> "No entry for " + word);
                // Read out rather than disconnected, so the connection stays open for the
                // spelling or word asked for next instead of paying its setup again.
                drain(connection.getErrorStream());
                return null;
            }
            if (responseCode != 200) {
                connection.disconnect();
                throw new Unreachable("Wiktionary answered " + responseCode, null);
            }

            // Read to the end and closed, which hands the connection back to be used
            // again by the next word rather than opening another.
            return parse(word, languageCode, Requester.parseJSONObject(connection));
        } catch (IOException ex) {
            if (connection != null) connection.disconnect();
            throw new Unreachable("the request failed", ex);
        } catch (org.json.JSONException ex) {
            if (connection != null) connection.disconnect();
            Logger.printDebug(() -> "Could not read the entry for " + word + ": " + ex);
            return null;
        }
    }

    private static void drain(@Nullable InputStream body) throws IOException {
        if (body == null) return;
        try (InputStream stream = body) {
            final byte[] buffer = new byte[DRAIN_BUFFER_BYTES];
            while (stream.read(buffer) != -1) {
                // Only read to the end, so the connection can be handed back.
            }
        }
    }

    private static final int DRAIN_BUFFER_BYTES = 1024;

    /**
     * The answer is keyed by language, so the section of the language being read is taken
     * where there is one and the rest is left alone.
     */
    @Nullable
    private static Entry parse(String word, String languageCode, JSONObject answer) {
        final String wanted = primary(languageCode);

        String section = null;
        for (java.util.Iterator<String> keys = answer.keys(); keys.hasNext(); ) {
            final String key = keys.next();
            if (primary(key).equals(wanted)) {
                section = key;
                break;
            }
        }
        if (section == null) return null;

        JSONArray parts = answer.optJSONArray(section);
        if (parts == null) return null;

        List<PartOfSpeech> partsOfSpeech = new ArrayList<>();
        for (int index = 0; index < parts.length(); index++) {
            JSONObject part = parts.optJSONObject(index);
            if (part == null) continue;

            List<Sense> senses = new ArrayList<>();
            JSONArray definitions = part.optJSONArray("definitions");
            if (definitions != null) {
                for (int which = 0; which < definitions.length(); which++) {
                    JSONObject definition = definitions.optJSONObject(which);
                    if (definition == null) continue;

                    final String text = definition.optString("definition", "").trim();
                    if (text.isEmpty()) continue;

                    List<Example> examples = new ArrayList<>();
                    JSONArray parsedExamples = definition.optJSONArray("parsedExamples");
                    if (parsedExamples != null) {
                        for (int example = 0; example < parsedExamples.length(); example++) {
                            JSONObject sentence = parsedExamples.optJSONObject(example);
                            if (sentence == null) continue;

                            final String written = sentence.optString("example", "").trim();
                            if (written.isEmpty()) continue;
                            final String meaning = sentence.optString("translation", "").trim();
                            examples.add(new Example(written, meaning.isEmpty() ? null : meaning));
                        }
                    }
                    JSONArray plainExamples = definition.optJSONArray("examples");
                    if (examples.isEmpty() && plainExamples != null) {
                        for (int example = 0; example < plainExamples.length(); example++) {
                            final String written = plainExamples.optString(example, "").trim();
                            if (!written.isEmpty()) examples.add(new Example(written, null));
                        }
                    }

                    senses.add(new Sense(text, examples));
                }
            }

            if (!senses.isEmpty()) {
                partsOfSpeech.add(new PartOfSpeech(part.optString("partOfSpeech", ""), senses));
            }
        }

        if (partsOfSpeech.isEmpty()) return null;

        // The section is keyed by code; the name it prints itself under reads better.
        JSONObject first = parts.optJSONObject(0);
        final String name = first == null ? section : first.optString("language", section);
        return new Entry(word, name, partsOfSpeech);
    }

    private static String primary(String languageCode) {
        final int dash = languageCode.indexOf('-');
        return (dash < 0 ? languageCode : languageCode.substring(0, dash)).toLowerCase();
    }

    /**
     * @return The address of the page the entry was taken from, which has everything this
     *         does not.
     */
    public static String pageOf(String word) {
        try {
            return PAGE_URL + URLEncoder.encode(word, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (Exception ex) {
            return PAGE_URL + word;
        }
    }

    /**
     * What a word is in another language, from MyMemory, which answers a word in one
     * language with the word in another without being asked for a key.
     *
     * Wiktionary explains a word in English and no further; someone reading captions in
     * a third language wants it in theirs, which is what the second caption line is set
     * to.
     */
    @Nullable
    public static String translate(String word, String fromLanguage, String toLanguage) {
        if (word.isEmpty() || fromLanguage.isEmpty() || toLanguage.isEmpty()) return null;
        if (primary(fromLanguage).equals(primary(toLanguage))) return null;

        final String key = word + "|" + fromLanguage + ">" + toLanguage;
        String kept = translated.get(key);
        if (kept != null) return kept.isEmpty() ? null : kept;

        String answer = "";
        boolean answered = false;
        HttpURLConnection connection = null;
        try {
            final String url = TRANSLATE_URL
                    + "?q=" + URLEncoder.encode(word, StandardCharsets.UTF_8.name())
                    + "&langpair=" + primary(fromLanguage) + "%7C" + primary(toLanguage);

            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);

            if (connection.getResponseCode() == 200) {
                JSONObject data = Requester.parseJSONObject(connection)
                        .optJSONObject("responseData");
                if (data != null) answer = data.optString("translatedText", "").trim();
                answered = true;
            } else {
                connection.disconnect();
            }
        } catch (Exception ex) {
            if (connection != null) connection.disconnect();
            Logger.printDebug(() -> "Could not translate " + word + ": " + ex);
        }

        // A word it cannot translate comes back as the word itself, or as a scrap of
        // punctuation, neither of which says anything.
        if (answer.equalsIgnoreCase(word) || !hasLetters(answer)) answer = "";

        // Only an answer is kept, a failure is asked again the next time the word is.
        if (answered) translated.put(key, answer);
        return answer.isEmpty() ? null : answer;
    }

    private static boolean hasLetters(String text) {
        for (int index = 0; index < text.length(); index++) {
            if (Character.isLetter(text.charAt(index))) return true;
        }
        return false;
    }

    private static final String TRANSLATE_URL = "https://api.mymemory.translated.net/get";

    private static final Map<String, String> translated =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(100));

    private WordLookup() {
    }
}
