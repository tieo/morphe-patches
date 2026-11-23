package app.morphe.extension.youtube.bettercaptions;

import android.view.View;
import android.view.ViewTreeObserver;

/**
 * Runs something before every frame a view is drawn in, for as long as the view is on
 * screen and not a frame longer.
 *
 * A pre-draw listener belongs to the window, not to the view it was asked of: added to a
 * view that is later taken off, it goes on running on every frame of the window, for a
 * view that is no longer there, and keeps that view alive. The listener is therefore
 * added when the view joins a window and taken off when it leaves, from the window's own
 * observer both times, which is the one a view still hands back while it is being taken
 * off.
 */
public final class PreDrawWhileAttached {

    private PreDrawWhileAttached() {
    }

    public static void run(View view, Runnable beforeEachFrame) {
        final ViewTreeObserver.OnPreDrawListener listener = () -> {
            beforeEachFrame.run();
            return true;
        };

        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View attached) {
                attached.getViewTreeObserver().addOnPreDrawListener(listener);
            }

            @Override
            public void onViewDetachedFromWindow(View detached) {
                detached.getViewTreeObserver().removeOnPreDrawListener(listener);
            }
        });
        if (view.isAttachedToWindow()) view.getViewTreeObserver().addOnPreDrawListener(listener);
    }
}
