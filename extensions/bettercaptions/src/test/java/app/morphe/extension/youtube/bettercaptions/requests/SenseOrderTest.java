package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * {@link SenseOrder} is what decides, without any hardcoded word list, that "die" under a
 * caption reading "they die young" opens on the verb rather than the article: it scores
 * each part of speech by how much of its dictionary wording turns up in the line playing
 * opposite, weighting the earliest senses higher, and leaves the order alone wherever
 * nothing matches.
 */
public class SenseOrderTest {

    private static WordLookup.PartOfSpeech partOfSpeech(String name, String... definitions) {
        var senses = new java.util.ArrayList<WordLookup.Sense>();
        for (String definition : definitions) {
            senses.add(new WordLookup.Sense(definition, Collections.emptyList()));
        }
        return new WordLookup.PartOfSpeech(name, senses);
    }

    @Test
    public void theSenseMatchingTheOtherLineIsMovedFirst() {
        WordLookup.PartOfSpeech article = partOfSpeech("article",
                "definite article placed before a singular noun");
        WordLookup.PartOfSpeech verb = partOfSpeech("verb",
                "to stop living while still young");
        WordLookup.Entry entry = new WordLookup.Entry("die", "German", List.of(article, verb));

        WordLookup.Entry ranked = SenseOrder.by(entry, "they die young");

        assertEquals("verb", ranked.partsOfSpeech.get(0).name);
        assertEquals("article", ranked.partsOfSpeech.get(1).name);
    }

    @Test
    public void withNoOtherLineTheOriginalOrderIsKept() {
        WordLookup.PartOfSpeech article = partOfSpeech("article", "definite article");
        WordLookup.PartOfSpeech verb = partOfSpeech("verb", "to stop living");
        WordLookup.Entry entry = new WordLookup.Entry("die", "German", List.of(article, verb));

        WordLookup.Entry ranked = SenseOrder.by(entry, null);

        assertSame("no other line to compare against, so the same list comes back",
                entry, ranked);
    }

    @Test
    public void whereNothingMatchesTheOriginalOrderIsKept() {
        WordLookup.PartOfSpeech article = partOfSpeech("article", "definite article");
        WordLookup.PartOfSpeech verb = partOfSpeech("verb", "to stop living");
        WordLookup.Entry entry = new WordLookup.Entry("die", "German", List.of(article, verb));

        WordLookup.Entry ranked = SenseOrder.by(entry, "completely unrelated caption");

        assertEquals("article", ranked.partsOfSpeech.get(0).name);
        assertEquals("verb", ranked.partsOfSpeech.get(1).name);
    }

    @Test
    public void aFormOfEntryIsRankedTheSameWay() {
        WordLookup.PartOfSpeech nounSense = partOfSpeech("noun", "a container for liquid");
        WordLookup.PartOfSpeech verbSense = partOfSpeech("verb", "to stop living while young");
        WordLookup.FormOf form = new WordLookup.FormOf("inflection of sterben", "sterben",
                List.of(nounSense, verbSense));
        WordLookup.Entry entry = new WordLookup.Entry("stirbt", "German", Collections.emptyList(),
                List.of(form));

        WordLookup.Entry ranked = SenseOrder.by(entry, "he dies young");

        assertEquals("verb", ranked.formsOf.get(0).partsOfSpeech.get(0).name);
    }

    @Test
    public void anEarlierSenseCountsForMoreThanALaterOne() {
        // "young" matches the verb's FIRST sense, worth 3; "container" and "holding"
        // (stemmed to "hold") both match the noun's THIRD sense, worth 1 each, for 2 in
        // total. Two matches near the back still lose to one match at the front.
        WordLookup.PartOfSpeech noun = partOfSpeech("noun",
                "a musical note", "a unit of currency", "a container for holding things");
        WordLookup.PartOfSpeech verb = partOfSpeech("verb",
                "to stop living while young", "to fade away", "to long for something");
        WordLookup.Entry entry = new WordLookup.Entry("die", "German", List.of(noun, verb));

        WordLookup.Entry ranked = SenseOrder.by(entry, "she is very young and holds a container");

        assertEquals("verb", ranked.partsOfSpeech.get(0).name);
    }
}
