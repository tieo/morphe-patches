package app.morphe.extension.youtube.bettercaptions;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.Gravity;
import android.text.Layout;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * One line of captions: the text, its backdrop, and the dragging.
 *
 * The same view is used in the player and in the settings preview, so what is arranged
 * in the settings is literally the thing that appears over the video.
 *
 * Dragging is deliberately not always live. The lines sit over the video, and a view
 * that swallows touches would break tapping the video to bring up the controls, so a
 * line only becomes draggable once it is told to be, which the player does while its
 * controls are on screen and the preview does permanently.
 */
public final class CaptionLineView extends TextView {

    /**
     * Told where the line was dropped, in fractions of its parent.
     */
    public interface OnMoved {
        void moved(float fractionY);
    }

    /**
     * Told that the line was touched without being moved.
     */
    public interface OnTapped {
        void tapped();
    }

    /**
     * Told which word of the caption was tapped, so that it can be looked up.
     */
    public interface OnWordTapped {
        /**
         * @param word     The word, without the punctuation around it.
         * @param position How many words of the line come before it, which tells a word
         *                 that appears twice in the line from itself.
         * @param videoMs  Where the video was when the finger came down on the word, or
         *                 -1 where the player could not say.
         */
        void tapped(String word, int position, long videoMs);
    }

    /**
     * How many lines a caption may take before it is shrunk to fit rather than growing
     * further.
     */
    private static final int LINES_AT_MOST = CaptionLayout.LINES_PER_CAPTION;

    private static final int CORNER_RADIUS_DIP = 12;
    private static final int PADDING_HORIZONTAL_DIP = 8;
    static final int PADDING_VERTICAL_DIP = 3;
    private static final int SELECTION_STROKE_DIP = 2;
    private static final int SELECTION_COLOR = 0xFF4C8DFF;

    private boolean draggable;
    private OnMoved onMoved;
    private OnTapped onTapped;
    private OnWordTapped onWordTapped;

    private int backdropOpacityPercent;
    private boolean selected;

    private float touchStartX;
    private float touchStartY;
    private int viewStartX;
    private int viewStartY;
    private boolean dragging;

    /**
     * Where the video was when the finger last came down on this line. The tap only
     * counts once the finger lifts, and the pause it asks for lands a few hundred
     * milliseconds after that, by which time the word that was tapped has been said and
     * the video has moved on to the next.
     */
    private long videoAtTouchMs = -1;
    private final int touchSlop;

    /**
     * Whether dragging only starts after a long press rather than on the very first
     * move - the live player's own lines need this, since a short tap there is a word
     * being looked up, and the settings preview's do not, since nothing else there
     * wants a short tap.
     */
    private boolean requireLongPressToDrag;
    private boolean armedForDrag;

    /**
     * How long a still-enough touch has to be held before it counts as "meant to drag",
     * not looked up from {@link android.view.GestureDetector.SimpleOnGestureListener
     * #onLongPress} - that fires on its own timer too, but cancels itself the moment the
     * touch moves past its own, quite tight, internal slop, before the timer completes.
     * A real finger starting a drag is essentially never still enough for that: pressing
     * and then moving into the drag has natural tremor that trips GestureDetector's own
     * cancellation well before {@link android.view.ViewConfiguration#getLongPressTimeout()}
     * elapses, so the drag never armed, {@code requestDisallowInterceptTouchEvent} was
     * never asked for, and the touch fell straight through to whatever the player does
     * with a drag of its own - on this app, swiping down dismisses the player, so a
     * downward attempt to drag a caption dragged the whole video down instead. Timed by
     * hand here instead, cancelled only once the touch has moved a real, deliberate
     * distance away (see {@link #armCancelSlop}), not merely jittered.
     *
     * Held past the platform's own long-press time rather than for anything shorter. At
     * 350ms the buzz that says the drag is armed arrived while moving still did nothing
     * on a real phone, and only a wait past that point let the line be moved - measured
     * by hand on the device, where a real finger's touch stream and the player's own
     * long-press are both in play, neither of which a dispatched gesture reproduces. The
     * cue now comes after everything the player itself makes of a held touch, so that
     * feeling it means the line really can be moved.
     */
    private static final int ARM_DELAY_MILLISECONDS =
            android.view.ViewConfiguration.getLongPressTimeout() + 100;

