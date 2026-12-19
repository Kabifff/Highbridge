# Data Safety worksheet (for filling in Play Console)

Use with [DATA_SAFETY_ANSWERS.md](DATA_SAFETY_ANSWERS.md). Tick each item in Play Console, then record who checked it and when.

| # | Step | Source of truth | Done |
|---|---|---|---|
| 1 | Confirm server-side retention (coverage raw vs aggregated, bug report storage, email provider retention, IP/Cloudflare logs) | Developer / server config | ☐ |
| 2 | Update the public privacy policy to match item 1 and [PRIVACY_POLICY.md](PRIVACY_POLICY.md) | Website | ☐ |
| 3 | Decide the deletion-request answer and the contact route | Developer | ☐ |
| 4 | Data collection: Yes. Encrypted in transit: No | Answers §1 | ☐ |
| 5 | Location: precise + approximate, optional, app functionality; decide "shared" | Answers table | ☐ |
| 6 | Personal info: email (optional, developer communications); name and other info (decide) | Answers table | ☐ |
| 7 | Messages: other in-app messages (abuse reports; user-enabled forwarding) | Answers table | ☐ |
| 8 | App info and performance: crash logs + diagnostics, optional | Answers table | ☐ |
| 9 | App activity: other user-generated content (bug/abuse report text) | Answers table | ☐ |
| 10 | Photos, audio, device IDs, contacts, files, financial, health: not collected | Inventory §5–6 | ☐ |
| 11 | Re-check after any change to `Wardriver`, `BugReport`, `CrashReports`, `Automations`, `AbuseReport` or a new network call | Code | ☐ |

Quick audit command (finds network calls to re-check against the inventory):

```bash
grep -rnE "https?://|openConnection|Socket\(|okhttp|HttpURLConnection" app/src/main feature-* core* --include=*.kt | grep -v I18n
```
