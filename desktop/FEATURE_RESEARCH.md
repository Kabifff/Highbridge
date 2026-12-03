# Independent feature research

December 2026. These public feature descriptions informed independently written Highbridge features. No third-party proprietary source, paid datasets, or subscription bypasses were incorporated.

| Reference | Feature ideas | Desktop implementation in this pass |
|---|---|---|
| [MeshMonitor](https://meshmonitor.org/) | Unified maps, telemetry, monitoring, exports | Node diagnostics, filter/pause, CSV export |
| [MeshMonitor packet monitor](https://meshmonitor.org/features/packet-monitor.html) | Packet capture and low-level inspection | Application event view; true raw capture is future work |
| [Austin Mesh mapping tools](https://www.austinmesh.org/about/mesh-maps/) | MeshMapper, Malla, MeshSense, coverage and analytics | Existing offline maps, topology and GPX; future measured coverage analytics |
| [MeshCore software directory](https://findmymesh.com/software) | Companion, Remote Terminal, MeshConsole, MeshCore Insights, Signal Tester | Existing companion tools; new diagnostics |
| [CascadiaMesh companion clients](https://cascadiamesh.org/companion-apps/) | Companion messaging and radio tools | Reactions other MeshCore apps read, repeats heard, link, GIF and place previews, blocking, packet log, noise floor and repeater history charts |
| [Awesome MeshCore](https://github.com/meshcore-ita/awesome-meshcore) | MeshCore TEAM, wardriving and field diagnostics | Existing geofences and GPS tools |
| [RF Toolbox](https://play.google.com/store/apps/details?id=com.clkcompany.rftools) | Free and premium RF calculations | Antenna lengths, SWR, ERP/EIRP, path loss, Fresnel zone and runtime |
| [CQ Toolworks](https://cqhamradio.com/) | Grid navigation, field logging, radio horizon, battery calculations | Grid bearing, local QSO log and ADIF, horizon/runtime |
| [Ham & Amateur Radio Toolkit](https://apps.apple.com/us/app/ham-amateur-radio-toolkit/id6737146858) | Q codes, RST, reverse grids and antenna math | Offline references, grid calculator, RF lab |
| [Skywave RF Field Kit](https://apps.apple.com/us/app/skywave-rf-field-kit/id6792598504) | Logbook, feedline, field calculations | Local logbook, ADIF, RF lab |

Future candidates: protocol-aware packet capture with redaction, timeline/replay, measured coverage heatmaps, offline repeater directory imports with attribution, CW practice, satellite predictions, POTA/SOTA log fields, ADIF import, and optional public space-weather data. Evaluate source licenses, data terms, and hardware limitations before adding them. No unverified band privileges or automatic RF transmission.

Follow-up: opt-in metadata packet monitor, protocol filtering, RF receive RSSI chart and JSONL export. Decoded public packet sizes and RF receive events are distinct, not a raw packet sniffer; no plaintext or identifiers are included.
