"""Real E2E coverage for what this patch puts in the app's captions menu.

The way into this patch's settings has been wrong in every way a small thing can
be: a row of text where an icon belonged, an icon taking a row of its own and
pushing the languages down, an icon sitting higher than the words beside it, and
a jump that landed on the app's whole settings list rather than on this patch's
own screen. Each is checked here against what is really on screen.

Run: LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" \
     venv/bin/python3 e2e/test_menu.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify  # noqa: E402
from framework import TestCase, run_suite  # noqa: E402

HERE = Path(__file__).resolve().parent

VIDEO_ID = "8S0FDjFBj8o"

MENU_PREFS = {
    "morphe_better_captions_enabled": "true",
    "morphe_better_captions_on": "true",
    "morphe_better_captions_language": "de",
    "morphe_open_videos_fullscreen": "DISABLED",
}

# The app writes the sheet's own title here; the gear is checked against it.
SHEET_TITLE = "Captions"


class MenuTestCase(TestCase):
    def open_menu(self):
        self.setup_and_attach(pref_overrides=MENU_PREFS)
        self.ensure_player()
        self.reach_orientation(landscape=False)
        self.ensure_player()
        # The player's control row is matched against the picture it is drawn over, and
        # the surface holding that picture exists only while the video is being drawn
        # into it, so the video has to be running before the menu is reached for.
        self.assert_true(
            self.ensure_advancing(),
            "the video never started playing, so the player has no picture to find "
            "its own buttons over")
        self.open_captions_menu()

    def gear_and_title(self):
        """Where the gear this patch adds and the sheet's own title really are.

        They come from different channels because they are different kinds of thing:
        the gear is a real ImageView of this patch's own, so the accessibility tree
        carries it and its description; the title is drawn by Litho and reaches no
        tree at all, so it is read off the mounted host instead."""
        gear = self.device.uiautomator_find("Better captions settings", retries=3)
        title = self.state.find_text(SHEET_TITLE, exact=True)
        return gear, title


class TheGearIsInTheSheetsCorner(MenuTestCase):
    """In the corner, beside the title rather than under it, and taking no row."""

    def run(self):
        self.open_menu()
        gear, title = self.gear_and_title()

        self.assert_true(gear is not None, "the settings gear is not in the captions menu")
        self.assert_true(title is not None, f"the sheet's own title {SHEET_TITLE!r} is not on screen")

        window = self.state.captionstate()["windowBounds"]
        self.assert_true(
            gear["x1"] > window["x2"] / 2,
            f"the gear should be in the right half of the sheet: gear {gear}, window {window}")

        # Beside the title, not below it: a row of its own would put it clear underneath.
        middle_of_gear = (gear["y1"] + gear["y2"]) / 2
        middle_of_title = (title["y1"] + title["y2"]) / 2
        self.assert_true(
            abs(middle_of_gear - middle_of_title) <= 30,
            f"the gear should sit level with the title: gear middle {middle_of_gear}, "
            f"title middle {middle_of_title}")


class TheGearOpensThisPatchsOwnSettings(MenuTestCase):
    """Not the app's whole settings list, which is where it used to land."""

    def run(self):
        self.open_menu()
        gear, _ = self.gear_and_title()
        self.assert_true(gear is not None, "the settings gear is not in the captions menu")

        self.device.tap((gear["x1"] + gear["x2"]) // 2, (gear["y1"] + gear["y2"]) // 2)
        time.sleep(3)

        # This patch's own screen names its two switches; the app's settings list does not.
        expected = "Highlight the word being said"
        found = None
        for _ in range(4):
            found = self.device.uiautomator_find(expected, retries=2)
            if found:
                break
            time.sleep(1.5)
        self.assert_true(
            found is not None,
            f"tapping the gear should land on this patch's own settings, which name "
            f"{expected!r}; that is not on screen")


# Spoken in Spanish, so the picker offers English, the emulator's own language, first.
SPANISH_VIDEO_ID = "Y9Dpa4z5XlA"


class APickWithTheSwitchOnIsKeptForTheLanguage(MenuTestCase):
    """The translation picker, used the way a viewer uses it: tap Translation, pick a
    language. With "Always for Spanish videos" on, as it first comes, the pick is the
    translation on screen and the rule for every Spanish video."""

    def run(self):
        self.video_id = SPANISH_VIDEO_ID
        self.open_menu()

        row = self.device.uiautomator_find("Translation", retries=3)
        self.assert_true(row is not None, "the Translation row is not in the captions menu")
        self.device.tap(row["cx"], row["cy"])

        title = self.wait_for(
            lambda: self.device.uiautomator_find("Translate Spanish into", retries=2), timeout=8)
        self.assert_true(title is not None, "the picker never opened, or does not name Spanish")
        switch = self.device.uiautomator_find("Always for Spanish videos", retries=2)
        self.assert_true(switch is not None, "the Always switch is not under the list")
        self.assert_true(self.state.captionstate()["settings"]["translateAlways"] is True,
                         "the Always switch should start on")

        # The list opens at what is picked now, German here, which leaves Off and the
        # app's own language above it: scrolled back to the top, the way a thumb does.
        english = None
        for _ in range(15):
            english = self.device.uiautomator_find("English", retries=2)
            if english is not None:
                break
            self.device.finger(title["cx"], title["cy"] + 200, title["cx"], title["cy"] + 900)
            time.sleep(0.6)
        self.assert_true(english is not None, "English is not offered")
        self.device.tap(english["cx"], english["cy"])

        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("lower") == "en", timeout=60),
            f"the pick never reached the screen: {self.state.linelanguages()}")
        rules = self.state.captionstate()["settings"]["translationRules"]
        self.assert_true(rules == "es=en",
                         f"Spanish should now always go into English: {rules!r}")


