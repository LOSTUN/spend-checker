# Spend Checker: tester guide (v0.4.0)

Thanks for trying Spend Checker. It reads your bank, card and UPI SMS **on your phone** and shows where
your money went this month. It has **no internet permission**, so it cannot send anything anywhere.

## What you need

- An Android phone on **Android 12 or newer**.
- The file `app-arm64-v8a-release.apk` (about 52 MB). Almost every phone from the last 6 years is arm64.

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
5. The app reads your existing bank SMS once ("Reading your bank SMS… 120 of 446 checked"). That takes a
   few seconds. After that it only reads new messages; the top of the screen says when it last updated.

## What the app keeps

- **Kept:** amount, debit or credit, date, shop name, bank, the **last 4 digits** of the account, how you
  paid (card / UPI / net banking) and **who you paid as the SMS names them** (e.g. a full UPI id, which
  can contain a phone number), so you can recognise a "UPI payment". Everything is stored in an
  encrypted database on your phone.
- **Not kept:** the SMS text itself. OTPs, promos and personal messages are skipped and never stored.
- **Ignored:** only SMS from bank-style senders (like `AX-HDFCBK`) are read at all.
- Uninstalling the app deletes everything.

## Using it

The app has three tabs at the bottom: **Home** (this month at a glance), **Payments** (the list) and
**Insights** (how this month compares with the last).

- **Tap any number** (Spent, Money in, a category, a payment method) to see exactly the payments behind
  it. Tap the chip at the top of the list to show everything again.
- **Tap a payment** to see who it went to, how you paid, the account, the time and how its category was
  chosen.
- **Money in / Money out** leave out transfers and investments (card bills, moving money between your own
  accounts, SIPs). Those are shown on their own line below.
- **"N payments need a category"**: tap it to see them, biggest payee first, then tap a payment to pick
  a category. The app also learns from each fix: shops with similar names follow your choice (shown as
  "learned from similar shops"), so the list shrinks faster.
  - **All from this payee:** this shop, QR code or person will always get that category, including past
    payments.
  - **Just this one:** changes only that payment.
  - Changed your mind? Tap **Undo** on the message at the bottom.
- **Count this in my totals:** turn it off for money that isn't really your spending (e.g. paid for a
  friend who paid you back).
- **Insights:**
  - a 6-month chart (tap a bar to switch month);
  - **What changed** since last month (tap a line to see its payments);
  - **Ways to save**, worked out from your numbers.

  While a month is still running it is compared with the same days of last month ("1–11 Dec vs 1–11 Nov").

## Optional: the AI summary (about 640 MB)

Insights can also show a short written summary of your month and ideas to spend less, written by a small AI
model **on your phone**. It's optional and the app works fully without it.

1. You'll get a second file, `spendchecker-llm-qwen3-0.6b.zip` (627 MB). Copy it to your phone's
   **Downloads**. Don't unzip it.
2. Make sure the phone has about **1 GB free**.
3. In Spend Checker go to **Insights → AI summary → Add AI model** and pick the zip. The app checks the file
   is exactly the right one (this takes a few seconds), then you can delete the zip from Downloads.
4. Tap **Write summary**. It takes about 20–60 seconds depending on the phone; keep the app open.

Good to know:
- **Nothing leaves your phone.** The model only sees your month's totals, categories and shop names, never
  your SMS, account numbers or UPI ids.
- **It can be wrong.** Small AI models sometimes mix things up (we measured a wrong line in roughly 1 of 3
  summaries). The numbers in it are checked against your data and sentences with made-up numbers are
  removed, but please check what it says. The "Ways to save" list below it doesn't use the AI.
- After a category fix or new payments, the card says **"Your numbers changed"**; tap **Rewrite**.
- **Remove AI model** (on the card) frees the space. It needs a phone with at least 4 GB of RAM.

## Feedback (offline)

The app can't send anything, so please tell us directly (WhatsApp, a call, or in person):

1. Did it install? Which phone and Android version?
2. Did the numbers for this month look right? Roughly how many payments needed a category?
3. Any bank whose SMS didn't show up? If so, send **one example with the numbers and names replaced by
   X**, and never your full account number or an OTP.
4. What would make you open it every week?
5. If you tried the AI summary: was it useful? Did it say anything wrong? How long did it take?

To update: install the new APK over the old one. Your data, fixes and settings stay. After updating from
0.2.0 the app re-reads your SMS once to add the payment method and payee to old payments. 0.3.1 has a
better model for shop names: payments it had guessed get a fresh guess after the update (your own fixes
never change), so a few categories and totals may shift. 0.4.0 keeps everything and adds the tabs,
Insights and the optional AI summary.
