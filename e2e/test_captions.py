"""Real E2E coverage for Better Captions: orientation switching, the HUD
(word tap -> dictionary), the captions settings menu, and back navigation -
all asserted against real state (the Frida state agent, Litho element
bounds, or real accessibility nodes for our own native rows), never a
screenshot read by eye. A screenshot is only ever taken on failure, by
TestCase._fail(), for a human to look at afterward.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_captions.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, Device, run_suite, AssertionFailed, FAILURE_DIR  # noqa: E402

HERE = Path(__file__).resolve().parent
VIDEO_ID = "XHm_N1qOiag"  # "3 mistakes that make your Spanish sound translated" - has both an
                          # upper and second line once LANGUAGE is set, real content to assert on


CAPTION_PREFS = {
    "morphe_better_captions_on": "true",
    "morphe_better_captions_language": "sg",
    # Pinned explicitly rather than relying on the (bottom) default: an
    # earlier manual session leaving this at TOP_FIRST once made
    # CaptionPositionNearBottomTest fail nondeterministically depending on
    # what a previous, unrelated interactive test run had left behind.
    "morphe_better_captions_slot": "BOTTOM_FIRST",
    "morphe_better_captions_second_slot": "BOTTOM_SECOND",
}


class CaptionsTestCase(TestCase):
    def reach_playing_captions(self):
        """The test video on screen, captions on and the video really playing: signed
        in, the app does not start a video by itself, and a video that never starts
        never has a caption to be asserted on."""
        self.setup_and_attach(CAPTION_PREFS)
        self.ensure_player()
        # Upright and windowed, checked rather than asked for: a suite before this one
        # can leave the screen turned, and the rotation setting alone does not always
        # take.
        self.reach_orientation(landscape=False)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()


def wait_for_overlay_settled(state, timeout=8):
    """Polls captionstate() until the overlay's bounds actually match its
    parent's - real settle detection instead of a fixed sleep, which once
    caught the device mid rotation-animation (screenshot literally showed
    the frame tilted) rather than the bug this test means to check."""
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        cs = state.captionstate()
        last = cs
        if cs.get("overlayMatchesParent"):
            return cs
        time.sleep(0.3)
    raise AssertionFailed(f"overlay never settled to match its parent within {timeout}s; last state: {last}")


def rotate_and_wait(device, state, landscape, timeout=10, retries=3):
    """`adb shell settings put ... user_rotation` was observed to
    occasionally not take effect at all. Checks the real DecorView shape
    (windowBounds) for the actual device orientation - NOT overlayParent,
    which in small-player mode is just the video's own 16:9 container and is
    always wider than tall regardless of device rotation (learned the hard
    way writing this), and NOT `wm size`, which always reports the fixed
    physical size and never reflects current rotation (confirmed by direct
    measurement)."""
    for attempt in range(retries):
        device.set_rotation(landscape=landscape)
        deadline = time.time() + timeout
        while time.time() < deadline:
            cs = state.captionstate()
            window = cs.get("windowBounds")
            if cs.get("overlayMatchesParent") and window is not None:
                width = window["x2"] - window["x1"]
                height = window["y2"] - window["y1"]
                is_landscape = width > height
                if is_landscape == landscape:
                    return cs
            time.sleep(0.3)
        last = cs
    raise AssertionFailed(
        f"rotation to {'landscape' if landscape else 'portrait'} did not take effect after "
        f"{retries} attempts; last windowBounds={last.get('windowBounds')}")


def wait_for_caption_text(state, timeout=15):
    """Polls captionstate() - no screenshot - until the spoken line has
    real, visible text at a STABLE position (unchanged across two
    consecutive reads). A non-zero y is not enough on its own: caught this
    directly - a real early-settle frame reported a genuine, non-zero, but
    not-yet-final y (118 instead of the eventual ~950 in one fullscreen
    landscape run), which read as "ready" under a non-zero check alone."""
    deadline = time.time() + timeout
    last = None
    previous_y2 = None
    while time.time() < deadline:
        cs = state.captionstate()
        last = cs
        spoken = cs.get("spoken")
        # Drawn, too: right after a rotation the overlay holds the lines unseen, at no
        # alpha, until the player has its new size, and a line nobody sees is not where
        # a viewer finds it.
        drawn = (cs.get("overlayAlpha") or 0) >= 0.99
        if drawn and spoken and spoken.get("visible") and spoken.get("text") and spoken.get("y2", 0) > 0:
            if previous_y2 is not None and previous_y2 == spoken["y2"]:
                return cs
            previous_y2 = spoken["y2"]
        else:
            previous_y2 = None
        time.sleep(0.4)
    raise AssertionFailed(f"caption text never settled within {timeout}s; last state: {last}")


class OrientationSwitchingTest(CaptionsTestCase):
    """Regression test for the exact bug fixed this session: the overlay
    used to keep a stale small-player size after rotating to fullscreen,
    landing captions well above the real bottom of the picture."""

    def run(self):
        self.reach_playing_captions()
        cs = wait_for_caption_text(self.state)
        overlay = cs["overlay"]
        self.assert_true(overlay is not None, "overlay missing before rotation")
        self.assert_eq(cs["playerType"] in ("WATCH_WHILE_MAXIMIZED", "WATCH_WHILE_MINIMIZED"),
                       True, f"expected small player before rotation, got {cs['playerType']}")

        # rotate_and_wait already confirms the window really is landscape-
        # shaped now (see its own docstring for why that isn't just trusting
        # playerType) before returning - the real regression check here is
        # that the overlay was resized to match, not stuck at its old shape.
        cs = rotate_and_wait(self.device, self.state, landscape=True)
        overlay = cs["overlay"]
        parent = cs["overlayParent"]
        self.assert_true(overlay is not None and parent is not None,
                         "overlay/parent missing after rotating to fullscreen")
        self.assert_bounds_match(overlay, parent, "overlay does not match its parent's size in fullscreen")
        self.assert_true(overlay["x2"] - overlay["x1"] > overlay["y2"] - overlay["y1"],
                         f"overlay is not landscape-shaped after rotating: {overlay}")

        cs = rotate_and_wait(self.device, self.state, landscape=False)
        overlay = cs["overlay"]
        parent = cs["overlayParent"]
        self.assert_bounds_match(overlay, parent, "overlay does not match its parent's size back in portrait")


class CaptionPositionNearBottomTest(CaptionsTestCase):
    """The other real bug this session: a stale native-caption rect from the
    previous size being accepted as valid for the new one, landing the line
    almost flush with the very edge for a frame. Asserts the settled
    position is a sane inset from the bottom, not the ~0px a stale-accepted
    rect produces."""

    def run(self):
        self.reach_playing_captions()
        rotate_and_wait(self.device, self.state, landscape=True)
        cs = wait_for_caption_text(self.state)
        overlay = cs["overlay"]
        spoken = cs["spoken"]
        self.assert_true(spoken["visible"], "spoken line not visible in fullscreen")
        bottom_gap = overlay["y2"] - spoken["y2"]
        # A real, sane inset (this session measured ~127px at 1080 tall,
        # roughly 12% of picture height as a fallback, tighter once matched
        # to the app's own native caption position) - not the near-zero gap
        # a stale/rejected rect used to produce.
        self.assert_true(10 <= bottom_gap <= overlay["y2"] * 0.25,
                         f"caption bottom gap looks wrong: {bottom_gap}px (overlay height {overlay['y2']})")


class WordTapOpensDictionaryTest(CaptionsTestCase):
    """The HUD: tapping a word in a caption should open the dictionary
    sheet. Taps using the caption's OWN real bounds from captionstate(),
    never a guessed screen position."""

    def run(self):
        self.reach_playing_captions()

        # Re-reads real bounds fresh on every attempt: the caption can
        # advance to a new cue between reading a position and the tap
        # actually landing, especially on a fast-cycling video, and a stale
        # position can land outside the (new, differently sized) text.
        found = None
        for attempt in range(3):
            cs = wait_for_caption_text(self.state)
            spoken = cs["spoken"]
            tap_x = spoken["x1"] + (spoken["x2"] - spoken["x1"]) // 6
            tap_y = (spoken["y1"] + spoken["y2"]) // 2
            self.device.tap(tap_x, tap_y)

            # Asked of the sheet itself, whatever language the word is in
            # and however far its lookup has got.
            found = self.wait_for(lambda: self.state.openword().get("word"), timeout=4)
            if found:
                break
            # A missed tap just toggles play/pause or the controls, not a
            # screen change - no dialog to back out of. Backing out here
            # unconditionally once wandered the test straight out of the
            # app and into system Settings after a couple of retries.
            time.sleep(0.5)
        self.assert_true(found is not None, "dictionary sheet did not open on word tap after retries")

        # Closed again, so the next test starts from a player rather than a sheet.
        for _ in range(4):
            self.device.back()
            if self.wait_for(lambda: not self.state.openword().get("word"), timeout=3):
                break


class CaptionsSettingsMenuTest(CaptionsTestCase):
    """The captions menu, reached through the gear the way a viewer reaches it, carries
    this patch's two rows: the video's own captions and the translation. The app draws the menu either as a list or as a
    Litho sheet; the rows are real views of this patch's own either way, so the
    accessibility tree has them whichever it chose."""

    def run(self):
        self.reach_playing_captions()
        wait_for_caption_text(self.state)
        self.open_captions_menu()

        self.assert_true(self.device.uiautomator_find("Video's own captions") is not None,
                         "our own-captions row is missing from the captions menu")
        self.assert_true(self.device.uiautomator_find("Translation") is not None,
                         "our Translation row is missing from the captions menu")


class BackNavigationPreservesStateTest(CaptionsTestCase):
    """Opening the captions menu and backing out should leave captions
    exactly as they were - same text, same on/off state."""

    def run(self):
        self.reach_playing_captions()
        cs_before = wait_for_caption_text(self.state)
        self.open_captions_menu()

        # Pressed until the menu is really gone rather than a fixed number of times: a
        # press can land while a sheet is still animating in and be swallowed.
        closed = False
        for _ in range(4):
            self.device.back()
            if self.wait_for(lambda: not self.our_rows_are_up(), timeout=4):
                closed = True
                break
        self.assert_true(closed, "the captions menu never closed on back")

        cs_after = self.state.captionstate()
        self.assert_eq(cs_after["settings"]["captionsOn"], cs_before["settings"]["captionsOn"],
                       "captions on/off state changed after opening the menu and going back")
        self.ensure_advancing()
        self.assert_true(
            self.wait_for(lambda: (self.state.captionstate().get("spoken") or {}).get("visible"),
                          timeout=30),
            "spoken caption line is not visible again after backing out")


ALL_TESTS = [
    OrientationSwitchingTest,
    CaptionPositionNearBottomTest,
    WordTapOpensDictionaryTest,
    CaptionsSettingsMenuTest,
    BackNavigationPreservesStateTest,
]

if __name__ == "__main__":
    results = run_suite(ALL_TESTS, VIDEO_ID)
    failed = [r for r in results if r[1] != "PASS"]
    sys.exit(1 if failed else 0)
