"""Real E2E coverage for which line says what, and for getting rid of one.

The upper line is the video's own captions, the track it is spoken in. The lower line is
its translation, into whatever was picked for the video, for its language, or last of
all. A video already in that language is not translated, and with the own captions off
the translation is the only line.

Captions typed live arrive one word at a time, the whole block resent for every word, so
a news clip carries hundreds of rows lasting a thirtieth of a second each. Left alone
that is a line rewriting itself several times a second.

A line carried onto the bin turns that line off.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_lines.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402

HERE = Path(__file__).resolve().parent

# Spoken in English.
VIDEO_ID = "8S0FDjFBj8o"

# Captions typed live on a news broadcast, which is the shape that used to flicker.
ROLLED_UP_VIDEO_ID = "TWT3Od44eTk"

LINE_PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_open_videos_fullscreen": "DISABLED",
}


class LinesTestCase(TestCase):
    def reach_captions(self, translate_into, video_id=None, rules="", own=True):
        """The video playing with its captions up.

        @param translate_into What was last picked to translate into, which is what a
                              language with no rule of its own goes into.
        @param rules          Rules as the patch keeps them, "en=de,es=fr".
        """
        if video_id is not None:
            self.video_id = video_id
        prefs = dict(LINE_PREFS)
        prefs["morphe_better_captions_language"] = translate_into
        prefs["morphe_better_captions_translation_rules"] = rules
        prefs["morphe_better_captions_own_captions"] = "true" if own else "false"
        self.setup_and_attach(pref_overrides=prefs)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

    def wait_for_lines(self, both, timeout=60):
        """The caption text really on screen, which is the only thing worth asserting
        on: a track that loaded but never reached a line says nothing about what a
        viewer sees."""
        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            state = self.state.captionstate()
            upper = (state.get("spoken") or {}).get("text")
            lower = (state.get("second") or {}).get("text")
            last = (upper, lower)
            if upper and (lower or not both):
                return upper, lower
            time.sleep(1)
        self._fail(f"the lines never came up; last: {last}")


class WhatIsSpokenIsTheLineOnTop(LinesTestCase):
    """The video's own captions above, the translation underneath."""

    def run(self):
        self.reach_captions(translate_into="de")
        self.wait_for_lines(both=True)

        # Asked of the lines themselves rather than guessed from the words in them:
        # a caption can be a list of names and read as no language at all.
        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("upper") == "en",
            f"the spoken language belongs on top, and the lines are {languages}")
        self.assert_true(
            languages.get("lower") == "de",
            f"the translation belongs underneath, and the lines are {languages}")


class AVideoAlreadyInThatLanguageIsNotTranslated(LinesTestCase):
    """Translated into the language it is spoken in, a video would say every sentence
    twice, so it shows its own line alone and keeps no room for a second."""

    def run(self):
        self.reach_captions(translate_into="en")
        self.wait_for_lines(both=False)
        # Given time to have come if it were going to.
        time.sleep(8)

        languages = self.state.linelanguages()
        state = self.state.captionstate()
        self.assert_true(
            languages.get("upper") == "en" and languages.get("lower") == "",
            f"an English video translated into English: {languages}")
        self.assert_true(
            state.get("lowerLineWanted") is False,
            f"room is kept for a second line that will never come: {state.get('lowerLineWanted')}")


class ALanguagesOwnRuleComesBeforeTheLastPick(LinesTestCase):
    """What English is always translated into wins over what was picked last for
    another language."""

    def run(self):
        self.reach_captions(translate_into="fr", rules="en=de")
        self.wait_for_lines(both=True)

        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("lower") == "de",
            f"English has its own rule, German, and the lines are {languages}")


class TheOwnCaptionsOffLeaveTheTranslationAlone(LinesTestCase):
    """Switched off, the video's own captions give their place to the translation."""

    def run(self):
        self.reach_captions(translate_into="de", own=False)
        self.wait_for_lines(both=False)

        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("upper") == "de" and languages.get("lower") == "",
            f"the translation should be the only line: {languages}")


# Spoken in Spanish, and carrying a written English track as well as Spanish ones. The
# track YouTube says it translates from is the English one, which is not what is spoken.
TWO_WRITTEN_TRACKS_VIDEO_ID = "Y9Dpa4z5XlA"


