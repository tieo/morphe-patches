package app.morphe.extension.youtube.bettercaptions.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.bettercaptions.SquircleDrawable;

/**
 * A sheet that slides up from the bottom of the screen and is thrown back down.
 *
 * The app's own is built for an upright phone: it is as wide as the short side of the
 * screen, which in landscape leaves a column down the middle, and it only closes on a
 * drag that reaches the bottom. This one is as wide as there is room for, up to a
 * readable measure, and a flick downwards closes it the way a sheet is expected to.
 */
public class BottomSheet extends Dialog {

    /**
     * How wide the sheet is allowed to grow. Past this a line of text is too long to
     * read comfortably, so the rest of the screen is left to the video.
     */
    private static final int WIDEST_DIP = 640;

    private static final int SLIDE_MILLISECONDS = 220;

    /**
     * A drag past this much of the sheet, or a flick faster than this, closes it. The
     * speed is in dip per second, since a flick is a speed of the finger: in pixels it
     * takes a harder throw the denser the screen is.
     */
    private static final float DISMISS_FRACTION = 0.25f;
    private static final int DISMISS_VELOCITY_DIP = 340;

    private final DragPanel panel;
    private final int touchSlop;
    private VelocityTracker velocity;

    private float touchStartY;
    private float panelStartY;
    private boolean dragging;
    private boolean closing;

    /**
     * What the sheet is holding, asked whether it can still be scrolled up: a drag that
     * starts inside content that has more above it scrolls that instead of moving the
     * sheet.
     */
    public interface Content {
        boolean isScrolledToTop();
    }

    private Content content;

