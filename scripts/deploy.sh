#!/usr/bin/env bash
# Builds the app, installs it on the phone connected over adb, and starts it. Needs JDK 17 or newer.
set -euo pipefail
cd "$(dirname "$0")/.."

PACKAGE=io.github.imrkhn03.cathode

./gradlew :app:assembleDebug
adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n "$PACKAGE/.EntryActivity"
