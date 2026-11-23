const Java = require("frida-java-bridge").default;

// Frida's own JS thread is where the bridge frees the Java handles it no longer needs,
// and that free is a JNI call. Java.perform attaches the thread only for the length of
// the call and lets go again, so a handle freed afterwards is a JNI call from a thread
// the runtime knows nothing about, which aborts the whole app ("a thread is making JNI
// calls without being attached"). Attaching once and never letting go keeps an env on
// that thread for every later free.
Java.perform(function () {
    Java.vm.attachCurrentThread();
});
Java.perform(function () {
    var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
    Overlay.setCaptionsOn(true);
    send("done");
});
