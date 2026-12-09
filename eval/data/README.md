# Eval data

Two labelled sets, each with its own locked 20% test split. Columns of both CSVs:
`id, sender, sms_text_masked, is_txn, amount, direction, merchant, category, source`.

| Set | File | In git? | Rows |
|---|---|---|---|
| **REAL** (headline) | `real/labelled_real.csv` | **No**: `eval/data/real/` is git-ignored | 462 masked SMS from one phone (BOB, HDFC, SBI + non-bank senders) |
| SYNTHETIC | `labelled.csv` | yes | 113 invented SMS for the 8 template banks + 65 unknown-merchant rows |

`./gradlew :eval:run` prints REAL first when `eval/data/real/labelled_real.csv` exists, otherwise SYNTHETIC only.

## Rules

- Rows split 80/20 by a hash of `id`; each test set is fingerprinted (`test_set.lock`, `real/test_set.lock`).
  Never tune templates, aliases, the dictionary or category phrases against test rows. `--details` prints
  train misses only. After *adding* rows, run `./gradlew :eval:run --args=--relock` once.
- Categories are ids from `DefaultCategories` (food, groceries, shopping, transport, travel, bills,
  entertainment, health, housing, education, investments, cash, transfers, income, uncategorised).
- `merchant = UPI payment` marks a payment to a QR code with no shop name. Its category is left blank and
  not scored. The report shows what share of transactions these are.
- Label conventions: paying a card bill, FASTag top-ups, cash deposits and your own account-to-account moves
  are `transfers` (otherwise spending counts twice). Refunds and cashback are `income`. Money to or from
  a person (their UPI id, or their name on a credit) is `UPI transfer` / `transfers`. A personal-looking
  UPI id that is really a vendor keeps merchant `UPI transfer` but gets the vendor's category; the app
  only gets those right after the user fixes that payee once.

## Adding real SMS (stays on your laptop)

1. Export SMS from the phone (e.g. "SMS Exporter" text format).
2. `python3 -I eval/tools/import_sms_export.py <export.txt>` reads **only DLT business senders** (`XX-HEADER`)
   and writes `real/raw_masked.jsonl`. It masks phone numbers, refs, UTRs and ids to 9s, keeps only the last 4
   digits of accounts and cards, and replaces people's names with `PERSON A`, `PERSON B`… (context rules
   plus `real/names.txt`, one personal name per line). Personal UPI ids become `personNN@handle`; shop QR
   codes are kept. Vehicle numbers, passwords and auth codes are masked as well.
3. `python3 -I eval/tools/check_masking.py` must print **0 unmasked digit runs**. Read its list of
   capitalised phrases for any leftover person's name, add the name to `names.txt`, and re-run step 2.
4. Label a sample into `real/labelled_real.csv`, reading the layout rather than the app's output, and
   list shop → category in `real/merchant_categories.csv`.

## Chat-model trial (laptop only)

1. `./gradlew :eval:run --args="--dump-unknown eval/data/real/unknown_shops.tsv"` writes the shops the
   dictionary can't place (stays in the git-ignored folder: it holds real shop names).
2. Put a Qwen2.5 Instruct q4 GGUF in `models/llm/` (git-ignored) and `pip install llama-cpp-python` in a
   throwaway virtualenv.
3. `python3 eval/tools/llm_trial.py models/llm/<model>.gguf --split train [--misses] [--zero-shot]`.
   Tune on train only; run `--split test` once for a setup chosen in advance.
