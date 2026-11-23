const Java = require("frida-java-bridge").default;

// Frida's own JS thread is where the bridge frees the Java handles it no longer needs,
// and that free is a JNI call. Java.perform attaches the thread only for the length of
// the call and lets go again, so a handle freed afterwards is a JNI call from a thread
// the runtime knows nothing about, which aborts the whole app ("a thread is making JNI
// calls without being attached"). Attaching once and never letting go keeps an env on
// that thread for every later free.
Java.perform(function () {
    Java.vm.attachCurrentThread();
});

// Dispatches a real, multi-step touch gesture through the window's own root
// (DecorView), not straight to the caption line - going through the root means the
// real Android dispatch chain runs, including every ancestor's own
// onInterceptTouchEvent, which is exactly the mechanism that let the player steal a
// downward drag before CaptionLineView's arm-delay fix (see CaptionLineView.java's
// ARM_DELAY_MILLISECONDS doc comment). A shortcut straight to the child bypasses that
// chain entirely and could not have caught this bug.

function decorView() {
    var found = null;
    Java.choose("com.android.internal.policy.DecorView", {
        onMatch: function (dv) {
            try {
                if (!dv.isAttachedToWindow()) return;
                if (dv.getWidth() === 0 || dv.getHeight() === 0) return;
                // Java.retain, because what onMatch is handed only lives for the
                // length of the callback: keeping the handle itself and using it
                // after the choose has returned leaves the bridge holding a
                // reference that is no longer valid, and it dies on the collector's
                // own thread later, inside DeleteGlobalRef, taking the app with it.
                // The dispatch below runs long after this callback is over.
                found = Java.retain(dv);
            } catch (e) {}
        },
        onComplete: function () {}
    });
    return found;
}

function lineOf(fieldName) {
    var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
    var f = Overlay.class.getDeclaredField(fieldName);
    f.setAccessible(true);
    var weakRef = Java.cast(f.get(null), Java.use("java.lang.ref.WeakReference"));
    return weakRef.get();
}

function spokenLine() {
    return lineOf("spokenLineRef");
}

function secondLine() {
    return lineOf("secondLineRef");
}

function boundsOf(view, resolve) {
    if (view === null) { resolve({ error: "no line" }); return; }
    var View = Java.use("android.view.View");
    var viewCast = Java.cast(view, View);
    var loc = Java.array('int', [0, 0]);
    viewCast.getLocationOnScreen(loc);
    resolve({
        x1: loc[0], y1: loc[1],
        x2: loc[0] + viewCast.getWidth(), y2: loc[1] + viewCast.getHeight(),
        visible: viewCast.getVisibility() === 0,
        alpha: viewCast.getAlpha()
    });
}

function stateOf(view, resolve) {
    if (view === null) { resolve({ error: "no line" }); return; }
    var CLV = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLineView");
    function f(name) {
        var field = CLV.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getBoolean(view);
    }
    resolve({
        armedForDrag: f("armedForDrag"),
        dragging: f("dragging"),
        draggable: f("draggable"),
        requireLongPressToDrag: f("requireLongPressToDrag"),
        alpha: Java.cast(view, Java.use("android.view.View")).getAlpha()
    });
}

var downTime = null;

// Looked up once rather than per dispatch. Every Java.use, Java.cast and Java.choose
// hands back a wrapper the bridge has to free again when the collector gets to it,
// and a gesture is hundreds of dispatches: doing all of that per touch churned
// through wrappers fast enough that the bridge was still freeing references from a
// thread ART had never been told about, which is a null art::Thread and a SIGSEGV
// inside DeleteGlobalRef.
var classes = null;
var cachedDecor = null;

function bridgeClasses() {
    if (classes === null) {
        classes = {
            MotionEvent: Java.use("android.view.MotionEvent"),
            SystemClock: Java.use("android.os.SystemClock"),
            View: Java.use("android.view.View")
        };
    }
    return classes;
}

function currentDecorView() {
    // The window root only changes when the app builds a new one, so the search is
    // worth doing once and checking rather than repeating for every touch.
    if (cachedDecor !== null) {
        try {
            if (cachedDecor.isAttachedToWindow() && cachedDecor.getWidth() > 0) {
                return cachedDecor;
            }
        } catch (e) {}
        cachedDecor = null;
    }
    cachedDecor = decorView();
    return cachedDecor;
}

function dispatch(action, x, y) {
    var dv = currentDecorView();
    if (dv === null) throw new Error("no DecorView");
    var c = bridgeClasses();
    var now = c.SystemClock.uptimeMillis();
    if (action === 0) downTime = now; // ACTION_DOWN
    var event = c.MotionEvent.obtain(downTime, now, action, x, y, 0);
    var viewCast = Java.cast(dv, c.View);
    var consumed = viewCast.dispatchTouchEvent(event);
    event.recycle();
    return consumed;
}

