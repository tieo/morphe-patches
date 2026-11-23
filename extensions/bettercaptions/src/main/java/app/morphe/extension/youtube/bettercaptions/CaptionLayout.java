package app.morphe.extension.youtube.bettercaptions;

import android.graphics.Paint;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;


import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * How much room a caption line keeps, and which of the four slots the second line sits
 * in.
 *
 * The lines are drawn over the player, the way the app draws its own captions. Nothing
 * about the player is moved or resized for them.
 */
public final class CaptionLayout {

    /**
     * Space between two lines sharing an edge, and between a line and its edge.
     */
    public static final int LINE_GAP_DIP = 2;
    public static final int EDGE_MARGIN_DIP = 10;

    /**
     * How many lines of text a caption keeps room for. A sentence wraps to two about as
     * often as it fits on one, and room that came and went with it would move the video
     * on every subtitle.
     */
    public static final int LINES_PER_CAPTION = 2;

    /**
     * @return Where the second line goes. Two lines never share a slot; if the settings
     *         ever say so, one moves aside.
     */
    public static CaptionSlot secondSlot(CaptionSlot spokenSlot) {
        CaptionSlot slot = BetterCaptionsSettings.SECOND_SLOT.get();
        return slot == spokenSlot ? slot.otherRow() : slot;
    }

    /**
     * Moves a line to the slot it was dropped nearest, saving the result to
     * {@link BetterCaptionsSettings#SLOT}/{@link BetterCaptionsSettings#SECOND_SLOT} -
     * shared between the settings preview and the live player, since a line dragged
     * over the video is dropped exactly the same way one dragged in the preview is.
     *
     * Dropping one where the other already is means one of two things. From the other
     * edge, it means "put me here too": the two then stack against this edge, the
     * newcomer taking the row that is free. From the same edge, there is nowhere else
     * to mean, so the two change places.
     *
     * @param spoken   Whether the line dropped is the spoken (upper, first-language)
     *                 line rather than the second.
     * @param fractionY Where it was dropped, as a fraction of its parent's height.
     */
    public static void dropped(boolean spoken, float fractionY) {
        final boolean top = fractionY < 0.5f;
        // Within an edge, the half nearer the edge is the first row.
        final boolean firstRow = top ? fractionY < 0.25f : fractionY < 0.75f;
        final CaptionSlot chosen = CaptionSlot.of(top, firstRow);

        final CaptionSlot mine = spoken
                ? BetterCaptionsSettings.SLOT.get()
                : BetterCaptionsSettings.SECOND_SLOT.get();
        final CaptionSlot theirs = spoken
                ? BetterCaptionsSettings.SECOND_SLOT.get()
                : BetterCaptionsSettings.SLOT.get();

        CaptionSlot wanted = chosen;
        if (chosen == theirs) {
            if (mine.isTop() == chosen.isTop()) {
                // Both already at this edge: swap, which is the only move left.
                if (spoken) BetterCaptionsSettings.SECOND_SLOT.save(mine);
                else BetterCaptionsSettings.SLOT.save(mine);
            } else {
                // Coming from the other edge: join it rather than push it away.
                wanted = chosen.otherRow();
            }
        }

        if (spoken) BetterCaptionsSettings.SLOT.save(wanted);
        else BetterCaptionsSettings.SECOND_SLOT.save(wanted);
    }

    /**
     * The ids of the player's own views. An id never changes while the app runs, and
     * looking one up by name is a search of the app's whole resource table, which these
     * questions used to make several times on every frame.
     */
    private static final String PLAY_BUTTON = "player_control_play_pause_replay_button";
    private static final String CONTROLS_GROUP = "controls_layout";
    private static final java.util.Map<String, Integer> ids = new java.util.HashMap<>();

    private static int id(String name) {
        Integer known = ids.get(name);
        if (known == null) {
            known = ResourceUtils.getIdentifier(ResourceType.ID, name);
            ids.put(name, known);
        }
        return known;
    }

