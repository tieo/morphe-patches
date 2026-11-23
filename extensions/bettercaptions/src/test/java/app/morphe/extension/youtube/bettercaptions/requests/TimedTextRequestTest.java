package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;

import java.util.List;

import org.junit.Test;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;

/**
 * {@link TimedTextRequest#indexAt} picks which cue is showing at a given moment. Rolling
 * ASR tracks overlap their cues (each one restates part of the one before it), and the
 * original rule — "the cue whose window contains this time" — matched every other cue on
 * such a track and skipped the rest, since two overlapping cues both contain the same
 * moment and only the first found ever won. The rule became "the last cue that has
 * started and not yet ended".
 */
public class TimedTextRequestTest {

    private static Cue cue(long startMs, long endMs, String text) {
        return new Cue(startMs, endMs, text);
    }

    @Test
    public void picksTheLastCueThatHasStartedAndNotEnded() {
        // Overlapping the way a rolling ASR track does: each cue restates the tail of
        // the one before it and runs on top of it.
        List<Cue> cues = List.of(
                cue(0, 4000, "the quick brown"),
                cue(2000, 6000, "quick brown fox"),
                cue(4000, 8000, "brown fox jumps"));

        // At 5000ms all three windows are still open in the naive "first that contains
        // it" reading (0..4000 does not, but the point stands for the pair that does):
        // the second and third both contain 5000, and only the newest — the one that has
        // actually started most recently — is what the track is saying now.
        assertEquals(2, TimedTextRequest.indexAt(cues, 5000));
        assertEquals(1, TimedTextRequest.indexAt(cues, 3000));
        assertEquals(0, TimedTextRequest.indexAt(cues, 1000));
    }

    @Test
    public void aMomentBeforeTheFirstCueHasNoIndex() {
        List<Cue> cues = List.of(cue(1000, 2000, "later"));

        assertEquals(-1, TimedTextRequest.indexAt(cues, 500));
    }

    @Test
    public void aMomentAfterEveryCueHasEndedHasNoIndex() {
        List<Cue> cues = List.of(
                cue(0, 1000, "first"),
                cue(1000, 2000, "second"));

        assertEquals(-1, TimedTextRequest.indexAt(cues, 5000));
    }

    @Test
    public void aGapBetweenNonOverlappingCuesHasNoIndex() {
        List<Cue> cues = List.of(
                cue(0, 1000, "before"),
                cue(3000, 4000, "after"));

        assertEquals(-1, TimedTextRequest.indexAt(cues, 2000));
        assertEquals(0, TimedTextRequest.indexAt(cues, 500));
        assertEquals(1, TimedTextRequest.indexAt(cues, 3500));
    }

    @Test
    public void theExactStartAndEndBoundariesAreHandledHalfOpen() {
        List<Cue> cues = List.of(cue(1000, 2000, "cue"));

        assertEquals(0, TimedTextRequest.indexAt(cues, 1000));
        assertEquals(-1, TimedTextRequest.indexAt(cues, 2000));
    }

    @Test
    public void aLongCueStillUpAfterAShortOneUnderItEndsIsTheOneShowing() {
        // A speaker's line held for ten seconds, and a sound note that comes and goes
        // under it.
        List<Cue> cues = List.of(
                cue(0, 10000, "a line held a long while"),
                cue(2000, 3000, "[door closes]"),
                cue(12000, 13000, "next"));

        assertEquals(1, TimedTextRequest.indexAt(cues, 2500));
        assertEquals(0, TimedTextRequest.indexAt(cues, 5000));
        assertEquals(-1, TimedTextRequest.indexAt(cues, 11000));
        assertEquals(2, TimedTextRequest.indexAt(cues, 12500));
    }
}
