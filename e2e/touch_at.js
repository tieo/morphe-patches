const Java = require("./app_java").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// Where the video was when a finger last came down on the line on top, as the line
// itself recorded it for the word tap that follows.
rpc.exports = {
    touchedAt: function () {
        return new Promise(function (resolve) {
            var out = { error: null, ms: null };
            Java.perform(function () {
                try {
                    var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var refField = Overlay.class.getDeclaredField("spokenLineRef");
                    refField.setAccessible(true);
                    var line = Java.cast(refField.get(null), Java.use("java.lang.ref.WeakReference")).get();
                    var LineView = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLineView");
                    var field = LineView.class.getDeclaredField("videoAtTouchMs");
                    field.setAccessible(true);
                    out.ms = field.getLong(line);
                } catch (e) {
                    out.error = "" + e;
                }
            });
            resolve(out);
        });
    }
};
