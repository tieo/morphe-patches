"""The captions keep clear of the strip along the foot of the player that seeks.

Reported from the phone: in the player that is not fullscreen, the lower caption line
sat over the strip where a drag seeks the video, so a drag there did nothing and a tap
opened a word. Measured on the emulator, the strip reaches 48px (18.3dp) above the foot
of the picture and no further; the line ended 26px (9.9dp) above it.

Run: venv/bin/python3 e2e/test_seek_strip.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

# Spoken Spanish with a German translation available, so both lines are up.
VIDEO_ID = "gyUQXGp-epE"

PREFS = {
    "morphe_better_captions_language": "de",
    "morphe_better_captions_translation_rules": "",
    "morphe_better_captions_translate_always": "true",
}

# The highest point above the foot of the picture where a drag was measured to seek.
STRIP_DP = 18.3

# A seek moves the video by far more than the seconds the drag itself takes to play.
SEEKED_MILLISECONDS = 20_000


class TheSeekStripIsKeptClear(TestCase):
    def run(self):
        self.setup_and_attach(pref_overrides=PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        cs = self.wait_for(lambda: self.both_lines_up(), timeout=30)
        self.assert_true(cs, f"both lines never came up: {self.state.captionstate()}")
        self.assert_eq(cs.get("playerType"), "WATCH_WHILE_MAXIMIZED",
                       "the player is not the one that is not fullscreen")

        density = self.state.helper("seekbar_bounds.bundle.js").exports_sync.bars()["density"]
        foot = cs["overlay"]["y2"]
        strip_top = foot - round(STRIP_DP * density)
        lowest = max(cs["spoken"]["y2"], cs["second"]["y2"])
        self.assert_true(
            lowest <= strip_top,
            f"the lower line ends at {lowest}px, inside the seek strip that starts at"
            f" {strip_top}px ({foot - lowest}px above the foot of the picture; the overlay is"
            f" {cs['overlay']}, of it on screen {cs.get('overlaySeen')})")

        # Dragged well inside the strip, a third of the way up from the foot. Its exact top
        # edge is the app's threshold and takes a drag there only some of the time; the
        # line's clearance is held to that edge above.
        before = self.position()
        width = cs["overlay"]["x2"]
        probe = foot - round(STRIP_DP * density / 3)
        # A drag seeks to where the finger lets go, and the video resumes where an earlier
        # run left it, so the drag ends on the far side of the bar from where it plays.
        length = int(self.state.captionstate().get("videoLength") or 0)
        early = length <= 0 or before < length / 2
        start, end = (0.15, 0.85) if early else (0.85, 0.15)
        self.device.swipe(int(width * start), probe, int(width * end), probe, 500)
        time.sleep(1.5)
        moved = self.position() - before
        self.assert_true(abs(moved) >= SEEKED_MILLISECONDS,
                         f"a drag along the seek strip moved the video by {moved}ms, not a seek"
                         f" (from {before}ms of {length}ms, dragged {start} to {end} of the bar)")

    def both_lines_up(self):
        cs = self.state.captionstate()
        spoken, second = cs.get("spoken") or {}, cs.get("second") or {}
        if spoken.get("visible") and second.get("visible") and spoken.get("text") and second.get("text"):
            return cs
        return None


if __name__ == "__main__":
    run_suite([TheSeekStripIsKeptClear], VIDEO_ID)
