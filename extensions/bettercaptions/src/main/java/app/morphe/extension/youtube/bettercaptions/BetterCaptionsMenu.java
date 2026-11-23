package app.morphe.extension.youtube.bettercaptions;

import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_CHECK_ICON;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_CHECK_ICON_PLACEHOLDER;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_ITEM_TEXT;
import static app.morphe.extension.shared.theme.ThemeUtils.getDialogBackgroundColor;

import android.app.Activity;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.BaseAdapter;
import android.widget.ListAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.bettercaptions.requests.CaptionTracksRequest;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/**
 * The two language rows this patch puts in YouTube's captions menu.
 *
 * The app has two of those menus and shows whichever the video's player asks for: a list
 * built out of views, which the caption tracks of the video are put into directly, and a
 * bottom sheet whose rows are Litho components built from what the server sends. Both end
 * up here, so both read the same.
 *
 * The sheet is recognised by what it renders: Litho keeps its own class names through
 * obfuscation and hands back the text it drew, and the app's own word for "Turn off
 * captions" appears in the captions menu and in no other sheet. The list needs no
 * recognising, since only the captions menu is built from that class.
 *
 * Both menus end in a paragraph pointing at the phone's caption settings, and the sheet
 * has a switch above it for showing captions while muted. Neither has anything to say
 * about captions this patch draws itself, so both go while it is turned on.
 */
@SuppressWarnings("unused")
public final class BetterCaptionsMenu {

    private static final String COMPONENT_HOST_CLASS = "com.facebook.litho.ComponentHost";

    /**
     * Matches the slide of the app's own menus.
     */
    private static final int ANIMATION_DURATION = 300;

    /**
     * Marks the rows this patch adds, so a menu that already carries them is left alone.
     * A menu can be handed over more than once for the same view, and dressing it again
     * adds a second set of rows, a second gear and a second listener for every pass. The
     * rows themselves are asked rather than the view that was handed over, since a view
     * the app rebuilds its content into has lost them and needs them again.
     */
    private static final Object OUR_ROW = new Object();

    private static View ours(View row) {
        row.setTag(OUR_ROW);
        return row;
    }

    private static boolean carriesOurRows(ViewGroup container) {
        for (int index = 0; index < container.getChildCount(); index++) {
            if (container.getChildAt(index).getTag() == OUR_ROW) return true;
        }
        return false;
    }

    /**
     * The views already given something to keep for as long as they live: a listener,
     * or the rows at the foot of a list, which belong to the list rather than to its
     * children and so cannot be found among them. Weakly held, so a menu that is thrown
     * away is not kept alive by having been seen. Only touched on the main thread.
     */
    private static final Set<View> given = Collections.newSetFromMap(new WeakHashMap<>());

    private static boolean firstTimeFor(View view) {
        return given.add(view);
    }

