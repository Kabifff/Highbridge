# Highbridge for the web

The browser version of Highbridge, served at [stpaulmesh.com/highbridge/web](https://stpaulmesh.com/highbridge/web/).
It runs the same Meshtastic and MeshCore code as the Android, Windows and Mac apps, compiled to WebAssembly (Kotlin/Wasm),
with a Compose user interface in the stpaulmesh.com colours.

| Folder | What's in it |
|---|---|
| `core` | The shared radio code for the browser. `build.gradle.kts` copies the plain-Kotlin files from `core-protocol`, `protocol-meshtastic`, `protocol-meshcore` and `desktop/ChannelLinks.kt` (the `sharedSources` list) and compiles them unchanged. `src/wasmJsMain/kotlin/compat` holds small browser versions of the Java pieces that code uses (byte buffers, SHA-256, AES, HMAC, Base64, JSON, `String.format` …); `compat/PackageCompat.kt.in` gives each shared package the bits Kotlin on the JVM sees without an import. `org/highbridge/web/link` has the Web Serial (USB) and Web Bluetooth links |
| `src` | The app: radio hub, local storage, screens (Radios, Chats, Nodes, Channels, Settings) and `index.html` |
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

Add it to `sharedSources` in `core/build.gradle.kts`. If it uses a Java class that has no browser version yet, add
one to `core/src/wasmJsMain/kotlin/compat` that behaves like the JDK's, and a check against known values in
`core/src/wasmJsTest/kotlin/org/highbridge/web/CompatTest.kt`.

## Browsers

USB uses the Web Serial API (Firefox 151+ on a computer, Chrome, Edge, Opera and other Chromium browsers). Bluetooth uses
Web Bluetooth (Chromium browsers on Windows, macOS, ChromeOS and Android; on Linux behind a Chrome flag). Safari and iOS
have neither. Both APIs need a secure (https) page, and a click to open the browser's device picker. The site must allow
them in its `Permissions-Policy` header and allow WebAssembly (`'wasm-unsafe-eval'`) in its `Content-Security-Policy`.
The screens are drawn with WebGL 2, so the browser's hardware acceleration has to be on.

Wi-Fi uses the WebSocket API of Meshtastic firmware 2.8.3 and later (`wss://radio/api/v1/ws`). A secure page may only open
secure sockets, so the radio's own certificate must be accepted once (open `https://` and the radio's address in a new
tab), and the site's `Content-Security-Policy` must allow it with `connect-src 'self' wss:` (or a narrower list of hosts).