    /**
     * The play button last found, and when. Finding it is a walk of the whole window,
     * so the one found is asked for again as long as it is still in the same window,
     * and looked for afresh at most once a second besides: a player built anew in the
     * same window is then picked up within a second rather than on the next frame.
     */
    private static java.lang.ref.WeakReference<View> playButtonRef =
            new java.lang.ref.WeakReference<>(null);
    private static long playButtonFoundAt;
    private static final long FIND_THE_PLAY_BUTTON_AGAIN_MILLISECONDS = 1000;

    @Nullable
    private static View playButton(View root) {
        final long now = android.os.SystemClock.uptimeMillis();
        View known = playButtonRef.get();
        if (known != null && known.isAttachedToWindow() && known.getRootView() == root
                && now - playButtonFoundAt < FIND_THE_PLAY_BUTTON_AGAIN_MILLISECONDS) {
            return known;
        }

        final int playId = id(PLAY_BUTTON);
        View found = playId == 0 ? null : root.findViewById(playId);
        playButtonRef = new java.lang.ref.WeakReference<>(found);
        playButtonFoundAt = now;
        return found;
    }

    /**
     * @return Whether the player is showing its own buttons, which the captions stand
     *         clear of and never take a tap from. Only asked on the main thread.
     */
    public static boolean controlsShowing(View anyViewInThePlayer) {
        try {
            View root = anyViewInThePlayer.getRootView();

            // The play button is only on screen while the buttons are, whereas the group
            // holding them stays where it is and fades.
            View control = playButton(root);
            String name = PLAY_BUTTON;
            if (control == null) {
                final int groupId = id(CONTROLS_GROUP);
                control = groupId == 0 ? null : root.findViewById(groupId);
                name = CONTROLS_GROUP;
            }
            if (control == null) return false;

            final boolean showing = shownAlpha(control) > 0.4f;
            if (showing != controlsWereShowing) {
                controlsWereShowing = showing;
                final String which = name;
                Logger.printDebug(() -> "The player's buttons are "
                        + (showing ? "on screen" : "away") + " (" + which + ")");
            }
            return showing;
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean controlsWereShowing;

    /**
     * @return How solid a view is drawn, which is its own alpha through those of the
     *         groups it sits in: the player fades its buttons as a whole, and a button
     *         inside a group that has faded away is away with it.
     */
    private static float shownAlpha(View view) {
        float shown = 1f;
        for (View at = view; at != null; ) {
            if (at.getVisibility() != View.VISIBLE) return 0f;
            shown *= at.getAlpha();
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        return shown;
    }

    /**
     * @return The group the player draws its buttons in, or null before it has one. Only
     *         asked on the main thread.
     */
    @Nullable
    public static View controls(View anyViewInThePlayer) {
        try {
            View play = playButton(anyViewInThePlayer.getRootView());
            if (play == null) return null;

            // Taken from the play button upwards rather than looked up by name: the app
            // gives the same name to the bar it floats over the page while scrolling, and
            // that one is found first. The group above the button holds the title, the
            // buttons and the time bar, and sits inside the group the captions are drawn
            // in rather than around it.
            final int groupId = id(CONTROLS_GROUP);
            for (View at = play; at != null; ) {
                if (groupId != 0 && at.getId() == groupId) return at;
                at = at.getParent() instanceof View ? (View) at.getParent() : null;
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * The room one caption keeps, whatever it happens to say.
     */
    public static int slotHeight(int textSizeSp) {
        return LINES_PER_CAPTION * lineHeight(textSizeSp)
                + 2 * Dim.dp(CaptionLineView.PADDING_VERTICAL_DIP);
    }

    private static final Paint measuring = new Paint();

    private static int lineHeight(int textSizeSp) {
        measuring.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, textSizeSp,
                android.content.res.Resources.getSystem().getDisplayMetrics()));

        Paint.FontMetrics metrics = measuring.getFontMetrics();
        return Math.round(metrics.descent - metrics.ascent + metrics.leading);
    }




    /**
     * The fraction of its parent a line was dragged to, which is all a drop needs to
     * know: it says which of the four slots was meant.
     */
    public static float fractionY(int playerHeight, int lineHeight, int y) {
        if (playerHeight <= 0) return 0.9f;
        return Math.max(0f, Math.min(1f, (y + lineHeight / 2f) / playerHeight));
    }

    private CaptionLayout() {
    }
}
