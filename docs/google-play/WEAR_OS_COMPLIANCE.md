# Wear OS compliance review (wear module, 0.22.3)

| Item | Status | Evidence |
|---|---|---|
| Same application ID as the phone app | ✅ `com.stpaulmesh.highbridge` | `wear/build.gradle.kts` |
| Version code distinct from phone | ✅ phone 43, watch 1 000 043 | `app/` and `wear/build.gradle.kts` |
| targetSdk / minSdk | ✅ 36 / 30 (Wear OS 3+) | `wear/build.gradle.kts` |
| `android.hardware.type.watch` declared | ✅ | `wear/src/main/AndroidManifest.xml` |
| Standalone flag | ✅ `com.google.android.wearable.standalone=false`. The radios connect to the phone, so the watch app needs the phone app | manifest |
| Phone-required messaging | ✅ When the phone isn't reachable the home screen says: "Phone not reachable. This watch app needs Highbridge on your paired phone." (translated es/nb) | `wear/.../MainActivity.kt`, `res/values*/strings.xml` |
| Permissions | ✅ Only `VIBRATE`. No location, microphone, body sensors or network permissions on the watch | manifest |
| Backup | ✅ `allowBackup=false` | manifest |
| Privacy disclosure on the watch | ✅ Home list ends with what the watch syncs, where replies/SOS go, crash handling and the policy URL | `watch_privacy` string |
| SOS wording | ✅ Confirmation says it goes to every connected radio with location, delivery isn't guaranteed and it doesn't call emergency services | `sos_confirm_note` string |
| Crash reports | ✅ Saved on the watch and handed to the phone (`PATH_REPORT`). The phone applies the user's crash policy (Off discards; Ask requires a tap) and scrubs the report before any upload | `AndroidReports.fromWatch` |
| Blocked senders | ✅ The phone filters blocked senders out of the chat list it syncs | `app/.../wear/WatchState.kt` |
| Terms before sending from watch | ✅ The phone refuses watch replies (`PATH_SEND`) until the Terms are accepted on the phone | `WatchState.kt` |
| Swipe to dismiss / back | ✅ Compose `BackHandler` on sub-screens; Wear Compose Scaffold with TimeText and PositionIndicator | `MainActivity.kt` |
| Round and square screens | ⚠ Uses Wear Compose `ScalingLazyColumn`-style lists with centred text. Verify on a round 1.2" emulator and a square device: see [WEAR_OS_TEST_PLAN.md](WEAR_OS_TEST_PLAN.md) | — |
| Language | ⚠ The watch UI is otherwise English-only. The new 0.22.3 strings are translated (es, nb) | `res/values-es`, `res/values-nb` |
| Store listing | ⚠ Play Console needs Wear OS screenshots (at least one, 384×384 or larger, no device frame) and the Wear OS form factor opted in | Play Console |
| Data Layer | ✅ Uses Google Play services Wearable (`play-services-wearable` 18.2.0), applied only for `-Phb.play` | `app/play.gradle.kts` |

## Build

The Play bundle pair is built with `-Phb.play=true :app:bundleLiteRelease :wear:bundleRelease` (never
`-Phb.liteOnly=true`, which excludes `:wear`). Both bundles must be signed with the same upload key and uploaded to the same
release, the watch bundle to the Wear OS form factor track.