    /**
     * How far a touch may drift during the hold before it reads as a swipe rather than
     * an unsteady long-press - well past ordinary tremor, several times
     * {@link #touchSlop} itself (the threshold a plain tap-vs-drag decision uses
     * elsewhere, too tight to survive a real hold).
     */
    private final int armCancelSlop;

    private final Runnable armForDrag = () -> {
        armedForDrag = true;
        carrying(true);
        // From here on this touch belongs to this line rather than to whatever the
        // player would otherwise make of it moving: over the windowed player a
        // downward drag is its own swipe to dismiss, and an ancestor that takes the
        // gesture mid-stream leaves the line sitting where it started. The claim is
        // made as the drag arms rather than on the first move after it, because the
        // arming happens on this timer: by the time any move arrives it has already
        // happened, so a move that checked whether it had just armed never saw it and
        // the claim was never actually made.
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
    };

    private final android.view.GestureDetector tapDetector;

    public CaptionLineView(Context context) {
        super(context);
        touchSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        armCancelSlop = touchSlop * 3;
        tapDetector = new android.view.GestureDetector(context,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapUp(MotionEvent event) {
                        if (onWordTapped == null) return false;
                        final TappedWord word = wordAt(event.getX(), event.getY());
                        if (word == null) return false;
                        onWordTapped.tapped(word.word, word.position, videoAtTouchMs);
                        return true;
                    }
                });

        // Every text this line is given from here on is held as a Spannable, so the word
        // being said can be marked by moving one span on it (see setHighlight) rather
        // than by building the text again.
        setText("", BufferType.SPANNABLE);
        setGravity(Gravity.CENTER);
        setShadowLayer(3, 0, 0, Color.BLACK);
        // Two lines, which is what a caption is cut to hold: a taller box eats the
        // picture on a phone held upright, where the player is a band across the top.
        setMaxLines(LINES_AT_MOST);
        setPadding(
                dip(PADDING_HORIZONTAL_DIP), dip(PADDING_VERTICAL_DIP),
                dip(PADDING_HORIZONTAL_DIP), dip(PADDING_VERTICAL_DIP));
        setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /**
     * The size this line is drawn at, which is also what its room was worked out from.
     */
    public int textSizeSp() {
        return textSizeSp;
    }

    private int textSizeSp;

    /**
     * @param textSizeSp Size of the text.
     * @param textColor  Colour of the text.
     * @param backdropOpacityPercent How opaque the box behind the text is, 0 for none.
     */
    public void applyStyle(int textSizeSp, int textColor, int backdropOpacityPercent) {
        this.textSizeSp = textSizeSp;

        // Shrinks a sentence that would need a third line rather than cutting it off,
        // down to two thirds of the size asked for; below that it would be unreadable
        // and the end is dropped instead.
        setAutoSizeTextTypeUniformWithConfiguration(
                Math.max(8, textSizeSp * 2 / 3), textSizeSp, 1, TypedValue.COMPLEX_UNIT_SP);
        setTextColor(textColor);
        // Room for two lines whatever this caption says: the box is anchored at its foot,
        // so one that grew from one line to two would push its own top up the picture and
        // drop back down at the next caption.
        setMinHeight(CaptionLayout.slotHeight(textSizeSp));
        this.backdropOpacityPercent = backdropOpacityPercent;
        updateBackdrop();
    }

