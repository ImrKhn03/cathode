# Notes for AI agents

This file is for coding agents such as Claude Code and Codex. It covers the two things people ask an agent to do
with this repository: set up their phones, and change the code. The guide written for people is
[docs/SETUP.md](docs/SETUP.md); when the two disagree, that guide and the scripts are right.

## What Cathode is

Two Android apps that talk over the home Wi-Fi. There is no server and no account.

| App | Package | Goes on | Installed with |
|---|---|---|---|
| Cathode (the TV) | `io.github.imrkhn03.cathode` | the phone plugged into the monitor | `adb`, from a computer |
| Cathode Remote | `io.github.imrkhn03.cathode.remote` | any other Android phone | the phone's browser, or `adb` |

The TV app becomes the phone's **device owner**. That is what lets it start by itself and keep the phone's own
screen dark, and it is why setup needs a phone with no accounts on it.

## Setting up someone's phones

### Rules

1. **Never erase anything yourself.** The TV phone has to be factory reset, and the person does that by hand on
   the phone. Do not run `adb reboot recovery`, `wipe`, `am broadcast` resets, or anything else that erases data.
   Before they reset, check they know it deletes everything on that phone and that they have what they need off it.
2. **Confirm which phone is which.** Run `adb devices -l` and read the model back to the person before any command
   that changes a phone. With more than one device attached, set `ANDROID_SERIAL=<serial>` for the session; the
   scripts use plain `adb` and follow it.
3. **Only make Cathode the device owner on the phone the person chose as the TV,** after they have said yes to it.
   Never on their daily phone.
4. **Get the apps only from this repository's releases,** and check each file against its `.sha256` before
   installing. Do not fetch APKs from mirrors.
5. **The TV app goes on the TV phone only.** A remote phone gets `cathode-remote-….apk`.
6. **Leave secrets to the person.** They type API keys, tokens and pairing codes themselves. Do not ask for them
   in chat or pass them on a command line.
7. **Ask before turning on wireless debugging.** It lets any computer the phone already trusts reach it over
   Wi-Fi until the phone restarts.

### What the TV phone needs

- Android 8.0 or newer.
- Video out over USB-C (DisplayPort Alt Mode). That needs a USB 3.1 or newer port; a phone whose USB-C port is
  USB 2.0 cannot send picture or sound to a monitor with any adapter. This cannot be read reliably over `adb`.
  Ask for the exact model and check its specification, or have the person plug it into a monitor and see whether
  a picture appears.
- A USB-C to HDMI adapter, ideally with a charging port.

Cathode has been tested on one phone so far, a Galaxy S20 FE on Android 13. Say so when the person has another.

### Steps

Each step says who does it.

**1. Person: prepare the TV phone.** Factory reset it, skip every sign-in during the setup screens, join the
Wi-Fi, turn on Developer options and USB debugging, plug it into the computer and accept the prompt on the phone.
The exact taps are in [docs/SETUP.md](docs/SETUP.md), step 2.

**2. Agent: check the phone is ready.**

```bash
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
adb shell dumpsys account | grep "Accounts:"
adb shell pm list users
adb shell dpm list-owners
```

Go on only when the device shows as `device`, the SDK level is 26 or higher, every `Accounts:` line says `0`,
there is one user, and no owner is listed other than Cathode. If accounts remain, the person resets again; do
not try to remove accounts for them.

**3. Agent: download and check the apps.** With the GitHub CLI:

```bash
gh release download --repo ImrKhn03/cathode --pattern 'cathode-*' --dir cathode-release
cd cathode-release
shasum -a 256 -c cathode-tv-*.apk.sha256 cathode-remote-*.apk.sha256
```

On Linux use `sha256sum -c`. Without `gh`, download the four files from
`https://github.com/ImrKhn03/cathode/releases/latest`. Stop if a check fails.

**4. Agent: install and provision the TV phone.**

```bash
adb install cathode-tv-*.apk
```

From a clone of this repository:

