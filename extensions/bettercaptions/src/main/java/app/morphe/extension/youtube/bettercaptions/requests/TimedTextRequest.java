package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.bettercaptions.CaptionTrouble;
import app.morphe.extension.shared.Utils;

/**
 * The cues of one caption track.
 *
 * Tracks are fetched from the signed timedtext URL that came with the track list. A
 * translated track is the same URL with a target language appended.
 *
 * Every track is asked for through the app's own network stack (see AppNetwork): YouTube
 * hands a translated track to that and answers the same request from any other
 * connection on the device with 429 and its "Sorry... automated queries" page, whatever
 * identity the request carries. A 429 that comes back all the same is a refusal, which
 * lifts on its own and is not hurried by asking more often.
 */
public final class TimedTextRequest {

    private static final int HTTP_TIMEOUT_MILLISECONDS = 10 * 1000;

    /**
     * Delays between attempts, in milliseconds. Long enough to cover the wait measured
     * for a translation that has to be generated, without hammering.
     */
    private static final long[] RETRY_DELAYS =
            { 2000, 4000, 8000, 12000, 16000, 20000, 30000, 30000, 30000, 30000 };

    /**
     * One line of subtitle, with the time it belongs to.
     *
     * @param words Where each word of {@link #text} starts speaking, earliest first, or
     *              empty when the track never said which word was which - a manually
     *              written track hands over a whole sentence as one piece, and only a
     *              machine-generated one breaks it into words with their own times.
     */
    public static final class Cue {
        public final long startMs;
        public final long endMs;
        public final String text;
        public final List<Word> words;

        public Cue(long startMs, long endMs, String text) {
            this(startMs, endMs, text, Collections.emptyList());
        }

