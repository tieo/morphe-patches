package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * How far the lines are shifted against the video.
 *
 * One number, read once per drawn frame, feeding the sentence lookup and the word
 * lookup alike: shifting one and not the other is what once took a sentence off the
 * screen while its own last word was still being said.
 */
public class CaptionTimingTest {

    private static final long NOT_KNOWN_YET = 0;

    @Test
    public void nothingIsShiftedWithNoOffsetSet() {
        assertEquals(10_000, CaptionTiming.shifted(10_000, 0, 120_000));
    }

    @Test
    public void aPositiveOffsetReadsTheLinesEarly() {
        assertEquals(10_250, CaptionTiming.shifted(10_000, 250, 120_000));
    }

    @Test
    public void aNegativeOffsetHoldsTheLinesBack() {
        assertEquals(9_750, CaptionTiming.shifted(10_000, -250, 120_000));
    }

    @Test
    public void theStartOfAVideoIsAsFarBackAsTheLinesGo() {
        assertEquals("a video 100ms in, with the lines pulled a second forward, is still"
                        + " asked for a position it has actually been at",
                0, CaptionTiming.shifted(100, -1_000, 120_000));
    }

    @Test
    public void theEndOfAVideoIsAsFarOnAsTheLinesGo() {
        assertEquals(120_000, CaptionTiming.shifted(119_900, 1_000, 120_000));
    }

    @Test
    public void aLengthNotKnownYetLeavesTheEndAlone() {
        assertEquals(11_000, CaptionTiming.shifted(10_000, 1_000, NOT_KNOWN_YET));
    }

    /**
     * A value left behind by an older build, or anything else out of range, would
     * otherwise leave the screen blank with nothing on it to point at.
     */
    @Test
    public void anAbsurdOffsetIsHeldToWhatStillMeansSomething() {
        assertEquals(10_000 + CaptionTiming.FURTHEST_MILLISECONDS,
                CaptionTiming.shifted(10_000, 600_000, 0));
        assertEquals(10_000 - CaptionTiming.FURTHEST_MILLISECONDS,
                CaptionTiming.shifted(10_000, -600_000, 0));
    }

    // ---- what the slider may hand over ------------------------------------------

    @Test
    public void theSliderRunsTwoSecondsEitherWay() {
        assertEquals(2_000, CaptionTiming.FURTHEST_MILLISECONDS);
        assertEquals(2_000, CaptionTiming.held(2_000));
        assertEquals(-2_000, CaptionTiming.held(-2_000));
        assertEquals(2_000, CaptionTiming.held(9_999));
        assertEquals(-2_000, CaptionTiming.held(-9_999));
    }

    /**
     * The stops grow as they go out from zero: a tenth of a second matters next to
     * nothing and is nothing next to two seconds, so the slider is fine where the
     * choosing happens and coarse where it does not.
     */
    @Test
    public void theStopsAreFineNearZeroAndCoarseFarFromIt() {
        assertEquals(10, CaptionTiming.atPosition(CaptionTiming.positionOf(0) + 1));
        assertEquals(-10, CaptionTiming.atPosition(CaptionTiming.positionOf(0) - 1));

        assertEquals(150, CaptionTiming.atPosition(CaptionTiming.positionOf(125) + 1));
        assertEquals(600, CaptionTiming.atPosition(CaptionTiming.positionOf(550) + 1));
        assertEquals(1_200, CaptionTiming.atPosition(CaptionTiming.positionOf(1_100) + 1));
    }

    @Test
    public void aValueBetweenTwoStopsIsHeldToTheNearerOne() {
        assertEquals(30, CaptionTiming.held(28));
        assertEquals(0, CaptionTiming.held(4));
        assertEquals(125, CaptionTiming.held(120));
        assertEquals(-1_500, CaptionTiming.held(-1_480));
        assertEquals(2_000, CaptionTiming.held(1_990));
    }

    @Test
    public void everyPositionOnTheSliderIsAStopAndComesBackToItself() {
        assertEquals(-2_000, CaptionTiming.atPosition(0));
        assertEquals(0, CaptionTiming.atPosition(CaptionTiming.positions() / 2));
        assertEquals(2_000, CaptionTiming.atPosition(CaptionTiming.positions()));

        for (int position = 0; position <= CaptionTiming.positions(); position++) {
            final int milliseconds = CaptionTiming.atPosition(position);
            assertEquals("a stop that does not come back to where it was would put the"
                            + " thumb somewhere the value is not",
                    position, CaptionTiming.positionOf(milliseconds));
            assertEquals(milliseconds, CaptionTiming.held(milliseconds));
        }
    }

    @Test
    public void aPositionPastEitherEndIsThatEnd() {
        assertEquals(-2_000, CaptionTiming.atPosition(-5));
        assertEquals(2_000, CaptionTiming.atPosition(CaptionTiming.positions() + 5));
    }

    /**
     * Which way the lines move is the whole of what is being chosen, so the row says
     * that rather than the number it holds - and under a second it says milliseconds,
     * since that is what is being chosen down there.
     */
    @Test
    public void theRowSaysWhichWayTheLinesMove() {
        assertEquals("In time with the video", CaptionTiming.said(0));
        assertEquals("250 ms ahead of the video", CaptionTiming.said(250));
        assertEquals("30 ms behind the video", CaptionTiming.said(-30));
        assertEquals("1.50s behind the video", CaptionTiming.said(-1_500));
        assertEquals("1.00s ahead of the video", CaptionTiming.said(1_000));
    }
}
