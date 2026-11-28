const Java = require("./app_java").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// Every view of the player whose resource name says it is the seek bar or part of it,
// with where it is on screen, so the touch area of the seek bar can be held against the
// caption lines over the picture.
var NAMES = /time_bar|timebar|seek|scrub|progress_bar|youtube_controls_bottom/i;

rpc.exports = {
    bars: function () {
        return new Promise(function (resolve) {
            var out = { error: null, views: [], density: 0 };
            Java.perform(function () {
                var held = [];
                function keep(h) { held.push(h); return h; }
                try {
                    var View = Java.use("android.view.View");
                    var ViewGroup = Java.use("android.view.ViewGroup");
                    var Activity = Java.use("android.app.Activity");
                    Java.choose("com.google.android.apps.youtube.app.watchwhile.MainActivity", {
                        onMatch: function (activity) {
                            var decor = keep(keep(Java.cast(activity, Activity).getWindow()).getDecorView());
                            out.density = keep(decor.getResources()).getDisplayMetrics().density.value;
                            function walk(view) {
                                var id = view.getId();
                                if (id !== -1) {
                                    try {
                                        var name = "" + keep(view.getResources()).getResourceEntryName(id);
                                        if (NAMES.test(name)) {
                                            var loc = keep(Java.array("int", [0, 0]));
                                            view.getLocationOnScreen(loc);
                                            out.views.push({
                                                name: name, cls: "" + view.getClass().getName(),
                                                x1: loc[0], y1: loc[1],
                                                x2: loc[0] + view.getWidth(), y2: loc[1] + view.getHeight(),
                                                shown: view.isShown(), alpha: view.getAlpha()
                                            });
                                        }
                                    } catch (e) {}
                                }
                                if (ViewGroup.class.isInstance(view)) {
                                    var group = keep(Java.cast(view, ViewGroup));
                                    for (var i = 0; i < group.getChildCount(); i++) {
                                        walk(keep(group.getChildAt(i)));
                                    }
                                }
                            }
                            walk(decor);
                        },
                        onComplete: function () {}
                    });
                } catch (e) {
                    out.error = "" + e;
                } finally {
                    for (var i = held.length - 1; i >= 0; i--) {
                        try { if (held[i] && held[i].$dispose) held[i].$dispose(); } catch (e) {}
                    }
                }
            });
            resolve(out);
        });
    }
};
