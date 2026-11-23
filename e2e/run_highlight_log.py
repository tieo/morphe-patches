"""What the highlight really does on a device, against what the track says it should.

setHighlight logs every change it makes ("highlight held <ms>: <word>, next: <word>"),
so a run of a video gives the real sequence of highlighted words. Held against the
track's own words, in order, that says whether a word was skipped on the way through -
and the model sweep in WholeTrackHighlightTest says it was not the lookup.
"""
import re
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from framework import Device, StateAgent, DEVICE_ID  # noqa: E402

VIDEO = sys.argv[1] if len(sys.argv) > 1 else "zAVI2Ize1Wg"
SECONDS = int(sys.argv[2]) if len(sys.argv) > 2 else 60

device = Device()
device.force_stop()
device.set_rotation(landscape=False)
device.set_pref("morphe_better_captions_enabled", "true")
device.set_pref("morphe_better_captions_on", "true")
device.set_pref("morphe_better_captions_highlight_current_word", "true")
device.set_pref("morphe_better_captions_language", "de")
device.set_pref("morphe_debug", "true")

subprocess.run(["adb", "-s", DEVICE_ID, "logcat", "-c"], check=False)
device.launch_video(VIDEO)
time.sleep(8)

state = StateAgent()
state.attach()
cs = state.captionstate()
print("playerType", cs.get("playerType"), "captionsOn", cs.get("settings", {}).get("captionsOn"))
if not cs.get("settings", {}).get("captionsOn"):
    state.run_once("enable_cc.bundle.js")
time.sleep(SECONDS)
state.detach()

log = subprocess.run(["adb", "-s", DEVICE_ID, "logcat", "-d"],
                     capture_output=True, text=True).stdout
held = re.findall(r'highlight held (-?\d+)ms: "([^"]*)", next: "([^"]*)"', log)
print(f"{len(held)} highlight changes")
for ms, before, after in held[:80]:
    print(f"{ms:>6}ms  {before!r} -> {after!r}")
