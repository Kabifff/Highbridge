# Highbridge features

Highbridge feature availability as of version 0.28.0 (January 2027). ✓ = has it, ◐ = partly, ✗ = not yet.

There is also a Windows app with most of these features (everything that doesn't need a phone's GPS, camera, sensors or Android Auto; voice messages and Reticulum stay on Android); see the README. Highbridge for the web (stpaulmesh.com/highbridge/web) covers connecting by USB or Bluetooth, chats, nodes and channels in the browser; see the README for what each browser supports.

## Meshtastic radio support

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
| Delete or leave a chat or channel, with or without its messages | ✓ | Press and hold a chat (Windows and Mac: right-click it), on Android, Windows, Mac, the web and iPhone. Leaving a channel takes it off the radio; a private chat you leave comes back when a new message arrives |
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

## MeshCore radio support

| Feature | Highbridge | Notes |
|---|---|---|
| Bluetooth and USB connection | ✓ | Wi-Fi companions too |
| WhisperOS radios (MeshCore-based firmware) | ✓ | Read and used like MeshCore companions; found by their Whisper- Bluetooth name and shown as WhisperOS |
| Contacts, direct messages, channels, delivery receipts | ✓ | Automatic retries, the last one flooding; mark not delivered when none get through |
| Hashtag (#) channels and private channels, QR sharing | ✓ | Reads MeshCore app channel links |
| Join an existing private channel by its name and secret key | ✓ | Android, Windows, Mac, the web and iPhone |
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
| Mesh simulation | ✓ | Six fictional nodes, bridge direction, private and public messages, packet loss, movement and battery drain. No radios required. |
| RF calculators | ✓ | Antenna dimensions, SWR, power, feedline loss, EIRP, path loss, Fresnel clearance, horizon and battery estimates |
| Ham net control | ✓ | Android and desktop. Keep a local UTC roster, flag pending traffic, copy CSV or open the QSO One live net directory in a browser. |
| Ham reference and contact logbook | ✓ | Maidenhead bearings and distances, phonetics, Q codes, local contacts and ADIF export |
| Node diagnostics | ✓ | Freeze a snapshot, filter by name, battery or signal and export CSV. Coordinates are opt-in. |
| Receive monitor | ✓ | Live signal chart and metadata export in JSONL. Start capture explicitly and stop it before exporting. |
| Hardware keyboard in Android chats | ✓ | Ctrl+B and Ctrl+I format text. Ctrl+Enter sends. Enter keeps its usual newline behavior. |
| Live packet log | ✓ | Type, route, repeaters, signal and size; Windows and Mac show type and route in the packet monitor |
| Noise floor chart | ✓ | Live, every 3 seconds |
| Repeater, room server and sensor history charts | ✓ | Battery, noise floor, signal, traffic and sensors, from saved status and telemetry answers; copy as CSV |

## Added in 0.18.0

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

## Added in 0.20.0

| Feature | Highbridge | Notes |
|---|---|---|
| Chat list filters: unread, channels, private chats | ✓ | Android, Windows, Mac and the web |
| Mark a chat unread | ✓ | Press and hold a chat (Windows and Mac: right-click it) |
| Full date and time on messages | ✓ | Settings › Chats |
| MeshCore: how many times a private message is tried, on a known path and when flooding | ✓ | 1 to 10 each, in Settings › Chats |
| MeshCore: stop the tries for a message | ✓ | From the message's menu while it waits for a receipt |
| Meshtastic: neighbor info, asked for and shown | ✓ | On the node's page; broadcasts are picked up too |
| Meshtastic: favorites and ignored nodes on another node | ✓ | Remote admin › Maintenance |
| Meshtastic channel links: add or replace | ✓ | Android, Windows and Mac; the link's own choice is shown |
| Satellite count and DOP with the phone's position | ✓ | Android, from the GPS's own readings |
| Phone GPS rests while still | ✓ | Android; checks every 5 minutes until the phone moves, on by default |
| Hops histogram | ✓ | Above the node list |
| Air Quality Index | ✓ | US AQI estimate from the latest PM2.5 or PM10 reading |
| Map filters: how a node was heard, and what kind it is | ✓ | Heard directly or through repeaters; repeaters and rooms or everyone else |
| Voltage charts start at 3 V | ✓ | |

## Calmer screens (0.20.0)

| What | Where |
|---|---|
| Settings fold to their headings, grouped, each saying what's set; search opens what it finds; Expand all | Android, Windows, Mac, web |
| Every part of a radio's settings folds; the jump bar opens the part it jumps to; a closed part with edits says "Unsaved changes" | Android, Windows, Mac |
| Radio page: the region list folds into one "Region" card | Android |
| Node page: actions on top, everything else folds | Android, Windows, Mac |
| Field tools in six groups, with search and the tools used last | Android (Windows and Mac: a grouped menu down the side of Tools) |
| Map: layers and node filters in one Filters menu | Android |
| Node list: less-used switches in one View menu | Android |
| Side menu in groups, with the websites folded away | Android |

## Meshtastic firmware 2.8 (alpha) features

What the 2.8.1 to 2.8.3 alpha firmware added for apps, and how Highbridge uses it (0.21.0). The protobufs match the Meshtastic definitions of 10 December 2026.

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

## Added in 0.21.0

| Feature | Highbridge | Notes |
|---|---|---|
| Pure black (OLED) theme | ✓ | Android, Windows, Mac and web; the Wear OS app is already black |
| Dew point | ✓ | Worked out from any node's temperature and humidity |
| MGRS and UTM grid references | ✓ | Node pages, the compass and the desktop grid tool, beside the Maidenhead grid square |
| Wi-Fi radio discovery and WebSocket connections | ✓ | See above |
| Mesh beacon invitations | ✓ | See above |

## Wardriving (0.21.0)

Wardriving records where your radio hears the mesh and where the mesh hears you, and shares it with the stpaulmesh.com coverage map if you choose. It's on Android only, since it needs the phone's GPS on the move.

| Feature | Highbridge | Notes |
|---|---|---|
| Modes | ✓ | Hybrid (asks nearby repeaters to answer, then pings, in turn), Active (pings), Passive (sends no messages), Trace (one repeater you pick) and Manual (Ping now). Meshtastic has Active, Passive and Manual |
| Ask repeaters in range to answer | ✓ | MeshCore discovery requests, zero hops, nothing flooded. Each answer gives both directions: how you heard the repeater and how it heard you. Needs MeshCore 1.10 or later on the radio and the repeaters |
| Trace to one repeater | ✓ | A direct trace by 1-, 2- or 4-byte id, both directions' signal; a missed trace stays on the phone as a grey mark |
| Repeats checked against your own ping | ✓ | Only repeats of the ping you just sent count, not other traffic on #wardriving |
| Anonymous pings | ✓ | By default a ping carries only a random tag, so people listening don't learn where you are; your position can be added |
| Interval and distance | ✓ | Every 15, 30 or 60 seconds (Meshtastic at most once a minute), after moving 25 to 250 m |
| Smart pinging | ✓ | Holds pings back in 300 m or 100 m squares that already answered within 1 to 90 days, and sends one as soon as you reach a square that hasn't; held-back pings show as yellow rings |
| Your vehicle's repeater | ✓ | Ignored by its id, so a repeater riding along doesn't make everywhere look covered; signals at −30 dBm or stronger are ignored too |
| Noise floor | ✓ | Read every 5 seconds (MeshCore), kept with every sample, shown against your quietest readings and graphed per session |
| Overheard traffic | ✓ | The best copy from each sender, written every 25 m or 30 seconds |
| Status | ✓ | Counts of pings, overheard, answers and traces, GPS accuracy, height, distance since the last ping, and the three best repeaters last time |
| Event log | ✓ | Every ping, answer and error with filters and search; copy it, or export the samples as CSV |
| Sessions | ✓ | Mode, length and counts, a live badge, show any past session on the map, noise floor graph, CSV export |
| Map | ✓ | Dots or grid squares, opacity, five palettes for colour blindness, lines to repeaters that share their position, and an arrow, car, bike, walker, boat or dog for you |
| Sounds | ✓ | Ping sent, an answer heard, radio lost (three beeps); off by default |
| Repeater nicknames | ✓ | Up to 8 characters, shown in the log and the best-heard list |
| Stops by itself | ✓ | After 30 minutes without moving; takes the #wardriving channel off the radio afterwards |
| Send to your own endpoint | ✓ | MeshCore samples, 50 at a time, as JSON in the format other wardriving maps accept, with an optional API key; your radio's short id only if you turn it on. Only what you record after setting the address is sent |
| Home privacy circle | ✓ | Nothing is recorded within 200, 400 or 800 m of home (already there) |

## Software radio (0.23.0)

Works with an RTL-SDR, HackRF or Airspy on the phone's USB port. It only receives. Android only for now. Cellular, encrypted and private pager traffic is not decoded.

| Feature | Highbridge | Notes |
|---|---|---|
| RTL-SDR Blog V3 and V4 | ✓ | Built-in drivers, with shortwave on both (direct sampling on V3, upconverter on V4) and antenna power. Other RTL2832U dongles with an R820T, R820T2, R860 or R828D tuner should work too |
| HackRF One and Pro | ✓ | Built-in driver, 1 MHz to 6 GHz, with antenna power. Highbridge sets the gain itself, as the HackRF has no automatic gain. Receive only, and the front amplifier stays off because strong signals can damage it |
| HackRF with PortaPack Mayhem | ✓ | Highbridge puts it in HackRF mode by itself; press its reset button to go back to Mayhem. If that doesn't work, choose HackRF on its own menu |
| Airspy R2 and Mini | ✓ | Built-in driver, 24 to 1750 MHz, with antenna power. No shortwave |
| Receiver over the network | ✓ | Any rtl_tcp server |
| Listening | ✓ | Broadcast FM (mono), narrow FM, AM, USB, LSB and CW, with squelch, gain, ppm correction, bookmarks and WAV recording; goes on with the screen off |
| Spectrum and waterfall | ✓ | Up to 1.9 MHz wide, tap to tune, zoom to 16× |
| Scanning | ✓ | Ready-made ranges or your bookmarks; stops on a signal, waits for a reply, moves on |
| Aircraft (ADS-B) | ✓ | List and map: call sign, altitude, speed, heading, emergency codes |
| Ships (AIS) | ✓ | List and map, both channels at once |
| APRS without a TNC | ✓ | Receive only; heard stations are shown on the map and nothing is passed to the internet |
| Weather radio alerts (SAME) | ✓ | Notifications by county, with weekly tests off by default. An extra, not a replacement for phone alerts |
| Wireless sensors | ◐ | Acurite Tower, LaCrosse TX141TH, Ambient Weather WH31, Fine Offset WH65 and Nexus types |
| Mesh band check | ✓ | How much of the time each part of the 915, 868 or 433 MHz band is in use, and the quietest places |
| Decoding LoRa messages | ✗ | |
| Other receivers (Airspy HF+, SDRplay) | ✗ | Each needs its own driver behind the same interface (`sdr/…/SdrSource.kt`) |
| This phone's own radios | ✓ | Wi-Fi networks and crowding, Bluetooth signal finder, cell towers, GPS satellites. Android doesn't give apps the raw signal |

## Mesh check-up and planning

Tests of a MeshCore radio and the mesh around it (Field tools › Mesh check-up; Tools on Windows, Mac, the web and iPhone), and planning over real terrain (Android, Windows and Mac). Pings and traces go only through the repeaters they name; only the message test floods.

| Feature | Highbridge | Notes |
|---|---|---|
| What's wrong? | ✓ | Pick a problem ("Why didn't my message get through?", "Nobody hears me", "Is a repeater down, or is it me?") and the right tests run, with a plain answer; earlier checks are kept |
| Radio check | ✓ | Frequency, bandwidth, spreading factor and coding rate against your area's preset, and one button to match it after a confirmation |
| Station score | ✓ | Out of 100, from real answers in both directions, with the one change that would help most |
| Who's in range | ✓ | MeshCore discovery on demand (firmware 1.10 or later) |
| Ping, path trace, signal sweep | ✓ | Signal both ways to one repeater, on every hop of a path out and back, or to every repeater within a radius |
| Message test | ✓ | Which repeaters pass a message on and by what route; with a mesh analyzer, which stations heard it and how far away |
| Repeater check | ✓ | Battery, noise, airtime, queue and traffic explained; neighbours gained and lost, and settings advice, with the admin password. Read only |
| Live traffic | ✓ | Packet types, how busy the channel is, and which repeaters carry your messages |
| Find by signal | ✓ | Warmer or colder as you move; a beep and a direction rose on Android |
| Site planner | ✓ | Scores a place by reach, separate sites and directions; finds a better spot nearby or a spot for a relay, compares two places, saves plans and exports PDF. An estimate from ground heights: buildings and trees aren't in it |
| Horizon view | ✓ | The skyline out to 40 km and the repeaters above it, over the camera on Android |
| Mesh health | ✓ | Which repeaters are online, their links, who hears them and two weeks of history, also on the map; needs the address of a CoreScope analyzer |
| Alerts for watched repeaters | ✓ | One when a repeater goes quiet (6 to 48 hours) and one when it's back. Checked every half hour: on Android in the background, on Windows and Mac while Highbridge runs |

## Trips, field kit and radio backups

On Android, Windows and Mac; not in the web version. The ideas come from [MeshKit](https://github.com/thebitstick/meshkit) and the NOTORYX apps, and check-ins and code words use the NOTORYX formats so those apps can read them.

| Feature | Highbridge | Notes |
|---|---|---|
| Trip plan and check-ins | ✓ | Up to 6 people, reminders, overdue alerts, "Are you OK?" and a log kept on the device. Only an SOS you started is ever sent by itself |
| Repeating SOS | ✓ | Every 5 minutes at first, then further apart, until someone answers or 24 hours pass. Only while Highbridge is open and a radio is connected |
| Field reports | ✓ | SALUTE, 9-line and hazard, split into numbered messages that fit |
| Code words | ✓ | A ten-letter word stands for 0 to 9, with words for certain days. Not encryption, and refused on a Meshtastic radio in ham mode |
| Checklists, node notes and tags, read aloud | ✓ | Reading aloud uses the device's own voice |
| Map files | ✓ | Opens KML, GeoJSON and GPX places; saves KML and GeoJSON. Lines and areas aren't brought in |
| Network scan | ✓ | MeshCore: listens on each preset, sends nothing, and puts the radio's settings back, also after the app was closed midway |
| Name and ID check | ✓ | Names that copy a favorite's, repeaters that share a 1- to 3-byte ID, and free IDs |
| Battery watch | ✓ | Which nodes are low or falling, from a week of voltages |
| Carry over name and location | ✓ | To new firmware or another radio. Channels, keys and messages don't carry over |
| Back up, restore and erase ESP32 radios | ✓ | The whole flash over USB, checked by MD5. The copy holds private keys |
| Back up and restore nRF52 radios | ✓ | The firmware only, from the bootloader's drive. Windows and Mac refuse a backup from another board when the drive shows its name; Android can't check |
| nRF52 update packages over USB | ✓ | Through the bootloader's serial port |
| Your own firmware sources | ✓ | MeshCore builds from GitHub repositories you add. Release lists are kept for 30 days for use without internet |
| Erase an nRF52 radio's settings | ✗ | Needs a separate erase tool for each Bluetooth stack version |

## Still to come

| Feature | Highbridge | Notes |
|---|---|---|
| Find Meshtastic meshes nearby before setup | ✗ | The network scan does this for MeshCore. Needs radio firmware support: today a Meshtastic radio restarts on every preset change and only passes on packets it can decode |
| Connecting over the firmware's WebSocket phone API | ✗ | Meshtastic 2.8; waiting for the protocol to settle |
| DMShell remote terminal | ✗ | A new Meshtastic module; waiting for its protocol to be published |
| Message translation on the device | ✗ | F-Droid builds cannot include Google's on-device translator |
| Live Update notification for a tracked node | ✗ | Android 16 |
| MeshCore buzzer alerts switch | ✗ | Companion firmware 1.19 |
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

## Ham radio features

| Feature | Highbridge | Notes |
|---|---|---|
| Meshtastic licensed (ham) mode | ✓ | Plus automatic station ID every 10 minutes while transmitting |
| APRS over the internet (APRS-IS) | ✓ | Stations near you on the map, two-way messaging with acknowledgements |
| APRS through a KISS TNC | ✓ | Bluetooth LE (BLE KISS API), classic Bluetooth, USB, or TCP (Direwolf); KISS or TNC2 text |
| LoRa APRS | ✓ | Through a tracker or iGate running LoRa APRS firmware, as its TNC |
| APRS positions: plain, compressed and Mic-E; objects and items | ✓ | |
| Position beacons, status, map symbols | ✓ | |
| Mesh ⇄ APRS gateway with call sign registration | ✓ | Only registered licensed users reach APRS |
| Maidenhead grid squares | ✓ | You (updated as you move), nodes and the compass |
| Hide the West Seventh picture on Chats | ✓ | Android, Windows, Mac, web and iPhone |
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
| Check for updates at startup, on a schedule or by hand, verified with SHA-256 (GitHub builds, Windows and Mac) | ✓ |
| Portable Windows edition (PortableApps.com format) | ✓ |
| Location precision for everything you share | ✓ |
| GPS track recording (a point per 10 m moved), GPX export | ✓ |
| Encrypted backup and restore | ✓ |
| Runs in a web browser with nothing to install: USB in Firefox and Chromium browsers, Bluetooth in Chromium browsers | ◐ Chats, nodes and channels at stpaulmesh.com/highbridge/web |

## Additional Highbridge features

Bridge between Meshtastic and MeshCore (and Reticulum): any number of channel pairs, private ones
included, and private messages passed on with @Name; wardriving with a live public coverage
map on stpaulmesh.com, airtime limits per region, Reticulum/LXMF and NomadNet pages (full edition),
Morse keyer, check-in and SOS, power profiles, duress PIN.

## Using the radio and net tools

- **Tools → Ham radio → Net control** saves check-ins to `net-roster.json` on this device. Mark traffic when a station has a message for the net, then clear the flag after handling it. Copy the roster as CSV before starting another net. The [QSO One directory](https://qso1.net/nets) opens in your browser only when requested. Use **Log QSO** after a two-way contact to copy the call sign and check-in time to your local logbook. Confirm the frequency and mode. You can export DMR, M17, D-STAR, C4FM and FreeDV contacts as ADIF digital voice submodes.
- **Favorite nets** stores weekly UTC schedules in `favorite-nets.json`. Save a frequency, AllStarLink or EchoLink node, DMR talkgroup or M17 reflector. Directory buttons open in the browser. Highbridge does not connect to voice gateways or transmit audio. Import the exported calendar event for a ten-minute reminder. Calendar apps control notification delivery. Removing a favorite leaves imported events intact.
- **Map → Station list** on Android opens the filtered stations by name. Tap a group to zoom or turn off grouping in the map menu. The home-screen widget follows day and night colors and uses system colors and corner radius on Android 12 and newer.
- **Separate map window** in the desktop tray opens a second map. Pin it above other windows or keep the display awake on Windows and macOS. Minimizing the map releases the wake request. Locking Highbridge closes the map.
- Desktop MQTT can use OS root certificates in addition to Java defaults on Windows, on macOS runtimes with KeychainStore-ROOT, and on Linux with a supported CA bundle. An explicit Java trust store takes precedence. This applies only to MQTT.
- Firmware installation shows transfer progress and troubleshooting tips for USB, UF2 or Bluetooth packages. Verify the board and version after reconnecting. **Nightly firmware** loads experimental Meshtastic builds only when you choose that source. The nightly index has no per-file digest. Use stable releases for field deployments.
- Android TV and Google TV have a remote-friendly home menu. Select a section with the directional pad and return with Back. Maps, scanning and device pairing still depend on available hardware and input methods.
- Connected Meshtastic radios on Android have shortcuts for region and firmware. Saved plans created from a repeater retain its identifier alongside the coordinates and score. Long-press two places on the Android map to set path endpoints. Select **Check path and find a relay** to request terrain and see the direct profile and relay estimate.
- VOC and NOx scales show the current reading with a separate expandable legend for each gas. Their relative indexes are separate from particulate AQI.
- Favorite nets show local start times and a countdown in the final ten minutes. The one-hour scheduled window comes from your saved timetable. Use **Find nets** for the network’s QSO One directory to check live status or **Copy destination** to use the number in your radio client.
- Choose M17 when adding a favorite and select **Search M17 reflectors online** to fetch the M17 Project host list on request. Search locally by code, name or country, then choose a module. Directory data comes from DVRef via the M17 Project under CC BY 4.0.
- Channel QR codes contain private keys. On Android and desktop, save a square 30 mm PDF label and print at actual size. On web, export a PNG. On iPhone, copy the QR image to the clipboard. Share only with trusted recipients.
- **Meshtastic channels** respect the radio mute flag for ordinary Android and desktop alerts. Muting leaves received messages in chat. SOS alerts still use the safety settings. With new-contact notices enabled, new Meshtastic nodes discovered after the initial radio sync share one notice per ten-second window.
- **Radio settings** warn when the connected device is in transparent modem mode. On signing-capable firmware, licensed-mode details explain the limits of identity signatures.
- **Sensor readings** show VOC and NOx index bands alongside the numbers. These relative gas indexes are separate from the particulate AQI estimate.
- **QR sharing** can include a PNG and link on Android. Use the Android print dialog or save a PNG on desktop. Only share a private channel QR with trusted recipients. Its image contains the same access information as its link.
- **Firmware installation** includes a preparation checklist. A checked item records your own confirmation. Reconnect to verify the installed version after restart.
