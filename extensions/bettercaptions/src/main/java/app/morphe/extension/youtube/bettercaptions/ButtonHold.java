package app.morphe.extension.youtube.bettercaptions;

/**
 * Keeps the player's own buttons off the screen while a word is being read.
 *
 * A word is tapped on a picture that had no buttons on it, and opening one stops the
 * video, which is exactly when the player puts its buttons up. Left alone, reading a
 * word would therefore end with a row of buttons over the captions that nobody asked
 * for, so they are held off while the word is open and given back once the player has
 * faded them itself.
 *
 * Every hold ends, whatever happens: a sheet can go away without its own dismiss
 * listener running, a player can keep its buttons up for as long as it likes, and a
 * stopped picture draws no frames to notice either in. Buttons that stay off the screen
 * are worse than buttons that flash, because the player only animates a group it
 * believes is on screen - once it is left hidden, no tap can bring it back.
 */
final class ButtonHold {

    /**
     * The player's buttons, as something that can be taken off the screen and put back.
     */
    interface Buttons {
        /**
         * Takes them off the screen if they are on it.
         *
         * @return Whether they are now off the screen because of this.
         */
        boolean takeOffScreen();

        /**
         * Gives the group back in the state the player expects it in: solid, and on
         * screen unless the player has put its buttons away meanwhile, in which case it
         * is left off the screen the way the player leaves a group it has hidden. Handed
         * back in any other state, every later fade of the group is a fade of something
         * nobody can see, or buttons show that the player believes are away.
         *
         * @param thePlayerHidThem Whether the player itself says its buttons are hidden.
         */
        void putBack(boolean thePlayerHidThem);
    }

    /**
     * What is going on around the hold.
     */
    interface Surroundings {
        /**
         * @return Whether a word is being read right now. The hold belongs to the word,
         *         so this is what says whether it still stands - a flag set when a sheet
         *         opens outlives sheets that go away without saying so.
         */
        boolean aWordIsOnScreen();

        /**
         * @return What the player itself says about its buttons: true once it has put
         *         them away, false while it counts them as up, null where this build
         *         does not say. The player keeps them up for about two seconds after a
         *         video starts again and then hides them on its own timer, whether or
         *         not they could be seen meanwhile; handing them back before that is
         *         what a viewer sees as a word calling them up.
         */
        Boolean thePlayerSaysItsButtonsAreHidden();

        /**
         * @return Whether the picture is moving again. Only asked where the player says
         *         nothing about its buttons, as the next best sign that the stop a word
         *         made is over.
         */
        boolean thePictureIsMovingAgain();

        /**
         * @return A clock that only ever counts up, in milliseconds.
         */
        long elapsedRealtime();
    }

    /**
     * Why the buttons are being held off the screen.
     */
    private enum Because {
        /** Nothing is holding them. */
        NOTHING,
        /** A word is open and is being read. */
        A_WORD_IS_OPEN,
        /** The word is closed, and the player has yet to put its own buttons away. */
        THE_PLAYER_STILL_SHOWS_THEM
    }

    /**
     * How long a word may be gone before a hold taken for it is treated as stale. A
     * moment's grace, because a sheet is asked for one frame and on screen the next.
     */
    static final long WITHOUT_A_WORD_MILLISECONDS = 2_000;

    /**
     * How long the player is given to fade its own buttons before they are handed back
     * regardless. Nothing here is worth leaving the player unable to show them over.
     *
     * A last resort rather than the usual way out: measured on the device, a word closed
     * on a playing video sat here for the whole ten seconds, because the only other way
     * out asked the player to fade buttons this was holding off the screen. For those
     * ten seconds no tap could bring anything up, which is a player that looks broken.
     */
    static final long WAIT_FOR_THE_PLAYER_MILLISECONDS = 10_000;

    /**
     * How long the buttons stay off once the picture is moving again, where the player
     * says nothing about them. With the player's own word the hold lasts exactly until
     * it has put them away.
     */
    static final long SETTLE_MILLISECONDS = 600;

    private final Buttons buttons;
    private final Surroundings surroundings;

    private Because because = Because.NOTHING;

    /**
     * When the current reason began, for the two that run out.
     */
    private long since;

    /**
     * Whether the buttons are off the screen because of this, and so whether there is
     * anything to give back.
     */
    private boolean tookThemOff;

    ButtonHold(Buttons buttons, Surroundings surroundings) {
        this.buttons = buttons;
        this.surroundings = surroundings;
    }

    /**
     * A word has been opened over a picture that was playing.
     */
    void aWordIsBeingRead() {
        because = Because.A_WORD_IS_OPEN;
        since = surroundings.elapsedRealtime();
    }

    /**
     * The word is closed and the video is running again. The buttons stay off until the
     * player has put its own away, since it keeps them up for a while after a video
     * starts, and handing them back into that is what reads as the word calling them up.
     */
    void theWordIsClosed() {
        because = Because.THE_PLAYER_STILL_SHOWS_THEM;
        since = surroundings.elapsedRealtime();
    }

    /**
     * Nothing is holding them any more, whatever was: the picture is staying stopped, or
     * the captions are no longer being drawn at all.
     */
    void letGo() {
        because = Because.NOTHING;
        giveThemBack();
    }

    /**
     * Works out where the hold stands and acts on it. Cheap, and meant to be called
     * often: from the caption tick, which runs whether or not anything is drawn, and
     * from each frame that is.
     */
    void update() {
        switch (because) {
            case A_WORD_IS_OPEN:
                // The word itself is the hold. One that is gone takes the hold with it.
                if (!surroundings.aWordIsOnScreen() && ranOutAfter(WITHOUT_A_WORD_MILLISECONDS)) {
                    because = Because.NOTHING;
                } else if (surroundings.aWordIsOnScreen()) {
                    since = surroundings.elapsedRealtime();
                }
                break;

            case THE_PLAYER_STILL_SHOWS_THEM: {
                final Boolean hidden = surroundings.thePlayerSaysItsButtonsAreHidden();
                final boolean over = hidden != null
                        ? hidden
                        : surroundings.thePictureIsMovingAgain() && ranOutAfter(SETTLE_MILLISECONDS);
                if (over || ranOutAfter(WAIT_FOR_THE_PLAYER_MILLISECONDS)) {
                    because = Because.NOTHING;
                }
                break;
            }

            case NOTHING:
                break;
        }

        if (because == Because.NOTHING) {
            giveThemBack();
        } else {
            tookThemOff |= buttons.takeOffScreen();
        }
    }

    /**
     * @return Whether the buttons are off the screen because of this hold, which is the
     *         state a player cannot get itself out of.
     */
    boolean holdingThemOff() {
        return tookThemOff;
    }

    private boolean ranOutAfter(long milliseconds) {
        return surroundings.elapsedRealtime() - since > milliseconds;
    }

    private void giveThemBack() {
        if (!tookThemOff) return;
        tookThemOff = false;
        buttons.putBack(Boolean.TRUE.equals(surroundings.thePlayerSaysItsButtonsAreHidden()));
    }
}