# English, dubbed by YouTube into twenty languages: an automatic track for every dub.
DUBBED_VIDEO_ID = "_vTqTkexeKI"

# English, with the creator's own English track beside the automatic one.
TWO_ENGLISH_TRACKS_VIDEO_ID = "JsBZOcqZerk"


def exact_node(device, text, retries=3):
    """The accessibility node whose whole text is {text}, where substring matching
    cannot tell "English" from "English (auto-generated)"."""
    nodes = verify.dump(device.id, out_path=None, retries=retries)
    for node in verify.find_text(nodes, text):
        if (node.get("text") or "").strip() == text:
            return node
    return None


class ADubbedVideoIsShownInItsOriginalLanguage(MenuTestCase):
    """Reported from the phone: an English video dubbed into many languages showed
    Arabic, the first of its automatic tracks, as its own captions."""

    def run(self):
        self.video_id = DUBBED_VIDEO_ID
        self.open_menu()

        row = self.device.uiautomator_find("Video's own captions", retries=3)
        self.assert_true(row is not None, "the own-captions row is not in the menu")
        self.assert_true("English (auto-generated)" in (row.get("text") or ""),
                         f"the own-captions row should name English: {row.get('text')!r}")
        languages = self.state.linelanguages()
        self.assert_true(languages.get("upper") == "en",
                         f"the line on top should be English: {languages}")


class AnotherOwnTrackCanBePicked(MenuTestCase):
    """Tapping the own-captions row lists the video's own tracks, and the one picked is
    the line on top."""

    def run(self):
        self.video_id = TWO_ENGLISH_TRACKS_VIDEO_ID
        self.open_menu()

        row = self.device.uiautomator_find("Video's own captions", retries=3)
        self.assert_true(row is not None, "the own-captions row is not in the menu")
        self.device.tap(row["cx"], row["cy"])

        written = self.wait_for(lambda: exact_node(self.device, "English"), timeout=8)
        automatic = exact_node(self.device, "English (auto-generated)")
        self.assert_true(written is not None and automatic is not None,
                         "both of the video's own English tracks should be listed")
        self.device.tap(written["cx"], written["cy"])

        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("ownTrack") == "English",
                          timeout=30),
            f"the creator's own track should now be on top: {self.state.linelanguages()}")
        self.assert_true(
            self.wait_for(lambda: (self.state.captionstate().get("spoken") or {}).get("text"),
                          timeout=30),
            "no line came up from the track that was picked")


class TheTranslationSwitchTurnsItOffAndOn(MenuTestCase):
    """The switch on the Translation row: off, the line underneath goes; on, it comes
    back in the language it was in. On this video German is a track its creator wrote,
    so no translation has to be asked of YouTube."""

    def run(self):
        self.open_menu()
        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("lower") == "de", timeout=60),
            f"no German line to switch off: {self.state.linelanguages()}")

        row = self.device.uiautomator_find("Translation", retries=3)
        self.assert_true(row is not None, "the Translation row is not in the menu")
        width = self.state.captionstate()["windowBounds"]["x2"]
        # The switch sits at the row's far end, beside its text.
        switch_x, switch_y = width - 90, row["cy"]

        self.device.tap(switch_x, switch_y)
        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("lower") == "", timeout=15),
            f"the switch did not turn the translation off: {self.state.linelanguages()}")

        self.device.tap(switch_x, switch_y)
        self.assert_true(
            self.wait_for(lambda: self.state.linelanguages().get("lower") == "de", timeout=60),
            f"the switch did not bring German back: {self.state.linelanguages()}")


if __name__ == "__main__":
    run_suite([
        TheGearIsInTheSheetsCorner,
        TheGearOpensThisPatchsOwnSettings,
        APickWithTheSwitchOnIsKeptForTheLanguage,
        ADubbedVideoIsShownInItsOriginalLanguage,
        AnotherOwnTrackCanBePicked,
        TheTranslationSwitchTurnsItOffAndOn,
    ], VIDEO_ID)