    /**
     * The word being read turns this colour - the same yellow the second line already
     * uses, so a viewer used to that reads it as "the other language" the same way here.
     */
    private static final int HIGHLIGHT_TEXT_COLOR = 0xFFFFE082;

    /**
     * A faint backdrop behind whichever word is being read - thinner than the line's own
     * (a word inside a line already boxed, not a box of its own). A
     * {@link android.text.style.ReplacementSpan} that draws its own rounded box was tried
     * first, but its width does not always agree with what the line's own wrapping
     * decided the word's width was, and the mismatch (worse, and different, every video
     * this was checked against) meant the word itself sometimes drew twice - once in
     * place, once again spilling onto a line of its own below. A
     * {@link android.text.style.BackgroundColorSpan} was tried next, since it measures
     * exactly the same way the surrounding text does and so cannot disagree - but it can
     * only paint a flat rectangle, not a rounded one. Painted instead in {@link #onDraw}
     * itself, after the line has already finished wrapping and measuring: the shape is
     * read back out of {@link #getLayout()}, which by then holds the wrap's real answer,
     * so there is nothing left for a shape drawn from it to disagree with.
     */
    private static final int HIGHLIGHT_BACKDROP_COLOR = 0x40FFFFFF;

    private static final int HIGHLIGHT_CORNER_RADIUS_DIP = 4;
    private static final int HIGHLIGHT_PADDING_HORIZONTAL_DIP = 2;
    private static final int HIGHLIGHT_PADDING_VERTICAL_DIP = 1;

    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path highlightPath = new Path();
    private final RectF highlightRect = new RectF();

    private int highlightStart = -1;
    private int highlightEnd = -1;
    /**
     * Same as {@link #highlightStart}, except moved past a leading space {@link #onDraw}
     * paints from - see the note in {@link #setHighlight} on why that space is excluded.
     */
    private int highlightDrawStart = -1;

    private long lastHighlightChangeRealtime = -1;