rpc.exports = {
    spokenBounds: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var view = spokenLine();
                    if (view === null) { resolve({ error: "no spoken line" }); return; }
                    var View = Java.use("android.view.View");
                    var viewCast = Java.cast(view, View);
                    var loc = Java.array('int', [0, 0]);
                    viewCast.getLocationOnScreen(loc);
                    resolve({
                        x1: loc[0], y1: loc[1],
                        x2: loc[0] + viewCast.getWidth(), y2: loc[1] + viewCast.getHeight(),
                        y: viewCast.getY()
                    });
                } catch (e) {
                    resolve({ error: e.toString() + " " + e.stack });
                }
            });
        });
    },

    // action: 0=DOWN, 2=MOVE, 1=UP, 3=CANCEL. x/y are screen-absolute (DecorView is
    // the window root, so its own coordinate space is screen space).
    touch: function (action, x, y) {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var dv = decorView();
                    var consumed = dispatch(action, x, y);
                    resolve({ consumed: consumed, decorHash: dv === null ? null : dv.hashCode() });
                } catch (e) {
                    resolve({ error: e.toString() + " " + e.stack });
                }
            });
        });
    },

    spokenState: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var view = spokenLine();
                    if (view === null) { resolve({ error: "no spoken line" }); return; }
                    var CLV = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLineView");
                    function f(name) {
                        var field = CLV.class.getDeclaredField(name);
                        field.setAccessible(true);
                        return field.getBoolean(view);
                    }
                    resolve({
                        armedForDrag: f("armedForDrag"),
                        dragging: f("dragging"),
                        draggable: f("draggable"),
                        requireLongPressToDrag: f("requireLongPressToDrag"),
                        alpha: Java.cast(view, Java.use("android.view.View")).getAlpha()
                    });
                } catch (e) {
                    resolve({ error: e.toString() + " " + e.stack });
                }
            });
        });
    },

    parentChain: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var view = spokenLine();
                    if (view === null) { resolve({ error: "no spoken line" }); return; }
                    var View = Java.use("android.view.View");
                    var viewCast = Java.cast(view, View);
                    var Obj = Java.use("java.lang.Object");
                    var chain = [];
                    var parent = viewCast.getParent();
                    var depth = 0;
                    while (parent !== null && depth < 20) {
                        var asObj = Java.cast(parent, Obj);
                        var className = asObj.getClass().getName();
                        try {
                            var pv = Java.cast(parent, View);
                            chain.push(className + " vis=" + pv.getVisibility()
                                + " alpha=" + pv.getAlpha() + " clickable=" + pv.isClickable());
                            parent = pv.getParent();
                        } catch (e) {
                            chain.push("non-view parent: " + className);
                            break;
                        }
                        depth++;
                    }
                    resolve({ chain: chain, spokenHash: view.hashCode() });
                } catch (e) {
                    resolve({ error: e.toString() + " " + e.stack });
                }
            });
        });
    },

    // The room a line actually has to move in: its own parent, which is the overlay
    // covering the player, not the whole window.
    overlayBounds: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var view = spokenLine();
                    if (view === null) { resolve({ error: "no line" }); return; }
                    var View = Java.use("android.view.View");
                    var parent = Java.cast(view, View).getParent();
                    if (parent === null) { resolve({ error: "no parent" }); return; }
                    boundsOf(Java.cast(parent, View), resolve);
                } catch (e) {
                    resolve({ error: e.toString() });
                }
            });
        });
    },

    // The same test CaptionLineView.isFadedAway() makes before it will take a touch
    // at all: the line's own alpha times every ancestor's, with anything not visible
    // counting as gone. While the player's own controls are up the overlay is faded
    // out of their way and touches belong to the player, so a drag tested then is
    // testing nothing.
    fadedAway: function (which) {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    var view = which === "second" ? secondLine() : spokenLine();
                    if (view === null) { resolve({ error: "no line" }); return; }
                    var View = Java.use("android.view.View");
                    var viewCast = Java.cast(view, View);
                    var shown = viewCast.getAlpha();
                    var parent = viewCast.getParent();
                    var depth = 0;
                    while (parent !== null && depth < 20) {
                        var pv;
                        try {
                            pv = Java.cast(parent, View);
                        } catch (e) {
                            break;
                        }
                        if (pv.getVisibility() !== 0) {
                            resolve({
                                faded: true, shown: 0,
                                hiddenBy: Java.cast(parent, Java.use("java.lang.Object"))
                                    .getClass().getName(),
                                visibility: pv.getVisibility(),
                                depth: depth
                            });
                            return;
                        }
                        shown *= pv.getAlpha();
                        parent = pv.getParent();
                        depth++;
                    }
                    resolve({ faded: shown < 0.95, shown: shown });
                } catch (e) {
                    resolve({ error: e.toString() });
                }
            });
        });
    },

    secondBounds: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    boundsOf(secondLine(), resolve);
                } catch (e) {
                    resolve({ error: e.toString() });
                }
            });
        });
    },

    secondState: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                try {
                    stateOf(secondLine(), resolve);
                } catch (e) {
                    resolve({ error: e.toString() });
                }
            });
        });
    },

    playerType: function () {
        return new Promise(function (resolve) {
            Java.perform(function () {
                try {
                    var PlayerType = Java.use("app.morphe.extension.youtube.shared.PlayerType");
                    resolve(PlayerType.getCurrent().toString());
                } catch (e) {
                    resolve("ERR:" + e);
                }
            });
        });
    }
};
