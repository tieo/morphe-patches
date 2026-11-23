"""What the highlight actually does on screen, read back from a recording of it.

Every other test here asks the patch what it believes. This one records the screen and
reads the pixels, so a word that never gets marked is caught the way a viewer catches
it - by watching - and the answer does not depend on the patch agreeing with itself.

The same stretch of a video is played twice, with a seek back in between, and the words
the highlight stopped on are compared. Both playings show the same line at the same
place on screen, so the comparison needs no reading of the text: a word marked in one
playing and not the other is a word the patch skipped, and the two playings disagreeing
is the fault this was written for. Reported from the phone, and measured on a recording
of it: over one line, the first playing missed "burrows." and the second missed
"restrooms" and "across".

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_highlight_video.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import caption_video  # noqa: E402
from framework import TestCase, run_suite, FAILURE_DIR, DEVICE_ID  # noqa: E402

# Spoken English, auto-generated track: the only kind that times its words.
VIDEO_ID = "zAVI2Ize1Wg"

# Where both playings start, and how long each is watched for.
FROM_MILLISECONDS = 60_000
WATCH_SECONDS = 20

PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_highlight_current_word": "true",
    "morphe_better_captions_language": "",
    "morphe_open_videos_fullscreen": "DISABLED",
}


class TheSameWordsAreMarkedEveryTime(TestCase):
    def run(self):
        self.setup_and_attach(pref_overrides=PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        first = self.watch_from(FROM_MILLISECONDS, "highlight-run1.mp4")
        second = self.watch_from(FROM_MILLISECONDS, "highlight-run2.mp4")

        places = self.places_in(first, second)
        only_first = [place for place in places if place["by"] == {"first"}]
        only_second = [place for place in places if place["by"] == {"second"}]

        self.assert_true(
            len(places) >= 4,
            f"too little was highlighted to compare the two playings: {places}")
        self.assert_true(
            not only_first and not only_second,
            "the same stretch marked different words the second time round:"
            f" only the first playing marked {[p['left'] for p in only_first]},"
            f" only the second marked {[p['left'] for p in only_second]}"
            f" (of {len(places)} words in all, recordings kept beside this suite)")

    def watch_from(self, milliseconds, name):
        """Seeks there, lets it settle, and records the screen while it plays."""
        self.state.helper("seek.bundle.js").exports_sync.seek(milliseconds)
        time.sleep(3)
        self.ensure_advancing()

        FAILURE_DIR.mkdir(parents=True, exist_ok=True)
        into = FAILURE_DIR / name
        caption_video.record(DEVICE_ID, WATCH_SECONDS, into)
        return into

    def places_in(self, first, second):
        """Every place the highlight stopped at across both recordings, and which of
        them marked it. Two stops that overlap are the same word."""
        stops = {
            "first": [stop for stop in caption_video.marks(first) if stop["to"] - stop["from"] >= 1],
            "second": [stop for stop in caption_video.marks(second) if stop["to"] - stop["from"] >= 1],
        }
        self.assert_true(
            stops["first"] and stops["second"],
            f"nothing was highlighted in one of the recordings: {first}, {second}")

        places = []
        for which, found in stops.items():
            for stop in found:
                for place in places:
                    if stop["left"] <= place["right"] and stop["right"] >= place["left"]:
                        place["left"] = min(place["left"], stop["left"])
                        place["right"] = max(place["right"], stop["right"])
                        place["by"].add(which)
                        break
                else:
                    places.append({"left": stop["left"], "right": stop["right"],
                                   "by": {which}})
        return sorted(places, key=lambda place: place["left"])


if __name__ == "__main__":
    run_suite([TheSameWordsAreMarkedEveryTime], VIDEO_ID)
