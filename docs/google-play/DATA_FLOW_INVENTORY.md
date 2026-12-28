# Highbridge data-flow inventory (Play edition, 0.22.3)

This inventory comes from the source code in this repository (Highbridge Lite, built with `-Phb.play=true`). It lists
everything that can leave the phone. "Trigger" says what has to happen first. Nothing in this table runs at first launch.

Server-side behaviour (what stpaulmesh.com keeps, logs or forwards) is **not visible in this repository**. Where it
matters, it is marked **Developer to confirm**.

## 1. Developer-operated endpoints (stpaulmesh.com)

| Flow | Endpoint | Trigger | Data sent | Encryption | Code |
|---|---|---|---|---|---|
| Coverage sharing | `POST https://stpaulmesh.com/api/coverage/{meshtastic,meshcore}` | Wardriving running **and** "Share with the stpaulmesh.com map" on **and** consent version ≥ 2 (`Wardriver.shareAllowed`) | Per sample: time, lat/lon rounded to 1e-4° (~11 m), sample kind, heard flag, SNR, RSSI. No names, node IDs or device IDs. Samples inside the home privacy circle are never sent (`Wardriver.insideCircle`, checked at record and send time). User-Agent `Highbridge-Android`. | HTTPS | `radio/Wardriver.kt` (upload loop) |
| Bug report | `POST https://stpaulmesh.com/api/highbridge/bug` | User fills in the bug report form and taps send | Title, details, steps, optional email (only if typed), diagnostics (app version, Android version, device model, radio types), optional redacted radio log (only if ticked), recent screen names | HTTPS | `ui/BugReport.kt` |
| Crash / freeze reports | same endpoint | Policy **Ask me first** (default): only after the user taps send. **Send automatically**: user-chosen. **Don't make reports**: nothing is made. | Stack trace and diagnostics scrubbed by `Scrub` (keys, emails, positions, passwords, message text removed) | HTTPS | `ui/CrashReports.kt` |
| Watch crash reports | Watch → phone (Data Layer), then the same endpoint | Watch app crash. The phone applies its own crash policy (`AndroidReports.fromWatch`); OFF discards the report | Same as above, scrubbed on the phone | Data Layer (encrypted by Google Play services), then HTTPS | `wear/...`, `ui/AndroidReports.kt` |

**Developer to confirm:** retention at stpaulmesh.com and at its email provider (the privacy policy names Resend), whether web
server or Cloudflare logs keep IP addresses, and how long. The public privacy policy says coverage data is stored only as
~150 m square totals with no IP addresses, and that bug reports are emailed and "nothing is kept". The app cannot show whether
that is true.

## 2. Abuse reports (user's own email app)

| Flow | Destination | Trigger | Data | Code |
|---|---|---|---|---|
| Report a user/message | `mailto:` to `bugs@stpaulmesh.com` (`Terms.REPORT_TO`), opened in the user's email app | User picks Report, a category and taps "Open in email app" after seeing a preview of the exact text | Category, network, sender ID and display name, optionally the single message text (≤300 chars) and time, optional explanation and contact email, app version | `ui/Policy.kt` (`AbuseReport`) |

Highbridge itself uploads nothing for a report. Conversations, location, keys, photos and voice are never attached.
**Developer to confirm:** a monitored inbox for abuse and child-safety reports. `bugs@` is used because no other
address could be verified from the repository.

## 3. Third-party services contacted by the phone

| Service | Host | Trigger | Data the service receives |
|---|---|---|---|
| Map tiles | OSM (MAPNIK), OpenTopoMap, USGS (osmdroid tile sources) | Opening a map | IP address, tile coordinates for the area being viewed, User-Agent |
| Elevation | `api.open-meteo.com/v1/elevation` | Line-of-sight / coverage prediction tool | Coordinates of the points on the path (may include the user's position), IP |
| Ground heights | `s3.amazonaws.com/elevation-tiles-prod` | Site planner / horizon view | IP, map-tile numbers for the area planned (roughly 40 km around the chosen place) |
| Mesh analyzer | User-entered CoreScope address | Opening Mesh health; every 30 minutes while repeaters are watched; after a message test | IP, public keys of repeaters looked up or watched, the content hash of test messages. No position, no message text |
| Landmarks | `overpass-api.de` | AR view of landmarks | Bounding box around the user's position, IP |
| Call sign lookup | `api.hamdb.org`, `callook.info` | Looking up a call sign | The call sign, IP |
| Firmware and update checks | `api.github.com`, GitHub release downloads, `flasher.meshtastic.org`, MeshCore flasher | Firmware screen / release checks | IP, requested release |
| Link previews | Any site linked in a message | "Link previews" switch on (Privacy and data) and a message containing a link | IP, the URL |
| MQTT | `mqtt.meshtastic.org` by default, or a user-configured server | User turns on MQTT client proxy on the radio | Whatever the radio's MQTT settings uplink: channel messages, node info, positions. TLS optional (server-dependent) |
| APRS-IS | `rotate.aprs2.net:14580` (or user server) | User turns on APRS-IS and sets a call sign | Call sign, passcode, position beacons, APRS messages. **Plain TCP, public by design** |
| Webhooks | User-entered URL; `https` required except private LAN addresses (`Automations.allowedWebhookUrl`) | A user-created automation rule fires | Rule name, trigger, sender name, message text (private-message text replaced unless the rule watches only that chat), network, conversation key, time |
| IFTTT | `maker.ifttt.com` | A user-created IFTTT rule fires | value1–3 = sender, text (same private-message redaction), network; the user's IFTTT key in the URL |
| Custom coverage endpoint | User-entered `https` URL | User saves the endpoint and confirms the disclosure dialog (`wdFwdConfirmed`) | MeshCore wardriving samples: position, time, signal, noise, repeater IDs, optionally the radio's short ID; X-API-Key if set. Samples inside the home circle are not sent |

## 4. Local radio and device links (no internet)

| Link | Data |
|---|---|
| Bluetooth LE / USB / Wi-Fi to the user's own radio | Messages, settings, optionally the phone's position (Share position with mesh) |
| LoRa radio broadcast (by the radio) | Messages, name, node ID, position if shared. Receivable by anyone in range; public channels are unencrypted or use widely known keys |
| Wear OS Data Layer to the paired watch | Recent chats (blocked senders filtered out), radio status; replies, check-ins and SOS from the watch |
| ATAK UDP multicast on the local network | Node positions (when the ATAK bridge is on) |
| ESP32 OTA over local Wi-Fi | Firmware image to the user's radio |

## 5. Stored only on the phone

Messages, contacts, nodes, channel keys, tracks, wardriving logs, settings, saved crash reports, block list and terms
acceptance live in app-private storage (Room database and DataStore/SharedPreferences). `android:allowBackup="false"`, so
Android cloud backup is off. The user's own encrypted backup (password-protected, user-initiated export) is unchanged.
"Erase everything" (Privacy and data) calls `wipeEverything()`.

## 6. Not present

No advertising SDKs, analytics SDKs, Firebase, crash-reporting SDKs, account systems or device identifiers (advertising ID,
Android ID) are sent anywhere. The Play build contains no self-update code: the `selfupdate` manifest
(`REQUEST_INSTALL_PACKAGES`) is merged only when neither `hb.play` nor `hb.liteOnly` is set, and `BuildConfig.SELF_UPDATE` is false.
