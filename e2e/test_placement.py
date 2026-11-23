"""Real E2E coverage for where the caption lines sit.

Placement is the thing this patch is most often wrong about, and always in one
state at a time: the lines stood at the foot of an upright full screen with the
video far above them, and before that they sat behind the camera when the screen
was turned sideways. Both are checked against where the video actually is rather
than against a screenshot read by eye.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_placement.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

HERE = Path(__file__).resolve().parent

VIDEO_ID = "8S0FDjFBj8o"

CAPTION_PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_language": "de",
    "morphe_better_captions_slot": "BOTTOM_FIRST",
    "morphe_better_captions_second_slot": "BOTTOM_SECOND",
    # Left on by whichever test reached fullscreen with the screen upright, and a
    # video opening straight into it is a state none of the windowed cases can get
    # out of, so each test says which it wants rather than inheriting the last one.
    "morphe_open_videos_fullscreen": "DISABLED",
}

# BetterCaptionsOverlay.BESIDE_THE_PICTURE_GAP_DIP, and the density this device
# renders at, with room for the rounding either does.
GAP_TOLERANCE_PIXELS = 60


class PlacementTestCase(TestCase):
    def reach_playing_captions(self):
        """A video actually playing, with captions on, before the window is reshaped.

        Nothing autoplays with a signed-in account, and a video that has not started has
        no caption due, so the lines these tests are about never appear. Started before
        the orientation or the full screen changes, too: rotated while still on its first
        frame, the video does not start at all."""
        self.setup_and_attach(pref_overrides=CAPTION_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

    def lines(self, timeout=30):
        """Both lines with real text and a real size on screen."""
        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            cs = self.state.captionstate()
            last = cs
            spoken = cs.get("spoken") or {}
            second = cs.get("second") or {}
            if spoken.get("visible") and spoken.get("text") and spoken.get("y2", 0) > 0 \
                    and second.get("visible") and second.get("text"):
                return spoken, second
            self.ensure_captions_on()
            time.sleep(1)
        self._fail(f"the caption lines never came up; last state: {last}")


class CaptionsSitUnderThePictureInPortraitFullscreen(PlacementTestCase):
    """The state the lines were reported wrong in: upright, full screen, with the
    picture a band across the middle."""

    def run(self):
        self.reach_playing_captions()
        self.enter_portrait_fullscreen()
        self.ensure_captions_on()
        # Reshaping the window stops the video the same way rotating it does.
        self.ensure_advancing()

        picture = self.picture_rect()
        spoken, second = self.lines()
        window = self.state.captionstate()["windowBounds"]

        self.assert_true(
            picture["y"] + picture["h"] < window["y2"] - 200,
            f"this window has no black under the picture to test with: "
            f"picture {picture}, window {window}")

        below = picture["y"] + picture["h"]
        self.assert_true(
            below <= spoken["y1"] <= below + GAP_TOLERANCE_PIXELS,
            f"the spoken line should start just under the picture at {below}, "
            f"but starts at {spoken['y1']} (window foot is {window['y2']})")
        self.assert_true(
            spoken["y2"] <= second["y1"],
            f"the second line should follow the spoken one, not overlap it: "
            f"{spoken} then {second}")


class CaptionsKeepOffThePictureInPortraitFullscreen(PlacementTestCase):
    """Nothing of either line is written over the video itself."""

    def run(self):
        self.reach_playing_captions()
        self.enter_portrait_fullscreen()
        self.ensure_captions_on()
        # Reshaping the window stops the video the same way rotating it does.
        self.ensure_advancing()

        picture = self.picture_rect()
        spoken, second = self.lines()
        below = picture["y"] + picture["h"]
        for name, line in (("spoken", spoken), ("second", second)):
            self.assert_true(
                line["y1"] >= below or line["y2"] <= picture["y"],
                f"the {name} line at {line['y1']}-{line['y2']} is over the picture "
                f"at {picture['y']}-{below}")


class CaptionsStayOverThePictureWhenThereIsNoRoomBesideIt(PlacementTestCase):
    """Turned sideways the picture fills the window, so the lines belong back over
    it - the fallback has to keep working, since most watching happens here."""

    def run(self):
        self.reach_playing_captions()
        self.reach_orientation(landscape=True)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        spoken, second = self.lines()
        window = self.state.captionstate()["windowBounds"]
        for name, line in (("spoken", spoken), ("second", second)):
            self.assert_true(
                0 <= line["y1"] and line["y2"] <= window["y2"],
                f"the {name} line at {line['y1']}-{line['y2']} is outside the "
                f"window {window}")


if __name__ == "__main__":
    run_suite([
        CaptionsSitUnderThePictureInPortraitFullscreen,
        CaptionsKeepOffThePictureInPortraitFullscreen,
        CaptionsStayOverThePictureWhenThereIsNoRoomBesideIt,
    ], VIDEO_ID)
