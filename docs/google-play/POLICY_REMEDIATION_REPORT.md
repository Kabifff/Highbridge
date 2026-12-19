# Google Play policy remediation report: Highbridge 0.22.3

Work done in a Linux cloud container from a read-only clone of `Kabifff/highbridge` at `ce7f61a`. The original audit
reports (`.scratch/`) were on the Windows machine and not available here, so findings were re-derived from the code. All
changes are uncommitted in the working tree. Nothing was pushed, uploaded or published.

## Readiness

| Category | Status |
|---|---|
| Code remediation | **Done**, compiled, unit-tested |
| Play build (unsigned) | **Done**, validated, in `build/Play-0.22.3/` |
| Signing | **Blocked here**: needs the Windows key (no new key created) |
| Policy documents | **Drafted**. Server-side facts marked [CONFIRM] |
| Website / policy publication | **Developer action** |
| Play Console forms | **Developer action** (answers proposed) |
| Device testing | **Not run** (no devices); plan provided |
| Overall | **Ready for developer review and signing. Not ready to submit** until §"Blocking items" are done. Approval is not guaranteed |

### Blocking items before submission
1. Publish a privacy policy that matches the app (the live one says only anonymous coverage data is sent).
2. A monitored abuse/child-safety contact and published child-safety standards.
3. Signed bundles from the existing upload key.
4. Data Safety, FGS declarations with videos, app access, content rating in Play Console.

## What changed, by area

| Area | Change | Files |
|---|---|---|
| Runtime permissions | Removed the launch-time request for location, Bluetooth and notifications. Each is now asked in context with an explanation, refusals are remembered, and later taps open settings | `MainActivity.kt`, `ui/Policy.kt` (`Perms`, `rememberPermissionAsk`), `Radio.kt`, `Settings.kt`, `Tools.kt`, `Wardrive.kt`, `Chats.kt` |
| Location opt-in | New "Use this phone's location" switch; GPS starts only when on **and** allowed; stops on revoke; upgrade migration keeps prior behaviour for users who had granted it | `Prefs.kt`, `LocationScheduler.kt`, `HighbridgeApp.kt` |
| FGS location | Location type only while wardriving/tracking and permitted; on refusal falls back to connectedDevice **and stops location work**; notification names the location work with "Stop using location"; track recording now uses the FGS | `MeshBridgeService.kt`, `RadioManager.kt`, `ServiceActionReceiver.kt` |
| Wardriving consent | Consent v2: precise-location purpose, recipient, public map, re-identification risk, home circle, withdrawal limits; old consent no longer counts; sharing re-checked per batch; home-circle samples never sent; custom endpoint needs a confirmation naming the host | `Wardrive.kt`, `Wardriver.kt` |
| UGC | Terms gate before first send (also watch replies); Report user/message (categories, CSAM guidance, preview, user's email app); block filters storage, notifications, media, APRS gateway, automations, bridge, waypoints, watch, search; "Hide" for incoming messages | `ui/Policy.kt`, `Chats.kt`, `Nodes.kt`, `RadioManager.kt`, `BridgeEngine.kt`, `WatchState.kt`, `NewChat.kt` |
| Microphone / PTT | Stops on `ON_STOP`; red banner shows recipient and LIVE state with Stop; honest content descriptions; terms before recording | `Chats.kt` |
| Photos | Preview and confirmation with recipient, channel warning and metadata note before sending | `Chats.kt` |
| Crash reports | Default remains "Ask me first"; Privacy and data shows the choice, pending count, delete; watch crashes follow the phone's policy | `CrashReports.kt`, `ui/Policy.kt` |
| Webhooks/IFTTT | https required (http only on LAN); private-message text redacted for catch-all rules; disclosure under each field | `pro/Automations.kt`, `screens/Automations.kt` |
| Privacy and data screen | Where data goes, switches, crash reports, terms, permissions, erase everything | `ui/Policy.kt`, `MainActivity.kt`, `Settings.kt` |
| SOS / radio law | No-guarantee notes on Check-in, phone buttons, watch SOS confirm; radio-law text in Terms | `Tools.kt`, `MorseScreens.kt`, `wear/MainActivity.kt` |
| Wear OS | Phone-required text, privacy text, SOS note (es/nb resources) | `wear/` |
| i18n | ~130 new strings in es and nb (`I18nPolicy`); wardriving consent also fr/de; wear strings as resources | `I18nPolicy.kt`, `I18n*.kt`, `wear/res/values-*` |
| Build | Room 2.6.1 → 2.8.4 with `ksp.useKSP2=true` (project-level, checked in); 0.22.3 / 43 / 1000043; changelog 43 | `app/build.gradle.kts`, `wear/build.gradle.kts`, `gradle.properties`, fastlane |
| Store listing | Removed absolute "never a server" claim, sideload pointer and implied legal guarantee; added SOS and sharing qualifiers | `fastlane/.../full_description.txt`, [STORE_LISTING.md](STORE_LISTING.md) |
| Tests | `PolicyTest` (8 tests) | `app/src/test/.../PolicyTest.kt` |

## Constraints respected

No ads, analytics, telemetry, accounts, subscriptions or new external services were added. No centralised message routing.
Encryption, PIN, backups, duress features and local privacy controls are unchanged. No application ID change. No
destructive migration. No unrelated dependency upgrades. Lint, tests and compiler checks were not disabled. No
`ACCESS_BACKGROUND_LOCATION`. No microphone FGS. No signing key generated, read or uploaded. No secrets in code or docs.

## Known residual issues

| # | Issue | Severity | Note |
|---|---|---|---|
| R1 | App lint crashes in lint's Gradle-script analyser (pre-existing at `ce7f61a`) | Medium (tooling) | Run on Windows; consider an AGP update separately |
| R2 | Abuse reports go to `bugs@stpaulmesh.com` | High until resolved | Needs a monitored address (MANUAL_ACTIONS B3) |
| R3 | Server retention claims unverifiable from the app | High for Data Safety accuracy | MANUAL_ACTIONS B1 |
| R4 | Bridged messages are attributed to the bridge node | Low | Radio identity limitation; documented in the Moderation Policy |
| R5 | Chat list preview can show a message received before a block | Low | Until a newer message arrives |
| R6 | Watch UI is otherwise English-only | Low | New strings translated |
| R7 | Android Auto mention requires Auto opt-in | Medium | STORE_LISTING |
| R8 | No device testing done | High | RELEASE_TEST_RESULTS §3 |
