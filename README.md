<a id="highbridge"></a>
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/banner-dark.png">
    <img src="docs/readme/banner-light.png" width="100%" alt="Highbridge â€” One bridge for every mesh. West 7th, Saint Paul.">
  </picture>
</p>

<p align="center">
  <b>Off-grid messaging, maps and radio tools.</b><br>
  Connect compatible Meshtastic and MeshCore radios. The full Android edition also supports Reticulum.
</p>

<p align="center">
  <a href="https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-full.apk"><img src="docs/readme/button-android.png" height="54" alt="Download for Android"></a>&nbsp;
  <a href="https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-windows-setup.exe"><img src="docs/readme/button-windows.png" height="54" alt="Download for Windows"></a>&nbsp;
  <a href="#download"><img src="docs/readme/button-mac.png" height="54" alt="Download for Mac"></a>&nbsp;
  <a href="https://stpaulmesh.com/highbridge/web/"><img src="docs/readme/button-web.png" height="54" alt="Open it in your browser"></a>
</p>

<p align="center">
  <a href="https://github.com/Kabifff/Highbridge/releases/latest"><img src="https://img.shields.io/github/v/release/Kabifff/Highbridge?style=flat-square&label=release&color=176660" alt="Latest release"></a>
  <a href="https://github.com/Kabifff/Highbridge/releases"><img src="https://img.shields.io/github/downloads/Kabifff/Highbridge/total?style=flat-square&label=downloads&color=183833" alt="Downloads"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-A13F28?style=flat-square" alt="License: GPL-3.0-or-later"></a>
  <img src="https://img.shields.io/badge/Meshtastic_%C2%B7_MeshCore_%C2%B7_Reticulum-one_app-515947?style=flat-square" alt="Meshtastic, MeshCore and Reticulum in one app">
</p>

<p align="center">
  <a href="#download">Download</a> &nbsp; Â· &nbsp;
  <a href="#editions">Editions</a> &nbsp; Â· &nbsp;
  <a href="#at-a-glance">At a glance</a> &nbsp; Â· &nbsp;
  <a href="#screenshots">Screenshots</a> &nbsp; Â· &nbsp;
  <a href="#features">Features</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

<p align="center">
  <a href="#highbridge-for-windows">Windows</a> &nbsp; Â· &nbsp;
  <a href="#highbridge-for-the-web">Web</a> &nbsp; Â· &nbsp;
  <a href="#highbridge-for-iphone">iPhone</a> &nbsp; Â· &nbsp;
  <a href="#build">Build</a> &nbsp; Â· &nbsp;
  <a href="#privacy">Privacy</a> &nbsp; Â· &nbsp;
  <a href="#license">License</a></p>

<img align="left" src="docs/readme/icons/app.png" width="76" height="76" alt="Highbridge logo">

Highbridge is a free, open-source app for off-grid mesh radio. Pair a compatible radio to exchange messages with nearby users, see how well your network is reaching them, and manage your radios from a phone or computer. A running Highbridge device can also relay selected channels across mesh networks when it has a connection to both.

<br clear="left">

