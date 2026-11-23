#!/usr/bin/env bash
# Loads Frida into the patched YouTube running on the phone, which is not rooted.
#
#   e2e/phone_frida.sh            load the gadget, forward its port, print how to connect
#   e2e/phone_frida.sh -l x.js    the same, then run a script in the app (frida -l)
#
# The phone build is debuggable (see build_apk.sh), so Android's own agent loader takes
# a library into the running app: `cmd activity attach-agent`. Frida's gadget is that
# library. It listens on the phone's loopback only and lives until the app is stopped;
# nothing is added to the APK and nothing listens before this script runs.
set -euo pipefail

pkg=app.morphe.android.youtube
port=27042
here="$(cd "$(dirname "$0")" && pwd)"
cache="${BETTERCAPTIONS_CACHE:-$HOME/.cache/bettercaptions}/gadget"

# The gadget of Frida 17.19.0 (what the host had) segfaults within 60 ms of loading on
# the phone's Android 17; 17.27.4 runs, and a 17.19 host talks to it.
version=${FRIDA_GADGET_VERSION:-17.27.4}
gadget="$cache/frida-gadget-$version-android-arm64.so"
if [[ ! -s "$gadget" ]]; then
    mkdir -p "$cache"
    curl -fsSL "https://github.com/frida/frida/releases/download/$version/frida-gadget-$version-android-arm64.so.xz" \
        | xz -dc >"$gadget.part"
    mv "$gadget.part" "$gadget"
fi

serial=$(adb-phone --wait | tail -1)
adb_() { adb -s "$serial" "$@"; }

pid=$(adb_ shell pidof "$pkg" || true)
if [[ -z "$pid" ]]; then
    echo "$pkg is not running; open it on the phone first" >&2
    exit 1
fi
# Android freezes an app in the background, and a frozen app takes the agent only once
# it runs again, if at all.
if adb_ shell dumpsys activity processes "$pkg" | grep -q "isFrozen=true"; then
    echo "$pkg is frozen in the background; bring it to the front on the phone first" >&2
    exit 1
fi

# A gadget that is already in this process answers on the forwarded port.
adb_ forward "tcp:$port" "tcp:$port" >/dev/null
if frida-ps -H "127.0.0.1:$port" >/dev/null 2>&1; then
    echo "gadget already loaded in pid $pid"
else
    # code_cache is the one directory of an app's data that it may map executable.
    # The config sits beside the library under the name the gadget looks for, and
    # makes it resume at once: the agent loads on the app's main thread, and a gadget
    # waiting there for a client would freeze the app.
    dir="/data/data/$pkg/code_cache"
    # The copy crawls over wifi (tens of MB), so a gadget of the right size stays. It
    # goes through adb push and then the app's own uid: piping it into run-as with
    # exec-in over the network cut the file short without any error.
    size=$(stat -c %s "$gadget")
    have() { adb_ shell run-as "$pkg" stat -c %s "$dir/libgadget.so" 2>/dev/null | tr -d '\r' || true; }
    if [[ "$(have)" != "$size" ]]; then
        adb_ push "$gadget" /data/local/tmp/libgadget.so >/dev/null
        adb_ shell run-as "$pkg" cp /data/local/tmp/libgadget.so "$dir/libgadget.so"
        adb_ shell rm -f /data/local/tmp/libgadget.so
        if [[ "$(have)" != "$size" ]]; then
            echo "the gadget did not arrive whole in $dir" >&2
            exit 1
        fi
    fi
    printf '{"interaction":{"type":"listen","address":"127.0.0.1","port":%d,"on_load":"resume"}}' "$port" \
        | adb_ exec-in run-as "$pkg" sh -c "cat > $dir/libgadget.config.so"
    adb_ shell cmd activity attach-agent "$pkg" "$dir/libgadget.so"

    for _ in $(seq 20); do
        frida-ps -H "127.0.0.1:$port" >/dev/null 2>&1 && break
        sleep 0.5
    done
    if ! frida-ps -H "127.0.0.1:$port" >/dev/null 2>&1; then
        echo "the gadget did not come up; the app's log says why:" >&2
        adb_ logcat -d --pid="$pid" | grep -iE "agent|gadget|frida|dlopen" | tail -20 >&2
        exit 1
    fi
    echo "gadget loaded in pid $pid"
fi

if [[ $# -gt 0 ]]; then
    exec frida -H "127.0.0.1:$port" -n Gadget "$@"
fi
echo "connect with: frida -H 127.0.0.1:$port -n Gadget"
