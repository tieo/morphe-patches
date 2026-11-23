package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The word the other line uses for the one that was tapped.
 *
 * A dictionary gives a word every meaning it has ever had; the line underneath gives the
 * one the speaker meant, in this sentence, right now. The two lines are the same sentence
 * said twice, so the word standing where the tapped one stands is usually the word for it
 * here - which is what someone learning the language wants to read first.
 *
 * Position is all there is to go on: a translated track carries no word-level timing to
 * line the two up with, and the two languages need not even keep the same word order.
 * That makes this a guess, so it is only offered where the guess has something behind it:
 * both lines have to be of a comparable length, and a word too common to mean anything is
 * passed over for the content word beside it.
 */
public final class SaidHere {

    /**
     * Words that carry no meaning of their own to match against, in the languages a
     * viewer is most likely to be reading here.
     */
    private static final Set<String> EMPTY_HANDED = new HashSet<>(List.of(
            "a", "an", "the", "of", "to", "in", "on", "at", "for", "and", "or", "but",
            "is", "are", "was", "were", "be", "been", "am", "do", "does", "did", "it",
            "we", "i", "you", "he", "she", "they", "them", "us", "my", "your", "his",
            "her", "our", "their", "that", "this", "there", "here", "so", "as", "with",
            "el", "la", "los", "las", "un", "una", "de", "del", "al", "y", "o", "que",
            "es", "son", "se", "lo", "le", "les", "por", "para", "con", "en",
            "der", "die", "das", "ein", "eine", "einen", "und", "oder", "zu", "zum",
            "zur", "ist", "sind", "war", "waren", "den", "dem", "des", "im", "auf"));

    private SaidHere() {
    }

    /**
     * @param word      The word that was tapped.
     * @param position  How many words of its line come before it, or -1 where that is
     *                  not known. A word can appear in its line more than once, and each
     *                  time it stands somewhere else against the other line.
     * @param ownLine   The line it was tapped in.
     * @param otherLine What the other line says at that moment, or null where there is
     *                  no other line.
     * @return The word the other line uses in its place, or null where the two lines give
     *         no honest way to say.
     */
    @Nullable
    public static String forWord(String word, int position, @Nullable String ownLine,
                                 @Nullable String otherLine) {
        try {
            if (word.isEmpty() || ownLine == null || otherLine == null) return null;

            List<String> own = words(ownLine);
            List<String> other = words(otherLine);
            if (own.size() < 2 || other.size() < 2) return null;

            // Two lines of very different lengths are not the same sentence twice: one
            // of them is a run of speech the other broke up differently, and a word's
            // place in one says nothing about the other.
            final int longer = Math.max(own.size(), other.size());
            final int shorter = Math.min(own.size(), other.size());
            if (longer > shorter * 2) return null;

            final int tapped = position >= 0 && position < own.size()
                    && own.get(position).equalsIgnoreCase(word)
                    ? position : indexOf(own, word);
            if (tapped < 0) return null;

            final int scaled = Math.round(
                    tapped * (other.size() - 1f) / (own.size() - 1f));
            return sayingSomething(other, scaled);
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * @return The word at that place, or the nearest one beside it that carries a meaning
     *         of its own, or null when everything within reach is a word like "the".
     */
    @Nullable
    private static String sayingSomething(List<String> line, int at) {
        for (int away = 0; away <= 1; away++) {
            for (int side = -1; side <= 1; side += 2) {
                final int index = at + away * side;
                if (index < 0 || index >= line.size()) continue;
                if (!EMPTY_HANDED.contains(line.get(index).toLowerCase())) {
                    return line.get(index);
                }
                if (away == 0) break;
            }
        }
        return null;
    }

    private static int indexOf(List<String> words, String word) {
        for (int index = 0; index < words.size(); index++) {
            if (words.get(index).equalsIgnoreCase(word)) return index;
        }
        return -1;
    }

    /**
     * @return The words of a line, punctuation left out, in the order they are said.
     */
    private static List<String> words(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        for (int index = 0; index < line.length(); index++) {
            final char character = line.charAt(index);
            if (Character.isLetter(character) || character == '\'' || character == '’'
                    || character == '-') {
                word.append(character);
            } else if (word.length() > 0) {
                words.add(word.toString());
                word.setLength(0);
            }
        }
        if (word.length() > 0) words.add(word.toString());
        return words;
    }
}
