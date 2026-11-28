package app.morphe.extension.youtube.bettercaptions.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.text.Html;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay;
import app.morphe.extension.youtube.bettercaptions.CaptionLanguages;
import app.morphe.extension.youtube.bettercaptions.CaptionLines;
import app.morphe.extension.youtube.bettercaptions.SquircleDrawable;
import app.morphe.extension.youtube.bettercaptions.Playback;
import app.morphe.extension.youtube.bettercaptions.requests.SaidHere;
import app.morphe.extension.youtube.bettercaptions.requests.SenseOrder;
import app.morphe.extension.youtube.bettercaptions.requests.WordLookup;

/**
 * What a word in a caption means, shown the way a dictionary page reads: the word, what
 * it is, what it means, and a sentence or two using it.
 *
 * The entry is fetched while the sheet is already up, since a lookup takes a moment and a
 * sheet that appears late feels like a tap that did nothing.
 */
public final class WordSheet {

    /**
     * The sheet currently on screen, if there is one.
     *
     * Reading a word holds the player's buttons off the screen, and that hold lasts as
     * long as the word is open. Held on a flag alone, a sheet that went away without its
     * own dismiss listener running left the hold on with nothing to end it and the player
     * unable to show its buttons at all, so the hold asks this instead of trusting that
     * every way a sheet can close reports itself.
     */
    @Nullable
    private static WeakReference<Dialog> onScreen;

    /**
     * Whether a word is being read right now.
     */
    public static boolean isOnScreen() {
        WeakReference<Dialog> reference = onScreen;
        Dialog sheet = reference == null ? null : reference.get();
        return sheet != null && sheet.isShowing();
    }

    /**
     * Grey enough to read as a label beside the text it belongs to, on either theme.
     */
    private static final int MUTED_ALPHA = 0x99;

    /**
     * @param position How many words of its line come before the word, see
     *                 {@link SaidHere#forWord}.
     * @param videoMs  Where the video was when the word was touched, which is where it
     *                 is put back to once paused, or -1 to leave it where it stops.
     */
    public static void show(Context context, String word, int position, long videoMs,
                            String languageCode,
                            @Nullable String ownLine, @Nullable String otherLine) {
        try {
            // A second tap that lands before the first sheet's window is up would open a
            // second sheet over it, and the second would take the pause the first one
            // made for the video's own.
            if (isOnScreen()) return;

            LinearLayout page = new LinearLayout(context);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(Dim.dp20, Dim.dp8, Dim.dp20, Dim.dp20);

            page.addView(headword(context, word));
            TextView loading = paragraph(context, "Looking it up…", 14, true);
            page.addView(loading);

            SheetScrollView scroller = new SheetScrollView(context);
            scroller.addView(page);
            scroller.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Dim.pctHeight(60)));

            BottomSheet dialog = new BottomSheet(context);
            dialog.setSheetContent(scroller);

            // A word is looked up to be read, not glanced at, so the video waits. The
            // player brings its buttons up whenever the video stops, and the word was
            // tapped on a picture that had none, so they are held off until it plays
            // again.
            final boolean wasPlaying = Playback.pause(videoMs);
            if (wasPlaying) BetterCaptionsOverlay.keepTheButtonsAway(true);
            dialog.setOnDismissListener(closed -> {
                // Nothing here asks for the player's buttons. Closing a word gives the
                // group back and lets the player say whether they are on screen: it
                // shows them while a video is paused and hides them while it plays, and
                // a word closing is not a reason of its own for them to appear.
                if (wasPlaying) {
                    // Held until the picture is moving again, so the pause a word took
                    // never shows as the player's buttons coming up.
                    BetterCaptionsOverlay.letGoOncePlaying();
                    Playback.play();
                } else {
                    // Paused before the word was opened, so buttons on a stopped picture
                    // are the player's own answer rather than anything a word did.
                    BetterCaptionsOverlay.keepTheButtonsAway(false);
                }
            });
            dialog.show();
            onScreen = new WeakReference<>(dialog);

            // The language the other line is in, whichever line the word was tapped in.
            final String secondLanguage = languageCode.equals(CaptionLines.upperLanguage())
                    ? CaptionLines.lowerLanguage() : CaptionLines.upperLanguage();

            // The definition and the headline translation come from two different
            // services and do not depend on each other, so they are asked for
            // side by side: one taking its own eight-second timeout no longer adds
            // to the other's.
            final Future<WordLookup.Entry> entryLookup =
                    Utils.submitOnBackgroundThread(() -> WordLookup.look(word, languageCode));
            final Future<String> translationLookup = Utils.submitOnBackgroundThread(
                    () -> WordLookup.translate(word, languageCode, secondLanguage));

