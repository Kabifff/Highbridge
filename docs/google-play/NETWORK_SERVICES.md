# Network services used by Highbridge (Play edition)

A host-level list for network reviews, firewall rules and the privacy policy. See [DATA_FLOW_INVENTORY.md](DATA_FLOW_INVENTORY.md)
for what each one receives.

| Host | Protocol / port | Operator | Default state | Feature |
|---|---|---|---|---|
| stpaulmesh.com `/api/coverage/*` | HTTPS 443 | Developer (St. Paul Mesh) | Off until the user consents | Coverage sharing |
| stpaulmesh.com `/api/highbridge/bug` | HTTPS 443 | Developer | Only on user send (or auto, if chosen) | Bug and crash reports |
| tile.openstreetmap.org and other osmdroid tile servers (OpenTopoMap, USGS) | HTTPS | Third parties | When a map is opened | Maps |
| api.open-meteo.com | HTTPS | Third party | On use | Line of sight / coverage prediction |
| s3.amazonaws.com `/elevation-tiles-prod` | HTTPS | Third party (AWS Open Data) | On use | Site planner, horizon view |
| User-entered mesh analyzer (CoreScope) | HTTPS (HTTP only for LAN addresses) | User's choice | Off until an address is entered | Mesh health, repeater alerts, message test |
| overpass-api.de | HTTPS | Third party | On use | AR landmarks |
| api.hamdb.org, callook.info | HTTPS | Third parties | On use | Call sign lookup |
| api.github.com, github.com, objects.githubusercontent.com | HTTPS | GitHub | On use | Firmware releases and release checks (no app self-update in the Play build) |
| flasher.meshtastic.org, MeshCore flasher | HTTPS | Third parties | On use | Firmware downloads |
| Any linked site | HTTPS/HTTP | Third parties | Off by default; switch in Privacy and data | Link previews |
| mqtt.meshtastic.org or user broker | MQTT 1883 / TLS 8883 | Third party / user | Off | MQTT client proxy |
| rotate.aprs2.net or user server | TCP 14580 (plain) | APRS-IS volunteers | Off | APRS-IS |
| maker.ifttt.com | HTTPS | IFTTT | Off (user rule) | IFTTT automations |
| User webhook URL | HTTPS (HTTP only for LAN addresses) | User's choice | Off (user rule) | Webhooks |
| User coverage endpoint | HTTPS | User's choice | Off; requires confirmation | Coverage forwarding |
| Local network | UDP multicast; TCP/WebSocket to radio; ESP32 OTA | User's devices | On use | ATAK bridge, Wi-Fi radios, firmware updates |

No ad networks, analytics, telemetry or crash SDK endpoints. No central message relay operated by the developer.