    /**
     * Picks out one word of whatever this line is currently showing, replacing whatever
     * was picked out before. Range is character offsets into the current text; either
     * bound out of range, or a range with nothing in it, clears the highlight instead.
     */
    public void setHighlight(int charStart, int charEnd) {
        final boolean valid = charStart >= 0 && charEnd > charStart && charEnd <= length();
        final int newStart = valid ? charStart : -1;
        final int newEnd = valid ? charEnd : -1;
        if (newStart == highlightStart && newEnd == highlightEnd) return;

        // Real time this word held the highlight for, and which word it was - a plain
        // grep of logcat for "highlight held" after a report of a word skipped or held
        // too long is enough to see the real sequence, without needing the device itself.
        final long now = android.os.SystemClock.elapsedRealtime();
        final long heldFor = lastHighlightChangeRealtime < 0 ? -1 : now - lastHighlightChangeRealtime;
        final CharSequence beforeChange = getText();
        Logger.printDebug(() -> "highlight held " + heldFor + "ms: \""
                + (highlightStart >= 0 && beforeChange != null && highlightEnd <= beforeChange.length()
                    ? beforeChange.subSequence(highlightStart, highlightEnd) : "")
                + "\", next: \"" + (valid ? getText().subSequence(newStart, newEnd) : "") + "\"");
        lastHighlightChangeRealtime = now;

        highlightStart = newStart;
        highlightEnd = newEnd;

        // The one span moved on the text already shown, rather than the text built again
        // with a span on it. Building it again set new text three times a second, and
        // each time the line was laid out again and its size worked out afresh for a
        // change that is only a colour. A colour does not change how a line measures, so
        // moving the span only redraws it. One span, always the same one, also cannot be
        // left behind on a word the way copying the text with its spans once left every
        // word the highlight had ever been on marked at once.
        CharSequence current = getText();
        if (!(current instanceof Spannable)) return;
        Spannable text = (Spannable) current;
        text.removeSpan(highlightColour);
        if (valid) {
            // An auto-generated track's own word boundaries include the word's leading
            // space (see TimedTextRequest's word timing) - real for telling one word from
            // the next, but painting it would highlight a sliver of the gap before the
            // word rather than the word itself.
            final int spanStart = Character.isWhitespace(text.charAt(charStart))
                    ? charStart + 1 : charStart;
            highlightDrawStart = spanStart;
            text.setSpan(highlightColour, spanStart, charEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            highlightDrawStart = -1;
        }
        // The backdrop behind the word is painted in onDraw, which a span change alone
        // does not ask for.
        invalidate();
    }

    /** The colour of the word being said, moved from word to word rather than made anew. */
    private final ForegroundColorSpan highlightColour = new ForegroundColorSpan(HIGHLIGHT_TEXT_COLOR);

    @Override
    protected void onDraw(Canvas canvas) {
        drawHighlightBackdrop(canvas);
        super.onDraw(canvas);
    }

    /**
     * Paints the current highlight's own squircle, reading its shape back out of
     * {@link #getLayout()} rather than out of a span, so it can be rounded without
     * having to agree with the wrap/measure pass the way a span painting itself would
     * (see the note on {@link #HIGHLIGHT_BACKDROP_COLOR}). Runs before
     * {@link TextView#onDraw}, so the text itself draws on top of it.
     */
    private void drawHighlightBackdrop(Canvas canvas) {
        if (highlightDrawStart < 0 || highlightEnd <= highlightDrawStart) return;
        final Layout layout = getLayout();
        if (layout == null) return;

        final float insetX = dip(HIGHLIGHT_PADDING_HORIZONTAL_DIP);
        final float insetY = dip(HIGHLIGHT_PADDING_VERTICAL_DIP);
        final float radius = dip(HIGHLIGHT_CORNER_RADIUS_DIP);
        final int startLine = layout.getLineForOffset(highlightDrawStart);
        final int endLine = layout.getLineForOffset(highlightEnd - 1);

        highlightPath.reset();
        for (int line = startLine; line <= endLine; line++) {
            // A highlight only ever spans more than one line when the word it is on
            // wraps - the first line gets the part from the word's own start to the
            // line's end, the last line the part from the line's own start to the
            // word's own end, same as a span would be split across lines by the
            // framework itself.
            final int lineStart = line == startLine ? highlightDrawStart : layout.getLineStart(line);
            final int lineEnd = line == endLine ? highlightEnd : layout.getLineEnd(line);
            final float left = layout.getPrimaryHorizontal(lineStart);
            final float right = layout.getPrimaryHorizontal(lineEnd);
            highlightRect.set(
                    Math.min(left, right) - insetX, layout.getLineTop(line) - insetY,
                    Math.max(left, right) + insetX, layout.getLineBottom(line) + insetY);
            Squircle.addTo(highlightPath, highlightRect, radius);
        }

        highlightPaint.setColor(HIGHLIGHT_BACKDROP_COLOR);
        final int saved = canvas.save();
        canvas.translate(getTotalPaddingLeft() - getScrollX(), getTotalPaddingTop() - getScrollY());
        canvas.drawPath(highlightPath, highlightPaint);
        canvas.restoreToCount(saved);
    }

    /**
     * Told a new line replaced whatever this view showed before, so a highlight left
     * over from the old one is not carried onto text it never described. Called right
     * after {@link #setText}, before anything picks out a word in the new line.
     */
    public void forgetHighlight() {
        highlightStart = -1;
        highlightEnd = -1;
        highlightDrawStart = -1;
        // New text arrives without the span, but a Spannable handed back in could still
        // carry it.
        CharSequence current = getText();
        if (current instanceof Spannable) ((Spannable) current).removeSpan(highlightColour);
    }

    /**
     * Rings the line, to say that the controls beside it are the ones that shape it.
     * Only the settings preview does this; over a video nothing is being chosen.
     */
    public void setSelectionShown(boolean selected) {
        if (this.selected == selected) return;
        this.selected = selected;
        updateBackdrop();
    }

    private void updateBackdrop() {
        final int alpha = Math.round(Math.max(0, Math.min(100, backdropOpacityPercent)) * 2.55f);
        SquircleDrawable backdrop = new SquircleDrawable(dip(CORNER_RADIUS_DIP));
        backdrop.setColor(Color.argb(alpha, 0, 0, 0));
        if (selected) backdrop.setStroke(dip(SELECTION_STROKE_DIP), SELECTION_COLOR);
        setBackground(backdrop);
    }

    public void setDraggable(boolean draggable, OnMoved onMoved) {
        this.draggable = draggable;
        this.onMoved = onMoved;
    }

    /**
     * Told when a line is being moved, and given the chance to take the drop.
     *
     * What a line can be dropped onto belongs to whatever holds the lines rather than to
     * a line itself: the line knows it is being carried, the overlay knows what is on
     * screen to carry it to.
     */
    public interface DragWatcher {
        /** A line has been picked up, or put down again. */
        void carrying(CaptionLineView line, boolean carrying);

        /**
         * Where the finger is while it carries a line, so that whatever the line could
         * be dropped onto can say so before it is let go of.
         */
        void moved(CaptionLineView line, int screenX, int screenY);

        /**
         * @param screenX Where the finger let go, which is what a thing to drop onto is
         *                aimed at.
         * @return Whether the drop was taken, in which case the line does not move to
         *         where it was let go of.
         */
        boolean dropped(CaptionLineView line, int screenX, int screenY);
    }

    @Nullable
    private DragWatcher dragWatcher;

    public void setDragWatcher(@Nullable DragWatcher dragWatcher) {
        this.dragWatcher = dragWatcher;
    }

    private void carrying(boolean carrying) {
        if (dragWatcher != null) dragWatcher.carrying(this, carrying);
    }

    private void moved(float screenX, float screenY) {
        if (dragWatcher != null) {
            dragWatcher.moved(this, Math.round(screenX), Math.round(screenY));
        }
    }

    /**
     * @return Whether something else took the drop, leaving nothing for the line's own
     *         placement to do with it.
     *
     * Judged by where the finger let go, not by where the line ended up: a caption runs
     * the width of the picture, so its middle is always in the middle of the screen and
     * could never be over anything at the side.
     */
    private boolean dropTaken(float screenX, float screenY) {
        if (dragWatcher == null) return false;
        return dragWatcher.dropped(this, Math.round(screenX), Math.round(screenY));
    }

    public void setOnTapped(OnTapped onTapped) {
        this.onTapped = onTapped;
    }

    /**
     * Turns dragging on or off, keeping whoever was told about moves.
     */
    public void setDraggable(boolean draggable) {
        this.draggable = draggable;
    }

    /**
     * See {@link #requireLongPressToDrag}.
     */
    public void setRequireLongPressToDrag(boolean requireLongPressToDrag) {
        this.requireLongPressToDrag = requireLongPressToDrag;
    }

    /**
     * @return Whether a finger is moving this line right now, while which nothing else
     *         should decide where it sits.
     */
    public boolean isBeingDragged() {
        return dragging;
    }

    /**
     * Words are looked up when they are tapped, which is the only reason a line over the
     * player takes a touch at all; everything else there belongs to the player.
     */
    public void setOnWordTapped(OnWordTapped onWordTapped) {
        this.onWordTapped = onWordTapped;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            videoAtTouchMs = PlayerPosition.positionMs();
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!draggable) return onWordTapped == null ? false : wordTouch(event);
        if (requireLongPressToDrag) return longPressDragTouch(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Inside a scrolling list the drag would otherwise be taken for a
                // scroll and the line would never move.
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                touchStartX = event.getRawX();
                touchStartY = event.getRawY();
                viewStartX = (int) getX();
                viewStartY = (int) getY();
                dragging = false;
                return true;

            case MotionEvent.ACTION_MOVE: {
                final float deltaX = event.getRawX() - touchStartX;
                final float deltaY = event.getRawY() - touchStartY;
                if (!dragging && Math.hypot(deltaX, deltaY) < touchSlop) return true;

                dragging = true;
                View parent = (View) getParent();
                if (parent == null) return true;

                final int x = clamp(Math.round(viewStartX + deltaX), 0,
                        Math.max(0, parent.getWidth() - getWidth()));
                final int y = clamp(Math.round(viewStartY + deltaY), 0,
                        Math.max(0, parent.getHeight() - getHeight()));
                setX(x);
                setY(y);
                moved(event.getRawX(), event.getRawY());
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (dragging) {
                    reportPosition();
                } else if (onTapped != null) {
                    onTapped.tapped();
                }
                dragging = false;
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    /**
     * A tap on a word opens it; a touch that moves is the player's, since sliding across
     * a caption is how the video is seeked.
     */
    private boolean wordTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Faded out of the way of the player's buttons: what is not on the
                // screen cannot be tapped, so the touch belongs to whatever is drawn
                // there instead.
                if (isFadedAway()) return false;
                touchStartX = event.getRawX();
                touchStartY = event.getRawY();
                return true;

            case MotionEvent.ACTION_UP: {
                final float moved = (float) Math.hypot(event.getRawX() - touchStartX,
                        event.getRawY() - touchStartY);
                if (moved > touchSlop) return false;

                final TappedWord word = wordAt(event.getX(), event.getY());
                if (word == null || isFadedAway()) return false;

                onWordTapped.tapped(word.word, word.position, videoAtTouchMs);
                return true;
            }

            default:
                return true;
        }
    }

    /**
     * A short tap opens a word, the same as {@link #wordTouch}; a held one, once
     * {@link #armForDrag} fires, starts a drag instead. Both share one touch stream - a
     * tap that turns into a drag is not a word being looked up.
     */
    private boolean longPressDragTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Faded out of the way of the player's buttons: what is not on the
                // screen cannot be tapped or dragged, so the touch belongs to whatever
                // is drawn there instead.
                if (isFadedAway()) return false;
                touchStartX = event.getRawX();
                touchStartY = event.getRawY();
                viewStartX = (int) getX();
                viewStartY = (int) getY();
                dragging = false;
                armedForDrag = false;
                removeCallbacks(armForDrag);
                postDelayed(armForDrag, ARM_DELAY_MILLISECONDS);
                tapDetector.onTouchEvent(event);
                return true;

            case MotionEvent.ACTION_MOVE: {
                tapDetector.onTouchEvent(event);

                final float deltaX = event.getRawX() - touchStartX;
                final float deltaY = event.getRawY() - touchStartY;
                if (!armedForDrag) {
                    // A real, deliberate swipe away rather than an unsteady hold: give
                    // up waiting for the arm timer, the same as letting go early would,
                    // so this touch is free to reach the player underneath exactly the
                    // way a plain word tap that missed already does.
                    if (Math.hypot(deltaX, deltaY) > armCancelSlop) removeCallbacks(armForDrag);
                    return true;
                }

                dragging = true;
                View parent = (View) getParent();
                if (parent == null) return true;

                final int x = clamp(Math.round(viewStartX + deltaX), 0,
                        Math.max(0, parent.getWidth() - getWidth()));
                final int y = clamp(Math.round(viewStartY + deltaY), 0,
                        Math.max(0, parent.getHeight() - getHeight()));
                setX(x);
                setY(y);
                moved(event.getRawX(), event.getRawY());
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(armForDrag);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                // A single tap fires from inside this call, synchronously, if the touch
                // never turned into a drag - its own return value says whether it found
                // a word to look up.
                final boolean tapped = tapDetector.onTouchEvent(event);
                final boolean wasDragging = dragging;
                if (wasDragging && !dropTaken(event.getRawX(), event.getRawY())) {
                    reportPosition();
                }
                carrying(false);
                dragging = false;
                armedForDrag = false;
                // Neither a word nor a drag: nothing here was for this line, so the
                // touch belongs to whatever the player would have made of it, the same
                // as a plain word tap that missed already does.
                return tapped || wasDragging;

            default:
                return true;
        }
    }

