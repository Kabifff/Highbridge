# Release test results: 0.22.3

Run on 2026-12-19 in a Linux cloud container (no devices, no radio hardware, no signing key). Automated results below
were actually run. §3 lists manual checks that were **not** run and must be done on devices. No radio messages, SOS,
locations, crash reports, webhooks or emails were transmitted during testing.

## 1. Automated

| Command | Result |
|---|---|
| `./gradlew -Phb.play=true :app:compileLiteReleaseKotlin :wear:compileReleaseKotlin` | ✅ BUILD SUCCESSFUL |
| `./gradlew :app:compileFullReleaseKotlin` (Full edition, no `hb.play`) | ✅ BUILD SUCCESSFUL |
| `./gradlew -Phb.play=true :app:testLiteDebugUnitTest :wear:testDebugUnitTest` | ✅ 132 tests, 0 failed, 9 skipped (`StoreScreenshots`/`StoreGraphics`, opt-in with `-Phb.shots`). Wear: no unit tests (NO-SOURCE) |
| `./gradlew :app:testFullDebugUnitTest` | ✅ 132 tests, 0 failed, 9 skipped |
| `MigrationTest` on Room 2.8.4 | ✅ passed (included above); exported schemas unchanged |
| `./gradlew -Phb.play=true :wear:lintRelease` | ✅ 0 errors, 10 warnings (GradleDependency ×7, NewerVersionAvailable, ObsoleteSdkInt, DataExtractionRules) |
| `./gradlew -Phb.play=true :feature-bridge:lintRelease` | ✅ 0 errors, 7 warnings (dependency versions, `getIdentifier`, `SharedPreferences.edit` KTX). All pre-existing code |
| `./gradlew -Phb.play=true :app:lintLiteRelease` | ❌ **Lint tool crash**, not a finding: `findFirCompiledSymbol only works on compiled declarations` in `UastGradleVisitor.visitBuildScript`. **Reproduced on the unmodified original commit `ce7f61a`** in a clean worktree, so it is pre-existing in this toolchain. Lint was not disabled or baselined. Developer: run app lint on Windows; if it also crashes there, report it upstream or upgrade AGP when convenient |
| `./gradlew -Phb.play=true :app:bundleLiteRelease :wear:bundleRelease` | ✅ both bundles built (unsigned) |
| `bundletool validate` (1.18.1) | ✅ both bundles |
| Manifest / BuildConfig / 16 KB / Python checks | ✅ see `build/Play-0.22.3/BUILD_VERIFICATION.md` |

### New tests (`app/src/test/java/org/highbridge/app/PolicyTest.kt`, 8 tests)

| Test | Covers |
|---|---|
| `coverageSharingNeedsCurrentConsent` | Upload needs switch on **and** consent version 2; old consent (v1) doesn't count |
| `homeCircleHidesNearbySamples` | Home privacy circle maths, blank/garbage home |
| `webhooksNeedHttpsExceptOnYourOwnNetwork` | https allowed; http only for localhost/.local/10./192.168./127./172.16–31 |
| `catchAllRulesNeverSendPrivateMessageText` | DM text redacted for catch-all rules, kept for a rule scoped to that chat, channels unchanged |
| `abuseReportHoldsOnlyWhatWasChosen` | Message text left out unless ticked; caps; contact optional; identity caveat |
| `blockedSendersAreNotBridged` | Bridge engine drops blocked senders, passes others |
| `termsPointsAndReasonsAreTranslated` | Terms points, report categories and SOS note in es/nb |
| `policyTranslationsAreComplete` | es and nb cover the same keys; placeholders preserved |

The existing `WardriveRulesTest.everyWardriveStringIsTranslated` caught the new wardriving consent strings missing in
French and German; they were added.

## 2. Code review findings fixed during verification

- A location guard had been pasted into `PowerProfileManager.start()` as well, which would have stopped power profiles
  for anyone with location off. Removed.
- Six new strings (microphone content descriptions, Bluetooth explanations) were missing translations. Added.
- Wear `app_name` flagged MissingTranslation after adding es/nb resources. Marked `translatable="false"` (brand name).

## 3. Manual checks: NOT RUN (need devices)

| # | Area | Steps | Expected |
|---|---|---|---|
| M1 | Fresh install, Android 14/15 | Launch | No permission dialogs. Welcome shows privacy notice + policy link |
| M2 | Upgrade from 0.22.2 with location allowed | Install over | "Use this phone's location" is on (migration). Without prior permission: off |
| M3 | Connect | Radio → Connect | Explanation, then Nearby devices. Deny → message + "Allow Bluetooth"; second deny → settings |
| M4 | Notifications | Connect the first radio | POST_NOTIFICATIONS asked once |
| M5 | Location switch | Settings → Location → toggle | Asks approximate location; off stops GPS (no location icon) |
| M6 | Revoke | Revoke location in system settings, return | GPS stops, no crash; wardriving/track stop with a message |
| M7 | Wardriving | Start | Precise permission → consent v2 dialog → notification "wardriving (using location)" with Stop |
| M8 | Background refusal | Start wardriving, revoke precise location in settings while running | FGS falls back; wardriving stops with explanation |
| M9 | Tracks | Record | Precise permission; notification "recording a track (using location)"; Stop works |
| M10 | Terms | Send first message | Terms dialog; decline → nothing sent, toast; accept → sent |
| M11 | Photo | Pick a photo | Preview dialog with recipient and channel warning; cancel sends nothing |
| M12 | Voice / PTT | Record, then press Home | Recording stops immediately; banner visible while recording |
| M13 | Report | Message → Report → Review | Preview text, recipient; opens email app (do **not** send) |
| M14 | Block | Block a node | Its messages vanish from chat, search and watch; bridge doesn't relay it |
| M15 | Webhook | Enter `http://example.com` | Rejected with message; disclosure visible |
| M16 | Crash reports | Privacy and data | Default "Ask me first"; delete saved reports works |
| M17 | Erase everything | Privacy and data | Confirm → app data erased, app closes |
| M18 | Languages | Switch to Español / Norsk | New screens translated |
| M19 | Full edition | Install full build | Reticulum and self-update still work |
| M20 | Wear | [WEAR_OS_TEST_PLAN.md](WEAR_OS_TEST_PLAN.md) | |

