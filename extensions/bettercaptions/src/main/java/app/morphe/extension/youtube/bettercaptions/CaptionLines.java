package app.morphe.extension.youtube.bettercaptions;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.bettercaptions.requests.CaptionTracksRequest;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest;

/**
 * The two tracks of the video playing, and which line belongs on screen right now.
 *
 * The upper line is the video's own captions, the track it is spoken in. The lower line
 * is a translation of it into the language {@link Translations} picks for the video,
 * which is a track of the video where it has one and a translation YouTube generates
 * where it has not. With the own captions switched off, the translation is the only line.
 *
 * Both tracks are loaded once per video in the background. The upper line appears as
 * soon as it arrives; the lower line can take a while when YouTube has to translate it
 * first, so it fills in later rather than holding up the rest.
 */
public final class CaptionLines {

    private static final Object lock = new Object();

    private static String loadedVideoId = "";
    /**
     * The language the lower line will be in once it arrives, or empty where there is to
     * be none: room is kept for it from the moment it is known, so the upper line does not
     * move when the translation fills in a minute later.
     */
    private static volatile String lowerLineWanted = "";
    private static boolean loadedOwnCaptions;
    private static int loadedChanges = -1;
    private static int loadedOwnTrackPicks = -1;

    /**
     * What each video is translated into; see {@link Translations}.
     */
    static final Translations translations = new Translations(new Translations.Store() {
        @Override
        public String rules() {
            return BetterCaptionsSettings.TRANSLATION_RULES.get();
        }

        @Override
        public void saveRules(String rules) {
            BetterCaptionsSettings.TRANSLATION_RULES.save(rules);
        }

        @Override
        public String lastTarget() {
            return BetterCaptionsSettings.LAST_TRANSLATION.get();
        }

        @Override
        public void saveLastTarget(String target) {
            BetterCaptionsSettings.LAST_TRANSLATION.save(target);
        }

        @Override
        public boolean always() {
            return BetterCaptionsSettings.TRANSLATE_ALWAYS.get();
        }

        @Override
        public void saveAlways(boolean always) {
            BetterCaptionsSettings.TRANSLATE_ALWAYS.save(always);
        }
    });

    /**
     * @return The language of the app, which is what a video is translated into before
     *         anything was ever picked, and what the picker lists first.
     */
    static String appLanguage() {
        final String language = java.util.Locale.getDefault().getLanguage();
        return language.isEmpty() ? "en" : language;
    }

    /**
     * @return The track the video is spoken in, where its track list is already here, or
     *         null while it is not.
     */
    @Nullable
    static CaptionTracksRequest.Track spokenTrackOf(String videoId) {
        if (videoId.isEmpty()) return null;
        CaptionTracksRequest request = CaptionTracksRequest.getRequestForVideoId(videoId);
        List<CaptionTracksRequest.Track> tracks = request.getTracks(0);
        return tracks.isEmpty() ? null
                : sourceTrack(tracks, request.getSourceTrackIndex(), request.getOriginalAudioLanguage());
    }

    /**
     * Which of its own tracks each video shows on top, where the viewer picked one other
     * than the track it is spoken in: a creator's written track over the automatic one,
     * say. Kept for as long as the app runs, by video.
     */
    private static final Map<String, String> ownTrackPicked = new HashMap<>();
    private static volatile int ownTrackPicks;

    /**
     * @return The video's own tracks, written by its creator or made by YouTube from its
     *         audio, empty while its track list has not come.
     */
    public static List<CaptionTracksRequest.Track> ownTracksOf(String videoId) {
        List<CaptionTracksRequest.Track> own = new ArrayList<>();
        if (videoId.isEmpty()) return own;
        for (CaptionTracksRequest.Track track
                : CaptionTracksRequest.getRequestForVideoId(videoId).getTracks(0)) {
            if (!track.isTranslation && !track.baseUrl.isEmpty()) own.add(track);
        }
        return own;
    }

    /**
     * @return The own track the upper line shows for the video, or null while its track
     *         list has not come.
     */
    @Nullable
    public static CaptionTracksRequest.Track shownOwnTrackOf(String videoId) {
        final CaptionTracksRequest.Track spoken = spokenTrackOf(videoId);
        if (spoken == null) return null;
        return pickedOwnTrack(videoId, ownTracksOf(videoId), spoken);
    }

    /** Shows {@code track} on top for this video. */
    public static void chooseOwnTrack(String videoId, CaptionTracksRequest.Track track) {
        synchronized (ownTrackPicked) {
            ownTrackPicked.put(videoId, keyOf(track));
        }
        ownTrackPicks++;
    }

    private static CaptionTracksRequest.Track pickedOwnTrack(
            String videoId, List<CaptionTracksRequest.Track> tracks, CaptionTracksRequest.Track spoken) {
        final String picked;
        synchronized (ownTrackPicked) {
            picked = ownTrackPicked.get(videoId);
        }
        if (picked != null) {
            for (CaptionTracksRequest.Track track : tracks) {
                if (!track.isTranslation && !track.baseUrl.isEmpty() && keyOf(track).equals(picked)) {
                    return track;
                }
            }
        }
        return spoken;
    }

    private static String keyOf(CaptionTracksRequest.Track track) {
        return TimedTextRequest.keyOf(track.languageCode, track.isAutoGenerated);
    }

    /**
     * Which request for tracks is the one being waited for. See {@link LoadRequests} for
     * what a load left behind used to do to the lines on screen.
     */
    private static final LoadRequests requests = new LoadRequests();