class EachLineGetsItsOwnTrack(LinesTestCase):
    """Two lines of a video that carries a written track in each language say different
    things.

    Kept tracks used to be named after the language they had been translated into, which
    is nothing at all for a track fetched as it is, so every untranslated track of a video
    was named the same and the first one fetched was handed back for all of them. Both
    lines then said the same sentence in the same language.
    """

    def run(self):
        self.reach_captions(translate_into="en", video_id=TWO_WRITTEN_TRACKS_VIDEO_ID)
        upper, lower = self.wait_for_lines(both=True)

        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("upper") == "es" and languages.get("lower") == "en",
            f"Spanish above, its English track below: {languages}")
        self.assert_true(
            upper.strip() != lower.strip(),
            f"both lines are saying the same thing: {upper!r}")


# One track only, German, auto-generated: translating it into anything needs YouTube.
ONE_TRACK_VIDEO_ID = "k-ovkCeHoe4"


class WhatIsSpokenIsShownWhenNoTranslationCanBeHad(LinesTestCase):
    """A video whose translation YouTube refuses still shows its own line.

    YouTube refuses machine translations for long stretches at a time, and a video with a
    single track can only be translated by it. What is being said is shown meanwhile.
    """

    def run(self):
        self.reach_captions(translate_into="en", video_id=ONE_TRACK_VIDEO_ID)

        # The refusal, as YouTube hands it out, without spending the quota to provoke it.
        refused = self.state.helper("refuse_translations.bundle.js")
        refused.exports_sync.refuse()
        self.device.launch_video(self.video_id)
        time.sleep(8)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()

        upper, _ = self.wait_for_lines(both=False)
        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("upper") == "de",
            f"the spoken track belongs on screen when nothing else can be had: {languages}")
        self.assert_true(bool(upper), "there is no line at all")


class ALineOnlyYouTubeCanTranslateArrives(LinesTestCase):
    """A video with one track, translated: the line underneath comes from YouTube.

    Only YouTube can make it, and it hands a translation out to the app's own network
    stack; the same request from anywhere else on the device is refused. Signed in on the
    emulator this was refused every time before the request went the app's way.
    """

    def run(self):
        self.reach_captions(translate_into="en", video_id=ONE_TRACK_VIDEO_ID)
        upper, lower = self.wait_for_lines(both=True, timeout=90)
        languages = self.state.linelanguages()
        self.assert_true(
            languages.get("upper") == "de" and languages.get("lower") == "en",
            f"German spoken above, its English translation below: {languages}")
        self.assert_true(upper.strip() != lower.strip(),
                         f"both lines are saying the same thing: {upper!r}")


class APickAfterARefusalAsksAgainAtOnce(LinesTestCase):
    """A translation YouTube refused comes the moment it is picked again.

    A refusal ends that one request. Picking the language again is a new question and is
    asked straight away, not held back until some wait set by an earlier refusal runs out.
    The video's kept tracks are removed first: a translation fetched once is kept on
    disk and never asked for again, so a kept one would never meet the refusal.
    """

    def run(self):
        self.device.forget_kept_tracks(ONE_TRACK_VIDEO_ID)
        self.reach_captions(translate_into="en", video_id=ONE_TRACK_VIDEO_ID)
        gate = self.state.helper("refuse_translations.bundle.js")
        picker = self.state.helper("pick_translation.bundle.js")
        gate.exports_sync.refuse()
        picker.exports_sync.pick("fr")
        self.wait_for_lines(both=False)
        time.sleep(5)
        self.assert_eq(self.state.linelanguages().get("lower"), "",
                       "a refused translation should leave no line underneath")

        gate.exports_sync.allow()
        picked = time.time()
        picker.exports_sync.pick("fr")
        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("lower") == "fr", timeout=20),
            f"picked again, the translation did not come within 20 s: {self.state.linelanguages()}")
        print(f"    translation on screen {time.time() - picked:.1f} s after the pick")


class TheNewestChoiceIsTheOneOnScreen(LinesTestCase):
    """A translation changed twice in a row ends on the language picked last.

    Which load of the two gets to put its lines up is settled in LoadRequests, and its
    own tests are what cover a load left behind finishing after the newer one - the order
    a device cannot be made to reproduce on demand, since it depends on which fetch
    answers first. This covers the part a device can say something about: the picker
    being used twice in quick succession ends with the newest pick on screen, and that
    pick still standing a minute later.
    """

    def run(self):
        # German first and then English: English is a written track of this video and
        # comes at once, German has to be translated and is the slow one left behind.
        self.reach_captions(translate_into="", rules="es=",
                            video_id=TWO_WRITTEN_TRACKS_VIDEO_ID)
        self.wait_for_lines(both=False)

        self.state.run_once("switch_translation.bundle.js")

        deadline = time.time() + 40
        languages = None
        while time.time() < deadline:
            languages = self.state.linelanguages()
            if languages.get("lower") == "en":
                break
            time.sleep(1)
        self.assert_true(
            languages.get("lower") == "en",
            f"the newest pick never reached the screen: {languages}")

        until = time.time() + 60
        while time.time() < until:
            languages = self.state.linelanguages()
            self.assert_true(
                languages.get("lower") == "en",
                f"a load that was left behind took the line over again: {languages}")
            time.sleep(2)


