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

// Where the video is actually drawn. Taken straight off the heap rather than by
// walking a window down from its root: the player lives in whichever window the app
// happens to be using at the time, a walk from one root misses it whenever that is not
// the root it started at, and a walk over a whole view tree makes thousands of bridge
// wrappers, which is its own way of killing the app (see the disposal note below).
//
// Every handle is released here, on this thread. A wrapper left to the collector is
// freed on a thread the runtime was never told about, and DeleteGlobalRef with no
// art::Thread of its own is a segfault that takes the app with it.
rpc.exports = {
  surfaces: function () {
    return new Promise(function (resolve) {
      Java.scheduleOnMainThread(function () {
        try {
          var View = Java.use("android.view.View");
          var out = [];

          function drop(handle) {
            try { if (handle !== null && handle.$dispose) handle.$dispose(); } catch (e) {}
          }

          function collect(className) {
            Java.choose(className, {
              onMatch: function (found) {
                var view = null;
                var loc = null;
                try {
                  view = Java.cast(found, View);
                  if (!view.isAttachedToWindow()) return;
                  loc = Java.array('int', [0, 0]);
                  view.getLocationOnScreen(loc);
                  out.push({
                    cls: className,
                    x: loc[0], y: loc[1],
                    w: view.getWidth(), h: view.getHeight(),
                    vis: view.getVisibility()
                  });
                } catch (e) {
                } finally {
                  drop(loc);
                  drop(view);
                }
              },
              onComplete: function () {}
            });
          }

          collect("android.view.SurfaceView");
          collect("android.view.TextureView");
          resolve({ surfaces: out });
        } catch (e) {
          resolve({ error: e.toString() });
        }
      });
    });
  }
};
