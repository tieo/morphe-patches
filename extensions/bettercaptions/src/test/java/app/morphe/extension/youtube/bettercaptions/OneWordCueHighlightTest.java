package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Word;

/**
 * A cue holding a single word, followed through the whole highlight lookup rather than
 * only through the row it is built from.
 *
 * Real consecutive cues of the auto-generated English track of zAVI2Ize1Wg around 1:21
 * (fetched 2026-09-14), where "all-expense-paid" is a cue of its own because the
 * hyphenated word arrives as the row's one and only seg. Reported as that word never
 * being highlighted: the row was read as a written track's row, lost its word timing,
 * and left the sentence with nothing marked for the seconds it was the one being said.
 */
public class OneWordCueHighlightTest {

    private static final List<Cue> CUES = List.of(
            new Cue(83400, 86600, "Ken Paxton is the one who took an", List.of(
                    new Word(83400, 0, 3),     // "Ken"
                    new Word(83560, 3, 10),    // " Paxton"
                    new Word(83960, 10, 13),   // " is"
                    new Word(84080, 13, 17),   // " the"
                    new Word(84160, 17, 21),   // " one"
                    new Word(84400, 21, 25),   // " who"
                    new Word(84560, 25, 30),   // " took"
                    new Word(84760, 30, 33))), // " an"
            new Cue(85000, 88880, "all-expense-paid", List.of(
                    new Word(85000, 0, 16))),
            new Cue(86600, 90440, "trip to China to visit with officials in", List.of(
                    new Word(86600, 0, 4),
                    new Word(86920, 4, 7),
                    new Word(87040, 7, 13),
                    new Word(87400, 13, 16),
                    new Word(87560, 16, 22),
                    new Word(87880, 22, 27),
                    new Word(88000, 27, 37),
                    new Word(88720, 37, 40))));

    @Test
    public void theOneWordCueIsHighlightedWhileItIsTheOneBeingSaid() {
        assertHighlighted(85200, "all-expense-paid");
        assertHighlighted(86000, "all-expense-paid");
    }

    @Test
    public void theCuesAroundItAreStillHighlightedWordByWord() {
        assertHighlighted(84000, " is");
        assertHighlighted(87100, " China");
    }

    private static void assertHighlighted(long timeMs, String expectedWord) {
        final int cueIndex = TimedTextRequest.indexAt(CUES, timeMs);
        assertTrue("no cue covers " + timeMs + "ms", cueIndex >= 0);

        Word word = TimedTextRequest.wordAt(CUES.get(cueIndex), timeMs);
        assertNotNull("nothing highlighted at " + timeMs + "ms", word);

        List<int[]> spans = CaptionLines.captionSpans(CUES);
        int[] span = spans.get(0); // the one sentence all three cues join into
        final int offset = CaptionLines.cueOffsetInSpan(CUES, span, cueIndex);
        final String displayed = CaptionLines.captionsOf(CUES, spans).get(0).text;

        assertEquals(expectedWord, displayed.substring(offset + word.charStart, offset + word.charEnd));
    }
}
