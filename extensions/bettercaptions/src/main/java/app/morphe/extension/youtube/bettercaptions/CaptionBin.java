package app.morphe.extension.youtube.bettercaptions;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

import app.morphe.extension.shared.ui.Dim;

/**
 * Where a line is dropped to turn it off.
 *
 * On screen only while a line is being carried - an always-present bin over the video
 * would be one more thing in the way of watching it - and it says so by moving: it comes
 * in from the edge it lives on, opens its lid when the line is over it so that letting go
 * there is plainly what happens next, and shuts it on what it is given. A thing that appears
 * and vanishes between two frames reads as a glitch; a thing that arrives reads as an
 * offer.
 */
final class CaptionBin {

    private static final int BACKGROUND_COLOR = 0xCC000000;

    /**
     * What the bin turns while the line is over it: the colour of the thing about to
     * happen, so that letting go is never a guess.
     */
    private static final int READY_COLOR = 0xE6C62828;

    private static final int MARK_COLOR = 0xFFFFFFFF;

    /** How far from the edge the bin sits, in from the thumb carrying a line. */
    private static final int MARGIN_DIP = 12;

    private static final int SIZE_DIP = 48;

    /**
     * How far out the bin starts, and ends up again as it leaves: it belongs to the edge
     * it sits against, so that is where it comes from.
     */
    private static final int SLIDE_DIP = 28;

    /** Arriving is slower than leaving: an offer is made, a leaving is just over. */
    private static final long ARRIVE_MILLISECONDS = 220;
    private static final long LEAVE_MILLISECONDS = 130;
    private static final long READY_MILLISECONDS = 140;
    private static final long SWALLOW_MILLISECONDS = 280;

    /** How much bigger the bin gets while the line is over it. */
    private static final float READY_SCALE = 1.25f;

    private final TrashCan view;
    private final SquircleDrawable background = new SquircleDrawable(Dim.dp12)
            .setColor(BACKGROUND_COLOR);

    /**
     * Taking the bin off the screen once it has gone.
     *
     * On a timer of its own rather than on the end of the animation that fades it: an
     * animation that is cancelled - and anything touching the view again cancels it -
     * never runs its end, and the bin was then invisible but still there, still holding
     * the drop it could no longer be seen to hold.
     */
    private final Runnable hide = this::hideNow;

    private ValueAnimator colouring;
    private boolean ready;
    private boolean leaving;

