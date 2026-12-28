# Highbridge Privacy Policy (draft for 0.22.3)

> **Draft for the developer.** This replaces the published policy at https://stpaulmesh.com/highbridge-privacy once the
> statements marked **[CONFIRM]** have been checked against the real server, email provider and hosting setup. Do not
> publish a [CONFIRM] statement you can't verify. Change it to what actually happens. See
> [PRIVACY_POLICY_CHANGES.md](PRIVACY_POLICY_CHANGES.md) for what changed and why.

Effective date: **[CONFIRM: date of publication]**
Applies to: Highbridge for Android (including the Google Play edition "Highbridge Lite"), the Highbridge Wear OS app,
and the stpaulmesh.com services they use.
Controller / contact: **[CONFIRM: legal name of the developer or organisation, postal region]**, through the contact
form at https://stpaulmesh.com/contact **[CONFIRM: or a monitored privacy email address]**.

## Summary

Highbridge has no accounts, no advertising, no analytics SDKs and no tracking. Most of what you do stays on your phone and
your radio. Some features send data off your phone, and they do so only when you use or switch on that feature. This
policy lists each one.

Radio is not private by nature. What you transmit over LoRa can be received by anyone in range. Public channels are
unencrypted or use widely known keys, and bridges, MQTT gateways and APRS run by you or by others can carry messages onto
the internet.

## 1. Data that stays on your phone

Messages, contacts, nodes, channel keys, GPS tracks, wardriving recordings, settings, saved crash reports, your block
list and whether you accepted the Terms are stored in Highbridge's private app storage. Android cloud backup is turned off
for Highbridge. You can make your own password-protected backup file. You can delete individual items, or erase
everything under **Settings › Privacy and data › Erase everything on this phone**. Uninstalling the app also removes
this data.

## 2. Permissions and why they are used

Highbridge asks for each permission when you first use the feature that needs it, never all at once at launch.

- **Nearby devices (Bluetooth)**, or **location on Android 11 and older**: to find and connect to your radio. On Android 12+
  Bluetooth scanning is declared as not used for location.
- **Location (approximate)**: only if you switch on "Use this phone's location". It is used for your grid square, the map,
  distances and, if you choose, sharing your position with your mesh.
- **Location (precise)**: asked separately, only by wardriving and GPS track recording. These keep working with the screen
  off while a notification with a Stop button is shown. Highbridge does not request background location
  (`ACCESS_BACKGROUND_LOCATION`).
- **Microphone**: only for voice messages and live push-to-talk, while you are recording. Recording stops when you leave the app.
- **Camera**: only for the AR view and the camera rangefinder, while those screens are open.
- **Notifications**: for message alerts and the ongoing radio connection notification. Asked after your first radio connects.
- **NFC, Wi-Fi state, multicast**: for sharing channels by tag, connecting to Wi-Fi radios and the local ATAK bridge.

## 3. Data sent to St. Paul Mesh (stpaulmesh.com)

Only in these cases:

**Coverage sharing (optional).** If you switch on coverage sharing while wardriving, after a consent screen, each sample's
position rounded to about 10 m, its time and its signal readings are sent over HTTPS. No names, node IDs or device
identifiers are sent. Samples inside your home privacy circle are never recorded or sent. Results appear on a public
coverage map. **[CONFIRM: "The server stores only totals per ~150 m square and does not store IP addresses or raw samples."]**
Positions with times can reveal journeys, so the app recommends a home privacy circle. You can stop sharing at any time;
samples not yet sent stay on your phone. **[CONFIRM: whether already-shared data can be removed from the map on request.]**

**Bug reports (when you send one).** The text you write, your email address only if you type it, diagnostic details
(app version, Android version, device model, radio types) and, only if you tick it, a recent radio log with keys,
email addresses, positions, passwords and message text removed. Sent over HTTPS and forwarded by email to the developer
using **[CONFIRM: Resend]**. **[CONFIRM: retention at stpaulmesh.com, at the email provider and in the developer's inbox.]**

**Crash and freeze reports.** By default Highbridge asks before sending a report it made itself. You can choose
**Send automatically** or **Don't make reports** in Privacy and data. Reports contain the technical error and the same
scrubbed diagnostics as bug reports. Crashes on the watch are passed to your phone, which applies your phone's choice.

**Abuse reports.** When you report a user or a message, Highbridge shows you the exact text and opens your own email app
addressed to **[CONFIRM: abuse/safety address; currently bugs@stpaulmesh.com]**. It contains the category, the reported
radio's ID and display name, optionally the one reported message, your optional explanation and your optional email.
Nothing is sent unless you send that email.

**[CONFIRM: Hosting and logs.]** stpaulmesh.com is served through **[CONFIRM: Cloudflare]**. State whether the hosting
provider or server keeps access logs with IP addresses, and for how long.

## 4. Third-party services you can use

These services receive your IP address and the request below when you use the feature. They operate under their own
privacy policies.

| Feature | Service | What it receives |
|---|---|---|
| Maps | OpenStreetMap, OpenTopoMap, USGS tile servers | Map tiles for the area you view |
| Line of sight / coverage prediction | Open-Meteo | Coordinates of the path being checked |
| Site planner and horizon view | AWS Terrain Tiles | Map-tile numbers for the area around the place you plan |
| Mesh health, repeater alerts and message test (off until you enter an address) | A mesh analyzer you choose | The repeaters you look up or watch, and the ids of test messages. Not your position or message text |
| AR landmarks | Overpass API (OpenStreetMap) | The area around you |
| Call sign lookup | HamDB, Callook.info | The call sign looked up |
| Firmware and release checks | GitHub, Meshtastic and MeshCore web flashers | The release requested |
| Link previews (off by default) | The linked website | The link address |
| MQTT (off by default) | mqtt.meshtastic.org or a server you choose | What your radio's MQTT settings send: messages, node info, positions |
| APRS-IS (off by default) | APRS-IS servers (rotate.aprs2.net) | Your call sign, position beacons and APRS messages. Public, not encrypted |
| Webhooks and IFTTT automations (off by default) | The address you enter / IFTTT | What each rule describes. Text of private messages is replaced unless the rule watches only that chat |
| Your own coverage endpoint (off by default) | A server you enter | MeshCore wardriving samples as shown in the confirmation dialog |
| Wear OS watch | Google Play services Data Layer | Chats and status between your phone and your own watch |

## 5. What Highbridge does not do

No accounts or registration. No advertising or advertising ID. No analytics or tracking SDKs. Highbridge does not sell
data. It does not run a central server that routes your mesh messages. It does not upload conversations, keys or
location for abuse reports.

## 6. Children

Highbridge is not directed to children under 13 **[CONFIRM: or the age that applies in your jurisdiction]** and is
rated for a general audience. Sexual content involving minors is forbidden. See the Child Safety Standards.

## 7. Your choices and rights

Use **Settings › Privacy and data** to turn location, position sharing, coverage sharing, link previews and crash
reports on or off, delete saved reports, withdraw from the Terms, and erase everything on the phone. To ask about, or ask
for deletion of, data held by St. Paul Mesh, use the contact route above. **[CONFIRM: response time and what can be
deleted. Add any jurisdiction-specific rights statement (e.g. GDPR/UK GDPR, CCPA) you are obliged to give.]**

## 8. Changes

We will update this page and its effective date when data practices change, and note changes in the app's release notes.
