package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TrackFixture;

/**
 * While one sentence stays on screen, the highlight only ever moves forward through it.
 *
 * Reported on a Spanish video: after "la ciudad entonces" the highlight jumped back to
 * the "la" of "en la otra punta" and then on to the second "entonces". The track's cues
 * overlap, and the speaker's pause after the first "entonces" left a gap where none of
 * them was running; the lookup for the running cue then fell back to the sentence's first
 * cue, whose last word is that earlier "la".
 */
public class HighlightNeverWalksBackTest {

    private static final long STEP_MILLISECONDS = 10;

    @Test
    public void theHighlightOnlyMovesForwardWithinASentence() {
        for (String track : new String[]{"gyUQXGp-epE.es.asr.track", "zAVI2Ize1Wg.en.asr.track"}) {
            List<Cue> cues = TrackFixture.cuesOf(track);
            CaptionLines.showTheseCues(cues, "es");

            final long until = cues.get(cues.size() - 1).endMs;
            List<String> faults = new ArrayList<>();
            String sentence = null;
            int[] last = null;

            for (long time = 0; time <= until; time += STEP_MILLISECONDS) {
                final String shown = CaptionLines.upperLineAt(time);
                final int[] word = CaptionLines.currentWordRangeInDisplayedLine(time);
                if (shown == null || !shown.equals(sentence)) {
                    sentence = shown;
                    last = word;
                    continue;
                }
                if (word == null) continue;
                if (last != null && word[0] < last[0]) {
                    faults.add(time + "ms: \"" + shown.substring(last[0], last[1]).trim()
                            + "\" back to \"" + shown.substring(word[0], word[1]).trim()
                            + "\" in \"" + shown + "\"");
                }
                last = word;
            }

            assertTrue(track + ": the highlight walked back " + faults.size() + " times, first: "
                    + (faults.isEmpty() ? "" : faults.get(0)), faults.isEmpty());
        }
    }
}
