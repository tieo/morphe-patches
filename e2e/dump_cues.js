const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// The raw cues of the line on top as the track delivered them, before they are joined
// into sentences: when each starts and ends, its text, and when each of its words
// starts. A highlight that lands on the wrong word is checked against these, since
// they are what CaptionLines picks the current cue and word from.
rpc.exports = {
    cues: function () {
        return new Promise(function (resolve) {
            var out = { error: null, cues: [] };
            Java.perform(function () {
                try {
                    var Lines = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines");
                    var loaded = Lines.loaded.value;
                    var Loaded = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines$Loaded");
                    var upper = Java.cast(Java.cast(loaded, Loaded).upper.value, Java.use("java.util.List"));
                    var Cue = Java.use("app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest$Cue");
                    var Word = Java.use("app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest$Word");
                    for (var i = 0; i < upper.size(); i++) {
                        var cue = Java.cast(upper.get(i), Cue);
                        var words = Java.cast(cue.words.value, Java.use("java.util.List"));
                        var list = [];
                        for (var j = 0; j < words.size(); j++) {
                            var w = Java.cast(words.get(j), Word);
                            list.push([w.startMs.value, w.charStart.value, w.charEnd.value]);
                        }
                        out.cues.push({ startMs: cue.startMs.value, endMs: cue.endMs.value,
                                        text: "" + cue.text.value, words: list });
                    }
                } catch (e) {
                    out.error = "" + e;
                }
            });
            resolve(out);
        });
    }
};
