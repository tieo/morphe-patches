const Java = require("frida-java-bridge").default;
rpc.exports = {
  openSettings: function () {
    return new Promise(function (resolve) {
      Java.scheduleOnMainThread(function () {
        Java.perform(function () {
          try {
            var Menu = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsMenu");
            var Utils = Java.use("app.morphe.extension.shared.Utils");
            var Context = Java.use("android.content.Context");
            var ClassArray = Java.use("[Ljava.lang.Class;");
            var types = Java.array("Ljava.lang.Class;", [Context.class]);
            var m = Menu.class.getDeclaredMethod("openSettings", types);
            m.setAccessible(true);
            var args = Java.array("Ljava.lang.Object;", [Utils.getContext()]);
            m.invoke(null, args);
            resolve({ called: true });
          } catch (e) {
            resolve({ error: e.toString() });
          }
        });
      });
    });
  }
};
