# Better Captions E2E suite

Built after screenshot-guess-tap-guess cycles turned out unreliable and
expensive to read (every screenshot needs a vision pass; a wrong pixel-scale
guess costs a whole cycle to notice). Three real ways to know what's on
screen and act on it, used in this priority order:

1. **`state_agent.js`** (via `state.py`) — a persistent Frida RPC agent
   attached to the app's own process. Reads our own extension's real
   internal state directly by reflection: caption text/bounds/visibility,
   the overlay's bounds vs its parent's (exactly what the fullscreen-resize
   bug this session fixed was), every `BetterCaptionsSettings` value,
   player/video state. Ground truth, not an inference from pixels, and
   instant — attach once, call as many times as needed with no per-call
   re-attach cost. Prefer this for every assertion.
2. **`find.js`** (via `state_agent.js`'s `lithoelements` export) — real
   bounds and real text/content-description for the app's own
   Litho-rendered UI (menus, dialogs, buttons, cards), by walking mounted
   `ComponentHost` views — real Android `View`s with real
   `getLocationOnScreen()`, no accessibility node required. Use this to find
   something to tap by name.
3. **`match.py`** (OpenCV template match) — ONLY for the player's own
   canvas-drawn control row (CC/gear/fullscreen/play-pause), which is not
   separate mounted elements at all — confirmed by direct enumeration with
   `find.js`, not assumed: every icon in that row is batched canvas paint
   inside one full-screen `ComponentHost`. Needs a screenshot per call;
   the other two channels need none.

A fourth channel, `verify.py` (plain `uiautomator dump`), is for real
Android accessibility nodes that are neither ours nor Litho's — the app's
own standard settings screens, and this patch's own native rows injected
into the app's menus (`BetterCaptionsMenu.createRow` — real `TextView`s, so
real accessibility nodes even though the surrounding menu might be Litho).

A screenshot is only ever taken on test failure, by
`framework.TestCase._fail()`, for a human to look at afterward — never as
part of a passing assertion.

## Setup (per machine)

This machine is NixOS: a nix-native `python3` `dlopen()`ing a foreign
manylinux wheel's `.so` (opencv, numpy) never goes through `nix-ld`'s own
shim — that only patches a *foreign executable's* own ELF interpreter — so
it needs `LD_LIBRARY_PATH` set directly even with `nix-ld` enabled. The
matching durable half of that fix
(`programs.nix-ld.libraries = [ pkgs.stdenv.cc.cc.lib ]`) is already in
`~/projects/code/.dotfiles.nix/profiles/desktop/default.nix`.

```sh
cd e2e
uv venv --python "$(which python3)" venv
uv pip install --python venv/bin/python3 opencv-python-headless numpy frida frida-tools
pnpm install                      # pulls frida-java-bridge for frida-compile
```

Agents are compiled by the framework itself (`framework.agent`), from their `.js`
source into a gitignored `.bundle.js`, whenever the bundle is missing or older than
its source.

The app under test is built with `e2e/build_apk.sh emulator`, which holds the patch
set the suite expects; where the stock APK, the CLI and the keystores are comes from
`e2e/build.local.env` (see `build.local.env.example`).

The emulator needs `frida-server` pushed and running as root, version-matched to
`frida-tools`; as root it attaches to the app whether or not the app is debuggable.

## The phone

The phone is not rooted, so it has no `frida-server`. Its build
(`e2e/build_apk.sh phone`) is debuggable instead, which gives three ways in:

- `adb shell run-as app.morphe.android.youtube ...` reads the app's own files, its
  settings in `shared_prefs/morphe_prefs.xml` among them.
- `e2e/phone_frida.sh` loads Frida's gadget into the running app through Android's
  agent loader and forwards its port; then `frida -H 127.0.0.1:27042 -n Gadget`, or
  `e2e/phone_frida.sh -l script.js`. YouTube has to be on screen: Android freezes it
  in the background, and a frozen app does not take the agent.
- A debugger attaches over JDWP (`adb jdwp`, Android Studio's "Attach debugger").

## Running

```sh
LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" venv/bin/python3 -u test_captions.py
```

One-shot state read, for interactive debugging:

```sh
LD_LIBRARY_PATH="$NIX_LD_LIBRARY_PATH:$LD_LIBRARY_PATH" venv/bin/python3 state.py captionstate
```

## Current state of the suite (2026-09-01)

Every scenario below was chosen because it was asked for directly: switching
orientation, the HUD (word tap), the captions settings menu (both places the
app can render it — `BetterCaptionsMenu` picks a `ListView` or a Litho
bottom sheet per video, but this patch's own rows are real native `View`s
either way, so `uiautomator` finds them regardless of which one the app
chose this run), and back navigation.

**Solid — passed every run once actually fixed, including several full
consecutive runs in a row:**
- `OrientationSwitchingTest` — direct regression test for the overlay-stuck-
  at-stale-size bug fixed this session.
- `CaptionPositionNearBottomTest` — direct regression test for the
  stale-native-rect-accepted bug fixed this session.
- `WordTapOpensDictionaryTest`.

- `CaptionsSettingsMenuTest` and `BackNavigationPreservesStateTest` — reach
  the menu through `TestCase.open_captions_menu`, the same fixture as
  `test_menu.py`. They used to template-match the gear and then look for a row
  reading exactly "Captions"; with a track chosen that row reads
  "Captions | English (United States)", so the menu had opened and the row was
  never recognised. `StateAgent.find_text(exact=True)` matches the label before
  the " | ".

Every test in this file plays the video first (`ensure_advancing`): signed in,
the app does not start a video by itself.

## Files

- `framework.py` — `Device` (adb actions), `StateAgent` (the Frida RPC
  client), `icon_match()`, `TestCase` base class, `run_suite()`.
- `test_captions.py` — the first suite; the others are `test_*.py` beside it.
- `state_agent.js` — the Frida agent source, compiled on demand like every
  other agent here.
- `state.py` — thin CLI/library wrapper for one-shot or interactive state
  reads outside the test suite.
- `find.js` — the standalone Litho `ComponentHost` finder (same logic as
  `state_agent.js`'s `lithoelements` export, kept as a plain script too
  since it is independently useful for interactive `frida -l find.js`
  poking around, not just from the test suite).
- `match.py` / `match.sh` — the OpenCV template matcher and its
  `LD_LIBRARY_PATH` wrapper.
- `verify.py` — the `uiautomator dump` wrapper, with real retry/failure
  handling (never silently serves a stale dump from an earlier attempt).
- `cc_icon.png`, `gear_icon.png` — reference crops for `match.py`, both
  captured from real fullscreen-landscape screenshots. Re-crop fresh ones if
  match scores start coming in low after an app update changes the icons.