    /**
     * Everything about where the two lines are in the video right now, replaced as one
     * piece rather than field by field.
     *
     * The cues, the sentences {@link #captionsOf} cuts them into, and the spans that cut
     * them belong together - {@link #currentWordRangeInDisplayedLine} finds a word's
     * place in the displayed sentence by replaying the very span {@code captionSpans}
     * cut it with (see {@link #cueOffsetInSpan}), and {@link #load} rebuilds all three
     * together whenever the second line's track arrives. Written as five separate
     * fields, a reader on the main thread could see one of the five already updated for
     * the newly-arrived track while another still held what the first line alone was
     * cut into moments before - the wrong span for the sentence actually on screen,
     * landing a highlighted word in the wrong place or out of range entirely. One field,
     * replaced by one assignment, cannot be caught mid-update.
     */
    private static final class Loaded {
        static final Loaded EMPTY = new Loaded(Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), "", "");

        final List<TimedTextRequest.Cue> upper;
        final List<TimedTextRequest.Cue> lower;
        final List<TimedTextRequest.Cue> upperSentences;
        final List<TimedTextRequest.Cue> lowerSentences;
        final List<int[]> captionSpans;
        final String upperLanguage;
        final String lowerLanguage;

        Loaded(List<TimedTextRequest.Cue> upper, List<TimedTextRequest.Cue> lower,
               List<TimedTextRequest.Cue> upperSentences, List<TimedTextRequest.Cue> lowerSentences,
               List<int[]> captionSpans, String upperLanguage, String lowerLanguage) {
            this.upper = upper;
            this.lower = lower;
            this.upperSentences = upperSentences;
            this.lowerSentences = lowerSentences;
            this.captionSpans = captionSpans;
            this.upperLanguage = upperLanguage;
            this.lowerLanguage = lowerLanguage;
        }
    }

    private static volatile Loaded loaded = Loaded.EMPTY;

    /**
     * Every word the line on top is timed by: when it is said, and which characters it
     * occupies in the sentence as displayed.
     *
     * This is what a caption is checked against - the track is the document, the screen
     * is what was delivered - and the check reads it from here rather than working the
     * character ranges out again, so that it compares the two rather than two guesses.
     * Handed over as text, a word to a line, because a test reads it across a debugger
     * bridge that has no patience for arrays.
     *
     * @return {@code startMs \t cueEndMs \t spanStart \t spanEnd \t word} a line, in
     *         the order the words are spoken.
     */
    static String everyWordOnShow() {
        Loaded showing = loaded;
        StringBuilder written = new StringBuilder();

        for (int[] span : showing.captionSpans) {
            for (int index = span[0]; index <= span[1] && index < showing.upper.size(); index++) {
                final TimedTextRequest.Cue cue = showing.upper.get(index);
                final int offset = cueOffsetInSpan(showing.upper, span, index);

                for (TimedTextRequest.Word word : cue.words) {
                    final String text = cue.text.substring(word.charStart, word.charEnd).trim();
                    if (text.isEmpty()) continue;

                    written.append(word.startMs).append('\t')
                            .append(cue.endMs).append('\t')
                            .append(offset + word.charStart).append('\t')
                            .append(offset + word.charEnd).append('\t')
                            .append(text).append('\n');
                }
            }
        }
        return written.toString();
    }

    /**
     * Puts one track in place as the line on top, cut into sentences exactly as
     * {@link #load} cuts it, so that the lookups the overlay makes can be walked across
     * a real track's whole length without a device.
     */
    static void showTheseCues(List<TimedTextRequest.Cue> cues, String language) {
        final List<int[]> spans = captionSpans(cues);
        loaded = new Loaded(cues, Collections.emptyList(), captionsOf(cues, spans),
                Collections.emptyList(), spans, language, "");
    }

    /**
     * The same, with a second line, which cuts both tracks at the places
     * {@link #paired} settles on rather than at the upper track's own.
     */
    static void showTheseCues(List<TimedTextRequest.Cue> upperCues, List<TimedTextRequest.Cue> secondCues,
                              String upperLanguage, String secondLanguage) {
        List<StringBuilder> perCue = alongside(secondCues, upperCues);
        List<int[]> spans = paired(captionSpans(upperCues), perCue, upperCues);
        loaded = new Loaded(upperCues, secondCues,
                captionsOf(upperCues, spans), captionsFrom(perCue, upperCues, spans),
                spans, upperLanguage, secondLanguage);
    }

    /**
     * @return Whether a lower line belongs under the upper one for the video on screen,
     *         whether or not it has arrived yet.
     */
    static boolean lowerLineWanted() {
        return !lowerLineWanted.isEmpty();
    }

    public static String upperLanguage() {
        return loaded.upperLanguage;
    }

    public static String lowerLanguage() {
        return loaded.lowerLanguage;
    }

    private CaptionLines() {
    }

    /**
     * Loads the tracks of the video, if they are not already loaded. Cheap to call
     * often; the work happens once per video and chosen language.
     */
    static void ensureLoaded(String videoId) {
        final boolean ownCaptions = BetterCaptionsSettings.OWN_CAPTIONS.get();
        final int changes = translations.changes();
        final int ownPicks = ownTrackPicks;

        synchronized (lock) {
            if (videoId.equals(loadedVideoId)
                    && ownCaptions == loadedOwnCaptions
                    && changes == loadedChanges
                    && ownPicks == loadedOwnTrackPicks) {
                return;
            }
            loadedVideoId = videoId;
            loadedOwnCaptions = ownCaptions;
            loadedChanges = changes;
            loadedOwnTrackPicks = ownPicks;
            loaded = Loaded.EMPTY;
            lowerLineWanted = "";
        }
        final long generation = requests.start();

        Utils.runOnBackgroundThread(() -> load(videoId, ownCaptions, generation));
    }

    private static boolean stillWanted(long generation) {
        return requests.isNewest(generation);
    }

    /**
     * Puts an arrangement on screen, unless a newer request has already replaced the one
     * it was made for.
     *
     * @return Whether it was shown, which is also whether there is any point carrying on.
     */
    private static boolean show(long generation, Loaded newly) {
        return requests.publish(generation, () -> loaded = newly);
    }

    /**
     * How long to wait before asking again for a track list that could not be had, and
     * the longest it goes to between goes.
     *
     * A list that failed used to be the end of it: the video stayed without captions for
     * as long as it was open, and for as long as it was among the last ten opened, over a
     * network that dropped for a moment or a refusal lifted a minute later.
     */
    private static final long LIST_AGAIN_MILLISECONDS = 5_000;
    private static final long LIST_AGAIN_AT_MOST_MILLISECONDS = 2 * 60_000;

    private static void load(String videoId, boolean ownCaptions, long generation) {
        try {
            CaptionTracksRequest request = CaptionTracksRequest.getRequestForVideoId(videoId);
            List<CaptionTracksRequest.Track> tracks = request.getTracks(15_000);

            // A failure, or no answer yet, as against a video with no captions: the kept
            // copies stand in for now, and the list is asked for again until it comes or
            // nobody wants it. A slow network is not a video without captions either.
            boolean keptShown = false;
            long wait = LIST_AGAIN_MILLISECONDS;
            while (tracks.isEmpty() && request.mayYetHaveTracks()) {
                if (!keptShown) {
                    showTheKeptCopies(videoId, ownCaptions, generation);
                    keptShown = true;
                }
                if (!waitWhileWanted(wait, generation)) return;
                wait = Math.min(wait * 2, LIST_AGAIN_AT_MOST_MILLISECONDS);

                request = CaptionTracksRequest.getRequestForVideoId(videoId);
                tracks = request.getTracks(15_000);
            }

            if (tracks.isEmpty()) {
                Logger.printDebug(() -> "No caption tracks for " + videoId);
                if (!keptShown) showTheKeptCopies(videoId, ownCaptions, generation);
                return;
            }

            final CaptionTracksRequest.Track spoken = sourceTrack(
                    tracks, request.getSourceTrackIndex(), request.getOriginalAudioLanguage());
            if (spoken == null) return;
            // The line on top, which translations are made from too: the track the video
            // is spoken in, unless the viewer picked another of its own.
            final CaptionTracksRequest.Track source = pickedOwnTrack(videoId, tracks, spoken);

            final String rule = translations.targetFor(videoId, spoken.languageCode, appLanguage());
            // Picked on top in the language it would be translated into, it needs no
            // translation either.
            final String target = sameLanguage(rule, source.languageCode) ? "" : rule;
            Logger.printDebug(() -> videoId + " is spoken in " + spoken.languageCode
                    + ", shows " + keyOf(source)
                    + (target.isEmpty() ? ", not translated" : ", translated into " + target)
                    + (ownCaptions ? "" : ", own captions off"));

            if (!ownCaptions) {
                showTheTranslationAlone(videoId, source, tracks, target, generation);
                return;
            }
            requests.publish(generation, () -> lowerLineWanted = target);

            final List<TimedTextRequest.Cue> upperCues =
                    cuesOf(videoId, source, tracks, source.languageCode, false, generation);
            if (!stillWanted(generation)) return; // Another video, or another pick.

            final String shownLanguage = source.languageCode;
            final List<int[]> upperOnlySpans = captionSpans(upperCues);
            if (!show(generation, new Loaded(upperCues, Collections.emptyList(),
                    captionsOf(upperCues, upperOnlySpans), Collections.emptyList(),
                    upperOnlySpans, shownLanguage, ""))) return;
            if (BetterCaptionsOverlay.areCaptionsOn()) BetterCaptionsOverlay.tellTheAppCaptionsAreOn();
            Logger.printDebug(() -> "Loaded " + upperCues.size() + " cues for the upper line in "
                    + shownLanguage);
            BetterCaptionsOverlay.refreshNow();

            if (target.isEmpty()) return;
            final String secondLanguage = target;

            List<TimedTextRequest.Cue> secondCues =
                    keepAsking(videoId, source, tracks, secondLanguage, false, generation);

            if (!stillWanted(generation)) return;

            // YouTube's own track list sometimes names a language for a track that is
            // not actually written in it - a track shared with, or copied from, the one
            // above under a language code that promised something different. Showing
            // the same sentence twice tells a viewer nothing a single line did not
            // already, so a claimed track that turns out to just be the spoken one again
            // is worth no more trust than no track at all - ask YouTube to translate the
            // spoken track properly instead, rather than showing the duplicate.
            if (!secondCues.isEmpty() && sameText(secondCues, upperCues)) {
                Logger.printDebug(() -> secondLanguage + " on " + videoId
                        + " turned out to be the same track as the line above, word for word"
                        + " - asking for a translation instead");
                secondCues = keepAsking(videoId, source, tracks, secondLanguage, true, generation);
                if (!stillWanted(generation)) return;
                if (sameText(secondCues, upperCues)) secondCues = Collections.emptyList();
            }

            if (secondCues.isEmpty()) {
                Logger.printDebug(() -> "No track for " + secondLanguage + " on " + videoId);
                return;
            }

            // Both lines are cut at the same places, and a place where only one of them
            // says something is not one of them.
            List<StringBuilder> perCue = alongside(secondCues, upperCues);
            // Cut from this load's own spans rather than from whatever is on screen: the
            // lines up there may belong to another request entirely.
            List<int[]> spans = paired(upperOnlySpans, perCue, upperCues);
            if (!show(generation, new Loaded(upperCues, secondCues,
                    captionsOf(upperCues, spans), captionsFrom(perCue, upperCues, spans),
                    spans, shownLanguage, secondLanguage))) return;
            final int secondCueCount = secondCues.size();
            Logger.printDebug(() -> "Loaded " + secondCueCount + " cues for " + secondLanguage);
            BetterCaptionsOverlay.refreshNow();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not load the subtitle tracks", ex);
        }
    }

    /**
     * The translation as the only line, for a viewer who switched the video's own
     * captions off. Nothing at all where the video is not translated either.
     */
    private static void showTheTranslationAlone(
            String videoId,
            CaptionTracksRequest.Track source,
            List<CaptionTracksRequest.Track> tracks,
            String target,
            long generation) {
        if (target.isEmpty()) return;

        final List<TimedTextRequest.Cue> cues = keepAsking(videoId, source, tracks, target, false, generation);
        if (cues.isEmpty() || !stillWanted(generation)) return;

        final List<int[]> spans = captionSpans(cues);
        if (!show(generation, new Loaded(cues, Collections.emptyList(), captionsOf(cues, spans),
                Collections.emptyList(), spans, target, ""))) return;
        if (BetterCaptionsOverlay.areCaptionsOn()) BetterCaptionsOverlay.tellTheAppCaptionsAreOn();
        Logger.printDebug(() -> "Loaded " + cues.size() + " cues of the " + target
                + " translation, shown alone");
        BetterCaptionsOverlay.refreshNow();
    }

    /**
     * How long to wait between goes at a track YouTube will not hand over yet, and how
     * many goes to have.
     *
     * YouTube counts machine translations against a quota of their own: while a plain
     * track is handed over at once, every request carrying a language to translate into
     * is refused with 429 once that quota is spent, whatever video or language is asked
     * for, and it stays refused for as long as it takes to come back. Asking again while the video is still open is what turns a video that
     * showed one line into one that shows two, a minute later, rather than one that never
     * shows the second at all.
     */
    private static final long ASK_AGAIN_MILLISECONDS = 30_000;
    private static final long ASK_AGAIN_AT_MOST_MILLISECONDS = 5 * 60_000;
    private static final long KEEP_ASKING_FOR_MILLISECONDS = 2 * 60 * 60_000;

    private static List<TimedTextRequest.Cue> keepAsking(
            String videoId,
            CaptionTracksRequest.Track source,
            List<CaptionTracksRequest.Track> tracks,
            String languageCode,
            boolean forceTranslate,
            long generation) {
        // The device's own count of time rather than the wall clock, which can be set
        // back or forward under a wait that is meant to last a set while.
        final long until = SystemClock.elapsedRealtime() + KEEP_ASKING_FOR_MILLISECONDS;
        long wait = ASK_AGAIN_MILLISECONDS;

        for (int attempt = 1; SystemClock.elapsedRealtime() < until; attempt++) {
            if (!stillWanted(generation)) return Collections.emptyList();

            List<TimedTextRequest.Cue> cues =
                    cuesOf(videoId, source, tracks, languageCode, forceTranslate, generation);
            if (!cues.isEmpty()) return cues;

            final int taken = attempt;
            final long waiting = wait;
            Logger.printDebug(() -> "Still no " + languageCode + " track after " + taken
                    + " goes, asking again in " + waiting / 1000 + "s");
            if (!waitWhileWanted(wait, generation)) return Collections.emptyList();
            // Longer between goes as it goes on: YouTube counts the asking itself, and a
            // refusal that has lasted an hour is not going to lift in the next thirty
            // seconds.
            wait = Math.min(wait * 2, ASK_AGAIN_AT_MOST_MILLISECONDS);
        }
        return Collections.emptyList();
    }

    /**
     * Waits between goes, for as long as the load it belongs to is still the one wanted.
     *
     * @return Whether the wait ran its course and the load is still wanted.
     */
    private static boolean waitWhileWanted(long milliseconds, long generation) {
        try {
            return requests.waitWhileNewest(generation, milliseconds);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * @return The cues of one line, which are a track of the video where the language
     *         chosen has one, and a translation of the spoken track where it has not.
     *         An unset language is the spoken track itself.
     *
     * @param forceTranslate Skip a track the video claims to have in that language and
     *                        ask YouTube to translate the spoken track instead. Set once
     *                        a claimed track already turned out to say the same thing as
     *                        the line above - YouTube's own language code for it was not
     *                        to be trusted, so neither is trying it again.
     */
    private static List<TimedTextRequest.Cue> cuesOf(
            String videoId,
            CaptionTracksRequest.Track source,
            List<CaptionTracksRequest.Track> tracks,
            String languageCode,
            boolean forceTranslate,
            long generation) {
        // A fetch retries on its own for minutes while YouTube refuses; told when the
        // load it belongs to has been replaced, it stops rather than sitting that out.
        final java.util.function.BooleanSupplier wanted = () -> stillWanted(generation);

        if (languageCode.isEmpty() || sameLanguage(languageCode, source.languageCode)) {
            return TimedTextRequest.fetch(videoId, keyOf(source), source.baseUrl, null, wanted);
        }

        // A track written in that language is better than a translation of another one.
        CaptionTracksRequest.Track own = forceTranslate ? null : trackOfLanguage(tracks, languageCode);
        return own != null
                ? TimedTextRequest.fetch(videoId, keyOf(own), own.baseUrl, null, wanted)
                : TimedTextRequest.fetch(videoId, keyOf(source), source.baseUrl, languageCode, wanted);
    }

    /**
     * Shows what was kept from a previous watch, for a video whose track list cannot be
     * fetched at all.
     *
     * The tracks are asked for once and kept, so a video watched before has its lines on
     * disk. Without this, an address YouTube has decided is a robot loses the captions of
     * every video, including the ones already in hand.
     */
    private static void showTheKeptCopies(String videoId, boolean ownCaptions, long generation) {
        final String spoken = TimedTextRequest.keptSpokenLanguage(videoId);
        if (spoken == null) return;
        final String target = translations.targetFor(videoId, spoken, appLanguage());

        final String upperLanguage = ownCaptions ? spoken : target;
        if (upperLanguage.isEmpty()) return;
        List<TimedTextRequest.Cue> upperCues = TimedTextRequest.keptCopy(videoId, upperLanguage);
        if (upperCues == null || upperCues.isEmpty()) return;

        List<TimedTextRequest.Cue> secondCues = !ownCaptions || target.isEmpty()
                ? null
                : TimedTextRequest.keptCopy(videoId, target);
        final Loaded kept;
        if (secondCues == null || secondCues.isEmpty()) {
            final List<int[]> spans = captionSpans(upperCues);
            kept = new Loaded(upperCues, Collections.emptyList(),
                    captionsOf(upperCues, spans), Collections.emptyList(),
                    spans, upperLanguage, "");
        } else {
            List<StringBuilder> perCue = alongside(secondCues, upperCues);
            List<int[]> spans = paired(captionSpans(upperCues), perCue, upperCues);
            kept = new Loaded(upperCues, secondCues,
                    captionsOf(upperCues, spans), captionsFrom(perCue, upperCues, spans),
                    spans, upperLanguage, target);
        }
        if (!show(generation, kept)) return;

        Logger.printDebug(() -> "Showing the kept copies of " + videoId
                + ": the track list could not be fetched");
        if (BetterCaptionsOverlay.areCaptionsOn()) BetterCaptionsOverlay.tellTheAppCaptionsAreOn();
        BetterCaptionsOverlay.refreshNow();
    }

    /**
     * @return The track the video is spoken in.
     *
     * The automatic captions come first, because they are made from the audio and so
     * cannot be wrong about which language that is. YouTube's own answer, the track it
     * offers translations of, is about translation rather than about speech and is not
     * the same thing: a video spoken in Spanish that carries a written English track
     * names the English one, and taking that for the spoken language puts a translation
     * where the original belongs and asks for the wrong track underneath it.
     *
     * @param originalAudioLanguage The language of the original audio of a dubbed video,
     *                              or empty for one with a single audio track.
     */
    @Nullable
    static CaptionTracksRequest.Track sourceTrack(List<CaptionTracksRequest.Track> tracks,
                                                  int sourceTrackIndex,
                                                  String originalAudioLanguage) {
        // A dubbed video carries an automatic track for every dub, each made from its
        // own audio, so "made from the audio" no longer tells which is the original: the
        // first of them was taken, which put Arabic on top of an English video. The
        // original audio's own language says, where there is more than one audio track.
        if (!originalAudioLanguage.isEmpty()) {
            CaptionTracksRequest.Track written = null;
            for (CaptionTracksRequest.Track track : tracks) {
                if (track.isTranslation || track.baseUrl.isEmpty()) continue;
                if (!sameLanguage(track.languageCode, originalAudioLanguage)) continue;
                if (track.isAutoGenerated) return track;
                if (written == null) written = track;
            }
            if (written != null) return written;
        }

        for (CaptionTracksRequest.Track track : tracks) {
            if (track.isTranslation || track.baseUrl.isEmpty()) continue;
            if (track.isAutoGenerated) return track;
        }

        final int index = sourceTrackIndex;
        if (index >= 0 && index < tracks.size()) {
            CaptionTracksRequest.Track track = tracks.get(index);
            if (!track.isTranslation && !track.baseUrl.isEmpty()) return track;
        }

        for (CaptionTracksRequest.Track track : tracks) {
            if (!track.isTranslation && !track.baseUrl.isEmpty()) return track;
        }
        return null;
    }

    /**
     * @return The video's own track of {@code languageCode} for the line underneath, or
     *         null where it has none. A track its creator wrote comes first: the only
     *         automatic tracks in a language the video is not spoken in are the ones
     *         YouTube made from a dub of it, a transcript of a machine voice. An exact
     *         language beats the same language for another country.
     */
    @Nullable
    static CaptionTracksRequest.Track trackOfLanguage(
            List<CaptionTracksRequest.Track> tracks, String languageCode) {
        CaptionTracksRequest.Track best = null;
        int bestRank = Integer.MAX_VALUE;

        for (CaptionTracksRequest.Track track : tracks) {
            if (track.isTranslation || track.baseUrl.isEmpty()) continue;
            if (!sameLanguage(track.languageCode, languageCode)) continue;

            final boolean exact = Objects.equals(track.languageCode, languageCode);
            final int rank = (track.isAutoGenerated ? 2 : 0) + (exact ? 0 : 1);
            if (rank < bestRank) {
                best = track;
                bestRank = rank;
            }
        }
        return best;
    }

    private static boolean sameLanguage(String one, String other) {
        return primary(one).equals(primary(other));
    }

    /**
     * @return Whether two tracks say the same thing, cue for cue - the signature of a
     *         track that was handed over untranslated under a language code that was not
     *         its own.
     */
    private static boolean sameText(List<TimedTextRequest.Cue> one, List<TimedTextRequest.Cue> other) {
        if (one.size() != other.size()) return false;
        for (int i = 0; i < one.size(); i++) {
            if (!one.get(i).text.equals(other.get(i).text)) return false;
        }
        return true;
    }

    private static String primary(String languageCode) {
        final int dash = languageCode.indexOf('-');
        return dash < 0 ? languageCode : languageCode.substring(0, dash);
    }

    /**
     * What belongs on screen at one moment: both lines and the word marked in the upper
     * one, all read from one arrangement.
     *
     * One read of {@link #loaded} for the lot, not one each. A track arriving on the
     * background thread replaces the arrangement whole (see {@link Loaded}), and three
     * separate reads in one frame could straddle that - the sentence found in the new
     * arrangement and looked up in the old one's list, which either marks a word of a
     * different sentence or reaches past the end of a shorter list and throws, losing
     * the frame.
     */
    static final class At {
        static final At NOTHING = new At(null, null, null);

        /** The line on top, or null when nothing is being said. */
        @Nullable
        final String upper;
        /** The line underneath, or null when that track says nothing here. */
        @Nullable
        final String lower;
        /**
         * Where the word being said sits in {@link #upper}, or null when this track
         * does not say which word that is, or none of this sentence's words has begun.
         */
        @Nullable
        final int[] word;

        At(@Nullable String upper, @Nullable String lower, @Nullable int[] word) {
            this.upper = upper;
            this.lower = lower;
            this.word = word;
        }
    }

    /**
     * @return Everything that belongs on screen at {@code timeMs}.
     */
    static At at(long timeMs) {
        final Loaded snapshot = loaded;
        final int sentence = sentenceIndexIn(snapshot, timeMs);
        if (sentence < 0) return At.NOTHING;

        return new At(snapshot.upperSentences.get(sentence).text,
                lowerLineIn(snapshot, sentence),
                wordRangeIn(snapshot, sentence, timeMs));
    }

    /**
     * @return Which sentence is on screen right now, by its own cue's own times and
     *         nothing else.
     *
     *         Read at one time for every purpose. A quarter-second lead used to be
     *         applied here and not to the word lookup, so that a sentence appeared
     *         slightly before it was spoken; where the next sentence's cue began inside
     *         that lead of the current one's last word - 30ms of it on a real
     *         auto-generated track, whose cues run back to back - the sentence carrying
     *         that word was taken off the screen while the word was still being said,
     *         and it was never marked at all.
     */
    private static int sentenceIndexIn(Loaded snapshot, long timeMs) {
        return TimedTextRequest.indexAt(snapshot.upperSentences, timeMs);
    }

    /**
     * @return The line to show on top, or null when nothing is being said.
     */
    @Nullable
    static String upperLineAt(long timeMs) {
        return at(timeMs).upper;
    }

    /**
     * @return The character range of the word being said right now, in the coordinates
     *         of {@link #upperLineAt}'s own text - null when the cue at this moment has
     *         no word timing, or nothing has started yet.
     */
    @Nullable
    static int[] currentWordRangeInDisplayedLine(long timeMs) {
        return at(timeMs).word;
    }

    /**
     * @return The line to show underneath, or null when that track says nothing at this
     *         moment. It is the same sentence as the line above wherever both tracks say
     *         one.
     */
    @Nullable
    static String lowerLineAt(long timeMs) {
        return at(timeMs).lower;
    }

    /**
     * A raw cue's word ranges are in its own, un-joined text - the line on top may show
     * several cues joined into one sentence (see {@link #captionsOf}), so a word's range
     * only means anything once shifted by however much of the sentence came from the
     * cues before its own. That shift is worked out by replaying the exact same join
     * {@link #captionSpans} did, rather than by comparing cue text against the sentence
     * - a comparison finds the two equal only for a one-cue sentence, which a rolling
     * auto-generated track (the one kind of track that ever carries word timing) almost
     * never is.
     */
    @Nullable
    private static int[] wordRangeIn(Loaded snapshot, int sentence, long timeMs) {
        if (sentence >= snapshot.captionSpans.size()) return null;
        final int[] span = snapshot.captionSpans.get(sentence);

        final List<TimedTextRequest.Cue> cues = snapshot.upper;
        final int cueIndex = latestStartedIn(cues, span, timeMs);

        TimedTextRequest.Word word = TimedTextRequest.wordAt(cues.get(cueIndex), timeMs);
        if (word == null) return null;

        final int offset = cueOffsetInSpan(cues, span, cueIndex);
        return new int[]{offset + word.charStart, offset + word.charEnd};
    }

    /**
     * @return The cue of the displayed sentence whose words are being said: the last of
     *         its cues to have started by now, or its first while none has.
     *
     *         Picked by start alone, never by which cue is still running: an automatic
     *         track's cues overlap, and the speaker's pauses leave gaps where none runs
     *         at all. Asked for the cue running at such a moment, the track names none,
     *         or an earlier one that is still open, and the highlight would jump back to
     *         the last word of a cue said seconds before. The last cue to start holds
     *         its last word through the gap instead, until the next cue's first word.
     */
    static int latestStartedIn(List<TimedTextRequest.Cue> cues, int[] span, long timeMs) {
        int index = span[0];
        while (index < span[1] && cues.get(index + 1).startMs <= timeMs) index++;
        return index;
    }

    /**
     * One caption below for each caption above, so the two lines carry the same stretch
     * of the video and always change together.
     */
    @Nullable
    private static String lowerLineIn(Loaded snapshot, int sentence) {
        if (sentence >= snapshot.lowerSentences.size()) return null;

        final String text = snapshot.lowerSentences.get(sentence).text;
        return text.isEmpty() ? null : text;
    }

    /**
     * @return Where cue {@code cueIndex}'s own text starts in the sentence
     *         {@link #captionsOf} joins {@code span} into - the same running join
     *         {@link #captionsOf} itself does, stopped one cue short so its length is
     *         the answer, with {@link #append}'s own contraction-aware space rule
     *         applied once more to place the cue exactly where it would land.
     */
    static int cueOffsetInSpan(List<TimedTextRequest.Cue> cues, int[] span, int cueIndex) {
        // Asked once per drawn frame while a word-timed line is up, and the answer only
        // changes when the cue does, so the last one is kept rather than built again
        // every frame.
        Offset remembered = lastOffset;
        if (remembered != null && remembered.cues == cues
                && remembered.spanFrom == span[0] && remembered.cueIndex == cueIndex) {
            return remembered.offset;
        }

        final int offset = offsetOf(cues, span, cueIndex);
        lastOffset = new Offset(cues, span[0], cueIndex, offset);
        return offset;
    }

    /**
     * The last answer {@link #cueOffsetInSpan} gave, for the cue it was asked about.
     */
    private static final class Offset {
        final List<TimedTextRequest.Cue> cues;
        final int spanFrom;
        final int cueIndex;
        final int offset;

        Offset(List<TimedTextRequest.Cue> cues, int spanFrom, int cueIndex, int offset) {
            this.cues = cues;
            this.spanFrom = spanFrom;
            this.cueIndex = cueIndex;
            this.offset = offset;
        }
    }

    private static volatile Offset lastOffset;

    private static int offsetOf(List<TimedTextRequest.Cue> cues, int[] span, int cueIndex) {
        StringBuilder text = new StringBuilder();
        for (int index = span[0]; index < cueIndex; index++) {
            // captionsOf trims each cue's own text before folding it in - the same trim
            // has to happen here, or a cue with leading or trailing whitespace of its
            // own throws every word after it off by however much that whitespace was.
            append(text, cues.get(index).text.trim());
        }
        final String piece = cues.get(cueIndex).text.trim();
        if (!piece.isEmpty() && text.length() > 0 && !carriesOn(text, piece)) {
            return text.length() + 1;
        }
        return text.length();
    }

    /**
     * Cuts a track into the same captions as the line above, window by window.
     *
     * Both tracks are made from the same cues and carry their times, so a cue running
     * from one moment to another holds, in one track, what the cue of the same window
     * holds in the other. A translation drops a window here and there and moves those
     * words into its neighbour, which is why the windows are matched rather than
     * counted: matching them cue for cue leaves the two lines saying different parts of
     * the same sentence.
     *
     * @return One caption for each caption above, empty where the track says nothing
     *         over that stretch.
     */
    static List<StringBuilder> alongside(List<TimedTextRequest.Cue> cues,
                                                 List<TimedTextRequest.Cue> above) {
        List<StringBuilder> perCue = new ArrayList<>(above.size());
        for (int index = 0; index < above.size(); index++) perCue.add(new StringBuilder());

        Map<Long, Integer> byWindow = new HashMap<>();
        Map<Long, Integer> byStart = new HashMap<>();
        for (int index = above.size() - 1; index >= 0; index--) {
            final TimedTextRequest.Cue cue = above.get(index);
            byWindow.put(window(cue.startMs, cue.endMs), index);
            byStart.put(cue.startMs, index);
        }

        for (TimedTextRequest.Cue cue : cues) {
            final String piece = cue.text.trim();
            if (piece.isEmpty()) continue;

            Integer index = byWindow.get(window(cue.startMs, cue.endMs));
            if (index == null) index = byStart.get(cue.startMs);
            if (index == null) index = overlappingMost(cue, above);
            if (index < 0) continue;

            append(perCue.get(index), piece);
        }
        return perCue;
    }

    /**
     * @return The captions of the track below, one for each caption above.
     */
    static List<TimedTextRequest.Cue> captionsFrom(List<StringBuilder> perCue,
                                                           List<TimedTextRequest.Cue> above,
                                                           List<int[]> spans) {
        List<TimedTextRequest.Cue> captions = new ArrayList<>(spans.size());

        for (int[] span : spans) {
            final int from = Math.min(span[0], above.size() - 1);
            final int to = Math.min(span[1], above.size() - 1);
            if (from < 0 || to < from) continue;

            StringBuilder text = new StringBuilder();
            for (int index = from; index <= to; index++) append(text, perCue.get(index).toString());

            captions.add(new TimedTextRequest.Cue(
                    above.get(from).startMs, above.get(to).endMs, text.toString()));
        }
        return captions;
    }

    /**
     * Joins a caption the track below says nothing over to the one before it.
     *
     * A translation now and then puts the words of one window into its neighbour, which
     * leaves that caption with a line above and nothing below. Read together the two
     * captions are one stretch of speech, so they are shown as one rather than leaving
     * the second line blank for a moment.
     *
     * @return The spans to cut both tracks at.
     */
    static List<int[]> paired(List<int[]> spans, List<StringBuilder> perCue,
                              List<TimedTextRequest.Cue> above) {
        List<int[]> joined = new ArrayList<>(spans.size());

        for (int[] span : spans) {
            boolean saysSomething = false;
            for (int index = span[0]; index <= span[1] && index < perCue.size(); index++) {
                if (perCue.get(index).length() > 0) {
                    saysSomething = true;
                    break;
                }
            }

            if (!saysSomething && !joined.isEmpty() && roomToJoin(joined, span, perCue, above)) {
                joined.get(joined.size() - 1)[1] = span[1];
            } else {
                joined.add(new int[]{span[0], span[1]});
            }
        }
        return joined;
    }

    /**
     * @return Whether the caption before this one has room for it, so that joining a
     *         stretch the line below says nothing over does not make either line too
     *         long to read. A blank second line says nothing about how long the line
     *         above already is, and re-cutting the upper track at the joined spans joins
     *         its text across the same boundary, so both are measured.
     */
    static boolean roomToJoin(List<int[]> joined, int[] span,
                              List<StringBuilder> perCue, List<TimedTextRequest.Cue> above) {
        final int[] before = joined.get(joined.size() - 1);

        int lowerLength = 0;
        for (int index = before[0]; index <= span[1] && index < perCue.size(); index++) {
            lowerLength += perCue.get(index).length() + 1;
        }

        int upperLength = 0;
        for (int index = before[0]; index <= span[1] && index < above.size(); index++) {
            upperLength += above.get(index).text.trim().length() + 1;
        }

        return lowerLength <= LONGEST_CAPTION_CHARACTERS && upperLength <= LONGEST_CAPTION_CHARACTERS;
    }

    static long window(long startMs, long endMs) {
        return startMs * 1_000_000L + endMs;
    }

    /**
     * @return The cue above that the given one runs alongside for longest, or -1 where it
     *         runs alongside none.
     */
    static int overlappingMost(TimedTextRequest.Cue cue,
                                       List<TimedTextRequest.Cue> above) {
        long most = 0;
        int best = -1;

        for (int index = 0; index < above.size(); index++) {
            final TimedTextRequest.Cue candidate = above.get(index);
            if (candidate.startMs >= cue.endMs) break;

            final long overlap = Math.min(candidate.endMs, cue.endMs)
                    - Math.max(candidate.startMs, cue.startMs);
            if (overlap > most) {
                most = overlap;
                best = index;
            }
        }
        return best;
    }

    /**
     * Adds one piece of a caption to what is already there, with a space between them
     * unless the piece carries on the word before it: a track cut in the middle of a
     * contraction gives "I ca" and "n't find".
     */
    static void append(StringBuilder text, String piece) {
        if (piece.isEmpty()) return;
        if (text.length() > 0 && !carriesOn(text, piece)) text.append(' ');
        text.append(piece);
    }

    static boolean carriesOn(CharSequence text, String piece) {
        final char first = piece.charAt(0);
        if (first != '\'' && first != '\u2019' && first != 'n') return false;
        if (first == 'n' && !piece.startsWith("n't") && !piece.startsWith("n\u2019t")) return false;
        return Character.isLetter(text.charAt(text.length() - 1));
    }

    /**
     * How long a caption may run before it is closed whether or not anything ended it,
     * and how long a silence closes one.
     *
     * Some automatic tracks carry no full stops at all, and a caption that is never
     * closed swallows the whole video.
     */
    private static final long LONGEST_CAPTION_MILLISECONDS = 12_000;
    private static final long SILENCE_MILLISECONDS = 1500;

    /**
     * How much text one caption may carry.
     *
     * About what two lines hold on a phone held upright at the size captions are drawn.
     * More than this is either shrunk until it cannot be read or cut off, so a caption is
     * closed at the cue that fills it even where the sentence runs on.
     */
    private static final int LONGEST_CAPTION_CHARACTERS = 90;

    /**
     * The captions the lines show, which are the cues joined into sentences.
     *
     * A track is cut into cues to be read a line at a time, and a caption is joined until
     * one of them ends a sentence. Both tracks are cut at the same cues, since a
     * translation is made cue by cue from the track above and carries its timing: cutting
     * each by its own words instead left the two lines on different sentences wherever
     * they disagreed by a word.
     */
    static List<TimedTextRequest.Cue> captionsOf(List<TimedTextRequest.Cue> cues,
                                                         List<int[]> spans) {
        List<TimedTextRequest.Cue> captions = new ArrayList<>();

        for (int[] span : spans) {
            final int from = Math.min(span[0], cues.size() - 1);
            final int to = Math.min(span[1], cues.size() - 1);
            if (from < 0 || to < from) continue;

            StringBuilder text = new StringBuilder();
            for (int index = from; index <= to; index++) {
                append(text, cues.get(index).text.trim());
            }

            captions.add(new TimedTextRequest.Cue(
                    cues.get(from).startMs, cues.get(to).endMs, text.toString()));
        }
        return captions;
    }

    /**
     * @return Which cues make one caption each: consecutive cues up to the one that ends
     *         a sentence, or that has run long enough, or that is followed by a silence.
     */
    static List<int[]> captionSpans(List<TimedTextRequest.Cue> cues) {
        List<int[]> spans = new ArrayList<>();

        int from = 0;
        StringBuilder text = new StringBuilder();

        for (int index = 0; index < cues.size(); index++) {
            final TimedTextRequest.Cue cue = cues.get(index);
            if (text.length() > 0) text.append(' ');
            text.append(cue.text.trim());

            final boolean ended = endsASentence(text);
            final boolean full = text.length() > LONGEST_CAPTION_CHARACTERS;
            final boolean runLong =
                    cue.endMs - cues.get(from).startMs > LONGEST_CAPTION_MILLISECONDS;
            final boolean silenceAfter = index + 1 < cues.size()
                    && cues.get(index + 1).startMs - cue.endMs > SILENCE_MILLISECONDS;

            if (ended || full || runLong || silenceAfter || index == cues.size() - 1) {
                spans.add(new int[]{from, index});
                from = index + 1;
                text.setLength(0);
            }
        }
        return spans;
    }

    static boolean endsASentence(CharSequence text) {
        for (int index = text.length() - 1; index >= 0; index--) {
            final char character = text.charAt(index);
            if (Character.isWhitespace(character) || character == '"' || character == ')'
                    || character == ']' || character == '\u201d' || character == '\'') {
                continue;
            }
            return character == '.' || character == '?' || character == '!'
                    || character == '\u2026';
        }
        return false;
    }

    /**
     * @return Whether the spoken track has arrived. Until it has, YouTube's own captions
     *         are the only ones there are and hiding them would leave the video with
     *         none at all.
     */
    static boolean hasSpokenTrack() {
        return !loaded.upper.isEmpty();
    }

}
