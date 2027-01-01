# Highbridge for iPhone

An early version of Highbridge for iPhone and iPad. It is built from the same code as Highbridge for the web: the
radio code of the Android, Windows and Mac apps (`web/core`) and one Compose user interface (`web/src/commonMain`),
compiled for iOS. This folder holds the small Swift app around it and its Xcode project settings.

## What works

- Meshtastic and MeshCore radios, including WhisperOS, over **Bluetooth** (Highbridge lists the radios it finds) and
  **Wi-Fi** (the radio's address: Meshtastic on port 4403, MeshCore companions on port 5000).
- Chats, with the All, Unread, Channels and Direct filters, and a long press to delete or leave a chat or channel (with or
  without its messages); nodes; channels (Saint Paul Mesh in one tap, joining by
  link or name, private channels, sharing links); your name on the mesh; light, dark and pure black themes.
- **A node's page**: your own name for it, a star for favorites, its signal, battery and position (with grid square),
  telemetry with small charts, traceroutes, a Meshtastic node's neighbors, ignore and remote admin, and for MeshCore
  contacts their path, permissions and the repeater, room server and sensor admin.
- **Each radio's own settings**, the same panels as the Android and desktop apps: every Meshtastic radio and module
  setting (and the same for another node, over the mesh), every MeshCore setting, power plans with an automatic
  switch when the radio's battery runs low, Meshtastic lockdown and the radio's screen mirrored on the phone.
- Problem reports to bugs@stpaulmesh.com, asked about once, as in the other apps. A crash is kept and offered the
  next time Highbridge starts.

iPhones can't use USB radios, and they can't capture the volume buttons, so those features of the Android app won't
come to iPhone.

## Coming next

The goal is everything the Android app has that an iPhone allows. Because the iPhone and the web version share their
code, most of these reach the web version too. In rough order:

1. The map, with offline tiles.
2. Field tools, wardriving and sharing your position.
3. Notifications, staying connected in the background, and Spanish, Norwegian, French and German.
4. The bridge, APRS, saving and loading radio backups as files, and the rest.

## How it's built and checked

GitHub builds it on a Mac for every pull request that touches it (`.github/workflows/ios.yml`): the radio code's
tests run in the iPhone simulator, then the screens are drawn there with a radio in software and every settings
section open (`web/src/iosTest`), then the app is built, started in the simulator and photographed. The app and
the pictures are in that run's artifacts.

Each release also carries the simulator app as `Highbridge-iOS-Simulator-only.app.zip`, built by the Release
workflow. It runs only in the iPhone simulator on an Apple silicon Mac, not on an iPhone.

To build it yourself you need a Mac with Xcode, and [XcodeGen](https://github.com/yonaskolb/XcodeGen)
(`brew install xcodegen`):

```
cd ios
xcodegen generate
open Highbridge.xcodeproj
```

Pick an iPhone simulator, or your own iPhone, and press Run. Xcode runs Gradle to build the Kotlin half
(`./gradlew -p web :embedAndSignAppleFrameworkForXcode`).

**On your own iPhone, for free:** in the Highbridge target's Signing & Capabilities, choose your Apple Account as
the Team and change the bundle identifier to something of your own (com.yourname.highbridge). A free account's
signature lasts 7 days; run it again from Xcode after that.

## Getting it to other people

Sharing an iPhone app with others needs Apple's signing through the Apple Developer Program: TestFlight for testers,
and later the App Store. That decision is still open, so for now there are no iPhone downloads.

## Version

`MARKETING_VERSION` and `CURRENT_PROJECT_VERSION` in `project.yml` match `versionName` and `versionCode` in
`app/build.gradle.kts`; the iOS check fails when they don't.