```bash
scripts/provision.sh
```

The script makes Cathode the device owner, grants the permissions it needs, switches off Samsung DeX's
auto-start, and starts the app. The same commands by hand, for Windows, are in [docs/SETUP.md](docs/SETUP.md),
step 3. Do not use `scripts/deploy.sh` here: it builds a debug app from source, which is signed with a different
key and cannot be updated by a release.

**5. Agent: verify.**

```bash
adb shell dpm list-owners
adb shell pidof io.github.imrkhn03.cathode
```

The first must name `io.github.imrkhn03.cathode`; the second must print a process id. The phone should show
"Plug this phone into a screen".

**6. Agent, optional: start the helper.** It unlocks the gamepad, display modes, sound capture and the phone's
own assistant on the TV.

```bash
scripts/shell.sh
```

It stops whenever the phone restarts, and when `adb tcpip` restarts `adb` on the phone, so run it again after
either. Run it again after updating Cathode too: a helper left running keeps the old code.

**7. Person: plug the phone into the monitor,** with the charger in the adapter. The TV appears on the monitor
and the phone's screen goes dark.

The adapter takes the phone's only port, so USB `adb` is gone from this point. If the person wants you to keep
checking the phone while it is on the monitor, ask, then before they unplug it:

```bash
adb shell ip -f inet addr show wlan0
adb tcpip 5555
adb connect <phone-address>:5555
scripts/shell.sh
```

With that connection, `scripts/phase0.sh` prints what this phone and monitor allow.

**8. Person: pair the remote.** They install `cathode-remote-….apk` on the other phone, open Cathode Remote,
pick the TV and type the six-digit code the TV shows. If that phone is attached to the computer you can install
it with `adb -s <serial> install cathode-remote-*.apk`; the pairing code is still theirs to type.

### Undoing it

The person does this on the TV: **Settings → System → Ownership → Hand this phone back**, pressed twice. Cathode
stops being the device owner and can then be uninstalled. There is no `adb` command that removes a device owner
from a release build.

### When something goes wrong

The table at the end of [docs/SETUP.md](docs/SETUP.md) covers the known cases. The common ones:

| What you see | Cause |
|---|---|
| `set-device-owner` fails, naming accounts or users | An account is still on the phone. The person resets again and skips every sign-in. |
| "App blocked to protect your device" on a phone | The TV app was opened from a browser. Use `adb` for the TV app and the remote app for remote phones. |
| "Welcome to Samsung DeX" on the monitor | Run `scripts/provision.sh` again, then press Back on the phone once. |
| Nothing on the monitor | The phone may have no video out. On the TV try **Settings → Display → Picture route → Mirror**. |
| The remote cannot find the TV | Both must be on the same Wi-Fi. The TV's address is under **Settings → Network**. |

## Working on the code

- **Build and test:** JDK 17 or newer and the Android SDK (compileSdk 37).

  ```bash
  ./gradlew test
  ./gradlew lint
  ./gradlew :app:assembleDebug :remote-app:assembleDebug
  ```

- **Where things live:** the module table is under "Project layout" in the [README](README.md). Logic sits in
  plain JVM modules (`core-protocol`, `core-pairing`, `stick-core`, `remote-client`, `adapters`, `voice`,
  `vision`, `automation` and others) and is unit tested there. Android code in `stick-services`, `tv-launcher`
  and `remote-ui` stays thin.
- **Changing behaviour:** write a test that fails first, in the module that owns the rule.
- **Testing on a device:** `scripts/deploy.sh` installs a debug build. Use an emulator or a spare phone, never a
  phone that runs a release build someone depends on.
- **Secrets:** none belong in the repository. Release signing reads its key from outside it.
- **Releases** are cut by the maintainer with `scripts/release.sh`. Do not tag, publish or change version numbers
  unless asked.
- **Licence:** GPL-3.0, with the notices in [NOTICE.md](NOTICE.md). New dependencies must be compatible with it.