    public BottomSheet(@NonNull Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(true);

        panel = new DragPanel(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(background());
        panel.setClickable(true);
        panel.addView(handle(context));

        FrameLayout root = new FrameLayout(context);
        root.addView(panel, new FrameLayout.LayoutParams(
                widthOfSheet(context), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.setOnClickListener(view -> dismiss());

        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            window.setDimAmount(0.5f);
            window.setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            // Nothing behind the sheet may move while it is open. A window of its own
            // otherwise brings the system bars back over a player that is running
            // without them, and the page underneath shifts to make room, so the sheet
            // takes on how the page it covers is already laid out and asks for no room
            // of its own.
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            matchThePageBehind(context, window);
        }
    }

    /**
     * Lays the sheet out the way the page it is covering is laid out: the same treatment
     * of the system bars and the same handling of a display cutout.
     */
    private static void matchThePageBehind(Context context, Window window) {
        try {
            Activity host = hostOf(context);
            if (host == null) return;

            Window page = host.getWindow();
            window.getDecorView().setSystemUiVisibility(
                    page.getDecorView().getSystemUiVisibility());
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                window.getAttributes().layoutInDisplayCutoutMode =
                        page.getAttributes().layoutInDisplayCutoutMode;
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                // Newer players hide the bars through the controller rather than the
                // decor flags, and a window that leaves them showing brings them back
                // over the video and moves the page under them.
                WindowInsets insets = page.getDecorView().getRootWindowInsets();
                WindowInsetsController controller = window.getInsetsController();
                if (insets != null && controller != null) {
                    // Only the bars the page itself is hiding: one it is showing stays,
                    // since taking it away is a change to the page as much as adding one.
                    int away = 0;
                    for (int bar : new int[]{WindowInsets.Type.statusBars(),
                            WindowInsets.Type.navigationBars()}) {
                        if (!insets.isVisible(bar)) away |= bar;
                    }
                    if (away != 0) {
                        controller.setSystemBarsBehavior(WindowInsetsController
                                .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        controller.hide(away);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read how the page is laid out: " + ex);
        }
    }

    private static Activity hostOf(Context context) {
        for (Context at = context; at instanceof ContextWrapper; ) {
            if (at instanceof Activity) return (Activity) at;
            at = ((ContextWrapper) at).getBaseContext();
        }
        return null;
    }

    /**
     * @param view The sheet's content, which is put under the handle.
     */
    public void setSheetContent(View view) {
        panel.addView(view);
        if (view instanceof Content) content = (Content) view;
    }

    private int widthOfSheet(Context context) {
        // Measured now rather than taken from a screen width read when the app started:
        // in fullscreen the screen is on its side, and a sheet built to the upright width
        // would leave the room beside it empty.
        final int screen = context.getResources().getDisplayMetrics().widthPixels;
        return Math.min(screen, Dim.dp(WIDEST_DIP));
    }

    private SquircleDrawable background() {
        final float radius = Dim.dp(16);
        // Only the two top corners: the sheet's bottom edge meets the screen's own,
        // and a corner cut into an edge nothing else rounds would look like a piece
        // missing rather than like a shape.
        SquircleDrawable shape = new SquircleDrawable(radius, radius, 0, 0);
        shape.setColor(ThemeUtils.getDialogBackgroundColor());
        return shape;
    }

    private View handle(Context context) {
        LinearLayout holder = new LinearLayout(context);
        holder.setGravity(Gravity.CENTER_HORIZONTAL);
        holder.setPadding(0, Dim.dp8, 0, Dim.dp4);

        View bar = new View(context);
        SquircleDrawable shape = new SquircleDrawable(Dim.dp4);
        shape.setColor(Utils.adjustColorBrightness(
                ThemeUtils.getDialogBackgroundColor(), 0.9f, 1.25f));
        bar.setBackground(shape);
        holder.addView(bar, new LinearLayout.LayoutParams(Dim.dp40, Dim.dp4));
        return holder;
    }

    @Override
    public void show() {
        super.show();

        // The page settles again a frame after the sheet is up, and whatever it does to
        // the system bars then is what the sheet follows.
        Window window = getWindow();
        if (window != null) window.getDecorView().post(
                () -> matchThePageBehind(getContext(), window));

        panel.post(() -> {
            panel.setTranslationY(panel.getHeight());
            panel.animate()
                    .translationY(0)
                    .setDuration(SLIDE_MILLISECONDS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        });
    }

    @Override
    public void dismiss() {
        if (closing) return;
        closing = true;

        // Nothing on screen to slide away, and an animation of a view that is not drawn
        // has no frames to end on: the window would stay open behind it.
        if (!isShowing() || !panel.isAttachedToWindow()) {
            try {
                super.dismiss();
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not close the sheet: " + ex);
            }
            return;
        }

        panel.animate()
                .translationY(panel.getHeight())
                .setDuration(SLIDE_MILLISECONDS)
                .setInterpolator(new DecelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        try {
                            BottomSheet.super.dismiss();
                        } catch (Exception ex) {
                            Logger.printDebug(() -> "Could not close the sheet: " + ex);
                        }
                    }
                })
                .start();
    }

    /**
     * The sheet itself, which takes a drag downwards from the content inside it: the
     * content scrolls until it is at its top, and a pull from there moves the sheet.
     */
    private final class DragPanel extends LinearLayout {

        DragPanel(Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    handleDrag(event);
                    return false;

                case MotionEvent.ACTION_MOVE: {
                    final float moved = event.getRawY() - touchStartY;
                    if (moved <= touchSlop) return false;
                    return content == null || content.isScrolledToTop();
                }

                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            handleDrag(event);
            return true;
        }
    }

    boolean handleDrag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchStartY = event.getRawY();
                panelStartY = panel.getTranslationY();
                dragging = false;
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                return false;

            case MotionEvent.ACTION_MOVE: {
                if (velocity != null) velocity.addMovement(event);

                final float moved = event.getRawY() - touchStartY;
                if (!dragging) {
                    if (moved < touchSlop) return false;
                    // Content that can still be scrolled up takes the drag itself.
                    if (content != null && !content.isScrolledToTop()) return false;
                    dragging = true;
                }

                panel.setTranslationY(Math.max(0, panelStartY + moved));
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) {
                    release();
                    return false;
                }
                dragging = false;

                float thrown = 0;
                if (velocity != null) {
                    velocity.computeCurrentVelocity(1000);
                    thrown = velocity.getYVelocity();
                }
                release();

                if (thrown > Dim.dp(DISMISS_VELOCITY_DIP)
                        || panel.getTranslationY() > panel.getHeight() * DISMISS_FRACTION) {
                    dismiss();
                } else {
                    panel.animate()
                            .translationY(0)
                            .setDuration(SLIDE_MILLISECONDS)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                }
                return true;
            }

            default:
                return false;
        }
    }

    private void release() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }
}
