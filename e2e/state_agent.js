const Java = require("./app_java").default;

// Frida's own JS thread is where the bridge frees the Java handles it no longer needs,
// and that free is a JNI call. Java.perform attaches the thread only for the length of
// the call and lets go again, so a handle freed afterwards is a JNI call from a thread
// the runtime knows nothing about, which aborts the whole app ("a thread is making JNI
// calls without being attached"). Attaching once and never letting go keeps an env on
// that thread for every later free.
Java.perform(function () {
    Java.vm.attachCurrentThread();
});


// Persistent Frida RPC agent: reads Better Captions' real internal state
// directly (reflection on our own extension classes), so a test driver can
// assert on ground truth instead of reading a screenshot. Attach once, call
// rpc.exports.* repeatedly - no per-query re-attach cost.
//
// This only reads OUR OWN extension code's state (all real class names, no
// obfuscation to fight): CaptionLineView text/visibility/bounds, the
// overlay's own bounds vs its parent's (exactly what the fullscreen-resize
// bug was), and every BetterCaptionsSettings value. For the app's OWN Litho
// UI, see find.js instead; for the player's own canvas-drawn icon row, see
// match.py - neither of those needs this agent.

// Class handles are looked up once and kept. Every Java.use makes a wrapper the
// bridge has to free again, and a free that lands on the collector's own thread is a
// DeleteGlobalRef with no art::Thread behind it, which segfaults the app. An agent
// polled several times a second reaches that in under a minute.
var classCache = {};
function useOnce(name) {
    var held = classCache[name];
    if (held === undefined) {
        held = Java.use(name);
        classCache[name] = held;
    }
    return held;
}

// Releases a handle here, on the thread that made it, rather than leaving it to the
// collector. See the note above.
function drop(handle) {
    try {
        if (handle !== null && handle !== undefined && handle.$dispose) handle.$dispose();
    } catch (e) {}
}

// Everything one call reaches for, released together when it ends. A single handle
// left behind is enough: it is freed later, from a thread with no runtime attachment,
// and the app aborts on the spot. `held` is set by each rpc export around its own body.
var held = null;
function keep(handle) {
    if (held !== null) held.push(handle);
    return handle;
}

function releaseAll() {
    if (held === null) return;
    for (var i = held.length - 1; i >= 0; i--) drop(held[i]);
    held = null;
}

// Runs one body with a fresh set of handles to release, whatever the body does.
function within(body) {
    var outer = held;
    held = [];
    try {
        return body();
    } finally {
        releaseAll();
        held = outer;
    }
}

function fieldValue(clazz, name) {
    var f = keep(clazz.class.getDeclaredField(name));
    f.setAccessible(true);
    return keep(f.get(null));
}

function rect(view) {
    if (view === null) return null;
    var loc = keep(Java.array('int', [0, 0]));
    view.getLocationOnScreen(loc);
    return {
        x1: loc[0], y1: loc[1],
        x2: loc[0] + view.getWidth(), y2: loc[1] + view.getHeight(),
        visible: view.getVisibility() === 0
    };
}

var ObjClass = null;
function asRealObject(obj) {
    // Field.get()/a bare Object-typed return only exposes Object's own
    // methods to Frida; cast through java.lang.Object first to read the
    // real runtime class, then re-cast to that to get its real methods.
    if (obj === null) return null;
    if (ObjClass === null) ObjClass = useOnce("java.lang.Object");
    var asObj = keep(Java.cast(obj, ObjClass));
    var className = keep(asObj.getClass()).getName();
    return keep(Java.cast(obj, useOnce(className)));
}

function weakGet(weakRefField) {
    if (weakRefField === null) return null;
    var weakRef = asRealObject(weakRefField);
    var got = keep(weakRef.get());
    return got === null ? null : asRealObject(got);
}

