#!/usr/bin/env python3
"""Persistent Frida RPC client for Better Captions' real internal state.

Attaches once, keeps the session live for as many calls as you want - no
re-attach cost per query, and no screenshot needed to know what the overlay
is actually doing.

Usage:
    python3 state.py captionstate         # one-shot: print JSON and exit
    python3 state.py                      # interactive: re-run captionstate on Enter
"""
import json
import sys
import time
from pathlib import Path

import frida

HERE = Path(__file__).resolve().parent


def attach(device_id=None, package="app.morphe.android.youtube"):
    from framework import DEVICE_ID
    device_id = device_id or DEVICE_ID
    device = frida.get_device(device_id)
    pid = None
    # By package: every YouTube on the device is a process called "YouTube".
    for app in device.enumerate_applications():
        if app.identifier == package and app.pid:
            pid = app.pid
            break
    if pid is None:
        raise SystemExit(f"{package} is not running on {device_id}")

    session = device.attach(pid)
    from framework import agent
    script = session.create_script(agent("state_agent.bundle.js"))
    script.load()
    return session, script


if __name__ == "__main__":
    session, script = attach()
    try:
        if len(sys.argv) > 1 and sys.argv[1] != "-":
            method = sys.argv[1]
            result = getattr(script.exports_sync, method)()
            print(json.dumps(result, indent=2))
        else:
            print("Attached. Press Enter to read caption state, Ctrl-C to quit.", file=sys.stderr)
            while True:
                input()
                result = script.exports_sync.captionstate()
                print(json.dumps(result, indent=2))
    finally:
        session.detach()
