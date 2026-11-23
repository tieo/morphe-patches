const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// How big the window's view tree is, and how long one full walk of it takes on the main
// thread - the walk the captions make to find the video's surface.
rpc.exports = {
    measure: function () {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                Java.perform(function () {
                    var out = {};
                    try {
                        var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                        var ref = Overlay.class.getDeclaredField("overlayRef");
                        ref.setAccessible(true);
                        var weak = Java.cast(ref.get(null), Java.use("java.lang.ref.WeakReference"));
                        var overlay = Java.cast(weak.get(), Java.use("android.view.View"));
                        var root = overlay.getRootView();
                        var Group = Java.use("android.view.ViewGroup");
                        var count = 0;
                        var stack = [root];
                        while (stack.length) {
                            var v = stack.pop();
                            count++;
                            try {
                                var g = Java.cast(v, Group);
                                for (var i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
                            } catch (e) {}
                        }
                        out.views = count;

                        var System = Java.use("java.lang.System");
                        var t0 = System.nanoTime();
                        for (var k = 0; k < 20; k++) Overlay.surfaceIn(root, 0);
                        out.surfaceWalkMicros = (System.nanoTime() - t0) / 20 / 1000;
                    } catch (e) { out.error = "" + e; }
                    resolve(out);
                });
            });
        });
    }
};
