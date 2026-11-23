package app.morphe.extension.youtube.bettercaptions;

import android.content.Context;
import android.media.AudioManager;
import android.view.KeyEvent;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Stopping and starting the video, through the media buttons the player already answers.
 *
 * The player's own pause is not reachable from here, but every player answers the
 * headphone buttons, and the video being watched is what holds the media session.
 */
public final class Playback {

    /**
     * Pauses the video if it is playing.
     *
     * @return Whether it was playing, and so whether it is worth starting again.
     */
    public static boolean pause() {
        try {
            // Anything that is not a video the viewer or its end has stopped counts as
            // playing, a video still loading included: pausing one that is already paused
            // costs nothing, while missing one that is about to play leaves it running
            // under the word being read.
            if (PlayerState.stopped()) return false;

            Logger.printDebug(() -> "Pausing the video while a word is open");
            send(KeyEvent.KEYCODE_MEDIA_PAUSE);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not pause the video", ex);
            return false;
        }
    }

    public static void play() {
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
