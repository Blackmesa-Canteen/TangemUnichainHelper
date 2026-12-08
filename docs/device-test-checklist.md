# Device test checklist

Unit tests cannot cover NFC, the Tangem SDK's dialogs or system-bar layout. Run this list on a
real phone with a card before a release that changes the Android target, the Tangem SDK, Material
Components, AppCompat or the UI. Use Sepolia; never test with real funds.

Keep this running throughout; any match is a failure:

```sh
adb logcat | grep -E "AndroidRuntime|NoSuchMethod|NoClassDefFound|InflateException|IllegalArgument|tangem"
```

1. **Launch, light theme, gesture navigation.** The purple top bar reaches up behind the clock,
   with white status icons. Scroll to the bottom: the last card ends above the gesture handle.
   Failure: dark or invisible status icons, the title under the clock, a double gap, or content
   hidden behind the handle.
2. **3-button navigation.** Repeat step 1. The back, home and recents buttons are clearly visible.
   Failure: white-on-white buttons.
3. **Dark theme.** Repeat steps 1 and 2.
4. **Landscape.** Nothing sits under the camera cutout. Rotate back.
5. **Network selector.** Tapping opens the menu, no keyboard appears, and picking Sepolia works.
   It cannot be opened while something is loading.
6. **Scan card.** The SDK sheet slides up and sits fully above the gesture handle or button bar,
   with the phone-and-card animation and the "How to" button visible. Tap the card: success tick,
   the sheet closes, the address and balances appear. Failure: no sheet, a crash, the sheet partly
   under the navigation bar, a stuck spinner, or an "Online attestation failed" dialog.
7. **Cancel paths.** For each, start a scan, cancel, then scan again and confirm it still works:
   swipe the sheet down; back gesture (the sheet closes and the app stays open); tap the dimmed
   area above the sheet. Failure: back closes the app, the sheet will not close, or the app stays
   in "loading".
8. **"How to" in the sheet.** It expands to full height, and close returns to the tap screen.
9. **Card with an access code.** The code screen appears. Tap the field: the keyboard opens and
   the field and Continue stay visible above it. The eye toggle works. A wrong code shows the
   error text. Failure: the keyboard covers the field or the button.
10. **Transfer form.** Balances load. Focus Recipient, then Amount: each field scrolls above the
    keyboard. Max works. Failure: a field hidden under the keyboard.
11. **Card signing check (no funds needed).** In the Tangem Card section, under the address, tap
    Check card signing: a panel opens directly below the section, above the balances, with the
    message in three lines (the test line, the card's address, the current UTC time). Tap Sign
    with Card and tap the card: the SDK sheet closes with a tick and "Card Signing Check Passed"
    shows the message and a 65-byte signature (`0x` and 130 hex digits). The network selector and
    the transfer form are disabled while it runs. Copy the message and the signature into an
    external "verify signed message" tool: it reports the card's address. Dismiss: the panel
    closes and the row shows "Signing verified" with Check again. Repeat a few times (each run
    signs a new time, so both recovery IDs are likely to come up) and cancel once: the error card
    appears and the check can be tried again. Scan again: the row is back to its unverified state.
    The transfer form works without running the check. Without test ETH, this is the minimum card
    test.
12. **Sign a Sepolia transfer (needs Sepolia test ETH).** Prepare, check the network, recipient,
    amount and fee on the confirmation, then Sign & Send and tap the card. The "Transaction Sent"
    card appears. Tap each copy button and paste elsewhere: the text is exact. Open the explorer
    link and check the transaction.
13. **Edit gas (needs test ETH, as step 12).** On the confirmation, set a decimal gas price (for example 0.002 Gwei): it is
    accepted. Set 0 or text: an error shows and the edit is not applied.
14. **Background the app**, then tap the card on the phone: the app comes to the front without
    crashing.
15. **Optional, only with a backup card:** "Forgot your code?" opens the reset-codes alert. This
    is the one SDK dialog that uses the app's theme.
