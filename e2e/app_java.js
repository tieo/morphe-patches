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
            // Every loader but the one kept is disposed of here, on this attached thread:
            // a wrapper left for the collector releases its global reference from a
            // thread the VM does not know, and the app aborts on it.
            for (const loader of Java.enumerateClassLoadersSync()) {
                let own = false;
                if (!picked) {
                    try {
                        const found = loader.findClass(OWN_CLASS);
                        if (found && found.$dispose) found.$dispose();
                        own = true;
                    } catch (e) {
                        // Not this one.
                    }
                }
                if (own) {
                    Java.classFactory.loader = loader;
                    picked = true;
                } else if (loader.$dispose) {
                    loader.$dispose();
                }
            }
        }
        return body();
    });
};

export default Java;
