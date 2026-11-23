package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Segment;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Word;

/**
 * Word-level timing, which only a machine-generated track's json3 response carries: each
 * word is its own {@code seg}, with a {@code tOffsetMs} of when it starts relative to the
 * row's own {@code tStartMs}. A written track hands the whole row over as a single seg
 * with no offset of its own, which is not word timing and must not be read as any -
 * highlighting "the whole sentence" for its entire duration is indistinguishable from no
 * highlight at all, so it is worth telling apart from real per-word data up front rather
 * than papering over the difference later.
 *
 * {@link TimedTextRequest#cueFrom} is the pure worker behind {@code parse(JSONObject)};
 * exercised directly here rather than through actual JSON, since the org.json this
 * project builds against in a plain JVM unit test is Android's own stub, which throws on
 * every real method call rather than parsing anything.
 */
public class WordTimingTest {

    private static Segment seg(String text) {
        return new Segment(text, 0);
    }

    private static Segment seg(String text, long tOffsetMs) {
        return new Segment(text, tOffsetMs);
    }

    /**
     * A row of a machine-generated track, which times the words inside its rows.
     */
    private static Cue timedRow(long start, long end, List<Segment> pieces) {
        return TimedTextRequest.cueFrom(start, end, pieces, true);
    }

    /**
     * A row of a written track, which times nothing below the row itself.
     */
    private static Cue writtenRow(long start, long end, List<Segment> pieces) {
        return TimedTextRequest.cueFrom(start, end, pieces, false);
    }

    @Test
    public void aRowOfAWrittenTrackHasNoWordTiming() {
        Cue cue = writtenRow(1000, 3000, List.of(seg("a whole sentence at once")));

        assertTrue(cue.words.isEmpty());
    }

