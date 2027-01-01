# Working on Highbridge

Highbridge ships on three platforms from this one repository. **Every change that people can see or use goes into all three** unless the hardware makes it impossible, in which case the change notes say so.

| Platform | Where it lives | Notes |
|---|---|---|
| Android | `app` (editions `full` and `lite`), `wear` | Google Play builds use `-Phb.play`; F-Droid builds use `-Phb.liteOnly` |
| Windows | `desktop` | Installer, MSI and portable edition; Bluetooth through `desktop/ble-helper` (C#) |
| macOS | `desktop` (the same code as Windows) | DMG for Apple Silicon and Intel; Bluetooth through `desktop/macos-ble` (Swift). See [desktop/MACOS.md](desktop/MACOS.md) |
| Web | `web` | Kotlin/Wasm + Compose, served at stpaulmesh.com/highbridge/web. Shares the radio code like the desktop does; see [web/README.md](web/README.md) |

## Shared code

- The Windows and macOS app is one Compose Desktop app. Platform differences go through `Install.isMacOS` (in `DesktopUpdater.kt`): wording ("Match Windows" or "Match macOS"), key names (Alt or ⌘ and Option, Ctrl or Option, Enter or Return, Backspace or Delete), serial ports (`COM3` or `/dev/cu.*`), Bluetooth pairing and updates.
- The desktop app compiles some of the Android app's files directly. They're listed in `sharedSources` in `desktop/build.gradle.kts`. A shared file must be plain Kotlin (Compose runtime and coroutines are fine, Android APIs aren't). When you add one, add it to that list.
- Text goes through `tr()`, keyed by the English. Every new string needs Spanish and Norwegian (Bokmål): `app/src/main/java/org/highbridge/app/ui/I18n*.kt` for both apps, `desktop/.../DesktopText.kt` for desktop-only text. On the desktop, `Text` translates by itself; use `RawText` for names and messages.

## Checklist for a change

1. Android: the feature, its Settings entry and Spanish and Norwegian text.
2. Desktop: the same feature for Windows and macOS, with platform wording and keys through `Install.isMacOS`.
3. Docs: `README.md` (Android and desktop lists), `FEATURES.md`, and `desktop/MACOS.md` under "What to test" for anything macOS should check on real hardware.
4. Tests, each run on its own:
   ```
   ./gradlew :app:testFullDebugUnitTest
   ./gradlew :app:compileLiteDebugKotlin
   ./gradlew :app:lintFullDebug
   ./gradlew -Phb.desktopOnly=true :desktop:test
   ./gradlew -p web :core:wasmJsNodeTest wasmJsBrowserDistribution
   ```
   The macOS workflow also runs the desktop tests and builds both DMGs on every push to `main`.
5. A new version: `versionCode` and `versionName` in `app/build.gradle.kts`, the same in `wear/build.gradle.kts` (code + 1,000,000), `appVersion` in `desktop/build.gradle.kts` and `web/build.gradle.kts`, `CURRENT_PROJECT_VERSION` and `MARKETING_VERSION` in `ios/project.yml`, the version line in `FEATURES.md`, the build entry (`versionName`, `versionCode`, `commit`) and `CurrentVersion`/`CurrentVersionCode` in `store/fdroid/com.stpaulmesh.highbridge.yml` (it holds only the newest version; once Highbridge is on F-Droid, F-Droid adds new versions from the tags by itself), and `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (500 characters at most).

## Merging and releases

Pull requests the repository owner opens from a branch here merge on their own once every check on them has passed: the Android build, which runs on every pull request, and the web and macOS checks when their files change. Drafts are left alone, so use "Convert to draft" to keep a pull request open. Pull requests from forks or from anyone else are always merged by hand. GitHub may refuse to let a workflow merge changes to the workflow files themselves; merge those by hand too.

When the version on `main` (step 5 above) is newer than the latest release and the same in all four build files, the Merge and release workflow tags `main`, publishes the release with GitHub's generated notes and starts the Release workflow, which builds the Android, Windows and Mac files and the iPhone simulator app and adds SHA-256 checksums. If the versions don't match, nothing is released and the workflow says which one is off. See [`.github/workflows/merge-and-release.yml`](.github/workflows/merge-and-release.yml).

Publishing a release by hand works the same way:

```
gh release create v0.13.0 --target main --title v0.13.0 --generate-notes
```

The Mac disk images aren't signed or notarized yet, so they're marked as a preview on stpaulmesh.com. The macOS workflow also builds them from every push to `main` for testing.
