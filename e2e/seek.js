const Java = require("frida-java-bridge").default;

rpc.exports = {
  seek: function (ms) {
    return new Promise(function (resolve) {
      Java.scheduleOnMainThread(function () {
        Java.perform(function () {
          try {
            var VideoInformation = Java.use("app.morphe.extension.youtube.patches.VideoInformation");
            VideoInformation.seekTo(ms);
            resolve({ seeked: true });
          } catch (e) {
            resolve({ seekError: e.toString() + " " + e.stack });
          }
        });
      });
    });
  }
};
