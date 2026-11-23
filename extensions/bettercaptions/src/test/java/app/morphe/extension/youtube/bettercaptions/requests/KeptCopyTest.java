package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * Which kept copy stands in for a language when the track list cannot be had.
 *
 * Copies are kept under the track they are rather than under what was asked of them: a
 * German line made by translating the English track is kept as {@code en-to-de}. Looking
 * one up under the plain language found only the copies a video carried itself, so a
 * video watched before came back without its translated line exactly when the kept
 * copies were all there was.
 */
public class KeptCopyTest {

    private static String best(String wanted, String... kept) {
        return TimedTextRequest.bestKept(Arrays.asList(kept), wanted);
    }

    @Test
    public void aTranslationIsFoundUnderTheLanguageItWasTranslatedInto() {
        assertEquals("en-to-de", best("de", "en", "en-to-de"));
    }

    @Test
    public void theVideosOwnTrackIsPreferredOverATranslationIntoIt() {
        assertEquals("de", best("de", "en-to-de", "de"));
    }

    @Test
    public void anExactLanguageIsPreferredOverTheSameLanguageForAnotherCountry() {
        assertEquals("de", best("de", "de-DE", "de"));
        assertEquals("de-DE", best("de", "de-DE", "en-to-de"));
    }

    @Test
    public void aTranslationIntoTheSameLanguageForAnotherCountryStillCounts() {
        assertEquals("en-to-pt-BR", best("pt", "en", "en-to-pt-BR"));
    }

    @Test
    public void nothingInThatLanguageIsNothing() {
        assertNull(best("fr", "en", "en-to-de", "de-DE"));
        assertNull(TimedTextRequest.bestKept(Collections.emptyList(), "fr"));
    }

    /**
     * The spoken track is never taken for a translation of itself: "en-to-de" is German,
     * not English.
     */
    @Test
    public void aTranslationIsNotTheLanguageItWasMadeFrom() {
        final List<String> kept = Arrays.asList("en-to-de");
        assertNull(TimedTextRequest.bestKept(kept, "en"));
    }

    @Test
    public void aKeptTranslationNamesTheLanguageSpoken() {
        assertEquals("es", TimedTextRequest.spokenAmong(Arrays.asList("de", "es-to-de")));
        assertEquals("the video's own track where no translation was kept",
                "es", TimedTextRequest.spokenAmong(Arrays.asList("es")));
        assertNull(TimedTextRequest.spokenAmong(Collections.emptyList()));
    }
}
