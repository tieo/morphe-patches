const Java = require("frida-java-bridge").default;

// Frida's own JS thread is where the bridge frees the Java handles it no longer needs,
// and that free is a JNI call. Java.perform attaches the thread only for the length of
// the call and lets go again, so a handle freed afterwards is a JNI call from a thread
// the runtime knows nothing about, which aborts the whole app. Attaching once and never
// letting go keeps an env on that thread for every later free.
Java.perform(function () {
    Java.vm.attachCurrentThread();
});

// The player's own control row, child by child, with the real bounds of each.
//
// The row is one canvas as far as any hierarchy walk is concerned - its icons are drawn
// rather than mounted - but the groups the app lays that canvas out in are real views
// with real geometry, which is what says whether a button sits where its row does.
rpc.exports = {
  controls: function () {
    return new Promise(function (resolve) {
      Java.perform(function () {
        var out = { rows: [] };
        var View = Java.use("android.view.View");
        var ViewGroup = Java.use("android.view.ViewGroup");
        var Resources = Java.use("android.content.res.Resources");

        function drop(handle) {
          try { if (handle !== null && handle !== undefined && handle.$dispose) handle.$dispose(); } catch (e) {}
        }

        function nameOf(view) {
          var id = view.getId();
          if (id === -1) return null;
          var resources = null, name = null;
          try {
            resources = view.getResources();
            name = Java.cast(resources, Resources).getResourceEntryName(id);
          } catch (e) {
          } finally {
            drop(resources);
          }
          return name;
        }

        function box(view) {
          var loc = Java.array('int', [0, 0]);
          view.getLocationOnScreen(loc);
          var rect = {
            x1: loc[0], y1: loc[1],
            x2: loc[0] + view.getWidth(), y2: loc[1] + view.getHeight(),
            vis: view.getVisibility(), alpha: view.getAlpha()
          };
          drop(loc);
          return rect;
        }

        function walk(view, depth, into) {
          var self = null, group = null;
          try {
            self = Java.cast(view, View);
            var rect = box(self);
            var name = nameOf(self);
            if (name !== null) {
              rect.name = name;
              rect.depth = depth;
              into.push(rect);
            }
            if (depth > 30) return;
            group = Java.cast(view, ViewGroup);
            for (var i = 0; i < group.getChildCount(); i++) {
              var child = group.getChildAt(i);
              walk(child, depth + 1, into);
              drop(child);
            }
          } catch (e) {
          } finally {
            drop(group);
            drop(self);
          }
        }

        // Any attached window root, so this reads the same on a build that does not
        // carry this patch at all, which is the only way to tell what the patch changed
        // about the player's own rows from what the app draws that way by itself.
        function fromTheWindowRoot() {
          var roots = [];
          Java.choose("com.android.internal.policy.DecorView", {
            onMatch: function (decor) {
              try {
                if (decor.isAttachedToWindow() && decor.getWidth() > 0) roots.push(Java.retain(decor));
              } catch (e) {}
            },
            onComplete: function () {}
          });
          for (var i = 0; i < roots.length; i++) {
            walk(roots[i], 0, out.rows);
            drop(roots[i]);
          }
        }

        try {
          var Overlay = Java.use("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
          var Layout = Java.use("app.morphe.extension.youtube.bettercaptions.CaptionLayout");
          var field = Overlay.class.getDeclaredField("overlayRef");
          field.setAccessible(true);
          var weak = Java.cast(field.get(null), Java.use("java.lang.ref.WeakReference"));
          var overlay = weak.get();
          if (overlay === null) throw new Error("no overlay");
          var overlayView = Java.cast(overlay, View);
          var controls = Layout.controls(overlayView);
          if (controls === null) throw new Error("no controls group");
          var group = Java.cast(controls, View);
          out.controls = box(group);
          walk(controls, 0, out.rows);
          drop(group); drop(controls); drop(overlayView); drop(overlay); drop(weak); drop(field);
        } catch (e) {
          out.error = "" + e;
        }
        if (out.rows.length === 0) {
          try {
            fromTheWindowRoot();
            out.error = null;
          } catch (e) {
            out.error = "" + e;
          }
        }
        resolve(out);
      });
    });
  }
};
