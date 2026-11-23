"""Real E2E coverage for dragging a caption line to a new slot.

Every combination the feature offers is covered, because the bugs this has caught
only ever showed in one of them at a time: each window orientation, each of the two
caption lines, and each direction, since dragging down was once stolen by the
player's own swipe-to-dismiss while dragging up worked (see
CaptionLineView.ARM_DELAY_MILLISECONDS).

The gesture goes through the window's real root so the app's own intercept chain
runs, and holds with real tremor before moving, which is what a finger does and what
a straight-line swipe never tests.

The whole matrix runs inside one attached session on one launch of the video:
attaching and detaching per combination was measured to crash the app in Frida's own
agent (SIGSEGV in DeleteGlobalRef), which reads as a caption bug and is not one.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_drag.py
"""
import os
import random
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

HERE = Path(__file__).resolve().parent

# Carries a written and an auto-generated English track, so the upper line has real
# text and the word timing that comes only with an auto-generated one, and real
# tracks in other languages besides, so the lower line has text of its own without a
# translation being asked for. Translations are metered apart and answer 429 for a
# long while once that is spent, which left the lower line empty and the test unable
# to run at all on a device whose quota was gone.
VIDEO_ID = "8S0FDjFBj8o"

DRAG_PREFS = {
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

DOWN, MOVE, UP = 0, 2, 1

# Long enough to outlast CaptionLineView.ARM_DELAY_MILLISECONDS (350).
# Past CaptionLineView's own arm delay, which is the platform long-press time and a
# little more, so the hold is always over before the drag is asked for.
HOLD_SECONDS = float(os.environ.get("BETTER_CAPTIONS_HOLD_SECONDS", "0.9"))


class CaptionLinesDragToEitherEdge(TestCase):
    """Both lines, both directions, in each window orientation."""

    def run(self):
        self.setup_and_attach(pref_overrides=DRAG_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        # A line to take hold of only exists while something is being said, and nothing
        # autoplays with a signed-in account.
        self.ensure_advancing()

        self.load_scripts()

        failures = []
        for where in ("portrait", "landscape", "portrait fullscreen"):
            # Fullscreen with the screen upright is a state of its own, and the one
            # dragging was reported broken in: the picture is a band across the middle
            # and the lines sit in the black beside it rather than over the video.
            if where == "portrait fullscreen":
                # Reached through a fresh start of the app, so the scripts loaded on
                # the session before it are gone with it.
                self.enter_portrait_fullscreen()
                self.load_scripts()
            else:
                self.reach_orientation(where == "landscape")
                self.ensure_player()
            self.ensure_captions_on()
            # Reshaping the window stops the video, and a fresh start of the app does
            # not play it either: with nothing said there is no line to take hold of.
            self.ensure_advancing()

            for line in ("spoken", "second"):
                for upward in (True, False):
                    case = f"{line} line dragged {'up' if upward else 'down'} in {where}"
                    try:
                        self.drag_to_edge(line, upward)
                        print(f"    ok: {case}")
                    except AssertionError as failure:
                        failures.append(f"{case}: {failure}")
                        print(f"    FAILED: {case}: {failure}")
                    # Every gesture puts the player's controls up, and they take the
                    # touches until they hide themselves again.
                    time.sleep(1)

        self.assert_true(not failures, "; ".join(failures))

    def load_scripts(self):
        """The touch dispatch and the slots, on whichever session is current."""
        self.drag = self.state.helper("test_drag_realistic.bundle.js")
        self.slots = self.state.helper("check_slots.bundle.js")

    def drag_to_edge(self, line, upward, attempts=3):
        """The press is what arms the drag, and CaptionLineView refuses it outright
        while the line is faded, so the fade is checked once more immediately before
        pressing: the player's controls can come up in the moment between deciding
        the line is ready and touching it, and a press that lands then reaches the
        player instead and arms nothing."""
        for attempt in range(attempts):
            self.wait_interactive(self.drag, line)
            try:
                return self.press_and_drag(line, upward)
            except AssertionError:
                if attempt == attempts - 1:
                    raise
                time.sleep(2)

    def press_and_drag(self, line, upward):

        # The line moves inside the overlay covering the player, which in a windowed
        # portrait player is only the top slice of the screen, so the target comes
        # from that room rather than from the whole window. Read first, so that the
        # line's own position is the last thing read before the press.
        room = self.drag.exports_sync.overlay_bounds()
        top, bottom = room["y1"], room["y2"]
        target = int(top + (bottom - top) * (0.10 if upward else 0.90))

        # Where the line sits is read immediately before pressing, and read again to
        # check it has not moved out from under the point: the text changes as the
        # video plays and the line is laid out again with it, so a point picked even
        # a moment earlier can be one the line has already left, where the press
        # reaches the player instead and no drag ever arms.
        for _ in range(3):
            bounds = self.bounds_of(line)
            if bounds.get("error") or bounds["x2"] - bounds["x1"] <= 10:
                raise AssertionError(f"the {line} line is not on screen: {bounds}")
            cx = (bounds["x1"] + bounds["x2"]) // 2
            cy = (bounds["y1"] + bounds["y2"]) // 2
            again = self.bounds_of(line)
            if not again.get("error") and again["y1"] <= cy <= again["y2"] \
                    and again["x1"] <= cx <= again["x2"]:
                break
            time.sleep(0.4)
        else:
            raise AssertionError(f"the {line} line kept moving out from under the press")
        key = "slot" if line == "spoken" else "secondSlot"
        before = self.slots.exports_sync.slots()

        self.drag.exports_sync.touch(DOWN, cx, cy)
        time.sleep(HOLD_SECONDS)
        armed = self.state_of(line).get("armedForDrag")
        # A real finger is never still while it holds.
        for _ in range(6):
            self.drag.exports_sync.touch(
                MOVE, cx + random.randint(-6, 6), cy + random.randint(-6, 6))
            time.sleep(0.05)
        # Then moves in small steps over real time, not one jump.
        for step in range(1, 13):
            self.drag.exports_sync.touch(MOVE, cx, cy + (target - cy) * step // 12)
            time.sleep(0.04)
        dragging = self.state_of(line).get("dragging")
        self.drag.exports_sync.touch(UP, cx, target)
        time.sleep(0.7)
        after = self.slots.exports_sync.slots()

        if not armed:
            raise AssertionError(f"the hold never armed a drag: {self.state_of(line)}")
        if not dragging:
            raise AssertionError(f"the move never became a drag: {self.state_of(line)}")

        edge = "TOP" if upward else "BOTTOM"
        if not after[key].startswith(edge):
            raise AssertionError(
                f"dropped at y={target} but the line sits in {after[key]} "
                f"(was {before[key]})")

    def bounds_of(self, line):
        return (self.drag.exports_sync.spoken_bounds() if line == "spoken"
                else self.drag.exports_sync.second_bounds())

    def state_of(self, line):
        return (self.drag.exports_sync.spoken_state() if line == "spoken"
                else self.drag.exports_sync.second_state())


if __name__ == "__main__":
    run_suite([CaptionLinesDragToEitherEdge], VIDEO_ID)
