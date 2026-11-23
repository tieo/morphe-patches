package app.morphe.extension.youtube.bettercaptions;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Says out loud why a caption line is empty.
 *
 * A track YouTube will not hand over leaves the line blank and nothing else, which looks
 * exactly like a video that simply has no captions. One toast per video says which of the
 * two it is, without turning a track that is asked for again every half minute into a
 * stream of them.
 */
public final class CaptionTrouble {

    private static final Object lock = new Object();

    /**
     * The video the last complaint was about, so the next one is only made for a
     * different video.
     */
    private static String toldAbout = "";

    /**
     * @param videoId The video whose captions are missing.
     * @param reason  What went wrong, in the words a viewer can act on.
     */
    public static void say(String videoId, String reason) {
        synchronized (lock) {
            if (videoId.equals(toldAbout)) {
                Logger.printDebug(() -> "Captions on " + videoId + ": " + reason
                        + " (already said so for this video)");
                return;
            }
            toldAbout = videoId;
        }

        Logger.printDebug(() -> "Captions on " + videoId + ": " + reason);
        Utils.showToastLong("Captions: " + reason);
    }

    /**
     * @return What a response code means for a viewer waiting on a caption line.
     */
    public static String whatItMeans(int responseCode) {
        switch (responseCode) {
            case 403:
                return "YouTube refused the track (403).";
            case 404:
                return "YouTube has no such track (404).";
            case 429:
                return "Google is turning down translated captions from this network"
                        + " (429). It lifts on its own; the line the video is spoken in"
                        + " is shown until it does.";
            default:
                return "YouTube answered " + responseCode + ".";
        }
    }

    /**
     * Forgets what was already said, so the next failure speaks up again. Called when a
     * video is left, since the next one is a fresh chance to succeed.
     */
    public static void forget() {
        synchronized (lock) {
            toldAbout = "";
        }
    }

    private CaptionTrouble() {
    }
}
