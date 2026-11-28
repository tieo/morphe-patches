"""Times the dictionary sheet on the emulator for a fixed set of words, each looked up
once in a freshly started app so nothing comes from the in-memory cache.

usage: venv/bin/python3 e2e/time_lookups.py
"""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import framework  # noqa: E402

WORDS = [("ciudad", "es"), ("Entonces", "es"), ("grabada", "es"), ("Familia", "es"), ("pueblo", "es"), ("Escuela", "es")]

device = framework.Device()
state = framework.StateAgent()
test = framework.TestCase(device, state)
test.video_id = "gyUQXGp-epE"
test.setup_and_attach()
test.ensure_captions_on()
test.ensure_advancing()
helper = state.helper("lookup_timing.bundle.js")
for word, language in WORDS:
    got = helper.exports_sync.time(word, language)
    print(f"{word:12} {got['ms']:6} ms {got['error'] or ''}", flush=True)
    time.sleep(1.5)
