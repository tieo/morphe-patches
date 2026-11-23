const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// YouTube refusing machine translations, as it answers them (429), without spending the
// address's quota to provoke it: while refusing, every request for a translated track
// that goes out through the app's network stack comes back refused. Plain tracks pass.
let refusing = false;

Java.perform(function () {
    const Net = Java.use("app.morphe.extension.youtube.bettercaptions.requests.AppNetwork");
    const Response = Java.use("app.morphe.extension.youtube.bettercaptions.requests.AppNetwork$Response");
    Net.get.implementation = function (url, headers, timeout) {
        if (refusing && ("" + url).indexOf("&tlang=") >= 0) {
            return Response.$new(429, Java.array("byte", []));
        }
        return this.get(url, headers, timeout);
    };
});

rpc.exports = {
    refuse: function () { refusing = true; return true; },
    allow: function () { refusing = false; return true; }
};
