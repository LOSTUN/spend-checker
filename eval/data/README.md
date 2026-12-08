# Eval data

`labelled.csv` columns: `id, sender, sms_text_masked, is_txn, amount, direction, merchant, category, source`.

- **Every current row is `source=synthetic`.** Replace/extend with your own masked SMS (`source=real`):
  mask names, phone numbers, full account numbers and UPI handles before pasting.
- Target: 300+ rows covering the 8 banks, debits and credits, plus OTP/promo/personal messages.
- Rows are split 80/20 by a hash of `id`; the 20% test set is fingerprinted in `test_set.lock`.
  Never tune templates or the dictionary against test rows. After *adding* rows, run
  `./gradlew :eval:run --args=--relock` once.
- Categories must be ids from `DefaultCategories` (food, groceries, shopping, transport, travel, bills,
  entertainment, health, housing, education, investments, cash, transfers, income, uncategorised).
