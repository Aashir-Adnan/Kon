<p align="center">
  <img src="docs/readme/hero.svg" alt="Kön: Your phone, as a sound deck." width="100%">
</p>

<p align="center">
  <a href="https://github.com/Aashir-Adnan/Kon/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Aashir-Adnan/Kon?color=1DB7A6&label=release"></a>
  <a href="https://github.com/Aashir-Adnan/Kon/actions/workflows/android-release.yml"><img alt="android-release" src="https://github.com/Aashir-Adnan/Kon/actions/workflows/android-release.yml/badge.svg"></a>
  <a href="https://github.com/Aashir-Adnan/Kon/actions/workflows/desktop-release.yml"><img alt="desktop-release" src="https://github.com/Aashir-Adnan/Kon/actions/workflows/desktop-release.yml/badge.svg"></a>
  <br>
  <img alt="Android" src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Windows" src="https://img.shields.io/badge/Windows-target-0078D4?logo=windows&logoColor=white">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-AppImage-FCC624?logo=linux&logoColor=black">
</p>

**Kön** turns your phone into a desk companion for your Windows PC. Each page is its own little scene you swipe between: a pad deck for the [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) soundboard, a now-playing page with PC volume, a Claude Code monitor, an app launcher, League of Legends queue alerts, an always-on clock, and a settings "garage". Install the phone app and the desktop companion, scan one QR code to pair, and the phone reconnects by itself over Wi-Fi (same network) or Bluetooth. The phone app is landscape only.

> Kön is an independent companion project. It is **not affiliated with or endorsed by** Sound Deck Studio or its author.

## Get it

Always the newest build: **[Releases → latest](https://github.com/Aashir-Adnan/Kon/releases/latest)**. Pick the file for your device from the *Assets* list there.

| You have | Download from the latest release |
|---|---|
| Android phone (8 or newer) | the `.apk` file |
| Windows PC (the target) | `Kon_<version>_x64-setup.exe` (installer); an `.msi` is also attached |
| Linux PC | the `.AppImage` (no Sound Deck Studio or Windows media controls on Linux, so mainly for development) |

There is no Mac build. On Android you may need to allow installing from your browser once (the system will ask).

**Windows install notes:** the installer puts Kön in *Program Files* by default (you can pick another folder on the install page), so it may ask for admin approval, also when it updates. If you installed an earlier version for your user only, uninstall it first so you don't end up with two copies. The program is `Kon.exe`.

## Pair in 3 steps

<p align="center">
  <img src="docs/readme/how-it-works.svg" alt="Scan the QR code, Bluetooth links up, press a pad, the sound plays on your PC." width="100%">
</p>

1. **Start Sound Deck Studio** and turn on *External control* in its settings, then open Kön on the PC. A first-run guide walks you through it.
2. **Scan the QR** shown by Kön on the PC with the Kön phone app (one time).
3. **Press a pad.** The phone connects (Wi-Fi first, Bluetooth as the fallback) and the sound plays on the PC. Sound Deck Studio is optional: every other page works without it.

## Screenshots

Phone (real device): the soundboard, now playing, the garage settings page, and the live connection checklist.

<p align="center">
  <img src="docs/readme/phone-deck.png" alt="Phone: soundboard page with pads" width="150">
  <img src="docs/readme/phone-media.png" alt="Phone: now playing page" width="150">
  <img src="docs/readme/phone-garage.png" alt="Phone: garage settings page" width="150">
  <img src="docs/readme/phone-checklist.png" alt="Phone: connection checklist" width="150">
</p>

Desktop: first-run guide, pairing with the connection checklist, and waiting for the phone.

<p align="center">
  <img src="docs/readme/desktop-guide.png" alt="Desktop: first-run guide" width="190">
  <img src="docs/readme/desktop-pair.png" alt="Desktop: pairing QR with checklist" width="190">
  <img src="docs/readme/desktop-home.png" alt="Desktop: connection checklist, waiting for a phone" width="190">
</p>

<sub>These screenshots are from earlier builds. Since then every page got its own scene, the phone went landscape-only, and the pages below were added, so details differ in the current release.</sub>

## What works today

Swipe between pages on the phone:

| | |
|---|---|
| <img src="docs/readme/icons/soundboard.svg" width="22" alt=""> | **Soundboard.** Your Sound Deck Studio boards as tabs, each sound a pad. |
| <img src="docs/readme/icons/volume.svg" width="22" alt=""> | **Now playing.** Song, cover, previous / play / next and PC volume, read through Windows media controls (so it follows Spotify or anything else that reports there). The backlight follows the cover colour. Volume here is the PC volume. |
| <img src="docs/readme/icons/lock.svg" width="22" alt=""> | **Garage.** Connection info, pairing, guide, forgetting a phone, a page board to switch pages on or off, and a diagnostics screen. |
| <img src="docs/readme/icons/pair.svg" width="22" alt=""> | **One-scan pairing.** A single QR code, once; every connection is authenticated with a shared secret that never crosses the wire. |
| <img src="docs/readme/icons/bluetooth.svg" width="22" alt=""> | **Wi-Fi and Bluetooth links.** Wi-Fi works on the same local network and is encrypted (AES-256-GCM); Bluetooth is the fallback. A chip shows which one is live, with a live connection checklist (tap a step to see what it means). |
| <img src="docs/readme/icons/download.svg" width="22" alt=""> | **Auto-updates** on both apps, as a non-blocking pop-up. |

More pages:

- **Claude Code monitor:** see what Claude Code is doing on the PC, with notifications. Prompts and file contents never go to the phone.
- **Launcher:** Discord, your browser of choice and Spotify in one tap, with the real app icons from your PC, an Edit tile to change the list, and joining a Spotify Jam from an invite link. The phone sends only ids, never paths or commands.
- **Clock:** an always-on analog clock face with the day and date.
- **League of Legends:** shows the queue state (lobby, queue, champion select, in game). In the lobby it offers Find match; on a match found it offers Accept and Decline. Each happens only when you tap it. Every state uses the same ring popup, with a queue timer. In champion select (draft and ARAM) the phone shows champion portraits from your own client: ban, pick and lock in, ARAM bench swaps and rerolls, and swaps with teammates, each only on a tap. These use the League client's unofficial local API and are **not yet confirmed on a real client**. Accept is confirmed working on a real client. **Not yet confirmed:** Find match from the lobby, and "Client is sleeping" while League is open. If you still see either, send the desktop log (*Open log folder*, lines starting `league:`).

## In development

Not released yet, no dates promised:

- Instant clip button using OBS's replay buffer

**Limits, stated plainly**
- Windows is the target. USB is **not working yet** (Wi-Fi and Bluetooth are the links). Wi-Fi only works on your local network, never over the internet.
- Spotify Jams can only be *joined* through an invite link: Spotify offers no way to create, name, start or stop a Jam from outside.
- Valorant match alerts are not supported. League's Find match, Accept, Decline and every champion-select action (hover, ban, pick, lock in, bench swap, reroll, trades) will only ever happen when you tap them, never automatically.

## How it works

The desktop companion sits next to Sound Deck Studio and talks to it through its documented External control API on `127.0.0.1`. The phone talks to the companion over a small framed-JSON protocol on Wi-Fi (encrypted) or Bluetooth. Pad presses go phone → companion → Sound Deck Studio, and playback state comes back the same way. The now-playing page uses a separate `media` module on the PC, which reads and controls Windows media sessions and the system volume. Details: [docs/protocol.md](docs/protocol.md).

## Updates

Both apps check this repository's GitHub Releases at start and every few hours. A newer version shows a dismissible "Update available" banner; it never blocks you. Android downloads the APK and hands it to the system installer (you confirm). The desktop app uses a signed updater.

## Requirements

- The Kön desktop app on your **Windows** PC
- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) with External control enabled, for the soundboard page
- An **Android 8+** phone, on the same Wi-Fi network as the PC or with Bluetooth
- Sound Deck Studio only for the soundboard page

