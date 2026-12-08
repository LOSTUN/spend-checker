# Spend Checker — PRD (stub)

> Stub created from `CLAUDE.md` because the original PRD wasn't in the repo. Replace it with the full PRD
> when you have it.

**Tagline:** Learn about your finances in 60 seconds.

**Problem:** People in India get dozens of bank, card and UPI SMS every week but have no simple, private
picture of where their money goes. Existing apps upload SMS to servers.

**Product:** An offline Android app (APK only, Android 12+) that reads transaction SMS on the phone,
extracts debits and credits, categorises them on the device, and shows a monthly money-in / money-out
dashboard.

**Non-negotiables:** no internet permission; raw SMS never stored; OTPs, promos and personal messages
dropped right away; no SMS content or full account numbers, names or phone numbers in logs.

**Success gates:** 85% end-to-end category accuracy on the locked test set (Weekend 3). Installs and
works on Android 12+ test phones (Weekend 4). Beta with ~10 testers and 2 interview rounds (Weeks 5–6).

See `docs/ARCHITECTURE.md` for the design and build status.