## Dependency security update (Dependabot)

Changes: Gradle wrapper 8.14.3 → 8.14.4; Wire plugin and runtime 5.3.11 → 6.4.7; org.json 20240303 → 20261213 (desktop, app tests);
build-classpath constraints in both root build files for netty 4.1.142, Bouncy Castle 1.87, jose4j 0.9.7, jdom2 2.0.6.1,
commons-compress 1.28.0, guava 33.8.0-jre, protobuf 3.25.9, org.json 20261213 (build tooling only, not shipped).

| Command | Result |
|---|---|
| `./gradlew :desktop:compileKotlin :desktop:test :app:testFullDebugUnitTest :app:compileFullReleaseKotlin` | PASS |
| `./gradlew -Phb.play=true :app:testLiteDebugUnitTest :app:bundleLiteRelease :wear:bundleRelease` | PASS (bundles rebuilt; new checksums in build/Play-0.22.3/SHA256SUMS.txt) |
| `./gradlew -p web ...` compile/tests | NOT RUN here: the build container's proxy blocks the Yarn download needed by kotlinWasmToolingSetup. Run CI or a local build. |

Not changed: the Kotlin Gradle plugin advisory for the main build (fixed only in Kotlin 2.4.20+; the main build is on 2.1.0 and upgrading needs a separate KSP/Compose/Room re-qualification).
Also fixed: the desktop build was missing `I18nPolicy.kt` in its shared-source list, and French/German strings for the new policy screens were added.

## Dependency cleanup (after 0.22.3)

- The Kotlin Gradle plugin is declared as 2.2.21. Wire 6.4.7 had already raised it from the declared 2.1.0, so the compiler is unchanged. KSP moves to the matching 2.2.21-2.0.5.
- `gradle/security-floors.gradle.kts` sets version floors in the configurations that plugins resolve for themselves, in both the main and web builds. These are Android's test platform, KSP's processor classpath, the Kotlin plugin's Bouncy Castle and Swift-export tools, and unit tests. The floors are netty 4.1.142, Bouncy Castle 1.87, OpenTelemetry 1.67.0, guava 33.8.0 and protobuf 3.25.9.
- The resolved runtime classpaths of every shipped app (phone Lite and Full, watch, desktop and web) are identical before and after this change.

| Command | Result |
|---|---|
| `./gradlew :app:testLiteDebugUnitTest :app:assembleLiteDebug :app:assembleFullDebug :wear:assembleDebug :app:testFullDebugUnitTest :desktop:test` | PASS |
| `./gradlew -Phb.play=true :app:bundleLiteRelease :wear:bundleRelease` | PASS |
| `./gradlew -p web :core:wasmJsNodeTest` | NOT RUN here (the container's proxy blocks the Yarn download), so CI has to check it |

Dependabot alert #53 (Kotlin Gradle plugin, patched in 2.4.20) stays open until the main build moves to Kotlin 2.4.

## Kotlin 2.4.21 (Dependabot, CVE-2026-53914)

- The main build moves from Kotlin 2.2.21 to 2.4.21, the version `web/` uses, and KSP from 2.2.21-2.0.5 to 2.3.16. This covers the Kotlin Gradle plugin advisory left open above.
- `android { kotlinOptions { … } }` is replaced by `kotlin { compilerOptions { … } }` in every Android module. The JVM target is still 17.
- In the resolved runtime classpaths of the phone (Lite and Full), watch and desktop apps, only the Kotlin standard library changes (2.2.21 → 2.4.21).

| Command | Result |
|---|---|
| `./gradlew :app:testLiteDebugUnitTest :app:assembleLiteDebug :app:assembleFullDebug :wear:assembleDebug :desktop:test :desktop:createDistributable` | PASS |
| `./gradlew :app:testFullDebugUnitTest` | PASS on a second run. `LinkTest.mqttSessionEndsWithItsRadio` failed once in the first: MQTT stops just before the radio's state changes, and the test can look in between |
| `./gradlew assembleLiteRelease assembleFullRelease` | PASS |
| `./gradlew -Phb.play=true bundleLiteRelease :wear:bundleRelease` | PASS |
| `./gradlew :app:lintFullDebug` | FAIL: lint itself crashes (`findFirCompiledSymbol`), and does the same on Kotlin 2.2.21 |
