# Privacy policy: changes needed against the published version

The published policy at https://stpaulmesh.com/highbridge-privacy (effective 27 Nov 2026, updated 3 Dec 2026) was read
during this remediation. Its website source is not in this repository, so the developer has to apply these changes there.
The draft is [PRIVACY_POLICY.md](PRIVACY_POLICY.md) / [PRIVACY_POLICY.html](PRIVACY_POLICY.html).

| # | Published policy | Problem | Change in the draft |
|---|---|---|---|
| 1 | Intro: "the only data sent to the project is anonymous coverage data" | Contradicts its own bug/crash report and email sections. Play reviewers compare the policy with the Data Safety form | Summary lists every flow to stpaulmesh.com: coverage (optional), bug reports, crash reports, abuse reports |
| 2 | "Anonymous" coverage data | Positions with timestamps at ~10 m can re-identify home and routes | Says no names/IDs are sent, warns about journeys, explains the home privacy circle |
| 3 | No contact other than a web form | Play requires a privacy contact; abuse and child-safety reports need a monitored route | Adds a contact placeholder **[CONFIRM]** and the abuse report route |
| 4 | Permissions not described | Play's prominent-disclosure and permission rules expect them | New §2 lists each permission, when it is asked, and that background location is not requested |
| 5 | Crash reports not described as consent-based | Default is now "Ask me first" with a visible switch | §3 explains Ask / Automatic / Off and watch crash handling |
| 6 | Webhooks/IFTTT listed without detail | The app now redacts private-message text for catch-all rules and requires https | Table row explains what is sent |
| 7 | No abuse reporting, block or terms | New UGC features in 0.22.3 | §3 abuse reports, §7 choices |
| 8 | "stpaulmesh.com keeps nothing" / "only ~150 m totals, no IPs" | Cannot be verified from the app. Cloudflare and email providers may log | Marked **[CONFIRM]**. Publish only what is verified |
| 9 | No statement on deletion | Data Safety asks about deletion requests | §7 adds in-app erase and a request route **[CONFIRM]** |
| 10 | No mention of Wear OS app | Wear app is part of the Play bundle | Covered in §3 and §4 |
| 11 | Effective date in the future relative to some builds | Confusing for reviewers | Set the date when publishing |

After publishing, check that the URL in the Play Console and in the app (`Terms.PRIVACY_URL` =
`https://stpaulmesh.com/highbridge-privacy`) serves the new text without a login, and that it is reachable from the
store listing.
