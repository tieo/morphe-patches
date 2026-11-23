"""The caption timing row, driven the way a thumb drives it.

The slider answered a tap on it and refused a drag along it. Two things did that, and
both are the sort that only show on a device: the list the row sits in took a finger
that moved as a scroll of its own, and every step of the drag wrote the value through
the preference, which rebuilt the list under the finger and ended the gesture.

So it is driven here with a real finger - down, a couple of dozen small moves with time
between them and a wander off the line, then up - rather than with `input swipe`, which
hands the system one smooth stroke that nothing has to decide about. The value it wrote
is read back out of the app's own settings file rather than off the screen.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_timing.py
"""
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import run_suite, PACKAGE, DEVICE_ID  # noqa: E402
from test_menu import MenuTestCase, VIDEO_ID  # noqa: E402

SETTING = "morphe_better_captions_timing_offset"

# What the slider runs between, and the stops it has going out from zero. Both are the
# patch's own (see CaptionTiming); written again here so a change to either has to be
# meant. The stops grow as they go, so a press of + or - is worth a different number of
# milliseconds depending on where the slider stands.
FURTHEST_MILLISECONDS = 2_000
STOPS = ([at for at in range(0, 101, 10)]
         + [at for at in range(125, 501, 25)]
         + [at for at in range(550, 1_001, 50)]
         + [at for at in range(1_100, FURTHEST_MILLISECONDS + 1, 100)])

# How far under the row's title the slider sits, and where its two ends are across a
# 1080-wide screen. The row is built in code rather than from a layout, so there is no
# id to ask for; the title is, and everything else is measured from it.
SLIDER_BELOW_TITLE = 150
SLIDER_LEFT = 300
SLIDER_MIDDLE = 540
SLIDER_RIGHT = 860
MINUS_X = 70
PLUS_X = 1080 - 90

# How far the gesture wanders off the slider's line by the end of it. A finger is never
# level, and that wander is what makes the list around the row take it for a scroll.
DRIFT = 18


class TimingTestCase(MenuTestCase):
    def reach_the_timing_row(self):
        """This patch's own settings screen, open, with the timing row on it."""
        self.open_menu()
        gear, _ = self.gear_and_title()
        self.assert_true(gear is not None, "the settings gear is not in the captions menu")
        self.device.tap((gear["x1"] + gear["x2"]) // 2, (gear["y1"] + gear["y2"]) // 2)

        row = None
        for _ in range(8):
            time.sleep(1.5)
            try:
                row = self.device.uiautomator_find("Caption timing", retries=2)
            except Exception:
                # A dump that cannot settle says nothing either way; the next one may.
                row = None
            if row:
                break
        self.assert_true(row is not None, "the Caption timing row never came up")
        return row["cy"] + SLIDER_BELOW_TITLE

    def written(self):
        """What the app has actually stored, or 0 where nothing is stored: a setting
        back at its default is removed from the file rather than written as zero."""
        stored = subprocess.run(
            ["adb", "-s", DEVICE_ID, "shell", "su", "0", "cat",
             f"/data/data/{PACKAGE}/shared_prefs/morphe_prefs.xml"],
            capture_output=True, text=True, timeout=15).stdout

        for line in stored.splitlines():
            if SETTING in line:
                return int(line.split(">")[1].split("<")[0])
        return 0


class TheSliderFollowsAFinger(TimingTestCase):
    def run(self):
        slider = self.reach_the_timing_row()

        self.device.finger(SLIDER_MIDDLE, slider, SLIDER_RIGHT, slider, drift=DRIFT)
        time.sleep(1)
        far = self.written()
        self.assert_true(
            far >= FURTHEST_MILLISECONDS // 2,
            f"a finger dragged to the right end of the slider left it at {far}ms:"
            f" the drag was taken as a tap, or as a scroll of the list around it")

        self.device.finger(SLIDER_RIGHT, slider, SLIDER_LEFT, slider, drift=-DRIFT)
        time.sleep(1)
        back = self.written()
        self.assert_true(
            back < 0,
            f"dragged back past the middle the slider stands at {back}ms, which is not"
            f" on the side of the video the finger was moved to")


class TheStepsMoveItOneStopEach(TimingTestCase):
    def run(self):
        slider = self.reach_the_timing_row()

        # Somewhere with room on both sides, so neither end of the slider is in the way.
        self.device.finger(SLIDER_RIGHT, slider, SLIDER_MIDDLE, slider, drift=DRIFT)
        time.sleep(1)
        from_there = self.written()
        self.assert_true(
            from_there in self.stops(),
            f"the slider came to rest at {from_there}ms, which is not a stop it has")

        self.device.tap(PLUS_X, slider)
        time.sleep(1)
        self.assert_true(
            self.written() == self.next_stop(from_there, 1),
            f"a press of + moved the timing from {from_there}ms to {self.written()}ms,"
            f" and not to the next stop at {self.next_stop(from_there, 1)}ms")

        self.device.tap(MINUS_X, slider)
        self.device.tap(MINUS_X, slider)
        time.sleep(1)
        self.assert_true(
            self.written() == self.next_stop(from_there, -1),
            f"two presses of - left the timing at {self.written()}ms rather than at"
            f" the stop below where it started, {self.next_stop(from_there, -1)}ms")

    def stops(self):
        """Every stop the slider has, from the furthest back to the furthest ahead."""
        return [-stop for stop in reversed(STOPS[1:])] + STOPS

    def next_stop(self, milliseconds, by):
        stops = self.stops()
        at = stops.index(milliseconds) + by
        return stops[max(0, min(len(stops) - 1, at))]


if __name__ == "__main__":
    run_suite([TheSliderFollowsAFinger, TheStepsMoveItOneStopEach], VIDEO_ID)
