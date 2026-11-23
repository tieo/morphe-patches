"""Real E2E coverage for the player keeping its own buttons while captions run.

The captions cover the same edges of the picture the player draws its title row and
its time bar on, and the patch both fades them out of the buttons' way and holds the
buttons off the screen itself while a word is open. Either of those stuck the wrong
way leaves a player that looks like its buttons are gone: a tap brings nothing up,
and only the thin idle progress line is left.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_controls.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite, FAILURE_DIR, picture_moved  # noqa: E402

VIDEO_ID = "8S0FDjFBj8o"

CONTROL_PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_language": "de",
    "morphe_open_videos_fullscreen": "DISABLED",
}


class ControlsTestCase(TestCase):
    def reach_captions(self, landscape=True):
        # Playing before turning: rotated while it is still on its first frame, the video
        # never starts at all - the player comes up in the new shape with the position
        # stuck at zero, no caption is ever due, and every assertion below is about a
        # player that is not playing. Measured step by step on the emulator: the picture
        # stops changing at the rotation and never moves again.
        self.setup_and_attach(pref_overrides=CONTROL_PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()
        self.reach_orientation(landscape=landscape)
        self.ensure_advancing()
        self.wait_for_a_caption()

    def wait_for_a_caption(self, timeout=40):
        """A line really carrying text and on screen: with none up, nothing of this
        overlaps the player's buttons and the test would pass without testing."""
        deadline = time.time() + timeout
        last = None
        while time.time() < deadline:
            last = self.state.captionstate().get("spoken") or {}
            if last.get("visible") and last.get("text"):
                return last
            time.sleep(1)
        self._fail(f"no caption ever came up to stand in the buttons' way; last: {last}")

    def picture_middle(self):
        """Somewhere on the player to tap that brings its buttons up and presses none of
        them.

        Not the middle: the play button sits there whenever the buttons are up, so a tap
        meant to reveal them pressed play instead and stopped the video - which then
        looks exactly like a stream that will not load. A fifth of the way in from the
        left is inside the picture, clear of the play button in the centre and of the
        seek buttons either side of it, and clear of the captions at the foot.

        Taken from the overlay covering the player rather than from the video's own
        surface, which exists only while the video is being drawn into it and would make
        this wait on something these tests do not ask about."""
        player = self.state.captionstate().get("overlay")
        self.assert_true(player is not None, "the player's overlay is not in the window")
        return (player["x1"] + (player["x2"] - player["x1"]) // 5,
                (player["y1"] + player["y2"]) // 2)

    def fail_if_the_stream_is_stuck(self):
        """A stream that will not load looks exactly like a player with no buttons.

        While it will not, the player puts a spinner where its play button belongs, so
        there is no play button to find and every test here fails saying the buttons
        never came up - true, and nothing to do with the patch. The picture itself is
        what tells them apart: a video that is playing looks different from one moment
        to the next, and one that is buffering does not move at all.
        """
        first = FAILURE_DIR / "streamcheck-1.png"
        second = FAILURE_DIR / "streamcheck-2.png"
        FAILURE_DIR.mkdir(parents=True, exist_ok=True)

        self.device.screenshot(str(first))
        time.sleep(1.5)
        self.device.screenshot(str(second))

        moved = picture_moved(str(first), str(second))
        if moved is not None and moved < 1.0:
            self._fail("the emulator is not streaming - the picture has not changed in"
                       f" 1.5s (mean difference {moved:.2f}), so the player shows a"
                       " spinner where its play button belongs and nothing here is about"
                       " the patch")

    def bring_the_buttons_up(self, tries=6, timeout=3):
        """A tap on the picture toggles the buttons rather than only revealing them,
        so this checks first and taps only while they are away, and reads the answer
        off the player's own control group rather than off a screenshot."""
        for attempt in range(tries):
            state = self.state.controlsstate()
            if state.get("controlsShowing"):
                return state
            x, y = self.picture_middle()
            self.device.tap(x, y)
            deadline = time.time() + timeout
            while time.time() < deadline:
                state = self.state.controlsstate()
                if state.get("controlsShowing"):
                    return state
                time.sleep(0.3)

        # Nothing came up in six goes, so say which of the two reasons it is before the
        # caller reports the one that blames the patch.
        self.fail_if_the_stream_is_stuck()
        return self.state.controlsstate()


class ATapBringsThePlayersButtonsBack(ControlsTestCase):
    """The whole complaint in one check: captions running, a tap, buttons on screen."""

    def run(self):
        self.reach_captions()
        state = self.bring_the_buttons_up()
        self.assert_true(
            not state.get("buttonsKeptAway"),
            f"the patch is still holding the player's buttons off the screen: {state}")
        self.assert_true(
            state.get("controlsShowing"),
            f"tapping the picture never brought the player's buttons up: {state}")


class TheCaptionsGetOutOfTheButtonsWay(ControlsTestCase):
    """Captions sit exactly where the title row and the time bar are drawn, so while
    the buttons are up the captions have to fade rather than stand over them."""

    def run(self):
        self.reach_captions()

        # The player takes its buttons away again on its own after a few seconds, so
        # the answer is the lowest the captions ever get while the buttons are up,
        # gathered across however many showings that takes.
        thinnest = 1.0
        last = None
        for round_number in range(4):
            last = self.bring_the_buttons_up()
            self.assert_true(
                last.get("controlsShowing"),
                f"tapping the picture never brought the player's buttons up: {last}")
            while last.get("controlsShowing"):
                thinnest = min(thinnest, last.get("overlayAlpha", 1))
                if thinnest <= 0.1:
                    return
                time.sleep(0.2)
                last = self.state.controlsstate()

        self.assert_true(
            False,
            f"the captions stayed solid over the player's buttons: thinnest they got "
            f"was {thinnest}, last state {last}")


class AWordClosingGivesTheButtonsBack(ControlsTestCase):
    """Opening a word holds the buttons off on purpose. Closing it has to let go
    again, whichever way it was closed - a back press included, which is the way out
    that leaves the flag set if only the sheet's own dismissal clears it."""

    def run(self):
        self.reach_captions()

        # A tap on a word is what starts the hold, and a tap that lands between words
        # starts nothing: the back press that follows would then leave the watch page
        # instead of the word, and the test would be reporting on the wrong thing. The
        # hold itself says whether a word really opened.
        opened = False
        for attempt in range(4):
            # A line the player's own buttons have faded refuses touches outright, the
            # same test CaptionLineView.isFadedAway makes, so the buttons have to be
            # away again before a word can be opened at all.
            deadline = time.time() + 12
            while time.time() < deadline:
                if self.state.controlsstate().get("overlayAlpha", 0) >= 0.95:
                    break
                time.sleep(0.5)
            line = self.state.captionstate()["spoken"]
            self.device.tap((line["x1"] + line["x2"]) // 2,
                            (line["y1"] + line["y2"]) // 2)
            deadline = time.time() + 4
            while time.time() < deadline:
                if self.state.controlsstate().get("buttonsKeptAway"):
                    opened = True
                    break
                time.sleep(0.3)
            if opened:
                break
        self.assert_true(opened, "tapping a word never opened it")

        # Pressed until the word is really gone: a single press can land while the sheet
        # is still coming up and be swallowed by the animation, which leaves the word on
        # screen and the hold standing for the honest reason.
        closed = False
        state = None
        for attempt in range(3):
            self.device.back()
            deadline = time.time() + 5
            while time.time() < deadline:
                state = self.state.controlsstate()
                if not state.get("buttonsKeptAway"):
                    closed = True
                    break
                time.sleep(0.3)
            if closed:
                break
        self.assert_true(
            closed,
            f"a word closed by a back press left the buttons held off: {state}")

        # One tap, not six. The hold used to sit on its ten second backstop here - the
        # only other way out of it asks the player to fade buttons this is holding off
        # the screen, which it never does, because it fades what it believes it is
        # showing and it believes nothing is. For those ten seconds every tap did
        # nothing, which is a player that looks broken; a test that taps until something
        # happens never sees it.
        self.assert_true(
            self.wait_for(lambda: not self.state.controlsstate().get("buttonsHiddenHere"),
                          timeout=6),
            f"the buttons were still held off the screen six seconds after the word"
            f" closed: {self.state.controlsstate()}")

        x, y = self.picture_middle()
        self.device.tap(x, y)
        after = self.wait_for(
            lambda: self.state.controlsstate() if
            self.state.controlsstate().get("controlsShowing") else None,
            timeout=4)
        self.assert_true(
            after is not None,
            f"one tap after a word was closed did not bring the buttons up:"
            f" {self.state.controlsstate()}")


class AWordNeverBringsTheButtonsUp(ControlsTestCase):
    """Reading a word is not asking for the player's buttons.

    A word is tapped on a picture that had no buttons on it, and the word stops the
    video, which is exactly when the player puts its buttons up. They are held off the
    screen while the word is open, and after it closes until the player itself says it
    has put them away: it counts them as up for about two seconds after the video runs
    again, and a hold that ended on a timer of its own before that showed them for
    those two seconds, which reads as the tap having called them up.
    """

    # Longer than the player keeps its buttons up after a video starts again, with room
    # to spare: the whole stretch in which a hold ending early would show them.
    WATCHED_SECONDS = 6

    # How long the hold may stand after the word closes. The player's own timer is
    # about two seconds; past this the hold is on its backstop.
    HELD_AT_MOST_SECONDS = 8

    def run(self):
        self.reach_captions()

        opened = False
        for attempt in range(4):
            deadline = time.time() + 12
            while time.time() < deadline:
                if self.state.controlsstate().get("overlayAlpha", 0) >= 0.95:
                    break
                time.sleep(0.5)
            line = self.state.captionstate()["spoken"]
            self.device.tap((line["x1"] + line["x2"]) // 2,
                            (line["y1"] + line["y2"]) // 2)
            deadline = time.time() + 4
            while time.time() < deadline:
                if self.state.controlsstate().get("buttonsKeptAway"):
                    opened = True
                    break
                time.sleep(0.3)
            if opened:
                break
        self.assert_true(opened, "tapping a word never opened it")

        # Closed, and known to be closed before anything is asked about the buttons: the
        # hold is on for as long as the word is open, and a back press that has not
        # landed yet would have this reporting on a word still being read.
        closed = False
        for attempt in range(3):
            self.device.back()
            deadline = time.time() + 5
            while time.time() < deadline:
                if not self.state.controlsstate().get("buttonsKeptAway"):
                    closed = True
                    break
                time.sleep(0.3)
            if closed:
                break
        self.assert_true(closed, "the word never closed")

        # Watched for the whole stretch rather than looked at once: the buttons fade
        # in, so a single look can miss them on their way up.
        deadline = time.time() + self.WATCHED_SECONDS
        while time.time() < deadline:
            state = self.state.controlsstate()
            self.assert_true(
                not state.get("controlsShowing"),
                f"closing a word put the player's buttons on screen: {state}")
            time.sleep(0.15)

        # And the hold has let go by itself, rather than sitting on its backstop with a
        # player that can show nothing.
        self.assert_true(
            self.wait_for(lambda: not self.state.controlsstate().get("buttonsHiddenHere"),
                          timeout=self.HELD_AT_MOST_SECONDS - self.WATCHED_SECONDS),
            f"the buttons were still held off the screen {self.HELD_AT_MOST_SECONDS}s"
            f" after the word closed: {self.state.controlsstate()}")


class AHoldWithNoWordOnScreenEndsItself(ControlsTestCase):
    """A hold on the player's buttons outlives the word that asked for it.

    Reported from the phone: a word was tapped, and afterwards the player had no
    buttons at all - only the scrim and the thin progress line - with nothing bringing
    them back. The hold is on while a word is being read, and a sheet that goes away
    without its own dismiss listener running (one that never opened, one the window took
    down) used to leave it standing. Over a stopped picture nothing could reach it: the
    check that ended a stale hold only ran while the video was playing, and a word stops
    the video by design. The hold has to end itself whenever no word is on screen,
    whether or not anything is moving.
    """

    def run(self):
        self.reach_captions()

        # The buttons have to be on screen for a hold to take them off it: the hold
        # leaves a player that has already faded them alone, which is not the state
        # being tested here.
        up = self.bring_the_buttons_up()
        self.assert_true(up.get("controlsShowing"),
                         f"the player never showed its buttons to begin with: {up}")

        self.state.run_once("hold_buttons.bundle.js")

        held = False
        deadline = time.time() + 8
        while time.time() < deadline:
            if self.state.controlsstate().get("buttonsHiddenHere"):
                held = True
                break
            time.sleep(0.3)
        self.assert_true(held, "the buttons were never actually held off the screen")

        # Given back on its own, without anything being tapped: a stuck hold is one
        # nothing on screen can undo, so a test that taps to recover proves nothing.
        deadline = time.time() + 12
        state = None
        while time.time() < deadline:
            state = self.state.controlsstate()
            if not state.get("buttonsHiddenHere") and not state.get("buttonsKeptAway"):
                break
            time.sleep(0.5)
        self.assert_true(
            state is not None and not state.get("buttonsHiddenHere"),
            f"a hold with no word on screen never let the buttons go: {state}")

        after = self.state.controlsstate()
        self.assert_true(
            (after.get("controls") or {}).get("alpha", 0) >= 0.95,
            f"the buttons were handed back faded, which the player cannot undo: {after}")


class TheLastLetterOfAWordOpensThatWord(ControlsTestCase):
    """A tap on the far half of a word's last letter opens that word.

    The line asked its layout for the place nearest the finger, which for the far half
    of a letter is the place after it, and after the last letter of a word that is the
    space behind it: the tap opened nothing, and a word could only be opened by aiming
    at its middle. A caption that moves on between reading where its words are and the
    tap says nothing either way, so only a tap on a line that still reads the same
    afterwards counts."""

    def run(self):
        self.reach_captions()

        judged = 0
        for attempt in range(6):
            deadline = time.time() + 12
            while time.time() < deadline:
                if self.state.controlsstate().get("overlayAlpha", 0) >= 0.95:
                    break
                time.sleep(0.5)

            before = (self.state.captionstate().get("spoken") or {}).get("text")
            laid_out = self.state.words("spoken")
            words = [w for w in laid_out.get("words", []) if len(w["word"]) >= 3]
            if not before or not words:
                time.sleep(1)
                continue
            target = words[len(words) // 2]

            self.device.tap(target["farHalfX"], target["y"])
            opened = None
            deadline = time.time() + 4
            while time.time() < deadline:
                opened = self.state.openword().get("word")
                if opened:
                    break
                time.sleep(0.3)
            after = (self.state.captionstate().get("spoken") or {}).get("text")

            if opened:
                deadline = time.time() + 6
                while time.time() < deadline and self.state.openword().get("word"):
                    self.device.back()
                    time.sleep(1)

            if after != before:
                continue
            judged += 1
            self.assert_eq(opened, target["word"],
                           f"a tap on the far half of the last letter of"
                           f" '{target['word']}' in '{before}'")
            if judged >= 2:
                return

        self.assert_true(judged > 0,
                         "the caption never held still long enough for a tap to be judged")


class TheButtonsComeUpInAPortraitPlayerToo(ControlsTestCase):
    """The windowed player draws its buttons in the same group, and the captions in
    it sit over the same time bar."""

    def run(self):
        self.reach_captions(landscape=False)
        state = self.bring_the_buttons_up()
        self.assert_true(
            state.get("controlsShowing"),
            f"tapping the windowed player never brought its buttons up: {state}")


if __name__ == "__main__":
    run_suite([
        ATapBringsThePlayersButtonsBack,
        TheCaptionsGetOutOfTheButtonsWay,
        AWordClosingGivesTheButtonsBack,
        AWordNeverBringsTheButtonsUp,
        AHoldWithNoWordOnScreenEndsItself,
        TheLastLetterOfAWordOpensThatWord,
        TheButtonsComeUpInAPortraitPlayerToo,
    ], VIDEO_ID)