    /**
     * Injection point. Called for every element renderer bottom sheet, the captions menu
     * among them.
     */
    public static void onBottomSheetCreated(View sheetView) {
        try {
            if (sheetView == null || !BetterCaptionsSettings.ENABLED.get()) return;

            // The rows are rendered after the sheet view exists, so look once laid out.
            sheetView.post(() -> {
                final String title = sheetTitle(sheetView);
                final boolean captionsMenu = title.equals(appString("subtitles"));
                final boolean translateMenu = title.equals(appString("auto_translate_subtitles"));
                if (!captionsMenu && !translateMenu) return;

                ViewGroup rows = findRowContainer(sheetView);
                if (rows != null) {
                    hideTheAppsCaptionSettings(rows);
                }
                if (rows != null && firstTimeFor(rows)) {
                    // Dragging the sheet open lays the rows out again, and Litho puts
                    // back what it drew, so the same has to be done after every pass.
                    rows.addOnLayoutChangeListener(
                            (view, left, top, right, bottom,
                             wasLeft, wasTop, wasRight, wasBottom) ->
                                    hideTheAppsCaptionSettings(rows));
                }

                // The languages to translate into are a menu of the captions menu, so
                // the lines are chosen in the one they were opened from.
                if (!captionsMenu) return;

                ViewGroup container = findListContainer(sheetView);
                if (container == null) {
                    Logger.printDebug(() -> "Captions sheet has no view group to add a row to");
                    return;
                }

                if (container instanceof ListView) {
                    ((ListView) container).setDivider(null);
                    ((ListView) container).setDividerHeight(0);
                }
                takeOutThePaintedRules(container);

                if (!carriesOurRows(container)) {
                    putTheGearInTheCorner(container);
                    container.addView(ours(createOwnCaptionsRow(container)));
                    container.addView(ours(createTranslationRow(container)));
                    Logger.printDebug(() -> "Added the language rows to the captions sheet");
                }

                // The sheet sets its title apart from the app's rows with a rule; with
                // those rows gone it is a line hanging over the rows added here.
                // From the sheet's own root: the rule under its title belongs to the
                // sheet around the fragment rather than to the fragment's own view.
                sheetView.post(() ->
                        takeOutTheRules(sheetsOwnRoot(sheetView), sheetView.getWidth()));
                // The sheet lays itself out again as it slides up, and a rule has no
                // size to be told by until it has been laid out at least once.
                if (firstTimeFor(sheetView)) sheetView.addOnLayoutChangeListener(
                        (view, left, top, right, bottom, wasLeft, wasTop, wasRight, wasBottom) ->
                                takeOutTheRules(sheetsOwnRoot(sheetView), sheetView.getWidth()));
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onBottomSheetCreated failure", ex);
        }
    }

    /**
     * Injection point. Called with the view of the captions menu the app builds out of a
     * list, right after the app has put its own footer in it.
     */
    public static void onCaptionsListCreated(View menuView) {
        try {
            if (menuView == null || !BetterCaptionsSettings.ENABLED.get()) return;

            menuView.post(() -> {
                ListView list = menuView.findViewById(
                        ResourceUtils.getIdentifier(ResourceType.ID, "bottom_sheet_list_view"));
                if (list == null) {
                    Logger.printDebug(() -> "The captions list has no list view");
                    return;
                }
                if (!firstTimeFor(list)) return;

                removeTheAppsFooter(list);
                hideTheAppsTrackRows(list);
                putTheGearInTheCorner(list);
                list.addFooterView(createOwnCaptionsRow(list), null, false);
                list.addFooterView(createTranslationRow(list), null, false);
                Logger.printDebug(() -> "Added the language rows to the captions list");
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onCaptionsListCreated failure", ex);
        }
    }

    /**
     * @return What the sheet calls itself, which is the only thing that tells one sheet
     *         from another: the rows themselves are whatever the server sent, and a list
     *         that has just been scrolled away from still holds the rows it last showed.
     *         The title is drawn above the list, so it is the text before it.
     */
    private static String sheetTitle(View sheetView) {
        ViewGroup container = findListContainer(sheetView);
        if (container == null) return "";

        List<CharSequence> rendered = new ArrayList<>();
        for (int index = 0; index < container.getChildCount(); index++) {
            View child = container.getChildAt(index);
            if (child.getClass().getName().endsWith("RecyclerView")) break;
            collectText(child, rendered);
        }
        return rendered.isEmpty() ? "" : rendered.get(0).toString();
    }

    /**
     * Leaves the sheet with the row that turns captions off and nothing else of the
     * app's own.
     *
     * The rows above it are the video's caption tracks and the languages to translate
     * them into, which is a second and a third way of choosing what the two rows this
     * patch adds already choose, in a shorter list. Below it are a switch for showing
     * captions while muted and a paragraph pointing at the phone's caption settings,
     * neither of which has anything to say about captions this patch draws.
     *
     * Litho lays its own children out and pays no attention to a hidden one, so hiding
     * alone leaves the gap where the row was. The group the rows sit in is an ordinary
     * view, though, and cutting it short at the last row left closes the gap.
     */
    private static void hideTheAppsCaptionSettings(ViewGroup rows) {
        // The rows are all the app's own, so the list holding them goes rather than each
        // of them: Litho lays its children out itself and leaves the room of a hidden one
        // behind, while the list around them is an ordinary view that takes none when it
        // is gone.
        View list = rows;
        while (list.getParent() instanceof View
                && !list.getClass().getName().endsWith("RecyclerView")) {
            list = (View) list.getParent();
        }

        if (list.getVisibility() != View.GONE) {
            list.setVisibility(View.GONE);
            Logger.printDebug(() -> "Took out the app's own caption rows");
        }
        hideTheRuleUnderThem(list);
    }

    /**
     * Takes out the rule the app draws between its own rows and what is under them. With
     * the rows gone it is a line across an otherwise empty sheet.
     */
    private static void hideTheRuleUnderThem(View list) {
        if (!(list.getParent() instanceof ViewGroup)) return;

        ViewGroup around = (ViewGroup) list.getParent();
        final int hairline = Dim.dp(4);

        for (int index = 0; index < around.getChildCount(); index++) {
            View child = around.getChildAt(index);
            if (child == list || child.getVisibility() == View.GONE) continue;

            // A rule is as wide as the sheet and a hair tall; nothing else in a sheet is
            // that shape.
            if (child.getHeight() > 0 && child.getHeight() <= hairline
                    && child.getWidth() > around.getWidth() / 2) {
                child.setVisibility(View.GONE);
                Logger.printDebug(() -> "Took out the rule under the app's caption rows");
            }
        }
    }

    private static void shrinkTo(View view, int height) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        // Laying out again on a height that is already set would never end.
        if (params == null || params.height == height) return;

        params.height = height;
        view.setLayoutParams(params);
    }

    /**
     * Leaves the list menu with the row that turns captions off and nothing else, the
     * way the sheet is left.
     *
     * Its rows come from an adapter rather than from the view tree, and the app reads
     * what was tapped by where it is in that list, so the rows stay where they are and
     * are given no height instead of being taken out.
     */
    private static void hideTheAppsTrackRows(ListView list) {
        ListAdapter adapter = list.getAdapter();
        if (adapter == null || adapter instanceof OnlyTheOffRowAdapter) return;

        list.setAdapter(new OnlyTheOffRowAdapter(adapter, appString("turn_off_subtitles")));
    }

    /**
     * Takes the app's paragraph about the phone's caption settings out of the list menu,
     * where it is a footer of the list rather than a row of it.
     */
    private static void removeTheAppsFooter(ListView list) {
        View text = list.findViewById(
                ResourceUtils.getIdentifier(ResourceType.ID, "bottom_sheet_footer_text"));
        if (text == null) return;

        final View footer = text.getParent() instanceof View ? (View) text.getParent() : text;
        list.removeFooterView(footer);
    }

    /**
     * @return The group holding the rows themselves, which the app puts inside its list.
     */
    @Nullable
    private static ViewGroup findRowContainer(View view) {
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;

        if (group.getClass().getName().endsWith("RecyclerView")) {
            // The rows are wrapped in one group of their own inside the list.
            if (group.getChildCount() == 1 && group.getChildAt(0) instanceof ViewGroup) {
                return (ViewGroup) group.getChildAt(0);
            }
            return group;
        }

        for (int i = 0; i < group.getChildCount(); i++) {
            ViewGroup found = findRowContainer(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * @return The view group holding the list of rows, which is the last ordinary view
     *         group on the way down before Litho takes over.
     */
    @Nullable
    private static ViewGroup findListContainer(View view) {
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;

        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getClass().getName().endsWith("RecyclerView")) return group;

            ViewGroup found = findListContainer(child);
            if (found != null) return found;
        }
        return null;
    }

    /**
     * The row for the video's own captions: which of its own tracks is on top, with a
     * switch. Tapping the row picks another of them; the switch turns the line on or off.
     */
    private static View createOwnCaptionsRow(ViewGroup parent) {
        View row = inflateRow(parent);
        TextView text = rowText(row);
        markWith(text, "yt_outline_closed_caption_vd_theme_24");
        text.setText(twoLines("Video's own captions", ownCaptionsValue()));

        Switch onOff = new Switch(parent.getContext());
        onOff.setChecked(BetterCaptionsSettings.OWN_CAPTIONS.get());
        onOff.setOnCheckedChangeListener((view, on) -> {
            BetterCaptionsSettings.OWN_CAPTIONS.save(on);
            BetterCaptionsOverlay.toggleCaptions(true);
            BetterCaptionsOverlay.refreshNow();
        });
        row.setOnClickListener(view -> showOwnTrackChooser(view.getContext(), text));
        return withSwitch(parent, row, onOff);
    }

    private static String ownCaptionsValue() {
        CaptionTracksRequest.Track shown = CaptionLines.shownOwnTrackOf(VideoInformation.getVideoId());
        return shown == null ? "" : shown.name;
    }

    /**
     * The row for the translation: what the video is translated into, opening the picker.
     */
    private static View createTranslationRow(ViewGroup parent) {
        View row = inflateRow(parent);
        TextView text = rowText(row);
        markWith(text, "yt_outline_translate_grey600_24");
        text.setText(twoLines("Translation", translationValue()));

        Switch onOff = new Switch(parent.getContext());
        onOff.setChecked(!currentTarget().isEmpty());
        onOff.setOnCheckedChangeListener((view, on) -> {
            final String videoId = VideoInformation.getVideoId();
            final String spoken = spokenLanguage();
            if (on) {
                final String target = CaptionLines.translations.lastPick(CaptionLines.appLanguage());
                if (spoken.isEmpty() || Translations.primary(target).equals(Translations.primary(spoken))) {
                    // Nothing to turn back on that this video is not already in: which
                    // language is for the picker to say.
                    onOff.setChecked(false);
                    showTranslationChooser(view.getContext(), text);
                    return;
                }
                CaptionLines.translations.choose(videoId, spoken, target,
                        CaptionLines.translations.always());
                BetterCaptionsOverlay.toggleCaptions(true);
            } else if (!spoken.isEmpty()) {
                CaptionLines.translations.choose(videoId, spoken, Translations.OFF,
                        CaptionLines.translations.always());
            }
            text.setText(twoLines("Translation", translationValue()));
            BetterCaptionsOverlay.refreshNow();
        });
        row.setOnClickListener(view -> showTranslationChooser(view.getContext(), text));
        return withSwitch(parent, row, onOff);
    }

    /**
     * @return The language the video on screen is spoken in, or empty while its track
     *         list has not come.
     */
    private static String spokenLanguage() {
        CaptionTracksRequest.Track spoken = CaptionLines.spokenTrackOf(VideoInformation.getVideoId());
        return spoken == null ? "" : spoken.languageCode;
    }

    private static String currentTarget() {
        final String spoken = spokenLanguage();
        return CaptionLines.translations.targetFor(VideoInformation.getVideoId(), spoken,
                CaptionLines.appLanguage());
    }

    private static String translationValue() {
        final String target = currentTarget();
        if (target.isEmpty()) return OFF_LABEL;

        final String name = CaptionLanguages.name(target);
        // A translation YouTube refused is a line that is not there, and the row says
        // so rather than naming a language that never appears.
        if (CaptionLines.lowerLanguage().isEmpty()
                && TimedTextRequest.translationRefused(VideoInformation.getVideoId(), target)) {
            return name + " · YouTube refused it";
        }
        return name;
    }

    private static final String OFF_LABEL = "Off";

    /**
     * Puts the app's own mark for what a row is about in front of it, where the app's
     * rows carry theirs, so the row's text starts where theirs does. In the app's text
     * colour, since one of the two marks only comes in grey.
     */
    private static void markWith(TextView text, String drawableName) {
        try {
            final int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, drawableName);
            if (id == 0) return;
            android.graphics.drawable.Drawable mark = text.getContext().getDrawable(id);
            if (mark == null) return;
            mark = mark.mutate();
            mark.setTint(ThemeUtils.getAppForegroundColor());
            mark.setBounds(0, 0, Dim.dp24, Dim.dp24);
            text.setCompoundDrawablesRelative(mark, null, null, null);
            text.setCompoundDrawablePadding(Dim.dp24);
            text.setPaddingRelative(Dim.dp16, text.getPaddingTop(), text.getPaddingEnd(),
                    text.getPaddingBottom());
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not mark a row with " + drawableName + ": " + ex);
        }
    }

    /**
     * @return A row's name with what it is set to under it, smaller and quieter, the way
     *         the app's own menus write a setting and its value.
     */
    private static CharSequence twoLines(String label, String value) {
        if (value.isEmpty()) return label;
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder(label)
                .append('\n');
        final int start = text.length();
        text.append(value);
        text.setSpan(new android.text.style.RelativeSizeSpan(0.85f), start, text.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final int foreground = ThemeUtils.getAppForegroundColor();
        text.setSpan(new android.text.style.ForegroundColorSpan(
                        android.graphics.Color.argb(0x99, android.graphics.Color.red(foreground),
                                android.graphics.Color.green(foreground),
                                android.graphics.Color.blue(foreground))),
                start, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /**
     * A row with two things to tap, laid out the way the phone's own settings lay one out
     * (a "two target" preference): the row's text opens what it leads to, and past a
     * short vertical rule the switch turns it on or off. Each answers a press with the
     * ripple the app's own rows show, so both read as something to tap.
     */
    private static View withSwitch(ViewGroup parent, View row, Switch onOff) {
        Context context = parent.getContext();
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.HORIZONTAL);
        wrapper.setGravity(Gravity.CENTER_VERTICAL);
        // Every row the same height, its text in the middle of it, the way a list's rows
        // are: left to its content, a two-line row and the row above it stood unevenly.
        wrapper.setMinimumHeight(Dim.dp(72));
        wrapper.addView(row, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        View rule = new View(context);
        rule.setBackgroundColor(withAlpha(ThemeUtils.getAppForegroundColor(), 0x33));
        LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(
                Dim.dp1, LinearLayout.LayoutParams.MATCH_PARENT);
        ruleParams.topMargin = Dim.dp16;
        ruleParams.bottomMargin = Dim.dp16;
        wrapper.addView(rule, ruleParams);

        // The switch's own target is the whole end of the row, not only the thumb.
        FrameLayout end = new FrameLayout(context);
        end.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        end.setMinimumWidth(Dim.dp(72));
        end.setBackground(pressRipple());
        end.setOnClickListener(view -> onOff.toggle());
        end.addView(onOff, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        wrapper.addView(end, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        return wrapper;
    }

    /**
     * @return The ripple a row answers a press with, in the app's own text colour so it
     *         shows on either theme.
     */
    private static android.graphics.drawable.Drawable pressRipple() {
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(
                        withAlpha(ThemeUtils.getAppForegroundColor(), 0x33)),
                null, new android.graphics.drawable.ColorDrawable(0xFFFFFFFF));
    }

    private static int withAlpha(int colour, int alpha) {
        return android.graphics.Color.argb(alpha, android.graphics.Color.red(colour),
                android.graphics.Color.green(colour), android.graphics.Color.blue(colour));
    }

    /**
     * Takes out the rules a list paints between its rows.
     *
     * A list draws them onto its own canvas rather than as views of their own, so there
     * is nothing in the tree to hide: what draws them has to be taken off the list. The
     * list is one of the app's own classes and its name changes with every build, so it
     * is asked for the methods every list of this kind has.
     */
    private static void takeOutThePaintedRules(View list) {
        // The rules are painted by whichever view actually holds the rows, and the group
        // the rows are added to is the one around it: asking the group hands back no such
        // method and nothing is taken out. So each list inside is asked as well.
        if (list instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) list;
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                if (child.getClass().getName().endsWith("RecyclerView")) {
                    takeOutThePaintedRules(child);
                }
            }
        }

        try {
            final java.lang.reflect.Method count =
                    list.getClass().getMethod("getItemDecorationCount");
            final java.lang.reflect.Method remove =
                    list.getClass().getMethod("removeItemDecorationAt", int.class);

            for (int index = (int) count.invoke(list) - 1; index >= 0; index--) {
                remove.invoke(list, index);
                Logger.printDebug(() -> "Took a painted rule off the captions sheet");
            }
        } catch (NoSuchMethodException ex) {
            // Not a list that paints its own rules.
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not take the painted rules off: " + ex);
        }
    }

    /**
     * @return The top of the sheet's own window, which is where the rule under its title
     *         is drawn. Where the sheet has no window of its own and sits in the page's,
     *         only the few groups around the sheet: the page underneath has thin bars of
     *         its own across the whole width, the player's time bar among them, and a
     *         sweep of the page would take those out along with the rule.
     */
    private static View sheetsOwnRoot(View sheetView) {
        View root = sheetView.getRootView();
        Activity page = null;
        for (Context at = sheetView.getContext(); at instanceof android.content.ContextWrapper; ) {
            if (at instanceof Activity) {
                page = (Activity) at;
                break;
            }
            at = ((android.content.ContextWrapper) at).getBaseContext();
        }
        if (page == null || page.getWindow() == null
                || root != page.getWindow().getDecorView()) {
            return root;
        }

        View around = sheetView;
        for (int depth = 0; depth < 3 && around.getParent() instanceof View; depth++) {
            around = (View) around.getParent();
        }
        Logger.printDebug(() -> "The captions sheet shares the page's window");
        return around;
    }

    /**
     * Takes out every rule drawn across the sheet: a rule is as wide as the sheet and a
     * hair tall, and nothing else in a sheet is that shape.
     */
    private static void takeOutTheRules(View view, int sheetWidth) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                takeOutTheRules(group.getChildAt(index), sheetWidth);
            }
            return;
        }

        if (view.getVisibility() != View.VISIBLE || view instanceof TextView) return;
        if (view.getHeight() > 0 && view.getHeight() <= Dim.dp(4)
                && view.getWidth() > sheetWidth / 2) {
            view.setVisibility(View.GONE);
            Logger.printDebug(() -> "Took a rule out of the captions sheet");
        }
    }

    /**
     * Takes the rule out of a row.
     *
     * The layout these rows are built from is the note the app ends a menu with, and it
     * carries a line above the note to set it apart from the menu. Read as a row, that
     * line is a stray rule across the sheet.
     */
    private static void takeOutTheRule(View row, View keep) {
        if (!(row instanceof ViewGroup)) return;

        ViewGroup group = (ViewGroup) row;
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (child == keep || child instanceof TextView) continue;
            if (child instanceof ViewGroup) {
                takeOutTheRule(child, keep);
                continue;
            }
            child.setVisibility(View.GONE);
        }
    }

    /**
     * @return An empty row, built from the layout the app's own menus end with so that it
     *         reads as part of the menu it is added to.
     */
    private static View inflateRow(ViewGroup parent) {
        View row = LayoutInflater.from(parent.getContext()).inflate(
                ResourceUtils.getIdentifierOrThrow(
                        ResourceType.LAYOUT, "bottom_sheet_list_fragment_footer"),
                parent, false);

        // That layout is meant for a note under a menu rather than for a row of one, so
        // it is drawn the way rows are: full strength, their size, and starting where
        // their names start rather than where their marks do.
        TextView text = rowText(row);
        text.setTextColor(ThemeUtils.getAppForegroundColor());
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        text.setPaddingRelative(Dim.dp48 + Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        takeOutTheRule(row, text);
        // The footer layout paints the line that sets a note apart from the menu above it
        // as a background, on the row and on the text inside it. The row answers a press
        // with a ripple instead, which is what says it can be tapped.
        row.setBackground(pressRipple());
        text.setBackground(null);
        return row;
    }

    private static TextView rowText(View row) {
        return row.findViewById(
                ResourceUtils.getIdentifier(ResourceType.ID, "bottom_sheet_footer_text"));
    }

    /**
     * A row that opens this patch's own settings screen directly - marked with the same
     * gear the app uses for its own settings entries, so it reads as "more settings" at a
     * glance rather than as one more line of text among the language rows above it.
     */
    /**
     * The way into this patch's own settings: the gear alone, in the sheet's own top
     * right corner, over the band its title sits in. It takes no row of its own -
     * a row would push the languages down the sheet for a mark that is only a way out
     * to the rest of the settings - so it is laid into the first frame above the list,
     * where a corner is exactly what the layout is for.
     *
     * @return Whether there was such a frame to lay it into.
     */
    private static boolean putTheGearInTheCorner(ViewGroup container) {
        FrameLayout corner = null;
        View walk = container;
        for (int depth = 0; depth < 6 && walk.getParent() instanceof ViewGroup; depth++) {
            ViewGroup parent = (ViewGroup) walk.getParent();
            if (parent instanceof FrameLayout) {
                corner = (FrameLayout) parent;
                break;
            }
            walk = parent;
        }
        if (corner == null) return false;
        if (carriesOurRows(corner)) return true;

        Context context = container.getContext();
        ImageView gear = new ImageView(context);
        gear.setImageResource(ResourceUtils.getIdentifierOrThrow(
                ResourceType.DRAWABLE, "yt_outline_gear_vd_theme_24"));
        gear.setContentDescription("Better captions settings");
        gear.setBackground(null);
        // Room around it to press, without the mark itself growing.
        gear.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        FrameLayout.LayoutParams placed = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        // Level with the sheet's own title. The gear is 24dp with 12dp of pressing room
        // around it, so this much off the top of the frame puts its middle where the
        // title's is - measured against the sheet as it renders, where a margin of 4dp
        // left it sitting a little above the words beside it.
        placed.topMargin = Dim.dp12;
        placed.setMarginEnd(Dim.dp4);
        gear.setLayoutParams(placed);
        gear.setOnClickListener(view -> openSettings(view.getContext()));
        corner.addView(ours(gear));
        Logger.printDebug(() -> "Put the settings gear in the sheet's corner");
        return true;
    }

    /**
     * Opens this patch's own settings screen, not the root of the settings it sits under.
     */
    private static void openSettings(Context context) {
        YouTubeActivityHook.openSettings(context, "morphe_better_captions_screen");
    }

    /**
     * Litho draws its text itself, so a row's text is not in the view tree. It is
     * reachable through Litho's own API, whose names survive obfuscation, but which is
     * not on the compile classpath.
     */
    private static void collectText(View view, List<CharSequence> into) {
        Class<?> type = view.getClass();
        final boolean isComponentHost = COMPONENT_HOST_CLASS.equals(type.getName())
                || (type.getSuperclass() != null
                && COMPONENT_HOST_CLASS.equals(type.getSuperclass().getName()));

        if (isComponentHost) {
            try {
                Object content = type.getMethod("getTextContent").invoke(view);
                if (content != null) {
                    Object items = content.getClass().getMethod("getTextItems").invoke(content);
                    if (items instanceof List) {
                        for (Object item : (List<?>) items) {
                            if (item != null) into.add(item.toString());
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not read Litho text: " + ex);
            }
        }

        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null) into.add(text);
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectText(group.getChildAt(i), into);
            }
        }
    }

    /**
     * @return One of the app's own words, or an empty string if this build has no such
     *         word.
     */
    private static String appString(String name) {
        try {
            final int id = ResourceUtils.getIdentifier(ResourceType.STRING, name);
            return id == 0 ? "" : Utils.getContext().getResources().getString(id);
        } catch (Exception ex) {
            Logger.printDebug(() -> "The app has no string named " + name);
            return "";
        }
    }

    /**
     * Opens the list of the video's own tracks: the automatic one YouTube made from its
     * audio, and any its creator wrote, in whatever language. The one picked is shown on
     * top for this video, and translations are made from it.
     *
     * @param row The own-captions row, told what was picked.
     */
    private static void showOwnTrackChooser(Context context, TextView row) {
        try {
            final String videoId = VideoInformation.getVideoId();
            final List<CaptionTracksRequest.Track> tracks = CaptionLines.ownTracksOf(videoId);
            if (tracks.isEmpty()) {
                Utils.showToastShort("This video's captions have not arrived yet");
                return;
            }
            final CaptionTracksRequest.Track shown = CaptionLines.shownOwnTrackOf(videoId);

            List<String> labels = new ArrayList<>(tracks.size());
            int selected = 0;
            for (int index = 0; index < tracks.size(); index++) {
                labels.add(tracks.get(index).name);
                if (tracks.get(index) == shown) selected = index;
            }

            SheetBottomDialog.DraggableLinearLayout layout =
                    SheetBottomDialog.createMainLayout(context, getDialogBackgroundColor());

            TextView title = new TextView(context);
            title.setText("Video's own captions");
            title.setTextSize(16);
            title.setTextColor(ThemeUtils.getAppForegroundColor());
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            titleParams.setMargins(Dim.dp12, Dim.dp16, 0, Dim.dp16);
            title.setLayoutParams(titleParams);
            layout.addView(title);

            ListView list = new ListView(context);
            CheckedListAdapter adapter = new CheckedListAdapter(context, labels);
            adapter.setSelectedPosition(selected);
            list.setAdapter(adapter);
            list.setDivider(null);
            list.setSelection(Math.max(0, selected - 2));
            layout.addView(list, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Math.min(Dim.pctHeight(45), Dim.dp(56) * tracks.size() + Dim.dp8)));

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, layout, ANIMATION_DURATION);

            list.setOnItemClickListener((parent, view, which, id) -> {
                CaptionLines.chooseOwnTrack(videoId, tracks.get(which));
                BetterCaptionsSettings.OWN_CAPTIONS.save(true);
                row.setText(twoLines("Video's own captions", ownCaptionsValue()));
                BetterCaptionsOverlay.toggleCaptions(true);
                BetterCaptionsOverlay.refreshNow();
                dialog.dismiss();
            });

            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the video's own tracks", ex);
        }
    }

