# Abuse reporting workflow

## User side (implemented in 0.22.3)

1. Long-press / open a message → **Report**, or open a node → **Report**.
2. Choose a category: Harassment or threats · Child sexual abuse or exploitation · Sexual or explicit content · Hate speech
   or incitement to violence · Illegal content · Impersonation · Spam or flooding · Jamming or malicious interference ·
   Sharing personal information without consent · False SOS or emergency abuse · Something else.
3. Optional: include the text of that one message (≤300 characters, ticked by default only for message reports), an
   explanation (≤1500 characters), a reply email, and "Also block this sender on this phone".
4. **Review report** shows the exact text and recipient.
5. **Open in email app** opens the user's own email app (`ACTION_SENDTO mailto:`), addressed to `Terms.REPORT_TO`. If
   no email app exists, the app shows the address so the user can write manually.

Example report body:

```
Highbridge abuse report
Category: Spam or flooding
Network: MESHCORE
Sender ID: b0b0b0b0b0b0
Sender name as shown: Bob

What happened:
flooding the channel

App: Highbridge 0.22.3 (Android)
Note: radio names and IDs can be changed or copied by anyone; this identifies a radio, not a person.
```

## Developer side (to be operated by the developer)

**[CONFIRM all of the following before publishing; these are recommendations, not existing capabilities.]**

| Step | Action | Target |
|---|---|---|
| 1 | Monitor the report inbox (recommend a dedicated `abuse@` / `safety@` alias filtered from `bugs@`) | Daily |
| 2 | Triage by subject line `Highbridge abuse report: <category>`. Child-safety first | Same day for child safety |
| 3 | Child safety: follow [CHILD_SAFETY_STANDARDS.md](CHILD_SAFETY_STANDARDS.md). Report to NCMEC/national hotline where required. Do not request or keep images | ≤24 h |
| 4 | Threats to life: advise the reporter to contact police; cooperate with lawful requests | Immediately |
| 5 | Other categories: reply with blocking advice; if the sender uses infrastructure you run or know, notify that operator | ≤72 h |
| 6 | Record: date, category, action taken. Keep no message content beyond what is needed. Delete reports after **[CONFIRM retention]** | |
| 7 | Review trends quarterly; consider defaults (e.g. filters, bridge rules) in releases | |

## Testing without sending

The workflow is tested by `PolicyTest.abuseReportHoldsOnlyWhatWasChosen` (body content and caps). Manual testing
should stop at the email app's compose screen without sending.
