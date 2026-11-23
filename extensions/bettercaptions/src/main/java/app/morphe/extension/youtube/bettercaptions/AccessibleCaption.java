package app.morphe.extension.youtube.bettercaptions;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Mirrors each caption's text into YouTube's own accessibility layer, so a screen
 * reader or {@code uiautomator dump} finds it, without changing anything about how the
 * caption itself is drawn.
 *
 * The real caption views sit inside a container the player marks
 * {@code IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}, on its own, independent of
 * anything below. A separate view the app already keeps for accessibility content,
 * {@code AccessibilityLayerLayout} (its own real, unminified class name — decompiled
 * with names recovered from its own logic; see {@code reverse-engineering/youtube/} at
 * the repository root), keeps exactly one of its children important at a time: the one
 * furthest down its child list that is currently visible, or up to three specific
 * views it keeps a reference to. Read from the app's own layout XML for the watch page
 * (`watch_while_activity_with_next_gen_view_stub_fullscreen.xml`): every other child of
 * that layer — the engagement panel, the cast (MDX) UI, the bottom nav bar, an ad
 * interstitial — starts {@code visibility="gone"} and is only shown while its own
 * feature is active, and the one child that is visible by default (the whole watch
 * page) already hides its own real content one level down regardless of what this
 * layer does with it. So in the ordinary case — playing a video, no panel or cast UI
 * open — nothing is actually displaced by adding one more, deliberately last, visible
 * child here; and the moment a real feature does open, it is added or shown after
 * ours and wins the same way, since this only asks for the front position once, when
 * a caption appears, rather than holding it against every later child.
 */
final class AccessibleCaption {

    private static WeakReference<ViewGroup> layerRef = new WeakReference<>(null);
    private static WeakReference<TextView> spokenProxyRef = new WeakReference<>(null);
    private static WeakReference<TextView> secondProxyRef = new WeakReference<>(null);

    /**
     * @param anyViewInThePlayer Anywhere in the player's own view tree, to search
     *                           upward from.
     * @param spoken             The upper line, read for its current text.
     * @param second             The lower line, read for its current text.
     */
    static void mirror(View anyViewInThePlayer, CaptionLineView spoken, CaptionLineView second) {
        try {
            ViewGroup layer = layer(anyViewInThePlayer);
            if (layer == null) return;

            spokenProxyRef = new WeakReference<>(mirrorOne(layer, spokenProxyRef.get(), spoken));
            secondProxyRef = new WeakReference<>(mirrorOne(layer, secondProxyRef.get(), second));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not mirror a caption for accessibility", ex);
        }
    }

    /**
     * @return The proxy now mirroring {@code source}, made fresh if the one passed in
     *         is gone or was taken out of the layer from under it.
     */
    private static TextView mirrorOne(ViewGroup layer, @Nullable TextView proxy, CaptionLineView source) {
        if (proxy == null || proxy.getParent() != layer) {
            proxy = newProxy(layer.getContext());
            layer.addView(proxy, proxyLayoutParams(layer));
        }
        // Plain text, not the CharSequence displayed on screen: that one can carry a
        // ForegroundColorSpan for the word highlighted right now, and a span survives
        // being copied onto another TextView same as it would onto this one - visible
        // here as the highlight colour winning over this proxy's own transparent one,
        // for exactly the highlighted word, wherever this layer happens to place it.
        final String text = source.getVisibility() == View.VISIBLE ? source.getText().toString() : null;
        final boolean hadText = proxy.getVisibility() == View.VISIBLE;
        if (text == null || text.length() == 0) {
            if (proxy.getVisibility() != View.GONE) proxy.setVisibility(View.GONE);
        } else {
            final boolean textChanged = !text.contentEquals(proxy.getText());
            if (textChanged) proxy.setText(text);

            if (!hadText) {
                // Only asked for once, on the transition into having something to say:
                // a real popup opening afterward is added or shown later than this and
                // is left to win the same way, rather than being fought for it every
                // 50 ms.
                proxy.setVisibility(View.VISIBLE);
                layer.bringChildToFront(proxy);
                reconsiderChildren(layer);
            }

            // recomputeChildImportance() — whether asked for above or run again on its
            // own by whatever else in the app adds or removes a child of this layer —
            // marks a winning child AUTO, the same value a plain group gets when it is
            // only being asked to let a screen reader through to its own real children.
            // A leaf with nothing further inside it needs the harder YES to be reported
            // as content in its own right, and since a later recompute can undo that as
            // easily as the first one set it, this is not a one-time fix: it is put
            // back whenever it is not already there, which in practice is rare enough
            // not to matter.
            if (proxy.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_YES) {
                proxy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            }
            // Every flag on the view can read exactly like an exposed node and a
            // service still answer from before this caption existed or changed: it
            // builds its picture of a window from change events, not by re-reading
            // views on demand.
            if (!hadText || textChanged) {
                proxy.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            }
        }
        return proxy;
    }

