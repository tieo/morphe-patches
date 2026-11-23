package app.morphe.extension.youtube.bettercaptions;

import androidx.annotation.Nullable;

/**
 * What the player itself says it is doing, as it tells its own play button and seek bar.
 *
 * The player hands its controls one state every time it changes: what the video is
 * doing (new, playing, paused, ended, failed) and whether it is waiting for the stream. A
 * video that is loading, or has run out of what it downloaded, says "playing" with the
 * wait on top for as long as the wait lasts, and its picture stands still the whole time.
 *
 * Morphe's own video state is read off the play button instead, which only exists once
 * the player's buttons have been put on screen and which says "playing" all through a
 * wait. Measured on 20.40.45: a video loading for five seconds told the play button
 * nothing at all, and told it "playing" while the picture still stood at its first frame.
 */
final class PlayerState {

    private static final String PLAYING = "PLAYING";
    private static final String PAUSED = "PAUSED";
    private static final String ENDED = "ENDED";

    /** The name of the video's state, or null before the player has said anything. */
    @Nullable
    private static volatile String video;

    private static volatile boolean waiting;

    static void set(@Nullable String videoState, boolean waitingForTheStream) {
        video = videoState;
        waiting = waitingForTheStream;
    }

    /**
     * @return Whether the picture is moving, or null before the player has said anything.
     */
    @Nullable
    static Boolean moving() {
        final String state = video;
        if (state == null) return null;
        return PLAYING.equals(state) && !waiting;
    }

    /**
     * @return Whether the video has played to its end.
     */
    static boolean ended() {
        return ENDED.equals(video);
    }

    /**
     * @return Whether the viewer, or the end of the video, has stopped it. A video that is
     *         loading or waiting for the stream is not stopped: it is about to play.
     */
    static boolean stopped() {
        final String state = video;
        return PAUSED.equals(state) || ENDED.equals(state);
    }

    private PlayerState() {
    }
}