    @Test
    public void aRowOfOneWordOnATimedTrackKeepsItsTiming() {
        // Real rows around 1:21 of zAVI2Ize1Wg, whose auto-generated English track sends
        // "all-expense-paid" as a row holding a single piece, because the hyphenated
        // word is one word. Read on its own that row looks exactly like a written
        // track's, and it then showed for its four seconds with nothing highlighted.
        List<TimedTextRequest.Row> rows = List.of(
                new TimedTextRequest.Row(83400, 86600, List.of(
                        seg("Ken"), seg(" Paxton", 160), seg(" took", 1160), seg(" an", 1360))),
                new TimedTextRequest.Row(85000, 88880, List.of(seg("all-expense-paid"))),
                new TimedTextRequest.Row(86600, 90440, List.of(
                        seg("trip"), seg(" to", 320), seg(" China", 440))));

        assertTrue(TimedTextRequest.timesItsWords(rows));

        Cue cue = timedRow(85000, 88880, rows.get(1).pieces);

        assertEquals("all-expense-paid", cue.text);
        assertEquals(1, cue.words.size());
        assertEquals(85000, cue.words.get(0).startMs);
        assertEquals("all-expense-paid",
                cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
        assertNotNull(TimedTextRequest.wordAt(cue, 86000));
    }

    /**
     * Reported from the phone against a written German track: a whole clause marked at
     * once rather than a word. The track's rows arrive in several pieces - a line split
     * for its own reasons - and not one of them says when it is spoken, so every piece
     * started with the row, the lookup took the last of them, and everything it covered
     * lit up.
     */
    @Test
    public void piecesWithNoTimeInThemAreNotWordTiming() {
        List<TimedTextRequest.Row> rows = List.of(
                new TimedTextRequest.Row(0, 4000, List.of(
                        seg("\"Ja, wir wollen nicht nur"),
                        seg(" mit dem jüngsten Bundestagsabgeordneten sprechen,"))),
                new TimedTextRequest.Row(4000, 8000, List.of(
                        seg(" sondern auch mit einem der ältesten.\""))));

        assertFalse(TimedTextRequest.timesItsWords(rows));
        assertTrue(TimedTextRequest.cuesFrom(rows).get(0).words.isEmpty());
    }

    @Test
    public void aTrackOfNothingButOneSegRowsTimesNoWords() {
        // A written track: every row its own single piece, and highlighting a whole row
        // for its whole duration says nothing.
        List<TimedTextRequest.Row> rows = List.of(
                new TimedTextRequest.Row(0, 2000, List.of(seg("a whole sentence at once"))),
                new TimedTextRequest.Row(2000, 4000, List.of(seg("and then the next one"))));

        assertFalse(TimedTextRequest.timesItsWords(rows));
    }

    @Test
    public void aRowOfManySegsCarriesOneWordEach() {
        // Real json3 shape from an auto-generated track: each word its own seg, each
        // with a tOffsetMs measured from the row's own tStartMs (1000 here).
        Cue cue = timedRow(1000, 3000, List.of(
                seg("Hello"),
                seg(" world", 400),
                seg(" today", 900)));

        assertEquals("Hello world today", cue.text);
        assertEquals(3, cue.words.size());

        Word first = cue.words.get(0);
        assertEquals(1000, first.startMs);
        assertEquals("Hello", cue.text.substring(first.charStart, first.charEnd));

        Word second = cue.words.get(1);
        assertEquals(1400, second.startMs);
        assertEquals(" world", cue.text.substring(second.charStart, second.charEnd));

        Word third = cue.words.get(2);
        assertEquals(1900, third.startMs);
        assertEquals(" today", cue.text.substring(third.charStart, third.charEnd));
    }

    @Test
    public void aLeadingSpaceTrimmedFromTheRowShiftsEveryWordsOffsets() {
        // A leading/trailing space on the row as a whole is trimmed by cueFrom() (see
        // the untrimmed vs. line distinction there), which must shift every word's char
        // range by exactly how much was trimmed, not just the first or last word's.
        Cue cue = timedRow(0, 1000, List.of(
                seg(" Hi"),
                seg(" there ", 200)));

        assertEquals("Hi there", cue.text);
        assertEquals(2, cue.words.size());
        assertEquals("Hi", cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
        assertEquals(" there", cue.text.substring(cue.words.get(1).charStart, cue.words.get(1).charEnd));
    }

    @Test
    public void aPieceWithNothingToReadInItBelongsToTheWordInFrontOfIt() {
        // Real pieces of the auto-generated English track of 8S0FDjFBj8o, which times a
        // lone "*" as a word of its own. Left alone it took the highlight for itself for
        // a moment, a box around a mark with a space in front of it, and the word being
        // said lost it.
        Cue cue = timedRow(159560, 163000, List.of(
                seg("times"),
                seg(" *", 200),
                seg(" ten", 400)));

        assertEquals("times * ten", cue.text);
        assertEquals(2, cue.words.size());
        assertEquals("times *", cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
        assertEquals(159560, cue.words.get(0).startMs);
        assertEquals(" ten", cue.text.substring(cue.words.get(1).charStart, cue.words.get(1).charEnd));
    }

    @Test
    public void aMarkLeadingARowIsStillItsOwnWord() {
        // Nothing in front of it to belong to, so it keeps its own timing rather than
        // being dropped.
        Cue cue = timedRow(0, 1000, List.of(
                seg("*"),
                seg(" star", 100)));

        assertEquals("* star", cue.text);
        assertEquals(2, cue.words.size());
        assertEquals("*", cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
    }

    @Test
    public void aWordKeepsItsOwnPunctuation() {
        // Punctuation that arrives attached to a word was never the problem and must
        // stay part of it.
        Cue cue = timedRow(0, 1000, List.of(
                seg("last"),
                seg(" year,", 200),
                seg(" which", 400)));

        assertEquals(3, cue.words.size());
        assertEquals(" year,", cue.text.substring(cue.words.get(1).charStart, cue.words.get(1).charEnd));
    }

    @Test
    public void aFullStopHandedOverOnItsOwnClosesUpAgainstTheWord() {
        // What a translated track does at the end of most sentences, and what showed on
        // screen as "Mario Fogt . And that has" - the space in front of the mark is the
        // join between two pieces, not how the sentence is written.
        Cue cue = timedRow(0, 4000, List.of(
                seg("Mario"),
                seg(" Fogt", 200),
                seg(" .", 400),
                seg(" And", 600),
                seg(" that", 800)));

        assertEquals("Mario Fogt. And that", cue.text);
    }

    @Test
    public void aCommaHandedOverOnItsOwnClosesUpToo() {
        Cue cue = timedRow(0, 2000, List.of(
                seg("yes"),
                seg(" ,", 200),
                seg(" really", 400)));

        assertEquals("yes, really", cue.text);
    }

    @Test
    public void aClosingMarkTakesTheTimingOfTheWordItClingsTo() {
        Cue cue = timedRow(1000, 4000, List.of(
                seg("Fogt"),
                seg(" .", 400),
                seg(" And", 600)));

        assertEquals(2, cue.words.size());
        assertEquals("Fogt.", cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
        assertEquals(1000, cue.words.get(0).startMs);
        assertEquals(" And", cue.text.substring(cue.words.get(1).charStart, cue.words.get(1).charEnd));
    }

    @Test
    public void anOpeningMarkKeepsTheSpaceInFrontOfIt() {
        // Only the closing marks cling backwards; a bracket opening a phrase wants the
        // space that is in front of it.
        Cue cue = timedRow(0, 2000, List.of(
                seg("the word"),
                seg(" (", 200),
                seg("almost", 400)));

        assertEquals("the word (almost", cue.text);
    }

    @Test
    public void aSignBeingReadOutKeepsItsSpaces() {
        // "2 * 6" is read out with the sign as a word of its own, so closing it up would
        // change what the line says.
        Cue cue = timedRow(0, 2000, List.of(
                seg("2"),
                seg(" *", 200),
                seg(" 6", 400)));

        assertEquals("2 * 6", cue.text);
    }

    @Test
    public void aRowOfNothingButALineBreakIsNull() {
        assertNull(timedRow(0, 1000, List.of(seg("\n"))));
    }

    @Test
    public void theNonBreakingSpacesAWrittenTrackPadsItsRowsWithAreNotLeftInTheRow() {
        // Real rows of the written English track of 7ExUHJ0o1fU, which pads the end of
        // every row with U+00A0, twice on the rows that end a line and once next to the
        // line break otherwise. String.trim() cuts nothing above U+0020, so those used
        // to survive into the row and then into the sentence its rows were joined into,
        // where they showed as a gap in the middle of a line - reported against this
        // very video as "such a big gap after year".
        Cue padded = writtenRow(5920, 9920, List.of(
                seg("It\u2019s based on the incredibly repairable\u00a0\nPixel Watch 4 design from last year\u00a0\u00a0")));

        assertEquals("It\u2019s based on the incredibly repairable Pixel Watch 4 design from last year",
                padded.text);
    }

    @Test
    public void aRunOfSpacesInsideARowBecomesOne() {
        Cue cue = writtenRow(0, 1000, List.of(seg("the most\u00a0\u00a0 repairable")));

        assertEquals("the most repairable", cue.text);
    }

    @Test
    public void aWordAfterASqueezedRunOfSpacesKeepsItsOwnText() {
        // The run collapsing moves every character after it, by more than the row's own
        // leading spaces moved the ones before it, so a single offset cannot carry the
        // word ranges across - each word's own bounds have to be read off where the
        // characters actually landed.
        Cue cue = timedRow(1000, 4000, List.of(
                seg("  Hello \u00a0"),
                seg("\u00a0 world", 500),
                seg(" today", 1000)));

        assertEquals("Hello world today", cue.text);
        assertEquals(3, cue.words.size());
        assertEquals("Hello", cue.text.substring(cue.words.get(0).charStart, cue.words.get(0).charEnd));
        // The run of spaces between the first two pieces was the first piece's own
        // trailing space, so the space their run became is not the second word's.
        assertEquals("world", cue.text.substring(cue.words.get(1).charStart, cue.words.get(1).charEnd));
        assertEquals(" today", cue.text.substring(cue.words.get(2).charStart, cue.words.get(2).charEnd));
        assertEquals(1500, cue.words.get(1).startMs);
        assertEquals(2000, cue.words.get(2).startMs);
    }

    @Test
    public void wordAtPicksTheLastWordThatHasStarted() {
        Cue cue = new Cue(1000, 3000, "Hello world today", List.of(
                new Word(1000, 0, 5),
                new Word(1400, 5, 11),
                new Word(1900, 11, 18)));

        assertEquals(0, TimedTextRequest.wordAt(cue, 1000).charStart);
        assertEquals(0, TimedTextRequest.wordAt(cue, 1399).charStart);
        assertEquals(5, TimedTextRequest.wordAt(cue, 1400).charStart);
        assertEquals(11, TimedTextRequest.wordAt(cue, 2999).charStart);
    }

    @Test
    public void wordAtBeforeTheFirstWordIsNull() {
        Cue cue = new Cue(1000, 3000, "Hello", List.of(new Word(1000, 0, 5)));

        assertNull(TimedTextRequest.wordAt(cue, 999));
    }

    @Test
    public void wordAtWithNoWordTimingIsAlwaysNull() {
        Cue cue = new Cue(1000, 3000, "a whole sentence");

        assertNull(TimedTextRequest.wordAt(cue, 2000));
    }

    @Test
    public void wordsRoundTripThroughTheKeptFileEncoding() {
        List<Word> words = List.of(new Word(1000, 0, 5), new Word(1400, 5, 11));

        String encoded = TimedTextRequest.writeWords(words);
        List<Word> decoded = TimedTextRequest.readWords(encoded);

        assertEquals(2, decoded.size());
        assertEquals(1000, decoded.get(0).startMs);
        assertEquals(0, decoded.get(0).charStart);
        assertEquals(5, decoded.get(0).charEnd);
        assertEquals(1400, decoded.get(1).startMs);
        assertEquals(5, decoded.get(1).charStart);
        assertEquals(11, decoded.get(1).charEnd);
    }

    @Test
    public void noWordsRoundTripsToAnEmptyField() {
        assertEquals("", TimedTextRequest.writeWords(List.of()));
        assertTrue(TimedTextRequest.readWords("").isEmpty());
    }

    @Test
    public void aDamagedWordsFieldIsSkippedNotThrown() {
        assertTrue(TimedTextRequest.readWords("not,valid,data").isEmpty());
    }
}
