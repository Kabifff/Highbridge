# Highbridge for the web (and iPhone)

The browser version of Highbridge, served at [stpaulmesh.com/highbridge/web](https://stpaulmesh.com/highbridge/web/).
It runs the same Meshtastic and MeshCore code as the Android, Windows and Mac apps, compiled to WebAssembly (Kotlin/Wasm),
with a Compose user interface in the stpaulmesh.com colours.

The same code is also compiled for iOS: it is Highbridge for iPhone, whose Swift wrapper and Xcode settings are in
`ios/` (see `ios/README.md`). Shared code lives in `commonMain`; what only one of them can do is in `wasmJsMain`
(the browser) or `iosMain` (the iPhone).

| Folder | What's in it |
|---|---|
| `core` | The shared radio code for the browser. `build.gradle.kts` copies the plain-Kotlin files from `core-protocol`, `protocol-meshtastic`, `protocol-meshcore` and `desktop/ChannelLinks.kt` (the `sharedSources` list) and compiles them unchanged. `src/commonMain/kotlin/compat` holds small versions of the Java pieces that code uses (byte buffers, SHA-256, AES, HMAC, Base64, JSON, `String.format` …) for both the browser and the iPhone; `compat/PackageCompat.kt.in` gives each shared package the bits Kotlin on the JVM sees without an import. The radio code runs on one thread (`RadioThread`): the browser's, or one of its own on iPhone. `src/wasmJsMain/kotlin/org/highbridge/web/link` has the Web Serial (USB) and Web Bluetooth links; `src/iosMain/kotlin/org/highbridge/web/link` the iPhone's Bluetooth (CoreBluetooth) and Wi-Fi links |
| `src` | The app: radio hub, storage, screens (Radios, Chats, Nodes and a node's page, Channels, Settings, radio settings) in `commonMain`; the browser's entry point, pickers and `index.html` in `wasmJsMain`; the iPhone's entry point, Bluetooth scan and Wi-Fi connection in `iosMain`; the screen tests drawn in the iPhone simulator in `iosTest`. `build.gradle.kts` also copies the Android app's radio settings panels, folding sections and helpers (the `sharedUi` list), with their package's JDK pieces from the same template as the radio code |
| `e2e` | Browser tests: `fake-radios.js` stands in for `navigator.serial` and `navigator.bluetooth`, answering like a MeshCore companion and a Meshtastic radio byte for byte; `run.mjs` drives the built app in Firefox and Chromium |

## Build and test

From the repository root (JDK 17 or newer; the first build downloads Kotlin, Node.js and the browser tooling):

```
./gradlew -p web :core:wasmJsNodeTest          # radio code in Node: Java stand-ins against standard test vectors, plus the
                                               # Android app's end-to-end MeshCore tests (McCompanionTest, McAdminTest)
./gradlew -p web wasmJsBrowserDistribution     # the site files, in web/build/dist/wasmJs/productionExecutable
./gradlew -p web wasmJsBrowserDevelopmentRun   # a local server with the development build
cd web/e2e && npm install && npx playwright install chromium firefox && node run.mjs
```

The web build is a separate Gradle build (its own `settings.gradle.kts`), so it can use a newer Kotlin than the Android
app without touching it. The Web workflow (`.github/workflows/web.yml`) runs all of this on changes and attaches
`Highbridge-web.zip` to each release.

## Adding a shared file

Add radio code to `sharedSources` in `core/build.gradle.kts`, and screens or helpers from the Android app to `sharedUi`
in `build.gradle.kts` (for now the web and iPhone versions are in English, so `tr()` returns its text unchanged). If it uses a Java class that has no version here yet, add
one to `core/src/commonMain/kotlin/compat` that behaves like the JDK's, and a check against known values in
`core/src/commonTest/kotlin/org/highbridge/web/CompatTest.kt`. The iOS workflow runs the same tests in the iPhone
simulator (`./gradlew -p web :core:iosSimulatorArm64Test` on a Mac).

## Browsers

USB uses the Web Serial API (Firefox 151+ on a computer, Chrome, Edge, Opera and other Chromium browsers). Bluetooth uses
Web Bluetooth (Chromium browsers on Windows, macOS, ChromeOS and Android; on Linux behind a Chrome flag). Safari needs an extension for Bluetooth. Both APIs need a secure (https) page, and a click to open the browser's device picker. The site must allow
them in its `Permissions-Policy` header and allow WebAssembly (`'wasm-unsafe-eval'`) in its `Content-Security-Policy`.
The screens are drawn with WebGL 2, so the browser's hardware acceleration has to be on.

Wi-Fi uses the WebSocket API of Meshtastic firmware 2.8.3 and later (`wss://radio/api/v1/ws`). A secure page may only open
secure sockets, so the radio's own certificate must be accepted once (open `https://` and the radio's address in a new
tab), and the site's `Content-Security-Policy` must allow it with `connect-src 'self' wss:` (or a narrower list of hosts).

### Safari Bluetooth test

Open Highbridge over HTTPS in Safari. Enable a Web Bluetooth extension such as beacio for this site.
Highbridge checks for `navigator.bluetooth.requestDevice` when you tap **Connect by Bluetooth**.
Reload if the extension needs a fresh page. Safari compatibility still needs verification on hardware.

1. Put a Meshtastic radio in range, open the picker and select it. Confirm its name and configuration load.
2. Send a channel message and verify it arrives on another radio. Reply from that radio and verify
   the reply appears without refreshing. For a GATT trace, check writes to ToRadio, FromNum
   notifications and FromRadio reads.
3. Disconnect, reconnect to the same radio and repeat both directions. Check for duplicate messages.

Keep firmware updates in the foreground with the screen awake. Background connectivity does not
guarantee OTA or DFU completion.
