"""Reads a screen recording and says what the captions actually did on screen.

Everything else in this suite asks the patch what it believes. This asks the pixels: it
finds the caption's own box, the words drawn in it, and the word the highlight is on, so
a word that never got marked is caught the way a viewer catches it - by watching.

The highlight is this patch's own amber (0xFFFFE082) on a lighter box. Amber is matched
tightly, because a picture behind a see-through caption box carries warm colours of its
own - a news logo, a weather corner - and a loose match reads those as a highlight
covering half the screen. The letters it finds are grouped into the one word they belong
to by the row they sit on and the gaps between them.

Run against a file:

    venv/bin/python3 caption_video.py <recording.mp4>
    venv/bin/python3 caption_video.py <recording.mp4> <fromA> <toA> <fromB> <toB>

The second form holds two stretches of the same recording against each other - the same
line played twice - and names the places one of them marked and the other did not.
"""
import subprocess
import sys
import time
from pathlib import Path

import cv2
import numpy as np

HERE = Path(__file__).resolve().parent

# 0xFFFFE082 as BGR, and how far a pixel may be from it, summed over the channels.
AMBER = np.array([130, 224, 255], dtype=np.int16)
AMBER_TOLERANCE = 60

# What a letter of a caption looks like. The lower bound is small on purpose: a
# recording made at a smaller size than the screen puts the whole phone into a letterbox
# and the text shrinks with it.
LETTER_HEIGHT = (10, 70)
LETTER_WIDTH = (3, 400)
LETTER_AREA = 25

# Letters closer together than this are the same word; the gap between two words is
# wider than the gap between two letters.
LETTER_GAP = 26

def _band(frame):
    """The whole frame.

    The caption is drawn at the foot of the picture, but a recording is not always the
    picture: taken at a smaller size than the screen it letterboxes the phone into the
    middle, and a band measured from the bottom of the file then holds nothing at all.
    The letters are found by their own shape and colour instead, wherever they are."""
    return frame


def _masks(band):
    grey = cv2.cvtColor(band, cv2.COLOR_BGR2GRAY)
    text = (grey > 150).astype(np.uint8)
    amber = (np.abs(band.astype(np.int16) - AMBER).sum(axis=2) < AMBER_TOLERANCE)
    return text, amber.astype(np.uint8) & text


def _letters(mask):
    """The letter-sized blobs of a mask, as (x, y, width, height)."""
    count, _, stats, _ = cv2.connectedComponentsWithStats(mask, connectivity=8)
    found = []
    for index in range(1, count):
        x, y, width, height, area = stats[index]
        if LETTER_HEIGHT[0] <= height <= LETTER_HEIGHT[1] \
                and LETTER_WIDTH[0] <= width <= LETTER_WIDTH[1] and area >= LETTER_AREA:
            found.append((int(x), int(y), int(width), int(height)))
    return found


