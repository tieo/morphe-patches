"""Taps a word while the video plays, closes the sheet again, and prints what the player
and the captions are doing at each step, to see what state a lookup leaves behind.

usage: venv/bin/python3 e2e/tap_while_playing.py [VIDEO_ID]
"""
import json
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import framework  # noqa: E402

VIDEO_ID = sys.argv[1] if len(sys.argv) > 1 else "gyUQXGp-epE"
SHOTS = framework.FAILURE_DIR


def snapshot(test, label):
    cs = test.state.captionstate()
    controls = test.state.controlsstate()
    spoken = cs.get("spoken") or {}
    print(json.dumps({
        "step": label,
        "t": round(time.time() - started, 2),
        "position": test.position(),
        "player": cs.get("playerType"),
        "state": cs.get("videoState") or cs.get("playerState"),
        "line": (spoken.get("text") or "")[:60],
        "highlight": spoken.get("highlight"),
        "sheet": test.state.openword().get("word"),
        "controls": {k: v for k, v in controls.items() if k != "error"},
    }, ensure_ascii=False), flush=True)


device = framework.Device()
state = framework.StateAgent()
test = framework.TestCase(device, state)
test.video_id = VIDEO_ID
test.setup_and_attach()
test.ensure_player()
test.ensure_captions_on()
test.ensure_advancing()
started = time.time()

print("captionstate keys:", sorted(test.state.captionstate().keys()), flush=True)
for _ in range(2):
    snapshot(test, "playing")
    time.sleep(0.5)

for attempt in range(4):
    words = [w for w in test.state.words("spoken").get("words", []) if len(w["word"]) > 3]
    if not words:
        time.sleep(1)
        continue
    target = words[len(words) // 2]
    device.tap(target["farHalfX"], target["y"])
    print("tapped", target["word"], flush=True)
    if test.wait_for(lambda: test.state.openword().get("word"), timeout=3):
        break
for index in range(6):
    time.sleep(0.5)
    snapshot(test, "sheet open")
    if index == 2:
        SHOTS.mkdir(parents=True, exist_ok=True)
        device.screenshot(str(SHOTS / "tap_while_playing_open.png"))

device.back()
for index in range(12):
    time.sleep(0.5)
    snapshot(test, "closed")
    if index == 1:
        device.screenshot(str(SHOTS / "tap_while_playing_closed.png"))
SHOTS.mkdir(parents=True, exist_ok=True)
device.screenshot(str(SHOTS / "tap_while_playing_after.png"))
