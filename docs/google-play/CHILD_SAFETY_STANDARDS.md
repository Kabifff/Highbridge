# Child safety standards (Highbridge)

> Google Play requires apps in social/communication categories to publish externally accessible child sexual abuse and
> exploitation (CSAE) standards and to name a point of contact. Publish this text at a stable public URL **[CONFIRM: e.g.
> https://stpaulmesh.com/highbridge-child-safety]** and enter that URL and the contact in Play Console › App content ›
> Child safety standards.

## Our standard

Highbridge prohibits child sexual abuse and exploitation (CSAE) and child sexual abuse material (CSAM) in any form,
including grooming, sextortion, trafficking, and sexualised content involving minors. This is in the in-app Terms
summary that every user agrees to before sending, and in the Community Guidelines.

## How users report

- In the app: open the message or the sender's node details, tap **Report**, choose **Child sexual abuse or
  exploitation**. The app tells the user to call local emergency services if a child is in danger and points to the NCMEC
  CyberTipline (report.cybertip.org). It tells them **not** to save, forward or attach images. The report contains no
  media.
- By email: **[CONFIRM: monitored child-safety contact; currently bugs@stpaulmesh.com]**.

## How we respond

1. Child-safety reports are reviewed with priority **[CONFIRM: e.g. within 24 hours]**.
2. Where we obtain actual knowledge of apparent CSAM, we report it to NCMEC (US) **[CONFIRM: obligation and process for the
   developer's jurisdiction]** or the relevant national hotline/authority, and preserve only what the law requires.
3. We notify operators of infrastructure we run or can contact (MQTT, bridges, APRS gateways), and recommend users block
   the sender.
4. We never redistribute reported media.

## Technical facts relevant to CSAE

- Highbridge has no central server or content store. It cannot scan or remove content on other people's radios.
- Photos sent over LoRa are reduced to ≤160 px thumbnails, and metadata is removed.
- Users can block senders. Blocked senders' content is dropped before storage, notifications and forwarding.
- The app is not directed to children and is not part of the Designed for Families programme.

## Point of contact

**[CONFIRM: name/role and email of the person responsible for child-safety compliance]**
