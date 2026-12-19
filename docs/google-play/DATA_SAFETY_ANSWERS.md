# Data Safety form: proposed answers (Highbridge Lite, Play edition 0.22.3)

**Status: a proposal for the developer to review. These are not submitted Play Console answers.** They follow
[DATA_FLOW_INVENTORY.md](DATA_FLOW_INVENTORY.md) and Google's definitions ("collected" = sent off the device by the app,
"shared" = transferred to a third party). Items marked ⚠ depend on server-side facts or judgement calls that only the
developer can settle.

## Data collection and security

| Question | Proposed answer | Why |
|---|---|---|
| Does your app collect or share any of the required user data types? | **Yes** | Optional coverage sharing (precise location), bug/crash reports, optional email, abuse reports. Plus third parties contacted for features the user turns on |
| Is all of the user data collected by your app encrypted in transit? | **No** | stpaulmesh.com uses HTTPS, but APRS-IS is plain TCP, MQTT TLS depends on the server, and webhooks may use `http://` on the user's own LAN. Answering "Yes" would be inaccurate |
| Do you provide a way for users to request that their data is deleted? | ⚠ **Developer to decide.** Suggested: **Yes**, through the contact form at stpaulmesh.com/contact (or a dedicated privacy address once one exists) | There are no accounts. On-device data can be erased in-app (Privacy and data › Erase everything). Server-side: coverage is aggregated (per the privacy policy) and bug reports are said to be emailed, not stored. Only answer Yes if requests can actually be acted on |
| Account creation | **App does not allow account creation** | No accounts exist; the account deletion URL requirement does not apply |

## Data types

| Category › type | Collected | Shared | Optional? | Purposes | Notes |
|---|---|---|---|---|---|
| Location › Precise location | Yes | ⚠ Yes (see notes) | Optional | App functionality | Coverage samples to stpaulmesh.com at ~11 m resolution, only after consent. Shared: elevation/landmark lookups send coordinates to Open-Meteo/Overpass when the user runs those tools; APRS-IS and MQTT carry positions when the user enables them; the custom coverage endpoint if configured. Google treats user-initiated transfers the user expects as exempt from "sharing"; the developer may rely on that exemption, but declaring "shared" is the conservative choice |
| Location › Approximate location | Yes | ⚠ as above | Optional | App functionality | Same flows; Play asks for both when precise is collected |
| Personal info › Email address | Yes | No | Optional | Developer communications | Only if typed into a bug report or abuse report |
| Personal info › Name | ⚠ Yes | ⚠ Yes | Optional | App functionality | The user's radio display name and call sign go to APRS-IS/MQTT when enabled; sender names go to webhooks/IFTTT the user sets up. Abuse reports include the *reported* sender's display name |
| Personal info › Other info | ⚠ Yes | No | Optional | Fraud prevention, security, and compliance | Reported sender's radio node ID in abuse reports |
| Messages › Other in-app messages | Yes | ⚠ Yes | Optional | App functionality; Fraud prevention, security, and compliance | A single reported message (if the reporter ticks it) in an abuse report; MQTT/APRS-IS/webhook/IFTTT forwarding the user enables. Radio broadcasts are sent by the user's own radio, not to the developer |
| Photos and videos › Photos | No | No | — | — | Photos go radio-to-radio (shrunk to ≤160 px WebP, metadata removed). Not sent to the developer or an internet service by the app. ⚠ A bridge or MQTT uplink operated by the user could carry them |
| Audio › Voice or sound recordings | No | No | — | — | Voice notes and push-to-talk go radio-to-radio only |
| App info and performance › Crash logs | Yes | No | Optional | App functionality | Default policy "Ask me first": nothing is sent until the user taps send |
| App info and performance › Diagnostics | Yes | No | Optional | App functionality | App/Android version, device model, radio types; optional redacted radio log |
| App info and performance › Other app performance data | No | | | | |
| App activity › Other user-generated content | Yes | No | Optional | App functionality | Free-text bug report description and abuse report explanation |
| Device or other IDs | No | | | | No advertising ID, Android ID or hardware IDs are sent. Radio node IDs belong to the LoRa radio, not the phone; see "Other info" |
| Contacts, Calendar, Financial info, Health and fitness, Web browsing, Files and docs, App activity › Installed apps / Search history | No | | | | |

**Ephemeral processing:** none of the above is claimed as ephemeral. Developer to confirm whether stpaulmesh.com
keeps raw coverage samples, bug reports or IP logs; if it does, the privacy policy must be updated before relying on
these answers.

## Security practices section

- Data encrypted in transit: **No** (see above).
- Deletion request mechanism: ⚠ see above.
- Independent security review: **No** (none known).
- Committed to Play Families Policy: **No** (app not designed for children).
