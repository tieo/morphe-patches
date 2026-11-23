const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// What the per-frame questions about the player's buttons cost on the main thread:
// controlsShowing, controls and playerHasHiddenTheButtons, each asked many times over
// against the call overhead of a method that does next to nothing.
rpc.exports = {
    measure: function (times) {
        return new Promise(function (resolve) {
            Java.scheduleOnMainThread(function () {
                Java.perform(function () {
                    var out = {};
                    try {
                        var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                        var Layout = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLayout");
                        var ref = Overlay.class.getDeclaredField("overlayRef");
                        ref.setAccessible(true);
                        var weak = Java.cast(ref.get(null), Java.use("java.lang.ref.WeakReference"));
                        var overlay = Java.cast(weak.get(), Java.use("android.view.View"));
                        var System = Java.use("java.lang.System");
                        function time(body) {
                            var t0 = System.nanoTime();
                            for (var k = 0; k < times; k++) body();
                            return (System.nanoTime() - t0) / times / 1000;
                        }
                        out.baselineMicros = time(function () { Layout.fractionY(100, 10, 5); });
                        out.controlsShowingMicros = time(function () { Layout.controlsShowing(overlay); });
                        out.controlsMicros = time(function () { Layout.controls(overlay); });
                        out.playerHasHiddenMicros = time(function () { Layout.playerHasHiddenTheButtons(overlay); });
                        // What each of those used to do before it looked at anything:
                        // an identifier looked up by name, and a search of the window.
                        var Utils = Java.use("app.morphe.extension.shared.Utils");
                        var Type = Java.use("app.morphe.extension.shared.ResourceType");
                        var root = overlay.getRootView();
                        out.lookupByNameMicros = time(function () {
                            Utils.getResourceIdentifier(Type.ID.value, "player_control_play_pause_replay_button");
                        });
                        var playId = Utils.getResourceIdentifier(Type.ID.value, "player_control_play_pause_replay_button");
                        out.findInWindowMicros = time(function () { root.findViewById(playId); });
                    } catch (e) { out.error = "" + e; }
                    resolve(out);
                });
            });
        });
    }
};
