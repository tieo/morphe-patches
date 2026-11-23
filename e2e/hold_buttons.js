const Java = require("frida-java-bridge").default;

// Puts the patch into exactly the state a word being read leaves behind, minus the word:
// the video stopped, and the player's buttons held off the screen. That is what a sheet
// which went away without its own dismiss listener running leaves - one that never
// opened, one the window took down - and on a stopped picture nothing else was ever able
// to reach that hold again.
//
// The calls are made straight from here rather than posted to the main thread: a posted
// task runs after this script is unloaded again, and the class it was registered in is
// gone by then. Both only set state the overlay acts on in its own time.
Java.perform(function () {
    Java.vm.attachCurrentThread();
    Java.use("app.morphe.extension.youtube.bettercaptions.Playback").pause();
    Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay")
        .keepTheButtonsAway(true);
});
