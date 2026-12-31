# Third-party notices

Highbridge is free software. You can redistribute it and/or modify it under the terms of the
**GNU General Public License, version 3 or (at your option) any later version** (see `LICENSE`).

Copyright (C) 2026 Kabifff and the Highbridge contributors.

Highbridge is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
General Public License for more details.

Source code: https://github.com/Kabifff/Highbridge

Every component below is under a license compatible with GPL-3.0. The full license texts ship
inside the app (Settings › Open-source licenses) and in `app/src/main/assets/licenses/`.

## Included in the source and the app

| Component | Version | License | Copyright | Where |
|---|---|---|---|---|
| Meshtastic protobufs | commit ae43c7c (localonly and clientonly from master, November 2026) | GPL-3.0 | Meshtastic contributors | `protocol-meshtastic/src/main/proto` |
| Codec2, speech codec subset | commit 310777b | LGPL-2.1 | David Rowe and contributors; Perens LLC (`pack.c`) | `core-media/src/main/cpp/codec2` |
| KISS FFT, part of Codec2 | bundled with Codec2 | BSD-3-Clause | Mark Borgerding | `codec2/kiss_fft*.c`, `_kiss_fft_guts.h` |
| librtlsdr (RTL-SDR Blog and Osmocom), the parts that set up the RTL2832U and the R820T, R860 and R828D tuners, rewritten in Kotlin | 2.0.3 | GPL-2.0-or-later | Steve Markgraf; Dimitri Stolnikov; Mauro Carvalho Chehab; the Osmocom and RTL-SDR Blog contributors | `sdr/src/main/kotlin/org/highbridge/sdr/Rtl2832.kt`, `R82xx.kt` |
| libhackrf, the USB requests and filter widths, rewritten in Kotlin | 0.10.0 | BSD-3-Clause (see `BSD-3-Clause-hackrf.txt`) | Great Scott Gadgets; Jared Boone; Benjamin Vernoux | `sdr/src/main/kotlin/org/highbridge/sdr/HackRf.kt` |
| libairspy, the USB requests and gain tables, rewritten in Kotlin | 1.0 | BSD-3-Clause (see `BSD-3-Clause-airspy.txt`) | Michael Ossmann; Jared Boone; Youssef Touil; Benjamin Vernoux; Ian Gilmour | `sdr/src/main/kotlin/org/highbridge/sdr/Airspy.kt` |
| rtl_433, descriptions of sensor message formats | source after 25.12 | GPL-2.0-or-later | Benjamin Larsson and the rtl_433 contributors | `sdr/src/main/kotlin/org/highbridge/sdr/Sensors.kt` |
| Unicode emoji list (names, versions and skin-tone forms, from `emoji-test.txt`) | Unicode 17.0 | Unicode-3.0 (see `Unicode-3.0.txt`) | Unicode, Inc. | `app/src/main/java/org/highbridge/app/ui/EmojiData.kt` (generated) |
| esp-flasher-stub, the program loaded into an ESP32's memory to back up, erase or restore it | 1.3.0 | Apache-2.0 OR MIT, used under MIT (see `MIT-esp-flasher-stub.txt`) | Espressif Systems (Shanghai) CO LTD | `app/src/main/resources/esp-stubs` |
| MeshKit, the ways of backing up, erasing and installing on radios, rewritten in Kotlin | commit ddc7a91 | GPL-3.0 | the MeshKit contributors | `app/src/main/java/org/highbridge/app/flasher` (`EspRomFlasher.kt`, `Nrf52Dfu.kt`) |
| notoryx-core, the check-in, SOS and code word formats, rewritten in Kotlin | 2026 | MIT (see `MIT-notoryx-core.txt`) | zjs81 | `app/src/main/java/org/highbridge/app/kit` |

The Codec2 files are unmodified copies from https://github.com/drowe67/codec2. The `codebook*.c` files were generated from Codec2's codebook data by its own `generate_codebook` tool. Highbridge links them into `libhighbridge_codec2.so` through `codec2_jni.c`, which is GPL-3.0-or-later. LGPL-2.1 §3 allows using this code under the GPL.

## Linked libraries (downloaded by Gradle at build time, packaged in the app)

| Component | Version | License | Copyright |
|---|---|---|---|
| AndroidX and Jetpack Compose (activity, core, lifecycle, navigation, room, documentfile, compose ui/material3/icons) | Compose BOM 2024.12.01, Room 2.6.1 | Apache-2.0 | The Android Open Source Project |
| Kotlin standard library, kotlinx.coroutines | 2.4.21, 1.9.0 | Apache-2.0 | JetBrains s.r.o. and Kotlin contributors |
| Wire runtime, Okio | 6.4.7, 3.17.0 | Apache-2.0 | Square, Inc. / Block, Inc. |
| osmdroid | 6.1.20 | Apache-2.0 | osmdroid contributors |
| ZXing core | 3.5.3 | Apache-2.0 (see NOTICE) | ZXing authors |
| zxing-android-embedded | 4.3.0 | Apache-2.0 | JourneyApps |
| AndroidX CameraX (camera2, lifecycle, view) | 1.4.2 | Apache-2.0 | The Android Open Source Project |
| usb-serial-for-android | 3.8.1 | MIT | Google Inc.; Mike Wakerly |
| Nordic Android DFU Library | 2.5.0 | BSD-3-Clause | Nordic Semiconductor |
| Chaquopy runtime (full edition only) | 17.2.0 | MIT | Chaquo Ltd and contributors |
| Python (full edition only) | 3.12.15 | PSF-2.0 (GPL-compatible) | Python Software Foundation |
| OpenSSL, bundled with Python (full edition only) | 3.5.9 | Apache-2.0 | The OpenSSL Project Authors |
| SQLite, bundled with Python (full edition only) | — | Public domain | — |
| pySerial (full edition only) | 3.5 | BSD-3-Clause | Chris Liechti |

