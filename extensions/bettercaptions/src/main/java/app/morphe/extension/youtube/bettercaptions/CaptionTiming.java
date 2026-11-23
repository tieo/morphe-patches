package app.morphe.extension.youtube.bettercaptions;

import java.util.Locale;

/**
 * How far the lines are shifted against the video, and what that means.
 *
 * One number for the sentence on screen and for the word marked in it alike. Reading the
 * two at times a quarter of a second apart is what once took a sentence off the screen
 * while its own last word was still being said, so there is one place to read it from
 * and nothing else may hold an offset of its own.
 *
 * Zero is the track's own timing against the position the app reports, which is the only
 * timing there is anything to check against. Whether the picture on screen is a moment
 * behind that position is a property of the device and of the app rather than of the
 * track, and the eye watching it is the only instrument on hand for it - hence a number
 * to set while watching rather than one guessed at in the code.
 */
public final class CaptionTiming {

    /**
     * The furthest the lines may be shifted, either way. Past this a caption has nothing
     * left to do with what is being said.
     */
    public static final int FURTHEST_MILLISECONDS = 2_000;

    /**
     * The stops the slider has, going out from zero.
     *
     * They grow as they go, because the eye does not: the difference between 0 and 30ms
     * is the difference between in time and not, while the difference between 1.7s and
     * 1.8s is nothing anybody is choosing between. An even step fine enough to be useful
     * near zero would take a hundred and more of them to cross two seconds, so it is
     * fine where the choosing happens and coarse where it does not.
     *
     * Round numbers rather than a curve's own output: a slider that stops at 137ms and
     * 189ms reads as broken, however smooth the arithmetic behind it.
     */
    private static final int[] STOPS = stops();

    private static int[] stops() {
        int[] built = new int[64];
        int count = 0;

        for (int at = 0; at <= 100; at += 10) built[count++] = at;
        for (int at = 125; at <= 500; at += 25) built[count++] = at;
        for (int at = 550; at <= 1_000; at += 50) built[count++] = at;
        for (int at = 1_100; at <= FURTHEST_MILLISECONDS; at += 100) built[count++] = at;

        int[] stops = new int[count];
        System.arraycopy(built, 0, stops, 0, count);
        return stops;
    }

    /**
     * @return How many stops the slider has in all, counting both sides of zero. A
     *         slider runs 0..this, and {@link #atPosition} says what each one means.
     */
    public static int positions() {
        return (STOPS.length - 1) * 2;
    }

    /**
     * @return The offset the slider stands for at {@code position}, counting from its
     *         left end - the furthest the lines are held back - through zero in the
     *         middle to the furthest they run ahead.
     */
    public static int atPosition(int position) {
        final int middle = STOPS.length - 1;
        final int from = Math.max(0, Math.min(positions(), position));
        return from < middle ? -STOPS[middle - from] : STOPS[from - middle];
    }

    /**
     * @return Where on the slider {@code milliseconds} sits, so the thumb can be put
     *         where the stored value is.
     */
    public static int positionOf(int milliseconds) {
        final int middle = STOPS.length - 1;
        final int size = nearestStop(Math.abs(milliseconds));
        return milliseconds < 0 ? middle - indexOfStop(size) : middle + indexOfStop(size);
    }

    /**
     * @return The offset actually applied, for anything that may be stored: held to a
     *         stop of the slider and to the ends, so a value left behind by another
     *         build cannot put the thumb between two stops or the lines off the video.
     */
    public static int held(int milliseconds) {
        final int size = nearestStop(Math.abs(milliseconds));
        return milliseconds < 0 ? -size : size;
    }

    private static int nearestStop(int size) {
        final int furthest = STOPS[STOPS.length - 1];
        if (size >= furthest) return furthest;

        for (int index = 1; index < STOPS.length; index++) {
            if (size > STOPS[index]) continue;
            // Whichever of the two stops it falls between is closer, and the lower one
            // where it falls exactly between them.
            return size - STOPS[index - 1] <= STOPS[index] - size
                    ? STOPS[index - 1] : STOPS[index];
        }
        return furthest;
    }

    private static int indexOfStop(int size) {
        for (int index = 0; index < STOPS.length; index++) {
            if (STOPS[index] == size) return index;
        }
        return 0;
    }

    /**
     * @param videoLength The video's own length, or anything up to zero where it is not
     *                    known yet.
     * @return Where the lines are read, for a video really at {@code position}.
     *
     *         Never before the start and never past the end: a video a moment in with
     *         the lines pulled forward, or one finishing with them held back, would
     *         otherwise be asked for a position it is never at, and what belongs there
     *         is the first or the last line of the track rather than none.
     */
    public static long shifted(long position, int offsetMilliseconds, long videoLength) {
        final long moved = Math.max(0, position + held(offsetMilliseconds));
        return videoLength > 0 ? Math.min(moved, videoLength) : moved;
    }

    /**
     * @return Which way the lines move, in words: that is the whole of what is being
     *         chosen, and a bare "-250" says nothing about it.
     *
     *         Under a second it is said in milliseconds, because that is what is being
     *         chosen down there - "0.03s" is a number to decode, "30 ms" is one to read.
     */
    public static String said(int milliseconds) {
        if (milliseconds == 0) return "In time with the video";

        final int size = Math.abs(milliseconds);
        final String how = size < 1_000
                ? size + " ms"
                : String.format(Locale.US, "%.2fs", size / 1000f);

        return milliseconds > 0
                ? how + " ahead of the video"
                : how + " behind the video";
    }

    private CaptionTiming() {
    }
}
