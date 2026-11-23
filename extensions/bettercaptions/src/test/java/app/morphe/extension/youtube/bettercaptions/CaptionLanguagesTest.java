package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The translation picker: Off first, then the language of the app, then every other
 * language by name, never the language the video is spoken in.
 */
public class CaptionLanguagesTest {

    private static List<String> codes(List<CaptionLanguages.Choice> choices) {
        List<String> codes = new ArrayList<>();
        for (CaptionLanguages.Choice choice : choices) codes.add(choice.code);
        return codes;
    }

    @Test
    public void offThenTheAppsLanguageThenTheRest() {
        List<String> codes = codes(CaptionLanguages.translationChoices("es", "de", "Off"));

        assertEquals(Translations.OFF, codes.get(0));
        assertEquals("de", codes.get(1));
        assertEquals("the app's language is listed once", 1,
                codes.stream().filter("de"::equals).count());
    }

    @Test
    public void theSpokenLanguageIsNotOffered() {
        List<String> codes = codes(CaptionLanguages.translationChoices("es-419", "de", "Off"));

        assertFalse(codes.contains("es"));
        assertTrue(codes.contains("en"));
    }

    @Test
    public void aVideoInTheAppsLanguageListsTheRestAfterOff() {
        List<CaptionLanguages.Choice> choices = CaptionLanguages.translationChoices("de", "de", "Off");

        assertFalse(codes(choices).contains("de"));
        List<CaptionLanguages.Choice> rest = choices.subList(1, choices.size());
        for (int index = 1; index < rest.size(); index++) {
            assertTrue("the rest is in order by name",
                    rest.get(index - 1).label.compareToIgnoreCase(rest.get(index).label) <= 0);
        }
    }
}
