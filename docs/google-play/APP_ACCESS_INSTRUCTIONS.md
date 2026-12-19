# App access instructions for Google Play review

Paste into Play Console › App content › App access → "All or some functionality is restricted" → add instructions.

---

**No login is needed.** Highbridge has no accounts. Most features need a LoRa radio (Meshtastic or MeshCore hardware),
which reviewers are not expected to have. Without a radio you can review:

1. **First launch:** the welcome screen explains permissions and links to the privacy policy. No permission is requested
   at launch.
2. **Privacy and data:** open the menu (☰) → *Privacy and data*. It shows where information goes, switches for location,
   position sharing, coverage sharing, link previews and crash reports, Terms, and *Erase everything*.
3. **Permissions just in time:**
   - Radio → *Connect*: explains, then asks for Nearby devices (Bluetooth).
   - Settings → Location → *Use this phone's location*: explains, then asks for approximate location.
   - Tools → Tracks → Record, or Tools → Wardriving → Start: explains, then asks for precise location.
   - Open any chat → microphone: asks for the microphone.
4. **Wardriving consent:** Tools → Wardriving → Start → allow location → the coverage-sharing consent dialog appears.
   Without a radio, starting may stop at a "no radio" message after the permission step. The consent dialog can also be opened from the
   Settings tab of the wardriving screen with *Share with the stpaulmesh.com map*.
5. **Terms, report and block:** sending needs a connected radio. The Terms dialog appears the first time the user taps
   *Send*, a quick reply, a reaction, the photo button or the microphone in a chat. *Report* and *Block* are in a node's
   details (Nodes) and in a received message's menu, so they need at least one node or message heard by a radio.
   Screenshots or the demonstration video can be supplied on request **[developer: record one]**.
6. **SOS:** Tools → Check-in shows the SOS warning. Nothing is transmitted without a connected radio.
7. **Crash reports:** Privacy and data → *Crash and problem reports* (default: *Ask me first*).

**Optional test hardware (not required):** any Meshtastic device (e.g. a Heltec V3 or RAK WisBlock) connected over
Bluetooth. Highbridge then shows live nodes, chat, the foreground-service notification and, with the bridge, MeshCore
relaying.

**Wear OS:** the watch app needs the phone app and is reviewed together with it. Install Highbridge on a paired phone,
then open Highbridge on the watch: it shows recent chats, Check in and SOS (with a confirmation that states delivery is
not guaranteed). If the phone is not reachable, the watch says so.
