#!/usr/bin/env bash
# Builds the patched YouTube for the emulator or for the phone, from a stock base.
#
#   e2e/build_apk.sh emulator   the minimal set the e2e suite runs against
#   e2e/build_apk.sh phone      the full default set, for everyday use
#   e2e/build_apk.sh music      YouTube Music for the phone, Morphe's default set
#
# The two sets are defined here and nowhere else. The emulator's used to live in
# notes and command lines, and drifted: the portrait-fullscreen placement tests rely on
# "Open videos fullscreen", the set being typed in did not include it, and those two
# tests could never pass against the build they were run on.
#
# Where things are on this machine - the stock APK, the CLI, the keystores and the
# phone keystore's password - comes from e2e/build.local.env, which is not committed.
# See build.local.env.example for what it has to say.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/.." && pwd)"

# The file says where things usually are; anything already set in the environment is
# what this run was asked for, and wins.
settings=(MORPHE_CLI STOCK_APK MUSIC_STOCK_APK MUSIC_KEYSTORE OUT_DIR EMULATOR_KEYSTORE EMULATOR_KEYSTORE_ALIAS
          PHONE_KEYSTORE PHONE_KEYSTORE_PASSWORD PHONE_KEYSTORE_ALIAS)
declare -A given=()
for name in "${settings[@]}"; do
    if [[ -n "${!name:-}" ]]; then given[$name]="${!name}"; fi
done
if [[ -f "$here/build.local.env" ]]; then
    # shellcheck source=/dev/null
    source "$here/build.local.env"
fi
for name in "${!given[@]}"; do
    printf -v "$name" '%s' "${given[$name]}"
done

: "${MORPHE_CLI:?set MORPHE_CLI in e2e/build.local.env}"
: "${STOCK_APK:?set STOCK_APK in e2e/build.local.env}"
: "${OUT_DIR:?set OUT_DIR in e2e/build.local.env}"

target="${1:-}"
case "$target" in
    emulator|phone) base="$STOCK_APK" ;;
    music)
        : "${MUSIC_STOCK_APK:?set MUSIC_STOCK_APK in e2e/build.local.env}"
        base="$MUSIC_STOCK_APK"
        ;;
    *) echo "usage: $0 emulator|phone|music" >&2; exit 2 ;;
esac

aapt2="$ANDROID_HOME/build-tools/36.0.0/aapt2"

# How many entries of an APK match a pattern. The listing is read to the end first:
# `unzip -l | grep -q` under pipefail stops grep at the first match, kills unzip with
# SIGPIPE, and the pipeline then reports failure - so a check for something that is
# there says it is not, which is exactly the case a guard exists for.
entries_matching() {
    local listing
    listing=$(unzip -l "$1")
    grep -ci -- "$2" <<<"$listing" || true
}

# A base that is already patched patches on top of itself and passes for stock by its
# file name alone. Checked by what is in it rather than what it is called.
if (( $(entries_matching "$base" "revanced\|morphe") > 0 )); then
    echo "$base is not stock: it already carries patched files" >&2
    exit 1
fi

bundle=$(ls -t "$repo"/patches/build/libs/patches-*.mpp 2>/dev/null | head -1 || true)
if [[ -z "$bundle" ]]; then
    echo "no patch bundle built: run ./gradlew :patches:buildAndroid first" >&2
    exit 1
fi

out="$OUT_DIR/bettercaptions-$target.apk"
# The stock base is the version the caption hooks were measured on, which Morphe's
# compatibility list skips between two versions it names; --force lets it be patched.
# The CLI can print a failed resource build and still exit 0, leaving the APK of an
# earlier run in place under the same name; only a file written by this run counts.
rm -f "$out"

