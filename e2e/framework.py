"""E2E test framework for the Better Captions patch, built after realizing
screenshot-guess-tap-guess cycles were unreliable and expensive to read.

Three real ways to know what's on screen and act on it, in priority order:
  1. state.captionstate() - our own extension's real internal state
     (caption text/bounds/visibility, settings, player/video state). Always
     prefer this for assertions: it is ground truth, not an inference from
     pixels, and it is instant.
  2. state.lithoelements() - real bounds + text/content-description for the
     app's own Litho-rendered UI (menus, dialogs, buttons, cards). Use this
     to find something to tap by name instead of guessing coordinates.
  3. icon_match() - OpenCV template match, ONLY for the player's own
     canvas-drawn control row (CC/gear/fullscreen/play-pause), which has no
     separate mounted elements at all - confirmed by direct enumeration,
     not assumed. Needs one screenshot per call; everything else needs none.

A screenshot is taken only on test failure, for human-readable evidence -
never as part of a passing assertion.
"""
import json
import re
import os
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import frida  # noqa: E402
import verify  # noqa: E402 - the proven uiautomator dump()/find_text(), for OUR OWN

# This patch has an emulator of its own, named after it, booted on a port of its
# own so that nothing else on the machine picks it up: the shared pool is used by
# whichever other session got there first, and a test that lands on one of those
# reports on somebody else's device. Override with BETTER_CAPTIONS_DEVICE when
# running against something else.
DEVICE_ID = os.environ.get("BETTER_CAPTIONS_DEVICE", "emulator-5584")
PACKAGE = "app.morphe.android.youtube"
AGENT_BUNDLE = HERE / "state_agent.bundle.js"
FAILURE_DIR = HERE / "failures"


def agent(bundle_name):
    """The text of a compiled agent, compiled first from its source whenever the bundle
    is missing or older than it.

    A bundle is build output and is not kept in the repository. Compiled by hand it was
    easy to run one that was older than its source, and the test then asserted on what
    an agent that no longer existed reported."""
    bundle = HERE / bundle_name
    source = HERE / bundle_name.replace(".bundle.js", ".js")
    if source.exists() and (not bundle.exists()
                            or bundle.stat().st_mtime < source.stat().st_mtime):
        subprocess.run([str(HERE / "venv" / "bin" / "frida-compile"), str(source),
                        "-o", str(bundle)], check=True, cwd=HERE,
                       stdout=subprocess.DEVNULL)
    return bundle.read_text()