    CaptionBin(Context context) {
        view = new TrashCan(context);
        view.setColor(MARK_COLOR);
        view.setContentDescription("Drop a caption here to turn it off");
        view.setPadding(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        view.setBackground(background);
        view.setVisibility(View.GONE);
        view.setLayoutParams(new FrameLayout.LayoutParams(
                Dim.dp(SIZE_DIP), Dim.dp(SIZE_DIP)));
    }

    View view() {
        return view;
    }

    /**
     * Brings the bin in, against the far edge of the player and halfway down the part of
     * it that can be seen: the lines run across the picture and are carried up and down,
     * so the one place never under the line being moved is the side.
     *
     * @param seenTop    The top of the part of the overlay actually on screen.
     * @param seenBottom The bottom of it.
     */
    void arrive(FrameLayout overlay, int seenTop, int seenBottom) {
        // Asked before anything is changed: a bin already on screen is simply put where
        // it belongs, and only one arriving from nowhere comes in.
        final boolean alreadyShowing = view.getVisibility() == View.VISIBLE && !leaving;

        leaving = false;
        view.removeCallbacks(hide);
        view.setOpen(false, false);
        view.setVisibility(View.VISIBLE);
        // Brought forward first and placed after: bringing a view forward lays the
        // group out again, and a layout puts a child back where its own layout params
        // say - which for this one is the corner it was added at, wiping the place it
        // was just given. Placed first, the bin sat against the near edge of the
        // player rather than the far one.
        view.bringToFront();
        place(overlay, seenTop, seenBottom);
        setReady(false, false);

        if (alreadyShowing) return;

        view.setAlpha(0f);
        view.setScaleX(0.6f);
        view.setScaleY(0.6f);
        view.setTranslationX(Dim.dp(SLIDE_DIP));

        view.animate().cancel();
        view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                // A touch past its place and back: the bin lands rather than stopping
                // dead, which is what tells the eye it just arrived.
                .setInterpolator(new OvershootInterpolator(1.8f))
                .setDuration(ARRIVE_MILLISECONDS)
                .start();
    }

    /**
     * Takes the bin away again, the line having been put down somewhere else.
     */
    void leave() {
        if (view.getVisibility() != View.VISIBLE || leaving) return;
        leaving = true;
        setReady(false, true);

        view.animate().cancel();
        view.animate()
                .alpha(0f)
                .scaleX(0.7f)
                .scaleY(0.7f)
                .translationX(Dim.dp(SLIDE_DIP) / 2f)
                .setInterpolator(new AccelerateInterpolator())
                .setDuration(LEAVE_MILLISECONDS)
                .start();
        view.removeCallbacks(hide);
        view.postDelayed(hide, LEAVE_MILLISECONDS);
    }

    /**
     * Takes the line it was given: the bin swells as it accepts it and then goes down to
     * nothing, so that the line disappearing has somewhere to have gone.
     */
    void swallow() {
        if (view.getVisibility() != View.VISIBLE) return;
        leaving = true;

        // Taken in, and then the lid comes down on it.
        view.setOpen(true, true);
        view.postDelayed(() -> view.setOpen(false, true), SWALLOW_MILLISECONDS / 3);

        view.animate().cancel();
        view.animate()
                .scaleX(READY_SCALE * 1.15f)
                .scaleY(READY_SCALE * 1.15f)
                .setInterpolator(new DecelerateInterpolator())
                .setDuration(SWALLOW_MILLISECONDS / 3)
                .withEndAction(() -> view.animate()
                        .alpha(0f)
                        .scaleX(0.2f)
                        .scaleY(0.2f)
                        .setInterpolator(new AccelerateInterpolator(1.5f))
                        .setDuration(SWALLOW_MILLISECONDS * 2 / 3)
                        .start())
                .start();
        view.removeCallbacks(hide);
        view.postDelayed(hide, SWALLOW_MILLISECONDS);
    }

    private void hideNow() {
        view.removeCallbacks(hide);
        view.animate().cancel();
        view.setVisibility(View.GONE);
        view.setAlpha(1f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationX(0f);
        view.setOpen(false, false);
        leaving = false;
        setReady(false, false);
    }

    /**
     * Whether the line being carried is over the bin right now, which the bin shows by
     * swelling and turning the colour of what letting go would do.
     */
    void setReady(boolean over, boolean animated) {
        if (ready == over) return;
        ready = over;

        // The lid: a bin that opens as the line comes to it says what letting go does
        // better than any amount of colour.
        view.setOpen(over, view.getVisibility() == View.VISIBLE);

        final int wanted = over ? READY_COLOR : BACKGROUND_COLOR;
        if (colouring != null) colouring.cancel();

        if (!animated || view.getVisibility() != View.VISIBLE) {
            background.setColor(wanted);
            return;
        }

        colouring = ValueAnimator.ofObject(new ArgbEvaluator(),
                over ? BACKGROUND_COLOR : READY_COLOR, wanted);
        colouring.setDuration(READY_MILLISECONDS);
        colouring.addUpdateListener(step -> background.setColor((int) step.getAnimatedValue()));
        colouring.start();

        if (leaving) return;
        view.animate().cancel();
        view.animate()
                .scaleX(over ? READY_SCALE : 1f)
                .scaleY(over ? READY_SCALE : 1f)
                .translationX(0f)
                .alpha(1f)
                .setInterpolator(new OvershootInterpolator(2.2f))
                .setDuration(READY_MILLISECONDS)
                .start();
    }

    /**
     * @return Whether a point on the screen is over the bin.
     *
     *         Measured against where the bin is laid out rather than where it is drawn:
     *         it swells while a line is over it, and a target that grows as it is
     *         approached would move its own edge out from under the finger.
     */
    boolean holds(int screenX, int screenY) {
        if (view.getVisibility() != View.VISIBLE || leaving) return false;

        View parent = (View) view.getParent();
        if (parent == null) return false;

        final int[] where = new int[2];
        parent.getLocationOnScreen(where);
        // Where the bin was laid out, not where it is drawn: it swells while a line is
        // over it, and getLocationOnScreen carries that swelling, so the target grew
        // out from under the finger that reached it and shrank back the moment it was
        // lost - which is a bin flickering between open and shut at its own edge.
        final int left = where[0] + view.getLeft();
        final int top = where[1] + view.getTop();

        // Generous by half the bin again on every side: the point being tested is the
        // middle of a line that is wider than the bin, and asking for the exact overlap
        // of a big thing on a small one is asking for a drop that never lands. Wider
        // again once the line is over it, so a finger wavering on the line itself does
        // not open and shut the lid over and over: it takes more to leave than it took
        // to arrive.
        final int size = Math.max(view.getWidth(), view.getHeight());
        final int slack = ready ? size * 3 / 4 : size / 2;

        return screenX >= left - slack && screenX <= left + view.getWidth() + slack
                && screenY >= top - slack && screenY <= top + view.getHeight() + slack;
    }

    /**
     * Where the bin belongs, said in layout rather than in coordinates.
     *
     * Set with setX/setY it did not stay put: bringing the view forward lays the group
     * out again, and a layout puts every child back where its own layout params say -
     * which for this one was the corner it was added at, so the bin sat against the near
     * edge of the player however carefully it had just been placed. Asked for by gravity
     * and margins, every layout puts it in the same place instead.
     */
    private void place(FrameLayout overlay, int seenTop, int seenBottom) {
        final int size = Dim.dp(SIZE_DIP);
        final int middle = (Math.max(seenTop, 0) + Math.min(seenBottom, overlay.getHeight())) / 2;

        FrameLayout.LayoutParams where = new FrameLayout.LayoutParams(
                size, size, Gravity.END | Gravity.TOP);
        where.setMarginEnd(Dim.dp(MARGIN_DIP));
        where.topMargin = Math.max(0, middle - size / 2);
        view.setLayoutParams(where);
    }
}
