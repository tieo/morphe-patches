"""Every word the track times has to be marked on screen while it is being said.

The caption track is the document; the screen is the deliverable. This holds one against
the other without anyone watching: it reads the word the patch has marked, straight off
the caption view, many times a second, and then asks of every word the track times -
was that word marked while its own moment was on the clock.

A word is identified by the characters it occupies in the sentence as displayed, worked
out from the track the same way the overlay works it out, so a match is a match rather
than a resemblance.

Why it is read from the view rather than from a recording of the screen: measured on
this emulator, `screenrecord` starves the app of frames - 76 refreshes in six seconds
without it, 5 with it - so a recording made here says more about the recorder than about
the patch. caption_video.py reads the pixels of a recording for devices that can carry
one, and test_highlight_video.py uses it; what the view holds is what is drawn, and it
can be read without disturbing the thing being measured.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_words_shown.py
"""
import json
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite, FAILURE_DIR  # noqa: E402

# Spoken English, auto-generated track: the only kind that times its own words.
VIDEO_ID = "zAVI2Ize1Wg"

WATCH_SECONDS = 25

# How long to leave between two readings of the view. Shorter than the shortest word
# worth checking, and short enough that a hole between two readings is a device stalling
# rather than this waiting.
READ_EVERY_MILLISECONDS = 20

# Where the watching starts, as a fraction of the track's own length. Several stretches
# rather than one long one: a fault around a sentence boundary needs boundaries to
# happen, and more of the track is covered per minute of runtime this way. Taken from
# the track rather than written in milliseconds, so none of them can land past the end
# of what there is to check - a stretch watched there has nothing due in it and says
# nothing about anything.
WATCH_FROM = (0.0, 0.35, 0.7)

# A word has to last at least this long, and at least DRAWINGS_TO_JUDGE times the gap
# between two drawings of the lines, for a miss to mean anything. The first is the eye's
# bar; the second is the device's - a loaded emulator draws in fits, and a word whose
# whole turn falls between two drawings was never on screen for reasons that have
# nothing to do with which word the patch picked.
LONG_ENOUGH_MILLISECONDS = 120

# Words whose moment falls within this of either end of the watch are left out: the
# first is already half over when the watching starts, and the last may still be due.
EDGE_MILLISECONDS = 1_000

# How long a hole between two readings has to be before a word's turn counts as
# unwatched rather than unmarked. The view is read about 45 times a second, so two
# readings normally sit 20-30ms apart; the device stalls now and then - measured at 127ms
# and at 245ms - and a word can come and go inside one of those without this ever seeing
# it. What happened on screen while nothing was being read is not something a run can
# report either way, so it is counted and named instead of guessed at.
WATCHED_CLOSELY_MILLISECONDS = 60

# How many times the lines have to be drawn again during a word's turn for never having
# seen that word marked to mean anything. One drawing is one chance to show it, and it
# may have fallen either side of the word's own moment.
DRAWINGS_TO_JUDGE = 2

# How long the device may leave between two drawings of the lines and still be worth
# asking about. Past this almost nothing said at a normal pace lasts long enough to be
# checked, and a run would be reporting on the host's load rather than on the patch:
# measured on this emulator while another job held the machine at load 38, the app drew
# one frame every 150ms with 96% of them janky, and the lines with it.
DRAWN_OFTEN_ENOUGH_MILLISECONDS = 120

# How far past a word's own turn a mark still counts. The patch reads the position the
# app reports, which is itself a moment behind, and the reading here carries the same
# position - so this is only for the reading's own granularity.
LATE_MILLISECONDS = 120

PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_highlight_current_word": "true",
    "morphe_better_captions_language": "",
    # The words are checked against the track's own times, so the lines are read at the
    # video's own position and not at a chosen offset from it.
    "morphe_better_captions_timing_offset": "0",
    "morphe_open_videos_fullscreen": "DISABLED",
}


