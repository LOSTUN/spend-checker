# Spend Checker: tester guide (v0.2.0)

Thanks for trying Spend Checker. It reads your bank, card and UPI SMS **on your phone** and shows where
your money went this month. It has **no internet permission**, so it cannot send anything anywhere.

## What you need

- An Android phone on **Android 12 or newer**.
- The file `app-arm64-v8a-release.apk` (about 40 MB). Almost every phone from the last 6 years is arm64.

## Install (about 2 minutes)

1. Copy the APK to your phone (cable, Bluetooth or USB drive), then tap it in your Files app.
2. If Android asks, allow your Files app to **install unknown apps**, then tap **Install**.
   Play Protect may warn that the app is unknown. Tap **More details → Install anyway**.
3. Open Spend Checker and tap **Allow SMS access**.
4. **Android 13 and newer** blocks SMS access for apps installed from a file. The app shows these steps:
   - tap **Open app settings**;
   - tap the **⋮** menu (top-right), then **Allow restricted settings**, and confirm;
   - go to **Permissions → SMS → Allow**;
   - come back to Spend Checker.
5. The app reads your existing bank SMS once and builds the dashboard. That takes a few seconds; new SMS
   are added as they arrive.

## What the app keeps

- **Kept:** amount, debit or credit, date, shop name, bank, and the **last 4 digits** of the account.
  Everything is stored in an encrypted database on your phone.
- **Not kept:** the SMS text itself. OTPs, promos and personal messages are skipped and never stored.
- **Ignored:** only SMS from bank-style senders (like `AX-HDFCBK`) are read at all.
- Uninstalling the app deletes everything.

## Using it

- **Money in / Money out** leave out transfers and investments (card bills, moving money between your own
  accounts, SIPs). Those are shown on their own line below.
- **"N payments need a category"**: tap it to see them, then tap a payment to pick a category.
  - **All from this payee:** this shop, QR code or person will always get that category, including past
    payments.
  - **Just this one:** changes only that payment.
  - Changed your mind? Tap **Undo** on the message at the bottom.
- **Count this in my totals:** turn it off for money that isn't really your spending (e.g. paid for a
  friend who paid you back).

## Feedback (offline)

The app can't send anything, so please tell us directly (WhatsApp, a call, or in person):

1. Did it install? Which phone and Android version?
2. Did the numbers for this month look right? Roughly how many payments needed a category?
3. Any bank whose SMS didn't show up? If so, send **one example with the numbers and names replaced by
   X**, and never your full account number or an OTP.
4. What would make you open it every week?

To update: install the new APK over the old one. Your data stays.
