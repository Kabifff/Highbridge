# Manual actions required before submitting 0.22.3

The remediation was done in a Linux cloud container, not on the developer's Windows machine. It had no signing key,
no Play Console access and no website access. Everything below has to be done by the developer.

## A. Signing (Windows machine)

1. Get the changes onto the Windows machine. They are uncommitted in the cloud session and were **not** pushed; pushing to a branch needs your authorisation.
2. Build and sign with the existing script and key (do **not** create a new key):
   `-Phb.play=true :app:bundleLiteRelease :wear:bundleRelease` with the upload key at
   `%USERPROFILE%\.android\Highbridge-Play\upload.p12` (password from the existing DPAPI-protected file, via
   `Build-Play.ps1`).
3. Verify both signed bundles carry the expected upload certificate:
   ```powershell
   keytool -printcert -jarfile app-lite-release.aab
   keytool -printcert -jarfile wear-release.aab
   ```
   SHA-256 must be `59:94:02:81:2C:4C:89:26:70:6D:4D:7E:81:22:D8:F4:02:48:1E:ED:FD:BB:27:BD:57:4F:C7:7D:2D:BC:23:45`.
4. Regenerate `SHA256SUMS.txt` for the **signed** files (the sums in `build/Play-0.22.3/` are for the unsigned bundles).

## B. Server, website and contacts

| # | Action | Why |
|---|---|---|
| B1 | Confirm and document retention: coverage (raw vs ~150 m aggregates), bug reports at stpaulmesh.com and Resend, IP/Cloudflare logs | Privacy policy and Data Safety accuracy |
| B2 | Publish the updated privacy policy ([PRIVACY_POLICY.md](PRIVACY_POLICY.md)) at `https://stpaulmesh.com/highbridge-privacy`, resolving every **[CONFIRM]** | Policy currently says the only data sent is anonymous coverage data |
| B3 | Create a monitored abuse/child-safety address (e.g. `abuse@` / `safety@stpaulmesh.com`). If it differs from `bugs@stpaulmesh.com`, change `Terms.REPORT_TO` in `app/src/main/java/org/highbridge/app/ui/Policy.kt` and rebuild | Reports currently go to the bug inbox |
| B4 | Publish Terms of Use, Community Guidelines and Child Safety Standards at public URLs | Play UGC and child-safety requirements |
| B5 | Name a child-safety point of contact | Play Console › Child safety standards |
| B6 | Decide the data-deletion request route | Data Safety form |

## C. Play Console

| # | Action | Reference |
|---|---|---|
| C1 | Confirm version code 43 (phone) and 1000043 (watch) have never been uploaded to any track | Play Console › App bundle explorer |
| C2 | Data Safety form | [DATA_SAFETY_ANSWERS.md](DATA_SAFETY_ANSWERS.md), [DATA_SAFETY_WORKSHEET.md](DATA_SAFETY_WORKSHEET.md) |
| C3 | Foreground service declarations + two videos | [FOREGROUND_SERVICE_DECLARATIONS.md](FOREGROUND_SERVICE_DECLARATIONS.md) |
| C4 | App access instructions | [APP_ACCESS_INSTRUCTIONS.md](APP_ACCESS_INSTRUCTIONS.md) |
| C5 | Content rating questionnaire: users interact / share location / user-generated content = yes | IARC |
| C6 | Child safety standards URL and contact | B4, B5 |
| C7 | Store listing: paste es/nb replacements; review screenshots; Android Auto opt-in or remove mention | [STORE_LISTING.md](STORE_LISTING.md) |
| C8 | Wear OS form factor: screenshots, opt in, upload the wear bundle in the same release | [WEAR_OS_COMPLIANCE.md](WEAR_OS_COMPLIANCE.md) |
| C9 | Privacy policy URL field matches B2 | — |
| C10 | Location permissions declaration (if prompted): precise location in a foreground service for wardriving and track recording, user-started; no background location | FGS doc §2 |

## D. Testing on devices (not possible here)

- Manual checks in [RELEASE_TEST_RESULTS.md](RELEASE_TEST_RESULTS.md) §3 on Android 14/15 with a real radio.
- Wear OS plan [WEAR_OS_TEST_PLAN.md](WEAR_OS_TEST_PLAN.md).
- Pre-launch report in Play Console (internal testing track) before production rollout.

## E. Repository

- Review the diff (Changes panel), then commit and push yourself, or authorise a push.
- `local.properties` (SDK path from the build container) is git-ignored. Do not commit it.
