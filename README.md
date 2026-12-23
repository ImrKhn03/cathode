<p align="center">
  <img src="docs/banner.svg" alt="Cathode" width="720">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 2.5">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-UI-4285F4?logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/licence-GPL%203.0-blue" alt="GPL 3.0">
</p>

**Cathode turns an Android phone into a TV box.** Plug the phone into a monitor or TV and it runs a full TV
launcher on the big screen while its own panel stays dark. Any other Android phone becomes its remote, over your
home Wi-Fi, paired once with a six-digit code.

The TV runs as its own screen on the monitor, the way Samsung DeX does, not a mirror of the phone. So it fills
the monitor at its own resolution and the phone's screen can stay off.

<p align="center">
  <img src="docs/screenshots/tv-home.jpg" alt="The TV's Home screen" width="860">
</p>

## Screenshots

### On the TV

| | |
|---|---|
| ![Home, with your apps and apps to add](docs/screenshots/tv-home-rows.jpg) | ![The Store](docs/screenshots/tv-store.jpg) |
| **Home**: TV apps only, with Play Store logos | **Store**: apps known to work well on a TV |
| ![An app's page in the Store](docs/screenshots/tv-store-app.jpg) | ![Live TV](docs/screenshots/tv-live.jpg) |
| **App page**: what it needs, and one button to get it | **Live TV**: channels from your M3U playlist |
| ![Search](docs/screenshots/tv-search.jpg) | ![Quick settings](docs/screenshots/tv-quick-panel.jpg) |
| **Search**: apps, films, files, channels and settings | **Quick settings**: hold Home on the remote |
| ![Settings](docs/screenshots/tv-settings.jpg) | ![Ambient mode](docs/screenshots/tv-ambient.jpg) |
| **Settings**: the whole phone, driven by the remote | **Ambient**: art and the time when the TV is idle |

<p align="center">
  <img src="docs/screenshots/tv-gemini.jpg" alt="Gemini open over the TV's Home screen" width="860">
</p>
<p align="center"><b>Gemini</b>: the phone's own assistant, over whatever is on</p>

### The remote

| | | | | |
|---|---|---|---|---|
| ![Buttons](docs/screenshots/remote-buttons.png) | ![Touchpad](docs/screenshots/remote-touchpad.png) | ![Playing](docs/screenshots/remote-playing.png) | ![Live TV](docs/screenshots/remote-live.png) | ![More](docs/screenshots/remote-more.png) |
| Buttons | Touchpad | Now playing | Channel pad | Everything else |

## Features

### The TV
- **A launcher made for a remote.** Home, Streaming, Live, Music, Games, All apps, Store, Search and Settings,
  with large focus states that read from across the room.
- **Home shows TV apps only**, banner tiles with their Play Store logos, a rotating hero, and apps worth adding.
  OK opens an app; holding OK lets you move it or hide it.
- **Store** of 20 apps tested on a TV, each marked for how it drives (remote arrows, touchpad cursor or a game
  controller). It installs through Google Play, or from the maker's own release for apps not on Play, and hides
  what is already installed. Google Play is one click away for anything else.
- **Search everything at once**: installed apps, films and shows (with a free TMDB key), files on the phone and
  on put.io, channels and settings pages. Say "search for…" and it opens with the words typed in.
- **Live TV** from any M3U playlist: channels by group, favourites, a number pad on the remote, channel up and
  down, and back to the last channel.
- **Its own video player** with subtitles, speed, resume where you left off, and the next episode.
- **put.io** as an app on the TV: browse folders and stream any video or song.
- **Quick settings** (hold Home), an **app switcher** (press Home twice), and on-screen volume.
- **Ambient mode** with public-domain paintings or your own photos, then standby after a while with nothing on.
- **Full settings** for the phone underneath: Wi-Fi, Bluetooth, display size and night light, sound output,
  apps, accounts, clock, accessibility and privacy, all reachable with the remote.
- **Quiet while it is a TV**: phone notifications stay off the screen, and the phone's own panel stays dark.
- **A Bluetooth mouse** paired with the phone moves a cursor on the TV. With the helper below it hovers, clicks,
  drags and scrolls as it does on a computer; right-click is Back and middle-click is Home.

### The remote app
- **Buttons, touchpad or swipe pad**, plus back, home, recent apps, volume and play.
- **The keyboard opens by itself** when the TV asks for text, and the phone's volume buttons turn the TV up and down.
- **Now playing** with artwork, seeking, speed, and controls on the lock screen while the app is closed.
- **Touch the TV's screen** from the phone when an app needs a tap, and see the TV's picture as you do it.
- **Send to TV** from any app's share menu: video links play, pages open.
- **Voice**: hold the mic and ask, or type. Questions the TV needs answered come up on the phone.
- **More**: party games, put.io, Live TV, sound, gamepad, routines and the sleep timer, camera and microphones,
  and what this phone shares with the TV.

### Assistant
- **Ask in plain words**: "play Heat", "turn it down", "what else is this actor in", "start movie night".
  Common commands work offline; anything else goes to Claude or an OpenAI-compatible model, with your own key.
- **"Hey Cathode"** on the TV's own microphones, off until you turn it on.
- **Agent mode** works through other apps' screens for multi-step requests, and asks you before anything it
  cannot undo.
- **Gemini on the TV**: the phone's own assistant, signed in to your Google account, opens over whatever is
  on from the top bar, the remote, or "Hey Gemini", and leaves when it has done what you asked. A video it
  sends to the phone's YouTube app opens on YouTube's TV page instead. It needs the helper below.
- **Second screen**: the cast, trivia, lyrics or the score of what is on, and questions answered without
  spoilers past where you are.

### Sound
- **Private listening**: the TV's sound in your phone's headphones while the room stays quiet.
- **Live subtitles** for anything playing, written on screen as it is said.
- **Karaoke**: sing into your phone through the TV's speakers, with the lyrics on screen in time with the music.
- **Night sound** keeps dialogue clear and evens out loud scenes.

### Together
- **Group pick**: everyone swipes through the same films on their own phone; the first one you all like plays.
- **Party queue**: guests add videos to a shared queue and vote to skip.
- **Quiz night**: questions on the TV, buzzers on the phones, scores kept.
- **Guests** get a remote from a QR code on the TV, limited to what a guest should do, until the pass expires.
- **Gamepad**: up to four phones become game controllers the TV sees as real ones.

### Home
- **Routines** on a schedule or on events, a **sleep timer** that fades the sound out, and a sunrise alarm.
- **Home Assistant** scenes, **MQTT**, and **WLED** bias lighting that follows the picture.
- **Doorbell pop-ups** with the camera picture, on top of whatever is playing.
- **Phone awareness**: pause for a call and show calendar reminders, opt-in on both the phone and the TV. A phone
  running the full TV app as its remote can also show chosen notifications.
- **Camera features**: pause after the room has been empty for a few minutes, wake when someone comes in, pause
  if someone dozes off, and hand gestures: hold a palm to play or pause, raise a hand, hold it still a moment
  and sweep right for the next track or left for the one before, cross your arms in an X to switch the
  empty-room pause, and optionally pinch to point.
  Pictures are read on the phone and dropped at once.
- **Desk mode** and **travel mode**, which spots hotel Wi-Fi sign-in pages and helps you through them.

### Web
- **A remote in any browser**, for guests without the app, served by the TV on your home network.
- **An admin page** on the same server, unlocked with a code shown on the TV, plus self-update and webhooks.
- **TV builds of apps.** Upload an app's Android TV version on the admin page and Cathode installs it, but only when it is signed by the same publisher as the copy the Play Store installed.

## Privacy and security
- Remotes pair with a six-digit code using EC J-PAKE, then every message is encrypted with AES-GCM.
  Guests get fewer rights than the owner, and every command is checked on the TV.
- Keys for Anthropic, OpenAI, TMDB and put.io are sealed with the Android Keystore and sent only to their own service.
- The camera and microphones share one master switch, are off by default, and show a mark on the TV while in use.
- Nothing is sent to any Cathode server; there is none.

## Getting started

**New here? Follow the [step-by-step setup guide](docs/SETUP.md)**: resetting the TV phone, installing, pairing a
remote, and every optional extra. The short version for developers is below.

Setting it up with an AI agent such as Claude Code or Codex? Point it at [AGENTS.md](AGENTS.md).

### What you need
- A phone for the TV: Android 8.0 or newer, ideally with USB-C video out (DisplayPort alt mode) and a USB-C to
  HDMI adapter. The TV features were designed around a Samsung Galaxy S20 FE.
- Any Android 8.0+ phone as the remote.
- To build: JDK 17 or newer and the Android SDK (compileSdk 37).

### Build

```bash
./gradlew test
./gradlew :app:assembleDebug :remote-app:assembleDebug
```

### Set up the TV phone
The phone must have no accounts on it, so Cathode can become its device owner (you can add accounts back after).

```bash
scripts/deploy.sh       # build, install and start
scripts/provision.sh    # make Cathode the device owner
scripts/shell.sh        # optional: helper for the gamepad, display modes, sound capture and Gemini
scripts/phase0.sh       # optional: report what this phone and monitor allow
```

Plug the phone into the monitor. The TV launcher appears on it and the phone's screen goes dark.

### Pair a remote
Install **Cathode Remote** (`cathode-remote-….apk` from the releases page) on another phone and pick the TV. It
finds the TV on your Wi-Fi by itself; type the code the TV shows.

### Optional keys
Under **Settings → Voice and assistant** on the TV:
- **TMDB key** (free, from themoviedb.org) for film and show search, the second screen and where to watch.
- **Anthropic or OpenAI key** for the assistant. An OpenAI-compatible server works too.

Under **Settings → put.io**, link your put.io account with a code.

## Project layout

| Module | What it holds |
|---|---|
| `app` | The TV app (it can also act as a remote) |
| `remote-app` | The remote on its own: small, and installs straight from a browser |
| `tv-launcher` | Everything on the big screen |
| `remote-ui` | The remote app's screens |
| `stick-services` | The TV's engine: display, input, media, power, camera, sound and the privileged shell |
| `core-protocol`, `core-pairing` | Messages between remote and TV, pairing and encryption |
| `remote-client`, `stick-core` | Remote and TV logic that runs on plain JVM and is unit tested |
| `voice`, `library`, `automation`, `smarthome`, `social`, `adapters`, `putio`, `vision`, `web` | Features, kept free of Android where possible |
| `cli` | A command-line remote, used for testing |

## Status
Every feature is built, with 1,522 unit tests passing and Android lint clean. It has been tested end to end on
the Android emulator, and it runs on a Galaxy S20 FE plugged into a 1440p monitor as a true second screen, where
the gestures and the volume boost are still being tuned. Still to confirm on real hardware: wake word range, the
crossed-arms gesture, DeX as a picture route, and night sound on Samsung's audio path.

## Support
Cathode is free and open source. If it is useful to you, you can
[sponsor its development](https://github.com/sponsors/ImrKhn03).

## Licence
GNU GPL version 3. See [LICENSE](LICENSE), and [NOTICE.md](NOTICE.md) for the exception that covers Google's
libraries and the terms for the Cathode name and logo. Versions 0.1.0 to 0.1.2 were released under Apache 2.0
and stay under it.
