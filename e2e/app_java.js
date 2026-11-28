import Java from "frida-java-bridge";

// The Java bridge, set to the patched app's own class loader.
//
// A YouTube process that has opened a WebView holds WebView's class loader beside its
// own, and the bridge can settle on that one; every class of the patch is then "not
// found", and the suite reads that as the player never coming up. The loader that can
// find the patch's own classes is picked once, on the first Java.perform.
const OWN_CLASS = "app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay";

let picked = false;
const perform = Java.perform.bind(Java);

Java.perform = function (body) {
    return perform(function () {
        if (!picked) {
            for (const loader of Java.enumerateClassLoadersSync()) {
                try {
                    loader.findClass(OWN_CLASS);
                    Java.classFactory.loader = loader;
                    picked = true;
                    break;
                } catch (e) {
                    // Not this one.
                }
            }
        }
        return body();
    });
};

export default Java;
