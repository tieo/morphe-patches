const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

var cache = {};
function useOnce(name) {
    var held = cache[name];
    if (held === undefined) { held = Java.use(name); cache[name] = held; }
    return held;
}

// What the hold on the player's buttons is doing, and whether the tick that ends it is
// still running at all: a hold only ever ends inside an update, and a tick that has
// stopped leaves the buttons off the screen for good.
rpc.exports = {
    look: function () {
        return new Promise(function (resolve) {
            var out = { error: null };
            Java.perform(function () {
                try {
                    var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var SystemClock = useOnce("android.os.SystemClock");

                    var refreshes = Overlay.class.getDeclaredField("refreshes");
                    refreshes.setAccessible(true);
                    out.refreshes = refreshes.getLong(null);

                    var holdField = Overlay.class.getDeclaredField("buttonHold");
                    holdField.setAccessible(true);
                    var hold = holdField.get(null);

                    var because = hold.getClass().getDeclaredField("because");
                    because.setAccessible(true);
                    out.because = "" + because.get(hold);

                    var since = hold.getClass().getDeclaredField("since");
                    since.setAccessible(true);
                    out.sinceAgoMs = SystemClock.elapsedRealtime() - since.getLong(hold);

                    var took = hold.getClass().getDeclaredField("tookThemOff");
                    took.setAccessible(true);
                    out.tookThemOff = took.getBoolean(hold);

                    var Layout = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLayout");
                    var overlayRef = Overlay.class.getDeclaredField("overlayRef");
                    overlayRef.setAccessible(true);
                    var overlay = overlayRef.get(null).get();
                    out.playerHasHiddenItsButtons = overlay === null ? null
                        : Layout.playerHasHiddenTheButtons(overlay);
                    out.overlayVisibility = overlay === null ? null : overlay.getVisibility();
                } catch (e) {
                    out.error = "" + e;
                }
            });
            resolve(out);
        });
    }
};
