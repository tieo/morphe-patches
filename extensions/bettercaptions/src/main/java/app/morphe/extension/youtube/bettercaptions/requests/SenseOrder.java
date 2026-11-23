package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Puts the sense of a word that is actually being said first.
 *
 * A word tapped in one line is being said in the other as well, in the other language,
 * and Wiktionary writes its definitions in English. Where the second line is the English
 * one, the definition that matches the words standing beside it is the sense meant:
 * "die" under a line reading "they die young" is the verb, not the article. So each part
 * of speech is scored by how much of its wording turns up in the other line, and the one
 * that matches is shown first. Nothing is hidden and nothing is dropped: with no match,
 * or with a second line Wiktionary does not write in, the order is left as it came.
 */
public final class SenseOrder {

    /**
     * Words too common to say anything about which sense is meant.
     */
    private static final Set<String> EVERYWHERE = new HashSet<>(List.of(
            "the", "and", "that", "this", "with", "for", "from", "have", "has", "had",
            "not", "but", "you", "your", "they", "them", "their", "was", "were", "are",
            "some", "any", "one", "who", "what", "when", "which", "where", "used", "use",
            "something", "someone", "person", "thing", "form", "sense", "also", "into",
            "such", "than", "then", "there", "here", "about", "over", "more", "most",
            "other", "another", "very", "like", "make", "makes", "made", "way"));

    private SenseOrder() {
    }

    /**
     * @param entry     What Wiktionary has on the word.
     * @param otherLine What the other line says at that moment, or null where it says
     *                  nothing.
     * @return The same entry with the part of speech that the other line points at
     *         first.
     */
    public static WordLookup.Entry by(WordLookup.Entry entry, @Nullable String otherLine) {
        try {
            Set<String> spoken = words(otherLine);
            if (spoken.isEmpty()) return entry;

            List<WordLookup.FormOf> forms = new ArrayList<>(entry.formsOf.size());
            for (WordLookup.FormOf form : entry.formsOf) {
                forms.add(new WordLookup.FormOf(form.note, form.lemma,
                        sorted(form.partsOfSpeech, spoken)));
            }
            return new WordLookup.Entry(entry.word, entry.language,
                    sorted(entry.partsOfSpeech, spoken), forms, entry.unreachable);
        } catch (Exception ex) {
            return entry;
        }
    }

    private static List<WordLookup.PartOfSpeech> sorted(List<WordLookup.PartOfSpeech> parts,
                                                        Set<String> spoken) {
        if (parts.size() < 2) return parts;

        List<WordLookup.PartOfSpeech> ordered = new ArrayList<>(parts);
        // Steady where nothing matches, so an entry the other line says nothing about
        // stays in the order Wiktionary printed it.
        ordered.sort(Comparator.comparingInt((WordLookup.PartOfSpeech part) ->
                -score(part, spoken)));
        return ordered;
    }

    /**
     * @return How much of what this part of speech says turns up in the other line. The
     *         first senses count for more, since they are the ones a word is usually
     *         being used in.
     */
    private static int score(WordLookup.PartOfSpeech part, Set<String> spoken) {
        int score = 0;
        int weight = 3;

        for (WordLookup.Sense sense : part.senses) {
            Set<String> matched = new HashSet<>(words(sense.definition));
            matched.retainAll(spoken);
            score += weight * matched.size();
            if (weight > 1) weight--;
        }
        return score;
    }

    /**
     * @return The words worth comparing: long enough to mean something, without the ones
     *         that turn up in every sentence.
     */
    private static Set<String> words(@Nullable String text) {
        Set<String> words = new HashSet<>();
        if (text == null) return words;

        StringBuilder word = new StringBuilder();
        for (int index = 0; index <= text.length(); index++) {
            final char character = index < text.length() ? text.charAt(index) : ' ';
            if (Character.isLetter(character)) {
                word.append(Character.toLowerCase(character));
                continue;
            }
            keep(words, word.toString());
            word.setLength(0);
        }
        return words;
    }

    private static void keep(Set<String> words, String word) {
        if (word.length() < 4 || EVERYWHERE.contains(word)) return;
        words.add(word);
        // Rough endings, so that "apples" beside "apple" still counts as the same word.
        if (word.endsWith("ing") && word.length() > 6) words.add(word.substring(0, word.length() - 3));
        else if (word.endsWith("es") && word.length() > 5) words.add(word.substring(0, word.length() - 2));
        else if (word.endsWith("s") && word.length() > 4) words.add(word.substring(0, word.length() - 1));
        else if (word.endsWith("ed") && word.length() > 5) words.add(word.substring(0, word.length() - 2));
    }
}