def _same_row(letters, allowed=18):
    """The letters sharing the row most of them are on - a stray blob elsewhere in the
    picture is not part of the caption."""
    if not letters:
        return []
    middles = sorted((y + height / 2) for _, y, _, height in letters)
    row = middles[len(middles) // 2]
    return [letter for letter in letters
            if abs(letter[1] + letter[3] / 2 - row) <= allowed]


def _joined(letters, gap=LETTER_GAP):
    """Letters joined into words, left to right."""
    words = []
    for x, y, width, height in sorted(letters):
        if words and x - words[-1][1] <= gap:
            words[-1] = (words[-1][0], x + width)
        else:
            words.append((x, x + width))
    return words


# A marked word is several letters side by side. One warm blob on its own is a picture,
# not a caption - a thumbnail, a logo, a lit window.
LETTERS_IN_A_WORD = 2
NARROWEST_WORD = 12


def highlighted_word(frame):
    """Where the highlight is in this frame, as (left, right), or None."""
    band = _band(frame)
    _, amber = _masks(band)
    if amber.sum() < 30:
        return None

    row = _same_row(_letters(amber))
    if len(row) < LETTERS_IN_A_WORD:
        return None

    word = _joined(row)
    if not word:
        return None

    # The widest run: the highlighted word, rather than a stray warm blob that survived.
    widest = max(word, key=lambda span: span[1] - span[0])
    return widest if widest[1] - widest[0] >= NARROWEST_WORD else None


def words_on_screen(frame):
    """Every word drawn in the caption, as (left, right) spans."""
    band = _band(frame)
    text, _ = _masks(band)
    return _joined(_same_row(_letters(text)))


def marks(video, first=0, last=None, moved=12):
    """Every place the highlight stopped at, in order.

    @return list of {"left", "right", "from", "to"}, frames counted from the start of
            the recording.
    """
    capture = cv2.VideoCapture(str(video))
    if first:
        capture.set(cv2.CAP_PROP_POS_FRAMES, first)

    found, current, index = [], None, first - 1
    while True:
        ok, frame = capture.read()
        if not ok:
            break
        index += 1
        if last is not None and index > last:
            break

        where = highlighted_word(frame)
        if where is None:
            continue

        middle = (where[0] + where[1]) / 2
        if current is None or abs(middle - (current["left"] + current["right"]) / 2) > moved:
            if current is not None:
                found.append(current)
            current = {"left": where[0], "right": where[1], "from": index, "to": index}
        else:
            current["left"] = min(current["left"], where[0])
            current["right"] = max(current["right"], where[1])
            current["to"] = index

    if current is not None:
        found.append(current)
    capture.release()
    return found


def frames_per_second(video):
    capture = cv2.VideoCapture(str(video))
    fps = capture.get(cv2.CAP_PROP_FPS)
    capture.release()
    return fps or 30.0


ON_DEVICE = "/sdcard/captions.mp4"


def start_recording(device, seconds, size=None, bitrate="8000000"):
    """Starts recording the device's screen, and hands back something to wait on.

    Started rather than waited for, so the caller can ask the app where the video is at
    the moment the recording begins: what is on screen can only be held against the
    track's own times if the two are pinned to each other.
    """
    command = ["adb", "-s", device, "shell", "screenrecord",
               "--time-limit", str(seconds), "--bit-rate", bitrate]
    if size:
        command += ["--size", size]
    command.append(ON_DEVICE)

    running = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    # screenrecord takes a moment to open the encoder before the first frame lands.
    time.sleep(1.5)
    return running


def finish_recording(device, running, into, seconds):
    """Waits for the recording to end and brings the file back."""
    running.wait(timeout=seconds + 60)
    time.sleep(1.5)
    subprocess.run(["adb", "-s", device, "pull", ON_DEVICE, str(into)],
                   check=True, capture_output=True, timeout=120)
    subprocess.run(["adb", "-s", device, "shell", "rm", "-f", ON_DEVICE], check=False)
    return into


def record(device, seconds, into, size=None):
    """Records the device's screen and brings the file back."""
    running = start_recording(device, seconds, size)
    return finish_recording(device, running, into, seconds)


def report(video):
    """What the highlight did, printed for a person to read."""
    fps = frames_per_second(video)
    stops = [stop for stop in marks(video) if stop["to"] - stop["from"] >= 1]

    print(f"{video}: {fps:.1f} fps, the highlight stopped {len(stops)} times")
    for stop in stops:
        held = (stop["to"] - stop["from"] + 1) / fps
        print(f"   x {stop['left']:5d}-{stop['right']:5d}  held {held:5.2f}s"
              f"  frames {stop['from']}-{stop['to']}")
    return stops


def compare(video, first_run, second_run):
    """Which places the highlight visited in one stretch of a recording and not the
    other. The line is laid out the same both times, so a place is a word."""
    stops = {
        "first": [stop for stop in marks(video, *first_run) if stop["to"] - stop["from"] >= 1],
        "second": [stop for stop in marks(video, *second_run) if stop["to"] - stop["from"] >= 1],
    }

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
                places.append({"left": stop["left"], "right": stop["right"], "by": {which}})

    places.sort(key=lambda place: place["left"])
    print(f"{len(places)} places were marked in at least one of the two")
    for place in places:
        by = sorted(place["by"])
        print(f"   x {place['left']:5d}-{place['right']:5d}  "
              + ("both" if len(by) == 2 else f"ONLY the {by[0]} one"))
    return places


if __name__ == "__main__":
    if len(sys.argv) == 6:
        compare(sys.argv[1],
                (int(sys.argv[2]), int(sys.argv[3])),
                (int(sys.argv[4]), int(sys.argv[5])))
    else:
        report(sys.argv[1])
