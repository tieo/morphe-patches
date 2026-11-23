const Java = require("frida-java-bridge").default;
rpc.exports = {
  mark: function (key) {
    return new Promise(function (resolve) {
      Java.perform(function () {
        try {
          var Fragment = Java.use(
            "app.morphe.extension.youtube.settings.preference.YouTubePreferenceFragment");
          Fragment.navigateToOnNextOpen(key);
          resolve({ marked: key });
        } catch (e) {
          resolve({ error: e.toString() });
        }
      });
    });
  }
};
