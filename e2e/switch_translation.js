const Java = require("frida-java-bridge").default;

// Frida's own JS thread is where the bridge frees the Java handles it no longer needs,
// and that free is a JNI call. Attaching once and never letting go keeps an env on that
// thread for every later free (see state_agent.js).
Java.perform(function () {
    Java.vm.attachCurrentThread();
});

// Two picks in quick succession in the translation picker, for this video only: German,
// then English straight after, the way a viewer changing their mind does it. Which load
// ends up on screen is what is being asked.
Java.perform(function () {
    var Lines = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines");
    var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
    var Info = Java.use("app.morphe.extension.youtube.patches.VideoInformation");
    var String = Java.use("java.lang.String");
    var videoId = Info.getVideoId();
    var spoken = Lines.upperLanguage();
    var translations = Lines.translations.value;
    translations.choose(videoId, spoken, String.$new("de"), false);
    Overlay.refreshNow();
    translations.choose(videoId, spoken, String.$new("en"), false);
    Overlay.refreshNow();
    send("done");
});
