#!/usr/bin/env bash
# Turns the phone connected over adb into a Cathode stick: Cathode becomes Device Owner, so it starts by
# itself, has no lock screen, can switch the picture off, and is driven entirely by paired remotes.
#
# Android only allows this on a phone with no accounts. Remove every account under Settings > Accounts
# first (they can be added back afterwards). Undo it later from the TV: Settings > This TV > Hand this
# phone back.
set -euo pipefail

PACKAGE=io.github.imrkhn03.cathode

adb wait-for-device

if ! adb shell pm path "$PACKAGE" | grep -q package:; then
    echo "Cathode is not installed on this phone. Run scripts/deploy.sh first." >&2
    exit 1
fi

if ! adb shell dpm list-owners 2>/dev/null | grep -q "$PACKAGE"; then
    if ! adb shell dpm set-device-owner "$PACKAGE/.AdminReceiver"; then
        echo >&2
        echo "Android refused. The usual cause is an account still on the phone:" >&2
        echo "remove every account under Settings > Accounts and run this again." >&2
        exit 1
    fi
fi

adb shell pm grant "$PACKAGE" android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant "$PACKAGE" android.permission.CHANGE_CONFIGURATION
adb shell appops set "$PACKAGE" GET_USAGE_STATS allow
adb shell cmd notification allow_listener "$PACKAGE/$PACKAGE.stick.media.CathodeNotificationListener"
adb shell settings put global hidden_api_policy 1

# Samsung phones start DeX, or its welcome screen, over the TV every time a monitor is plugged in.
DEX_UI=com.sec.android.desktopmode.uiservice
if adb shell pm path "$DEX_UI" | grep -q package:; then
    adb shell content call --uri "content://$DEX_UI.SettingsProvider/settings" --method setSettings \
        --extra key:s:hdmi_auto_enter --extra val:s:false >/dev/null
fi

adb shell am force-stop "$PACKAGE"
adb shell am start -n "$PACKAGE/.EntryActivity"

echo "Done. Plug the phone into the monitor, then run scripts/phase0.sh to see what it can do."
