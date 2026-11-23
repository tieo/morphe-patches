const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// Asks for one translated track from inside the app, the way TimedTextRequest does and
// with none of the identity it adds, to see which of the two YouTube refuses.
rpc.exports = {
    probe: function (videoId, language) {
        return new Promise(function (resolve) {
            Java.perform(function () {
                var out = {};
                try {
                    var Req = Java.use("app.morphe.extension.youtube.bettercaptions.requests.CaptionTracksRequest");
                    var tracks = Req.getRequestForVideoId(videoId).getTracks(5000);
                    var Track = Java.use("app.morphe.extension.youtube.bettercaptions.requests.CaptionTracksRequest$Track");
                    var base = null;
                    for (var i = 0; i < tracks.size(); i++) {
                        var t = Java.cast(tracks.get(i), Track);
                        if (!t.isTranslation.value && t.baseUrl.value.length > 0) { base = t.baseUrl.value; break; }
                    }
                    var url = base.replace(/([?&])fmt=[^&]*/, "$1fmt=json3") + "&tlang=" + language;
                    var URL = Java.use("java.net.URL");
                    var Http = Java.use("java.net.HttpURLConnection");
                    function ask(withIdentity) {
                        var c = Java.cast(URL.$new(url).openConnection(), Http);
                        c.setRequestProperty("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip");
                        if (withIdentity) {
                            var vd = Req.getVisitorData();
                            if (vd !== null) c.setRequestProperty("X-Goog-Visitor-Id", vd);
                            var H = Java.use("app.morphe.extension.youtube.bettercaptions.requests.PlayerRequestHeaders");
                            var m = H.get(); var it = m.entrySet().iterator(); var names = [];
                            while (it.hasNext()) { var e = Java.cast(it.next(), Java.use("java.util.Map$Entry"));
                                c.setRequestProperty("" + e.getKey(), "" + e.getValue()); names.push("" + e.getKey()); }
                            out.headers = names;
                        }
                        var code = c.getResponseCode(); c.disconnect(); return code;
                    }
                    out.url = url;
                    out.withIdentity = ask(true);
                    out.plain = ask(false);
                    out.withIdentityAgain = ask(true);
                } catch (e) { out.error = "" + e; }
                resolve(out);
            });
        });
    }
};
