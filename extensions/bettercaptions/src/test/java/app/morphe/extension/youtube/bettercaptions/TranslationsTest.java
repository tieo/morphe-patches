package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;

public class TranslationsTest {

    private static final class Memory implements Translations.Store {
        String rules = "";
        String lastTarget = "";
        boolean always = true;

        @Override public String rules() { return rules; }
        @Override public void saveRules(String rules) { this.rules = rules; }
        @Override public String lastTarget() { return lastTarget; }
        @Override public void saveLastTarget(String target) { lastTarget = target; }
        @Override public boolean always() { return always; }
        @Override public void saveAlways(boolean always) { this.always = always; }
    }

    private final Memory memory = new Memory();
    private final Translations translations = new Translations(memory);

    @Test
    public void nothingPickedTranslatesIntoTheAppsLanguage() {
        assertEquals("de", translations.targetFor("v1", "es", "de"));
    }

    @Test
    public void aVideoInTheLanguageItWouldGoIntoIsNotTranslated() {
        assertEquals(Translations.OFF, translations.targetFor("v1", "de", "de"));
        assertEquals(Translations.OFF, translations.targetFor("v1", "de-DE", "de"));
    }

    @Test
    public void aPickForTheWholeLanguageHoldsForItsOtherVideos() {
        translations.choose("v1", "es", "en", true);

        assertEquals("en", translations.targetFor("v2", "es", "de"));
        assertEquals("en", translations.targetFor("v3", "es-419", "de"));
    }

    @Test
    public void aPickForThisVideoOnlyLeavesTheOthersAlone() {
        translations.choose("v1", "es", "fr", true);
        translations.choose("v2", "es", "en", false);

        assertEquals("en", translations.targetFor("v2", "es", "de"));
        assertEquals("fr", translations.targetFor("v3", "es", "de"));
    }

    @Test
    public void aLanguageNeverPickedForFollowsTheLastPickAnywhere() {
        translations.choose("v1", "es", "en", true);

        assertEquals("en", translations.targetFor("v2", "fr", "de"));
    }

    @Test
    public void offForTheWholeLanguageIsKeptAsItsRule() {
        translations.choose("v1", "es", Translations.OFF, true);

        assertEquals(Translations.OFF, translations.targetFor("v2", "es", "de"));
        assertEquals("the last real pick still stands for other languages",
                "de", translations.targetFor("v3", "fr", "de"));
    }

    @Test
    public void theSwitchStartsOnAndThenAsItWasLastLeft() {
        assertTrue(translations.always());

        translations.choose("v1", "es", "en", false);
        assertFalse(translations.always());

        translations.choose("v2", "fr", "en", true);
        assertTrue(translations.always());
    }

    @Test
    public void everyPickCountsAsAChange() {
        final int before = translations.changes();
        translations.choose("v1", "es", "en", false);
        assertNotEquals(before, translations.changes());
    }

    @Test
    public void rulesSurviveBeingWrittenAndReadBack() {
        translations.choose("v1", "es", "de", true);
        translations.choose("v2", "ja", "en", true);
        translations.choose("v3", "it", Translations.OFF, true);

        Map<String, String> read = Translations.decode(memory.rules);
        assertEquals("de", read.get("es"));
        assertEquals("en", read.get("ja"));
        assertEquals("", read.get("it"));
        assertEquals("what could not have been written is skipped",
                2, Translations.decode("es=de,,=x,broken,ja=en").size());
    }

    @Test
    public void switchedBackOnItGoesIntoTheLastPick() {
        assertEquals("before any pick, the app's language", "de", translations.lastPick("de"));

        translations.choose("v1", "es", "fr", true);
        translations.choose("v1", "es", Translations.OFF, true);
        assertEquals("switching off is not a pick", "fr", translations.lastPick("de"));
    }
}