class EveryWordTheTrackTimesIsMarked(TestCase):
    def run(self):
        self.reach_captions()

        words = self.the_tracks_words()
        missed, due, readings = [], [], []

        for fraction in WATCH_FROM:
            start = int(words[-1]["startMs"] * fraction)
            if start:
                self.seek_to(start)

            stretch = [reading for reading in self.watch() if reading["at"] >= start]
            self.assert_true(
                len(stretch) > WATCH_SECONDS * 5,
                f"the view could not be read often enough to judge: {len(stretch)}"
                f" readings in {WATCH_SECONDS}s from {start}ms")

            watched_from = min(reading["at"] for reading in stretch)
            watched_to = max(reading["at"] for reading in stretch)
            drawn_every = self.drawn_every(stretch)
            self.assert_true(
                drawn_every <= DRAWN_OFTEN_ENOUGH_MILLISECONDS,
                f"the device drew the lines only every {drawn_every}ms, so nothing"
                f" finer than that can be judged: this says the machine is busy, not"
                f" that the patch is wrong")
            stretch_due = self.words_due(words, watched_from, watched_to,
                                         max(LONG_ENOUGH_MILLISECONDS,
                                             DRAWINGS_TO_JUDGE * drawn_every))
            self.assert_true(
                len(stretch_due) >= 10,
                f"too few words were due while watching to judge: {len(stretch_due)}"
                f" between {watched_from}ms and {watched_to}ms of the video")

            stretch_missed, unseen = [], 0
            for word in stretch_due:
                looked = self.readings_during(word, stretch)
                if any(reading["from"] == word["spanStart"]
                       and reading["to"] == word["spanEnd"] for reading in looked):
                    continue
                if not self.watched_closely(word, looked):
                    unseen += 1
                    continue
                stretch_missed.append(word)

            print(f"      {watched_from}-{watched_to}ms: {len(stretch)} readings,"
                  f" drawn every {drawn_every}ms,"
                  f" {len(stretch_due)} words long enough to check,"
                  f" {len(stretch_due) - len(stretch_missed) - unseen} marked,"
                  f" {unseen} never looked at")
            self.assert_true(
                unseen <= len(stretch_due) // 10,
                f"the view could not be read often enough to judge: {unseen} of"
                f" {len(stretch_due)} words came and went between two readings")

            missed += [(word, stretch) for word in stretch_missed]
            due += stretch_due
            readings += stretch

        self.keep(words, readings, due)
        marked = len(due) - len(missed)

        self.assert_true(
            not missed,
            f"{len(missed)} of {len(due)} words the track times were never marked while"
            f" they were being said: "
            + ", ".join(self.describe(word, stretch) for word, stretch in missed[:10])
            + f" ({marked} were marked, {len(readings)} readings)")

    def reach_captions(self):
        self.setup_and_attach(pref_overrides=PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        line = self.wait_for(
            lambda: (self.state.captionstate().get("spoken") or {}).get("text"), timeout=45)
        self.assert_true(line, "no caption ever reached the screen to check")

    def seek_to(self, milliseconds):
        """There, and playing again from there. Waited for by the app's own position:
        a seek takes a moment to land, and readings taken while it is still landing
        belong to wherever the video was before it."""
        self.state.helper("seek.bundle.js").exports_sync.seek(milliseconds)
        reached = self.wait_for(
            lambda: self.position() >= milliseconds - 1_000 or None, timeout=30)
        self.assert_true(reached, f"the video never reached {milliseconds}ms:"
                                  f" it is at {self.position()}ms")
        self.ensure_advancing()

    def the_tracks_words(self):
        """What the patch was told: every word of the line on top, with its moment and
        the characters it occupies in the sentence as displayed."""
        found = self.state.helper("dump_words.bundle.js").exports_sync.words()
        self.assert_true(not found.get("error"),
                         f"could not read the track: {found.get('error')}")

        words = [{"startMs": int(word["startMs"]),
                  "cueEndMs": int(word["cueEndMs"]),
                  "spanStart": int(word["spanStart"]),
                  "spanEnd": int(word["spanEnd"]),
                  "text": word["text"]}
                 for word in found.get("words", []) if word.get("text")]
        self.assert_true(
            len(words) > 20,
            f"this track times too few words to check against: {len(words)}")
        return sorted(words, key=lambda word: word["startMs"])

    def watch(self):
        """Reads the marked word off the view as often as it can, for a while.

        The reading is taken on the device, so a loaded host cannot thin it out: asked
        for one at a time across the debugger bridge, the readings dropped from about
        45 a second to 17, wide enough for a word to come and go between two of them.

        Each reading carries the video's own position beside the mark, so nothing has to
        be lined up afterwards: a reading says where the video was and what was marked at
        that moment.
        """
        got = self.state.helper("watch_words.bundle.js").exports_sync.watch(
            WATCH_SECONDS, READ_EVERY_MILLISECONDS)
        self.assert_true(not got.get("error"),
                         f"the view could not be read: {got.get('error')}")

        return [{"at": int(reading["at"]),
                 "from": int(reading["from"]),
                 "to": int(reading["to"]),
                 "drawn": int(reading["drawn"])}
                for reading in got.get("readings", []) if int(reading["at"]) >= 0]

    def drawn_every(self, readings):
        """How long the device left between two drawings of the lines, on average over
        the stretch: what the patch draws at is what it can be held to."""
        drawings = readings[-1]["drawn"] - readings[0]["drawn"]
        if drawings < 1:
            return WATCH_SECONDS * 1_000
        return max(1, (readings[-1]["at"] - readings[0]["at"]) // drawings)

    def words_due(self, words, watched_from, watched_to, long_enough):
        """The words whose turn came while watching, and lasted long enough to see."""
        due = []
        for index, word in enumerate(words):
            ends = words[index + 1]["startMs"] if index + 1 < len(words) else word["cueEndMs"]
            # A word holds until the next one starts; the last of a cue holds to its end.
            if ends - word["startMs"] < long_enough:
                continue
            if word["startMs"] < watched_from + EDGE_MILLISECONDS:
                continue
            if ends > watched_to - EDGE_MILLISECONDS:
                continue
            due.append({**word, "endsMs": ends})
        return due

    def keep(self, words, readings, due):
        """Everything the verdict was reached on, written out beside the suite: a word
        the patch skipped is a timing question, and answering it needs the readings
        around the moment rather than the verdict."""
        FAILURE_DIR.mkdir(parents=True, exist_ok=True)
        (FAILURE_DIR / "words_shown.json").write_text(json.dumps(
            {"words": words, "due": due, "readings": readings}, indent=1))

    def describe(self, word, readings):
        """A missed word and what the view held in its place, which is the difference
        between a word nothing was marked over and a word the mark ran past."""
        instead = {(reading["from"], reading["to"])
                   for reading in self.readings_during(word, readings)}
        return (f"{word['text']!r} at {word['startMs']}-{word['endsMs']}ms"
                f" (chars {word['spanStart']}-{word['spanEnd']}; marked instead:"
                f" {sorted(instead)})")

    def readings_during(self, word, readings):
        """The readings taken while this word's own turn was on the clock, in order."""
        return sorted((reading for reading in readings
                       if word["startMs"] <= reading["at"]
                       <= word["endsMs"] + LATE_MILLISECONDS),
                      key=lambda reading: reading["at"])

    def watched_closely(self, word, looked):
        """Whether this word's turn was watched closely enough, and drawn often enough,
        for never having seen it marked to mean it never was.

        Two things can hide a word that was really shown: a hole in the readings wider
        than WATCHED_CLOSELY_MILLISECONDS, and the device not drawing the lines at all
        while the word was due - a loaded emulator draws in fits, and a word whose whole
        turn falls between two drawings was never on screen for reasons that have nothing
        to do with the lookups.
        """
        if not looked:
            return False

        if looked[-1]["drawn"] - looked[0]["drawn"] < DRAWINGS_TO_JUDGE:
            return False

        moments = ([word["startMs"]] + [reading["at"] for reading in looked]
                   + [word["endsMs"] + LATE_MILLISECONDS])
        return all(later - earlier <= WATCHED_CLOSELY_MILLISECONDS
                   for earlier, later in zip(moments, moments[1:]))


if __name__ == "__main__":
    run_suite([EveryWordTheTrackTimesIsMarked], VIDEO_ID)
