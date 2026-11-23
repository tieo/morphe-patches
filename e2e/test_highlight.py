"""Real E2E coverage for the word highlight keeping up with what is being said.

The words of an auto-generated track last 100-400ms each. The overlay wakes itself at
each word's own start, and when anything sends it back to its safety interval instead,
one word a second reaches the screen and every shorter word in between is skipped - seen
as words that are never highlighted at all, and as captions arriving late, since the same
tick is what changes the sentence.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_highlight.py
"""
import random
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite, DEVICE_ID  # noqa: E402

# Spoken English, auto-generated track, which is the only kind that times its words.
VIDEO_ID = "zAVI2Ize1Wg"

# Long enough to seek far past anything the player has downloaded ahead.
LONG_VIDEO_ID = "JsBZOcqZerk"

HIGHLIGHT_PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_highlight_current_word": "true",
    "morphe_better_captions_language": "de",
    "morphe_open_videos_fullscreen": "DISABLED",
}

WATCH_SECONDS = 15

# Measured on the track this runs on: about three words a second are spoken. Anything
# near one a second is the safety interval doing the work, which is the fault this
# catches; the bar is set below the real rate so a slow moment cannot fail it.
FEWEST_WORDS_PER_SECOND = 1.8


class TheHighlightKeepsUpWithTheWords(TestCase):
    def run(self):
        self.setup_and_attach(pref_overrides=HIGHLIGHT_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        deadline = time.time() + 45
        while time.time() < deadline:
            spoken = self.state.captionstate().get("spoken") or {}
            if spoken.get("text") and spoken.get("highlightStart", -1) >= 0:
                break
            time.sleep(1)

        seen = set()
        samples = 0
        started = time.time()
        while time.time() - started < WATCH_SECONDS:
            spoken = self.state.captionstate().get("spoken") or {}
            samples += 1
            text = spoken.get("text")
            start = spoken.get("highlightStart", -1)
            end = spoken.get("highlightEnd", -1)
            if text and 0 <= start < end <= len(text):
                seen.add((text, start, end))
            time.sleep(0.1)

        watched = time.time() - started
        perSecond = len(seen) / watched
        self.assert_true(
            perSecond >= FEWEST_WORDS_PER_SECOND,
            f"only {len(seen)} words were highlighted in {watched:.0f}s"
            f" ({perSecond:.1f} a second, {samples} samples): the highlight is moving on"
            f" the safety interval rather than on the words themselves")


class PausingDoesNotWalkTheHighlightBack(TestCase):
    """Stopping the video and starting it again must not say the same words twice.

    When the lines were carried ahead of the app's own position between its reports,
    they stood past where the video stopped - measured at 530ms - and walked back a word
    or two once the app said where it really was. Every pause did it, and so did tapping
    a word to read it, which pauses.
    """

    @staticmethod
    def milliseconds(reported):
        """The position as a number: the agent hands back whatever the app holds, which
        is a string on some builds."""
        return None if reported is None else int(reported)

    def run(self):
        self.setup_and_attach(pref_overrides=HIGHLIGHT_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()
        self.wait_for(
            lambda: (self.state.captionstate().get("spoken") or {}).get("highlightStart", -1) >= 0,
            timeout=45)

        toggle = self.state.helper("playback_toggle.bundle.js")
        toggle.exports_sync.pauseThenPlay()
        time.sleep(2)

        before = self.state.captionstate()
        stopped_at = self.milliseconds(before.get("captionTime"))
        stopped_on = (before.get("spoken") or {}).get("highlightStart", -1)

        toggle.exports_sync.play()

        # Sampled from the moment it starts again: the walk back is over within the
        # moment the lines had run on by, so a run that looks a second later sees
        # nothing.
        went_back = []
        until = time.time() + 4
        while time.time() < until:
            state = self.state.captionstate()
            line = state.get("spoken") or {}
            at = self.milliseconds(state.get("captionTime"))
            if at is not None and stopped_at is not None and at < stopped_at - 100:
                went_back.append((at, line.get("highlightStart"), line.get("text")))

        self.assert_true(
            not went_back,
            f"the video was stopped with the lines at {stopped_at}ms on the word at"
            f" {stopped_on}, and starting it again walked them back to"
            f" {went_back[:3]}: those words are said twice")


class TheCaptionsWaitWithThePicture(TestCase):
    """A video waiting for its stream holds its captions still.

    Seeking into video not yet downloaded leaves the picture standing for seconds. When
    the captions were carried forward between the app's once-a-second reports, they ran
    on through every such wait - measured three seconds past the picture - and jumped
    back with the next report. Here the emulator's network is slowed to a crawl so the
    wait is real, and every caption time seen during it has to stand at the spot sought.
    """

    # A reading lands a frame or two after the moment it describes.
    TOLERANCE_MILLISECONDS = 250

    # How long the stream is held back after the seek: long enough for the captions to
    # have run on several seconds if they did not wait.
    HELD_SECONDS = 6


    def run(self):
        self.video_id = LONG_VIDEO_ID
        self.setup_and_attach(pref_overrides=HIGHLIGHT_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        # Far past anything the player has downloaded ahead of where it stands.
        here = self.position()
        length = int(self.state.captionstate().get("videoLength") or 0)
        self.assert_true(length - here > 4 * 60 * 1000,
                         f"the video has too little left to seek into: {here} of {length}ms")
        # Somewhere new each run: a stretch an earlier run downloaded is still in the
        # app's cache and plays at once, with no wait to measure.
        target = here + int((length - here) * random.uniform(0.2, 0.9))
        seeker = self.state.helper("seek.bundle.js")
        self.device.network_speed("gsm")
        try:
            seeker.exports_sync.seek(target)
            sought = time.time()

            # Every caption time until the app has reported twice from the new place:
            # the first report there can be the seek itself.
            # The stream is held back for the first seconds, which makes the wait;
            # then it is let through, so the picture moves on and the app reports.
            seen = []
            reports = []
            released = False
            until = time.time() + 90
            while time.time() < until and len(reports) < 2:
                if not released and time.time() - sought > self.HELD_SECONDS:
                    self.device.network_speed("full", wifi=False)
                    released = time.time()
                state = self.state.captionstate()
                caption = state.get("captionTime")
                reported = state.get("appVideoTime")
                now = time.time()
                if caption is not None and int(caption) >= target - 1000:
                    seen.append((now, int(caption)))
                if reported is not None and int(reported) >= target - 1000 and (
                        not reports or int(reported) != reports[-1][1]):
                    reports.append((now, int(reported)))
                time.sleep(0.1)
        finally:
            self.device.network_speed("full")

        self.assert_true(len(reports) >= 2,
                         f"the app never reported from {target}ms; reports: {reports}")
        self.assert_true(len(seen) >= 10,
                         f"the captions' own time was read only {len(seen)} times during"
                         f" the wait, too few to judge; the app reported"
                         f" {[(round(when - sought, 1), at) for when, at in reports]}"
                         f" (seconds after the seek, position)")
        # While the stream is held back the picture cannot move, and the captions stand
        # where the seek put them: neither on past the spot sought nor drifting. Once it
        # is let through the picture starts from the keyframe before that spot, and the
        # captions step back to it with the player; that step is how it is meant to be.
        waiting = [caption for at, caption in seen if at < released]
        ran_on = [caption for caption in waiting
                  if caption > target + self.TOLERANCE_MILLISECONDS
                  or caption > waiting[0] + self.TOLERANCE_MILLISECONDS]
        self.assert_true(
            not ran_on,
            f"while the video waited for its stream the captions ran on: sought {target},"
            f" first shown {waiting[0] if waiting else None}, then {ran_on[:5]}")

if __name__ == "__main__":
    run_suite([TheHighlightKeepsUpWithTheWords, PausingDoesNotWalkTheHighlightBack,
               TheCaptionsWaitWithThePicture],
              VIDEO_ID)
