# Highbridge for macOS — preview

This port uses the existing Compose Desktop application and shared radio code, not a new app. Windows and Android builds are unchanged in scope. macOS hardware behavior is not yet verified.

## Build on a Mac

Install a JDK 21 for your Mac's architecture (arm64 for Apple Silicon or x64 for Intel). Android SDK and .NET are not needed. Install Xcode Command Line Tools (`xcode-select --install`) to compile the native Bluetooth helper. From the repository root:

```sh
bash desktop/macos-ble/build.sh
./gradlew -Phb.desktopOnly=true :desktop:run
./gradlew -Phb.desktopOnly=true :desktop:packageDmg
```

The DMG is under `desktop/build/compose/binaries/main/dmg/`. Build on each architecture separately. Highbridge needs macOS 12 Monterey or newer.

## Downloads

Each GitHub release includes `Highbridge-macos-apple-silicon.dmg` and `Highbridge-macos-intel.dmg`, and stpaulmesh.com/highbridge links to the newest ones. They are previews: not signed with a Developer ID or notarized, so Gatekeeper asks once. On macOS 15 and newer: open Highbridge, click Done, then System Settings > Privacy & Security > Open Anyway. On macOS 14 and older: Control-click the app, choose Open, then Open. Never disable Gatekeeper system-wide. Developer ID signing and notarization are still to do.

To add missing Mac disk images to a release that was published before the Release workflow built them, run the Release workflow by hand with `macos_for_tag` set to that release's tag. It checks out the requested tag and refuses to replace an existing Mac asset. If that tag cannot build the Mac app, publish a new version from a reviewed commit instead. Do not move the old tag. A partially uploaded release requires maintainer review; the checksum job requires every expected asset.

## What to test

