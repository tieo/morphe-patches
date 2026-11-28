const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// The marked word and the video's own position, read together many times a second and
// handed back in one piece.
//
// Read on the device rather than asked for one reading at a time: a reading asked for
// across the bridge costs a round trip, and on a loaded host that thinned the readings
// out to fewer than twenty a second - wide enough for a word to come and go between two
// of them, which leaves a run with nothing to say about that word either way.
var classCache = {};
function useOnce(name) {
    var held = classCache[name];
    if (held === undefined) {
        held = Java.use(name);
        classCache[name] = held;
    }
    return held;
}

var held = null;
function keep(handle) {
    if (held !== null) held.push(handle);
    return handle;
}

function within(body) {
    held = [];
    try {
        return body();
    } finally {
        for (var i = held.length - 1; i >= 0; i--) {
            try { if (held[i] && held[i].$dispose) held[i].$dispose(); } catch (e) {}
        }
        held = null;
    }
}

function fieldValue(clazz, name) {
    var field = keep(clazz.class.getDeclaredField(name));
    field.setAccessible(true);
    return keep(field.get(null));
}

function longField(clazz, name) {
    var field = keep(clazz.class.getDeclaredField(name));
    field.setAccessible(true);
    return field.getLong(null);
}

function weakGet(reference) {
    if (reference === null) return null;
    var asWeak = keep(Java.cast(reference, useOnce("java.lang.ref.WeakReference")));
    return keep(asWeak.get());
}

function reading() {
    return within(function () {
        var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
        var LineView = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLineView");

        var line = weakGet(fieldValue(Overlay, "spokenLineRef"));
        if (line === null) return null;

        var spoken = keep(Java.cast(line, LineView));
        var startField = keep(LineView.class.getDeclaredField("highlightStart"));
        startField.setAccessible(true);
        var endField = keep(LineView.class.getDeclaredField("highlightEnd"));
        endField.setAccessible(true);

        var drawn = keep(Overlay.class.getDeclaredField("refreshes"));
        drawn.setAccessible(true);

        return {
            at: longField(Overlay, "drawnAt"),
            from: startField.getInt(spoken),
            to: endField.getInt(spoken),
            // The sentence the mark is in, so a mark moving back within one sentence
            // can be told apart from the next sentence starting over at its first word.
            text: "" + keep(spoken.getText()),
            // How many times the lines have been drawn: a word never marked on a device
            // that drew nothing while it was being said is not a word the patch skipped.
            drawn: drawn.getLong(null)
        };
    });
}

rpc.exports = {
    // @param seconds  how long to watch for.
    // @param everyMs  how long to leave between two readings.
    watch: function (seconds, everyMs) {
        return new Promise(function (resolve) {
            var readings = [];
            var error = null;
            var until = Date.now() + seconds * 1000;

            var timer = setInterval(function () {
                try {
                    Java.perform(function () {
                        var one = reading();
                        if (one !== null) readings.push(one);
                    });
                } catch (e) {
                    error = "" + e;
                }
                if (Date.now() >= until || error !== null) {
                    clearInterval(timer);
                    resolve({ error: error, readings: readings });
                }
            }, everyMs);
        });
    }
};
