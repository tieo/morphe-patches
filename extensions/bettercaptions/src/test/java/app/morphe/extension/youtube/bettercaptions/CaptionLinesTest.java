package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest;
import app.morphe.extension.youtube.bettercaptions.requests.TrackFixture;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Word;

/**
 * Exercises the caption pairing and cutting rules against synthetic cues, the same way
 * every real bug in this file was actually found: by feeding it cues and reading what it
 * produces, not by rebuilding the patch and reading a screenshot.
 *
 * Every case here reproduces a bug that once shipped, with the measurement that caught it
 * kept in the comment above it.
 */
public class CaptionLinesTest {

    private static Cue cue(long startMs, long endMs, String text) {
        return new Cue(startMs, endMs, text);
    }

    // ---- captionSpans: which cues make one caption -------------------------------

    @Test
    public void aFullStopClosesTheCaption() {
        List<Cue> cues = List.of(
                cue(0, 1000, "Hallo."),
                cue(1000, 2000, "Wie geht's?"));

        List<int[]> spans = CaptionLines.captionSpans(cues);

        assertEquals(2, spans.size());
        assertEquals(0, spans.get(0)[0]);
        assertEquals(0, spans.get(0)[1]);
        assertEquals(1, spans.get(1)[0]);
        assertEquals(1, spans.get(1)[1]);
    }

    @Test
    public void aQuoteOrBracketAfterThePunctuationStillCounts() {
        assertTrue(CaptionLines.endsASentence("she said \"hi.\""));
        assertTrue(CaptionLines.endsASentence("really…"));
        assertFalse(CaptionLines.endsASentence("no stop here"));
        // A closing bracket alone is not a terminator: nothing before it is one either,
        // so the sentence has not actually ended.
        assertFalse(CaptionLines.endsASentence("(it works)"));
        assertFalse(CaptionLines.endsASentence(""));
    }

    /**
     * A track with no punctuation at all used to swallow the whole video into one
     * caption. Measured on a real video: a 7 s cap gave 208 captions on one track and
     * 215 on the other, so the cap is measured in time, not in cue count.
     *
     * The cap is checked after each cue is folded in, so a span closes at the first cue
     * that pushes it over 12 s rather than never reaching 12 s at all: its length can run
     * up to 12 s plus that one closing cue's own length, never further.
     */
    @Test
    public void aRunOnTrackIsClosedAfterTwelveSeconds() {
        final long cueDurationMs = 1000;
        List<Cue> cues = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            cues.add(cue(i * cueDurationMs, i * cueDurationMs + cueDurationMs, "word" + i));
        }

        List<int[]> spans = CaptionLines.captionSpans(cues);