rpc.exports = {
    captionstate: function () {
        return new Promise(function (resolve) {
        var result = { error: null };
        Java.perform(function () {
          // Views are read on the app's main thread, between two frames: read from any
          // other thread they can be caught halfway through a layout pass, at places they
          // are never drawn.
          Java.scheduleOnMainThread(function () {
          within(function () {
            try {
                var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                var Settings = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsSettings");

                var overlayWeak = fieldValue(Overlay, "overlayRef");
                var spokenWeak = fieldValue(Overlay, "spokenLineRef");
                var secondWeak = fieldValue(Overlay, "secondLineRef");

                var overlay = weakGet(overlayWeak);
                var spoken = weakGet(spokenWeak);
                var second = weakGet(secondWeak);

                result.overlay = overlay === null ? null : rect(overlay);
                result.overlayAlpha = overlay === null ? null : overlay.getAlpha();
                if (overlay !== null) {
                    // The part of the overlay the window actually shows, on screen.
                    var seenRect = keep(useOnce("android.graphics.Rect").$new());
                    result.overlaySeen = overlay.getGlobalVisibleRect(seenRect)
                        ? {y1: seenRect.top.value, y2: seenRect.bottom.value} : null;
                }

                if (overlay !== null) {
                    var parentObj = keep(overlay.getParent());
                    if (parentObj !== null) {
                        var Obj = useOnce("java.lang.Object");
                        var parentCast = keep(Java.cast(parentObj, Obj));
                        var parentClassName = keep(parentCast.getClass()).getName();
                        var ParentClass = useOnce(parentClassName);
                        var parentView = keep(Java.cast(parentObj, ParentClass));
                        result.overlayParent = rect(parentView);
                        result.overlayParentClass = parentClassName;
                        result.overlayMatchesParent = overlay.getWidth() === parentView.getWidth()
                            && overlay.getHeight() === parentView.getHeight();
                    }
                }

                function lineInfo(line) {
                    if (line === null) return null;
                    var r = rect(line);
                    var text = null;
                    try { var t = keep(line.getText()); text = t === null ? null : t.toString(); } catch (e) {}
                    r.text = text;
                    // Which word is picked out right now, as character offsets into that
                    // very text: the only way to see the highlight move without reading
                    // pixels, and the thing a word being skipped shows up in.
                    try {
                        var LineView = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLineView");
                        var startField = keep(LineView.class.getDeclaredField("highlightStart"));
                        startField.setAccessible(true);
                        var endField = keep(LineView.class.getDeclaredField("highlightEnd"));
                        endField.setAccessible(true);
                        r.highlightStart = startField.getInt(line);
                        r.highlightEnd = endField.getInt(line);
                    } catch (e) {
                        r.highlightStart = -1;
                        r.highlightEnd = -1;
                    }
                    return r;
                }
                result.spoken = lineInfo(spoken);
                result.second = lineInfo(second);

                function settingBool(name) {
                    var s = keep(Settings[name].value);
                    if (s === null) return null;
                    var v = keep(s.get());
                    return v === null ? null : v.booleanValue();
                }
                function settingStr(name) {
                    var s = keep(Settings[name].value);
                    if (s === null) return null;
                    var v = keep(s.get());
                    return v === null ? null : v.toString();
                }
                result.settings = {
                    enabled: settingBool("ENABLED"),
                    captionsOn: settingBool("CAPTIONS_ON"),
                    ownCaptions: settingBool("OWN_CAPTIONS"),
                    lastTranslation: settingStr("LAST_TRANSLATION"),
                    translationRules: settingStr("TRANSLATION_RULES"),
                    translateAlways: settingBool("TRANSLATE_ALWAYS")
                };

                try {
                    var Info = useOnce("app.morphe.extension.youtube.patches.VideoInformation");
                    result.videoId = "" + Info.getVideoId();
                } catch (e) { result.videoId = "ERR:" + e; }

                try {
                    var LinesClass = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLines");
                    result.lowerLineWanted = LinesClass.lowerLineWanted();
                } catch (e) { result.lowerLineWanted = "ERR:" + e; }

                try {
                    var PlayerType = useOnce("app.morphe.extension.youtube.shared.PlayerType");
                    var current = keep(PlayerType.getCurrent());
                    result.playerType = current.toString();
                } catch (e) { result.playerType = "ERR:" + e; }

                try {
                    var VideoState = useOnce("app.morphe.extension.youtube.shared.VideoState");
                    var vs = keep(VideoState.getCurrent());
                    result.videoState = vs === null ? null : vs.toString();
                } catch (e) { result.videoState = "ERR:" + e; }

                // What the player itself tells its controls: whether its picture moves.
                try {
                    var PlayerState = useOnce("app.morphe.extension.youtube.bettercaptions.PlayerState");
                    var moving = keep(PlayerState.moving());
                    result.playerMoving = moving === null ? null : moving.booleanValue();
                } catch (e) { result.playerMoving = "ERR:" + e; }

                try {
                    result.restingInset = fieldValue(Overlay, "resting").intValue();
                    result.restingAtHeight = fieldValue(Overlay, "restingAtHeight").intValue();
                } catch (e) {}

                try {
                    // What the lines were last drawn at: the player only answers its
                    // own main thread, and this agent runs on one of Frida's.
                    var drawnAt = keep(Overlay.class.getDeclaredField("drawnAt"));
                    drawnAt.setAccessible(true);
                    result.captionTime = drawnAt.getLong(null);
                } catch (e) { result.captionTime = "ERR:" + e; }

                try {
                    var Info = useOnce("app.morphe.extension.youtube.patches.VideoInformation");
                    result.videoLength = Info.getVideoLength();
                } catch (e) {}

                // The real device/window shape - NOT overlayParent, which in
                // small-player mode is just the video's own 16:9 container
                // (always wider than tall from video aspect ratio alone,
                // regardless of device rotation - learned the hard way
                // writing a rotation-detection assertion against it).
                //
                // Taken from the window the captions themselves are in, by walking up
                // to its root. Searching the heap for the window instead means a
                // suspend-every-thread scan on every single poll, and a caller that
                // polls this while the app is rotating deadlocks against the main
                // thread's own configuration change and never comes back.
                try {
                    result.windowBounds = null;
                    if (overlay !== null) {
                        var root = keep(overlay.getRootView());
                        if (root !== null) {
                            var rootWidth = root.getWidth(), rootHeight = root.getHeight();
                            if (rootWidth > 0 && rootHeight > 0) {
                                result.windowBounds = {
                                    x1: 0, y1: 0, x2: rootWidth, y2: rootHeight
                                };
                            }
                        }
                    }
                } catch (e) {}
            } catch (e) {
                result.error = "" + e + "\n" + e.stack;
            }
          });
          // The position Morphe's VideoInformation gives for the video, as against the one
          // the captions read off the player on every frame. It asks the player, which
          // answers only on the app's main thread.
              try {
                  result.appVideoTime = useOnce(
                      "app.morphe.extension.youtube.patches.VideoInformation").getVideoTime();
              } catch (e) {
                  result.appVideoTime = null;
              }
              resolve(result);
          });
        });
        });
    },

    // Which language each line ended up in: the upper line is what the video is spoken
    // in, the lower one what it is translated into.
    linelanguages: function () {
        return new Promise(function (resolve) {
            var result = { error: null };
            Java.perform(function () {
              within(function () {
                try {
                    var Lines = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLines");
                    var upper = Lines.class.getDeclaredMethod("upperLanguage", null);
                    upper.setAccessible(true);
                    var lower = Lines.class.getDeclaredMethod("lowerLanguage", null);
                    lower.setAccessible(true);
                    var noArguments = Java.array("java.lang.Object", []);
                    result.upper = "" + keep(upper.invoke(null, noArguments));
                    result.lower = "" + keep(lower.invoke(null, noArguments));
                    keep(upper); keep(lower);
                    // Which of the video's own tracks is on top, by the name the menu shows.
                    try {
                        var Info = useOnce("app.morphe.extension.youtube.patches.VideoInformation");
                        var shown = keep(Lines.shownOwnTrackOf(Info.getVideoId()));
                        result.ownTrack = shown === null ? null : "" + shown.name.value;
                    } catch (e) { result.ownTrack = "ERR:" + e; }
                } catch (e) {
                    result.error = "" + e;
                }
              });
              resolve(result);
            });
        });
    },

    // Where the bin a caption is dropped on to turn it off stands, and whether it is
    // on screen at all: it only exists while a line is being carried.
    // Where each word of a line is drawn, on screen, with the far half of its last
    // letter picked out: a tap there is the one the layout used to answer with the
    // space after the word. Read from the line's own text layout, the same one the
    // line hit-tests a tap against.
    words: function (which) {
        return new Promise(function (resolve) {
            var result = { error: null, words: [] };
            Java.perform(function () {
              within(function () {
                try {
                    var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var line = weakGet(fieldValue(Overlay, which === "second" ? "secondLineRef" : "spokenLineRef"));
                    if (line === null) { result.error = "no line"; return; }
                    var layout = keep(line.getLayout());
                    var textObj = keep(line.getText());
                    if (layout === null || textObj === null) { result.error = "no layout"; return; }
                    var text = textObj.toString();
                    var loc = keep(Java.array('int', [0, 0]));
                    line.getLocationOnScreen(loc);
                    var left = loc[0] + line.getTotalPaddingLeft();
                    var top = loc[1] + line.getTotalPaddingTop();

                    function wordChar(c) {
                        return /\p{L}/u.test(c) || c === "'" || c === "\u2019" || c === "-";
                    }
                    var index = 0;
                    while (index < text.length) {
                        if (!wordChar(text[index])) { index++; continue; }
                        var start = index;
                        while (index < text.length && wordChar(text[index])) index++;
                        var last = index - 1;
                        var row = layout.getLineForOffset(last);
                        var from = layout.getPrimaryHorizontal(last);
                        var to = layout.getLineForOffset(last + 1) === row && last + 1 < text.length
                            ? layout.getPrimaryHorizontal(last + 1)
                            : layout.getLineRight(row);
                        var middleY = (layout.getLineTop(row) + layout.getLineBottom(row)) / 2;
                        result.words.push({
                            word: text.substring(start, index),
                            // Three quarters of the way across the last letter.
                            farHalfX: Math.round(left + from + (to - from) * 0.75),
                            y: Math.round(top + middleY)
                        });
                    }
                } catch (e) {
                    result.error = "" + e;
                }
              });
              resolve(result);
            });
        });
    },

    // The word the dictionary sheet is open on, or null while none is: the first text
    // the sheet draws is its headword.
    openword: function () {
        return new Promise(function (resolve) {
            var result = { error: null, word: null };
            Java.perform(function () {
              within(function () {
                try {
                    var Sheet = useOnce("app.morphe.extension.youtube.bettercaptions.ui.WordSheet");
                    var dialog = weakGet(fieldValue(Sheet, "onScreen"));
                    if (dialog === null || !dialog.isShowing()) return;
                    var TextView = useOnce("android.widget.TextView");
                    var ViewGroup = useOnce("android.view.ViewGroup");
                    function firstText(view) {
                        if (TextView.class.isInstance(view)) {
                            var t = keep(Java.cast(view, TextView).getText());
                            if (t !== null && t.length() > 0) return t.toString();
                        }
                        if (ViewGroup.class.isInstance(view)) {
                            var group = keep(Java.cast(view, ViewGroup));
                            for (var i = 0; i < group.getChildCount(); i++) {
                                var found = firstText(keep(group.getChildAt(i)));
                                if (found !== null) return found;
                            }
                        }
                        return null;
                    }
                    result.word = firstText(keep(keep(dialog.getWindow()).getDecorView()));
                } catch (e) {
                    result.error = "" + e;
                }
              });
              resolve(result);
            });
        });
    },

    binstate: function () {
        return new Promise(function (resolve) {
            var result = { error: null };
            Java.perform(function () {
              within(function () {
                try {
                    var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var held = fieldValue(Overlay, "bin");
                    if (held === null) {
                        result.bin = null;
                    } else {
                        // The bin's own view, which it owns rather than the overlay:
                        // what it does while it is on screen is its own business (see
                        // CaptionBin), and it animates in and out, so what is read back
                        // here is how it is drawn, not only whether it is there.
                        var Bin = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionBin");
                        var binView = keep(Java.cast(held, Bin).view());
                        result.bin = rect(binView);
                        result.bin.visible = binView.getVisibility() === 0;
                        result.bin.alpha = binView.getAlpha();
                        result.bin.scale = binView.getScaleX();
                        result.bin.shiftedBy = binView.getTranslationX();
                        // How far the lid stands open, 0 shut to 1 wide: drawn on the
                        // view's own thread, so unlike the render-thread moves it can be
                        // asked what it is doing while it does it.
                        var Can = useOnce("app.morphe.extension.youtube.bettercaptions.TrashCan");
                        result.bin.lidOpen = keep(Java.cast(binView, Can)).openness();
                    }
                } catch (e) {
                    result.error = "" + e;
                }
              });
              resolve(result);
            });
        });
    },

    // What the player's own control row is doing, and what the captions are doing
    // about it. The captions are meant to fade out of the buttons' way while they are
    // on screen, and the patch holds the buttons off itself while a word is open, so
    // a stuck value on either side leaves the player looking like it has lost its
    // buttons - which is what this is here to catch.
    controlsstate: function () {
        return new Promise(function (resolve) {
            var result = { error: null };
            Java.perform(function () {
              within(function () {
                var overlayWeak = null, overlay = null;
                var controls = null, view = null;
                try {
                    var Overlay = useOnce("app.morphe.extension.youtube.bettercaptions.BetterCaptionsOverlay");
                    var Layout = useOnce("app.morphe.extension.youtube.bettercaptions.CaptionLayout");

                    // The hold on the player's own buttons, read off the state machine
                    // that keeps it: why it stands, and whether the buttons are off the
                    // screen because of it - which is the state a stuck hold leaves the
                    // player in, where its own taps can no longer bring anything up.
                    var holdField = keep(Overlay.class.getDeclaredField("buttonHold"));
                    holdField.setAccessible(true);
                    var hold = keep(holdField.get(null));

                    var becauseField = keep(hold.getClass().getDeclaredField("because"));
                    becauseField.setAccessible(true);
                    var because = keep(becauseField.get(hold));
                    result.holdBecause = because === null ? null : because.toString();
                    result.buttonsKeptAway = result.holdBecause === "A_WORD_IS_OPEN";

                    var tookField = keep(hold.getClass().getDeclaredField("tookThemOff"));
                    tookField.setAccessible(true);
                    result.buttonsHiddenHere = tookField.getBoolean(hold);

                    overlayWeak = fieldValue(Overlay, "overlayRef");
                    overlay = weakGet(overlayWeak);
                    if (overlay === null) {
                        result.error = "no overlay";
                    } else {
                        result.overlayAlpha = overlay.getAlpha();
                        result.controlsShowing = Layout.controlsShowing(overlay);
                        // What the player itself believes about its buttons, as ReVanced's
                        // visibility hook hands it over: shown, hiding, hidden.
                        try {
                            var Believes = useOnce("app.morphe.extension.youtube.shared.PlayerControlsVisibility");
                            result.playerBelieves = "" + keep(Believes.getCurrent());
                        } catch (e) { result.playerBelieves = "ERR:" + e; }

                        // The player's chrome and its play button read apart, which is
                        // what tells a player with its buttons away from one that is
                        // buffering: the title, the time bar and the rest are up, and a
                        // spinner stands where the play button would be.
                        try {
                            var Utils = useOnce("app.morphe.extension.shared.Utils");
                            var ResourceType = useOnce("app.morphe.extension.shared.ResourceType");
                            var root = keep(overlay.getRootView());
                            var playId = Utils.getResourceIdentifier(
                                ResourceType.ID.value, "player_control_play_pause_replay_button");
                            var play = playId === 0 ? null : keep(root.findViewById(playId));
                            result.playButtonVisible = play !== null
                                && keep(Java.cast(play, useOnce("android.view.View"))).getVisibility() === 0;

                            var group = keep(Layout.controls(overlay));
                            result.chromeVisible = group !== null
                                && keep(Java.cast(group, useOnce("android.view.View"))).getVisibility() === 0;
                        } catch (e) {
                            result.playButtonVisible = null;
                            result.chromeVisible = null;
                        }

                        controls = keep(Layout.controls(overlay));
                        if (controls === null) {
                            result.controls = null;
                        } else {
                            // Read as a View: the group's own runtime class is
                            // obfuscated and carries none of the geometry this asks for.
                            view = keep(Java.cast(controls, useOnce("android.view.View")));
                            result.controls = rect(view);
                            result.controls.alpha = view.getAlpha();
                        }
                    }
                } catch (e) {
                    result.error = "" + e + "\n" + e.stack;
                }
              });
              resolve(result);
            });
        });
    },

    // Every mounted, visible Litho ComponentHost with real text or a real
    // content-description, with real screen bounds - see find.js's own
    // header for what this can and structurally cannot find.
    //
    // Every Java object this reaches for is released here, on this thread, the
    // moment it is done with. A wrapper left to the collector is freed on a thread
    // the runtime was never told about, and DeleteGlobalRef with no art::Thread of
    // its own is a segfault that takes the app down - the reflection below touches
    // half a dozen objects per host, which is far past the point where that starts
    // happening. The class and array handles are looked up once for the same
    // reason.
    lithoelements: function (maxY) {
        return new Promise(function (resolve) {
            var elements = [];
            var count = 0;
            Java.perform(function () {
              within(function () {
                var List = useOnce("java.util.List");
                var noParameters = Java.array("java.lang.Class", []);
                var noArguments = Java.array("java.lang.Object", []);

                function drop(handle) {
                    try { if (handle !== null && handle.$dispose) handle.$dispose(); } catch (e) {}
                }

                // The drawn text of one host, read through the same accessor the
                // patch's own menu code uses, since none of it reaches a view tree.
                function textOf(host) {
                    var said = null;
                    var hostClass = null, getContent = null, content = null;
                    var contentClass = null, getItems = null, items = null, list = null;
                    try {
                        hostClass = host.getClass();
                        getContent = hostClass.getMethod("getTextContent", noParameters);
                        content = getContent.invoke(host, noArguments);
                        if (content !== null) {
                            contentClass = content.getClass();
                            getItems = contentClass.getMethod("getTextItems", noParameters);
                            items = getItems.invoke(content, noArguments);
                            if (items !== null) {
                                list = Java.cast(items, List);
                                var parts = [];
                                for (var i = 0; i < list.size(); i++) {
                                    var item = list.get(i);
                                    if (item !== null) parts.push(item.toString());
                                    drop(item);
                                }
                                if (parts.length) said = parts.join(" | ");
                            }
                        }
                    } catch (e) {}
                    drop(list); drop(items); drop(getItems); drop(contentClass);
                    drop(content); drop(getContent); drop(hostClass);
                    return said;
                }

                function describedAs(host) {
                    var described = null, spoken = null;
                    try {
                        described = host.getContentDescription();
                        if (described !== null) spoken = described.toString();
                    } catch (e) {}
                    drop(described);
                    return spoken;
                }

                Java.choose("com.facebook.litho.ComponentHost", {
                    onMatch: function (host) {
                        try {
                            if (!host.isAttachedToWindow() || host.getVisibility() !== 0) return;
                            var w = host.getWidth(), h = host.getHeight();
                            if (w === 0 || h === 0) return;
                            count++;

                            var loc = keep(Java.array('int', [0, 0]));
                            host.getLocationOnScreen(loc);
                            if (maxY != null && loc[1] > maxY) return;

                            var text = textOf(host);
                            var cd = describedAs(host);

                            if (text || cd) {
                                var cx = loc[0] + Math.round(w / 2), cy = loc[1] + Math.round(h / 2);
                                elements.push({
                                    x1: loc[0], y1: loc[1], x2: loc[0] + w, y2: loc[1] + h,
                                    cx: cx, cy: cy, text: text, cd: cd
                                });
                            }
                        } catch (e) {}
                    },
                    onComplete: function () {}
                });
              });
              resolve({ totalHosts: count, elements: elements });
            });
        });
    }
};
