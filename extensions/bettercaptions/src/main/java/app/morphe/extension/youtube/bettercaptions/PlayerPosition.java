package app.morphe.extension.youtube.bettercaptions;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;

/**
 * Where the player's video is right now, asked of the player itself.
 *
 * Its answer is the position it seeks relative to, read off the media it is playing: it
 * stands still while a video loads, waits for the stream or settles after a seek, moves
 * at whatever speed the video plays at, and is never a guess carried forward from an
 * older reading. Measured on the emulator against the app's once-a-second report: the
 * two agree to a few milliseconds while a video plays, and where the report fell four
 * seconds behind during a wait, this stood exactly where the picture stood.
 */
public final class PlayerPosition {

    /**
     * Added to the player's class when the app is patched.
     */
    public interface Player {
        /** @return The position of the player's video, in milliseconds. */
        long patch_betterCaptionsPosition();
    }

    private static WeakReference<Player> playerRef = new WeakReference<>(null);

    /**
     * Injection point. Called as the player is made: there is one for the video being
     * watched, and a new one replaces it.
     */
    public static void setPlayer(Player player) {
        playerRef = new WeakReference<>(player);
    }

    /**
     * @return Where the video is, or -1 while there is no player to ask. Read on the main
     *         thread, which is where the player answers its own seek bar from.
     */
    static long positionMs() {
        @Nullable final Player player = playerRef.get();
        if (player == null) return -1;
        try {
            return player.patch_betterCaptionsPosition();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not read the player's position", ex);
            return -1;
        }
    }

    private PlayerPosition() {
    }
}