    /**
     * Asks the layer to recompute which of its children are exposed to accessibility —
     * the app's own {@code AccessibilityLayerLayout.recomputeChildImportance()} (real
     * name recovered by decompiling the app with a hand-written Tiny v2 mapping; see
     * {@code reverse-engineering/youtube/} at the repository root), a plain loop that
     * marks each child important or not by calling {@code isChildImportant(View)} on
     * it: the last visible child in the list, plus up to three specific views the
     * layer keeps track of by reference, are important; everything else is not.
     *
     * The constructor wires this to run whenever a child is added to or removed from
     * the layer. Measured live against a running app with Frida, though — hooking the
     * add callback and this method directly, then adding a view the ordinary way — kept
     * showing no call reaching either hook, while invoking the method directly, by
     * hand, worked precisely and immediately every time. Both readings are consistent
     * with that: either the app is not actually calling this method for a view added
     * from outside its own code, or it is and Frida's hook simply never caught it (a
     * known limitation for very short, early-compiled methods). Calling it here does
     * not depend on knowing which.
     *
     * Its real name is a single obfuscated letter in the compiled app and certain to be
     * a different one on another build, so it is found by shape instead of by name: the
     * one public method the layer declares directly on itself (not inherited from
     * View/ViewGroup) that takes nothing and returns nothing — matching exactly this
     * one method here. Caption text still works precisely without this; a build where
     * it stops matching only means the caption goes back to being invisible to a screen
     * reader or {@code uiautomator dump}, not that anything breaks.
     */
    @Nullable
    private static Method recomputeMethod;
    private static boolean recomputeMethodSearched;

    private static void reconsiderChildren(ViewGroup layer) {
        if (!recomputeMethodSearched) {
            recomputeMethodSearched = true;
            recomputeMethod = findRecomputeMethod(layer.getClass());
            Logger.printDebug(() -> "Accessibility recompute method: "
                    + (recomputeMethod == null ? "not found" : recomputeMethod.getName()));
        }
        if (recomputeMethod == null) return;

        try {
            recomputeMethod.invoke(layer);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not ask the accessibility layer to look again", ex);
        }
    }

    @Nullable
    private static Method findRecomputeMethod(Class<?> layerClass) {
        Method found = null;
        for (Method method : layerClass.getDeclaredMethods()) {
            if (method.getParameterCount() != 0) continue;
            if (method.getReturnType() != void.class) continue;
            if (!Modifier.isPublic(method.getModifiers())) continue;

            // More than one candidate is not a match this can trust to mean the right
            // thing; leaving it unset is safer than guessing between them.
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    private static TextView newProxy(Context context) {
        TextView proxy = new TextView(context);
        // Real text, real bounds once laid out, real VISIBLE state: everything
        // accessibility tooling checks. Nothing a person looking at the screen would
        // ever see: no background, and text the same colour as nothing.
        proxy.setTextColor(Color.TRANSPARENT);
        proxy.setBackground(null);
        proxy.setClickable(false);
        proxy.setFocusable(false);
        proxy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        // A view defaults to VISIBLE; without setting it GONE here, the very first
        // caption to arrive would not read as a transition into having something to
        // say, and would never ask to be brought to the front.
        proxy.setVisibility(View.GONE);
        return proxy;
    }

    private static ViewGroup.LayoutParams proxyLayoutParams(ViewGroup layer) {
        if (layer instanceof FrameLayout) {
            return new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        }
        return new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /**
     * @return The nearest ancestor of the given view whose class is named
     *         {@code AccessibilityLayerLayout}, cached from the last search that found
     *         one and re-searched only once that one is gone.
     */
    @Nullable
    private static ViewGroup layer(View anyViewInThePlayer) {
        ViewGroup cached = layerRef.get();
        if (cached != null && cached.isAttachedToWindow()) return cached;

        for (View at = anyViewInThePlayer; at != null; ) {
            if (at instanceof ViewGroup && "AccessibilityLayerLayout".equals(at.getClass().getSimpleName())) {
                layerRef = new WeakReference<>((ViewGroup) at);
                return (ViewGroup) at;
            }
            Object parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    private AccessibleCaption() {
    }
}