        for (int[] span : spans) {
            long spanLength = cues.get(span[1]).endMs - cues.get(span[0]).startMs;
            assertTrue("a span ran " + spanLength + "ms, over the 12s-plus-one-cue bound",
                    spanLength <= 12_000 + cueDurationMs);
        }
        // 20 cues of 1 s each cross the 12 s cap on the 13th cue (index 12), so the
        // track is cut into two spans, not left as one that swallows the lot.
        assertEquals(2, spans.size());
    }

    @Test
    public void aSilenceOverOneAndAHalfSecondsClosesTheCaption() {
        List<Cue> cues = List.of(
                cue(0, 1000, "before the gap"),
                cue(3000, 4000, "after the gap"));

        List<int[]> spans = CaptionLines.captionSpans(cues);

        assertEquals(2, spans.size());
    }

    /**
     * A caption that had to hold more than a screenful was shrunk until it could not be
     * read, or cut off outright, in fullscreen. Closed at 90 characters instead — again
     * checked after folding a cue in, so the closing caption can run up to 90 plus that
     * cue's own length, the same shape as the 12 s cap above.
     */
    @Test
    public void aCaptionIsClosedOnceItFillsTwoLines() {
        // "a fairly long word here" is 23 characters; four of them joined with spaces is
        // 95, the first total over 90, so the span closes there.
        List<Cue> cues = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            cues.add(cue(i * 1000L, i * 1000L + 1000, "a fairly long word here"));
        }

        List<int[]> spans = CaptionLines.captionSpans(cues);
        List<Cue> captions = CaptionLines.captionsOf(cues, spans);

        assertEquals(3, captions.size());
        assertEquals(95, captions.get(0).text.length());
        assertEquals(95, captions.get(1).text.length());
        // The last span is forced closed by running out of cues, not by the cap, and is
        // shorter for it.
        assertEquals(47, captions.get(2).text.length());
        for (Cue caption : captions) {
            assertTrue("a caption held " + caption.text.length() + " characters, over 90 plus one cue",
                    caption.text.length() <= 90 + 23);
        }
    }

    // ---- captionsOf: joining the cues of one span into readable text -------------

    @Test
    public void captionsOfJoinsWordsWithASpaceAndDropsEmptyCues() {
        List<Cue> cues = List.of(
                cue(0, 500, "hallo"),
                cue(500, 1000, ""),
                cue(1000, 1500, "welt."));

        List<Cue> captions = CaptionLines.captionsOf(cues, List.of(new int[]{0, 2}));

        assertEquals(1, captions.size());
        assertEquals("hallo welt.", captions.get(0).text);
        assertEquals(0, captions.get(0).startMs);
        assertEquals(1500, captions.get(0).endMs);
    }

    // ---- alongside / paired: pairing the second line by cue window, not by count -

    /**
     * The bug that started this whole test file: matching the two tracks cue-by-cue
     * left 28 of 141 English captions never shown at all, and the rest a caption
     * behind the German. Measured against a real 313/297-cue video (TiHikPlDXr8).
     */
    @Test
    public void everyWordOfTheLowerTrackEndsUpSomewhereAndNoneTwice() {
        // Two windows of the upper track; the lower track splits its translation of the
        // second window into two cues, which is exactly the "313 vs 297" shape that
        // broke cue-for-cue matching.
        List<Cue> upper = List.of(
                cue(0, 1000, "eins"),
                cue(1000, 3000, "zwei drei"));
        List<Cue> lower = List.of(
                cue(0, 1000, "one"),
                cue(1000, 2000, "two"),
                cue(2000, 3000, "three"));

        List<StringBuilder> perCue = CaptionLines.alongside(lower, upper);
        List<int[]> spans = CaptionLines.paired(CaptionLines.captionSpans(upper), perCue, upper);
        List<Cue> lowerSentences = CaptionLines.captionsFrom(perCue, upper, spans);

        String allShown = lowerSentences.stream().map(c -> c.text)
                .reduce("", (a, b) -> (a.isEmpty() ? "" : a + " ") + b).trim();
        assertEquals("one two three", allShown);
    }

    /**
     * Where the lower track's windows do not line up with the upper track's at all
     * (different starting offsets, as a translation sometimes drifts by a cue), a cue
     * still goes to the caption it actually overlaps, not to whichever one shares its
     * position in the list.
     */
    @Test
    public void aLowerCueGoesToTheCaptionItOverlapsNotToTheOneAtTheSameIndex() {
        List<Cue> upper = List.of(
                cue(0, 2000, "erste Zeile"),
                cue(2000, 4000, "zweite Zeile"));
        // Same count as upper (2), but the second lower cue's window sits mostly over
        // the FIRST upper caption. Index-for-index pairing would put it on the second.
        List<Cue> lower = List.of(
                cue(0, 500, "first"),
                cue(500, 1900, "line"));

        List<StringBuilder> perCue = CaptionLines.alongside(lower, upper);

        assertTrue("both lower cues belong to the first upper caption",
                perCue.get(0).toString().contains("first")
                        && perCue.get(0).toString().contains("line"));
        assertEquals("", perCue.get(1).toString());
    }

    /**
     * A caption the lower track said nothing over used to leave the second line blank
     * for a moment. On one measured video that was 8 of 127 captions; joined to the one
     * before it instead, so both lines always say something.
     */
    @Test
    public void aCaptionWithNoLowerWordsIsJoinedToThePreviousOne() {
        List<Cue> upper = List.of(
                cue(0, 1000, "[Musik]"),
                cue(1000, 2000, "hallo welt."));
        List<Cue> lower = List.of(
                cue(1000, 2000, "hello world."));

        List<int[]> initialSpans = CaptionLines.captionSpans(upper);
        List<StringBuilder> perCue = CaptionLines.alongside(lower, upper);
        List<int[]> spans = CaptionLines.paired(initialSpans, perCue, upper);
        List<Cue> upperSentences = CaptionLines.captionsOf(upper, spans);
        List<Cue> lowerSentences = CaptionLines.captionsFrom(perCue, upper, spans);

        assertEquals(1, spans.size());
        assertEquals("[Musik] hallo welt.", upperSentences.get(0).text);
        assertEquals("hello world.", lowerSentences.get(0).text);
    }

    /**
     * Joining is only worth it while the merged caption still fits two lines. The line
     * below having room is not enough by itself: re-cutting the line above at the same
     * joined boundary joins ITS text too, and two long captions joined by a blank
     * translation between them can just as easily overflow the line above instead.
     */
    @Test
    public void joiningStopsOnceEitherLineWouldGetTooLong() {
        // Each 61-character upper caption is well under the 90-character cap on its
        // own; joined together they are 123, over it. The period closes the first as
        // its own span; running out of cues closes the second.
        String long1 = "x".repeat(60) + ".";
        String long2 = "y".repeat(60);
        List<Cue> upper = List.of(
                cue(0, 1000, long1),
                cue(2000, 3000, long2));
        // Only covers the first caption's window, so the second has nothing below it
        // and is the one being considered for joining.
        List<Cue> lower = List.of(
                cue(0, 1000, "translation"));

        List<int[]> initialSpans = CaptionLines.captionSpans(upper);
        List<StringBuilder> perCue = CaptionLines.alongside(lower, upper);
        List<int[]> spans = CaptionLines.paired(initialSpans, perCue, upper);

        assertEquals("the blank second caption was not joined, it stayed its own caption "
                        + "because the line ABOVE would have overflowed",
                2, spans.size());
    }

    /**
     * The same shape, but short enough that both lines have room: joining is expected.
     */
    @Test
    public void joiningStillHappensWhenBothLinesHaveRoom() {
        List<Cue> upper = List.of(
                cue(0, 1000, "kurzer Satz eins."),
                cue(2000, 3000, "Satz zwei"));
        List<Cue> lower = List.of(
                cue(0, 1000, "short sentence one."));

        List<int[]> initialSpans = CaptionLines.captionSpans(upper);
        List<StringBuilder> perCue = CaptionLines.alongside(lower, upper);
        List<int[]> spans = CaptionLines.paired(initialSpans, perCue, upper);

        assertEquals(1, spans.size());
    }

    /**
     * A track cut in the middle of a contraction produced "I ca" and "n't find" as
     * separate cues; joined back into "I can't find" rather than "I ca n't find".
     */
    @Test
    public void aContractionSplitAcrossTwoCuesIsJoinedWithoutASpace() {
        StringBuilder text = new StringBuilder();
        CaptionLines.append(text, "I ca");
        CaptionLines.append(text, "n't find");

        assertEquals("I can't find", text.toString());
    }

    @Test
    public void anOrdinaryWordBoundaryStillGetsASpace() {
        StringBuilder text = new StringBuilder();
        CaptionLines.append(text, "hello");
        CaptionLines.append(text, "world");

        assertEquals("hello world", text.toString());
    }

    // ---- cueOffsetInSpan: where a joined cue's word ranges land in the sentence ----

    /**
     * A rolling auto-generated track's cues run only a few seconds each, so almost
     * every sentence {@link CaptionLines#captionsOf} shows joins several of them - the
     * one real reason word timing needs shifting at all rather than being usable as-is.
     */
    @Test
    public void aCueInTheMiddleOfASpanIsOffsetByEveryCueBeforeItPlusASpaceEach() {
        List<Cue> cues = List.of(
                cue(0, 1000, "Stop trying"),
                cue(1000, 2000, "to conjugate"),
                cue(2000, 3000, "every verb."));
        int[] span = {0, 2};

        assertEquals(0, CaptionLines.cueOffsetInSpan(cues, span, 0));
        // "Stop trying" (11) + a space.
        assertEquals(12, CaptionLines.cueOffsetInSpan(cues, span, 1));
        // + "to conjugate" (12) + a space.
        assertEquals(25, CaptionLines.cueOffsetInSpan(cues, span, 2));

        // Matches what captionsOf actually produces for the same span.
        Cue joined = CaptionLines.captionsOf(cues, List.of(span)).get(0);
        assertEquals("Stop trying to conjugate every verb.", joined.text);
        assertEquals(25, joined.text.indexOf("every verb."));
    }

    /**
     * The same contraction case {@link #aContractionSplitAcrossTwoCuesIsJoinedWithoutASpace}
     * covers for the text itself, here for the offset a word range would be shifted by -
     * the two must agree, or a highlighted word would land one character short of where
     * {@code append} actually put it.
     */
    @Test
    public void aCueContinuingAContractionIsOffsetWithNoSpace() {
        List<Cue> cues = List.of(cue(0, 1000, "I ca"), cue(1000, 2000, "n't find it."));
        int[] span = {0, 1};

        assertEquals(4, CaptionLines.cueOffsetInSpan(cues, span, 1));

        Cue joined = CaptionLines.captionsOf(cues, List.of(span)).get(0);
        assertEquals("I can't find it.", joined.text);
        assertEquals(4, joined.text.indexOf("n't find it."));
    }

    @Test
    public void theFirstCueOfASpanHasNoOffset() {
        List<Cue> cues = List.of(cue(0, 1000, "Hello there."));

        assertEquals(0, CaptionLines.cueOffsetInSpan(cues, new int[]{0, 0}, 0));
    }

    /**
     * captionsOf trims each cue's own text before folding it in ({@link #append} is
     * given {@code cue.text.trim()}, never the raw text). cueOffsetInSpan has to trim
     * the same way, or a cue carrying whitespace of its own throws the offset of every
     * word after it off by however much that whitespace was - the two would then no
     * longer agree on where the same cue starts in the joined sentence.
     */
    @Test
    public void aCueWithItsOwnWhitespaceIsOffsetAsIfTrimmed() {
        List<Cue> cues = List.of(cue(0, 1000, "Hello  "), cue(1000, 2000, "there."));
        int[] span = {0, 1};

        // "Hello" (5, trimmed) + a space.
        assertEquals(6, CaptionLines.cueOffsetInSpan(cues, span, 1));

        Cue joined = CaptionLines.captionsOf(cues, List.of(span)).get(0);
        assertEquals("Hello there.", joined.text);
        assertEquals(6, joined.text.indexOf("there."));
    }

    // ---- currentWordRangeInDisplayedLine: the word is looked for in the sentence shown

    /**
     * Real events from a real video, where a sentence's own last word "fresh" starts at
     * 26320ms and the next sentence's own cue starts at 26600ms. Reading the sentence a
     * quarter of a second ahead of the word, as this once did, took that sentence off
     * the screen at 26350ms: "fresh" had 30ms of its own 280ms, which on the device was
     * never drawn at all, and the word lookup - held to the sentence now on screen - had
     * nothing to mark in it either, so the highlight went blank until the next
     * sentence's own first word began.
     */
    @Test
    public void aSentenceHoldsUntilItsOwnLastWordHasBeenSaid() {
        CaptionLines.showTheseCues(TrackFixture.cuesOf("zAVI2Ize1Wg.en.asr.track"), "en");

        final String sentence = CaptionLines.upperLineAt(26350);
        assertTrue("the sentence carrying \"fresh\" was taken off while it was being said:"
                        + " " + sentence,
                sentence != null && sentence.endsWith("fresh"));

        int[] range = CaptionLines.currentWordRangeInDisplayedLine(26350);
        assertTrue("\"fresh\" was not marked while it was being said", range != null);
        // Includes its own leading space, same as every word's raw range does (see
        // setHighlight's own leading-space skip, applied only when actually painting).
        assertEquals(" fresh", sentence.substring(range[0], range[1]));

        // Held for the whole of the word's own moment, not a flash of it: the next
        // sentence's cue is what takes it off, and not a millisecond earlier.
        assertEquals(sentence, CaptionLines.upperLineAt(26599));
        assertTrue(CaptionLines.upperLineAt(26600).startsWith("perspective"));
    }

    /**
     * Between two cues of the same sentence an automatic track can leave a gap, and in
     * it no cue is current at all. The mark stays on the last word said rather than
     * being read off whatever cue happens to sit at the edge of the sentence's span.
     */
    @Test
    public void aGapBetweenTwoCuesKeepsTheMarkOnTheLastWordSaid() {
        List<Cue> cues = List.of(
                new Cue(0, 1000, "Hello there", List.of(
                        new Word(0, 0, 5), new Word(600, 6, 11))),
                new Cue(2000, 3000, "friend", List.of(new Word(2000, 0, 6))));
        CaptionLines.showTheseCues(cues, "en");

        final String sentence = CaptionLines.upperLineAt(1500);
        assertTrue("nothing was on screen in the gap between the two cues", sentence != null);

        int[] range = CaptionLines.currentWordRangeInDisplayedLine(1500);
        assertTrue("nothing was marked in the gap between the two cues", range != null);
        assertEquals("there", sentence.substring(range[0], range[1]));
    }
}