            // Each answer goes up the moment it is in: the translation from MyMemory takes
            // the better part of a second, longer than most Wiktionary entries, and
            // waiting for both left the sheet blank for whichever was slower.
            TextView languageName = paragraph(context, CaptionLanguages.name(languageCode), 13, true);
            page.addView(languageName, page.indexOfChild(loading));
            LinearLayout translationSlot = new LinearLayout(context);
            translationSlot.setOrientation(LinearLayout.VERTICAL);
            page.addView(translationSlot, page.indexOfChild(loading));

            // What the line underneath calls it in this sentence, which is the one
            // meaning of all the ones below that is actually being used.
            final String saidHere = SaidHere.forWord(word, position, ownLine, otherLine);

            Utils.runOnBackgroundThread(() -> {
                try {
                    final String inSecondLanguage = translationLookup.get();
                    if (inSecondLanguage == null) return;
                    Utils.runOnMainThreadNowOrLater(() -> {
                        if (!dialog.isShowing()) return;
                        translationSlot.addView(
                                inOtherLanguage(context, inSecondLanguage, secondLanguage, saidHere));
                    });
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not translate the word", ex);
                }
            });

            Utils.runOnBackgroundThread(() -> {
                try {
                    WordLookup.Entry entry = SenseOrder.by(entryLookup.get(), otherLine);

                    Utils.runOnMainThreadNowOrLater(() -> {
                        if (!dialog.isShowing()) return;
                        try {
                            page.removeView(loading);
                            if (!entry.isEmpty() && !entry.language.isEmpty()) {
                                languageName.setText(entry.language);
                            }
                            fill(context, page, word, entry);
                        } catch (Exception ex) {
                            Logger.printException(() -> "Could not show the entry", ex);
                        }
                    });
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not look up the word", ex);
                    // Left as it was, the sheet would say it is still looking forever.
                    Utils.runOnMainThreadNowOrLater(() ->
                            loading.setText("Could not look the word up."));
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open the dictionary", ex);
        }
    }

    /**
     * The entry's meanings, under the language name and the word in the second line's
     * language, which is what someone learning the first one wants first and so sits
     * above them.
     */
    private static void fill(Context context, LinearLayout page, String word,
                             WordLookup.Entry entry) {
        if (entry.unreachable) {
            page.addView(paragraph(context, "Could not reach Wiktionary.", 14, true));
        } else if (entry.isEmpty()) {
            page.addView(paragraph(context, "Wiktionary has no entry for this word in that "
                    + "language.", 14, true));
        } else {
            for (WordLookup.PartOfSpeech part : entry.partsOfSpeech) {
                page.addView(partHeading(context, part.name));

                int number = 1;
                for (WordLookup.Sense sense : part.senses) {
                    page.addView(sense(context, number++, sense));
                }
            }

            // A form belongs to the word it is a form of, sometimes to more than one.
            for (WordLookup.FormOf form : entry.formsOf) {
                page.addView(paragraph(context, plain(form.note), 14, true));
                page.addView(lemmaHeading(context, form.lemma));

                for (WordLookup.PartOfSpeech part : form.partsOfSpeech) {
                    page.addView(partHeading(context, part.name));

                    int number = 1;
                    for (WordLookup.Sense sense : part.senses) {
                        page.addView(sense(context, number++, sense));
                    }
                }
            }
        }

        page.addView(wiktionaryLink(context, word));
    }

    /**
     * The word in the second caption language, given the room a dictionary gives its
     * headline translation.
     */
    private static View inOtherLanguage(Context context, String translation, String inLanguage,
                                        @Nullable String saidHere) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);

