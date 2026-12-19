# Wear OS manual test plan (0.22.3)

Not run in this environment: it needs a physical watch or Wear OS emulator paired with a phone. Record results in
[RELEASE_TEST_RESULTS.md](RELEASE_TEST_RESULTS.md). **Do not transmit a real SOS.** Use a test channel and a radio with
its antenna disconnected or on a dummy load, or keep the radio disconnected so the phone reports nothing sent.

| # | Setup | Steps | Expected |
|---|---|---|---|
| W1 | Watch emulator (round, API 33+) paired with phone emulator; phone app installed | Open the watch app with the phone app force-stopped and Bluetooth off on the phone | "Phone not reachable. This watch app needs Highbridge on your paired phone." |
| W2 | Phone app running, radio connected | Open the watch app | Recent chats shown; scroll to the end shows the privacy text |
| W3 | Phone language Spanish, then Norwegian | Repeat W1, W2 | New texts appear in Spanish / Norwegian |
| W4 | Terms **not** accepted on phone | Reply to a chat from the watch | Phone refuses; watch shows it wasn't sent. Nothing transmitted |
| W5 | Terms accepted; radio disconnected | Tap SOS | Confirmation text includes "Delivery isn't guaranteed and it doesn't call emergency services". Tap **No** | 
| W6 | Block a sender on the phone | Open watch chats | That sender's messages are gone from the watch |
| W7 | Phone crash policy "Don't make reports" | Force a watch crash (debug build only) and reconnect | Phone discards the report; nothing pending |
| W8 | Phone crash policy "Ask me first" | Same as W7 | Phone shows a pending report and sends only after the user taps send (do not send during testing) |
| W9 | Square watch emulator | Scroll all screens | No clipped text; buttons reachable |
| W10 | Swipe right on sub-screens (chat, SOS confirm) | — | Returns to the previous screen |