    /**
     * Opens the translation picker as a bottom sheet, built the way the video quality
     * menu of the other patches is, so it slides up and reads like the sheet it was
     * opened from rather than like a system dialog.
     *
     * Off first, then the language of the app, then every other language. Under the list,
     * "Always for …": on, a pick is kept for every video spoken in the same language; off,
     * it is for this video only. The switch starts however it was last left.
     *
     * @param row The translation row, told what was picked.
     */
    private static void showTranslationChooser(Context context, TextView row) {
        try {
            final String videoId = VideoInformation.getVideoId();
            final String spoken = spokenLanguage();
            final String spokenName = spoken.isEmpty() ? "" : CaptionLanguages.name(spoken);

            List<CaptionLanguages.Choice> choices = CaptionLanguages.translationChoices(
                    spoken, CaptionLines.appLanguage(), OFF_LABEL);
            List<String> labels = new ArrayList<>(choices.size());
            for (CaptionLanguages.Choice choice : choices) labels.add(choice.label);

            final String current = currentTarget();
            int selected = 0;
            for (int index = 0; index < choices.size(); index++) {
                if (choices.get(index).code.equals(current)) selected = index;
            }

            SheetBottomDialog.DraggableLinearLayout layout =
                    SheetBottomDialog.createMainLayout(context, getDialogBackgroundColor());

            TextView title = new TextView(context);
            title.setText(spoken.isEmpty() ? "Translate into" : "Translate " + spokenName + " into");
            title.setTextSize(16);
            title.setTextColor(ThemeUtils.getAppForegroundColor());
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            titleParams.setMargins(Dim.dp12, Dim.dp16, 0, Dim.dp16);
            title.setLayoutParams(titleParams);
            layout.addView(title);

            ListView list = new ListView(context);
            CheckedListAdapter adapter = new CheckedListAdapter(context, labels);
            adapter.setSelectedPosition(selected);
            list.setAdapter(adapter);
            list.setDivider(null);
            list.setSelection(Math.max(0, selected - 2));
            // The switch has to stay in view under a list of well over a hundred
            // languages, so the list is given a share of the screen and scrolls in it.
            layout.addView(list, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.pctHeight(45)));

            // Until the video's language is known there is no language to keep a pick
            // for, so the pick is this video's alone and the switch is not offered.
            final Switch always = spoken.isEmpty() ? null : new Switch(context);
            if (always != null) {
                always.setText("Always for " + spokenName + " videos");
                always.setTextSize(15);
                always.setTextColor(ThemeUtils.getAppForegroundColor());
                always.setChecked(CaptionLines.translations.always());
                always.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp16);
                // Switched on its own, it keeps or lets go of what is picked now.
                always.setOnCheckedChangeListener((view, on) -> {
                    CaptionLines.translations.choose(videoId, spoken, currentTarget(), on);
                    BetterCaptionsOverlay.refreshNow();
                });
                layout.addView(always, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, layout, ANIMATION_DURATION);

            list.setOnItemClickListener((parent, view, which, id) -> {
                final String code = choices.get(which).code;
                CaptionLines.translations.choose(videoId, spoken, code,
                        always != null && always.isChecked());
                row.setText(twoLines("Translation", translationValue()));

                // Choosing a language is asking for captions.
                if (!code.isEmpty()) BetterCaptionsOverlay.toggleCaptions(true);

                BetterCaptionsOverlay.refreshNow();
                dialog.dismiss();
            });

            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the translation picker", ex);
        }
    }

    /**
     * The app's own list of caption tracks with everything but the row that turns
     * captions off given no height, so that what is left reads like the sheet does.
     */
    private static final class OnlyTheOffRowAdapter extends BaseAdapter implements ListAdapter {

        private final ListAdapter wrapped;
        private final String turnOff;

        OnlyTheOffRowAdapter(ListAdapter wrapped, String turnOff) {
            this.wrapped = wrapped;
            this.turnOff = turnOff;
        }

        @Override
        public int getCount() {
            return wrapped.getCount();
        }

        @Override
        public Object getItem(int position) {
            return wrapped.getItem(position);
        }

        @Override
        public long getItemId(int position) {
            return wrapped.getItemId(position);
        }

        @Override
        public boolean isEnabled(int position) {
            return keeps(position) && wrapped.isEnabled(position);
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
            View row = wrapped.getView(position, null, parent);
            if (keeps(position)) return row;

            View empty = new View(parent.getContext());
            empty.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                    android.widget.AbsListView.LayoutParams.MATCH_PARENT, 0));
            return empty;
        }

        private boolean keeps(int position) {
            if (turnOff.isEmpty()) return true;

            Object item = wrapped.getItem(position);
            return item != null && turnOff.contentEquals(labelOf(item));
        }

        /**
         * The rows are caption tracks, which name themselves in the language of the app
         * when asked for a plain string.
         */
        private static String labelOf(Object item) {
            final String label = String.valueOf(item);
            return label == null ? "" : label;
        }
    }

    /**
     * The object the app picks caption tracks with, which is what turns captions on.
     */
    private static WeakReference<Object> subtitleTracks = new WeakReference<>(null);

    /**
     * Injection point. Called with the object that holds the caption tracks of the video.
     */
    public static void rememberSubtitleTracks(Object tracks) {
        if (tracks != null) subtitleTracks = new WeakReference<>(tracks);
    }

    /**
     * Turns the captions of the video on, as picking a track in the app's own list would.
     *
     * The app draws nothing and reports nothing until a track is chosen, and this patch
     * follows it, so choosing a language here has to choose a track there as well. The
     * object that does it has a list of what the menu would show, the row that turns
     * captions off first and the tracks after it, and a way to pick one.
     */
    /**
     * Picks one of the app's caption tracks, as tapping a row of its own menu would.
     *
     * The list is the one that menu is built from: the entry that turns captions off
     * first, the tracks of the video after it.
     */
    static void chooseTrack(int which) {
        chooseTrack(which, null);
    }

    /**
     * Picks, in the app's own list, the track the upper line is showing, or its first
     * track where none of its rows is called that. Picking the first track alone turned
     * the app's captions to whatever it lists first, Arabic on a video listed that way,
     * which is then what the app remembers and shows by itself once this patch is off.
     */
    static void chooseTheShownTrack() {
        CaptionTracksRequest.Track shown = CaptionLines.shownOwnTrackOf(VideoInformation.getVideoId());
        chooseTrack(1, shown == null ? null : shown.name);
    }

    /**
     * @param named The row to pick by its name, or null for the row at {@code which};
     *              the row at {@code which} is also picked where none is called that.
     */
    private static void chooseTrack(int which, @Nullable String named) {
        try {
            final Object tracks = subtitleTracks.get();
            if (tracks == null) {
                Logger.printDebug(() -> "No caption tracks to turn on with");
                return;
            }

            List<?> menu = null;
            for (Method method : tracks.getClass().getMethods()) {
                if (method.getParameterTypes().length != 0) continue;
                if (!List.class.isAssignableFrom(method.getReturnType())) continue;

                Object answer = method.invoke(tracks);
                if (!(answer instanceof List) || ((List<?>) answer).isEmpty()) continue;

                // The list of the menu is the one that starts with the row that turns
                // captions off; the others are lists of something else.
                final String first = String.valueOf(((List<?>) answer).get(0));
                if (first.contains(appString("turn_off_subtitles"))) {
                    menu = (List<?>) answer;
                    break;
                }
            }

            if (menu == null || menu.size() <= which) {
                Logger.printDebug(() -> "The video has no caption track to pick");
                return;
            }

            int index = which;
            if (named != null) {
                for (int row = 1; row < menu.size(); row++) {
                    if (named.equals(String.valueOf(menu.get(row)).trim())) {
                        index = row;
                        break;
                    }
                }
            }
            final Object track = menu.get(index);
            for (Method method : tracks.getClass().getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length != 2) continue;
                if (!parameters[0].isInstance(track)) continue;
                if (parameters[1] != boolean.class) continue;

                method.invoke(tracks, track, true);
                Logger.printDebug(() -> "Picked the caption track " + track);
                // Picking a track from here does not go through the button the app tells
                // its caption state with, so the answer is taken from what was picked.
                return;
            }

            Logger.printDebug(() -> "Found no way to pick a caption track");
        } catch (Exception ex) {
            Logger.printException(() -> "Could not pick a caption track", ex);
        }
    }

    /**
     * Rows with a check mark on the chosen one, the same layout the other patches use
     * for their menus.
     */
    private static class CheckedListAdapter extends ArrayAdapter<String> {

        private int selectedPosition = -1;

        CheckedListAdapter(@NonNull Context context, @NonNull List<String> items) {
            super(context, 0, items);
        }

        void setSelectedPosition(int position) {
            selectedPosition = position;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = CustomDialogListPreference.createCheckedListItem(getContext());
            }

            ImageView check = view.findViewById(ID_MORPHE_CHECK_ICON);
            View placeholder = view.findViewById(ID_MORPHE_CHECK_ICON_PLACEHOLDER);
            TextView text = view.findViewById(ID_MORPHE_ITEM_TEXT);

            text.setText(getItem(position));
            final boolean selected = position == selectedPosition;
            check.setVisibility(selected ? View.VISIBLE : View.GONE);
            placeholder.setVisibility(selected ? View.GONE : View.INVISIBLE);

            return view;
        }
    }

    private BetterCaptionsMenu() {
    }
}
