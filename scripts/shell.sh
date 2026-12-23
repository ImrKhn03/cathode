#!/usr/bin/env bash
# Starts Cathode's privileged shell on the phone connected over adb: panel off while the monitor plays,
# phones as gamepads, the monitor's refresh rate, and sound capture without a consent dialog.
# Run it again after the phone restarts, and after Cathode is updated: a shell left running keeps the old code.
set -euo pipefail

PACKAGE=io.github.imrkhn03.cathode

adb wait-for-device
APK=$(adb shell pm path "$PACKAGE" | head -1 | cut -d: -f2 | tr -d '\r')
if [ -z "$APK" ]; then
    echo "Cathode is not installed. Run scripts/deploy.sh first." >&2
    exit 1
fi
adb shell "pkill -f stick.shell.ShellMain" || true
sleep 1
adb shell "CLASSPATH=$APK setsid app_process /system/bin io.github.imrkhn03.cathode.stick.shell.ShellMain $PACKAGE </dev/null >/dev/null 2>&1 &"
sleep 2
if adb shell "ps -A -o ARGS" | grep -q "stick.shell.ShellMain"; then
    echo "The privileged shell is running."
else
    echo "The shell did not start. Run without the redirects to see why:" >&2
    echo "  adb shell CLASSPATH=$APK app_process /system/bin io.github.imrkhn03.cathode.stick.shell.ShellMain $PACKAGE" >&2
    exit 1
fi