    /**
     * @return Whether this line is faded out, itself or with the group it is in.
     */
    private boolean isFadedAway() {
        float shown = getAlpha();
        for (Object parent = getParent(); parent instanceof View; ) {
            View view = (View) parent;
            shown *= view.getAlpha();
            if (view.getVisibility() != View.VISIBLE) return true;
            parent = view.getParent();
        }
        return shown < 0.95f;
    }

    private static final class TappedWord {
        final String word;
        final int position;

        TappedWord(String word, int position) {
            this.word = word;
            this.position = position;
        }
    }

    /**
     * @return The word drawn under the given point, without the punctuation around it, or
     *         null where there is none.
     */
    @Nullable
    private TappedWord wordAt(float x, float y) {
        try {
            Layout layout = getLayout();
            CharSequence text = getText();
            if (layout == null || text == null || text.length() == 0) return null;

            final int line = layout.getLineForVertical((int) (y - getTotalPaddingTop()));
            final float across = x - getTotalPaddingLeft();
            final int offset = characterUnder(layout, line, across);
            if (offset < 0 || offset >= text.length()) return null;
            if (!isWordCharacter(text.charAt(offset))) return null;

            int start = offset;
            while (start > 0 && isWordCharacter(text.charAt(start - 1))) start--;
            int end = offset;
            while (end < text.length() - 1 && isWordCharacter(text.charAt(end + 1))) end++;

            return new TappedWord(text.subSequence(start, end + 1).toString(),
                    wordsBefore(text, start));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not read the word that was tapped", ex);
            return null;
        }
    }

