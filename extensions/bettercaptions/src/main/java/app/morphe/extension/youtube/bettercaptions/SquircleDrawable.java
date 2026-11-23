package app.morphe.extension.youtube.bettercaptions;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * A filled, optionally stroked, squircle-cornered box - the direct replacement for a
 * plain-cornered {@link android.graphics.drawable.GradientDrawable} used only for its
 * colour, corner radius and stroke. See {@link Squircle} for the corner curve itself.
 */
public final class SquircleDrawable extends Drawable {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float topLeft;
    private final float topRight;
    private final float bottomRight;
    private final float bottomLeft;
    @Nullable
    private Paint stroke;

    public SquircleDrawable(float radius) {
        this(radius, radius, radius, radius);
    }

    public SquircleDrawable(float topLeft, float topRight, float bottomRight, float bottomLeft) {
        this.topLeft = topLeft;
        this.topRight = topRight;
        this.bottomRight = bottomRight;
        this.bottomLeft = bottomLeft;
        fill.setStyle(Paint.Style.FILL);
    }

    public SquircleDrawable setColor(int color) {
        fill.setColor(color);
        invalidateSelf();
        return this;
    }

    public SquircleDrawable setStroke(float width, int color) {
        stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(width);
        stroke.setColor(color);
        invalidateSelf();
        return this;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.width() <= 0 || bounds.height() <= 0) return;

        path.reset();
        // A stroke is centred on the path it is drawn along, so it is inset by half
        // its own width first - left at the view's own bounds, the outer half of the
        // stroke would be clipped off by them.
        final float inset = stroke == null ? 0f : stroke.getStrokeWidth() / 2f;
        Squircle.addTo(path,
                new RectF(bounds.left + inset, bounds.top + inset,
                        bounds.right - inset, bounds.bottom - inset),
                Math.max(0, topLeft - inset), Math.max(0, topRight - inset),
                Math.max(0, bottomRight - inset), Math.max(0, bottomLeft - inset));
        canvas.drawPath(path, fill);
        if (stroke != null) canvas.drawPath(path, stroke);
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter filter) {
        fill.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
