"""A word tapped while the video plays leaves the video where the finger came down on it.

The tap pauses the video through a media button, which reached the player 250 to 400ms
after the tap: the highlight had moved past the word that was looked up, and closing the
sheet started the video again after it. The video is now put back to where the word was
touched once the pause lands.

Run: venv/bin/python3 e2e/test_word_tap_keeps_place.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

# Spoken Spanish, auto-generated track: its words are timed, so a tap lands on one.
VIDEO_ID = "gyUQXGp-epE"

# How far the paused video may be from where the word was touched. A seek lands on the
# millisecond asked for; this only leaves room for the position being read a frame late.
TOLERANCE_MILLISECONDS = 50


class AWordTapKeepsThePlace(TestCase):
    def run(self):
        self.setup_and_attach()
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        opened = None
        for _ in range(4):
            words = [w for w in self.state.words("spoken").get("words", []) if len(w["word"]) > 3]
            if not words:
                time.sleep(1)
                continue
            target = words[len(words) // 2]
            self.device.tap(target["farHalfX"], target["y"])
            opened = self.wait_for(lambda: self.state.openword().get("word"), timeout=3)
            if opened:
                break
        self.assert_true(opened, "no word could be opened while the video played")

        paused = self.settled_position()
        touched = int(self.state.helper("touch_at.bundle.js").exports_sync.touchedAt()["ms"])
        self.assert_true(touched >= 0, "the line recorded no position for the touch")
        self.assert_true(
            abs(paused - touched) <= TOLERANCE_MILLISECONDS,
            f"the video paused at {paused}ms, {paused - touched}ms from where the word was"
            f" touched ({touched}ms)")

        self.device.back()
        self.assert_true(self.wait_for(lambda: not self.state.openword().get("word"), timeout=5),
                         "the sheet did not close")
        self.ensure_advancing(timeout=10)
        resumed = self.position()
        self.assert_true(touched <= resumed,
                         f"closing the sheet started the video at {resumed}ms, before {touched}ms")

    def settled_position(self):
        """The position once it has stopped changing, which is once the pause has landed."""
        last, same = self.position(), 0
        while same < 3:
            time.sleep(0.2)
            now = self.position()
            same = same + 1 if now == last else 0
            last = now
        return int(last)


if __name__ == "__main__":
    run_suite([AWordTapKeepsThePlace], VIDEO_ID)
