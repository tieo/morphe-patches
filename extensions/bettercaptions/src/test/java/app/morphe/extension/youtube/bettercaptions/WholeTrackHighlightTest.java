package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Word;
import app.morphe.extension.youtube.bettercaptions.requests.TrackFixture;

/**
 * Every word of a whole real track, walked through the same lookups the overlay makes
 * while a video plays, so that a word the highlight never lands on is caught here rather
 * than by watching the screen and noticing one was missed.
 *
 * Reported as words being skipped now and then, including words long enough that no
 * amount of lag could explain never seeing them.
 */
public class WholeTrackHighlightTest {

    private static final String TRACK = "zAVI2Ize1Wg.en.asr.track";

    /**
     * How often the track is sampled. Finer than any gap between two words in a real
     * track, so a word missed here is one the lookup never returns at all rather than
     * one that fell between two samples.
     */
    private static final long STEP_MILLISECONDS = 10;

    /**
     * How long a word has to be marked to count as shown, and so also how long its own
     * moment has to last for never seeing it to be a fault rather than a word the track
     * itself gives no time to. A word marked for one sample and gone again is not
     * something a viewer can see: measured on the device, "fresh" was left 30ms of its
     * own 280ms by the sentence switching early and nothing of it reached the screen,
     * yet a test asking only whether the word was ever returned called that a pass.
     */
    private static final long LONG_ENOUGH_TO_SEE_MILLISECONDS = 100;

    @Test
    public void everyWordThatLastsLongEnoughIsHighlightedAtSomePoint() {
        List<Cue> cues = TrackFixture.cuesOf(TRACK);
        CaptionLines.showTheseCues(cues, "en");
        sweep(cues);
    }

    @Test
    public void everyWordIsStillHighlightedWithASecondLineUnderIt() {
        // A second line re-cuts both tracks at the places paired() settles on, which are
        // not the upper track's own, and the highlight's place in a sentence is read off
        // those very spans.
        List<Cue> cues = TrackFixture.cuesOf(TRACK);
        CaptionLines.showTheseCues(cues, translated(cues), "en", "de");
        sweep(cues);
    }

    /**
     * A stand-in for a translated track: the same windows, saying something else in each
     * of them, which is all the pairing of the two tracks reads.
     */
    private static List<Cue> translated(List<Cue> cues) {
        List<Cue> below = new ArrayList<>(cues.size());
        for (Cue cue : cues) {
            below.add(new Cue(cue.startMs, cue.endMs, "uebersetzt: " + cue.text));
        }
        return below;
    }

    private static void sweep(List<Cue> cues) {

        final long until = cues.get(cues.size() - 1).endMs;
        Set<String> seen = new HashSet<>();
        List<String> faults = new ArrayList<>();

        Map<String, Long> heldFor = new HashMap<>();
        for (long time = 0; time <= until; time += STEP_MILLISECONDS) {
            final String line = CaptionLines.upperLineAt(time);
            int[] range = CaptionLines.currentWordRangeInDisplayedLine(time);
            if (line == null || range == null) continue;

            if (range[0] < 0 || range[1] > line.length() || range[0] >= range[1]) {
                faults.add(time + "ms: highlight " + range[0] + ".." + range[1]
                        + " is outside the line of " + line.length() + ": " + line);
                continue;
            }
            final String place = line + "\u0000" + range[0] + ".." + range[1];
            heldFor.merge(place, STEP_MILLISECONDS, Long::sum);
        }
        for (Map.Entry<String, Long> held : heldFor.entrySet()) {
            if (held.getValue() >= LONG_ENOUGH_TO_SEE_MILLISECONDS) seen.add(held.getKey());
        }

        List<int[]> spans = CaptionLines.captionSpans(cues);
        List<Cue> sentences = CaptionLines.captionsOf(cues, spans);
        List<String> missed = new ArrayList<>();
        int checked = 0;

        for (int cueIndex = 0; cueIndex < cues.size(); cueIndex++) {
            final Cue cue = cues.get(cueIndex);
            for (int wordIndex = 0; wordIndex < cue.words.size(); wordIndex++) {
                final Word word = cue.words.get(wordIndex);
                // A word lasts until the next one starts: the one in its own cue, or,
                // for the last word of a cue, the first word of the cue after it - an
                // automatic track's cues overlap, and the later cue is the one being
                // said as soon as it starts.
                long ends = wordIndex + 1 < cue.words.size()
                        ? cue.words.get(wordIndex + 1).startMs
                        : cue.endMs;
                if (cueIndex + 1 < cues.size()) {
                    ends = Math.min(ends, cues.get(cueIndex + 1).startMs);
                }
                if (ends - word.startMs < LONG_ENOUGH_TO_SEE_MILLISECONDS) continue;

                checked++;
                final String said = cue.text.substring(word.charStart, word.charEnd).trim();

                // The very place this word occupies in the sentence it is shown in, so
                // that a word seen somewhere else in the track does not stand in for it.
                final int spanIndex = spanHolding(spans, cueIndex);
                final int offset = CaptionLines.cueOffsetInSpan(cues, spans.get(spanIndex), cueIndex);
                final String sentence = sentences.get(spanIndex).text;
                final String place = sentence + "\u0000"
                        + (offset + word.charStart) + ".." + (offset + word.charEnd);

                if (!seen.contains(place)) {
                    missed.add(word.startMs + "ms (" + (ends - word.startMs) + "ms long,"
                            + " marked for " + heldFor.getOrDefault(place, 0L) + "ms): " + said);
                }
            }
        }

        assertTrue("checked " + checked + " words, " + missed.size() + " never highlighted,"
                + " " + faults.size() + " highlights outside their line:\n"
                + String.join("\n", missed.subList(0, Math.min(missed.size(), 20)))
                + (faults.isEmpty() ? "" : "\n" + String.join("\n", faults.subList(0, Math.min(faults.size(), 10)))),
                missed.isEmpty() && faults.isEmpty());
    }

    private static int spanHolding(List<int[]> spans, int cueIndex) {
        for (int index = 0; index < spans.size(); index++) {
            final int[] span = spans.get(index);
            if (cueIndex >= span[0] && cueIndex <= span[1]) return index;
        }
        throw new IllegalStateException("no span holds cue " + cueIndex);
    }
}