> [!NOTE]
> **Status: early.** The code builds and its logic tests pass, but it has not been extensively tested on real radios yet. Please [report what works and what doesn't](https://github.com/Kabifff/Highbridge/issues).

## Download

**Choose a build.** Android and Windows have downloadable builds, macOS is in preview, and the web app supports core Meshtastic and MeshCore workflows in compatible browsers. There's also an early iPhone and iPad build for developers using Xcode. See [the feature guide](FEATURES.md) and [user manual](https://stpaulmesh.com/highbridge-manual) for details.

### Android

| For | Download | Notes |
|---|---|---|
| Android, full edition | [Highbridge-full.apk](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-full.apk) | Meshtastic, MeshCore and Reticulum |
| Android, lite edition | [Highbridge-lite.apk](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-lite.apk) | Meshtastic and MeshCore, same as the store version |

### Windows

| For | Download | Notes |
|---|---|---|
| Windows 10 and 11 | [Highbridge-windows-setup.exe](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-windows-setup.exe) | Installer for Windows (64-bit) |
| Windows, for IT departments | [Highbridge-windows.msi](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-windows.msi) | The same app as an MSI package |
| Windows, portable | [HighbridgePortable.paf.exe](https://github.com/Kabifff/Highbridge/releases/latest/download/HighbridgePortable.paf.exe) | For the PortableApps.com Platform or a USB drive; no installing, no administrator permission |
| Windows, portable (zip) | [Highbridge-portable.zip](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-portable.zip) | The same, as a folder to unzip anywhere |

### macOS and web

| For | Download | Notes |
|---|---|---|
| Mac with Apple silicon (M1 and newer) | [Highbridge-macos-apple-silicon.dmg](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-macos-apple-silicon.dmg) | Preview for macOS 12 or newer; not yet signed by Apple |
| Mac with an Intel processor | [Highbridge-macos-intel.dmg](https://github.com/Kabifff/Highbridge/releases/latest/download/Highbridge-macos-intel.dmg) | The same, for Intel Macs |
| Any computer, in the browser | [stpaulmesh.com/highbridge/web](https://stpaulmesh.com/highbridge/web/) | Nothing to install. USB in Firefox 151+, Chrome, Edge and Opera; Bluetooth in Chrome, Edge and Opera. See [Highbridge for the web](#highbridge-for-the-web) |

**Checksums** Â· [SHA256SUMS.txt](https://github.com/Kabifff/Highbridge/releases/latest/download/SHA256SUMS.txt) Â· SHA-256 of every file in the newest release (also listed at the end of each release's notes)

These links always get the newest release. Older versions are on the [Releases page](https://github.com/Kabifff/Highbridge/releases). You can also download from [stpaulmesh.com/highbridge](https://stpaulmesh.com/highbridge).

See also: [Privacy policy](https://stpaulmesh.com/highbridge-privacy) Â· [Code signing policy](#code-signing-policy) Â· [Uninstalling](#uninstalling)

### Installation, updates and verification

<details>
<summary><b>Installing on Android</b></summary>

Open the `.apk` on your phone. If Android asks, allow your browser or file app to install apps. Updates install over the old version and keep your data.

</details>

<details>
<summary><b>Installing on Windows</b> Â· and what the installer changes</summary>

Run `Highbridge-windows-setup.exe` and allow it to make changes (it needs administrator permission). If Windows shows "Windows protected your PC", click **More info**, then **Run anyway**; this can happen with releases made before code signing started. Highbridge then appears in the Start menu.

**What the Windows installer changes:** it installs Highbridge to `C:\Program Files\Highbridge` (or a folder you choose), adds a Start menu folder and a desktop shortcut, and adds Highbridge to **Settings â€º Apps**. The app saves settings and messages in `%APPDATA%\Highbridge` and map tiles in `%LOCALAPPDATA%\Highbridge`. It adds no background services, drivers or startup entries. A newer installer upgrades the old version in place.

</details>

<details>
<summary><b>Highbridge Portable</b> Â· for a USB drive, no installing</summary>

In the PortableApps.com Platform choose Apps â€º Install a New App and pick `HighbridgePortable.paf.exe`, or run it and choose a folder (a USB drive works). Or unzip `Highbridge-portable.zip` anywhere and run `HighbridgePortable.exe`. It's the complete Windows app; settings, messages and map tiles stay in its `Data` folder, and nothing is written to the PC. The portable files aren't code signed yet, so Windows may show "Windows protected your PC" (click **More info**, then **Run anyway**).

</details>

<details>
<summary><b>Installing on a Mac</b> Â· preview, not yet signed by Apple</summary>

Open the `.dmg`, agree to the license, and drag Highbridge to Applications. The Mac version is a preview that isn't signed or notarized by Apple yet, so the first time you open it macOS says it can't check it. On macOS 15 and newer, click **Done**, then go to **System Settings â€º Privacy & Security**, scroll down and click **Open Anyway**. On macOS 14 and older, Control-click Highbridge in Applications, choose **Open**, then **Open** again. After that it opens normally. Allow Bluetooth when macOS asks.

</details>

<details>
<summary><b>Updates</b></summary>

The GitHub builds of Highbridge (the APKs above, the Windows installers and the portable edition) can check for, download and install new versions themselves, with your permission: Settings â€º Updates. They can also check each time Highbridge starts, on a schedule from every 12 hours to every 30 days, or both; neither is on until you choose it. Copies from Google Play or F-Droid are updated by those stores.

</details>

<details>
<summary><b>Checking a download</b> Â· SHA-256</summary>

Compare its SHA-256 with the one in `SHA256SUMS.txt`, the release notes or stpaulmesh.com/highbridge. In PowerShell: `Get-FileHash .\Highbridge-windows-setup.exe`. In a Windows command prompt: `certutil -hashfile Highbridge-windows-setup.exe SHA256`. In the Mac Terminal: `shasum -a 256 Highbridge-macos-apple-silicon.dmg`. On Linux: `sha256sum Highbridge-full.apk`. Highbridge's own updater checks this automatically before it installs anything.

</details>

### Uninstalling

- **Android:** press and hold the Highbridge icon and tap **Uninstall**, or go to **Settings â€º Apps â€º Highbridge â€º Uninstall**. This deletes all of the app's data.
- **Windows 11:** **Settings â€º Apps â€º Installed apps**, find Highbridge, then **â€¦ â€º Uninstall**. On Windows 10: **Settings â€º Apps & features**. Your settings and messages are kept in case you reinstall; to remove them, delete the `%APPDATA%\Highbridge` and `%LOCALAPPDATA%\Highbridge` folders.

## Editions

| Edition | Networks | Where | Build task |
|---|---|---|---|
| **Full** | Meshtastic, MeshCore, Reticulum | GitHub releases | `assembleFullRelease` |
| **Lite** | Meshtastic, MeshCore | Google Play, F-Droid | `bundleLiteRelease` (Play), `assembleLiteRelease` |

Lite leaves out the Python runtime and never downloads code, which app stores require. Both
editions share the app ID `com.stpaulmesh.highbridge`.

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## At a glance

<p align="center">
  <img src="docs/readme/hero.jpg" width="100%" alt="Highbridge for Windows showing a map of mesh nodes around Saint Paul's High Bridge, with the Android chat list and a night-mode MeshCore conversation in front">
  <br><sub>Atomic Saint Paul · West Seventh After Dark &nbsp; · &nbsp; Map © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a></sub>
</p>

| What you can do | How Highbridge helps |
| --- | --- |
| Message your group | Use channels and direct messages, search conversations, and share channels by QR code. Compatible Android setups can send small photos and voice notes over LoRa. |
| Connect mesh networks | Pair channels across connected networks or route explicitly addressed private messages on supported setups. |
| Explore and diagnose coverage | View nodes that share a position, inspect signal and battery readings, use offline maps on supported builds, and record coverage on Android. |
| Set up and maintain radios | Connect over Bluetooth, USB or a local network where supported. Adjust presets and channels, inspect telemetry, and update firmware on supported hardware. |
| Work in the field | Use check-ins, geofence alerts, a compass, and APRS tools on supported builds. |

<details>
<summary><strong>Explore nine highlights</strong> Â· Radios, messaging, field tools and more</summary>
<br>

<table>
  <tr>
    <td width="33%" valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/antenna-dark.png"><img src="docs/readme/icons/antenna-light.png" width="44" alt=""></picture><br>
      <b>Three networks, one app</b><br>
      <sub>Meshtastic, MeshCore and Reticulum over Bluetooth, USB-C and Wi-Fi. Plug in a radio and Highbridge works out which firmware it runs.</sub>
    </td>
    <td width="33%" valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/bridge-dark.png"><img src="docs/readme/icons/bridge-light.png" width="44" alt=""></picture><br>
      <b>The bridge</b><br>
      <sub>Carries channels, and private messages that start with @Name, between networks. It runs in the background, survives reboots and stops echoes.</sub>
    </td>
    <td width="33%" valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/public-dark.png"><img src="docs/readme/icons/public-light.png" width="44" alt=""></picture><br>
      <b>Works worldwide</b><br>
      <sub>All 27 Meshtastic regions with their legal power and airtime limits. MeshCore presets and RNode settings stay inside your band.</sub>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/mic-dark.png"><img src="docs/readme/icons/mic-light.png" width="44" alt=""></picture><br>
      <b>Photos and voice over LoRa</b><br>
      <sub>WebP photos and Codec2 voice notes, sent in small checked frames and put back together, with resends for anything missing.</sub>
    </td>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/map-dark.png"><img src="docs/readme/icons/map-light.png" width="44" alt=""></picture><br>
      <b>Map and field tools</b><br>
      <sub>OpenStreetMap with offline tiles, coverage heatmaps, wardriving, a compass to any node, geofences, Morse code and more.</sub>
    </td>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/lock-dark.png"><img src="docs/readme/icons/lock-light.png" width="44" alt=""></picture><br>
      <b>Private by design</b><br>
      <sub>No accounts, ads or tracking. Private channels shared face to face by QR code, a PIN lock, a duress PIN and encrypted backups.</sub>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/firmware-dark.png"><img src="docs/readme/icons/firmware-light.png" width="44" alt=""></picture><br>
      <b>Firmware in the app</b><br>
      <sub>Download Meshtastic and MeshCore releases and install them over USB-C or Bluetooth (or Wi-Fi for Meshtastic), with plain-language notes and the best match for your radio marked.</sub>
    </td>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/unfold-dark.png"><img src="docs/readme/icons/unfold-light.png" width="44" alt=""></picture><br>
      <b>Calm screens</b><br>
      <sub>Long pages fold to headings that say what's set inside them. Search opens what it finds, and "Expand all" opens everything.</sub>
    </td>
    <td valign="top">
      <picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/desktop-dark.png"><img src="docs/readme/icons/desktop-light.png" width="44" alt=""></picture><br>
      <b>Wherever you are</b><br>
      <sub>Android, Windows, a Mac preview, the web and an early iPhone version, all sharing the same radio code.</sub>
    </td>
  </tr>
</table>

</details>

## Screenshots

Android screens from the app with sample data from around West 7th. The last screen shows **West Seventh After Dark**.

<table>
  <tr>
    <td align="center" valign="top" width="25%"><img src="docs/readme/android-chats.jpg" width="200" alt="Android: chats from Meshtastic and MeshCore in one list"><br><sub><b>Chats</b> from every network</sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/readme/android-conversation.jpg" width="200" alt="Android: a LongFast conversation about a solar node"><br><sub><b>LongFast</b> conversation</sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/readme/android-nodes.jpg" width="200" alt="Android: nodes heard on both networks with signal, hops and battery"><br><sub><b>Nodes</b> on both networks</sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/readme/android-bridge.jpg" width="200" alt="Android: the Bridge screen pairing Meshtastic and MeshCore"><br><sub><b>The bridge</b></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top"><img src="docs/readme/android-radio.jpg" width="200" alt="Android: choosing a radio region, with Join Saint Paul Mesh"><br><sub><b>Regions</b> for anywhere</sub></td>
    <td align="center" valign="top"><img src="docs/readme/android-tools.jpg" width="200" alt="Android: Field tools with mesh check-up, trip planning and maps"><br><sub><b>Field tools</b> that work offline</sub></td>
    <td align="center" valign="top"><img src="docs/readme/android-night.jpg" width="200" alt="Android: the dark theme"><br><sub><b>Night</b> theme with tagged bridged messages</sub></td>
    <td align="center" valign="middle"><sub>More from<br><a href="#highbridge-for-windows"><b>Windows</b></a><br><a href="#highbridge-for-the-web"><b>the web</b></a><br><a href="#highbridge-for-iphone"><b>iPhone</b></a></sub></td>
  </tr>
</table>

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## Features

Everything below is in the Android app. Tap a group to open it. See [FEATURES.md](FEATURES.md) for feature availability by protocol.

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/antenna-dark.png"><img src="docs/readme/icons/antenna-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>Radios and networks</b> Â· three protocols, USB-C auto-detect, worldwide regions, the bridge</summary>

- **Three protocols in one app**
  - Meshtastic over Bluetooth LE, USB-C and Wi-Fi (official protobufs). Wi-Fi radios on your network can be found with one tap, and firmware 2.8.3 and later also connects by WebSocket (`ws://`)
  - MeshCore companion radios over Bluetooth LE and USB-C, including radios running WhisperOS (MeshCore-based firmware): Highbridge finds them by their Whisper- Bluetooth name, labels them, and doesn't offer MeshCore releases as updates for them
  - Reticulum and LXMF (full edition), running the official RNS and LXMF Python packages inside the app (Chaquopy). These are a one-time download (see License)
  - Reticulum can use an RNode over USB-C or Bluetooth, Wi-Fi (AutoInterface) or TCP
- **USB-C auto-detect.** Plug a radio in and Highbridge works out whether it runs Meshtastic, MeshCore or RNode firmware.
- **Worldwide regions**
  - All 27 Meshtastic regions, each with its legal power limit and airtime limit
  - MeshCore presets checked against each country's band
  - RNode settings kept inside your region's band
- **Bridge.** Carries messages between any two networks, or all three. Pair up as many channels as you like, private ones included (Highbridge suggests pairs whose names match, and a private channel only ever pairs with another private one). Optionally it passes on private messages that start with @Name to that person on the other network. It runs in the background and survives reboots, stops echoes, tags each message with where it came from, and trims messages to fit the other network. Messages stay encrypted on the air on both sides; the device running the bridge reads them as it passes them on.

</details>

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/chats-dark.png"><img src="docs/readme/icons/chats-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>Chats and messages</b> Â· photos and voice, private channels, reactions, link previews</summary>

- **Photos and voice notes over LoRa.**
  - Photos are compressed to WebP.
  - Voice uses Codec2 at 700C, 1200 or 1300 bps.
  - Both are sent in 156-byte frames with CRC32, then reassembled, with resend requests (NACK) for missing frames.
- **Private channels**
  - Random 256-bit (Meshtastic), 128-bit (MeshCore) or 512-bit (Reticulum group) keys
  - Shared face to face with a QR code
  - Join a MeshCore channel that already exists by typing its name and secret key
- **MeshCore messages that other apps understand.** Emoji reactions use the text form other MeshCore apps read and send, in channels, private chats and room servers. Under a channel message you sent, "Heard 3 repeats" lists each repeater that passed it on and how strong it was; a received message shows the different routes it reached you by.
- **Link previews, pictures and places.** Turn on link previews to see a web link's title and picture, and pictures and moving GIFs from picture links (secure links only, never devices on your own network). Coordinates (like "44.9537, -93.0900" or "44.95Â°N 93.09Â°W"), geo: links and map links in messages show how far away the place is and open it on the map.
- **Chats your way.** Pin chats to the top, show only unread chats, channels or private chats, mark a chat unread again, press and hold a chat to delete it or leave it (a channel comes off your radio; you can keep its messages or delete only the messages), slide a message to the right to reply (Android), give nodes your own names (only on your device), show the full date and time on every message, and have channel messages deleted after a day, a week, a month or a year. Direct messages and pinned chats are always kept.
- **MeshCore delivery your way.** Choose how many times a private message is tried on a known path and when flooding, and stop the tries for a message from its menu.
- **Block** anyone from a message's menu; their messages are dropped on every network. Unblock them in Settings.
- **Plain reasons when a radio says no.** Sent too fast, refused for missing admin rights, no key yet for a private message, out of airtime: you're told why, not just shown a red mark.

</details>

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/map-dark.png"><img src="docs/readme/icons/map-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>Map, field tools and mesh insight</b> Â· offline maps, wardriving, sensors, packet log</summary>

#### Maps and field tools

- **Map**
  - OpenStreetMap, with standard, topographic and night styles
  - Show one network or all of them, hide stale nodes
  - One Filters menu: signal rings, a range-test heatmap, your coverage, traceroutes, and which nodes show (heard directly or through repeaters, repeaters and rooms or everyone else)
  - Offline `.mbtiles` import
- **Field tools** (in groups: safety and messages, maps and navigation, coverage and signal, network insight, ham radio, and links to other apps)
  - Topology graph by hop count and SNR
  - Compass that points to a node
  - Geofences: circle, area and trail drift
  - One-tap check-in and SOS
  - Offline Zambretti barometer forecast
  - Morse code: translate both ways, play it as sound, flashlight or vibration, and key it on screen or with the phone's buttons
  - Range test logger with CSV export
  - GPX 1.1 tracks
  - ATAK Cursor-on-Target bridge
  - Airtime (duty-cycle) meter
- **Trip plan and SOS.** Choose up to six people, check in with one tap, get told when someone is overdue, and send an SOS that repeats until someone answers. Repeats run while Highbridge is open and a radio is connected; it doesn't replace calling for help.
- **Field kit.** Field reports (SALUTE, 9-line, hazard) split to fit the radio, checklists with times, node notes and tags, messages read aloud, and places from KML, GeoJSON and GPX files. Code words hide numbers from casual listeners; they are not encryption.

#### Coverage and radio monitoring

- **Network insight.** Scan for other MeshCore networks by listening only, spot names that copy a favorite's, find repeaters that share an ID, see which nodes' batteries will run out first, and set the distance rings on the map.
- **Wardriving** (Android). Map where the mesh reaches as you drive or walk, in five modes: Hybrid, Active, Passive, Trace to one repeater, or Manual. On MeshCore, repeaters in range can answer how well they heard you, and pings are anonymous unless you add your position. Smart pinging skips squares already covered, a repeater riding in your car is ignored, and the noise floor is recorded with every sample. A log, past sessions on the map, CSV export, palettes for colour blindness, sounds, and optional sharing with the stpaulmesh.com map or an endpoint of your own. Nothing is recorded near home if you set a privacy circle.
- **Software radio** (Android). Plug an RTL-SDR (such as the Blog V3 or V4), a HackRF, a HackRF with PortaPack Mayhem, or an Airspy R2 or Mini into your phone. The drivers are built in, so no other app is needed. It only receives.
  - Live spectrum and waterfall; FM, AM, SSB and Morse (CW) sound with squelch, gain, bookmarks, recording and scanning
  - Aircraft (ADS-B) and ships (AIS) on the map, APRS without a TNC, and wireless weather sensors
  - NOAA Weather Radio alerts by county, also with the screen off
  - Mesh band check: see how busy each part of the LoRa band is and find a quieter frequency
  - A dongle on another computer works too, through rtl_tcp
- **This phone's radios** (Android). Wi-Fi channel crowding, a Bluetooth signal finder, cell towers with band and strength, and GPS satellites with a sign of possible interference.

#### Diagnostics, sensors and browsing

- **Mesh check-up.** Not getting through? Pick the problem and Highbridge runs the right tests on your MeshCore radio: settings against your area's preset, a station score, who's in range, pings, path traces, a message followed across the mesh, a repeater's health, live traffic, and finding a radio by its signal.
- **Site planner and horizon.** Score a place for a repeater over real terrain, find a better spot or a relay, compare two, and save it as a PDF. See the skyline and the repeaters above it, through the camera if you like.
- **Mesh health.** With your area's CoreScope analyzer, see which repeaters are online on the map, and get an alert when one you watch goes quiet.
- **Packet log and noise floor.** Watch every packet your MeshCore radio hears (type, route, repeaters, signal) and chart its noise floor live.
- **Mesh at a glance.** A histogram of how many hops away the nodes you hear are, and a US Air Quality Index estimate on nodes with particle sensors.
- **Every sensor.** A node's page shows the newest value of every sensor it reports: air quality, light, wind, rain, soil and water, lightning, power channels and more, from Meshtastic telemetry and MeshCore Cayenne LPP.
- **Unread filter** for chats, **dew point** from any node with temperature and humidity, and **MGRS and UTM** grid references beside the ham grid square.
- **NomadNet browser.** Reads Micron (`.mu`) pages over Reticulum.

</details>

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/radio-dark.png"><img src="docs/readme/icons/radio-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>Radio settings, admin and firmware</b> Â· MeshCore and Meshtastic settings, the radio's screen, flashing</summary>

- **MeshCore settings.** Name your radio and change every companion setting: frequency and power, client repeat, position sharing, auto-add rules, telemetry sharing, Bluetooth PIN, clock, Wi-Fi, tuning, identity backup and factory reset.
- **MeshCore admin.** Repeater login, status and remote commands, plus a visual path editor (1-, 2- and 3-byte paths). Each status and telemetry answer is saved, so a repeater, room server or sensor gets history charts of battery, noise floor, signal, traffic and sensor readings (copy them as CSV).
- **Meshtastic extras.** Ask a node which nodes it hears directly (neighbor info), manage favorites and ignored nodes on another node over the mesh, join channel links (meshtastic.org/e/) by adding them or replacing your channels, and send your phone's satellite count and DOP with your position. While the phone sits still, its GPS rests and checks every 5 minutes.
- **The radio's own screen in the app.** On Meshtastic firmware 2.8.3 and later, Settings â€º Meshtastic â€º Screen shows a live copy of the radio's screen, with its buttons underneath; tap a touchscreen radio's picture to touch it.
- **Mesh beacons.** When your Meshtastic radio hears a mesh beacon, Highbridge shows its message and what it invites you to: join its channel, and if you choose, move the radio to its region, preset and frequency slot.
- Android, Windows and macOS verify firmware downloads against GitHubâ€™s SHA-256 checksum when available. An interrupted download preserves the previous file. Individual board images can be up to 64 MiB.
- **USB-C terminal and flashing**
  - Multi-protocol command line
  - nRF52 UF2 flasher
  - Back up a radio before you change its firmware, restore it later, or erase it (ESP32: everything on it; nRF52: the firmware only)
  - Install nRF52 update packages over the cable, and add other GitHub repositories as MeshCore firmware sources
  - ESP32 ROM-bootloader flasher with MD5 verification
  - Nordic Bluetooth DFU
  - Firmware updates from GitHub Releases, installed on the same page right after the download (USB-C, Bluetooth, or Wi-Fi for Meshtastic), with plain-language notes on what each project and file is for and the best match for your radio marked

</details>

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/phone-dark.png"><img src="docs/readme/icons/phone-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>The phone app</b> Â· calm screens, notifications, phone buttons, themes</summary>

- **Calm screens.** Long pages open as a short list of headings that fold open when you tap them: Settings, the Radio page, every part of a radio's settings, and a node's page. Each heading says what's set inside it, so you can see where things stand without opening anything. A settings search opens what it finds, the jump bar opens the part it jumps to, and "Expand all" opens everything at once. Field tools are in six groups, with a search and the tools you used last on top; the side menu is grouped too.
- **Notifications and shortcuts.** Tap any Highbridge notification to open the app where it belongs. The ongoing "Highbridge" notification has Check in, Turn bridge off and Disconnect buttons, and a Mesh bridge tile in Quick Settings turns the bridge on or off.
- **Phone buttons.** Give the volume, headset and camera buttons new jobs while Highbridge is open: a Morse key (tap for a dot, hold for a dash), dot and dash paddles, back, open the map or Morse code, or a check-in or SOS that needs a deliberate hold.
- **At home anywhere.** The map opens on you, or where you left it, or around your nodes; the grid square on Chats follows you as you move, and says so when location is off. The West Seventh picture on Chats can be hidden (Settings â€º Appearance, or Settings â€º Look on computers and the web).
- **Pure black (OLED) theme.** True black backgrounds whenever the dark theme shows (Settings â€º Appearance), on the phone, the computer apps and the web.

</details>

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/icons/shield-dark.png"><img src="docs/readme/icons/shield-light.png" width="28" align="center" alt=""></picture>&nbsp; <b>Privacy, power and location</b> Â· PIN lock, duress PIN, encrypted backup, battery profiles</summary>

- **Privacy**
  - PIN lock with lockout after wrong guesses
  - Optional duress PIN that wipes the app
  - AES-256-GCM encrypted backup and restore
- **Power and location**
  - No Google Play Services
  - GPS every 35 s (Fast) or every 5 min (Battery Saving)
  - Performance, Balanced and Ultra-Low Power profiles, with an automatic switch at low battery

</details>

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## Highbridge for Windows

The Windows app shares its radio code with the Android app, so it speaks the same protocols the same way.

<table>
  <tr>
    <td valign="top" width="50%"><img src="docs/readme/windows-chats.jpg" width="400" alt="Windows: a LongFast conversation around West Seventh"><br><sub><b>Chats</b> for every channel and private chat</sub></td>
    <td valign="top" width="50%"><img src="docs/readme/windows-map.jpg" width="400" alt="Windows: a map of nodes around the High Bridge and West 7th"><br><sub><b>Map</b> of every node that shares its position</sub></td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/readme/windows-nodes.jpg" width="400" alt="Windows: the node list with signal and battery readings"><br><sub><b>Nodes</b> and a node's details</sub></td>
    <td valign="top"><img src="docs/readme/windows-bridge.jpg" width="400" alt="Windows: the Bridge screen with channel pairing controls"><br><sub><b>Bridge</b> any channels you pair up</sub></td>
  </tr>
</table>

<details>
<summary><b>More from the Windows app</b> Â· tools, settings, channels and the dark theme</summary>
<br>
<table>
  <tr>
    <td valign="top" width="50%"><img src="docs/readme/windows-tools.jpg" width="400" alt="Windows: the Tools screen with its grouped menu"><br><sub><b>Tools</b> in a grouped menu</sub></td>
    <td valign="top" width="50%"><img src="docs/readme/windows-settings.jpg" width="400" alt="Windows: Settings folded to headings"><br><sub><b>Settings</b> fold to their headings</sub></td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/readme/windows-channels.jpg" width="400" alt="Windows: the Channels screen waiting for a radio"><br><sub><b>Channels</b>: join, make and share</sub></td>
    <td valign="top"><img src="docs/readme/windows-dark.jpg" width="400" alt="Windows: the MeshCore Public channel in the dark theme"><br><sub><b>Dark theme</b> that follows Windows</sub></td>
  </tr>
</table>
</details>

<details>
<summary><b>Everything in the Windows app</b></summary>

#### Connecting radios

- **Connect** Meshtastic and MeshCore radios with USB (it works out which firmware is on the port), Bluetooth (with PIN pairing) or Wi-Fi, several at once. **Find Meshtastic radios on this network** lists Wi-Fi radios that announce themselves, and Meshtastic firmware 2.8.3 and later also connects by WebSocket (`ws://` or `wss://`)
- **The radio's screen** live in Radio settings â€º Screen (Meshtastic 2.8.3 and later), worked with the on-screen buttons or the arrow keys, Enter and Esc; typing goes to radios with a keyboard
- **Mesh beacons** your radio hears, with one click to join their channel or move the radio to their mesh
- **Pure black (OLED)** option in Settings â€º Look, an **Unread** filter in Chats, reasons shown under a message a radio refused, dew point in readings, and MGRS and UTM grids on node details and in Tools
- **Mesh check-up**: the MeshCore tests (radio check, station score, who's in range, ping, path trace, message test, repeater check and more), under Tools

#### Messaging, channels and bridging

- **Chats** for every channel and private chat, with delivery checkmarks, word suggestions and a byte counter
- **Nodes** list with signal, battery, hops and distance, and a **map** (OpenStreetMap) of every node that shares its position
- **Bridge** Meshtastic and MeshCore (or either with Reticulum): any channels you pair up, private ones included, and private messages that start with @Name
- **Join Saint Paul Mesh** in one click: adds the local channels and radio settings
- **Channels**: join a channel from a Meshtastic or MeshCore link, or by name and key, create a private channel with a random key, and share any channel as a link or QR code
- **WhisperOS**: radios running WhisperOS connect like MeshCore companions over USB or Bluetooth and show as WhisperOS; MeshCore releases aren't offered as updates for them

#### Firmware, settings and field tools

- **Firmware**: download Meshtastic, MeshCore or the nRF52 bootloader from GitHub and install it over USB (ESP32 boards directly, nRF52 boards through their bootloader drive), or without a cable: ESP32 over Wi-Fi or Bluetooth (Meshtastic's OTA loader) and nRF52 over Bluetooth (Nordic DFU). Each project and file comes with a plain-language note on what it's for, and the best match for your radio is marked
- **Radio settings**: LoRa region, preset, hops and power, device role, position, power, Wi-Fi, screen, Bluetooth, MQTT (with this computer as the radio's internet), telemetry and the other modules, licensed (ham) mode, .cfg profile export and import, restart and reset. Every MeshCore companion setting: the radio's name, frequency, bandwidth, spreading factor, coding rate and power, client repeat, position and adverts, auto-add rules, telemetry sharing, delivery receipts, path hash size, region, Bluetooth PIN, clock and time zone, Wi-Fi, listen-before-talk and other tuning, statistics, identity export and import, restart, shut down and factory reset, plus settings backup and the radio's command line. Highbridge reconnects by itself after the radio restarts
- **Mesh check-up, site planner, horizon view and mesh health**: the same tools as on Android, under Tools
- **Trip plan and SOS, field reports, code words, checklists, read aloud, map files, network scan, node notes, name and ID check, battery watch, and carrying a name and location to another radio**: the same tools as on Android, under Tools
- **Radio backups**: copy, restore or erase a radio over USB, install nRF52 update packages through the cable, and add your own firmware sources, under Firmware

#### Nodes, chats and maps

- **Node details**: signal, battery, telemetry graphs, grid square, distance and bearing, traceroute, favorites and ignore, remote admin, MeshCore paths, repeater login, status and remote commands with history charts, and finding contacts from adverts or links
- **Chats**: replies, emoji reactions (understood by other MeshCore apps), photos over LoRa (WebP), search, resend, quick replies, CSV export, one-click check-in and SOS, repeats heard for MeshCore channel messages, optional link previews with pictures and GIFs, places from messages on the map, and blocking
- **Map**: street, topographic, USGS topo, satellite, hybrid and terrain maps, and shared map pins (Meshtastic waypoints)
- **Tools**, in a grouped menu down the side: automations and scheduled broadcasts with webhooks and IFTTT, a range estimate, line of sight over real terrain, a network map by hops, a weather forecast from a node's pressure sensor, grid squares, call sign lookup, Morse code (translate, play as sound or a light on screen, and key with the keyboard or mouse), an airtime meter, and node positions for ATAK and WinTAK
- **Calm screens**: Settings and every radio setting fold to their headings, each saying what's set; search opens what it finds, and "Expand all" opens everything
- **Chats**: filter to unread, channels or private chats, mark a chat unread, delete or leave a chat or channel with or without its messages (right-click it), full date and time on messages, and stop the tries for a MeshCore message
- **Meshtastic and MeshCore extras**: neighbor info, favorites and ignored nodes on another node, replace or add the channels from a meshtastic.org/e/ link, how many tries a MeshCore message gets, a hops histogram, an Air Quality Index estimate, and map filters for how a node was heard and what kind it is

#### Backups, APRS and desktop controls

- **Backup**: settings and messages in one password-protected file
- **PIN lock** with lockout after wrong guesses and an optional duress PIN that erases Highbridge's data on the computer
- **Mesh â‡„ APRS gateway** for registered licensed users, and automatic station ID in Meshtastic licensed mode
- **Back and forward** like a browser: the arrow at the top of the side bar, Alt+Left and Alt+Right (âŒ˜[ and âŒ˜] on a Mac), or the mouse's side buttons. Esc closes node details and radio settings
- **Languages**: English, Spanish, French, German and Norwegian (BokmÃ¥l)
- **Notifications** in the Windows notification area, per chat, with quiet hours. Highbridge can keep running in the tray; right-click its tray icon to open it, jump to Chats, Map, Nodes or Radios, see unread messages, send a check-in, pause notifications, lock it, or exit. Message notifications have a reply box; the taskbar button shows the unread count, and right-clicking it (or Highbridge on the Start menu) offers Open, Send check-in and Exit. Highbridge can start when you sign in to Windows, waiting in the tray. Opening it again brings back the copy that's already running
- **APRS** over the internet (APRS-IS) or through a KISS TNC on USB or the network (Direwolf), for licensed hams
- Light and dark themes that follow Windows. Messages and settings stay on your computer (`%APPDATA%\Highbridge`)

</details>

On Android, open **Field tools** to try the desktop mesh simulator, monitor received packets, export node diagnostics, calculate antenna dimensions or log amateur radio contacts. The simulator uses fictional nodes and sends nothing over the air. The logbook stays on the device unless you export it.

Voice notes and some field tools are Android-only for now. Desktop includes experimental Reticulum through a separately launched local service (see [desktop/RETICULUM.md](desktop/RETICULUM.md)), simulation, raster MBTiles offline maps and geofence alerts.

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## Highbridge for the web

The web version runs the same Meshtastic and MeshCore code as the other apps, compiled to WebAssembly, at [stpaulmesh.com/highbridge/web](https://stpaulmesh.com/highbridge/web/). Nothing is installed, and messages and settings stay in the browser.

<table>
  <tr>
    <td valign="top" width="50%"><img src="docs/readme/web-connect.jpg" width="400" alt="Highbridge for the web: connecting a radio by USB, Bluetooth or Wi-Fi"><br><sub><b>Connect</b> by USB, Bluetooth or Wi-Fi</sub></td>
    <td valign="top" width="50%"><img src="docs/readme/web-node.jpg" width="400" alt="Highbridge for the web: a node's page with folded sections"><br><sub><b>A node's page</b>, folded to its headings</sub></td>
  </tr>
</table>

### Browser compatibility

| Browser | USB cable | Bluetooth |
|---|---|---|
| Firefox 151 or newer (Windows, macOS, Linux) | âœ“ | âœ— (Firefox doesn't offer Bluetooth to web pages) |
| Chrome, Edge, Opera, Brave, Vivaldi (Windows, macOS, ChromeOS) | âœ“ | âœ“ |
| Chrome on Linux | âœ“ | With `chrome://flags/#enable-experimental-web-platform-features` turned on |
| Chrome on Android | | âœ“ |
| Safari (including iPhone and iPad) | âœ— | Requires a [Web Bluetooth extension](web/README.md#safari-bluetooth-test) (experimental) |

### Web features and limits

- **Connect** a Meshtastic radio and a MeshCore companion at the same time. On USB it works out which firmware is on the port, as the desktop app does. WhisperOS radios connect like MeshCore companions and show as WhisperOS
- **Chats** for every channel and private chat, with delivery checkmarks and a byte counter; **Nodes** heard by each radio, each with its own page (your name for it, favorites, telemetry, traceroute, neighbors, MeshCore repeater admin); **Radio settings**: every Meshtastic and MeshCore setting, the same panels as the apps, plus Meshtastic remote admin and power plans; **Channels**: join from a meshtastic.org/e/, meshcore:// or Highbridge link, by name (MeshCore #hashtag channels too) or make a private channel with a random key, and copy any channel's link
- **Join Saint Paul Mesh** in one click, your name on the mesh, light, dark and pure black (OLED) themes, and bug and problem reports sent the same way as the apps (asked once)
- **Wi-Fi** Meshtastic radios on firmware 2.8.3 and later, through their WebSocket API (`wss://`). Because this page is secure, the browser has to trust the radio's own certificate first: open `https://` and the radio's address in a new tab once and accept it
- Settings fold to their headings, and the chat list filters to unread, channels or private chats. Press and hold a chat to delete it or leave it, with or without its messages

In **Nodes**, choose **Map** to plot the filtered list on an offline grid. The traceroute view draws known hops and leaves gaps for missing positions. Street maps, the bridge, firmware updates, Reticulum, photos and voice stay in the apps for now. MeshCore Wi-Fi companions can't connect from a browser, because browsers don't allow the raw network connections they need. Source and build notes: [web/README.md](web/README.md).

## Highbridge for iPhone

*These earlier iOS screenshots show the preview interface.*

An early iPhone and iPad version is in [`ios/`](ios/README.md). It shares its code with Highbridge for the web and
connects to Meshtastic and MeshCore radios (WhisperOS too) over Bluetooth and Wi-Fi, with chats, nodes and their
details, channels, and every Meshtastic and MeshCore radio setting. More of the Android app's features come to it next. GitHub builds and tests it in the iPhone simulator; there
are no iPhone downloads yet, but anyone with a Mac can run it on their own iPhone from Xcode.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/readme/iphone-connect.png" width="200" alt="iPhone: connecting a radio over Bluetooth or Wi-Fi"><br><sub><b>Connect</b> over Bluetooth or Wi-Fi</sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/readme/iphone-node.png" width="208" alt="iPhone: a node's details"><br><sub><b>Node details</b></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/readme/iphone-settings.png" width="208" alt="iPhone: Meshtastic radio settings in the dark theme"><br><sub><b>Every radio setting</b></sub></td>
  </tr>
</table>

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## Build

Making a change? [CONTRIBUTING.md](CONTRIBUTING.md) explains how one change reaches Android, Windows and macOS.

### Android app

Requires JDK 17+, the Android SDK (platform 36, build-tools 36, NDK 28.2.13676358, CMake 3.22.1). The full edition also needs Python 3.12 on the build machine for Chaquopy.

```bash
./gradlew assembleFullDebug assembleLiteDebug
./gradlew :app:testLiteDebugUnitTest
```

If Python 3.12 isn't at `/usr/bin/python3.12`, change `buildPython` in `rns-python/build.gradle.kts`.

The app targets arm64 phones (almost every Android phone from the last several years). Native libraries are 16 KB page aligned.

### Windows app

Requires JDK 17+ (21 recommended). The Android SDK isn't needed.

```bat
gradlew "-Phb.desktopOnly=true" :desktop:run
gradlew "-Phb.desktopOnly=true" :desktop:packageExe :desktop:packageMsi
```

The first runs the app; the second makes the installers (on Windows). Keep the quotes in PowerShell.

Bluetooth uses a small helper program, built with the .NET 8 SDK:

```powershell
dotnet publish desktop/ble-helper/HighbridgeBle.csproj -c Release -o desktop/resources/windows
```

The release workflow builds both on GitHub's Windows machines and attaches the installers to each release.

### Desktop simulation lab (preview)

Choose **Simulation** in the desktop navigation to experiment with six virtual Meshtastic and MeshCore nodes, private and public messaging, bridge forwarding, packet loss, disconnections and synthetic telemetry. It uses the real bridge engine with isolated in-memory transports; no radio or internet is required by the simulator. See [desktop/MACOS.md](desktop/MACOS.md).

### macOS preview

The desktop app also runs on Macs with Apple silicon or Intel processors (macOS 12 or newer). Download it from the table above or from each release; builds of the newest code are also in the [macOS workflow artifacts](https://github.com/Kabifff/Highbridge/actions/workflows/macos-preview.yml?query=branch%3Amain+is%3Asuccess) (GitHub may require signing in). See [desktop/MACOS.md](desktop/MACOS.md) for build instructions and limitations. USB, Wi-Fi and native Bluetooth (Meshtastic and MeshCore) are included for testing, as well as experimental Bluetooth firmware updates. Automatic app updates are not available in this preview. The macOS builds are not yet signed, notarized or hardware-tested.

### Release signing

Copy `keystore.properties.example` to `keystore.properties` and fill it in, or set
`HB_KEYSTORE`, `HB_KEYSTORE_PASSWORD`, `HB_KEY_ALIAS` and `HB_KEY_PASSWORD`. Neither the key nor
that file is ever committed. Without them, release builds are unsigned.

## Project layout

| Module | What's in it |
|---|---|
| `core-protocol` | Shared models, LoRa regions and presets, airtime math, Bluetooth and USB links |
| `protocol-meshtastic` | Meshtastic protobufs (Wire) and the Meshtastic client |
| `protocol-meshcore` | MeshCore companion protocol codec and client |
| `protocol-reticulum` | KISS / RNode control and the Reticulum client (Python engine interface) |
| `core-media` | Media framing, image compression, Codec2 (C sources + JNI), voice recording |
| `feature-bridge` | Bridge engine and background service |
| `sdr` | Software radio in plain Kotlin: RTL-SDR, HackRF and Airspy drivers, signal processing and decoders, with tests |
| `rns-python` | Python runtime and Reticulum engine glue (full edition only) |
| `app` | Screens, database, radio manager, field tools, flashers; `src/full` and `src/lite` hold the edition switches |
| `wear` | Wear OS watch app |
| `desktop` | Windows and macOS app (Compose Desktop): screens, USB serial, network links and the installer settings |
| `desktop/ble-helper` | Small Windows program (C#, .NET 8) that gives the Windows app Bluetooth LE |
| `web` | Highbridge for the web (Kotlin/Wasm and Compose): `web/core` builds the shared radio code for the browser with Web Serial and Web Bluetooth links; `web/e2e` tests it in Firefox and Chromium |
| `docs/readme` | The pictures on this page |

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>

## Privacy

Highbridge has no accounts, ads, analytics or tracking. It connects to the internet only for features you use, such as map tiles, APRS-IS, firmware checks, link previews you turn on and, on Android, wardriving uploads you turn on (to stpaulmesh.com, or to an address you enter yourself).

When it crashes, freezes or recovers from an unexpected error, it saves a report on the device and asks before sending it to bugs@stpaulmesh.com (or sends it in the background if you chose "Always send"); reports never hold names, messages, places, keys or addresses.

Details are in the [Highbridge privacy policy](https://stpaulmesh.com/highbridge-privacy), which covers both the Android and Windows apps.

The web version keeps everything in the browser's own storage and talks only to your radio and, for problem reports you allow, to stpaulmesh.com.

## Code signing policy

Highbridge has applied to use the SignPath Foundation for code signing of its Windows programs. They offer free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org).

- Only files built by this repository's [release workflow](.github/workflows/release.yml) on GitHub Actions, from the source code in this repository, are signed. Each signing request is approved by hand.
- Committers and reviewers: [Highbridge contributors](https://github.com/Kabifff/Highbridge/graphs/contributors) (maintainer: [Kabifff](https://github.com/Kabifff)). Changes from other contributors are reviewed before they are merged.
- Approvers: [Kabifff](https://github.com/Kabifff) (project owner).
- Privacy policy: this program will not transfer any information to other networked systems unless specifically requested by the user or the person installing or operating it. See the [Highbridge privacy policy](https://stpaulmesh.com/highbridge-privacy).

## License

Highbridge is free software under the **GNU General Public License v3.0 or later** (see `LICENSE`).
Copyright (C) 2026 Kabifff and the Highbridge contributors. It comes with ABSOLUTELY NO WARRANTY.

Everything bundled in the source and the apps uses a GPL-3.0-compatible license:
- Meshtastic protobufs: GPL-3.0
- Codec2: LGPL-2.1
- Apache-2.0, MIT and BSD libraries
- Python (full edition): PSF
- Windows: the bundled Java runtime (GPL-2.0 with the Classpath Exception) and the .NET runtime inside the Bluetooth helper (MIT)

`THIRD_PARTY_NOTICES.md` lists each component with its version and copyright. The full license texts are in `app/src/main/assets/licenses/` and in the app under **Settings â€º Open-source licenses**.

**Reticulum (RNS) and LXMF are not included.** Their Reticulum License adds use restrictions that the GPL doesn't allow inside a GPL program. The Android full edition downloads them from PyPI only when a user turns Reticulum on and agrees to that license; the download is checked against fixed SHA-256 sums. Desktop does not download or bundle those packages: its optional localhost service is installed and run separately by the user.

If you share a Highbridge APK or Windows installer, you must also offer its matching source code, for example by linking to the release tag in this repository.

Highbridge isn't affiliated with the Meshtastic, MeshCore, WhisperOS or Reticulum projects.

## Additional Terms

In addition to the [GPL-3.0 license](LICENSE), Highbridge is provided with no warranty and a waiver of liability under Section 7 of the GPL v3. See [ADDITIONAL-TERMS.md](ADDITIONAL-TERMS.md) for details.

---

<p align="center">
  <img src="docs/readme/icons/app.png" width="84" alt="The Highbridge icon: the High Bridge's arch over the river, with a gold signal">
  <br>
  <sub>Made in Saint Paul, Minnesota Â· <a href="https://stpaulmesh.com/highbridge">stpaulmesh.com/highbridge</a></sub>
  <br>
  <sub>Highbridge is named for Saint Paul's High Bridge, which links the West 7th neighborhood with the West Side bluffs.</sub>
</p>

<p align="center">
  <a href="#highbridge">Back to top</a> &nbsp; Â· &nbsp;
  <a href="#download">Downloads</a> &nbsp; Â· &nbsp;
  <a href="https://stpaulmesh.com/highbridge-manual">User manual</a></p>
