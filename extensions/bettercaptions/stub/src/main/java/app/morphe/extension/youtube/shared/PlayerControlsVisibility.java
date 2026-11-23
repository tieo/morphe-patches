package app.morphe.extension.youtube.shared;

/**
 * Stands in for the enum of the same name in Morphe's YouTube extension, which the player
 * controls visibility hook keeps current with what the player itself believes about its
 * buttons. Only the constants and methods this patch uses are declared; nothing here is
 * shipped.
 */
public enum PlayerControlsVisibility {
    PLAYER_CONTROLS_VISIBILITY_UNKNOWN,
    PLAYER_CONTROLS_VISIBILITY_WILL_HIDE,
    PLAYER_CONTROLS_VISIBILITY_HIDDEN,
    PLAYER_CONTROLS_VISIBILITY_WILL_SHOW,
    PLAYER_CONTROLS_VISIBILITY_SHOWN;

    public static PlayerControlsVisibility getCurrent() {
        throw new UnsupportedOperationException("stub");
    }
}
