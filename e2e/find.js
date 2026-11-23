// Reusable Litho element finder for a debuggable Android app, via Frida.
//
// UiAutomator only sees standard Android accessibility nodes. Most of the
// app's own UI (menus, buttons, cards, dialogs) is drawn by Litho, whose
// ComponentHost views ARE real Android Views with real bounds via ordinary
// getLocationOnScreen()/getWidth()/getHeight() -- no accessibility node
// needed -- plus (when present) a real content-description or text content
// readable via reflection (getTextContent().getTextItems()). This dumps
// every currently-mounted, visible, non-empty one with its real screen
// bounds and center point, so a tap can target a real coordinate instead of
// a guessed one.
//
// Known limit, confirmed empirically, not assumed: an always-visible control
// row (e.g. a video player's own CC/gear/play/pause row) can be drawn as
// batched canvas paint inside a single full-screen ComponentHost rather than
// one host per icon -- in that case there is nothing here to find, by
// design of the app's own rendering, not a bug in this script. Use image
// matching for that specific case instead.
//
// Usage: frida -D <device> -p <pid> -l find.js -q --eval 'setTimeout(function(){}, 2500)'
// Optionally edit MAX_Y below to restrict to a screen region (e.g. the top
// control strip) to cut noise.

var MAX_Y = null; // e.g. 700 to only look near the top of the screen

Java.perform(function () {
    var count = 0, withContent = 0;
    Java.choose("com.facebook.litho.ComponentHost", {
        onMatch: function (host) {
            try {
                if (!host.isAttachedToWindow() || host.getVisibility() !== 0) return;
                var w = host.getWidth(), h = host.getHeight();
                if (w === 0 || h === 0) return;
                count++;

                var loc = Java.array('int', [0, 0]);
                host.getLocationOnScreen(loc);
                if (MAX_Y !== null && loc[1] > MAX_Y) return;

                var text = null;
                try {
                    var content = host.getClass().getMethod("getTextContent").invoke(host);
                    if (content !== null) {
                        var items = content.getClass().getMethod("getTextItems").invoke(content);
                        if (items !== null) {
                            var jItems = Java.cast(items, Java.use("java.util.List"));
                            var parts = [];
                            for (var i = 0; i < jItems.size(); i++) {
                                var it = jItems.get(i);
                                if (it !== null) parts.push(it.toString());
                            }
                            if (parts.length) text = parts.join(" | ");
                        }
                    }
                } catch (e2) {}

                var cd = null;
                try {
                    var cdObj = host.getContentDescription();
                    if (cdObj !== null) cd = cdObj.toString();
                } catch (e3) {}

                if (text || cd) {
                    withContent++;
                    var cx = loc[0] + Math.round(w / 2), cy = loc[1] + Math.round(h / 2);
                    console.log("[" + loc[0] + "," + loc[1] + "-" + (loc[0] + w) + "," + (loc[1] + h) + "] " +
                        "center=(" + cx + "," + cy + ") " +
                        (text ? "text=" + JSON.stringify(text) + " " : "") +
                        (cd ? "cd=" + JSON.stringify(cd) : ""));
                }
            } catch (e) {}
        },
        onComplete: function () {
            console.log("--- " + count + " mounted ComponentHosts, " + withContent + " with text/content-description ---");
        }
    });
});
