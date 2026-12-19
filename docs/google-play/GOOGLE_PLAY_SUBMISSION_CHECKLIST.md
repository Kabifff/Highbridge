# Google Play submission checklist: Highbridge Lite 0.22.3 (43 / 1000043)

✅ done in this remediation · ☐ developer action · ⚠ needs a decision

## Build and artifacts
- ✅ Version 0.22.3; phone versionCode 43, watch 1000043 (not used anywhere in the repository; ☐ confirm in Play Console)
- ✅ Room 2.8.4 with KSP2 (`ksp.useKSP2=true` in the checked-in `gradle.properties`); schemas unchanged; MigrationTest passes
- ✅ Play pair built with `-Phb.play=true :app:bundleLiteRelease :wear:bundleRelease` (not `hb.liteOnly`)
- ✅ Play bundle has no `REQUEST_INSTALL_PACKAGES`, `SELF_UPDATE=false`, `SHOW_TIPS=false`, flavor `lite` (see BUILD_VERIFICATION.md)
- ✅ Unit tests pass. Wear and feature-bridge lint: 0 errors
- ⚠ `:app:lintLiteRelease` crashes inside lint's Gradle-script analyser; this also happens on the unmodified original commit (see RELEASE_TEST_RESULTS.md)
- ☐ Sign both bundles on Windows with the existing upload key; verify certificate SHA-256 `59:94:02:81:…:23:45`
- ☐ Regenerate SHA256SUMS for the signed files

## Policy (App content)
- ☐ Privacy policy updated and live ([PRIVACY_POLICY.md](PRIVACY_POLICY.md), resolve all [CONFIRM])
- ☐ Data Safety ([DATA_SAFETY_ANSWERS.md](DATA_SAFETY_ANSWERS.md))
- ☐ Foreground service declarations and videos ([FOREGROUND_SERVICE_DECLARATIONS.md](FOREGROUND_SERVICE_DECLARATIONS.md))
- ☐ App access ([APP_ACCESS_INSTRUCTIONS.md](APP_ACCESS_INSTRUCTIONS.md))
- ☐ Content rating questionnaire (UGC, location sharing, user interaction)
- ☐ Child safety standards URL and contact ([CHILD_SAFETY_STANDARDS.md](CHILD_SAFETY_STANDARDS.md))
- ☐ Target audience: 13+ / not for children; not in Designed for Families
- ☐ Ads: "No ads"
- ☐ News app: No · Government app: No · Financial features: None · Health: None

## User-generated content
- ✅ Terms gate before first send (text, photo, voice, reactions, quick replies, watch replies)
- ✅ Block (filters storage, notifications, media, APRS gateway, automations, bridge, watch, search)
- ✅ Report a user and a message (in-app, previewed, sent from the user's email app)
- ✅ Hide incoming messages
- ☐ Monitored abuse inbox; update `Terms.REPORT_TO` if it changes
- ☐ Publish Terms, Community Guidelines, Moderation Policy

## Permissions
- ✅ No permission requests at launch; each asked in context with an explanation; refusals respected (settings link)
- ✅ Location opt-in switch; GPS stops when the switch is off or the permission is revoked
- ✅ No `ACCESS_BACKGROUND_LOCATION`; precise location only for wardriving and tracks, in a visible FGS with Stop
- ✅ Location FGS type only while needed; fallback stops location work
- ✅ Microphone only while recording; stops on `ON_STOP`; clear recording banner
- ✅ Notification permission asked after the first radio connects

## Disclosures
- ✅ Privacy and data screen (menu and Settings)
- ✅ Wardriving consent v2 (recipient, public map, re-identification, home circle, withdrawal); custom endpoint confirmation
- ✅ Webhook/IFTTT disclosure, https enforced, private-message text redacted for catch-all rules
- ✅ Crash reports default "Ask me first"; delete pending reports; watch crashes follow the phone's choice
- ✅ SOS and radio-law notes (Check-in, phone buttons, watch SOS confirm, Terms)
- ✅ New strings in English, Spanish and Norwegian (wardriving consent also French and German)

## Store listing
- ✅ en-US description corrected; changelog 43
- ☐ es/nb replacements pasted ([STORE_LISTING.md](STORE_LISTING.md))
- ⚠ Android Auto mention vs Auto opt-in; trademark names; screenshot review
- ☐ Wear OS screenshots and form factor opt-in

## Release
- ☐ Upload both bundles to internal testing first; check the pre-launch report
- ☐ Manual device tests ([RELEASE_TEST_RESULTS.md](RELEASE_TEST_RESULTS.md) §3, [WEAR_OS_TEST_PLAN.md](WEAR_OS_TEST_PLAN.md))
- ☐ Staged production rollout

Approval by Google Play is not guaranteed; the review may raise issues not covered here.
