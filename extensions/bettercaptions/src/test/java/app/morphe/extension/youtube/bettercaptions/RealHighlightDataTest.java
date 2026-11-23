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
 * The word-highlight pipeline (currentWordRangeInDisplayedLine, by way of
 * cueOffsetInSpan) against a real German auto-generated track, not a hand-picked
 * minimal case - three consecutive raw cues from
 * {@code /api/timedtext?v=j1mvvs9Im-8&kind=asr&lang=de&fmt=json3} (fetched 2026-09-03),
 * joined by {@link CaptionLines#captionSpans} into the one sentence they actually
 * display as. Word char offsets on each cue are {@code cueFrom}'s own output for these
 * segs, computed by hand the same way it would (no leading space on any cue's first
 * segment here, so no leadingTrimmed shift applies).
 *
 * Written after a live run on the emulator showed no word ever highlighted across
 * several seconds of this exact video - this reproduces the same lookup against the
 * same real data offline, where it turned out to already return the right range for
 * every word tried, in the cue it starts in and the two after it (exercising
 * {@code cueOffsetInSpan}'s non-zero-offset path, not just the trivial first-cue case).
 * Kept as a regression test now that it is written, not as a bug reproduction.
 */
public class RealHighlightDataTest {

    private static final List<Cue> CUES = List.of(
            new Cue(120, 4040, "Hetzner, wer den Namen nicht kennt, das", List.of(
                    new Word(120, 0, 8),      // "Hetzner,"
                    new Word(680, 8, 12),     // " wer"
                    new Word(840, 12, 16),    // " den"
                    new Word(1000, 16, 22),   // " Namen"
                    new Word(1199, 22, 28),   // " nicht"
                    new Word(1400, 28, 35),   // " kennt,"
                    new Word(1880, 35, 39))), // " das"
            new Cue(2040, 6319, "ist ein deutscher Hostinganbieter aus", List.of(
                    new Word(2040, 0, 3),
                    new Word(2200, 3, 7),
                    new Word(2320, 7, 17),
                    new Word(2679, 17, 34),
                    new Word(3800, 34, 38))),
            new Cue(4040, 11109, "Gunsenhausen in Bayern. Sehr beliebt bei", List.of(
                    new Word(4040, 0, 12),
                    new Word(4799, 12, 15),
                    new Word(4960, 15, 23),
                    new Word(5560, 23, 28),
                    new Word(5759, 28, 36),
                    new Word(6120, 36, 40))));

    @Test
    public void theThreeCuesJoinIntoOneDisplayedSentence() {
        List<int[]> spans = CaptionLines.captionSpans(CUES);
        List<Cue> displayed = CaptionLines.captionsOf(CUES, spans);

        assertEquals(1, spans.size());
        assertEquals("Hetzner, wer den Namen nicht kennt, das ist ein deutscher "
                + "Hostinganbieter aus Gunsenhausen in Bayern. Sehr beliebt bei",
                displayed.get(0).text);
    }

    @Test
    public void aWordInTheFirstCueHighlightsAtOffsetZero() {
        assertHighlighted(700, " wer");
    }

    @Test
    public void aWordInTheSecondCueShiftsByTheFirstCuesLength() {
        assertHighlighted(2350, " deutscher");
    }

    @Test
    public void aWordInTheThirdCueShiftsByBothCuesBeforeIt() {
        assertHighlighted(4970, " Bayern.");
    }

    private static void assertHighlighted(long timeMs, String expectedWord) {
        final int cueIndex = TimedTextRequest.indexAt(CUES, timeMs);
        assertTrue("no cue covers " + timeMs + "ms", cueIndex >= 0);

        Word word = TimedTextRequest.wordAt(CUES.get(cueIndex), timeMs);
        assertNotNull("wordAt returned null for a real ASR event at " + timeMs + "ms", word);

        List<int[]> spans = CaptionLines.captionSpans(CUES);
        int[] span = spans.get(0); // the one sentence all three cues join into
        List<Cue> displayed = CaptionLines.captionsOf(CUES, spans);

        final int offset = CaptionLines.cueOffsetInSpan(CUES, span, cueIndex);
        final String displayedText = displayed.get(0).text;
        final String actual = displayedText.substring(offset + word.charStart, offset + word.charEnd);

        assertEquals(expectedWord, actual);
    }
}