        public Cue(long startMs, long endMs, String text, List<Word> words) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
            this.words = words;
        }
    }

    /**
     * One word of a {@link Cue}, at the character range in the cue's own {@link Cue#text}
     * it occupies.
     */
    public static final class Word {
        public final long startMs;
        public final int charStart;
        public final int charEnd;

        public Word(long startMs, int charStart, int charEnd) {
            this.startMs = startMs;
            this.charStart = charStart;
            this.charEnd = charEnd;
        }
    }

    private TimedTextRequest() {
    }

    /**
     * Fetches a track, retrying while YouTube answers 429.
     *
     * A track that was fetched once is kept, because YouTube hands out a translation it
     * has not made yet only after refusing for a while, and refuses the more the more it
     * is asked. Watching the same video again, or turning the patch off and on, is then
     * free rather than another minute of waiting.
     *
     * @param videoId           The video the track belongs to, which the kept copy is
     *                          named after.
     * @param baseUrl           Signed timedtext URL from the track list.
     * @param translateToOrNull Language to translate into, or null for the track as it is.
     * @return The cues in order, or an empty list if the track could not be fetched.
     */
    public static List<Cue> fetch(String videoId, String trackLanguage, String baseUrl,
                                  @Nullable String translateToOrNull) {
        return fetch(videoId, trackLanguage, baseUrl, translateToOrNull, () -> true);
    }

    /**
     * @param stillWanted Asked between goes: a fetch for a video that has since been
     *                    left, or a language since changed, stops rather than sitting
     *                    out every retry for a line nobody will see.
     */
    public static List<Cue> fetch(String videoId, String trackLanguage, String baseUrl,
                                  @Nullable String translateToOrNull,
                                  BooleanSupplier stillWanted) {
        // Named after the track it is, not after what was asked of it. A video's tracks
        // are all fetched untranslated, so naming a kept copy after the language it was
        // translated into named every one of them the same: the first track fetched was
        // then handed back for every other track of that video, and a second line asked
        // for in English came back saying what the line above it already said.
        final String language = translateToOrNull == null || translateToOrNull.isEmpty()
                ? trackLanguage
                : trackLanguage + TRANSLATED_TO + translateToOrNull;

        List<Cue> kept = readKept(videoId, language);
        if (kept != null) {
            Logger.printDebug(() -> "Using the kept copy of " + videoId + " " + language);
            return kept;
        }

        List<Cue> fetched = fetchFresh(videoId, baseUrl, translateToOrNull, stillWanted);
        if (!fetched.isEmpty()) keep(videoId, language, fetched);
        return fetched;
    }

    /**
     * @return The kept copy of a track, or null where there is none.
     *
     * For when the track list itself cannot be had: YouTube answers a caption request
     * from an address it has decided is a robot with no player at all, and a video
     * watched before then has everything it needs already.
     */
    @Nullable
    public static List<Cue> keptCopy(String videoId, String wantedLanguage) {
        final String language = keptLanguageFor(videoId, wantedLanguage);
        return language == null ? null : readKept(videoId, language);
    }

    /**
     * @return The name a kept copy in {@code wanted} was kept under, or null where
     *         there is none.
     *
     *         Copies are kept under the track they are, not under what was asked of
     *         them: a German line made by translating the English track is kept as
     *         {@code en-to-de}, and one the video carries itself as {@code de} or
     *         {@code de-DE}. Looking one up under the plain language asked for found only
     *         the second kind, so the lines a viewer had already watched came back
     *         without their translation exactly when the track list could not be had -
     *         which is the one time the kept copies are for. The video's own track in
     *         that language is preferred over a translation into it, and an exact
     *         language over one of the same language for another country.
     */
    @Nullable
    static String keptLanguageFor(String videoId, String wanted) {
        File directory = keptTracks();
        if (directory == null || videoId.isEmpty() || wanted.isEmpty()) return null;

        final String prefix = sanitized(videoId) + ".";
        String[] names = directory.list();
        if (names == null) return null;

        List<String> languages = new ArrayList<>();
        for (String name : names) {
            if (!name.startsWith(prefix) || !name.endsWith(KEPT_SUFFIX)) continue;
            languages.add(name.substring(prefix.length(), name.length() - KEPT_SUFFIX.length()));
        }
        return bestKept(languages, sanitized(wanted));
    }

    /**
     * @return The language a video is spoken in, as far as its kept copies tell, or null
     *         where none were kept. For a video whose track list cannot be had, which is
     *         the only time the kept copies are asked.
     */
    @Nullable
    public static String keptSpokenLanguage(String videoId) {
        File directory = keptTracks();
        if (directory == null || videoId.isEmpty()) return null;

        final String prefix = sanitized(videoId) + ".";
        String[] names = directory.list();
        if (names == null) return null;

        List<String> languages = new ArrayList<>();
        for (String name : names) {
            if (!name.startsWith(prefix) || !name.endsWith(KEPT_SUFFIX)) continue;
            languages.add(name.substring(prefix.length(), name.length() - KEPT_SUFFIX.length()));
        }
        return spokenAmong(languages);
    }

    /**
     * @return Which language the kept copies say the video is spoken in: a translation
     *         names the track it was made from, and only the spoken track is translated;
     *         failing that, the video's own track that was kept.
     */
    @Nullable
    static String spokenAmong(List<String> languages) {
        String own = null;
        for (String language : languages) {
            final int to = language.indexOf(TRANSLATED_TO);
            if (to > 0) return languageOf(language.substring(0, to));
            if (own == null) own = languageOf(language);
        }
        return own;
    }

    /**
     * @return Which of the languages copies were kept under is the best stand-in for
     *         {@code wanted}, or null where none of them is in it at all.
     */
    @Nullable
    static String bestKept(List<String> languages, String wanted) {
        String own = null;
        String ownSameLanguage = null;
        String translated = null;
        String translatedSameLanguage = null;

        for (String language : languages) {
            final int to = language.indexOf(TRANSLATED_TO);
            if (to < 0) {
                final String written = languageOf(language);
                if (written.equals(wanted)) own = language;
                else if (primary(written).equals(primary(wanted))) ownSameLanguage = language;
            } else {
                final String into = language.substring(to + TRANSLATED_TO.length());
                if (into.equals(wanted)) translated = language;
                else if (primary(into).equals(primary(wanted))) translatedSameLanguage = language;
            }
        }

        if (own != null) return own;
        if (ownSameLanguage != null) return ownSameLanguage;
        if (translated != null) return translated;
        return translatedSameLanguage;
    }

    private static String primary(String languageCode) {
        final int dash = languageCode.indexOf('-');
        return dash < 0 ? languageCode : languageCode.substring(0, dash);
    }

    /** How a kept translation's name says what it was translated into. */
    private static final String TRANSLATED_TO = "-to-";

    /**
     * How a kept copy's name says it is YouTube's own automatic track rather than one a
     * creator wrote. A video can carry both in the same language, and named by language
     * alone the second fetched was handed back as the first.
     */
    private static final String AUTOMATIC = "~auto";

    /**
     * @return What a track is kept under: its language, marked when it is automatic.
     */
    public static String keyOf(String languageCode, boolean automatic) {
        return automatic ? languageCode + AUTOMATIC : languageCode;
    }

    /** @return The language a kept name is in, without the automatic mark. */
    static String languageOf(String key) {
        return key.endsWith(AUTOMATIC) ? key.substring(0, key.length() - AUTOMATIC.length()) : key;
    }

    /** Video and language of each translation YouTube refused and has not served since. */
    private static final java.util.Set<String> refusedTranslations =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    /**
     * @return Whether YouTube refused the last request for this video's translation into
     *         this language.
     */
    public static boolean translationRefused(String videoId, String languageCode) {
        return refusedTranslations.contains(videoId + ":" + languageCode);
    }

    private static List<Cue> fetchFresh(String videoId, String baseUrl,
                                        @Nullable String translateToOrNull,
                                        BooleanSupplier stillWanted) {
        // The signed URL already carries a format, and the first one wins, so asking
        // for json3 only works once the original is gone.
        String url = baseUrl.replaceAll("([?&])fmt=[^&]*", "$1fmt=json3");
        if (!url.contains("fmt=")) url += "&fmt=json3";
        final boolean translated = translateToOrNull != null && !translateToOrNull.isEmpty();
        if (translated) url += "&tlang=" + translateToOrNull;

        for (int attempt = 0; ; attempt++) {
            if (!stillWanted.getAsBoolean()) return Collections.emptyList();
            try {
                List<Cue> cues = request(videoId, url);
                if (cues != null) {
                    if (translated) refusedTranslations.remove(videoId + ":" + translateToOrNull);
                    return cues;
                }
                if (translated) {
                    // Refused: asking again at once is refused again, so this go ends
                    // here and the caption lines ask again on their own schedule.
                    refusedTranslations.add(videoId + ":" + translateToOrNull);
                    return Collections.emptyList();
                }
            } catch (IOException ex) {
                // A connection that broke says nothing about the track, so it is worth
                // another go the same way a refusal is.
                Logger.printDebug(() -> "Timed text request failed, will retry: " + ex);
            } catch (Exception ex) {
                Logger.printException(() -> "Timed text request failed", ex);
                return Collections.emptyList();
            }

            if (attempt >= RETRY_DELAYS.length) {
                Logger.printDebug(() -> "Giving up on the translated track after "
                        + RETRY_DELAYS.length + " attempts");
                CaptionTrouble.say(videoId, CaptionTrouble.whatItMeans(429));
                return Collections.emptyList();
            }

            try {
                Thread.sleep(RETRY_DELAYS[attempt]);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Collections.emptyList();
            }
        }
    }

    /**
     * @return The cues, or null if YouTube refused the request and it is worth asking
     *         again later.
     */
    @Nullable
    private static List<Cue> request(String videoId, String url) throws IOException {
        // Sent through the app's own network stack, which is what YouTube hands a
        // translated track to (see AppNetwork), with the identity the app carries.
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        String visitorData = CaptionTracksRequest.getVisitorData();
        if (visitorData != null) headers.put("X-Goog-Visitor-Id", visitorData);
        headers.putAll(PlayerRequestHeaders.get());

        final AppNetwork.Response response = AppNetwork.get(url, headers, HTTP_TIMEOUT_MILLISECONDS);
        if (response.code == 429) {
            Logger.printDebug(() -> "Timed text request refused, will retry");
            return null;
        }
        if (response.code != 200) {
            Logger.printDebug(() -> "Timed text request answered " + response.code);
            CaptionTrouble.say(videoId, CaptionTrouble.whatItMeans(response.code));
            return Collections.emptyList();
        }

        try {
            return parse(new JSONObject(new String(response.body, StandardCharsets.UTF_8)));
        } catch (org.json.JSONException ex) {
            Logger.printException(() -> "Could not read the timed text response", ex);
            return Collections.emptyList();
        }
    }

    /**
     * Where fetched tracks are kept: the app's own cache, which Android empties when it
     * needs the room.
     */
    @Nullable
    private static File keptTracks() {
        try {
            File directory = new File(Utils.getContext().getCacheDir(), "bettercaptions");
            if (!directory.isDirectory() && !directory.mkdirs()) return null;
            return directory;
        } catch (Exception ex) {
            return null;
        }
    }

    private static final int KEPT_TRACKS_LIMIT = 60;

    @Nullable
    private static List<Cue> readKept(String videoId, String language) {
        try {
            File file = keptTrack(videoId, language);
            if (file == null || !file.isFile()) return null;

            // Used, so kept longest: the copies make way for new ones oldest first, and a
            // video watched again and again is the last whose copy should go.
            //noinspection ResultOfMethodCallIgnored
            file.setLastModified(System.currentTimeMillis());

            List<Cue> cues = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final int firstTab = line.indexOf('\t');
                    final int secondTab = line.indexOf('\t', firstTab + 1);
                    final int thirdTab = line.indexOf('\t', secondTab + 1);
                    if (firstTab < 0 || secondTab < 0 || thirdTab < 0) continue;

                    cues.add(new Cue(
                            Long.parseLong(line.substring(0, firstTab)),
                            Long.parseLong(line.substring(firstTab + 1, secondTab)),
                            line.substring(thirdTab + 1),
                            readWords(line.substring(secondTab + 1, thirdTab))));
                }
            }
            return cues.isEmpty() ? null : cues;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read the kept track: " + ex);
            return null;
        }
    }

    /**
     * @return The words a kept line's field decodes to - the reverse of
     *         {@link #writeWords}, and empty for a line kept before word timing was
     *         ever recorded, or one that genuinely never had any.
     */
    static List<Word> readWords(String field) {
        if (field.isEmpty()) return Collections.emptyList();

        String[] entries = field.split(",");
        List<Word> words = new ArrayList<>(entries.length);
        for (String entry : entries) {
            String[] parts = entry.split(":");
            if (parts.length != 3) continue;
            try {
                words.add(new Word(
                        Long.parseLong(parts[2]), Integer.parseInt(parts[0]), Integer.parseInt(parts[1])));
            } catch (NumberFormatException ignored) {
                // A line from before this field existed, or damaged - words are a
                // convenience the highlight goes without, never worth losing the cue.
            }
        }
        return words;
    }

    static String writeWords(List<Word> words) {
        StringBuilder field = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) field.append(',');
            Word word = words.get(i);
            field.append(word.charStart).append(':').append(word.charEnd).append(':').append(word.startMs);
        }
        return field.toString();
    }

    private static void keep(String videoId, String language, List<Cue> cues) {
        try {
            File file = keptTrack(videoId, language);
            if (file == null) return;

            StringBuilder text = new StringBuilder();
            for (Cue cue : cues) {
                // A caption never carries a line break: they are taken out as it is read.
                text.append(cue.startMs).append('\t').append(cue.endMs).append('\t')
                        .append(writeWords(cue.words)).append('\t')
                        .append(cue.text).append('\n');
            }

            // Written beside the copy and then put in its place, so a copy is always either
            // whole or not there: written straight into place, a write cut short - the
            // app closed, the phone out of battery - left the first part of a track that
            // was then read back as the whole of it, captions stopping halfway through
            // the video for as long as that copy was kept.
            File partial = new File(file.getPath() + ".partial");
            try (OutputStreamWriter writer = new OutputStreamWriter(
                    new FileOutputStream(partial), StandardCharsets.UTF_8)) {
                writer.write(text.toString());
            }
            if (!partial.renameTo(file)) {
                //noinspection ResultOfMethodCallIgnored
                partial.delete();
                return;
            }

            forgetTheOldest();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not keep the track: " + ex);
        }
    }

    @Nullable
    private static File keptTrack(String videoId, String language) {
        File directory = keptTracks();
        if (directory == null || videoId.isEmpty()) return null;

        // Both are YouTube's own ids, which are letters, digits and dashes. The
        // suffix carries which shape the rows inside were written in, so a track
        // kept before rows had their spaces squeezed out (see cueFrom) is passed
        // over and fetched again rather than read back with its gaps intact.
        return new File(directory, sanitized(videoId) + "." + sanitized(language) + KEPT_SUFFIX);
    }

    /**
     * The suffix carries which shape the rows inside were written in, so a copy kept in
     * an older shape is passed over and fetched again rather than misread.
     */
    private static final String KEPT_SUFFIX = ".track2";

    /** Both are YouTube's own ids, which are letters, digits and dashes. */
    private static String sanitized(String id) {
        return id.replaceAll("[^\\w-]", "");
    }

    private static void forgetTheOldest() {
        File directory = keptTracks();
        if (directory == null) return;

        File[] kept = directory.listFiles((dir, name) -> name.endsWith(KEPT_SUFFIX));
        if (kept == null || kept.length <= KEPT_TRACKS_LIMIT) return;

        Arrays.sort(kept, (one, other) -> Long.compare(one.lastModified(), other.lastModified()));
        for (int index = 0; index < kept.length - KEPT_TRACKS_LIMIT; index++) {
            //noinspection ResultOfMethodCallIgnored
            kept[index].delete();
        }
    }

    static List<Cue> parse(JSONObject response) {
        List<Row> rows = new ArrayList<>();

        JSONArray events = response.optJSONArray("events");
        if (events == null) return Collections.emptyList();

        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.optJSONObject(i);
            if (event == null) continue;

            JSONArray segments = event.optJSONArray("segs");
            if (segments == null) continue;

            List<Segment> pieces = new ArrayList<>(segments.length());
            for (int s = 0; s < segments.length(); s++) {
                JSONObject segment = segments.optJSONObject(s);
                if (segment == null) continue;
                pieces.add(new Segment(segment.optString("utf8", ""), segment.optLong("tOffsetMs", 0)));
            }

            final long start = event.optLong("tStartMs");
            final long duration = event.optLong("dDurationMs");
            rows.add(new Row(start, start + duration, pieces));
        }

        return cuesFrom(rows);
    }

    /**
     * The cues a track's rows make, once its roll-up rows are joined back into the lines
     * they were typed as and each row is read with the word timing the track as a whole
     * carries.
     */
    static List<Cue> cuesFrom(List<Row> rows) {
        List<Cue> cues = new ArrayList<>();
        final boolean timesItsWords = timesItsWords(rows);

        for (Row row : rolledUp(rows)) {
            Cue cue = cueFrom(row.startMs, row.endMs, row.pieces, timesItsWords);
            if (cue != null) cues.add(cue);
        }

        // In order of when they start, which everything that looks a cue up relies on:
        // the lookups are binary searches. YouTube sends them in order, but a track that
        // does not would otherwise have its lines found at the wrong moment or not at
        // all, with nothing to say why. A stable sort leaves a track already in order
        // exactly as it was.
        cues.sort((one, other) -> Long.compare(one.startMs, other.startMs));
        return cues;
    }

    /**
     * Whether this track times the words inside its rows, which is a property of the
     * track rather than of any one row: a machine-generated track hands its rows over
     * word by word, a written one hands each row over as a single piece holding the
     * whole of it.
     *
     * Read across the whole track because a row of a machine-generated track can still
     * arrive as one piece - a single hyphenated word such as "all-expense-paid" is one
     * word and so one piece - and such a row is indistinguishable from a written one
     * seen on its own. Judged on its own it lost its word timing, and the highlight
     * then went out for the seconds that row was on screen.
     *
     * What settles it is a piece that says when it is spoken. A written track can arrive
     * in several pieces too - a line split for its own reasons - and none of them say
     * anything about time: every piece then starts when the row does, the lookup marks
     * the last of them, and a whole clause is highlighted at once. Only a real offset
     * inside a row is word timing.
     */
    static boolean timesItsWords(List<Row> rows) {
        for (Row row : rows) {
            if (row.pieces.size() < 2) continue;
            for (Segment piece : row.pieces) {
                if (piece.tOffsetMs > 0) return true;
            }
        }
        return false;
    }

    /**
     * One row as it arrived, before it is made into a cue.
     */
    static final class Row {
        final long startMs;
        long endMs;
        List<Segment> pieces;

        Row(long startMs, long endMs, List<Segment> pieces) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.pieces = pieces;
        }
    }

    /**
     * Joins the rows of a roll-up track back into the lines they were typed as.
     *
     * Captions typed live, as on a news broadcast, arrive one word at a time: the whole
     * block is sent again for every word added to it, so a thirty-second clip can carry
     * three hundred rows, most of them lasting a thirtieth of a second and saying what
     * the row before said plus one more word. Shown one row at a time that is a line
     * rewriting itself several times a second, which is unreadable.
     *
     * A row that begins with everything the row before it said is that row still being
     * typed, so the two are the same line and only the finished one is kept.
     */
    private static List<Row> rolledUp(List<Row> rows) {
        List<Row> joined = new ArrayList<>(rows.size());

        for (Row row : rows) {
            if (!joined.isEmpty()) {
                Row growing = joined.get(joined.size() - 1);
                final String before = plainly(growing.pieces);
                final String now = plainly(row.pieces);
                if (!before.isEmpty() && now.startsWith(before)) {
                    growing.endMs = row.endMs;
                    growing.pieces = row.pieces;
                    continue;
                }
            }
            joined.add(row);
        }

        return joined;
    }

    /**
     * @return What the pieces say, with the spacing evened out so that two rows saying
     *         the same words can be told apart from two rows saying different ones.
     */
    private static String plainly(List<Segment> pieces) {
        StringBuilder said = new StringBuilder();
        for (Segment piece : pieces) said.append(piece.text);

        StringBuilder evened = new StringBuilder(said.length());
        boolean afterSpace = false;
        for (int index = 0; index < said.length(); index++) {
            final char character = said.charAt(index);
            if (Character.isWhitespace(character) || character == '\u00a0') {
                afterSpace = evened.length() > 0;
            } else {
                if (afterSpace) evened.append(' ');
                afterSpace = false;
                evened.append(character);
            }
        }
        return evened.toString();
    }

    /**
     * One piece of a row as YouTube sends it: a machine-generated track's own word, or a
     * written track's one and only piece holding the whole row.
     */
    static final class Segment {
        final String text;
        final long tOffsetMs;

        Segment(String text, long tOffsetMs) {
            this.text = text;
            this.tOffsetMs = tOffsetMs;
        }
    }

    /**
     * Whether there is anything to read in this piece: a letter or a digit somewhere.
     * Marks on their own are not words a viewer follows.
     */
    private static boolean saysSomething(String piece) {
        for (int index = 0; index < piece.length(); index++) {
            if (Character.isLetterOrDigit(piece.charAt(index))) return true;
        }
        return false;
    }

    /**
     * The marks that belong against the word before them rather than beside it. A track
     * hands some of these over with a space in front, as a piece of their own - a
     * translated one does it for most sentences it ends - and the space is then read as
     * the writing of the language rather than as the join it is: "Mario Fogt . And that"
     * instead of "Mario Fogt. And that".
     *
     * Only the closing marks are listed. An opening bracket or quote wants the space
     * that is in front of it, and a piece like "*" or "=" is a sign being read out in
     * its own right, with words either side of it.
     */
    private static final String CLINGS_TO_THE_WORD_BEFORE = ".,!?;:\u2026)]}\u201d\u2019\u00bb%\u00b0";

    /**
     * Whether this piece is nothing but marks of that kind.
     */
    private static boolean clingsToTheWordBefore(String piece) {
        final String marks = piece.trim();
        if (marks.isEmpty()) return false;
        for (int index = 0; index < marks.length(); index++) {
            if (CLINGS_TO_THE_WORD_BEFORE.indexOf(marks.charAt(index)) < 0) return false;
        }
        return true;
    }

    /**
     * Whether this character is a space of some kind.
     *
     * {@link Character#isWhitespace} alone is not enough: it answers no for the
     * non-breaking spaces, and YouTube's own written tracks pad their row ends with
     * U+00A0, sometimes two of them. {@link String#trim} cuts only characters up to
     * U+0020 and so leaves those in place, and the row then carries them into the
     * sentence its rows are joined into, where they read as a gap in the middle of a
     * line. {@link Character#isSpaceChar} covers exactly the ones
     * {@link Character#isWhitespace} misses, and the other way around for the tab and
     * the line break, so a row is only free of both together.
     */
    private static boolean isSpace(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }

    /**
     * @param trackTimesItsWords Whether the track this row belongs to times the words
     *                           inside its rows, which {@link #timesItsWords} answers
     *                           for the track as a whole.
     * @return The row these pieces make, with word timing carried through only when the
     *         track has any - null when nothing is actually said (an auto-generated
     *         track's own line-break-only rows).
     *
     *         Every run of spaces in the joined pieces becomes one plain space, and the
     *         ones at either end go entirely, so a row reads as one line however the
     *         track happened to break and pad it. That moves characters around, so each
     *         word's char range is carried across by where the row's own characters
     *         landed rather than by a single offset: a run collapsing moves everything
     *         after it by a different amount than the row's leading spaces do.
     */
    @Nullable
    static Cue cueFrom(long start, long end, List<Segment> pieces, boolean trackTimesItsWords) {
        StringBuilder text = new StringBuilder();
        List<Word> words = trackTimesItsWords ? new ArrayList<>() : Collections.emptyList();
        for (Segment piece : pieces) {
            // A closing mark handed over as a piece of its own arrives with a space in
            // front of it, which reads as "Fogt . And" once the pieces are joined. The
            // space is the join rather than the writing, so it goes.
            String written = piece.text;
            if (text.length() > 0 && !isSpace(text.charAt(text.length() - 1))
                    && clingsToTheWordBefore(written)) {
                int from = 0;
                while (from < written.length() && isSpace(written.charAt(from))) from++;
                written = written.substring(from);
            }

            if (trackTimesItsWords) {
                final int charStart = text.length();
                final int charEnd = charStart + written.length();
                // A piece with nothing to read in it - a lone "*" or "=" that an
                // auto-generated track sometimes times on its own - is part of the word
                // in front of it rather than a word of its own, so the highlight stays
                // on that word instead of hopping onto a stray mark for a moment.
                if (!words.isEmpty() && !saysSomething(written)) {
                    final Word previous = words.remove(words.size() - 1);
                    words.add(new Word(previous.startMs, previous.charStart, charEnd));
                } else {
                    words.add(new Word(start + piece.tOffsetMs, charStart, charEnd));
                }
            }
            text.append(written);
        }

        // Where each character of the joined pieces ended up once the spaces were
        // squeezed out: movedTo[index] is how long the row is by the time the character
        // at index has been read, so a word's own bounds can be read straight off it.
        StringBuilder squeezed = new StringBuilder(text.length());
        final int[] movedTo = new int[text.length() + 1];
        for (int index = 0; index < text.length(); index++) {
            final char character = text.charAt(index);
            if (isSpace(character)) {
                final int length = squeezed.length();
                if (length > 0 && squeezed.charAt(length - 1) != ' ') squeezed.append(' ');
            } else {
                squeezed.append(character);
            }
            movedTo[index + 1] = squeezed.length();
        }
        // The run standing in for the row's trailing spaces has nothing after it to
        // separate from.
        if (squeezed.length() > 0 && squeezed.charAt(squeezed.length() - 1) == ' ') {
            squeezed.setLength(squeezed.length() - 1);
        }

        // Auto-generated tracks carry rows that hold nothing but a line break.
        final String line = squeezed.toString();
        if (line.isEmpty()) return null;

        final List<Word> shiftedWords;
        if (words.isEmpty()) {
            shiftedWords = Collections.emptyList();
        } else {
            shiftedWords = new ArrayList<>(words.size());
            for (Word word : words) {
                final int charStart = Math.max(0, Math.min(line.length(), movedTo[word.charStart]));
                int charEnd = Math.max(charStart, Math.min(line.length(), movedTo[word.charEnd]));
                // A word keeps the space in front of it and never the one behind it: a
                // piece that ended in spaces owns the single space their run became,
                // and a highlight drawn over it would otherwise reach past the word.
                while (charEnd > charStart && line.charAt(charEnd - 1) == ' ') charEnd--;
                if (charStart < charEnd) shiftedWords.add(new Word(word.startMs, charStart, charEnd));
            }
        }

        return new Cue(start, end, line, shiftedWords);
    }

    /**
     * @return The cue covering the given time, or null between cues. The list must be
     *         in order, which is how YouTube sends it.
     */
    @Nullable
    public static Cue cueAt(List<Cue> cues, long timeMs) {
        final int index = indexAt(cues, timeMs);
        return index < 0 ? null : cues.get(index);
    }

    /**
     * @return Index of the caption on screen at the given time, or -1 when there is
     *         none.
     *
     * Automatic tracks roll: a caption stays up while the next one is already showing,
     * so at most moments two of them cover the time and only the later one is what is
     * being said. Taking whichever one a search happened to land on left every other
     * sentence unseen.
     *
     * The latest cue to have started can also be over while an earlier, longer one is
     * still up: a hand-written track holds a speaker's line while a short one comes and
     * goes under it. The one showing is then the latest to have started of those not yet
     * over, found by looking back from there; a gap with nothing on screen looks back
     * over every earlier cue, which is a few microseconds for the longest track.
     */
    public static int indexAt(List<Cue> cues, long timeMs) {
        int low = 0;
        int high = cues.size() - 1;
        int started = -1;

        while (low <= high) {
            final int middle = (low + high) >>> 1;

            if (cues.get(middle).startMs <= timeMs) {
                started = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }

        for (int index = started; index >= 0; index--) {
            if (timeMs < cues.get(index).endMs) return index;
        }
        return -1;
    }

    /**
     * @return The word of {@link Cue#text} being said at the given time, or null when
     *         the cue has no word timing, or the time is before its first word.
     *
     *         Never past the last word: a word holds until the one after it starts, and
     *         a cue's own end can trail its last word by a beat of silence, which would
     *         otherwise leave nothing highlighted for however long that beat lasts.
     */
    @Nullable
    public static Word wordAt(Cue cue, long timeMs) {
        List<Word> words = cue.words;
        if (words.isEmpty()) return null;

        int low = 0;
        int high = words.size() - 1;
        int found = -1;

        while (low <= high) {
            final int middle = (low + high) >>> 1;
            if (words.get(middle).startMs <= timeMs) {
                found = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }

        return found < 0 ? null : words.get(found);
    }
}