if [[ "$target" == emulator ]]; then
    : "${EMULATOR_KEYSTORE:?set EMULATOR_KEYSTORE in e2e/build.local.env}"
    # Only what the suite needs, so a failure is about this patch and not another.
    java -jar "$MORPHE_CLI" patch --patches="$bundle" --force --exclusive \
        -e "Better captions" \
        -e "GmsCore support" \
        -e "Hide ads" \
        -e "Spoof video streams" \
        -e "Enable debugging" \
        -e "Open videos fullscreen" \
        --keystore "$EMULATOR_KEYSTORE" \
        --keystore-entry-alias "${EMULATOR_KEYSTORE_ALIAS:-ReVanced Key}" \
        --keystore-password "" --keystore-entry-password "" \
        -o "$out" "$STOCK_APK"
elif [[ "$target" == music ]]; then
    : "${MUSIC_KEYSTORE:?set MUSIC_KEYSTORE in e2e/build.local.env}"
    # Signed with the key the phone's YouTube Music was first installed with, so a new
    # build installs over it and keeps its data. Custom branding stays off for the same
    # reason as on YouTube: it renames the app and swaps the launcher icon.
    java -jar "$MORPHE_CLI" patch --patches="$bundle" \
        -e "Enable Android debugging" \
        -d "Custom branding" \
        --keystore "$MUSIC_KEYSTORE" \
        --keystore-password "" \
        --keystore-entry-alias ReVanced \
        --keystore-entry-password ReVanced \
        -o "$out" "$base"

    label=$("$aapt2" dump badging "$out" | sed -n "s/^application-label:'\(.*\)'$/\1/p")
    if [[ "$label" != "YouTube Music" ]]; then
        echo "the music build is labelled '$label', not 'YouTube Music'" >&2
        exit 1
    fi
    if (( $(entries_matching "$out" "morphe_adaptive_foreground") > 0 )); then
        echo "the music build still carries Morphe's own launcher icons" >&2
        exit 1
    fi
else
    : "${PHONE_KEYSTORE:?set PHONE_KEYSTORE in e2e/build.local.env}"
    : "${PHONE_KEYSTORE_PASSWORD:?set PHONE_KEYSTORE_PASSWORD in e2e/build.local.env}"
    : "${PHONE_KEYSTORE_ALIAS:?set PHONE_KEYSTORE_ALIAS in e2e/build.local.env}"
    # Everything that is on by default, but not Custom branding: it renames the app and
    # swaps its icon, which the phone's launcher then shows. Nor Morphe's own Captions,
    # whose caption track hooks do not match on this base and whose language choices
    # Better captions makes itself.
    # The phone is not rooted, so a debuggable app is the only way in: run-as reads the
    # app's settings and files, a debugger attaches over JDWP, and e2e/phone_frida.sh
    # loads Frida's gadget into the running app as a JVMTI agent.
    java -jar "$MORPHE_CLI" patch --patches="$bundle" --force \
        -e "Better captions" \
        -e "GmsCore support" \
        -e "Enable Android debugging" \
        -e "Remove location permissions" \
        -d "Custom branding" \
        -d "Captions" \
        --keystore "$PHONE_KEYSTORE" \
        --keystore-password "$PHONE_KEYSTORE_PASSWORD" \
        --keystore-entry-alias "$PHONE_KEYSTORE_ALIAS" \
        --keystore-entry-password "$PHONE_KEYSTORE_PASSWORD" \
        -o "$out" "$STOCK_APK"

    label=$("$aapt2" dump badging "$out" | sed -n "s/^application-label:'\(.*\)'$/\1/p")
    if [[ "$label" != "YouTube" ]]; then
        echo "the phone build is labelled '$label', not 'YouTube'" >&2
        exit 1
    fi
    badging=$("$aapt2" dump badging "$out")
    if ! grep -q "^application-debuggable" <<<"$badging"; then
        echo "the phone build is not debuggable" >&2
        exit 1
    fi
    if (( $(entries_matching "$out" "morphe_adaptive_foreground") > 0 )); then
        echo "the phone build still carries Morphe's own launcher icons" >&2
        exit 1
    fi
    if grep -q "LOCATION" <<<"$("$aapt2" dump permissions "$out")"; then
        echo "the phone build still asks for location" >&2
        exit 1
    fi
fi

if [[ ! -s "$out" ]]; then
    echo "the CLI did not write $out, see its output above" >&2
    exit 1
fi
echo "$out"
