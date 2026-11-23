const Java = require("frida-java-bridge").default;
rpc.exports = {
  loaded: function () {
    return new Promise(function (resolve) {
      Java.perform(function () {
        try {
          var CL = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLines");
          var out = {};
          var f = CL.class.getDeclaredField("loaded");
          f.setAccessible(true);
          var loaded = f.get(null);
          if (loaded === null) { resolve({ loaded: null }); return; }
          var Obj = Java.use("java.lang.Object");
          var cls = Java.cast(loaded, Obj).getClass();
          var fields = cls.getDeclaredFields();
          for (var i = 0; i < fields.length; i++) {
            var fl = fields[i];
            fl.setAccessible(true);
            var v = fl.get(loaded);
            var name = fl.getName();
            if (v === null) { out[name] = null; continue; }
            try {
              var asList = Java.cast(v, Java.use("java.util.List"));
              out[name] = "List(" + asList.size() + ")";
            } catch (e) {
              out[name] = "" + v;
            }
          }
          resolve(out);
        } catch (e) {
          resolve({ error: e.toString() });
        }
      });
    });
  }
};
