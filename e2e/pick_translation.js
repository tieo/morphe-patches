const Java = require("frida-java-bridge").default;
Java.perform(function () { Java.vm.attachCurrentThread(); });

// A pick in the translation picker for this video, as the picker makes it.
rpc.exports = {
    pick: function (code) {
        return new Promise(function (resolve) {
            Java.perform(function () {
                const Lines = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines");
                const Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                const Info = Java.use("app.morphe.extension.youtube.patches.VideoInformation");
                const S = Java.use("java.lang.String");
                Lines.translations.value.choose(Info.getVideoId(), Lines.upperLanguage(), S.$new(code), false);
                Overlay.refreshNow();
                resolve(true);
            });
        });
    }
};