        SquircleDrawable background = new SquircleDrawable(Dim.dp12);
        background.setColor(withAlpha(ThemeUtils.getAppForegroundColor(), 0x14));
        card.setBackground(background);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp12, 0, Dim.dp4);
        card.setLayoutParams(params);

        card.addView(paragraph(context,
                CaptionLanguages.name(inLanguage), 12, true));

        TextView text = new TextView(context);
        text.setText(translation);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        text.setTextColor(ThemeUtils.getAppForegroundColor());
        card.addView(text);

        // A dictionary's headline translation is the word on its own; this is the word
        // the line underneath actually uses for it in this sentence. Left out when it
        // says the same thing twice.
        if (saidHere != null && !saidHere.equalsIgnoreCase(translation)) {
            card.addView(paragraph(context, "here: " + saidHere, 14, true));
        }
        return card;
    }

    private static TextView headword(Context context, String word) {
        TextView view = new TextView(context);
        view.setText(word);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        view.setTextColor(ThemeUtils.getAppForegroundColor());
        view.setPadding(0, Dim.dp8, 0, Dim.dp2);
        return view;
    }

    /**
     * The word the meanings under it belong to, when the word that was tapped is a form
     * of it.
     */
    private static TextView lemmaHeading(Context context, String lemma) {
        TextView view = headword(context, lemma);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        view.setPadding(0, Dim.dp4, 0, 0);
        return view;
    }

    /**
     * The part of speech, drawn as the pill a dictionary prints beside a headword.
     */
    private static TextView partHeading(Context context, String name) {
        TextView view = new TextView(context);
        view.setText(name.toLowerCase());
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTextColor(ThemeUtils.getAppForegroundColor());
        view.setPadding(Dim.dp8, Dim.dp2, Dim.dp8, Dim.dp2);

        SquircleDrawable pill = new SquircleDrawable(Dim.dp12);
        pill.setColor(withAlpha(ThemeUtils.getAppForegroundColor(), 0x1F));
        view.setBackground(pill);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp16, 0, Dim.dp8);
        view.setLayoutParams(params);
        return view;
    }

    /**
     * One sense: its number, what it means, and the sentences printed under it.
     */
    private static View sense(Context context, int number, WordLookup.Sense sense) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, 0, 0, Dim.dp12);

        TextView definition = new TextView(context);
        definition.setText(number + ".  " + plain(sense.definition));
        definition.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        definition.setTextColor(ThemeUtils.getAppForegroundColor());
        definition.setLineSpacing(0, 1.15f);
        row.addView(definition);

        for (WordLookup.Example example : sense.examples) {
            row.addView(exampleView(context, example));
        }
        return row;
    }

    /**
     * A sentence using the word, set apart by a rule down its left the way a quotation is.
     */
    private static View exampleView(Context context, WordLookup.Example example) {
        LinearLayout quote = new LinearLayout(context);
        quote.setOrientation(LinearLayout.VERTICAL);
        quote.setPadding(Dim.dp12, Dim.dp8, 0, 0);

        View rule = new View(context);
        rule.setBackgroundColor(withAlpha(ThemeUtils.getAppForegroundColor(), 0x33));

        LinearLayout holder = new LinearLayout(context);
        holder.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ruleParams =
                new LinearLayout.LayoutParams(Dim.dp2, LinearLayout.LayoutParams.MATCH_PARENT);
        ruleParams.setMargins(Dim.dp8, Dim.dp6, Dim.dp10, Dim.dp2);
        holder.addView(rule, ruleParams);

        LinearLayout lines = new LinearLayout(context);
        lines.setOrientation(LinearLayout.VERTICAL);

        TextView sentence = new TextView(context);
        sentence.setText(plain(example.sentence));
        sentence.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sentence.setTextColor(ThemeUtils.getAppForegroundColor());
        sentence.setTypeface(sentence.getTypeface(), android.graphics.Typeface.ITALIC);
        lines.addView(sentence);

        if (example.translation != null) {
            lines.addView(paragraph(context, plain(example.translation), 14, true));
        }

        holder.addView(lines);
        quote.addView(holder);
        return quote;
    }

    /**
     * The way to the page itself, which has the pronunciation, the forms and where the
     * word comes from.
     */
    private static View wiktionaryLink(Context context, String word) {
        TextView link = new TextView(context);
        link.setText("Read the full entry on Wiktionary");
        link.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        link.setTextColor(ThemeUtils.getAppForegroundColor());
        link.setGravity(Gravity.CENTER);
        link.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);

        SquircleDrawable button = new SquircleDrawable(Dim.dp12);
        button.setColor(withAlpha(ThemeUtils.getAppForegroundColor(), 0x1F));
        link.setBackground(button);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp20, 0, 0);
        link.setLayoutParams(params);

        link.setOnClickListener(view -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(WordLookup.pageOf(word)));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception ex) {
                Utils.showToastShort("No app to open the page with");
            }
        });
        return link;
    }

    private static TextView paragraph(Context context, String text, int textSizeSp,
                                      boolean muted) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        view.setTextColor(muted
                ? withAlpha(ThemeUtils.getAppForegroundColor(), MUTED_ALPHA)
                : ThemeUtils.getAppForegroundColor());
        view.setLineSpacing(0, 1.1f);
        return view;
    }

    /**
     * Wiktionary writes its definitions as markup; this is what they say.
     */
    private static String plain(String html) {
        if (TextUtils.isEmpty(html)) return "";
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    /**
     * The page of the entry, which tells the sheet whether it is scrolled to the top so
     * that a drag there closes the sheet instead of scrolling.
     */
    private static final class SheetScrollView extends android.widget.ScrollView
            implements BottomSheet.Content {

        SheetScrollView(Context context) {
            super(context);
            setVerticalScrollBarEnabled(false);
        }

        @Override
        public boolean isScrolledToTop() {
            return getScrollY() == 0;
        }
    }

    private WordSheet() {
    }
}
