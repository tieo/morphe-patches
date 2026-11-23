package app.morphe.extension.youtube.bettercaptions;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * A trash can with a lid that opens.
 *
 * The can is the app's own mark, cut in two and drawn twice: once clipped to below the
 * lid and once to the lid itself, which is the half that lifts. Hand-drawing the whole
 * shape instead was tried and looks like what it is - a drawing next to a set of icons
 * somebody drew properly - and the app's own mark is already the right weight, the right
 * corners and the right size beside everything else in the player.
 *
 * The cut sits between the underside of the lid and the mouth of the can, on the same
 * 24 by 24 grid the mark itself is drawn on.
 *
 * Where the app carries no such mark, the shape below is drawn instead - a bin nobody
 * can see is still a bin a line can be dropped on.
 */
final class TrashCan extends View {

    /** The grid the shape is drawn on, scaled to the view. */
    private static final float GRID = 24f;

    private static final float STROKE = 1.6f;

    /**
     * The lid: one bar across, with a handle standing on it.
     *
     * A bar rather than a stroked box - an outline drawn around something thinner than
     * the pen drawing it fills itself in, and the can came out a blob with a notch in
     * it.
     */
    /**
     * Measured off the mark itself rather than guessed: read back from the drawn icon,
     * its bar sits across grid rows 2.9 to 4.5 and its handle stands from 1.0, and a lid
     * drawn anywhere else swings from somewhere the bin's own lid never was.
     */
    private static final float LID_LEFT = 3.3f;
    private static final float LID_RIGHT = 20.7f;
    private static final float LID_Y = 3.7f;
    private static final float HANDLE_LEFT = 9.3f;
    private static final float HANDLE_RIGHT = 14.7f;
    private static final float HANDLE_TOP = 1.2f;

    /**
     * The can: a little narrower at the foot, the way a bin is, and only a little
     * narrower at the mouth than the lid that covers it - a lid standing far out past
     * the can reads as a hat.
     */
    private static final float BODY_TOP = 7.2f;
    private static final float BODY_BOTTOM = 20.2f;
    private static final float BODY_TOP_INSET = 5.4f;
    private static final float BODY_BOTTOM_INSET = 7f;
    private static final float BODY_FOOT_RADIUS = 1.6f;

    /** Two straight ribs down the can, the way a bin is pressed. */
    private static final float RIB_TOP = 11.4f;
    private static final float RIB_BOTTOM = 17f;
    private static final float RIB_FROM_MIDDLE = 1.9f;

    /**
     * How far the lid tilts when it is open, and how far it rises doing it.
     *
     * Barely lifted and tipped, rather than thrown up in the air: a lid that leaves the
     * can behind reads as a separate thing floating above it, not as a lid.
     *
     * It tips towards the line rather than away: the bin lives against the far edge of
     * the player and a line is always carried to it from the middle, so the side that
     * opens is the side the line arrives from.
     */
    private static final float OPEN_DEGREES = 17f;
    private static final float OPEN_LIFT = 0.5f;

    private static final long OPEN_MILLISECONDS = 180;

    /**
     * Where the mark is cut in two, on its own grid.
     *
     * Read off the drawn icon rather than guessed at: its lid bar sits across rows 2.9
     * to 4.5 and the can's mouth begins at 7.1, so anywhere between the two cuts one
     * cleanly from the other. Cut lower than the mouth - which is what was done first -
     * the line runs through the can itself, and the tops of its walls lift away with the
     * lid as two broken stubs.
     */
    private static final float CUT = 5.8f;

    @Nullable
    private final Drawable mark;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path body = new Path();
    private final Path handle = new Path();

    /** 0 shut, 1 wide open, and every stage of the swing between. */
    private float open;

    private ValueAnimator swinging;

    TrashCan(Context context) {
        super(context);
        mark = markOf(context);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(0xFFFFFFFF);
    }

    /**
     * YouTube's own bin. Which of these the app carries is its own business and changes
     * between versions, so they are tried in turn.
     */
    private static final String[] MARKS = {
            "yt_outline_trash_can_vd_theme_24",
            "yt_outline_experimental_trash_can_vd_theme_24",
            "yt_fill_experimental_trash_can_vd_theme_24",
    };

    @Nullable
    private static Drawable markOf(Context context) {
        for (String name : MARKS) {
            final int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
            if (id == 0) continue;
            try {
                Drawable found = context.getDrawable(id);
                if (found != null) return found.mutate();
            } catch (Exception ex) {
                Logger.printException(() -> "could not read " + name, ex);
            }
        }
        return null;
    }

    void setColor(int color) {
        paint.setColor(color);
        if (mark != null) mark.setTint(color);
        invalidate();
    }

