#!/usr/bin/env bash
# The headline safety check, by hand or in CI: no file of yours changes during a wipe.
#
#   scripts/device-hash-snapshot.sh <serial> before.txt
#   ... run a wipe on the device ...
#   scripts/device-hash-snapshot.sh <serial> after.txt
#   diff before.txt after.txt && echo "no user file changed"
#
# Hashes every file the adb shell can read under shared storage (/storage/emulated/0; /sdcard is a symlink find would not follow). Files under
# Android/data are not visible to the shell on Android 11+ and are skipped. Requires the
# platform-tools adb on PATH or ADB set.
set -euo pipefail

serial="${1:?usage: device-hash-snapshot.sh <serial> <out-file>}"
out="${2:?usage: device-hash-snapshot.sh <serial> <out-file>}"
adb="${ADB:-adb}"

"$adb" -s "$serial" shell \
  'find /storage/emulated/0 -type f -not -path "*/Android/data/*" -not -path "*/Android/obb/*" -print0 2>/dev/null | xargs -0 -n 64 sha256sum 2>/dev/null' \
  | tr -d '\r' | sort -k2 > "$out"

echo "$(wc -l < "$out") files hashed into $out"
