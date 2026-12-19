# Foreground service declarations (Play Console › App content › Foreground service permissions)

The Play manifest declares `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `FOREGROUND_SERVICE_LOCATION`.
There is no microphone, camera, dataSync or mediaPlayback foreground service.

| Service | Manifest types | Code |
|---|---|---|
| `org.highbridge.feature.bridge.MeshBridgeService` | `connectedDevice\|location` | `feature-bridge/.../MeshBridgeService.kt` |
| Nordic DFU service (radio firmware update) | `connectedDevice` | library service, declared in `app/src/main/AndroidManifest.xml` |

## 1. connectedDevice: keeping the user's LoRa radio connected

**Declaration text (suggested):**
> Highbridge controls a LoRa mesh radio that the user connects by Bluetooth LE, USB or Wi-Fi. While a radio is connected,
> a foreground service keeps that connection open so incoming mesh messages, SOS alerts and delivery receipts arrive
> with the screen off, and, if the user turned it on, relays between the user's two radios (bridge mode). The ongoing
> notification shows the connection state with Check in, Disconnect and Turn bridge off buttons. The service stops when
> the user disconnects. Radio firmware updates (Nordic DFU) also run as a connectedDevice service while the update transfers.

**User impact if deferred:** messages and SOS alerts from the mesh would be lost while the screen is off. Bluetooth/USB
links cannot be resumed by WorkManager without dropping packets.

**Started from:** the app in the foreground when a radio connects; after reboot or app update only if the user had turned
on the bridge (`BootCompletedReceiver`). connectedDevice is not restricted from BOOT_COMPLETED on Android 15.
Its prerequisites are met by the normal permissions `CHANGE_WIFI_MULTICAST_STATE` and `NFC`, and by `BLUETOOTH_CONNECT`
when the user grants it.

## 2. location: wardriving and GPS track recording (user-started only)

**Declaration text (suggested):**
> Two features record the device's precise location while the screen is off, and only after the user starts them on
> screen: (1) wardriving, which maps where the user's radio can reach the mesh by logging GPS position with each
> radio signal measurement, and (2) GPS track recording. When either starts, Highbridge adds the location type to its
> existing connected-device service. The notification title says "wardriving (using location)" or "recording a track
> (using location)" and has a "Stop using location" button. The location type is removed when both stop. Highbridge does
> not request ACCESS_BACKGROUND_LOCATION. Coverage samples are uploaded only if the user separately agrees to share
> them, after a prominent disclosure.

**Code behaviour (0.22.3):**
- The location type is claimed only while `MeshBridgeService.needsLocation` (wardriving or tracking) **and** location
  permission is held (`goForeground`).
- If Android refuses the location type (for example when started from the background), the service falls back to
  connectedDevice and **stops** wardriving and track recording (`locationRefused` → `RadioManager` stops both and shows a
  message). Location work never continues under a service type that doesn't cover it.
- If location permission is revoked, location work stops (`onResume` check and `LocationScheduler.stop()`).
- Precise location is asked at the moment the user starts wardriving or a track (`rememberPermissionAsk("location-precise")`).

## 3. Video demonstration scripts (record on a physical device, Android 14 or 15)

Upload unlisted to YouTube and paste the links into Play Console. No real messages or SOS need to be transmitted. Use a
radio on a test channel, or show the "no radio" path for the location video.

**Video A: connectedDevice (≈60 s)**
1. Open Highbridge → Radio → connect a radio over Bluetooth (show the Nearby devices permission prompt with its in-app
   explanation first).
2. Pull down the notification shade: show "Connected to your radios" with Check in / Disconnect buttons.
3. Turn the screen off for 10 s, turn it on, and show a message received during that time (send one from a second radio
   on a private test channel).
4. Tap **Disconnect** in the notification: show the notification disappear.

**Video B: location (≈90 s)**
1. Tools → Wardriving → Start. Show the in-app explanation, then the precise-location permission dialog → Allow while
   using the app.
2. Show the coverage consent dialog. Tap **Keep on my phone** (no upload) for the video.
3. Pull down the shade: title "Highbridge: wardriving (using location)", text "Recording coverage with your location ·
   …", button **Stop using location**.
4. Lock the screen for 15 s, unlock, and show samples added to the log.
5. Tap **Stop using location**: show the "Stopped using location" message and the notification returning to the radio
   status.
6. Optional: Tools → Tracks → Record, and show the same notification wording for tracks.