    /**
     * Opens or shuts the lid, on its own little swing.
     *
     * @param animated Whether to swing it or simply have it that way, for putting the
     *                 can back to itself while nothing is watching.
     */
    void setOpen(boolean wide, boolean animated) {
        final float wanted = wide ? 1f : 0f;
        if (swinging != null) swinging.cancel();
        if (!animated) {
            open = wanted;
            invalidate();
            return;
        }
        if (open == wanted) return;

        swinging = ValueAnimator.ofFloat(open, wanted);
        swinging.setDuration(OPEN_MILLISECONDS);
        // A lid has weight: it goes a little past and settles, rather than stopping dead
        // at the angle it was given.
        swinging.setInterpolator(new OvershootInterpolator(2.5f));
        swinging.addUpdateListener(step -> {
            open = (float) step.getAnimatedValue();
            invalidate();
        });
        swinging.start();
    }

    /**
     * @return How far the lid stands open, 0 to 1. Read by the tests: this is drawn on
     *         the view's own thread, so unlike a render-thread animation it can be asked
     *         what it is doing while it does it.
     */
    float openness() {
        return open;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final float side = Math.min(getWidth() - getPaddingLeft() - getPaddingRight(),
                getHeight() - getPaddingTop() - getPaddingBottom());
        if (side <= 0) return;

        final float unit = side / GRID;
        // In grid units, not pixels: the canvas is scaled below, and a width given in
        // pixels would be scaled again by it - which drew the can with a pen thick
        // enough to fill the can in.
        paint.setStrokeWidth(STROKE);

        final int saved = canvas.save();
        canvas.translate(
                getPaddingLeft() + (getWidth() - getPaddingLeft() - getPaddingRight() - side) / 2f,
                getPaddingTop() + (getHeight() - getPaddingTop() - getPaddingBottom() - side) / 2f);
        canvas.scale(unit, unit);

        if (mark != null) drawMarkInTwo(canvas);
        else {
            drawBody(canvas);
            drawLid(canvas);
        }

        canvas.restoreToCount(saved);
    }

    /**
     * The app's own bin, with its own lid lifted off it.
     *
     * Shut, it is simply the app's mark - nothing cut, so it is exactly the bin the rest
     * of the player uses. Open, the same mark is drawn twice: once clipped to below the
     * cut, which is the can, and once clipped to above it, lifted and tipped, which is
     * its own lid.
     */
    private void drawMarkInTwo(Canvas canvas) {
        mark.setBounds(0, 0, (int) GRID, (int) GRID);

        if (open <= 0f) {
            mark.draw(canvas);
            return;
        }

        int saved = canvas.save();
        canvas.clipRect(0f, CUT, GRID, GRID);
        mark.draw(canvas);
        canvas.restoreToCount(saved);

        // The mark's own lid, lifted off its own can.
        saved = canvas.save();
        canvas.translate(0, -OPEN_LIFT * open);
        canvas.rotate(OPEN_DEGREES * open, LID_RIGHT, LID_Y);
        canvas.clipRect(0f, 0f, GRID, CUT);
        mark.draw(canvas);
        canvas.restoreToCount(saved);
    }

    private void drawBody(Canvas canvas) {
        body.reset();
        body.moveTo(BODY_TOP_INSET, BODY_TOP);
        body.lineTo(BODY_BOTTOM_INSET, BODY_BOTTOM - BODY_FOOT_RADIUS);
        body.quadTo(BODY_BOTTOM_INSET, BODY_BOTTOM,
                BODY_BOTTOM_INSET + BODY_FOOT_RADIUS, BODY_BOTTOM);
        body.lineTo(GRID - BODY_BOTTOM_INSET - BODY_FOOT_RADIUS, BODY_BOTTOM);
        body.quadTo(GRID - BODY_BOTTOM_INSET, BODY_BOTTOM,
                GRID - BODY_BOTTOM_INSET, BODY_BOTTOM - BODY_FOOT_RADIUS);
        body.lineTo(GRID - BODY_TOP_INSET, BODY_TOP);
        canvas.drawPath(body, paint);

        canvas.drawLine(GRID / 2 - RIB_FROM_MIDDLE, RIB_TOP,
                GRID / 2 - RIB_FROM_MIDDLE, RIB_BOTTOM, paint);
        canvas.drawLine(GRID / 2 + RIB_FROM_MIDDLE, RIB_TOP,
                GRID / 2 + RIB_FROM_MIDDLE, RIB_BOTTOM, paint);
    }

    /**
     * The lid, drawn at the weight the mark itself is drawn at, so the two read as one
     * bin rather than as a bin wearing something else's lid.
     */
    private void drawLid(Canvas canvas) {
        final int saved = canvas.save();
        // Hinged at the far end of the bar: the near end is the one that lifts, towards
        // whatever is being carried to it.
        canvas.translate(0, -OPEN_LIFT * open);
        canvas.rotate(OPEN_DEGREES * open, LID_RIGHT, LID_Y);

        canvas.drawLine(LID_LEFT, LID_Y, LID_RIGHT, LID_Y, paint);

        // One path rather than three lines, so its corners are turned rather than
        // butted against each other.
        handle.reset();
        handle.moveTo(HANDLE_LEFT, LID_Y);
        handle.lineTo(HANDLE_LEFT, HANDLE_TOP);
        handle.lineTo(HANDLE_RIGHT, HANDLE_TOP);
        handle.lineTo(HANDLE_RIGHT, LID_Y);
        canvas.drawPath(handle, paint);

        canvas.restoreToCount(saved);
    }
}
