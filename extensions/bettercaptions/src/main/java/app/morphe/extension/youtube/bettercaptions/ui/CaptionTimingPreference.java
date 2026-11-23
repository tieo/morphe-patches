package app.morphe.extension.youtube.bettercaptions.ui;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay;
import app.morphe.extension.youtube.bettercaptions.CaptionTiming;
import app.morphe.extension.youtube.bettercaptions.BetterCaptionsSettings;

/**
 * How far the captions run ahead of the video, set on a slider with a step either side
 * of it.
 *
 * The slider's stops grow as they go out from zero (see {@link CaptionTiming}), because
 * the eye does not: a tenth of a second matters next to nothing and is nothing next to
 * two seconds. So it is fine where the choosing happens and coarse where it does not,
 * and the two buttons move it one stop either way rather than a fixed number of
 * milliseconds.
 *
 * One number, and it moves the lines and the marked word together: reading the sentence
 * at one time and the word at another is what once took a sentence off the screen while
 * its own last word was still being said.
 *
 * Zero is the track's own timing against the position the app reports, which is what
 * almost every video wants. Whether the picture is a moment behind that position is a
 * property of the device and of the app rather than of the track, so it is a thing to
 * set by eye while watching, which is what this is for.
 */
@SuppressWarnings("unused")
public class CaptionTimingPreference extends Preference {

    static {
        // The settings screen builds this as it inflates, which is the moment this
        // patch's settings have to exist on the list the screen reads.
        BetterCaptionsSettings.load();
    }

    private static final int BUTTON_TEXT_SIZE_SP = 22;
    private static final int BUTTON_WIDTH_DIP = 44;

    private SeekBar bar;
    private TextView summaryView;

    /**
     * Whether a finger is on the slider right now. Nothing may be written through the
     * preference itself while it is: the settings screen rebuilds its list on every such
     * write, and a list rebuilt under a finger ends the gesture, which left the slider
     * answering taps and refusing drags.
     */
    private boolean dragging;

    public CaptionTimingPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public CaptionTimingPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public CaptionTimingPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public CaptionTimingPreference(Context context) {
        super(context);
    }

    /**
     * The app's own row, with the slider under it.
     *
     * The title and the reading of the value are left to the row the settings screen
     * builds for every other preference, rather than drawn here: written here they came
     * out smaller and paler than the switches above them, which is exactly the sort of
     * thing that reads as a mistake.
     */
    @Override
    protected View onCreateView(ViewGroup parent) {
        try {
            Context context = getContext();

            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(super.onCreateView(parent));
            column.addView(slider(context));
            return column;
        } catch (Exception ex) {
            Logger.printException(() -> "CaptionTimingPreference failure", ex);
            return super.onCreateView(parent);
        }
    }

    @Override
    protected void onBindView(View view) {
        try {
            View standard = ((ViewGroup) view).getChildAt(0);
            setSummary(CaptionTiming.said(chosen()));
            super.onBindView(standard);

            // The row's own summary line, written straight to while a finger is on the
            // slider: setSummary would rebuild the list under it.
            summaryView = standard.findViewById(android.R.id.summary);
            show(chosen());
        } catch (Exception ex) {
            Logger.printException(() -> "CaptionTimingPreference bind failure", ex);
        }
    }

    /**
     * The slider, with a step either side of it: dragging finds the neighbourhood and
     * the two buttons walk it to the exact one, which a thumb on a thin bar cannot do.
     */
    private View slider(Context context) {
        bar = new SeekBar(context);
        bar.setMax(CaptionTiming.positions());
        bar.setOnSeekBarChangeListener(new Changed());
        // The list this row sits in follows a finger that moves, and a slider dragged
        // inside it never sees the movement: the list takes the gesture as a scroll and
        // the thumb stays where it was. Held off only while the finger is on the slider
        // itself, so scrolling the screen anywhere else works as it always did.
        bar.setOnTouchListener((view, event) -> {
            final int what = event.getActionMasked();
            final boolean holding = what == MotionEvent.ACTION_DOWN
                    || what == MotionEvent.ACTION_MOVE;
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.requestDisallowInterceptTouchEvent(holding);
            return false;
        });

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp12);
        row.addView(step(context, "−", -1));

        LinearLayout.LayoutParams stretch = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stretch.setMargins(Dim.dp8, 0, Dim.dp8, 0);
        row.addView(bar, stretch);

        row.addView(step(context, "+", 1));
        return row;
    }

    /**
     * @param stops How many stops of the slider a press moves it - one either way. In
     *              milliseconds rather than stops, a press near zero would be lost in a
     *              stop's own width at the far end, and one at the far end would take
     *              forty presses to cross what a press near zero crosses in four.
     */
    private View step(Context context, String sign, int stops) {
        TextView button = new TextView(context);
        button.setText(sign);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, BUTTON_TEXT_SIZE_SP);
        button.setGravity(Gravity.CENTER);
        button.setWidth(Dim.dp(BUTTON_WIDTH_DIP));
        button.setOnClickListener(view -> choose(
                CaptionTiming.atPosition(CaptionTiming.positionOf(chosen()) + stops)));
        return button;
    }

    private int chosen() {
        return CaptionTiming.held(BetterCaptionsSettings.TIMING_OFFSET.get());
    }

    private void choose(int milliseconds) {
        final int wanted = CaptionTiming.held(milliseconds);
        BetterCaptionsSettings.TIMING_OFFSET.save(wanted);
        show(wanted);
        BetterCaptionsOverlay.refreshNow();
    }

    private void show(int milliseconds) {
        // Never moved under the finger that is moving it.
        if (bar != null && !dragging) {
            bar.setProgress(CaptionTiming.positionOf(milliseconds));
        }

        final String said = CaptionTiming.said(milliseconds);
        if (summaryView != null) summaryView.setText(said);
        // Kept on the preference too, so a row built again reads the same - but not
        // while a finger is on the slider, since that rebuild would end the gesture.
        if (!dragging) setSummary(said);
    }

    private final class Changed implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
            if (fromUser) choose(CaptionTiming.atPosition(progress));
        }

        @Override
        public void onStartTrackingTouch(SeekBar bar) {
            dragging = true;
        }

        @Override
        public void onStopTrackingTouch(SeekBar bar) {
            dragging = false;
            show(chosen());
        }
    }
}
