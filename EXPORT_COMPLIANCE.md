# Export compliance (US encryption controls)

This note records why Highbridge is believed to be outside the US Export Administration Regulations (EAR). Use it to
answer export questions from app stores and distributors. It is the project's own analysis, not legal advice; for
certainty, have an export-control lawyer review it.

The rule text was checked on 2026-12-21 against the current eCFR (15 CFR, via the eCFR renderer API; the pages
showed no "up to date as of" date).

## Summary

- Highbridge's complete source code is public on GitHub under GPL-3.0-or-later, and every distributed build (GitHub
  releases, F-Droid, Google Play, the web app) is compiled from that public source.
- It uses only standard, published cryptography. It has no proprietary or unpublished algorithms or protocols.
- So the source code is not subject to the EAR under 15 CFR 742.15(b)(1). The object code built from it is not
  subject to the EAR either, under the note to 15 CFR 734.3(b)(2) and (b)(3). No BIS notification is required,
  because 742.15(b)(2) asks for one only for "non-standard cryptography".

## The rules relied on

- **15 CFR 742.15(b)(1):** "publicly available (see § 734.3(b)(3) of the EAR) encryption source code classified under
  ECCN 5D002 is not subject to the EAR", subject to the notification requirement in (b)(2).
- **15 CFR 742.15(b)(2):** an email notification to crypt@bis.doc.gov and enc@nsa.gov is required for publicly
  available 5D002 source code "that provides or performs 'non-standard cryptography' as defined in part 772".
- **Note to 15 CFR 734.3(b)(2) and (b)(3):** publicly available encryption object code classified under 5D002 is not
  subject to the EAR when the corresponding source code meets the criteria in 742.15(b). (Paraphrased.)
- **15 CFR 772.1, "non-standard cryptography":** cryptography that uses proprietary or unpublished functionality,
  including algorithms or protocols that no recognized standards body (IEEE, IETF, ISO, ITU, ETSI and others) has
  adopted and that have not otherwise been published. (Paraphrased from the current text.)

## Cryptography in Highbridge

| Where | What | Standard |
|---|---|---|
| Encrypted backups: `app/.../pro/SecurityTools.kt` (Android, Windows and Mac) | AES-256-GCM; key from the password with PBKDF2-HMAC-SHA256, 600,000 iterations | NIST SP 800-38D, RFC 8018 |
| MeshCore messages: `protocol-meshcore/.../MeshCoreProtocol.kt` | AES-128 with HMAC-SHA256, as specified by the open-source MeshCore protocol | FIPS 197, RFC 2104 |
| Web and iPhone builds: `web/core/.../compat/Javax.kt` | A Kotlin implementation of the same AES-128 and HMAC-SHA256 used for MeshCore | FIPS 197, RFC 2104 |
| Meshtastic | Encryption (AES channel keys, X25519 direct messages) is done by the radio's firmware; the app only sets keys and configuration | FIPS 197, RFC 7748 |
| Reticulum (Full edition only) | Not bundled. The user downloads RNS from PyPI on first use, and its own cryptography runs | Published by the Reticulum project |
| Web requests | HTTPS through the operating system's or Java's TLS | TLS |

MD5 and SHA-1 appear only as checksums (firmware images, the WebSocket handshake). They are not used for
confidentiality.

The MeshCore, Meshtastic and Reticulum protocols are all published as open source, and they are built only from the
standard primitives above. That is why none of them counts as "non-standard cryptography".

## Keep this true

Revisit this note before:
- adding closed-source code or private modules that implement or call encryption. Publicly available treatment would
  no longer cover them, and they would need a classification (for example mass market under 740.17(b)(1));
- adding a new or unpublished cipher or protocol. That would trigger the 742.15(b)(2) notification;
- bundling third-party cryptography in builds.

## Not covered by this exemption

- **US sanctions (OFAC)** apply separately. Highbridge has no accounts or paid services. GitHub and the app stores
  apply their own regional restrictions.
- **Apple App Store** (not published there yet): Highbridge implements encryption itself rather than relying only on
  the operating system's HTTPS, so App Store Connect treats it as "non-exempt encryption". Add
  `ITSAppUsesNonExemptEncryption` to the iOS Info.plist settings in `ios/project.yml`, answer the export questions
  with the basis above, and check whether France's encryption declaration is needed for the French storefront.
- **Google Play:** the developer accepts the export-law terms in Play Console. Nothing further is needed for the
  reasons above.
- **Other countries' import or use rules** for encryption are not analyzed here.
- **Amateur radio (not export law):** US amateur rules (47 CFR 97.113(a)(4)) forbid messages encoded to obscure their
  meaning. Encrypted mesh chat is meant for licence-free ISM-band use; APRS and licensed operation must be in the clear.
