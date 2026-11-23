package app.morphe.extension.youtube.shared;

/**
 * Stands in for the enum of the same name in Morphe's YouTube extension. Only the constants
 * and methods this patch uses are declared; nothing here is shipped.
 */
public enum VideoState {
    NEW,
    PLAYING,
    PAUSED,
    RECOVERABLE_ERROR,
    UNRECOVERABLE_ERROR,
    ENDED;

    public static VideoState getCurrent() {
        throw new UnsupportedOperationException("stub");
    }
}