class Device:
    """adb actions: launch, tap, rotate, back. No screenshot here - that is
    only ever taken by TestCase.fail_with_screenshot(), on an actual failure.
    """

    def __init__(self, device_id=DEVICE_ID):
        self.id = device_id

    def sh(self, *args, timeout=15):
        return subprocess.run(
            ["adb", "-s", self.id, "shell", *args],
            capture_output=True, text=True, timeout=timeout,
        )

    def launch_video(self, video_id):
        """Opens the video in the patched app.

        Through the watch URL rather than the vnd.youtube: one: after the app has been
        force-stopped its task record stays behind, and the short form is answered with
        "its current task has been brought to the front" - no process started, and every
        attach after it fails with nothing running to attach to."""
        subprocess.run(
            ["adb", "-s", self.id, "shell", "am", "start", "-a", "android.intent.action.VIEW",
             "-d", f"https://www.youtube.com/watch?v={video_id}", PACKAGE],
            capture_output=True, timeout=15,
        )

    def force_stop(self):
        self.sh("am", "force-stop", PACKAGE)

    def network_speed(self, speed, wifi=None):
        """Slows the guest's network to one of the emulator's named speeds ("gsm",
        "edge", ...), or "full" to undo it.

        The emulator throttles only its cellular link, and the guest goes out over
        Wi-Fi whenever that is up: a download timed in the app took 0.6 s at "gsm"
        with Wi-Fi on. So Wi-Fi is off while the network is slowed, and back on with
        "full" unless wifi=False keeps the guest on cellular: moving it to Wi-Fi drops
        every connection it has, which a test that only lifts the throttle does not
        want."""
        slowed = speed != "full"
        if wifi is None:
            wifi = not slowed
        self.sh("svc", "wifi", "enable" if wifi else "disable")
        subprocess.run(["adb", "-s", self.id, "emu", "network", "speed", speed],
                       capture_output=True, timeout=15)
        if slowed:
            # Traffic moves to the cellular link, eth0, a moment after Wi-Fi goes.
            deadline = time.time() + 15
            while time.time() < deadline:
                if "dev eth0" in self.sh("ip", "route", "get", "1.1.1.1").stdout:
                    break
                time.sleep(0.5)

    def forget_kept_tracks(self, video_id):
        """Removes the caption tracks of a video the app keeps on disk, so the next
        load asks YouTube for them. A kept track is never asked for again, so a test
        about what the network answers passes once and then never reaches it."""
        # adb shell joins its arguments with spaces, so the command handed to sh -c
        # is quoted as one word.
        self.sh("su", "0", "sh", "-c",
                f"'rm -f /data/data/{PACKAGE}/cache/bettercaptions/{video_id}.*'")

    def tap(self, x, y):
        self.sh("input", "tap", str(x), str(y))

    def swipe(self, x1, y1, x2, y2, duration_ms=100):
        self.sh("input", "swipe", str(x1), str(y1), str(x2), str(y2), str(duration_ms))

    def finger(self, x1, y1, x2, y2, steps=24, pause=0.035, drift=0):
        """A gesture the way a hand makes one: down, many small moves with real time
        between them, then up.

        `input swipe` hands the system one smooth interpolated stroke, which is not what
        a view that decides between a scroll and a drag ever sees. A control can pass a
        swipe and refuse a finger, so anything about dragging is checked with this.

        @param drift How far the gesture wanders off its line by the end. A finger is
                     never level, and that wander is exactly what makes a list take a
                     gesture for a scroll of its own.
        """
        self.sh("input", "motionevent", "DOWN", str(x1), str(y1))
        for step in range(1, steps + 1):
            time.sleep(pause)
            self.sh("input", "motionevent", "MOVE",
                    str(x1 + (x2 - x1) * step // steps),
                    str(y1 + (y2 - y1) * step // steps + drift * step // steps))
        time.sleep(pause)
        self.sh("input", "motionevent", "UP", str(x2), str(y2 + drift))

    def back(self):
        self.sh("input", "keyevent", "KEYCODE_BACK")

    def set_rotation(self, landscape, tries=3):
        """The screen really turned, not merely asked to turn.

        Writing the setting is not always enough: right after a boot, or right after the
        app is force-stopped, the window manager can stay where it was, and every test
        that follows then runs in the wrong shape - a video launched sideways opens full
        screen, which is not the small player most of these start from. The window
        manager's own command is the fallback, and the rotation it reports is the
        answer."""
        wanted = "ROTATION_90" if landscape else "ROTATION_0"

        for attempt in range(tries):
            self.sh("settings", "put", "system", "accelerometer_rotation", "0")
            self.sh("settings", "put", "system", "user_rotation", "1" if landscape else "0")
            time.sleep(1.5)
            if self.rotation() == wanted:
                return True

            self.sh("wm", "user-rotation", "lock", "1" if landscape else "0")
            time.sleep(1.5)
            if self.rotation() == wanted:
                return True

        return False

    def rotation(self):
        """What the window manager says the screen is turned to, as ROTATION_0/90/..."""
        found = re.search(r"mRotation=(ROTATION_\d+)",
                          self.sh("dumpsys", "window", timeout=30).stdout)
        return found.group(1) if found else None

    def screen_size(self):
        out = self.sh("wm", "size").stdout
        # "Physical size: 1080x2400"
        dims = out.strip().split(":")[-1].strip()
        w, h = dims.split("x")
        return int(w), int(h)

    def screenshot(self, path):
        with open(path, "wb") as f:
            subprocess.run(
                ["adb", "-s", self.id, "exec-out", "screencap", "-p"],
                stdout=f, timeout=15,
            )
        return path

    def uiautomator_find(self, substring, retries=5):
        """First real node (real Android View, real accessibility node - for
        OUR OWN native menu rows, unlike the app's own Litho/canvas UI,
        which needs the other two channels instead) whose text or
        content-description contains substring, or None. Raises
        verify.DumpFailed if the UI never reaches idle (e.g. the caption
        overlay is actively refreshing) - never silently returns stale
        data, see verify.py."""
        nodes = verify.dump(self.id, out_path=None, retries=retries)
        matches = verify.find_text(nodes, substring)
        return matches[0] if matches else None

    def set_pref(self, key, value):
        """Writes a morphe_prefs.xml setting directly. Only for setup
        before a test (the app must be force-stopped first, else it
        overwrites this on its own next write) - never used mid-test in
        place of a real interaction, since that would stop testing the
        actual UI path.

        A sed replace-only approach silently does nothing when the key has
        never been written before (a fresh install, or one that was never
        interactively touched for that particular setting) - caught this
        directly when morphe_better_captions_slot turned out to not exist
        in the file at all. This reads the real file, replaces the key if
        present or inserts it before </map> if not, then writes it back.

        Android's SharedPreferences XML tags a value by its own type
        (<string>, <boolean>, ...), and a BooleanSetting reads only
        <boolean> - a value written as <string>true</string> is silently
        ignored by it (no error, just the setting's default, which cost a
        real afternoon to notice once). "true"/"false" (any case) are
        written as <boolean value="..."/>; everything else as <string>.
        Whichever tag does NOT match the value's own type is removed too,
        so a key that changes type across calls never leaves a stale entry
        of the old type for the reader to prefer instead."""
        path = f"/data/data/{PACKAGE}/shared_prefs/morphe_prefs.xml"
        result = subprocess.run(
            ["adb", "-s", self.id, "shell", "su", "0", "cat", path],
            capture_output=True, text=True, timeout=10,
        )
        xml = result.stdout
        if not xml.strip():
            xml = '<?xml version=\'1.0\' encoding=\'utf-8\' standalone=\'yes\' ?>\n<map>\n</map>\n'

        is_bool = value.lower() in ("true", "false")
        string_pattern = re.compile(rf'<string name="{re.escape(key)}">[^<]*</string>\n?')
        bool_pattern = re.compile(rf'<boolean name="{re.escape(key)}"[^/]*/>\n?')

        if is_bool:
            new_entry = f'<boolean name="{key}" value="{value.lower()}" />'
            xml = string_pattern.sub("", xml)
            if bool_pattern.search(xml):
                xml = bool_pattern.sub(new_entry + "\n", xml)
            else:
                xml = xml.replace("</map>", f"    {new_entry}\n</map>")
        else:
            new_entry = f'<string name="{key}">{value}</string>'
            xml = bool_pattern.sub("", xml)
            if string_pattern.search(xml):
                xml = string_pattern.sub(new_entry + "\n", xml)
            else:
                xml = xml.replace("</map>", f"    {new_entry}\n</map>")

        local_tmp = Path(f"/tmp/pref_{key}.xml")
        local_tmp.write_text(xml)
        device_tmp = f"/data/local/tmp/pref_{key}.xml"
        subprocess.run(["adb", "-s", self.id, "push", str(local_tmp), device_tmp],
                       capture_output=True, timeout=10)
        # Match the original file's owner/group so the app (a different uid)
        # can still read it - a plain `su cp` of a world-readable pushed
        # file would otherwise leave it owned by root.
        owner = subprocess.run(
            ["adb", "-s", self.id, "shell", "su", "0", "stat", "-c", "%u:%g", path],
            capture_output=True, text=True, timeout=10,
        ).stdout.strip()
        self.sh("su", "0", "cp", device_tmp, path)
        if owner:
            self.sh("su", "0", "chown", owner, path)
        self.sh("su", "0", "rm", "-f", device_tmp)
        local_tmp.unlink(missing_ok=True)


class StateAgent:
    """Persistent Frida session onto the app's own process. Attach once per
    test run (or once per test - re-attaching after force-stop is required
    since the pid changes), call rpc.exports as many times as needed with no
    per-call re-attach cost.
    """

    def __init__(self, device_id=DEVICE_ID, package=PACKAGE):
        self.device_id = device_id
        self.package = package
        self.session = None
        self.script = None
        self.helpers = {}

    def attach(self, retries=20, delay=1.0):
        device = frida.get_device(self.device_id)
        last_err = None
        for _ in range(retries):
            pid = self._find_pid(device)
            if pid is not None:
                try:
                    self.session = device.attach(pid)
                    self.helpers = {}
                    self.script = self.session.create_script(agent(AGENT_BUNDLE.name))
                    self.script.load()
                    return self
                except Exception as e:
                    last_err = e
            time.sleep(delay)
        raise RuntimeError(f"could not attach to {self.package} on {self.device_id}: {last_err}")

    def _find_pid(self, device):
        # By package: every YouTube on the device is a process called "YouTube", and an
        # image that ships the stock app runs it beside the patched one.
        for app in device.enumerate_applications():
            if app.identifier == self.package and app.pid:
                return app.pid
        return None

    def detach(self):
        for loaded in self.helpers.values():
            try:
                loaded.unload()
            except Exception:
                pass
        self.helpers = {}
        if self.session is not None:
            try:
                self.session.detach()
            except Exception:
                pass
            self.session = None
            self.script = None

    def captionstate(self):
        return self.script.exports_sync.captionstate()

    def helper(self, bundle_name):
        """One loaded copy of a helper agent per attached session, kept and reused.

        Loading a fresh script for every call piles up scripts that each hold their own
        Java handles, and those are freed later on a thread the app's runtime was never
        told about: DeleteGlobalRef with no art::Thread behind it, which segfaults the
        app in the middle of a run."""
        loaded = self.helpers.get(bundle_name)
        if loaded is None:
            loaded = self.session.create_script(agent(bundle_name))
            loaded.load()
            self.helpers[bundle_name] = loaded
        return loaded

    def run_once(self, bundle_name):
        """A helper agent that does its work while it loads and exports nothing, run
        and then unloaded again, so nothing of it is left holding Java handles."""
        loaded = self.session.create_script(agent(bundle_name))
        try:
            loaded.load()
        finally:
            try:
                loaded.unload()
            except Exception:
                pass

    def linelanguages(self):
        return self.script.exports_sync.linelanguages()

    def binstate(self):
        return self.script.exports_sync.binstate()

    def controlsstate(self):
        return self.script.exports_sync.controlsstate()

    def words(self, which="spoken"):
        return self.script.exports_sync.words(which)

    def openword(self):
        return self.script.exports_sync.openword()

    def lithoelements(self, max_y=None):
        return self.script.exports_sync.lithoelements(max_y)

    def find_text(self, needle, max_y=None, exact=False):
        """First Litho element whose text or content-description contains
        needle (case-insensitive substring), or, with exact, whose whole
        text or description is that word once surrounding space is off -
        "Captions" and "Turn off captions" are different rows of the same
        menu, and a substring match cannot tell them apart. A row that also
        shows its value reads "Captions | English (United States)", so the
        exact match is against the label before the " | ". Returns None if
        not found - never guesses a fallback position."""
        data = self.lithoelements(max_y)
        needle_l = needle.lower()
        for el in data["elements"]:
            said = [(el.get("text") or ""), (el.get("cd") or "")]
            if exact:
                if any(s.split(" | ")[0].strip().lower() == needle_l for s in said):
                    return el
            elif needle_l in " ".join(said).lower():
                return el
        return None


def picture_moved(one_path, other_path):
    """How much the screen changed between two shots, as a mean pixel difference, or
    None when the shots cannot be read.

    A playing video moves; a buffering one is a still frame behind a spinner, and every
    assertion about the player's own buttons then fails for a reason that is the device
    rather than the patch."""
    import os
    env = dict(**os.environ)
    nix_ld = env.get("NIX_LD_LIBRARY_PATH", "/run/current-system/sw/share/nix-ld/lib")
    env["LD_LIBRARY_PATH"] = nix_ld + ":" + env.get("LD_LIBRARY_PATH", "")
    venv_python = HERE / "venv" / "bin" / "python3"
    # Only the top third of the picture: the captions are drawn over the video and
    # change on their own, so a comparison that includes them finds movement in a video
    # that is not playing at all.
    reader = (
        "import cv2, numpy as np, sys;"
        "a = cv2.imread(sys.argv[1]); b = cv2.imread(sys.argv[2]);"
        "ok = a is not None and b is not None and a.shape == b.shape;"
        "top = (lambda im: im[: max(1, im.shape[0] // 3), :]);"
        "print(-1 if not ok else float(np.mean(cv2.absdiff(top(a), top(b)))))"
    )
    try:
        done = subprocess.run([str(venv_python), "-c", reader, one_path, other_path],
                              capture_output=True, text=True, env=env, timeout=60)
        moved = float(done.stdout.strip())
        return None if moved < 0 else moved
    except Exception:
        return None


def icon_match(screenshot_path, template_path, threshold=0.8):
    """Runs match.py in the opencv venv (needs its own LD_LIBRARY_PATH, see
    match.py's own docstring for why) and returns the parsed match dict, or
    None if nothing scored above threshold."""
    import os
    env = dict(**os.environ)
    nix_ld = env.get("NIX_LD_LIBRARY_PATH", "/run/current-system/sw/share/nix-ld/lib")
    env["LD_LIBRARY_PATH"] = nix_ld + ":" + env.get("LD_LIBRARY_PATH", "")
    venv_python = HERE / "venv" / "bin" / "python3"
    result = subprocess.run(
        [str(venv_python), str(HERE / "match.py"), str(screenshot_path), str(template_path),
         "--threshold", str(threshold)],
        capture_output=True, text=True, env=env, timeout=15,
    )
    if result.returncode != 0:
        return None
    # score=0.994 bounds=[2050,40]-[2140,100] center=(2095,70)
    line = result.stdout.strip()
    cx, cy = line.split("center=(")[1].rstrip(")").split(",")
    score = float(line.split("score=")[1].split(" ")[0])
    return {"score": score, "cx": int(cx), "cy": int(cy)}


class AssertionFailed(Exception):
    pass


# How many seconds of a standing-still position are put down to the player still
# loading before anything is pressed. A first frame can take most of a minute here.
PRESS_PLAY_AFTER = 8

# Settings every test starts from, whatever it is testing.
SETUP_PREFS = {
    # Morphe asks for a newer Android System WebView on launch when the image ships an
    # old one, in a dialog over the whole screen that takes every tap a test makes.
    "morphe_spoof_video_streams_webview_dialog": "false",
    # The emulator build carries "Open videos fullscreen", which otherwise opens every
    # video upright and full screen; the fixture for that state turns it on itself.
    "morphe_open_videos_fullscreen": "DISABLED",
    # Every suite starts from the video's own captions on, no language rules, and the
    # "Always for ..." switch as it first comes; a suite that wants otherwise says so.
    "morphe_better_captions_own_captions": "true",
    "morphe_better_captions_translation_rules": "",
    "morphe_better_captions_translate_always": "true",
}


class TestCase:
    """One test. Subclass and implement run(self). Call self.assert_*
    methods; on any failure a screenshot is saved to e2e/failures/ before
    the exception propagates - the only time this framework ever screenshots."""

    name = "unnamed"
    video_id = None

    def __init__(self, device, state):
        self.device = device
        self.state = state

    def run(self):
        raise NotImplementedError

    def setup_and_attach(self, pref_overrides=None, timeout=30):
        """Force-stops, resets to a known (portrait) orientation, writes any
        pref overrides, launches the test video, attaches the state agent,
        then polls captionstate() - no fixed sleep-and-hope - until the
        player has really come up (playerType leaves NONE). Must run before
        any other self.state.* call - a test's own force-stop always comes
        before its own attach, never after."""
        self.device.force_stop()
        self.device.set_rotation(landscape=False)
        for key, value in SETUP_PREFS.items():
            self.device.set_pref(key, value)
        for key, value in (pref_overrides or {}).items():
            self.device.set_pref(key, value)
        # Stopped again: Android starts the app for a background job a quarter of a
        # second after it is stopped, and that process read the settings before they
        # were written. The launch then reused it, with the last test's settings still
        # in memory - a language test passing or failing on which test ran before it.
        self.device.force_stop()
        self.device.launch_video(self.video_id)
        time.sleep(3)
        self.state.attach()

        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            cs = self.state.captionstate()
            last = cs
            if cs.get("playerType") not in (None, "NONE", "HIDDEN"):
                return cs
            time.sleep(1)
        self._fail(f"player never came up within {timeout}s; last state: {last}")

    def ensure_player(self, timeout=30):
        """The player really up on this test's video, relaunching it if the app is
        alive but has wandered back to the home feed - a rotation, a back press or a
        stray gesture leaves it there, where there is no caption to act on and every
        assertion after would fail for the wrong reason."""
        # Anything but a player filling the watch page counts as not up: a run that
        # ended with the video shrunk into the corner leaves it there, and the taps a
        # test makes then land on the page behind it.
        watching = ("WATCH_WHILE_MAXIMIZED", "WATCH_WHILE_FULLSCREEN")

        cs = self.state.captionstate()
        # This test's video, too: a video that ended hands over to the next one on its
        # own, and a stray tap on the page opens another, and a test on the wrong video
        # reports on tracks it never asked for.
        wrong_video = self.video_id and cs.get("videoId") not in (None, "", self.video_id)
        if cs.get("playerType") not in watching or cs.get("windowBounds") is None or wrong_video:
            # Opening the same video again only brings the app forward with the
            # player still shrunk into the corner, so it is started afresh. That
            # takes the process with it, and the agent attached to it.
            self.device.force_stop()
            time.sleep(1)
            self.device.launch_video(self.video_id)
            time.sleep(8)
            self.state.detach()
            self.state.attach()

        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            cs = self.state.captionstate()
            last = cs
            if cs.get("playerType") in watching and cs.get("windowBounds"):
                return cs
            time.sleep(1)
        self._fail(f"player never came up within {timeout}s; last state: {last}")

    def ensure_captions_on(self):
        """Captions actually on, which a relaunch does not carry over."""
        cs = self.state.captionstate()
        if cs.get("settings", {}).get("captionsOn"):
            return cs
        self.state.run_once("enable_cc.bundle.js")
        # Waited on rather than slept past: a test that goes on with captions still
        # off fails later for a reason that has nothing to do with what it tests.
        return self.wait_for(
            lambda: (lambda cs: cs if cs.get("settings", {}).get("captionsOn") else None)(
                self.state.captionstate()),
            timeout=10) or self._fail("captions never came on")

    def reach_orientation(self, landscape, tries=4, timeout=10):
        """Really in the asked-for window shape, checked against the real DecorView
        rather than trusting `settings put user_rotation`, which was measured not to
        always take (see rotate_and_wait in test_captions.py). This app only ever
        gives fullscreen a landscape window, so portrait also means leaving
        fullscreen first."""
        for attempt in range(tries):
            # Rotate first and only then open the video: backing out of fullscreen
            # drops the player altogether as often as it returns to the windowed
            # one, and a video opened while the device is already portrait comes up
            # windowed, which is the state being asked for.
            self.device.set_rotation(landscape=landscape)
            time.sleep(1)
            cs = self.state.captionstate()
            if attempt > 0 or cs.get("windowBounds") is None \
                    or (not landscape and cs.get("playerType") == "WATCH_WHILE_FULLSCREEN"):
                self.device.launch_video(self.video_id)
                time.sleep(6)

            deadline = time.time() + timeout
            while time.time() < deadline:
                cs = self.state.captionstate()
                window = cs.get("windowBounds")
                if window is not None:
                    wide = (window["x2"] - window["x1"]) > (window["y2"] - window["y1"])
                    fullscreen = cs.get("playerType") == "WATCH_WHILE_FULLSCREEN"
                    if wide == landscape and (landscape or not fullscreen):
                        return cs
                time.sleep(0.5)
        self._fail(f"never reached {'landscape' if landscape else 'portrait'}; "
                   f"window is {self.state.captionstate().get('windowBounds')}")

    def ensure_advancing(self, timeout=120):
        """The video really playing, judged by where the app says it is.

        The position is the one the app reports, which climbs only while the video
        plays. The picture on its own would lie: a buffering player animates a spinner,
        so the screen changes while the video sits at zero.

        Asked three times over, because a video that stalls after a moment is not
        playing either. Nothing autoplays with a signed-in account, so the play button
        is pressed - but only after the player has been left alone for a while first: a
        video on this emulator can spend the better part of a minute buffering before
        its first frame, and a tap into the picture while it is doing that lands on the
        controls and stops it starting at all.
        """
        deadline = time.time() + timeout
        advanced = 0
        before = self.position()
        stuck = 0

        while time.time() < deadline:
            time.sleep(1.2)
            now = self.position()
            if now > before + 400:
                advanced += 1
                before = now
                stuck = 0
                if advanced >= 3:
                    return True
                continue

            advanced = 0
            before = now
            stuck += 1
            # Left alone while it is only slow to start, and pressed when it really is
            # sitting there: the media key first, since it presses play without
            # touching the picture, and the play button only if that changed nothing.
            if stuck % PRESS_PLAY_AFTER == 0:
                self.state.helper("playback_toggle.bundle.js").exports_sync.play()
                time.sleep(1.5)
                if self.position() > now + 400:
                    continue
                player = self.state.captionstate().get("overlay")
                if player is not None:
                    self.device.tap((player["x1"] + player["x2"]) // 2,
                                    (player["y1"] + player["y2"]) // 2)
                    time.sleep(1.5)

        self._fail(f"the video never played in {timeout}s: the position the app reports"
                   " did not keep climbing, and neither the media key nor the play"
                   " button got it moving")

    def position(self):
        """Where the app's own once-a-second report says the video is, in milliseconds,
        or -1 before it says."""
        reported = self.state.captionstate().get("appVideoTime")
        return int(reported) if reported is not None else -1

    def picture_is_moving(self, least=0.5):
        """Whether the screen is being redrawn, read off the top of it so that the
        captions - which change on their own - are not mistaken for a playing video."""
        one = FAILURE_DIR / "moving-1.png"
        other = FAILURE_DIR / "moving-2.png"
        FAILURE_DIR.mkdir(parents=True, exist_ok=True)

        self.device.screenshot(str(one))
        time.sleep(1.2)
        self.device.screenshot(str(other))

        moved = picture_moved(str(one), str(other))
        return moved is not None and moved >= least

    def enter_portrait_fullscreen(self, timeout=25):
        """The player filling an upright screen, which is a state of its own rather
        than fullscreen seen sideways: the picture becomes a band across the middle
        with black above and below it, and that black is where the captions belong.

        Reached the way it is on a phone - rotation held upright and the patch's own
        "open videos in fullscreen portrait" turned on - since swiping the player up
        with rotation free just turns the window sideways instead."""
        self.device.sh("settings", "put", "system", "accelerometer_rotation", "0")
        self.device.sh("settings", "put", "system", "user_rotation", "0")
        self.device.force_stop()
        self.device.set_pref("morphe_open_videos_fullscreen", "PORTRAIT")
        self.device.launch_video(self.video_id)
        time.sleep(8)
        self.state.attach()

        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            cs = self.state.captionstate()
            last = cs
            window = cs.get("windowBounds")
            if window is not None and cs.get("playerType") == "WATCH_WHILE_FULLSCREEN" \
                    and (window["y2"] - window["y1"]) > (window["x2"] - window["x1"]):
                return cs
            time.sleep(1)
        self._fail(f"never reached fullscreen with the screen upright; last state: {last}")

    def dismiss_the_info_card_teaser(self):
        """The teaser the app slides in over the top right of the player, if it is
        there. Its close button sits exactly where the gear does and is on top of it,
        so a tap meant for the gear closes the teaser instead and the settings sheet
        never opens. It is a real view with a description of its own, unlike the
        control row underneath it."""
        try:
            node = self.device.uiautomator_find("Dismiss info card teaser", retries=2)
        except verify.DumpFailed:
            # A dump that cannot settle says nothing about the teaser, and the gear
            # tap that follows checks its own outcome anyway.
            return False
        if node is None or "cx" not in node:
            return False
        self.device.tap(node["cx"], node["cy"])
        time.sleep(1)
        return True

    def tap_the_players_gear(self, tmp_name="captions_menu"):
        """The gear in the player's own control row, tapped where it really is.

        Found by the name the app gives it rather than by matching its picture: the row
        is drawn on one canvas, but the group holding each button is a real view with a
        real id, and asking for that is exact where a template match is a guess that
        needs the controls to be up and lit the way they were when the picture was
        taken. The picture match is still there for a build that does not name it.
        """
        player = self.state.captionstate().get("overlay")
        if not player:
            self._fail("the player's overlay is not in the window")

        for attempt in range(4):
            # One tap toggles the controls rather than only revealing them, so a retry
            # re-checks before it taps again.
            gear = self.the_gears_place()
            if gear is None:
                self.device.tap((player["x1"] + player["x2"]) // 2,
                                (player["y1"] + player["y2"]) // 2)
                time.sleep(0.8)
                gear = self.the_gears_place()
            if gear is not None:
                self.device.tap(gear[0], gear[1])
                return True
            time.sleep(0.5)
        return False

    def the_gears_place(self):
        """Where the player's settings button is right now, or None while the controls
        are away."""
        rows = self.state.helper("find_controls.bundle.js") \
            .exports_sync.controls().get("rows") or []
        for row in rows:
            if row.get("name") != "player_overflow_button":
                continue
            if row.get("vis") != 0 or row["x2"] <= row["x1"]:
                continue
            return (row["x1"] + row["x2"]) // 2, (row["y1"] + row["y2"]) // 2
        return None

    def open_captions_menu(self, attempts=4):
        """The app's own captions menu, open, with this patch's rows in it.

        Reached the way a viewer reaches it: the player's controls, the gear in them,
        then the captions entry in the sheet that opens. The sheet's own rows are
        Litho, so they are found through the mounted hosts rather than the
        accessibility tree, which has nothing of them. Whether it worked is asked of
        the rows this patch adds, which are real views of its own and so do reach
        that tree."""
        # A player that is not playing shows no buttons to find the gear among, and
        # nothing autoplays with a signed-in account.
        self.ensure_player()
        self.ensure_advancing()

        for attempt in range(attempts):
            self.ensure_player()
            self.dismiss_the_info_card_teaser()
            if self.tap_the_players_gear():
                # Each step is waited for rather than slept past: the sheet animates in,
                # and under load that takes longer than any fixed wait worth writing.
                row = self.wait_for(
                    lambda: self.state.find_text("Captions", exact=True), timeout=8)
                if row is not None:
                    self.device.tap(row["cx"], row["cy"])
                    if self.wait_for(lambda: self.our_rows_are_up(), timeout=12):
                        return True
                # The gear opened a sheet that is still up; out of it before trying
                # again. Nothing was opened when the gear was never found, and a back
                # press then leaves the watch page and, on the next, the app.
                self.device.back()
            time.sleep(1.5)
        self._fail("the captions menu never opened")

    def wait_for(self, look, timeout=10, every=0.5):
        """What `look` finds, as soon as it finds it, or None once the time is up."""
        deadline = time.time() + timeout
        while True:
            found = look()
            if found:
                return found
            if time.time() >= deadline:
                return None
            time.sleep(every)

    def our_rows_are_up(self):
        """Whether this patch's own rows are in the captions menu. They are real views
        of its own, so the accessibility tree has them; a dump that cannot settle says
        nothing either way and is worth another look rather than an answer."""
        try:
            return self.device.uiautomator_find("Video's own captions", retries=2) is not None
        except verify.DumpFailed:
            return False

    def picture_rect(self, timeout=45):
        """Where the video itself is drawn, read the same way the patch reads it: the
        biggest surface in the window. Tests compare where a caption sits against
        this, since 'beside the picture' means nothing without it.

        Waited for rather than read once: the surface exists only while the video is
        actually being drawn into it, so a look taken between two videos, or during the
        moment a rotation tears the old one down, finds nothing through no fault of the
        thing under test."""
        deadline = time.time() + timeout
        while True:
            found = self.state.helper("find_surface.bundle.js") \
                .exports_sync.surfaces().get("surfaces") or []
            visible = [s for s in found
                       if s.get("vis") == 0 and s.get("w") and s.get("h")]
            if visible:
                return max(visible, key=lambda s: s["w"] * s["h"])
            if time.time() >= deadline:
                self._fail(f"the video's own surface never came up within {timeout}s")
            time.sleep(1)

    def wait_interactive(self, drag, which="spoken", timeout=40):
        """One wait for the whole state a drag needs: the line carrying text, on
        screen, and solid rather than faded behind the player's own controls. These
        come and go together as the video plays and the controls hide themselves, so
        waiting for them separately just races whichever settled first."""
        deadline = time.time() + timeout
        last = None
        resumed = False
        settled = 0
        reasserted = 0.0
        while time.time() < deadline:
            cs = self.state.captionstate()
            line = cs.get("second" if which == "second" else "spoken") or {}
            if line.get("text"):
                faded = drag.exports_sync.faded_away(which)
                last = {"line": line.get("text", "")[:40], "faded": faded,
                        "captionsOn": cs.get("settings", {}).get("captionsOn"),
                        "playerType": cs.get("playerType"),
                        "videoState": cs.get("videoState"),
                        "time": cs.get("captionTime")}
                if not cs.get("settings", {}).get("captionsOn"):
                    # The app turns its own captions back off whenever it builds the
                    # player again, which a rotation or a relaunch does, and the
                    # overlay correctly goes with them - so they are asserted again
                    # here rather than once at the start of the test.
                    settled = 0
                    if time.time() >= reasserted + 3:
                        reasserted = time.time()
                        self.ensure_captions_on()
                    time.sleep(0.5)
                    continue
                if faded.get("faded") is False:
                    # Twice in a row before acting: a rotation or a relaunch rebuilds
                    # the player, and during that the overlay is briefly up between
                    # two moments of being hidden. A gesture started in that gap lands
                    # on a line that is on its way out and reports a failure that is
                    # only the transition.
                    settled += 1
                    if settled >= 2:
                        return cs
                else:
                    settled = 0
            else:
                settled = 0
                last = {"line": None, "playerType": cs.get("playerType"),
                        "time": cs.get("captionTime")}
                if not resumed:
                    resumed = True
                    self.ensure_advancing()
            time.sleep(0.5)
        self._fail(f"the {which} line never became ready to touch: {last}")

    def wait_unfaded(self, drag, which="spoken", timeout=12):
        """Waits until the caption line is solid enough to take a touch at all.

        While the player's own controls are up, the overlay is faded out of their way
        and CaptionLineView.isFadedAway() hands every touch to the player instead - and
        the gesture that ends one test is itself what puts those controls up. A drag
        started before they fade again is testing the player, not the caption, and
        reports a failure that is not one."""
        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            last = drag.exports_sync.faded_away(which)
            if last.get("faded") is False:
                return last
            time.sleep(0.5)
        self._fail(f"the {which} line never stopped being faded: {last}")

    def assert_true(self, condition, message):
        if not condition:
            self._fail(message)

    def assert_eq(self, actual, expected, message):
        if actual != expected:
            self._fail(f"{message}: expected {expected!r}, got {actual!r}")

    def assert_bounds_match(self, a, b, message, tolerance=0):
        for k in ("x1", "y1", "x2", "y2"):
            if abs(a[k] - b[k]) > tolerance:
                self._fail(f"{message}: bounds differ at {k}: {a} vs {b}")

    def _fail(self, message):
        FAILURE_DIR.mkdir(parents=True, exist_ok=True)
        path = FAILURE_DIR / f"{self.name}.png"
        try:
            self.device.screenshot(path)
        except Exception:
            path = None
        raise AssertionFailed(f"{message}" + (f" (screenshot: {path})" if path else ""))


def run_suite(test_classes, video_id, device_id=DEVICE_ID):
    """Each test does its own setup (force-stop, set prefs, launch, attach)
    via TestCase.setup_and_attach(), since a shared pre-attach here would be
    torn down the moment a test's own force-stop killed that process - this
    bit us once already. See TestCase.setup_and_attach."""
    # E2E_ONLY=NameA,NameB runs just those tests of the suite.
    only = {n for n in os.environ.get("E2E_ONLY", "").split(",") if n}
    if only:
        test_classes = [cls for cls in test_classes if cls.__name__ in only]
    device = Device(device_id)
    results = []
    for cls in test_classes:
        state = StateAgent(device_id)
        try:
            test = cls(device, state)
            test.name = cls.__name__
            test.video_id = video_id
            test.run()
            results.append((cls.__name__, "PASS", None))
            print(f"PASS  {cls.__name__}")
        except AssertionFailed as e:
            results.append((cls.__name__, "FAIL", str(e)))
            print(f"FAIL  {cls.__name__}: {e}")
        except Exception as e:
            results.append((cls.__name__, "ERROR", str(e)))
            print(f"ERROR {cls.__name__}: {e}")
        finally:
            state.detach()

    passed = sum(1 for _, s, _ in results if s == "PASS")
    print(f"\n{passed}/{len(results)} passed")
    return results
