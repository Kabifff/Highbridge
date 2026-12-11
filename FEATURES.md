# Highbridge feature comparison

How Highbridge compares with the official Meshtastic and MeshCore apps,
as of version 0.20.0 (December 2026). ✓ = has it, ◐ = partly, ✗ = not yet.

There is also a Windows app with most of these features (everything that doesn't need a phone's GPS, camera, sensors or Android Auto; voice messages and Reticulum stay on Android); see the README. Highbridge for the web (stpaulmesh.com/highbridge/web) covers connecting by USB or Bluetooth, chats, nodes and channels in the browser; see the README for what each browser supports.

## Meshtastic (official Android app)

| Feature | Highbridge | Notes |
|---|---|---|
| Bluetooth, USB and Wi-Fi/TCP connection | ✓ | Wi-Fi uses the radio's network API (port 4403) |
| Channels, direct messages, delivery receipts | ✓ | |
| Replies and emoji reactions | ✓ | Every emoji, with search, skin tones and recent picks |
| @mentions with name suggestions | ✓ | Windows too |
| Quick replies / canned messages | ✓ | Radio canned messages editable too |
| Message search, resend failed, delete | ✓ | |
| Notifications: every kind customizable (DMs, channels, mentions, SOS, geofences, waypoints, automations), per-chat level and sound, quiet hours, lock-screen privacy, reply and mark read from the notification | ✓ | |
| Node list, favorites, ignore (synced to radio) | ✓ | |
| Node detail: signal, hops, battery, altitude, telemetry graphs | ✓ | Battery, voltage, channel use, temperature |
| Every sensor reading | ✓ | Air quality (PM1.0 to PM10, CO₂, VOC, NOx, formaldehyde), light and UV, wind, rain, soil moisture and temperature, soil and water chemistry, lightning, radiation, weight, distance, temperature probes, analog inputs, power channels, heart rate and blood oxygen; the newest of each on the node's page |
| Your own names for nodes | ✓ | Only on your device; the node keeps its own name on the mesh, shown on its page |
| Pinned chats | ✓ | Press and hold a chat (Windows and Mac: its ⋮ menu) |
| Swipe a message to reply | ✓ | Android |
| Traceroute and traceroute history | ✓ | Also drawn on the map; start one from any message |
| Map: nodes, waypoints (send, receive, delete), offline areas | ✓ | Street, topo, USGS topo, satellite, hybrid, terrain, water, night, .mbtiles |
| Range test, with heatmap | ✓ | |
| Telemetry: device, environment, power | ✓ | Settings and readings |
| Radio settings: region, preset, hops, power | ✓ | Plus custom bandwidth, spreading factor and coding rate, frequency slot and override, crystal correction, duty cycle, boosted gain, receive amplifier, ignored nodes, MQTT flags |
| Every device, position, power, network, display, Bluetooth and security setting | ✓ | Owner names and unmessageable flag, fixed position, time zone from the phone, static IP, touchscreen (MUI) settings, admin keys, managed mode, signed-packet policy, private key backup and replacement |
| Modules: MQTT (with map report), telemetry, neighbor info, store & forward, range test, external notification and ringtone, detection sensor, paxcounter, canned messages, serial, audio, remote hardware pins, ambient lighting, status message, traffic management, TAK, mesh beacon | ✓ | Every setting of each, arranged Highbridge's way with a jump bar |
| Channel options: uplink, downlink, position precision, mute | ✓ | |
| Backup on the radio, set its clock, bootloader mode | ✓ | |
| MQTT client proxy (radio uses the phone's internet) | ✓ | The phone relays to the broker set on the radio |
| Licensed (ham) mode | ✓ | |
| Restart, shut down, node list reset, factory reset | ✓ | |
| Remote admin of other nodes | ✓ | Every setting, read part by part; needs your key in that node's admin keys |
| Firmware update | ✓ | USB (UF2, ESP32 serial), nRF52 Bluetooth DFU, ESP32 over Wi-Fi or Bluetooth, release checker; installs on the page it downloads on, explains each file and marks the best match for your radio |
| Export (CSV) | ✓ | Messages |
| Export and import radio config (.cfg DeviceProfile) | ✓ | Same format as the official apps |
| TAK integration | ◐ | ATAK position bridge (CoT over UDP) |
| Home-screen widget | ✓ | Radios, unread, check-in, SOS |
| Android Auto | ✓ | Messages read aloud and answered by voice |
| Translations | ◐ | Spanish and Norwegian for most screens; a few messages stay in English |
| Bug reports from the app | ✓ | Sent to the developer, or through your own email app |
| Crash, freeze and problem reports | ✓ | Saved when they happen and sent after you say so (once, or always), with the error, the app's state and its recent activity, never anything personal; Wear OS crashes go through the phone |

## MeshCore (official companion app)

| Feature | Highbridge | Notes |
|---|---|---|
| Bluetooth and USB connection | ✓ | Wi-Fi companions too |
| WhisperOS radios (MeshCore-based firmware) | ✓ | Read and used like MeshCore companions; found by their Whisper- Bluetooth name and shown as WhisperOS |
| Contacts, direct messages, channels, delivery receipts | ✓ | Automatic retries, the last one flooding; mark not delivered when none get through |
| Hashtag (#) channels and private channels, QR sharing | ✓ | Reads MeshCore app channel links |
| Contact QR codes: share yours, scan others | ✓ | |
| Zero-hop and flood adverts | ✓ | |
| Repeater and room server login, status, remote commands | ✓ | Room server posts show who wrote them |
| Repeater, room server and sensor management | ✓ | Health, every setting (name, position, owner info, radio, path hash size, forwarding limits, loop detection, delays, adverts, passwords, read-only rooms, battery multiplier), clock, power saving, identity, neighbours, access list, regions and a command line |
| Path reset and path editing, trace path | ✓ | Trace from any message too |
| Telemetry requests | ✓ | Cayenne LPP: battery, temperature, humidity, pressure, and every other sensor type (light, current, power, energy, distance, analog and digital pins and more), each sensor channel separately |
| Delete old channel messages automatically | ✓ | Keep them 1 day to a year, or forever; direct messages and pinned chats are kept |
| Radio presets, power, regions (frequency bands) | ✓ | The same preset list as the MeshCore app, including the path hash size some presets set; region scope too |
| Default path hash size (1, 2 or 3 bytes) | ✓ | Shown with the hop limit each size allows |
| Radio name and every companion setting | ✓ | Custom frequency, bandwidth, spreading factor and coding rate, client repeat, position sharing, auto-add rules, telemetry sharing, extra delivery receipts, path hash size, default region, Bluetooth PIN, clock and time zone, Wi-Fi, tuning, front-end gain, statistics, identity export and import, command line, clearing contacts, shut down and factory reset |
| Per-contact favorites, telemetry and command-line permissions | ✓ | |
| Discover screen (recent adverts) | ✓ | With one-tap Add |
| @mentions, per-channel notification levels | ✓ | |
| Import/export radio configuration | ✓ | Choose the parts: name, radio, position, sharing and path size, auto-add, channels, region, contacts, identity |
| Message options | ✓ | Drafts, open at first unread, cursor in the message box, keep screen on, hops and path hash size on messages, keys in the node list, radio clock for timestamps |
| Notifications for room posts, new contacts and a full contact list | ✓ | |
| Antenna coverage prediction tool | ✓ | Link budget, radio horizon, Okumura-Hata; plus measured coverage via wardriving |
| Map of contacts | ✓ | |
| Emoji reactions other MeshCore apps understand | ✓ | Channels, private chats and room servers; a reaction that arrives before its message waits for it |
| Repeats heard for your channel messages | ✓ | Which repeaters passed it on, with signal; received messages list each route they took |
| Link previews, pictures and GIFs from links | ✓ | Off until you turn it on; secure links only, never your own network's devices |
| Places in messages | ✓ | Coordinates, geo: and map links show the distance and open on the map |
| Block contacts and channel senders | ✓ | On every network; unblock in Settings |
| Live packet log | ✓ | Type, route, repeaters, signal and size; Windows and Mac show type and route in the packet monitor |
| Noise floor chart | ✓ | Live, every 3 seconds |
| Repeater, room server and sensor history charts | ✓ | Battery, noise floor, signal, traffic and sensors, from saved status and telemetry answers; copy as CSV |

## From other free mesh apps

Found in the official Meshtastic and MeshCore apps and other free apps (December 2026), and added in 0.18.0.

| Feature | Highbridge | Notes |
|---|---|---|
| The relay node a message came through, in its details | ✓ | Meshtastic; named when Highbridge knows the node |
| Share channels and contacts by NFC tag | ✓ | Android; writes the same link as the QR code to a tag, and a phone that taps it gets the same offer |
| Search in Settings | ✓ | Android, Windows and Mac |
| Compact node list | ✓ | One line per node |
| Message formatting | ✓ | **bold**, *italic*, ~~strikethrough~~ and `code`, with buttons above the message box |
| Map opacity | ✓ | Fades the map so nodes, lines and coverage stand out |
| Firmware lockdown mode | ✓ | Meshtastic firmware that supports it; turning it on needs the passphrase twice and two confirmations, because on some radios it locks the debug port for good |
| Node list export (JSON) | ✓ | Next to the CSV export |
| Quick Settings tile to connect a radio | ✓ | Android; Windows and Mac have "Connect" for the last radio in the tray menu |
| Contact groups | ✓ | Only on your device; filter the node list by group |
| Who is in a channel | ✓ | People heard there, from the messages on your device |
| Ping with a chosen size | ✓ | From a node's page |
| MeshCore contacts export and import (JSON) | ✓ | Same file format as the MeshCore app |
| Low-battery and node-gone-quiet alerts | ✓ | Automation templates; a node's battery dropping below a level, or a node not heard for a while |
| French and German | ✓ | Along with English, Spanish and Norwegian |

## Meshtastic firmware 2.8 (alpha) features

What the 2.8.1 to 2.8.3 alpha firmware added for apps, and how Highbridge uses it (0.20.0). The protobufs match the Meshtastic definitions of 10 December 2026.

| Feature | Highbridge | Notes |
|---|---|---|
| Screen mirroring | ✓ | Android, Windows and Mac: the radio's own screen, live or one picture at a time, with its buttons (arrow keys, Enter and Esc on a computer), touch on touchscreen radios, and typing on keyboard radios; monochrome, colour-tinted and colour screens |
| WebSocket API (`/api/v1/ws`) | ✓ | Android, Windows and Mac by `ws://` or `wss://`; the web version by `wss://` after accepting the radio's certificate once |
| Finding Wi-Fi radios (mDNS) | ✓ | Android and Windows/Mac list Meshtastic radios that announce themselves on the network |
| Mesh beacons | ✓ | Beacons the radio hears are shown with their message; join the channel they offer, or move the radio to their region, preset and slot after a confirmation |
| Refusals answered with a reason | ✓ | Rate-limited sends, refused admin changes, missing keys and airtime limits are explained in plain words |
| Keyboard backlight | ✓ | Off, with the screen, or while typing |
| Bluetooth address and nRF52 bootloader version | ✓ | On the radio's overview, with a note when the bootloader is older than 2.6.0 |
| Screen description | ✓ | Size and type (OLED, colour, e-ink) on the overview |
| Range Test module removed from firmware | ✓ | Highbridge's range test sends its own test messages, so it keeps working on 2.8 |
| Receive amplifier Automatic, transparent mode, signed-packet policy, mesh beacon settings, traffic rules | ✓ | Already in 0.18 and 0.19 |
| Private waypoints and privacy zones (`local_only`, `inside_position_precision`) | ✗ | In the protobufs, but no firmware acts on them yet; Highbridge won't send them until one does, so a "private" pin can't go out on the air by mistake |
| Battery voltage curve (`power.ocv`) | ✗ | Same: defined, not yet read by any firmware |
| TAK GeoChat | ✗ | Highbridge bridges ATAK positions; TAK chat is not carried yet |

## From other free mesh apps (0.20.0)

Compared with twenty of the most-used free Meshtastic and MeshCore apps (December 2026): the official apps, web clients, desktop monitors and dashboards, command-line tools, search-and-rescue and team apps, and coverage mappers. Most of what they offer was already here; these were missing.

| Feature | Highbridge | Notes |
|---|---|---|
| Pure black (OLED) theme | ✓ | Android, Windows, Mac and web; the Wear OS app is already black |
| Unread filter in the chat list | ✓ | Android, Windows, Mac and web |
| Dew point | ✓ | Worked out from any node's temperature and humidity |
| MGRS and UTM grid references | ✓ | Node pages, the compass and the desktop grid tool, beside the Maidenhead grid square |
| Wi-Fi radio discovery and WebSocket connections | ✓ | See above |
| Mesh beacon invitations | ✓ | See above |

## Still to come

| Feature | Highbridge | Notes |
|---|---|---|
| Find meshes nearby before setup | ✗ | Needs radio firmware support: today a Meshtastic radio restarts on every preset change and only passes on packets it can decode |
| More languages | ◐ | English, Spanish, Norwegian, French and German today |

## Field, mapping and media features

| Feature | Highbridge | Notes |
|---|---|---|
| Voice over LoRa | ✓ | Codec2 voice messages, and live push-to-talk (1-second blocks, best on fast presets) |
| Photos over LoRa with progress | ✓ | |
| Geofences with mesh alerts | ✓ | Circle, polygon |
| Trail drift alerts | ✓ | "Trail" geofence around a route |
| Trail history | ✓ | GPX tracks |
| Offline maps | ✓ | |
| Approved/trusted nodes filter | ✓ | Favorites filter on map and node list |
| Bearing and distance to a node | ✓ | Compass screen |
| Elevation difference to a node | ✓ | Node page and compass |
| Topology view | ✓ | |
| Live group location on a map | ✓ | |
| Signal coverage heatmap | ✓ | Range test heatmap and wardriving coverage |
| Weather forecasting | ✓ | Barometer trend (Zambretti) |
| Meshtastic and MeshCore on one map | ✓ | Plus Reticulum in the full edition |
| AR landmark identification | ◐ | Peaks, towers and viewpoints from OpenStreetMap, kept for offline use where you've been; not a 1.9 million-feature offline database |
| AR view of nodes and pins, AR waypoint drop | ✓ | |
| Map views | ✓ | 9, including hybrid and terrain, plus the AR view |

## Ham radio features in other mesh apps

| Feature | Highbridge | Notes |
|---|---|---|
| Meshtastic licensed (ham) mode | ✓ | Plus automatic station ID every 10 minutes while transmitting |
| APRS over the internet (APRS-IS) | ✓ | Stations near you on the map, two-way messaging with acknowledgements |
| APRS through a KISS TNC | ✓ | Bluetooth LE (BLE KISS API), classic Bluetooth, USB, or TCP (Direwolf); KISS or TNC2 text |
| LoRa APRS | ✓ | Through a tracker or iGate running LoRa APRS firmware, as its TNC |
| APRS positions: plain, compressed and Mic-E; objects and items | ✓ | |
| Position beacons, status, map symbols | ✓ | |
| Mesh ⇄ APRS gateway with call sign registration (like aprstastic) | ✓ | Only registered licensed users reach APRS |
| Maidenhead grid squares | ✓ | You, nodes and the compass |
| Call sign lookup | ✓ | callook.info (FCC) and HamDB |
| MeshCom | ✗ | Its own ham mesh network, mostly in Europe |

## Also included, free

| Feature | Highbridge |
|---|---|
| Rangefinder (distance and height with the camera) | ✓ |
| 12 accent color themes | ✓ |
| RTTTL ringtone library, send a tune to the radio | ✓ |
| Automations and scheduled broadcasts | ✓ |
| Webhooks and IFTTT | ✓ |
| Watch app | ✓ Wear OS (Google Play edition) |
| Line of sight over terrain, with Fresnel zone | ✓ |
| Word suggestions, learned from your own chats on the phone | ✓ |
| Morse code: translator, playback as sound, flashlight or vibration, on-screen key with sidetone | ✓ Windows too, keyed with the keyboard or mouse |
| Phone buttons with new jobs: Morse key or paddles, back, open a screen, check-in or SOS on a hold | ✓ |
| Five GPS modes, from Fast to Ultra Eco | ✓ Follows the phone's battery saver |
| Battery gauge per radio: power source, charging, corrected level, time to full | ✓ |
| One-tap power plans for Meshtastic and MeshCore radios, automatic low-battery switch | ✓ |
| Check for updates, verified with SHA-256 (GitHub builds and Windows) | ✓ |
| Portable Windows edition (PortableApps.com format) | ✓ |
| Location precision for everything you share | ✓ |
| GPS track recording (a point per 10 m moved), GPX export | ✓ |
| Encrypted backup and restore | ✓ |
| Runs in a web browser with nothing to install: USB in Firefox and Chromium browsers, Bluetooth in Chromium browsers | ◐ Chats, nodes and channels at stpaulmesh.com/highbridge/web |

## Only in Highbridge

Bridge between Meshtastic and MeshCore (and Reticulum): any number of channel pairs, private ones
included, and private messages passed on with @Name; wardriving with a live public coverage
map on stpaulmesh.com, airtime limits per region, Reticulum/LXMF and NomadNet pages (full edition),
Morse keyer, check-in and SOS, power profiles, duress PIN.
