#!/usr/bin/env python3
"""Reads exact view state off a device instead of asking a vision model to guess it from
a screenshot.

`uiautomator dump` puts every view's real text, bounds, class and visibility into an XML
accessibility tree. For anything that is an actual Android view — which every caption
line is, since CaptionLineView extends TextView — that is ground truth: exact pixel
bounds, the literal text on screen, no risk of misreading a word or a dialog. It costs
about a second and zero vision tokens, against several seconds and real vision cost for a
screenshot that then has to be *read*.

The limitation: this only sees what View.getAccessibilityClassName()/text reports, so it
does not resolve alpha, translationY, or z-order, and CaptionLineView is not distinguished
from any other TextView by class name (it does not override the accessibility class name).
Use its known TEXT to find it — the surrounding boilerplate views tend to say very
different things.

A view that keeps redrawing on a timer (this project's own caption overlay ticks every
50 ms) can mean the OS's own idle-state check for `dump` never passes, which fails with
"could not get idle state" and leaves whatever was on the device from an earlier,
successful dump untouched. Read naively, that silently serves stale data with nothing
to say anything went wrong. `dump()` here retries past that and raises `DumpFailed`
rather than ever returning it.

Usage:
    verify.py <device-serial> --text "substring"        # nodes whose text contains it
    verify.py <device-serial> --near-y 900               # nodes within 40px of that y
    verify.py <device-serial> --dump out.xml             # just save the raw dump
    verify.py <device-serial>                            # every node with text or a
                                                          # content description

As a library:
    from verify import dump, find_text, find_near_y
    nodes = dump("emulator-5554")
    caption = find_text(nodes, "hallo")
"""
import re
import subprocess
import sys
import time


class DumpFailed(RuntimeError):
    """uiautomator never reached an idle state to dump from.

    A view that keeps redrawing on a timer — this project's own caption overlay
    ticks every 50 ms — can mean uiautomator never sees the screen settle, so `dump`
    prints "could not get idle state" and leaves the old file on the device
    untouched. Reading that file anyway silently serves stale data with no sign
    anything went wrong; this raises instead, so a caller finds out.
    """


def dump(device, out_path="/tmp/verify_ui.xml", retries=5, retry_delay=1.0):
    """Pulls the current accessibility tree as a list of node dicts.

    Retries past a transient idle-state failure — the overlay redrawing at the
    exact instant uiautomator checks — for `retries` attempts before giving up.
    Deletes the on-device file first so a failed attempt cannot be mistaken for
    a fresh, successful one: `cat` then fails loudly (nothing to read) rather
    than quietly returning whatever was left over from an earlier dump.
    """
    subprocess.run(["adb", "-s", device, "shell", "rm", "-f", "/sdcard/verify_ui.xml"],
                   capture_output=True, timeout=10)

    last_error = None
    for attempt in range(retries):
        try:
            result = subprocess.run(
                ["adb", "-s", device, "shell", "uiautomator", "dump", "/sdcard/verify_ui.xml"],
                capture_output=True, timeout=30)
        except subprocess.TimeoutExpired:
            # A dump that never comes back is the same kind of nothing as one that
            # reports it could not settle: on a loaded device it can sit there past any
            # timeout worth waiting. Retried like any other, and raised as DumpFailed at
            # the end, so a caller that can carry on without the tree still can.
            last_error = "uiautomator dump did not return"
            time.sleep(retry_delay)
            continue
        output = (result.stdout + result.stderr).decode("utf-8", errors="replace")
        if "could not get idle state" in output.lower() or "ERROR" in output:
            last_error = output.strip()
            time.sleep(retry_delay)
            continue

        cat = subprocess.run(["adb", "-s", device, "shell", "cat", "/sdcard/verify_ui.xml"],
                             capture_output=True, timeout=15)
        xml = cat.stdout.decode("utf-8", errors="replace")
        if not xml.strip().startswith("<?xml"):
            last_error = f"dump did not report an error but the file was not XML: {xml[:200]!r}"
            time.sleep(retry_delay)
            continue

        if out_path:
            open(out_path, "w").write(xml)
        return parse(xml)

    raise DumpFailed(
        f"uiautomator dump did not succeed in {retries} attempts on {device}; "
        f"last result: {last_error}")


def parse(xml):
    nodes = []
    for match in re.finditer(r"<node[^>]*/?>", xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0)))
        bounds = attrs.get("bounds", "")
        box = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", bounds)
        node = {
            "text": attrs.get("text", ""),
            "desc": attrs.get("content-desc", ""),
            "class": attrs.get("class", ""),
            "resource_id": attrs.get("resource-id", ""),
            "visible": attrs.get("visible-to-user", "true") != "false",
            "clickable": attrs.get("clickable", "false") == "true",
        }
        if box:
            x1, y1, x2, y2 = map(int, box.groups())
            node.update(x1=x1, y1=y1, x2=x2, y2=y2,
                       cx=(x1 + x2) // 2, cy=(y1 + y2) // 2,
                       width=x2 - x1, height=y2 - y1)
        nodes.append(node)
    return nodes


def find_text(nodes, substring, case_sensitive=False):
    """Every node whose text or content-description contains the substring."""
    needle = substring if case_sensitive else substring.lower()
    out = []
    for node in nodes:
        haystack = (node["text"] + " " + node["desc"])
        if not case_sensitive:
            haystack = haystack.lower()
        if needle in haystack:
            out.append(node)
    return out


def find_near_y(nodes, y, tolerance=40):
    """Every node whose vertical centre is within `tolerance` px of `y`."""
    return [n for n in nodes if "cy" in n and abs(n["cy"] - y) <= tolerance]


def find_class(nodes, class_substring):
    return [n for n in nodes if class_substring in n["class"]]


def _print(nodes, label):
    if not nodes:
        print(f"no nodes matched ({label})")
        return
    for node in nodes:
        box = f"[{node['x1']},{node['y1']}]-[{node['x2']},{node['y2']}]" if "x1" in node else "-"
        text = node["text"] or node["desc"]
        print(f"{box:22s} {node['class']:32s} {text[:80]!r}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(1)

    device = sys.argv[1]
    args = sys.argv[2:]

    if "--dump" in args:
        out = args[args.index("--dump") + 1]
        dump(device, out_path=out)
        print(f"saved to {out}")
        sys.exit(0)

    nodes = dump(device)

    if "--text" in args:
        needle = args[args.index("--text") + 1]
        _print(find_text(nodes, needle), f"text contains {needle!r}")
    elif "--near-y" in args:
        y = int(args[args.index("--near-y") + 1])
        _print(find_near_y(nodes, y), f"within 40px of y={y}")
    elif "--class" in args:
        needle = args[args.index("--class") + 1]
        _print(find_class(nodes, needle), f"class contains {needle!r}")
    else:
        interesting = [n for n in nodes if n["text"] or n["desc"]]
        _print(interesting, "every node with text or a description")
