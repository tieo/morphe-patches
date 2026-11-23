package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;

/**
 * The headers the app itself sends when it asks YouTube about a video.
 *
 * They carry who is watching: an Authorization a signed-in user has and nobody else does,
 * the visitor id that session was given, and the API format the app speaks. A request
 * made without them is a request from a stranger, and YouTube answers strangers that ask
 * too often with "Sign in to confirm you're not a bot" and no player at all - which looks
 * from the outside exactly like a video that has no captions.
 */
public final class PlayerRequestHeaders {

    /**
     * Headers worth repeating. The rest are about the one request they belonged to.
     */
    private static final String[] WORTH_KEEPING = {
            "Authorization",
            "X-Goog-Visitor-Id",
            "X-Goog-AuthUser",
            "X-GOOG-API-FORMAT-VERSION",
            "X-Goog-PageId",
    };

    private static volatile Map<String, String> known = Collections.emptyMap();

    private PlayerRequestHeaders() {
    }

    /**
     * Injection point. Called for every request the app builds, before it is sent.
     */
    public static void remember(@Nullable String url, @Nullable Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return;

        Map<String, String> keeping = new HashMap<>();
        for (String key : WORTH_KEEPING) {
            String value = headers.get(key);
            if (value != null && !value.isEmpty()) keeping.put(key, value);
        }

        if (keeping.isEmpty()) return;
        if (keeping.equals(known)) return;

        known = keeping;
        Logger.printDebug(() -> "Keeping the app's own player headers: " + keeping.keySet());
    }

    /**
     * @return The app's own headers, which may be empty before it has asked for anything.
     */
    public static Map<String, String> get() {
        return known;
    }

    /**
     * @return Whether the headers say who is watching, which is what YouTube answers
     *         differently.
     */
    public static boolean signedIn() {
        return known.containsKey("Authorization");
    }
}