class CaptionsTypedLiveReadAsLines(LinesTestCase):
    """Not as a line rewriting itself several times a second."""

    def run(self):
        self.reach_captions(translate_into="", rules="en=",
                            video_id=ROLLED_UP_VIDEO_ID)
        self.wait_for_lines(both=False)

        # How often the line changes over a stretch of the video. Every row of this
        # track arriving as its own caption is dozens of changes; the lines they were
        # typed as are a handful.
        changes = []
        deadline = time.time() + 20
        while time.time() < deadline:
            said = (self.state.captionstate().get("spoken") or {}).get("text")
            if said and (not changes or changes[-1] != said):
                changes.append(said)
            time.sleep(0.3)

        self.assert_true(
            0 < len(changes) <= 20,
            f"the line changed {len(changes)} times in 20s, which is a line being"
            f" retyped rather than read: {changes[:4]}")


class TheBinArrivesAndSwellsUnderTheLine(LinesTestCase):
    """The bin moves rather than blinking.

    A thing that appears and vanishes between two frames reads as a glitch, and a target
    that says nothing as the line reaches it leaves letting go a guess.

    What the view can be asked is the start and the end of each move, not the frames
    between: these animations run on the render thread, and a view being animated there
    keeps reporting the value it was given until the animation finishes. So this checks
    that the bin begins somewhere other than where it ends - faded out, smaller, off at
    its own edge - that it settles at its own size, and that it swells while the line is
    over it and shrinks again after. That the frames in between are drawn was checked by
    eye, with the animations slowed ten times.

    The lid is the exception: it is drawn by the can itself on the view's own thread, so
    how far it stands open can be asked of it at any moment.
    """

    # What "swollen" means, as a fraction of its own resting size. The bin grows by a
    # quarter under a line; anything under this is it standing still.
    SWOLLEN = 1.15

    def run(self):
        self.reach_captions(translate_into="de")
        drag = self.state.helper("test_drag_realistic.bundle.js")
        self.wait_for_lines(both=True)

        for attempt in range(5):
            self.wait_interactive(drag, "second")
            bounds = drag.exports_sync.second_bounds()
            fromX = (bounds["x1"] + bounds["x2"]) // 2
            fromY = (bounds["y1"] + bounds["y2"]) // 2

            # Watched from the moment the finger goes down: the bin comes in the
            # instant the hold arms, and a run that starts looking afterwards finds it
            # already settled and can say nothing about how it got there.
            drag.exports_sync.touch(0, fromX, fromY)
            arriving = self.watch_the_bin(2.0)

            if not drag.exports_sync.second_state().get("armedForDrag"):
                drag.exports_sync.touch(1, fromX, fromY)
                time.sleep(1.5)
                continue

            self.assert_true(
                arriving,
                "the bin never came on screen while the line was being carried")
            self.assert_true(
                any(look["alpha"] < 0.98 for look in arriving)
                or any(look["shiftedBy"] > 1 for look in arriving)
                or any(look["scale"] < 0.95 for look in arriving),
                f"the bin was simply there: it never faded in, grew, or came in from"
                f" its own edge ({arriving[:6]})")

            # Waited for rather than demanded at once: the reading above holds the
            # device hard for two seconds, and the arrival can still be finishing.
            settled = self.wait_for(self.settled_bin, timeout=5)
            self.assert_true(
                settled is not None,
                f"the bin never settled at its own size and place:"
                f" {self.state.binstate()['bin']}")

            # Carried to it, and asked what it looks like with the line on it.
            toX = settled["x1"] + (settled["x2"] - settled["x1"]) // 2
            toY = settled["y1"] + (settled["y2"] - settled["y1"]) // 2
            for step in range(1, 9):
                drag.exports_sync.touch(2,
                                        fromX + (toX - fromX) * step // 8,
                                        fromY + (toY - fromY) * step // 8)
                time.sleep(0.04)
            time.sleep(0.3)

            over = self.state.binstate()["bin"]
            self.assert_true(
                over["scale"] >= self.SWOLLEN,
                f"the bin stayed its own size with the line on it, so nothing on screen"
                f" says letting go here would do anything: {over}")
            self.assert_true(
                over["lidOpen"] > 0.8,
                f"the can's lid stayed shut with the line held over it: {over}")

            # Carried away again, and it should go back to itself.
            for step in range(1, 5):
                drag.exports_sync.touch(2, toX - (toX - fromX) * step // 4, toY)
                time.sleep(0.04)
            time.sleep(0.3)

            away = self.state.binstate()["bin"]
            self.assert_true(
                away["scale"] < self.SWOLLEN,
                f"the bin stayed swollen after the line left it: {away}")
            self.assert_true(
                away["lidOpen"] < 0.2,
                f"the can's lid stayed open after the line left it: {away}")

            drag.exports_sync.touch(1, fromX, fromY)
            time.sleep(1.5)
            return

        self._fail("the hold never armed, so nothing was ever carried to the bin")

    def settled_bin(self):
        """The bin once it is done arriving, or None while it still is."""
        bin_ = self.state.binstate().get("bin") or {}
        arrived = (bin_.get("visible") and bin_.get("alpha", 0) > 0.9
                   and abs(bin_.get("scale", 0) - 1) < 0.1
                   and abs(bin_.get("shiftedBy", 99)) < 1)
        return bin_ if arrived else None

    def watch_the_bin(self, seconds):
        """What the bin looks like, as often as it can be read, for a moment."""
        looks = []
        until = time.time() + seconds
        while time.time() < until:
            bin_ = self.state.binstate().get("bin")
            if bin_ and bin_.get("visible"):
                looks.append(bin_)
        return looks


class ALineDroppedOnTheBinIsTurnedOff(LinesTestCase):
    """The bin is only there while a line is being carried, and taking the translation
    to it turns the translation off - for every English video, since the "Always for"
    switch starts on."""

    def run(self):
        self.reach_captions(translate_into="de")
        drag = self.state.helper("test_drag_realistic.bundle.js")
        self.wait_for_lines(both=True)

        self.assert_true(
            self.state.linelanguages().get("lower") == "de",
            "there is no German line to turn off")

        for attempt in range(5):
            self.wait_interactive(drag, "second")
            bounds = drag.exports_sync.second_bounds()
            fromX = (bounds["x1"] + bounds["x2"]) // 2
            fromY = (bounds["y1"] + bounds["y2"]) // 2

            drag.exports_sync.touch(0, fromX, fromY)
            time.sleep(1.3)
            if not drag.exports_sync.second_state().get("armedForDrag"):
                drag.exports_sync.touch(1, fromX, fromY)
                time.sleep(1.5)
                continue

            bin_ = self.state.binstate().get("bin")
            self.assert_true(bin_ is not None, "the overlay has no bin at all")
            self.assert_true(
                bin_["visible"],
                f"the bin should be on screen while a line is carried: {bin_}")

            toX = bin_["x1"] + (bin_["x2"] - bin_["x1"]) // 2
            toY = bin_["y1"] + (bin_["y2"] - bin_["y1"]) // 2
            for step in range(1, 9):
                drag.exports_sync.touch(2,
                                        fromX + (toX - fromX) * step // 8,
                                        fromY + (toY - fromY) * step // 8)
                time.sleep(0.04)
            drag.exports_sync.touch(1, toX, toY)
            time.sleep(1.5)

            self.assert_true(
                self.wait_for(lambda: self.state.linelanguages().get("lower") == "", timeout=5),
                f"the translation was dropped on the bin and is still"
                f" {self.state.linelanguages()}")
            rules = self.state.captionstate()["settings"]["translationRules"]
            self.assert_true(
                rules == "en=",
                f"dropped with the switch on, English should now be never translated: {rules!r}")
            self.assert_true(
                not (self.state.binstate().get("bin") or {}).get("visible", False),
                "the bin should be gone once the line has been let go of")
            return

        self._fail("the hold never armed, so nothing was ever carried to the bin")


if __name__ == "__main__":
    run_suite([
        WhatIsSpokenIsTheLineOnTop,
        AVideoAlreadyInThatLanguageIsNotTranslated,
        ALanguagesOwnRuleComesBeforeTheLastPick,
        TheOwnCaptionsOffLeaveTheTranslationAlone,
        EachLineGetsItsOwnTrack,
        TheNewestChoiceIsTheOneOnScreen,
        WhatIsSpokenIsShownWhenNoTranslationCanBeHad,
        ALineOnlyYouTubeCanTranslateArrives,
        APickAfterARefusalAsksAgainAtOnce,
        CaptionsTypedLiveReadAsLines,
        TheBinArrivesAndSwellsUnderTheLine,
        ALineDroppedOnTheBinIsTurnedOff,
    ], VIDEO_ID)
