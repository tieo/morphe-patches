package app.morphe.extension.youtube.bettercaptions;

import android.content.Context;
import android.media.AudioManager;
import android.view.KeyEvent;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Stopping and starting the video, through the media buttons the player already answers.
 *
 * The player's own pause is not reachable from here, but every player answers the
 * headphone buttons, and the video being watched is what holds the media session.
 */
public final class Playback {

    /**
     * Where the video is put back to once the pause asked for has landed, or -1.
     *
     * The media button takes a few hundred milliseconds to reach the player, which keeps
     * playing meanwhile: measured on the emulator, 250 to 400ms past the moment the word
     * was touched. Left there, the highlight has moved past the word that was looked up
     * and the video starts again after it rather than from it.
     */
    private static long returnToMs = -1;

    /**
     * Pauses the video if it is playing.
     *
     * @param returnToMs Where to put the video back to once it has stopped, or -1 to
     *                   leave it where it stops.
     * @return Whether it was playing, and so whether it is worth starting again.
     */
    public static boolean pause(long returnToMs) {
        try {
            // Anything that is not a video the viewer or its end has stopped counts as
            // playing, a video still loading included: pausing one that is already paused
            // costs nothing, while missing one that is about to play leaves it running
            // under the word being read.
            if (PlayerState.stopped()) return false;

            Logger.printDebug(() -> "Pausing the video while a word is open");
            Playback.returnToMs = returnToMs;
            send(KeyEvent.KEYCODE_MEDIA_PAUSE);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not pause the video", ex);
            return false;
        }
    }

    /**
     * Told on the main thread that the player has stopped, which is when the pause a word
     * asked for has landed and the video can be put back to where the word was touched.
     */
    static void onStopped() {
        final long to = returnToMs;
        if (to < 0) return;
        returnToMs = -1;

        Logger.printDebug(() -> "Back to where the word was touched: " + to + "ms");
        VideoInformation.seekTo(to);
    }

    public static void play() {
        returnToMs = -1;
        try {
            send(KeyEvent.KEYCODE_MEDIA_PLAY);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not start the video again", ex);
        }
    }

    private static void send(int keyCode) {
        AudioManager audio = (AudioManager)
                Utils.getContext().getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return;

        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }

    private Playback() {
    }
}
