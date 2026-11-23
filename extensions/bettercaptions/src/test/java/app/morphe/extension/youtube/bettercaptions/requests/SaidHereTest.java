package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SaidHereTest {

    @Test
    public void aWordIsMatchedAtItsPlaceInTheOtherLine() {
        assertEquals("Katze", SaidHere.forWord("cat", 1,
                "black cat sleeps", "schwarze Katze schläft"));
    }

    @Test
    public void aWordThatAppearsTwiceIsMatchedWhereItWasTapped() {
        // "dog" is the first and the fifth word; tapped the second time, it stands
        // against the end of the other line rather than its start.
        final String own = "dog bites man bites dog";
        final String other = "Hund beißt Mann beißt Rüde";
        assertEquals("Hund", SaidHere.forWord("dog", 0, own, other));
        assertEquals("Rüde", SaidHere.forWord("dog", 4, own, other));
    }

    @Test
    public void aPositionThatIsNotTheWordFallsBackToTheFirstTimeItIsSaid() {
        assertEquals("Hund", SaidHere.forWord("dog", 2,
                "dog bites man bites dog", "Hund beißt Mann beißt Rüde"));
        assertEquals("Hund", SaidHere.forWord("dog", -1,
                "dog bites man bites dog", "Hund beißt Mann beißt Rüde"));
    }

    @Test
    public void linesOfVeryDifferentLengthsSayNothing() {
        assertNull(SaidHere.forWord("cat", 0, "cat", "die schwarze Katze schläft"));
        assertNull(SaidHere.forWord("cat", 0,
                "cat sleeps", "die schwarze Katze schläft auf dem warmen Sofa"));
    }
}
