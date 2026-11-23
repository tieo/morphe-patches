package app.morphe.extension.youtube.settings;

import android.content.Context;

/**
 * Stands in for the class of the same name in Morphe's YouTube extension, which is in the
 * app already. Only the shape is needed, to compile against; nothing here is shipped.
 */
public final class YouTubeActivityHook {
    public static void openSettings(Context fallbackContext, String screenKey) {
        throw new UnsupportedOperationException("stub");
    }

    private YouTubeActivityHook() {
    }
}
