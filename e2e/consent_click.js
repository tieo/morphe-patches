const Java = require("frida-java-bridge").default;

let CallbackImpl = null;

rpc.exports = {
  clickText: function (text) {
    return new Promise(function (resolve) {
      Java.perform(function () {
        try {
          var found = [];
          Java.choose("android.webkit.WebView", {
            onMatch: function (instance) {
              // Retained, because the handle onMatch is given is only valid for the
              // length of the callback and these are used after the choose returns.
              found.push(Java.retain(instance));
            },
            onComplete: function () {}
          });
          if (found.length === 0) {
            resolve({ error: "no WebView found" });
            return;
          }
          var wv = found[0];
          var js = "(function(){" +
            "var t = '" + text + "';" +
            "var all = Array.from(document.querySelectorAll('*'));" +
            "var matches = all.filter(function(el){" +
            "  var own = (el.innerText || el.textContent || '').trim();" +
            "  if (own !== t) return false;" +
            "  var kids = Array.from(el.children).filter(function(c){" +
            "    return (c.innerText || c.textContent || '').trim() === t;" +
            "  });" +
            "  return kids.length === 0;" +
            "});" +
            "if (matches.length === 0) return 'no leaf match among ' + all.length;" +
            "var visible = matches.filter(function(el){" +
            "  var r = el.getBoundingClientRect();" +
            "  return r.width > 0 && r.height > 0;" +
            "});" +
            "if (visible.length === 0) return 'no visible leaf among ' + matches.length + ' matches';" +
            "var el = visible[0];" +
            "var info = el.tagName + '.' + el.className + ' matches=' + matches.length;" +
            "var rect = el.getBoundingClientRect();" +
            "['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(type){" +
            "  var ev = new MouseEvent(type, {bubbles:true, cancelable:true, view:window," +
            "    clientX: rect.left + rect.width/2, clientY: rect.top + rect.height/2});" +
            "  el.dispatchEvent(ev);" +
            "});" +
            "return 'dispatched on ' + info + ' rect=' + JSON.stringify(rect);" +
            "})()";

          if (CallbackImpl === null) {
            var ValueCallback = Java.use("android.webkit.ValueCallback");
            CallbackImpl = Java.registerClass({
              name: "app.morphe.e2e.ConsentCallback" + Date.now(),
              implements: [ValueCallback],
              methods: {
                onReceiveValue: function (value) {
                  resolve({ result: value ? value.toString() : null, webviews: found.length });
                }
              }
            });
          }
          Java.scheduleOnMainThread(function () {
            wv.evaluateJavascript(js, CallbackImpl.$new());
          });
        } catch (e) {
          resolve({ error: e.toString() + " " + e.stack });
        }
      });
    });
  }
};
