const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// The document the screen is checked against: every word of the line on top, with the
// moment it is spoken and the characters it occupies in the sentence as displayed.
// CaptionLines works those ranges out for its own drawing and hands them over here as
// text, so nothing has to be worked out twice or read across the bridge as an array.
rpc.exports = {
    words: function () {
        return new Promise(function (resolve) {
            var out = { error: null, words: [] };
            Java.perform(function () {
                try {
                    var Lines = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines");
                    var written = Lines.everyWordOnShow();
                    var lines = ("" + written).split("\n");
                    for (var i = 0; i < lines.length; i++) {
                        if (!lines[i]) continue;
                        var parts = lines[i].split("\t");
                        if (parts.length < 5) continue;
                        out.words.push({
                            startMs: parseInt(parts[0], 10),
                            cueEndMs: parseInt(parts[1], 10),
                            spanStart: parseInt(parts[2], 10),
                            spanEnd: parseInt(parts[3], 10),
                            text: parts.slice(4).join("\t")
                        });
                    }
                } catch (e) {
                    out.error = "" + e;
                }
            });
            resolve(out);
        });
    }
};