## Highbridge for Windows

The Windows installer has the same GPL-3.0 radio code as the Android app (the Meshtastic protobufs
above included), plus these parts:

| Component | Version | License | Copyright |
|---|---|---|---|
| Compose Multiplatform for desktop, with Skiko | 1.7.3 | Apache-2.0 | JetBrains s.r.o. and the Android Open Source Project |
| Skia, inside Skiko | — | BSD-3-Clause | Google LLC |
| Kotlin standard library, kotlinx.coroutines | 2.4.21, 1.9.0 | Apache-2.0 | JetBrains s.r.o. and Kotlin contributors |
| Wire runtime, Okio | 6.4.7, 3.17.0 | Apache-2.0 | Square, Inc. / Block, Inc. |
| jSerialComm | 2.11.0 | Apache-2.0 (it is also offered under LGPL-3.0) | Fazecast, Inc. |
| JSON-java (org.json) | 20261213 | Public domain | Sean Leary |
| ZXing core (QR codes for sharing channels) | 3.5.3 | Apache-2.0 (see NOTICE) | ZXing authors |
| JNA (reads the PC's battery and power state) | 5.15.0 | Apache-2.0 (it is also offered under LGPL-2.1) | Timothy Wall and JNA contributors |
| NSIS installer stub, inside `HighbridgePortable.paf.exe` | 3.x | zlib/libpng (bzip2 parts: bzip2 license) | Nullsoft and NSIS contributors |
| Java runtime (OpenJDK), bundled by the installer | 21 | GPL-2.0 with the Classpath Exception | Oracle and/or its affiliates, and others |
| .NET runtime, inside the Bluetooth helper `HighbridgeBle.exe` | 8.0 | MIT | .NET Foundation and Contributors |

The Bluetooth helper's own code (`desktop/ble-helper`) is GPL-3.0-or-later. The Java runtime's
license texts are in the `runtime/legal` folder of the installed app.

.NET runtime license (MIT): Copyright (c) .NET Foundation and Contributors. Permission is hereby
granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including
without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or
sell copies of the Software, and to permit persons to whom the Software is furnished to do so,
subject to the following conditions: The above copyright notice and this permission notice shall
be included in all copies or substantial portions of the Software. THE SOFTWARE IS PROVIDED "AS
IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES
OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN
ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR
THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## Two editions

- **Full** (GitHub releases): Meshtastic, MeshCore and Reticulum. Includes the Python runtime
  and pySerial listed above.
- **Lite** (Google Play and F-Droid): Meshtastic and MeshCore only. No Python, nothing marked
  "full edition only" above, and no code is ever downloaded.

## Not included: Reticulum (RNS) and LXMF

Highbridge's Reticulum support uses the RNS and LXMF Python packages by Mark Qvist. Their
"Reticulum License" adds use restrictions: no systems meant to purposely harm people, and no
use as training data. GPL-3.0 §7 and §10 don't allow further
restrictions in a GPL program, so these packages are **not shipped** in Highbridge's source or
app.

When a user turns Reticulum on, the app shows that license and asks first. Only after the user
agrees does it download the two packages from PyPI onto that phone, checked against fixed
SHA-256 sums (`rns-python/src/main/java/org/highbridge/rns/RnsInstaller.kt`).

Highbridge's own Reticulum glue code (`rns-python/src/main/python/highbridge_rns.py`) is GPL-3.0-or-later.

## Data

Map tiles and data © OpenStreetMap contributors, available under the Open Database License (ODbL).
The topographic style uses OpenTopoMap (CC-BY-SA).
USGS topo, imagery, shaded relief and hydrography tiles come from The National Map (U.S. Geological Survey), public domain.
AR landmarks come from OpenStreetMap through the Overpass API (ODbL).
Line-of-sight ground heights come from the Open-Meteo elevation API (CC BY 4.0), based on the Copernicus DEM.
Site planner and horizon ground heights come from Terrain Tiles on AWS (Mapzen, a Linux Foundation project), which combine open data including
ETOPO1 (NOAA), GMTED2010, SRTM and 3DEP (U.S. Geological Survey), EU-DEM (produced using Copernicus data and information funded by the
European Union), ArcticDEM (Polar Geospatial Center), Geoscience Australia, Natural Resources Canada (Open Government Licence - Canada),
LINZ New Zealand (CC BY), Kartverket Norway (CC BY 4.0), the UK Environment Agency (Open Government Licence), data.gv.at Austria and INEGI Mexico.
Call sign lookups use callook.info (FCC data) and HamDB.

### Optional desktop Reticulum service

The macOS/Windows desktop application and the separately launched service glue are GPL-3.0-or-later. Desktop installers do not include RNS, LXMF, a Python interpreter or the service script. Users who independently obtain the external packages must review their separate license. The desktop application talks to the optional service over authenticated local TCP; no automatic download or combined distribution is provided. See `desktop/RETICULUM.md`.
