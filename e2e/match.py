#!/usr/bin/env python3
"""Finds a saved icon crop inside a device screenshot, by real pixel matching
instead of eyeballing a downscaled image and guessing coordinates.

This machine is NixOS: a nix-native python3 dlopening a foreign (manylinux
wheel) .so, like opencv's, never goes through nix-ld's own shim (that only
patches a *foreign executable's* own ELF interpreter) - it just needs
LD_LIBRARY_PATH set directly, which is what the wrapper below does. See
programs.nix-ld.libraries in profiles/desktop/default.nix for the matching,
durable half of this fix (libstdc++ for genuinely foreign binaries).

Usage:
    match.py <screenshot.png> <icon_crop.png> [--threshold 0.8]

Prints the real device-pixel bounds and center of the best match, or exits
non-zero with nothing printed if nothing scored above the threshold - never
prints a low-confidence guess silently.
"""
import sys
import cv2
import numpy as np


def find(screenshot_path, template_path, threshold=0.8):
    screenshot = cv2.imread(screenshot_path, cv2.IMREAD_COLOR)
    template = cv2.imread(template_path, cv2.IMREAD_COLOR)
    if screenshot is None:
        raise SystemExit(f"could not read {screenshot_path}")
    if template is None:
        raise SystemExit(f"could not read {template_path}")

    th, tw = template.shape[:2]
    result = cv2.matchTemplate(screenshot, template, cv2.TM_CCOEFF_NORMED)
    _, max_val, _, max_loc = cv2.minMaxLoc(result)

    if max_val < threshold:
        print(f"no match >= {threshold} (best was {max_val:.3f})", file=sys.stderr)
        return None

    x1, y1 = max_loc
    x2, y2 = x1 + tw, y1 + th
    cx, cy = x1 + tw // 2, y1 + th // 2
    return {"score": max_val, "x1": x1, "y1": y1, "x2": x2, "y2": y2, "cx": cx, "cy": cy}


if __name__ == "__main__":
    if len(sys.argv) < 3:
        print(__doc__)
        sys.exit(1)

    threshold = 0.8
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if "--threshold" in sys.argv:
        threshold = float(sys.argv[sys.argv.index("--threshold") + 1])

    match = find(args[0], args[1], threshold)
    if match is None:
        sys.exit(1)

    print(f"score={match['score']:.3f} bounds=[{match['x1']},{match['y1']}]-[{match['x2']},{match['y2']}] "
          f"center=({match['cx']},{match['cy']})")