- Connect a Meshtastic and a MeshCore radio using USB or supported TCP/Wi-Fi; check device detection, chats, nodes, maps and channel bridging in both directions.
- Verify USB KISS TNC and APRS-IS, and check USB serial reconnect after unplugging. A board may need a supported macOS USB driver. macOS lists callout devices under `/dev/cu.*`.
- Verify UF2 bootloader detection under `/Volumes`; only flash firmware appropriate for the board. Check ESP32 USB and Wi-Fi flashing separately with a spare radio.
- Firmware: with a radio connected, pick each project and check the description and "Which file do I need?" tips, that every file in a release has a line saying what it's for, and that the file marked "Best match for your radio" fits the board. After a download, the file list folds away so the next step is right below it.
- Check battery-power changes, tray behavior (the menu-bar icon's menu: Open, Chats/Map/Nodes/Radios, Send check-in, Pause notifications, Lock now, Exit), the unread count on the Dock icon, Send check-in from the Dock icon's menu, application shutdown, backups, dark mode and persistent settings. Low Power Mode detection is not implemented.
- Bluetooth: grant permission in System Settings > Privacy & Security > Bluetooth, scan for each radio, select the protocol, and use the system pairing prompt if a PIN is requested. macOS uses opaque peripheral UUIDs instead of MAC addresses. Check both radio types, reconnect after a restart, and test two radios simultaneously. Bluetooth firmware updates are experimental; test on a spare device with verified firmware and USB recovery available. Pairing, firmware updates and reconnect behavior still require real hardware testing.
- WhisperOS: a radio named Whisper-… shows as WhisperOS in the Bluetooth list; enter its on-screen PIN in the macOS pairing dialog. Once connected, chats, contacts and channels work as with MeshCore, and Firmware shows it as WhisperOS without marking MeshCore releases as newer.
- Back and forward: the arrow at the top of the side bar, ⌘[ and ⌘] (or ⌘← and ⌘→), and a mouse's side buttons. Esc closes node details and radio settings.
- MeshCore messages: react to a message and check that other MeshCore apps show the reaction (and that theirs show here); after sending on a channel with repeaters nearby, "Heard N repeats" appears under it and lists each repeater. Turn on Settings > Chats > Link previews and pictures and send a web link and a GIF link; send coordinates such as "44.9537, -93.0900" and "44.95°N 93.09°W" and click each card to open the map. Block a sender from a message's menu: their messages, and their name and words in others' replies, disappear (replies show "Reply to an earlier message"); close and reopen the chat, then unblock them in Settings > Blocked senders and everything comes back. Quit Highbridge, have someone react to one of your earlier messages while it's closed, then reopen it and check the reaction lands on that message once.
- Bridge: pair channels with Suggest pairs and Add a pair (a private channel can't be paired with an open one), start the bridge and check that messages pass both ways on every pair. Turn on Pass on private messages and send the bridge radio "@Name hello" from the other network.
- MeshCore radio and repeaters: in Radio settings > Overview, switch on "Watch the noise floor" and see the chart fill. In a repeater's details, ask for status a few times and check the History charts, Copy as CSV and Clear history. Tools > Packet monitor lists each packet's type and route.
- Chats and nodes: pin a chat from its ⋮ menu and check it stays at the top after a restart. In Settings > Chats, set Keep channel messages to 1 day and check older channel messages go (direct messages and pinned chats stay). Give a node your own name on its page; it shows in chats, the node list and the map, and Clear brings its own name back. A node with weather, air quality or other sensors shows Sensor readings under Telemetry.
- From other mesh apps (0.18.0): type in the search box at the top of Settings and check only matching sections stay. In Nodes, switch on Compact, export the node list as JSON from the ⋮ menu, make a group under Groups… and add a node to it from its page, then pick the group above the list. From a node's page, ping it at a few sizes. On the map, try each Map opacity. In a channel's ⋮ menu, open Who's in this channel. In a chat, use the Bold and Italic buttons (⌘B, ⌘I) and check other apps see the markers as typed. Export and import MeshCore contacts from the Nodes ⋮ menu. In Automations, start from each template. With no radio connected, the menu-bar menu offers Connect for the last radio. A Meshtastic radio whose firmware supports lockdown mode shows Lockdown mode in its settings; only try turning it on with a spare radio, because on some boards it can't be fully undone. Settings > Language offers French and German.
- Calmer screens (0.20.0): Settings opens as grouped headings, each with a line saying what's set; click one to open it, use Expand all and Collapse all, and type in the search box to see matching cards open by themselves. In Radios › a radio's settings, every part folds; click a chip in the jump bar and check that part opens and scrolls into view, edit a value, close the part and check its heading says "Unsaved changes". Tools has a grouped menu down the side instead of tabs; check every tool opens. A node's page folds Telemetry, Route, Neighbors and the Meshtastic card.
- New in 0.20.0: filter Chats to Unread, Channels and Direct; right-click a chat to mark it unread or read and to pin it. Settings › Chats: Full date and time on messages, and the MeshCore tries on a known path and when flooding. Send a MeshCore private message to a radio that's off and choose Stop trying from the message's ⋮ menu. On a Meshtastic node's page, open Neighbors and Ask for its neighbors (its neighbor info module must be on). In remote admin › Maintenance, make a node a favorite and ignore one on the other radio. In Channels, paste a meshtastic.org/e/ link and try Add to my channels and, with a spare radio, Replace my channels. Above the node list, open Hops from you. On the map, try Heard and Kind.
- Morse code (Tools > Morse code): playback through the speakers, and keying with the mouse, Space, and [ ] or Left and Right Option as paddles.
- Crash reports: Settings > Crash and problem reports starts on "Ask me first". To try it without a real crash, start a development build with `-Dhb.testCrash=true`: a few seconds after it opens, a test error in the background brings up "Highbridge ran into a problem". Check "What's in it?" (no names, messages, places or addresses) and that "Send this time" reaches bugs@stpaulmesh.com.
- GPX: open Tools > GPX tracks, choose a consenting node, record while the tab is open, stop and export to a local file. No upload or background tracking.
- Settings > Updates can check GitHub's latest stable release and download the matching Mac disk image after explicit confirmation (an Intel copy running through Rosetta gets the Apple silicon image). The checksum must match before macOS opens the DMG. The checksum comes from the same release page, so it catches a damaged download, not a tampered release; signing is what will cover that. Highbridge then marks the DMG with `com.apple.quarantine`, as a browser does, so Gatekeeper checks the new app on its first launch like any download (a file the app downloads itself would otherwise skip that check). Quit Highbridge and drag the new version into Applications; "Open disk image" reopens it if its window was closed. There is no unattended installation or prerelease channel yet. Settings also links to stpaulmesh.com. macOS metered-network detection is not available; downloads require approval. An optional external Reticulum/LXMF service is available for desktop testing; see [RETICULUM.md](RETICULUM.md). Android voice notes remain Android-only.

Settings and messages: `~/Library/Application Support/Highbridge`. Map tiles and downloads: `~/Library/Caches/Highbridge`. Remove these separately only if you want to erase your data. Existing macOS development builds that used `~/.highbridge` will not be migrated automatically; back up or copy their data manually while Highbridge is closed.

## Offline maps

Map > Open MBTiles opens a local raster PNG/JPEG/WebP MBTiles database read-only. Standard TMS tile coordinates are supported; vector tiles are not. No network tile fallback occurs while a local map is active. Return to online maps to resume network tile downloads. The file is not copied or uploaded. Zoom to the area and zoom levels covered by the map.

## Simulation mode

Choose Simulation from the desktop navigation. Six fictional Meshtastic and MeshCore nodes use isolated in-memory transports and the production bridge engine. Send public/private messages, toggle the bridge and its direction, repeat packets to demonstrate deduplication, simulate packet loss, disconnect/reconnect networks and advance synthetic node telemetry. No actual RF, internet requests, live settings or real message history are used. Leaving the screen resets the lab. This is a protocol-behavior sandbox, not a hardware/RF emulator.

## Geofences

Tools > Geofences supports local circle, polygon and trail monitoring for explicitly selected consenting nodes, persistent rules, entry/exit notifications and optional automation triggers. The first fresh fix establishes a baseline; stale or duplicate fixes do not alert. Monitoring only works while the app runs and is not a reliable emergency or safety system.

## Desktop RF lab, logbook and diagnostics

Tools > RF lab includes antenna and feedline dimensions, transmitter power and EIRP/ERP, VSWR, free-space path loss, Fresnel clearance, radio horizon and battery-runtime estimates. Ham tools adds reverse Maidenhead lookup, grid distance and bearing, phonetics and operating references. QSO log stores contacts locally in `qso-log.json` (separate from the existing chat backup; export ADIF to back up your contacts). Diagnostics shows a filterable snapshot of radio-reported node health and recent application events, with pause and CSV export. Coordinates are opt-in for export. These tools do not transmit or upload data. RF estimates do not establish legal compliance or guarantee coverage.

Tools > Packet monitor is an opt-in, in-memory capture of decoded public packet metadata and radio-reported RF receive observations, with RSSI chart and JSONL export. No message bodies, direct message metadata, IDs, channel hashes or encryption keys are kept. RF receive events can still reflect encrypted or private transmissions without identifying them. Leaving the tab clears the capture; stop before exporting. This is not a full raw RF sniffer.

## Alpha validation notes

The helper reports stable codes for denied permission, powered-off adapters, unsupported hardware, resetting, not-ready adapters and operation timeouts. An adapter loss during an active session invalidates the helper session, so the next connection can start cleanly instead of reusing stale callbacks. Test Bluetooth toggling, sleep/wake, permission denial and recovery with physical Meshtastic and MeshCore radios before asserting reliable reconnection. No automatic reconnection or physical radio compatibility is established by the helper self-test.

CI checks that the launcher and helper have the expected CPU architecture, validates the disk image and runs the helper self-test. The desktop test suite includes Mac updater asset selection. These checks do not validate physical Bluetooth, over-the-air messaging or macOS 12 behavior.

### Signing and notarization prerequisites (not enabled)

Before enabling unattended updates or broader distribution, obtain an Apple Developer ID Application certificate and provision notarization credentials in a protected release environment. Keep signing keys and credentials out of source control. Sign nested executables and the packaged application with the appropriate Developer ID, hardened runtime and reviewed entitlements; notarize the distribution, staple the result and verify it with Apple's tools on a clean Mac. Verify the helper's Bluetooth permission prompts and the bundled runtime after signing. Never disable Gatekeeper or remove quarantine as an update step. A separate credentialed test run is required before labeling packages signed or notarized.
