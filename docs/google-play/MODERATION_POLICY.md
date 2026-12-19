# Moderation policy

## What Highbridge is, for moderation purposes

Highbridge is a client for decentralised LoRa radio networks. Messages travel radio to radio. The developer operates no
message server, cannot see users' messages and cannot remove a message once it has been transmitted. Radio identities
(node IDs, names, call signs) are chosen by each radio and can be changed or copied.

## In-app tools (0.22.3)

| Tool | Where | What it does | Code |
|---|---|---|---|
| Terms gate | First send of text, photo, voice, reaction or quick reply | User must agree to Terms and Community Guidelines (version `Terms.VERSION`) before sending. Receiving, SOS and check-in stay available | `ui/Policy.kt` `rememberTermsGate`; `ui/screens/Chats.kt`; watch replies refused until accepted (`wear/WatchState.kt`) |
| Block / unblock | Node details; Report dialog "Also block" | Drops the sender's messages before storage, notification, media reassembly, APRS gateway, automations, watch sync, search and the bridge relay | `RadioManager.onPacket`, `TransportRegistry.blocked`, `MeshBridgeEngine.blocked`, `WatchState.build`, `NewChat` search |
| Hide | Message menu "Hide (delete from this phone)" | Removes an incoming message from this phone | `ui/screens/Chats.kt` |
| Report | Message menu and node details | Category picker, preview of exact text, opens the user's email app to the report address; optional block | `ReportDialog`, `AbuseReport` |
| Photo confirmation | Before sending a photo | Shows recipient, channel/public warning and metadata removal | `ui/screens/Chats.kt` |

## Report handling by the developer

See [ABUSE_REPORTING_WORKFLOW.md](ABUSE_REPORTING_WORKFLOW.md). In short: reports are acknowledged and reviewed
**[CONFIRM: target time, e.g. within 72 hours; child-safety reports same day]**. The developer can:

- reply to the reporter with blocking advice,
- notify the operators of public infrastructure the developer runs or knows (e.g. MQTT brokers, APRS-IS, bridge
  operators, local mesh communities) **[CONFIRM which contacts exist]**,
- refer illegal content to law enforcement, and CSAM to NCMEC or the national hotline,
- adjust app defaults (e.g. built-in filters) in a future release.

## What the developer cannot do (stated to users)

- Remove a message from other people's radios or from public MQTT/APRS archives.
- Ban a radio network-wide, or disable independently operated radio hardware.
- Verify who is behind a node ID.

These limits are shown in the Report dialog, in the Terms and in the node details block note.

## Known limitations

- Messages bridged by someone else's bridge appear as coming from the bridge node (e.g. `[MT:Name] text`), so blocking
  the original sender does not block the bridged copy. Block the bridge node, or report it.
- The chat list preview may still show the last message received before a block until a newer message arrives.
