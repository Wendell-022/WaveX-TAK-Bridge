# WaveX TAK Bridge

An Android app that links a **Baofeng UV-32 running [WaveX](https://github.com/uv32-wavex/wavex-uv32) firmware** to **ATAK** over Bluetooth, and gives you full control of the radio from your phone.

- **RF ⇄ ATAK:** texts and GPS positions heard on the radio show up in ATAK as map markers and All Chat Rooms messages. Your position and messages go out over RF.
- **Radio control, like the WaveX Link page:** keypad remote, S-meter with peak and a last-minute signal graph, tuning and favourites, the radio's channel list, chat, a command console, and firmware updates over Bluetooth.
- **No ATAK plugin needed:** the app feeds ATAK standard Cursor-on-Target over UDP, so it works with any ATAK version (tested with ATAK-CIV 5.8).

> **Unofficial.** This is an independent companion app. It is not made by or affiliated with the WaveX project, Baofeng, or the TAK Product Center. WaveX is free, open-source firmware by its own authors: get it, and its web flasher, from their repository.

**Download:** [latest APK](../../releases/latest/download/WaveX-TAK-Bridge.apk) (Android 8 or later, sideloaded).

## Screenshots

<p align="center">
  <img src="docs/screenshots/menu-status.jpg" width="30%" alt="Menu and status page">
  <img src="docs/screenshots/remote.jpg" width="30%" alt="Remote page with the S-meter">
  <img src="docs/screenshots/tune.jpg" width="30%" alt="Tune page with favourites">
</p>
<p align="center"><sub>Menu and status · Remote with the S-meter · Tune and favourites</sub></p>

## Build

**Option A: GitHub, no tools on your PC.** Push this folder to a GitHub repository; private is fine. The included workflow (`.github/workflows/build.yml`) builds a debug APK on every push. Open the repo's **Actions** tab, open the latest run, and download **wavex-tak-bridge-debug** from Artifacts.

**Option B: Android Studio.** Open the folder, let Gradle sync, then Build → Build APK(s). Or plug in the phone and press Run.

To install on the phone, allow "Install unknown apps" for your file manager or browser, then open the APK.

## Tests

`./gradlew testDebugUnitTest` runs 23 unit tests in `app/src/test`. The GitHub workflow runs them before building the APK. They cover:
- the on-air text formats;
- the radio's status line, including a real one captured from the Link console;
- Bluetooth pieces joined into lines, using the exact split seen from the radio;
- the one-at-a-time send queue;
- the CoT XML that ATAK gets, checked with an XML parser and sent over real UDP.

They can't cover the Bluetooth connection itself or ATAK drawing the markers: those need the phone and the radio.

## First run

1. On the radio, go to Settings → Bluetooth and set it to **On**. Close the WaveX Link page on any PC, because only one connection is allowed at a time.
2. Open **WaveX TAK Bridge** and enter your callsign. The radio name defaults to `walkie-talkie`.
3. Tap **Start** and allow the Bluetooth, location and notification permissions. The status line shows `Connected · fw 9.0`.
4. ATAK must be listening on **UDP 4242** on the phone. Many ATAK builds have this input by default. If markers don't appear, add it as an input in ATAK's network connection settings (0.0.0.0, port 4242, UDP).
5. Keep every radio in the group on the **same simplex frequency**. Texts go out on whatever frequency the radio is on.

## What goes over the air (50 characters max, plain text)

| Sent by | Example | Shows in ATAK as |
|---|---|---|
| this app, position | `N0CALL@+010.12345,-020.12345` | marker **N0CALL (RF)** |
| plain WaveX radio, "where I am" | `@+010.12345,-020.12345` | marker **WaveX radio (RF)**; all such radios share one marker |
| this app, message | `N0CALL: on my way` | GeoChat from **N0CALL (RF)** |
| anything else | `hello` | GeoChat from **WaveX RF** |

WaveX radios without the app show the app's texts as plain text. Only a bare `@…` position gets WaveX's distance-and-bearing display.

## Mesh sharing

With **Also share RF users with the whole mesh** ticked, markers also go to the SA multicast address (239.2.3.1:6969) and chat goes to 224.10.10.1:17012. Every EUD on OpenMANET then sees the radio-only users. If more than one phone runs the bridge, they make the same marker IDs and chat message IDs, so ATAK shows each item once.

## Limits and rules

- One text at a time. The app queues up to 5 and drops the oldest beacon first.
- Positions use the phone's GPS when it has a fix less than 2 minutes old, otherwise the radio's GPS.
- Sending from ATAK's chat back out over RF needs the phase 2 ATAK 5.8 plugin. For now, use the box in the app.
- On ham: plain text only, with your callsign; the app adds it to every text. On GMRS: short text or position bursts on a main simplex channel only, not through a repeater.
- Settings take effect when you Stop and Start again.

## Files

- `RadioLink.kt`: Bluetooth LE: finds the radio by name, uses service FFE0 / characteristic FFE1, sends `?` until the radio answers, then polls `S` every 2 s.
- `BridgeService.kt`: foreground service, text queue, beacon timer, GPS.
- `Protocol.kt`: text formats on the air.
- `CotOut.kt`: CoT markers and GeoChat sent to ATAK.
- `MainActivity.kt`: the screen.

- `Ota.kt`: firmware update over Bluetooth, the same frames as the Link page.
- `MeterViews.kt`: the S-meter and the signal graph.

Protocol notes: [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Licence

GPL-3.0 (see [LICENSE](LICENSE)). The Bluetooth protocol, the S-meter scale and the firmware-update framing follow the WaveX project's own Link page and documentation, which are GPL-3.0 as well.

Transmit only where you're licensed to. On amateur bands, texts must be plain language and identified with your callsign; encryption is not allowed. On GMRS, keep to short text or position bursts on the main channels.
