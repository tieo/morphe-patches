package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Holding the player's buttons off the screen while a word is read, and - the part that
 * matters - always giving them back.
 *
 * Reported from the phone: a word was tapped, and the player was left with a scrim and
 * its thin progress line, no buttons, nothing able to bring them up. The player only
 * animates a group it believes is on screen, so a hold that never ends is a player that
 * can never show its own buttons again.
 */
public class ButtonHoldTest {

    private static final class FakeButtons implements ButtonHold.Buttons {
        boolean offScreen;
        boolean handedBackHidden;

        @Override
        public boolean takeOffScreen() {
            offScreen = true;
            return true;
        }

        @Override
        public void putBack(boolean thePlayerHidThem) {
            offScreen = false;
            handedBackHidden = thePlayerHidThem;
        }
    }

    private static final class FakeSurroundings implements ButtonHold.Surroundings {
        boolean wordOnScreen;
        /** What the player says about its buttons; null where it says nothing. */
        Boolean playerSaysHidden;
        boolean pictureMoving;
        long now;

        @Override
        public boolean aWordIsOnScreen() {
            return wordOnScreen;
        }

        @Override
        public Boolean thePlayerSaysItsButtonsAreHidden() {
            return playerSaysHidden;
        }

        @Override
        public boolean thePictureIsMovingAgain() {
            return pictureMoving;
        }

        @Override
        public long elapsedRealtime() {
            return now;
        }
    }

    private final FakeButtons buttons = new FakeButtons();
    private final FakeSurroundings around = new FakeSurroundings();
    private final ButtonHold hold = new ButtonHold(buttons, around);

    @Test
    public void nothingIsTakenAwayWhileNothingIsHolding() {
        hold.update();

        assertFalse(buttons.offScreen);
        assertFalse(hold.holdingThemOff());
    }

    @Test
    public void aWordBeingReadKeepsTheButtonsOff() {
        around.wordOnScreen = true;
        hold.aWordIsBeingRead();
        hold.update();

        assertTrue(buttons.offScreen);
        assertTrue(hold.holdingThemOff());

        around.now += 60_000;
        hold.update();
        assertTrue("a word is read for as long as it takes to read it", buttons.offScreen);
    }

    /**
     * The state the phone was left in: a sheet that went away without its own dismiss
     * listener running - one that never opened, one the window took down - and a picture
     * left stopped, where nothing else could reach the hold.
     */
    @Test
    public void aHoldWithNoWordBehindItEndsItself() {
        hold.aWordIsBeingRead();
        hold.update();
        assertTrue(buttons.offScreen);

        around.wordOnScreen = false;
        around.now += ButtonHold.WITHOUT_A_WORD_MILLISECONDS + 1;
        hold.update();

        assertFalse("the buttons are given back with no word to hold them", buttons.offScreen);
        assertFalse(hold.holdingThemOff());
    }

    /**
     * Reported from the phone: tapping a word brought the player's buttons up. The hold
     * used to end a moment after the picture moved again, and the player then showed the
     * buttons it still counted as up for about two more seconds before hiding them on its
     * own timer, measured on the emulator. The player's own word on them is what the
     * hold waits for now, however long the picture has been moving.
     */
    @Test
    public void aClosedWordKeepsThemOffUntilThePlayerSaysItHasHiddenThem() {
        around.wordOnScreen = true;
        around.playerSaysHidden = false;
        hold.aWordIsBeingRead();
        hold.update();

        hold.theWordIsClosed();
        around.wordOnScreen = false;
        around.pictureMoving = true;
        around.now += ButtonHold.SETTLE_MILLISECONDS * 3;
        hold.update();
        assertTrue("handing them back into a player still showing them is what reads as"
                + " the word calling them up", buttons.offScreen);

        around.playerSaysHidden = true;
        hold.update();
        assertFalse(buttons.offScreen);
        assertTrue("handed back the way the player leaves a group it has hidden",
                buttons.handedBackHidden);
    }

    @Test
    public void lettingGoWhileThePlayerShowsThemHandsThemBackOnScreen() {
        around.wordOnScreen = true;
        around.playerSaysHidden = false;
        hold.aWordIsBeingRead();
        hold.update();

        hold.letGo();

        assertFalse(buttons.offScreen);
        assertFalse(buttons.handedBackHidden);
    }

    @Test
    public void thePlayerIsOnlyGivenSoLongToHideThem() {
        hold.aWordIsBeingRead();
        hold.update();
        hold.theWordIsClosed();

        around.now += ButtonHold.WAIT_FOR_THE_PLAYER_MILLISECONDS + 1;
        hold.update();

        assertFalse("a player that never fades its buttons does not keep them hidden"
                + " forever", buttons.offScreen);
    }

    @Test
    public void lettingGoHandsThemBackAtOnce() {
        around.wordOnScreen = true;
        hold.aWordIsBeingRead();
        hold.update();

        hold.letGo();

        assertFalse(buttons.offScreen);
        assertFalse(hold.holdingThemOff());
    }

    @Test
    public void nothingIsHandedBackThatWasNeverTaken() {
        hold.letGo();

        assertFalse("the player's own hidden buttons are its own business", buttons.offScreen);
    }

    /**
     * Where the player says nothing about its buttons, the hold a closed word leaves
     * behind ends when the picture is moving again.
     *
     * Measured on the device: a word closed on a playing video left the hold standing
     * for its whole ten second backstop, because the player only fades what it believes
     * it is showing and it believed nothing was. For those ten seconds no tap could
     * bring the controls up at all.
     */
    @Test
    public void aClosedWordLetsGoOnceThePictureIsMovingAgain() {
        around.wordOnScreen = true;
        hold.aWordIsBeingRead();
        hold.update();
        assertTrue(buttons.offScreen);

        around.wordOnScreen = false;
        hold.theWordIsClosed();

        // Playing again, and nothing from the player about its buttons.
        around.pictureMoving = true;

        around.now += ButtonHold.SETTLE_MILLISECONDS / 2;
        hold.update();
        assertTrue("handed back into the pause-to-play change", buttons.offScreen);

        around.now += ButtonHold.SETTLE_MILLISECONDS;
        hold.update();
        assertFalse("the buttons are still the player's to show, long before the backstop",
                buttons.offScreen);
    }

    /**
     * A video left stopped keeps the hold until the player itself puts its buttons away
     * or the backstop runs out: nothing has changed for it to be given back into.
     */
    @Test
    public void aClosedWordOnAStoppedPictureStillWaits() {
        hold.aWordIsBeingRead();
        hold.update();
        hold.theWordIsClosed();

        around.pictureMoving = false;
        around.now += ButtonHold.SETTLE_MILLISECONDS * 2;
        hold.update();
        assertTrue(buttons.offScreen);

        around.now += ButtonHold.WAIT_FOR_THE_PLAYER_MILLISECONDS;
        hold.update();
        assertFalse(buttons.offScreen);
    }
}
