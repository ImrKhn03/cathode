# Setting up Cathode

You do this once. It takes about 20 minutes, most of it resetting the TV phone.

You will need:

- **The TV phone**: Android 8.0 or newer with video out over USB-C (DisplayPort alt mode). The Galaxy S20 FE has it;
  many cheaper phones do not, so check before buying an adapter.
- **A USB-C to HDMI adapter**, ideally one with a USB-C charging port so the phone charges while it plays.
- **A monitor or TV** with HDMI, on the same Wi-Fi as everything else.
- **A remote phone**: any Android 8.0 or newer phone.
- **A computer** (Mac, Windows or Linux) and a USB cable, for the one-time setup of the TV phone.

## 1. Get the files

On the computer:

1. From the [latest release](https://github.com/ImrKhn03/cathode/releases/latest), download **`cathode-tv-….apk`**
   to the computer. It goes on the TV phone. (The other file, `cathode-remote-….apk`, is for remote phones, in
   step 6.)
2. Install Android's [platform tools](https://developer.android.com/tools/releases/platform-tools), which give
   you `adb`. On a Mac with Homebrew: `brew install android-platform-tools`.
3. Optional but easiest: get the scripts with `git clone https://github.com/ImrKhn03/cathode.git`, or
   **Code → Download ZIP** on the repository page. Every script step below also lists the plain `adb` commands,
   for Windows or if you would rather not use the scripts.

## 2. Prepare the TV phone

Cathode becomes the phone's *device owner*, which lets it start by itself, keep the phone's own screen dark, and
be driven entirely by remotes. Android only allows that on a phone with **no accounts** on it.

1. **Factory reset the phone** (Settings → General management → Reset → Factory data reset on Samsung). This is
   the reliable way to clear every account, including the Samsung account and Secure Folder.
2. Go through the setup screens but **skip every sign-in**: no Google account, no Samsung account. Connect to your
   Wi-Fi when asked.
3. Turn on developer options: **Settings → About phone → Software information**, tap **Build number** seven times.
4. Turn on **Settings → Developer options → USB debugging**.
5. Plug the phone into the computer and accept the **Allow USB debugging?** prompt on the phone. Check that the
   computer sees it:

   ```bash
   adb devices
   ```

   The phone should be listed as `device`.

Accounts are only a problem *while* Cathode is made device owner. Afterwards you can sign in to Google for the
Play Store from the TV: **Settings → Accounts → Add a Google account**.

## 3. Install and make Cathode the device owner

With the scripts:

```bash
adb install cathode-tv-0.1.5.apk
scripts/provision.sh
```

Or the same thing by hand:

```bash
adb install cathode-tv-0.1.5.apk
adb shell dpm set-device-owner io.github.imrkhn03.cathode/.AdminReceiver
adb shell pm grant io.github.imrkhn03.cathode android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.imrkhn03.cathode android.permission.CHANGE_CONFIGURATION
adb shell appops set io.github.imrkhn03.cathode GET_USAGE_STATS allow
adb shell cmd notification allow_listener io.github.imrkhn03.cathode/io.github.imrkhn03.cathode.stick.media.CathodeNotificationListener
adb shell settings put global hidden_api_policy 1
adb shell am start -n io.github.imrkhn03.cathode/.EntryActivity
```

On a Samsung phone, also stop DeX starting by itself, or its welcome screen covers the TV each time the monitor
is plugged in (`scripts/provision.sh` does this for you):

```bash
adb shell content call --uri content://com.sec.android.desktopmode.uiservice.SettingsProvider/settings --method setSettings --extra key:s:hdmi_auto_enter --extra val:s:false
```

If `set-device-owner` fails with a message about accounts or users, something is still signed in. Factory reset
again and skip every sign-in.

## 4. Optional: start the helper

A small helper running with the shell's rights unlocks the **gamepad**, **display modes**, **sound capture**
without questions on screen, and **Gemini on the TV**. Everything else works without it.

```bash
scripts/shell.sh
```

The helper stops when the phone restarts. Run the script again after a restart if you use those features, and
after updating Cathode.

With the helper running, a sparkle button appears in the TV's top bar and on the remote. It opens the phone's
own assistant, Gemini on most phones, over whatever is on. Gemini uses the Google account on the phone, asks
you to accept its terms the first time, and listens through the TV phone's microphone. It leaves a few seconds
after it has changed what the TV shows or plays, and after half a minute when it only answered. With the wake
word switched on, "Hey Gemini" opens it too.

A Bluetooth mouse paired under Settings → Bluetooth moves a cursor on the TV. With the helper running its
movement, left button and wheel reach apps as real mouse events; without it they are imitated with finger
strokes, which is coarser. Right-click is Back and middle-click is Home either way.

While the helper runs and YouTube is set to its TV page (Settings → Playback), a video or search that Gemini or
any other app sends to the phone's YouTube app is stopped and opened on the TV page instead. For this the helper
watches which app screens start, the way `adb shell am monitor` does, and lets everything else through.

## 5. Plug it in

1. Connect the phone to the monitor with the adapter, and plug the charger into the adapter.
2. The TV launcher appears on the monitor and the phone's own screen goes dark. The first time, the TV may ask
   you to confirm a few things on screen.
3. If the picture does not fill the monitor, open **Settings → Display → Picture route** on the TV:
   - **Automatic**: a second screen when the phone allows it, mirroring when it does not.
   - **Second screen**: the monitor at its own resolution, phone screen dark.
   - **Samsung DeX**: start DeX on the phone first.
   - **Mirror**: works with every app, but keeps the phone screen on.

From now on the phone starts as a TV by itself whenever it is plugged into a screen, including after a restart.
You can unplug it from the computer.

## 6. Pair the remote

On the remote phone:

1. Open the [latest release](https://github.com/ImrKhn03/cathode/releases/latest) in the phone's browser and
   download **`cathode-remote-….apk`**. Open it to install; Android may ask you to allow installs from your browser.
2. Open **Cathode Remote**.
3. The TV appears under **On this Wi-Fi**. Tap it. If it does not, type the TV's address under
   **Add by address**; the TV shows it under **Settings → Network**.
4. The TV shows a six-digit code. Type it on the phone.

Use the remote app on remote phones, not the TV app. Google Play Protect refuses to install the TV app from a
browser ("This app can request access to sensitive data"), because the TV app holds the powers a TV box needs to
press keys for you. The remote app has none of them. The TV app installs over `adb`, as in step 3.

That phone is now the TV's owner remote. Pair more phones the same way; give visitors a **guest code** instead from
**Settings → Remotes and guests** on the TV, which opens a remote in their browser for 12 hours, with no app.

## 7. Optional extras

All of these are off until you turn them on.

| What | Where |
|---|---|
| Film and show search, the second screen | A free TMDB key from themoviedb.org → TV: **Settings → Voice and assistant → Films and shows** |
| The assistant | An Anthropic or OpenAI key → TV: **Settings → Voice and assistant** |
| "Hey Cathode" wake word | TV: **Settings → Voice and assistant**, or remote: **More → Camera and microphones** |
| Live TV | Your provider's M3U playlist address → TV: **Settings → Live TV** |
| put.io | TV: **Settings → put.io → Link with a code** |
| Camera features | TV: **Settings → Camera and microphones** |
| Calls and calendar reminders on the TV | Remote: **More → This phone** |
| Lock-screen controls | Remote: **More → This phone → Stay connected when the app is closed** |

### Home Assistant, MQTT and WLED

These are set on the TV's **admin page**. Its address is under **Settings → Remotes and guests → On the web** on
the TV (`http://<tv-address>:47127/admin`). Open it on a computer on the same Wi-Fi and type the code the TV shows.
Then, under **Features**, choose the feature `home`, the action `settings.set`, and send the settings as JSON, for
example:

```json
{
  "homeAssistant": { "url": "http://homeassistant.local:8123", "token": "YOUR-LONG-LIVED-TOKEN" },
  "bias": { "on": true, "host": "192.168.1.50", "layout": { "top": 40, "right": 22, "bottom": 40, "left": 22 } }
}
```

`mqtt` takes `brokerUrl`, `username`, `password` and `discovery`. Tokens and passwords are stored sealed on the
phone and never shown again.

## Keeping it up to date

Open the admin page's **Update** tab. It checks this repository's releases, and installs a new version only when it
is signed by the same key as the one installed.

## Handing the phone back

On the TV, **Settings → System → Ownership → Hand this phone back** (press it twice). Cathode stops being the device
owner and the phone works as a normal phone again; you can then uninstall Cathode.

## When something is wrong

| Problem | What to do |
|---|---|
| `set-device-owner` says there are accounts or users | Factory reset and skip every sign-in during setup |
| Nothing on the monitor | Check the phone supports video out over USB-C, and try **Settings → Display → Picture route → Mirror** |
| "Welcome to Samsung DeX" on the monitor instead of the TV | Run the DeX command from step 3 (or `scripts/provision.sh` again), then press Back on the phone once |
| The TV goes dark and a key on the remote does not bring it back | Update to 0.1.2 or newer: from then on any key wakes it |
| The remote cannot find the TV | Both must be on the same Wi-Fi; type the TV's address under **Add by address** |
| Gamepad, display modes or sound capture say the helper is not running | Run `scripts/shell.sh` again; it stops on every restart |
| The Gemini button is missing | Run `scripts/shell.sh` again. The phone also needs an assistant set under Android's default apps |
| "App blocked to protect your device" on a remote phone | Install `cathode-remote-….apk` there, not the TV app |
| Want to know what this phone and monitor can do | Plug the monitor in and run `scripts/phase0.sh` |
