"""While one sentence stays on screen, the highlight only ever moves forward through it.

Reported from the phone on a Spanish video: after "la ciudad entonces" the highlight
jumped back to the "la" of "en la otra punta", then on to the second "entonces". The
speaker pauses after the first "entonces", and in that pause none of the track's
overlapping cues is running; the lookup then fell back to the sentence's first cue, whose
last word is that earlier "la".

The mark is read off the line's own view many times a second while the stretch plays.

Run: venv/bin/python3 e2e/test_highlight_forward.py
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

# Spoken Spanish, auto-generated track, with the reported pause at 6:07.
VIDEO_ID = "gyUQXGp-epE"

# From a little before the reported sentence to past the pause in it.
FROM_MILLISECONDS = 358_000
WATCH_SECONDS = 14
READ_EVERY_MILLISECONDS = 20

PREFS = {
    "morphe_better_captions_highlight_current_word": "true",
    "morphe_open_videos_fullscreen": "DISABLED",
}


class TheHighlightNeverWalksBack(TestCase):
    def run(self):
        self.setup_and_attach(pref_overrides=PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        self.state.helper("seek.bundle.js").exports_sync.seek(FROM_MILLISECONDS)
        self.ensure_advancing()
        got = self.state.helper("watch_words.bundle.js").exports_sync.watch(
            WATCH_SECONDS, READ_EVERY_MILLISECONDS)
        self.assert_true(not got.get("error"), f"the view could not be read: {got.get('error')}")

        readings = [r for r in got.get("readings", []) if int(r["from"]) >= 0 and r["text"]]
        sentences = {r["text"] for r in readings}
        self.assert_true(any("entonces entonces" in s for s in sentences),
                         f"the reported sentence never came up while watching: {sentences}")

        back = []
        for before, after in zip(readings, readings[1:]):
            if after["text"] == before["text"] and int(after["from"]) < int(before["from"]):
                text = after["text"]
                back.append(f'"{text[int(before["from"]):int(before["to"])].strip()}"'
                            f' back to "{text[int(after["from"]):int(after["to"])].strip()}"'
                            f' at {after["at"]}ms')
        self.assert_true(not back, f"the highlight moved back within a sentence: {back}")


if __name__ == "__main__":
    run_suite([TheHighlightNeverWalksBack], VIDEO_ID)