    /**
     * @return The character drawn under a point along a line.
     *
     *         What the layout hands back for a point is the nearest place a cursor could go,
     *         which for a point on the far half of a character is the place after it: the
     *         last letter of a word, touched on its far half, answered with the space
     *         behind it, and the tap opened nothing. The character itself is the one whose
     *         two edges the point lies between, whichever way the line runs.
     */
    static int characterUnder(Layout layout, int line, float across) {
        final int offset = layout.getOffsetForHorizontal(line, across);
        if (offset > layout.getLineStart(line)) {
            final float before = layout.getPrimaryHorizontal(offset - 1);
            final float at = layout.getPrimaryHorizontal(offset);
            if (across >= Math.min(before, at) && across < Math.max(before, at)) {
                return offset - 1;
            }
        }
        return offset;
    }

    /**
     * @return How many words the text has before the given place, counted the way
     *         {@link #isWordCharacter} tells a word from what is between words.
     */
    static int wordsBefore(CharSequence text, int end) {
        int words = 0;
        boolean inWord = false;
        for (int index = 0; index < end; index++) {
            final boolean wordCharacter = isWordCharacter(text.charAt(index));
            if (wordCharacter && !inWord) words++;
            inWord = wordCharacter;
        }
        return words;
    }

    /**
     * Letters and what holds a word together: an apostrophe in "don't", a hyphen in
     * "so-called".
     */
    private static boolean isWordCharacter(char character) {
        return Character.isLetter(character) || character == '\'' || character == '\u2019'
                || character == '-';
    }

    private void reportPosition() {
        try {
            View parent = (View) getParent();
            if (parent == null || onMoved == null) return;

            onMoved.moved(CaptionLayout.fractionY(parent.getHeight(), getHeight(), (int) getY()));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not store the caption position", ex);
        }
    }

    private static int dip(int value) {
        return Dim.dp(value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
