"""Seeks the seek-strip video to a share of its length and samples where the bottom lines
end against the seek strip, to find the captions that put a line inside it."""
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from framework import TestCase, run_suite  # noqa: E402
from test_seek_strip import PREFS, STRIP_DP, VIDEO_ID  # noqa: E402

SHARES = [float(a) for a in sys.argv[1:]] or [0.4]


class PlacementAlongTheVideo(TestCase):
    def run(self):
        self.setup_and_attach(pref_overrides=PREFS)
        self.ensure_player()
        self.ensure_captions_on()
        self.ensure_advancing()
        density = self.state.helper("seekbar_bounds.bundle.js").exports_sync.bars()["density"]
        for share in SHARES:
            cs = self.state.captionstate()
            foot = cs["overlay"]["y2"]
            width = cs["overlay"]["x2"]
            probe = foot - round(STRIP_DP * density / 3)
            self.device.swipe(int(width * 0.5), probe, int(width * share), probe, 500)
            time.sleep(2)
            strip_top = foot - round(STRIP_DP * density)
            for _ in range(40):
                cs = self.state.captionstate()
                sp, se = cs.get("spoken") or {}, cs.get("second") or {}
                shown = [r for r in (sp, se) if r.get("visible") and r.get("text")]
                if shown:
                    lowest = max(r["y2"] for r in shown)
                    mark = "IN" if lowest > strip_top else "ok"
                    print(mark, self.position(), foot - lowest,
                          [(r["y1"], r["y2"], (r.get("text") or "")[:30]) for r in (sp, se)],
                          flush=True)
                time.sleep(0.5)


if __name__ == "__main__":
    run_suite([PlacementAlongTheVideo], VIDEO_ID)
