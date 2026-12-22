#!/usr/bin/env bash
# Phase 0: prints what this phone, this Android build and this monitor allow, and fails if any check
# does. Plug the monitor in first. For the heat line to pass, play video for two hours and run it again.
set -euo pipefail

PACKAGE=io.github.imrkhn03.cathode

adb wait-for-device
adb shell am start -n "$PACKAGE/.EntryActivity" >/dev/null
sleep 4

report=$(adb shell dumpsys activity service "$PACKAGE/.stick.StickService" | sed -n '/^ *== Device/,/OVERALL:/p' | sed 's/^ *//')

if [ -z "$report" ]; then
    echo "Cathode is not running as a TV on this phone. Open it, or plug the monitor in, and try again." >&2
    exit 2
fi

echo "$report"

case "$report" in
    *"OVERALL: FAIL"*) exit 1 ;;
esac
