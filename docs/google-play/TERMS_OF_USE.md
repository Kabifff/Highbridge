# Highbridge Terms of Use (draft)

> Draft for the developer to publish (for example at stpaulmesh.com/highbridge-terms) and have reviewed by someone
> qualified in the developer's jurisdiction. The in-app summary shown before first sending is `Terms.POINTS` in
> `app/src/main/java/org/highbridge/app/ui/Policy.kt` (Terms version 1). If these terms change materially, raise
> `Terms.VERSION` so users are asked again.

**[CONFIRM: operator name, governing law, contact]**

## 1. What Highbridge is

Highbridge is free, open-source (GPL-3.0-or-later) software that controls your own LoRa radios (Meshtastic, MeshCore)
and related services. It has no accounts. The developer does not run the radio networks you use, and does not route
your mesh messages.

## 2. Agreeing

Before you send your first message, photo or voice message, Highbridge shows a summary of these terms and the Community
Guidelines and asks you to agree. If you decline, you can still receive and read messages, use maps and tools, check in,
send SOS and change settings. You can withdraw your agreement under Settings › Privacy and data. Sending is then
disabled again.

## 3. Your responsibilities

- You are responsible for what you send and for operating your radio lawfully: frequency, power, duty cycle, encryption
  rules and any licence your band requires. Amateur radio, including APRS and Meshtastic licensed mode, requires a
  licence and forbids encryption. Region presets and the airtime meter help but do not guarantee compliance.
- Follow the [Community Guidelines](COMMUNITY_GUIDELINES.md).
- Radio messages are not private by default. Public channels can be received by anyone in range, and bridges, MQTT and
  APRS can carry them to the internet.

## 4. Emergencies

SOS and check-in messages go out over your radios to whoever is in range. **Delivery is not guaranteed** and Highbridge
does not contact emergency services. Highbridge is not a replacement for calling your local emergency number. Sending
false SOS or emergency messages is forbidden.

## 5. Moderation limits

You can block, hide and report people and messages. Blocking works on your phone only. Nobody, including the developer,
can delete a message from other people's radios or switch off radio hardware run by someone else. See the
[Moderation Policy](MODERATION_POLICY.md).

## 6. Third-party services

Maps, MQTT servers, APRS-IS, IFTTT, webhooks and other services you choose to use have their own terms.

## 7. No warranty

Highbridge is provided "as is", without warranty of any kind, as set out in the GNU General Public License version 3,
sections 15–17. **[CONFIRM wording with counsel for consumer-law jurisdictions.]**

## 8. Changes

Material changes are announced in release notes, and the app asks you to agree again.
