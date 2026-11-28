const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// How long the dictionary sheet takes to show a word's meanings: opens the sheet for a
// word the way a tap does, then watches for its "Looking it up" line to go, which is the
// moment the meanings replace it. Opened directly rather than by a tap, so the time is
// the lookup's own and not how long a tap takes to land.
var LOADING = "Looking it up";

function sheetDialog() {
    var Sheet = Java.use("app.morphe.extension.youtube.bettercaptions.ui.WordSheet");
    var field = Sheet.class.getDeclaredField("onScreen");
    field.setAccessible(true);
    var reference = field.get(null);
    if (reference === null) return null;
    var dialog = Java.cast(reference, Java.use("java.lang.ref.WeakReference")).get();
    if (dialog === null) return null;
    return Java.cast(dialog, Java.use("android.app.Dialog"));
}

function stillLoading(dialog) {
    var TextView = Java.use("android.widget.TextView");
    var ViewGroup = Java.use("android.view.ViewGroup");
    function find(view) {
        if (TextView.class.isInstance(view)) {
            var text = Java.cast(view, TextView).getText();
            if (text !== null && text.toString().indexOf(LOADING) === 0) return true;
        }
        if (ViewGroup.class.isInstance(view)) {
            var group = Java.cast(view, ViewGroup);
            for (var i = 0; i < group.getChildCount(); i++) {
                if (find(group.getChildAt(i))) return true;
            }
        }
        return false;
    }
    return find(dialog.getWindow().getDecorView());
}

rpc.exports = {
    time: function (word, language) {
        return new Promise(function (resolve) {
            var out = { error: null, ms: -1 };
            Java.perform(function () {
                try {
                    var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var refField = Overlay.class.getDeclaredField("spokenLineRef");
                    refField.setAccessible(true);
                    var line = Java.cast(refField.get(null), Java.use("java.lang.ref.WeakReference")).get();
                    var context = Java.cast(line, Java.use("android.view.View")).getContext();
                    var Sheet = Java.use("app.morphe.extension.youtube.bettercaptions.ui.WordSheet");
                    var started = Date.now();
                    Java.scheduleOnMainThread(function () {
                        Sheet.show(context, word, 0, language, null, null);
                    });
                    var timer = setInterval(function () {
                        Java.perform(function () {
                            try {
                                var dialog = sheetDialog();
                                if (dialog !== null && dialog.isShowing() && !stillLoading(dialog)) {
                                    out.ms = Date.now() - started;
                                    Java.scheduleOnMainThread(function () { dialog.dismiss(); });
                                }
                            } catch (e) {
                                out.error = "" + e;
                            }
                            if (out.ms >= 0 || out.error !== null || Date.now() - started > 20000) {
                                clearInterval(timer);
                                resolve(out);
                            }
                        });
                    }, 10);
                } catch (e) {
                    out.error = "" + e;
                    resolve(out);
                }
            });
        });
    }
};
