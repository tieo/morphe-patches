#!/bin/sh
# Wrapper for match.py: sets LD_LIBRARY_PATH so opencv's foreign .so loads
# under nix-ld. See match.py's own docstring for why this is needed even
# with nix-ld enabled. See README.md for how to create ./venv.
HERE="$(cd "$(dirname "$0")" && pwd)"
export LD_LIBRARY_PATH="${NIX_LD_LIBRARY_PATH:-/run/current-system/sw/share/nix-ld/lib}:$LD_LIBRARY_PATH"
exec "$HERE/venv/bin/python3" "$HERE/match.py" "$@"