## Troubleshooting

- **What the PC needs:** Sound Deck Studio running with *Settings ▸ External control* on, for the soundboard page. Kön finds it through the `external-control.json` file Studio writes in `%APPDATA%\sounddeck-studio` and talks to it on `127.0.0.1` at the port given there. For the media page, a player that shows in Windows' media overlay (Spotify, a browser tab playing…); with nothing playing, play/next have nothing to control. The desktop app shows the status of both on its home screen.
- **Pads don't appear / "Sound Deck Studio not running":** start it and make sure *External control* is on in its settings.
- **A pad or media button does nothing:** the phone now says why in a short notice ("Sound Deck Studio is not running", "External control is off", "Nothing is playing on the PC", "The PC did not answer"). On the PC, the phone's row shows the last command and how it ended, and the log (*Open log folder*) has one line per command: `command sounddeck sound.press: ok` or `...: unavailable`. If the phone sent something but the PC log has no `command` line for it, the command never reached the PC: send that log file along with a bug report.
- **Phone won't connect:** the phone chip says whether it is on Wi-Fi or Bluetooth, or "Link lost, reconnecting". For Wi-Fi both devices must be on the same network (Windows may ask to allow Kön through the firewall). For Bluetooth check it is on for both devices. The garage's diagnostics screen lists what each link tried. Make sure the phone is paired with this PC in Kön. Use *Forget* on the desktop and pair again if needed.
- **Update fails to install on Android:** allow "install unknown apps" for the app that downloaded it, then retry.

## Development

```
android/   Kotlin + Jetpack Compose app        → android/README.md
desktop/   Tauri v2 + Rust companion           → desktop/README.md
docs/      wire protocol shared by both
design/    logo, icons, colour tokens, previews
```

- **Clone:** `git clone https://github.com/Aashir-Adnan/Kon.git`
- **Android:** JDK 17 + Android SDK, then `cd android && ./gradlew assembleDebug`. See [android/README.md](android/README.md).
- **Desktop:** Rust + Tauri v2 deps, then `cd desktop && cargo test --workspace`. See [desktop/README.md](desktop/README.md).
- **Mock mode** (no Sound Deck Studio needed, e.g. on Linux): `cd desktop && cargo run -p companion-core --bin companiond -- --mock --dev-tcp 41800`, then use *Developer connect* in the Android app.
- Releases: push a tag `v*`; the two release workflows build and publish the assets.

## Credits & third-party

- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) is a separate project by its author, licensed GPLv3. Kön only talks to it through its public External control API and ships none of its code.
- The settings icon is [Feather](https://github.com/feathericons/feather) (MIT, © Cole Bemis); see [design/icons/THIRD_PARTY.md](design/icons/THIRD_PARTY.md). All other icons and the logo are drawn for Kön.
