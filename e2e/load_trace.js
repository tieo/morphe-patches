const Java = require("frida-java-bridge").default;

// Prints what the app's network stack is answered while a video loads, with the time
// since the script started: the player and next requests, Onesie (the request that
// brings the player response and the first media together), the media chunks and the
// caption tracks. Media chunks answered 200 are counted per second rather than listed;
// anything else is listed. Run on the phone with `phone_frida.sh -l load_trace.js`.
//
// bmeu is the Cronet response info of YouTube 20.40.45 (the class extending
// org.chromium.net.UrlResponseInfo); it is renamed in every build.
const started = Date.now();
const seen = new Set();
let chunks = 0;
let chunkBytes = 0;

function kind(url) {
    if (url.indexOf("/videoplayback") >= 0) return url.indexOf("onesie") >= 0 ? "onesie" : "media";
    if (url.indexOf("/initplayback") >= 0 || url.indexOf("onesie") >= 0) return "onesie";
    if (url.indexOf("/youtubei/v1/player") >= 0) return "player";
    if (url.indexOf("/youtubei/v1/next") >= 0) return "next";
    if (url.indexOf("/timedtext") >= 0) return "captions";
    if (url.indexOf("/youtubei/") >= 0) return "innertube";
    return null;
}

function stamp() {
    return ((Date.now() - started) / 1000).toFixed(2).padStart(7) + "s";
}

Java.perform(function () {
    const Info = Java.use("bmeu");
    Info.getHttpStatusCode.implementation = function () {
        const code = this.getHttpStatusCode();
        const url = "" + this.getUrl();
        const k = kind(url);
        if (k === null) return code;
        // The same response is asked for its status more than once.
        const key = this.hashCode() + ":" + code;
        if (seen.has(key)) return code;
        seen.add(key);
        if (k === "media" && code === 200) {
            chunks++;
            try {
                chunkBytes += parseInt("" + this.getReceivedByteCount(), 10) || 0;
            } catch (e) {
                // Counted without bytes when the build has no such method.
            }
            return code;
        }
        const path = url.replace(/^https:\/\/[^/]+/, "").split("?")[0];
        const itag = (url.match(/[?&]itag=(\d+)/) || [])[1];
        console.log(stamp() + "  " + k.padEnd(9) + " " + code + "  " + path
            + (itag ? "  itag " + itag : "") + "  (" + this.getNegotiatedProtocol() + ")");
        return code;
    };
    setInterval(function () {
        if (chunks === 0) return;
        console.log(stamp() + "  media     200 x" + chunks + "  " + (chunkBytes / 1048576).toFixed(1) + " MB");
        chunks = 0;
        chunkBytes = 0;
    }, 1000);
    console.log(stamp() + "  tracing; open a video");
});
