const Java = require("frida-java-bridge").default;

// Reports every caption track the app's own network stack fetches, with the status
// YouTube answered: the way to see how the app itself asks for a track it shows, a
// translation picked in its own captions menu included. Run it with attach_log.py.
//
// bmeu is the Cronet response info of YouTube 20.40.45 (the class extending
// org.chromium.net.UrlResponseInfo); it is renamed in every build.
Java.perform(function () {
    const Info = Java.use("bmeu");
    Info.getHttpStatusCode.implementation = function () {
        const code = this.getHttpStatusCode();
        const url = "" + this.getUrl();
        if (url.indexOf("timedtext") >= 0) send({ kind: "answer", url: url, code: code });
        return code;
    };
    send({ kind: "ready" });
});
