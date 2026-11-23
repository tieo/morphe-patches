"""Attaches a Frida bundle to the running app and prints every message it sends as a
JSON line until the time given runs out: python attach_log.py <bundle> <seconds>.

BETTER_CAPTIONS_DEVICE=phone reaches the phone's app through the gadget that
phone_frida.sh loaded and forwarded, instead of a device's frida-server."""
import json
import os
import subprocess
import sys
import time

import frida

DEVICE = os.environ.get("BETTER_CAPTIONS_DEVICE", "emulator-5584")
PACKAGE = "app.morphe.android.youtube"


def main():
    bundle, seconds = sys.argv[1], float(sys.argv[2])
    if DEVICE == "phone":
        session = frida.get_device_manager().add_remote_device("127.0.0.1:27042").attach("Gadget")
    else:
        pid = int(subprocess.run(["adb", "-s", DEVICE, "shell", "pidof", PACKAGE],
                                 capture_output=True, text=True).stdout.split()[0])
        session = frida.get_device(DEVICE).attach(pid)
    script = session.create_script(open(bundle).read())
    script.on("message", lambda m, d: print(json.dumps(m.get("payload", m)), flush=True))
    script.load()
    end = time.time() + seconds
    while time.time() < end and not session.is_detached:
        time.sleep(0.5)


if __name__ == "__main__":
    main()
