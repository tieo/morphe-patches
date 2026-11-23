package app.morphe.extension.youtube.bettercaptions;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * A rounded rectangle whose corners are cut by a superellipse rather than a circular
 * arc - the "squircle" look design tools call corner smoothing, continuous into the
 * straight edge on either side of it rather than snapping abruptly into a circular arc
 * the way {@link android.graphics.drawable.GradientDrawable}'s own corners do. Every
 * rounded box this UI draws - the caption's own backdrop, the word sheet and its pill
 * and button, the settings preview's letterboxed video, the sheet itself - traces its
 * outline through here instead.
 */
public final class Squircle {

    /**
     * How square the curve is: 2 would be a plain circular arc, and the classic
     * "squircle" exponent used here bows the corner in noticeably further than that
     * without reading as a sharp, plain corner.
     */
    private static final float EXPONENT = 4f;

    /**
     * Line segments sampled per corner - enough that the curve reads as smooth at any
     * size this UI actually draws a corner at, cheap enough to redo on every draw
     * rather than caching it.
     */
    private static final int STEPS_PER_CORNER = 12;

    public static void addTo(Path path, RectF bounds, float radius) {
        addTo(path, bounds, radius, radius, radius, radius);
    }

    /**
     * @param topLeft, topRight, bottomRight, bottomLeft each corner's own radius, so a
     *        shape that only rounds the corners it doesn't share with an edge of the
     *        screen (a bottom sheet, say) can leave the others at 0 and get a plain
     *        right angle there instead of a corner.
     */
    public static void addTo(Path path, RectF bounds, float topLeft, float topRight,
                      float bottomRight, float bottomLeft) {
        final float maxByWidth = bounds.width() / 2f;
        final float maxByHeight = bounds.height() / 2f;
        final float tl = clamp(topLeft, maxByWidth, maxByHeight);
        final float tr = clamp(topRight, maxByWidth, maxByHeight);
        final float br = clamp(bottomRight, maxByWidth, maxByHeight);
        final float bl = clamp(bottomLeft, maxByWidth, maxByHeight);

        path.moveTo(bounds.left + tl, bounds.top);
        path.lineTo(bounds.right - tr, bounds.top);
        corner(path, bounds.right - tr, bounds.top + tr, tr, -90, 0);
        path.lineTo(bounds.right, bounds.bottom - br);
        corner(path, bounds.right - br, bounds.bottom - br, br, 0, 90);
        path.lineTo(bounds.left + bl, bounds.bottom);
        corner(path, bounds.left + bl, bounds.bottom - bl, bl, 90, 180);
        path.lineTo(bounds.left, bounds.top + tl);
        corner(path, bounds.left + tl, bounds.top + tl, tl, 180, 270);
        path.close();
    }

    private static float clamp(float radius, float maxByWidth, float maxByHeight) {
        return Math.max(0, Math.min(radius, Math.min(maxByWidth, maxByHeight)));
    }

    /**
     * One corner's curve, centred at ({@code cx}, {@code cy}) - the point a circular
     * arc of the same radius would be centred at - swept from {@code startDeg} to
     * {@code endDeg} in the same angular range a circular corner would use, so the
     * curve's own two ends land exactly on the straight edges already drawn on either
     * side of it. Radius 0 draws nothing: the straight edges already meet exactly at
     * that centre point in that case.
     */
    private static void corner(Path path, float cx, float cy, float radius,
                               float startDeg, float endDeg) {
        if (radius <= 0f) return;
        for (int i = 1; i <= STEPS_PER_CORNER; i++) {
            double deg = startDeg + (endDeg - startDeg) * i / STEPS_PER_CORNER;
            double rad = Math.toRadians(deg);
            double cosT = Math.cos(rad);
            double sinT = Math.sin(rad);
            // Signed power keeps the curve anchored at exactly the same start/end
            // points a circular arc would use (|cos|/|sin| of 0 or 1 at the quarter
            // turn's own ends are unaffected by the exponent), only reshaping what
            // happens between them.
            double c = Math.signum(cosT) * Math.pow(Math.abs(cosT), 2.0 / EXPONENT);
            double s = Math.signum(sinT) * Math.pow(Math.abs(sinT), 2.0 / EXPONENT);
            path.lineTo((float) (cx + radius * c), (float) (cy + radius * s));
        }
    }

    private Squircle() {
    }
}
