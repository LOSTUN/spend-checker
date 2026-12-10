# Spend Checker — Architecture

Private, offline Android expense tracker. Everything below runs on the phone; the APK has no
`INTERNET` permission and the build fails if any dependency adds one.

## How it works (plain English)

1. **Permission.** On first launch the user grants SMS read/receive. APKs installed outside the Play
   Store on Android 13+ can hit "restricted settings"; the app then shows a 4-step guide and a button to
   App info.
2. **Back-fill.** `InboxScanWorker` reads the last 180 days of inbox SMS once, then only newer ones
   (cursor stored in `scan_state`). The first read shows a loading screen with a live count
   (`setProgress`); later launches go straight to the dashboard, whose header says
   "Updated 4:27 PM · 3 new payments" (`last_scan_at`, `last_scan_new`).
3. **Live.** `SmsReceiver` gets every new SMS within seconds.
4. **In-memory pipeline.** Each SMS goes filter → parser → merchant normaliser. Non-transactions (OTP,
   promos, mandates, failed transactions, personal texts) are dropped right away. For transactions only
   the extracted fields are kept. The SMS text is never written anywhere.
5. **Store.** `TransactionRepository` writes the fields into an encrypted Room/SQLCipher DB, marked
   *uncategorised*. A SHA-256 dedupe hash stops the receiver and the inbox scan from counting one SMS twice.
6. **Categorise.** `CategorizeWorker` runs cheapest-first: your corrections → built-in rules (ATM → Cash;
   money to or from a person, bank transfers, card-bill payments, cash deposits → Transfers) → merchant
   dictionary → **learned from your fixes** → cached model answer → embedding model → Uncategorised. Payments to a shop's **QR code** name
   no shop ("UPI payment", key `upi:<id>`), so they stay Uncategorised until you fix one; that fix then
   applies to every later payment to the same QR code. Each **person** (UPI id, or a payer's name on a
   credit) gets their own key `p2p:<hash>`, shown as "UPI transfer": Transfers by default, but if one
   "person" is really a shop (a milk or breakfast vendor with a personal UPI id), fixing them once
   re-labels only that payee. Their id is stored only as a hash.
   The model (bge-small-en-v1.5, 34 MB; MiniLM until 0.3.0) loads lazily in the worker, not at app start.
   It turns the shop name into 384 numbers and finds the closest category *phrase* ("pathology lab",
   "dhaba", ...). Each model has its own thresholds (`EmbeddingModel`); for bge-small a best score under
   0.50 stays Uncategorised. When the model changes, every guessed row is re-decided by the new one.
   **Learning from fixes** (`PersonalLearner`, source LEARNED): (a) a shop whose name is close
   (cosine ≥ 0.65 with bge-small; 0.40 with MiniLM) to a shop you fixed takes that category, so fixing "Gupta Kirana" also covers "Sharma
   Kirana"; (b) otherwise a small logistic layer (`LearnedHead`, ~25 KB: name embedding + payment mode +
   UPI handle + amount band) answers if it is ≥ 0.4 sure. **Off with bge-small** (see Round 4). It is pretrained on **public data only**
   (dictionary brands + invented examples in `learn_pretrain.json`) and rebuilt on the phone from your
   fixes after every fix or undo (well under a second); every guessed row is then re-checked. Your own
   fixes are never changed by it.
7. **Show.** The dashboard observes Room `Flow`s: month switcher, a "Spent in <month>" card (with the
   change from last month), Money in and Transfers & investing cards, "Where it went" per category,
   "Spent via" per payment mode (credit card / debit card / card / UPI / net banking / ATM / AutoPay), and
   the payments grouped by day. Every number is tappable and shows exactly the payments behind it
   (`ListFilter`). The "N payments need a category" list is sorted biggest payee first. Tapping a payment
   opens its details: paid to / received from (full UPI id or card merchant text), paid with, account
   ••last4, time, SMS sender, and how the category was decided. Light and dark themes.
   - **Transfers stay out of the totals.** Categories of kind TRANSFER (Transfers, Investments) are left
     out of Money in/out and shown on their own line, so a card bill or SIP isn't counted twice
     (`MonthSummary`).
   - **Fix a category** (tap a row): "All from this payee" writes `category_overrides` and re-labels
     every past and future payment with that merchant key. "Just this one" changes one row (source USER).
     Payees with no name or id (`upi payment`, `upi transfer`, `bank transfer`, `unknown`) only get "just
     this one", since a rule there would hit unrelated payments. Every fix has an Undo snackbar
     (`FixUndo` keeps the old override and each row's old category).
   - **Count this in my totals** switch: excluded rows stay in the list greyed out, and the
     `monthly_totals` view leaves them out.
8. **Insights (0.4.0).** Three tabs: Home, Payments, Insights. `MonthComparison` compares the month
   with the one before, from the same rows as Money out. A running month is compared with the same days of
   the previous month. It feeds "What changed", the rule-based "Ways to save" (`Insights`) and the 6-month
   chart (`MonthTrend`).
9. **AI summary (optional, 0.4.0).** A second on-device model, **Qwen3-0.6B int8** (Apache-2.0, 627 MB zip,
   not in the APK; chosen in `docs/LLM_BAKEOFF.md`), writes a short summary and tips when the user taps
   **Write summary**.
   - **Getting the model:** `LlmStore` imports the zip through the system file picker. It reads only the 4
     expected entries and checks each file's SHA-256 against values pinned in the app, then keeps them in
     private storage.
   - **Running it:** `InsightWorker` maps the comparison to `MonthFacts` (model 1's categories, shop names,
     totals; no UPI ids or long numbers). It runs our Kotlin generator (`core:llm`: byte-level BPE + greedy
     decode with KV cache on the same ONNX Runtime), then closes the model.
   - **Checking it:** `NumberGuard` + `FactGuard` drop any sentence with a number not in the facts, a $
     amount, a wrong up/down or money-in claim, or loan, investment or credit-card advice. Too little left
     means no AI text; the rule tips still show.
   - **Storing it:** the result goes in `month_insight` with a facts hash, so a fix or new payment marks it
     "numbers changed". On the 1-core emulator a summary takes ~20 s.
10. **Measure.** `./gradlew :eval:run` scores every stage on a labelled CSV, with a locked test split;
   `--llm-bakeoff` / `--insights` score the summary models.

## Data flow

```
 Inbox (180-day back-fill)            New SMS broadcast
   InboxScanWorker                      SmsReceiver
          \                                 /
           └──► RawSms(sender, body, ts)  — memory only ◄──┘
                         │
     1 SmsFilter ────────┼── OTP / promo / mandate / failed / personal → dropped
                         ▼
     2 SmsParser  (per-bank templates → generic fallback)
                         │  ParsedTxn(amount, dir, instrument, last4, date, rawMerchant)
     3 MerchantNormalizer│  "UPI/P2M/4123…/NETFLIX" → key "netflix", display "Netflix"
                         ▼
     5 TransactionRepository.record()  → transactions (category = uncategorised)
                         │
       CategorizeWorker  ▼
     4 Categorizer: override → rules → dictionary → learned (fixes) → model cache → embedding → uncategorised
                         │
       Room Flow ────────▼──► Compose UI (month totals, list, fix-a-category)
```

## Storage (Room + SQLCipher, `spendchecker.db`)

Money is `Long` paise. Times are epoch millis. `year_month` is computed in the device zone at insert.

| Table | What it holds |
|---|---|
| `categories` | id (slug PK), name (unique), kind EXPENSE/INCOME/TRANSFER, icon, color_hex, sort_order, is_system, description (the embedding anchor text) |
| `transactions` | id, dedupe_hash (unique), amount_paise, direction, instrument, account_last4, bank_code, sender_id, merchant_key, merchant_display, occurred_at, received_at, year_month, category_id → categories (SET DEFAULT 'uncategorised'), category_source USER/DICTIONARY/MODEL/NONE/LEARNED, category_confidence, is_excluded, categorized_at, created_at, updated_at, payment_mode, payee_id (v2) |
| `category_overrides` | merchant_key PK → category_id (CASCADE), updated_at |
| `merchant_category_cache` | merchant_key PK → category_id, confidence, model_version |
| `category_anchor_embeddings` | category_id PK, model_version (= model + phrase hash), vector BLOB (one 384-float vector per phrase, back-to-back). Recomputed automatically when the model or phrases change |
| `scan_state` | key/value: `last_sms_id`, `last_scan_at`, `last_scan_new` |
| `month_insight` (v3) | year_month PK, facts_hash, model_id, summary, tips (one per line), created_at. Derived text only |
| view `monthly_totals` | year_month, direction, category_id, total_paise, txn_count (excludes `is_excluded`) |

Schema JSON is exported to `core/data/schemas/` for migrations. **v1 → v2** (app 0.3.0) is a Room
AutoMigration: it adds `payment_mode` and `payee_id`, fills the mode from `instrument`, and clears
`last_sms_id` so the next scan re-reads 180 days once; already-stored payments only get the two new
fields (matched by `dedupe_hash`), so categories, fixes and exclusions survive an update (`MigrationTest`).
**v2 → v3** (app 0.4.0) only adds `month_insight`.

**Encryption.** On first launch a random 32-byte passphrase is generated and wrapped with AES-GCM using a
non-exportable Android Keystore key. Only the wrapped bytes are stored, in app-private prefs.
`allowBackup=false`, and the data-extraction rules exclude everything.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `core:model` | pure Kotlin | `RawSms`, `ParsedTxn`, enums, `Money` (paise), `Masking` |
| `core:parsing` | pure Kotlin | `SenderId`/`BankRegistry`, `SmsFilter`, `SmsDateParser`, `BankTemplates` (HDFC, ICICI, SBI incl. FASTag, Axis, Kotak, IDFC First, Yes, IndusInd, **Bank of Baroda** + generic), `SmsParser`, `MerchantNormalizer` (UPI-id classification: person / QR code / shop), `SmsPipeline` |
| `core:categorize` | pure Kotlin | `DefaultCategories`, `MerchantDictionary` (+ `merchant_dictionary.json`), `Categorizer`, `PersonalLearner` + `LearnedHead` (+ `learn_pretrain.json`), `EmbeddingProvider`, `EmbeddingCategorizer`, `WordPieceTokenizer`, `VectorMath` |
| `core:data` | Android lib | entities, DAOs, `SpendDatabase`, `DatabaseKeyManager`, `TransactionRepository`, `MonthComparison`, `MonthFactsMapper` |
| `core:llm` | pure Kotlin | `BpeTokenizer`, `OnnxTextGenerator`, `ChatTemplate`/`LlmModel`, `InsightPrompt`, `NumberGuard`/`FactGuard`, `TipBank` (eval only). Golden tests against Hugging Face tokenizers for 5 models |
| `app` | Android app | Hilt DI, `SmsReceiver`, `SmsIngestor`, `InboxScanWorker`, `CategorizeWorker`, `SafeLog`, Compose UI |
| `eval` | JVM app + Python tools | CSV loader, two datasets (REAL, git-ignored; SYNTHETIC) each with a locked 80/20 split, metrics report; `eval/tools/` masks a phone SMS export and checks for leaks |
| `core:embedding` | pure Kotlin | `MiniLmEmbeddingProvider` (ONNX Runtime, mean pooling, L2), golden vectors. Compiles against ORT's Java API; `eval` adds the JVM runtime, `app` adds `onnxruntime-android` |

## Third-party tools (all offline)

| Need | Choice |
|---|---|
| Build | Gradle 9.9.3 wrapper, AGP 9.5.3 (built-in Kotlin), Kotlin 2.4.21, KSP 2.3.15 |
| UI | Jetpack Compose (BOM **2026.09.00**, pinned: newer BOMs need SDK platform 37.1), Material 3 |
| Storage | Room 2.8.5 + `net.zetetic:sqlcipher-android` 4.21.0 + Android Keystore |
| Background | WorkManager 2.12 + Hilt-Work; BroadcastReceiver for `SMS_RECEIVED` |
| DI / async | Hilt 2.61, Coroutines + Flow |
| On-device ML | **ONNX Runtime 1.32** running **bge-small-en-v1.5 int8 ONNX** (34 MB, 384-dim, CLS pooling, MIT, Xenova export pinned at `ea104da`) + our Kotlin WordPiece tokenizer (same vocab as MiniLM). Previous model all-MiniLM-L6-v2 int8 (23 MB, Apache-2.0, `1110a24`) kept for eval. Both SHA-256 checked by `scripts/fetch_model.sh` |
| Eval model runner | The same ONNX file and Kotlin code on the laptop JVM, so the eval numbers are the phone's numbers (checked by golden-vector device test: cosine 1.0) |
| Tests | JUnit 5 + Truth (JVM), Robolectric + in-memory Room, Turbine, AndroidX Test, Compose UI test, Espresso 3.7 (required on Android 17) |
| Charts *(Weekend 4)* | Compose Canvas, no chart library |

## Results on real SMS (headline)

462 masked SMS from one phone (Bank of Baroda, HDFC, SBI, plus shop/telecom senders), labelled by layout.
Of these, 342 are transactions; 102 rows are a locked test split. "Before" = the Weekend 3 code, which had
templates written from synthetic samples and no Bank of Baroda support.

| Metric (locked test) | Before | After |
|---|---|---|
| Filter recall (transactions kept) | 46.3% | **100%** (80/80) |
| Filter precision | 97.4% | **100%** |
| Parse exact-match (amount + direction) | 23.8% | **100%** (80/80) |
| Merchant match | 16.2% | **91.0%** (61/67) |
| Category, dictionary + rules only | 20.0% | 70.9% |
| **Category, end-to-end** | **21.8%** | **78.2%** (43/55) |
| Model alone on shops the dictionary doesn't know | 20.0% (1/5) | 36.4% (4/11) |

Train split (360 rows): end-to-end 28.0% → 84.1%, merchant 19.0% → 96.6%.

Labelling policy (your review, 2026-12-09): the shop → category list was accepted as proposed; money a
friend sends you is **Transfers**, not Income; one personal-looking UPI id that you pay most mornings is a
vendor, labelled **Entertainment** ("Fun"). The app can't know that from the SMS, so those rows count as
misses until you fix that payee once in the app (3 of the 55 test rows; with that one fix the test score
would be 83.6%). The test split was re-locked for this label change; no rule was tuned on it.

- **29% of real transactions are QR-only UPI payments** (the SMS names a QR code, not a shop). They are
  shown as "UPI payment", left Uncategorised, and not scored. Fixing one QR code fixes it for good.
- **The 85% gate is not yet met on real data** (78% on the locked test, 84% with the one vendor fix). The weak part is the embedding model
  on unfamiliar local shop names: 36–47% vs the 70% rule in CLAUDE.md, so by that rule the chat-model
  fallback is now worth evaluating. The test has only 11 such rows, so this number is noisy.
- Category labels for shops come from `eval/data/real/merchant_categories.csv`, reviewed by you.

Synthetic set (unchanged purpose: covers the 8 template banks): end-to-end 94.9% / 95.7% (train / test)
→ 94.9% / 95.7%. Credits from a named person are now labelled Transfers here too.

### Round 2: unknown shops (2026-12-09)

The first round had only 11 test rows for "shops the dictionary doesn't know", too few to judge the
model. Round 2 adds one SMS for each of 144 more such shops from the same export (606 rows in all; you
reviewed the categories: liquor/wine shops → Shopping, salons → Health, insurance → Investments; shops you
called "miscellaneous" → Uncategorised, which the app gets right only by not guessing). Re-locked: 135 test
rows, 40 of them unknown shops. Because this set is deliberately full of hard shops, its end-to-end score is
lower than round 1's everyday sample and the two shouldn't be compared directly.

| Locked test, round 2 set | Before | Name cleanup + category words | + chat model when MiniLM is unsure |
|---|---|---|---|
| Unknown shops right | 29.3% (12/41) | 32.5% (13/40) | **57.5%** (23/40) |
| Category, end-to-end | 60.5% (52/86) | 62.8% (54/86) | **74.4%** (64/86, computed) |
| Merchant match | 86.0% | 85.0% | – |

Train split: unknown shops 39.1% → 54.0% (MiniLM) → 64.5% (with chat model); end-to-end 66.9% → 76.3%.

- **Name cleanup + category words** (commit `03a469e`) mostly helped the train shops they were written
  for; on unseen shops the gain is one row. MiniLM reads shop names poorly.
- **Chat-model trial** (`eval/tools/llm_trial.py`, laptop only, llama.cpp + Qwen2.5 Instruct q4 GGUF): the
  model picks one category id (output constrained by a grammar). Tried on train only, then two setups
  chosen in advance were run once on test:

  | Setup (chosen on train) | Train unknown: alone / with MiniLM | Test unknown: alone / with MiniLM | Size | Laptop time |
  |---|---|---|---|---|
  | Qwen2.5-0.5B + 8 invented examples | 55.6% / 64.5% | 50.0% / **57.5%** | 491 MB | ~35 ms |
  | Qwen2.5-1.5B, no examples | 61.3% / 62.9% | 45.0% / 50.0% | 1.1 GB | ~50 ms |

  "With MiniLM" = keep MiniLM's answer when it is confident, ask the chat model only when it isn't.
  Results swing a lot with small prompt changes (the same examples help 0.5B and hurt 1.5B), so these
  models are not dependable on their own. **No setup reaches the 70% rule**, and the end-to-end 85% gate is
  not met (74% computed with the best setup). The best option, 0.5B + MiniLM, would grow the APK from
  ~70 MB to ~560 MB.
- **Decision (2026-12-09): no chat model in the app.** Keep the APK small; unknown shops stay
  Uncategorised until the user fixes them once (a fix covers every later payment to that shop). Revisit if
  beta testers report too many uncategorised shops. The trial script stays for that.

### Round 3: model bake-off and learning from fixes (2026-12-10)

- **Bake-off** (`docs/MODEL_BAKEOFF.md`, `eval/tools/model_bakeoff.py`): no chat model fits a 120 MB
  APK (smallest +253 MB; best, Llama-3.2-1B + MiniLM, 75.6% end-to-end for +808 MB). Best within budget:
  **bge-small-en-v1.5**, unknown shops 50.0% vs 32.5% for +11 MB (swapped in: Round 4).
- **Learning simulation** (`./gradlew :eval:run --args=--learn-sim`): REAL payments replayed in date order,
  each predicted before a simulated user fixes it. Uses the app's own `Categorizer` + `PersonalLearner`.
  Settings chosen on train (tau 0.40, gate 0.4); the locked test replayed once.

  | | Train all | Test all | Test unknown shops | Test fixes needed |
  |---|---|---|---|---|
  | 0.2: exact-payee fixes only | 80.9% | 65.1% | 33.3% | 30 |
  | + memory of similar shops | 82.2% | 67.4% | 38.5% | 28 |
  | + memory + learned layer | 81.2% | 70.9% | 46.2% | 25 |
  | **+ public pretraining (0.3.0)** | **83.9%** | **73.3%** | **51.3%** | **23** |
  | (pretrained on your own labels; not shipped) | 84.9%* | 80.2% | 66.7% | 17 |

  \* 2-fold. Before any fix the learner is about neutral (REAL e2e test 62.8% → 65.1%, train 76.3% →
  75.6%); its gain comes from fixes. Pretraining on personal labels was better but would ship weights
  derived from one person's SMS to testers, so 0.3.0 uses public data only (your decision, 2026-12-10).

### Round 4: bge-small-en-v1.5 replaces MiniLM (2026-12-10)

Same Kotlin code, one ONNX provider with a per-model spec (`EmbeddingModel`). Thresholds re-chosen on
train: categoriser min score 0.50, no margin (any margin cost train accuracy); learner memory 0.65. The
learned head added nothing over memory in the train replay (84.6% both) and lowered day-one train
accuracy (REAL 78.3% → 76.3%, SYNTHETIC 98.7% → 94.9%), so bge-small ships with memory only.

| | MiniLM (0.3.0) | bge-small |
|---|---|---|
| REAL train end-to-end, before any fix | 75.6% | **78.3%** |
| REAL test end-to-end, before any fix | 65.1% | **70.9%** |
| REAL test unknown shops (model) | 32.5% | **50.0%** |
| SYNTHETIC test end-to-end | 91.3% | **100.0%** |
| Replay with fixes: train / test | 83.9% / 73.3% | **84.6%** / 73.3% |
| Test fixes needed in the replay | 23 | 23 |
| Laptop time per shop | 0.4 ms | 0.75 ms |

The gain is on day one, before the user fixes anything; once fixes come in the two end level on test.

## Weekend 3 results (synthetic data)

| Metric | Train (89) | Locked test (24) |
|---|---|---|
| Category, dictionary only | 34.6% | 34.8% |
| Category, model only (debits) | 91.7% | 85.0% |
| ...unknown merchants (fallback rule ≥ 70%) | 92.3% | 93.3% |
| **Category, end-to-end** | **94.9%** | **95.7%** |

Model latency: ~0.4 ms/merchant on the laptop, ~3 ms on the emulator, first load ~0.65 s.
APK sizes (one APK per CPU type): release arm64 38 MB, armv7 37 MB, x86_64 41 MB.

Known misses from manual testing: "Murugan Idli Shop" → Groceries (should be Food), and a made-up
"Qwzx Traders" → Investments (should stay Uncategorised). Add real cases like these to the eval set.

Integer-quantised models scale activations per run, so batching padded texts changed vectors (cosine 0.99).
The provider therefore embeds one text per run, which makes results independent of batching.

## Commands

```bash
./scripts/fetch_model.sh                         # once per machine: bge-small (shipped) + MiniLM (eval), checksum-verified
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew test lint verifyNoInternetPermission   # all JVM/Robolectric tests, lint, no-network check
./gradlew :eval:run                              # REAL (if eval/data/real/ exists) + SYNTHETIC metrics (--tune, --details: train only)
./gradlew :eval:run --args=--learn-sim           # replay REAL in date order: fixes vs memory vs learned layer
./gradlew :eval:run --args="--model minilm"      # any eval mode with the previous model, for comparisons
./gradlew :eval:run --args=--export-pretrain     # rewrite learn_pretrain.json from the synthetic TRAIN split
python3 -I eval/tools/import_sms_export.py <export.txt>   # mask a phone SMS export into eval/data/real/ (see eval/data/README.md)
./gradlew connectedDebugAndroidTest              # device tests (encryption, UI) — emulator running
./gradlew :app:assembleDebug                     # per-ABI APKs in app/build/outputs/apk/debug/
./gradlew :app:assembleRelease                   # signed, minified; testers get app-arm64-v8a-release.apk
```

### Signing

The release key lives outside the repo in `~/.spendchecker/` (`release.keystore` + `keystore.properties`,
mode 600). The repo's `keystore.properties` is a git-ignored link to it. Without it, `packageRelease`
stops with a clear error instead of producing an unsigned APK. **Back up both files.** If the key is lost,
testers must uninstall (losing their data) to get updates. Check a build with
`apksigner verify --print-certs app/build/outputs/apk/release/app-arm64-v8a-release.apk`.

To test on the emulator, send synthetic bank SMS with
`adb emu sms send AD-ICICIB "ICICI Bank Acct XX123 debited for Rs 500.00 on 05-Jan-25; SWIGGY credited. UPI:1."`.

## Build plan status

- [x] Skeleton, Gradle, git
- [x] Parsing for 8 banks + generic, plus Bank of Baroda, HDFC card/NEFT/IMPS/refund and SBI FASTag layouts from real SMS
- [x] Categoriser chain + dictionary (~75 merchants) + tokenizer
- [x] Encrypted DB, repository, monthly totals
- [x] Eval runner with locked test split (synthetic seed of 48 rows)
- [x] App skeleton: permission + restricted-settings guide, receiver, back-fill, list + monthly in/out
- [x] **W1 remainder:** 462 masked real SMS labelled (git-ignored), templates fixed against the train split, test locked
- [x] Review `eval/data/real/merchant_categories.csv`; chat-model fallback trialled and not shipped (keep the app small)
- [x] **W3:** MiniLM on device, per-phrase anchors in the DB, model-only + unknown-merchant eval. Gate 85% e2e: **passed on synthetic data (95.7% test)**
- [x] **W4:** dashboard (category bars, transfers kept apart), fix-a-category (payee or one, with undo), exclude, signed 0.2.0 release APK (arm64 40.6 MB). Gate: **passed**. The release APK installs and runs the full flow on Android 12 (API 31) and API 37 emulators. Device tests pass on both, and Logcat shows no SMS content
- [x] **0.3.0:** tappable totals, payment details with full payee id, "Spent via" by payment mode, DB v2
  migration (data kept on update), loading screen + "Updated" line, redesign with dark mode, model
  bake-off, learning from fixes (public pretraining), needs-a-category sorted by impact
- [x] **0.3.1:** bge-small-en-v1.5 replaces MiniLM (REAL test end-to-end 65.1% → 70.9% before any fix);
  guesses re-decided on update, fixes kept; release arm64 APK 51.7 MB
- [x] **0.4.0:** Home / Payments / Insights tabs, one-accent theme, month-on-month comparison, 6-month
  chart, rule tips; optional on-device AI summary (Qwen3-0.6B, picked from 5 in `docs/LLM_BAKEOFF.md`), DB v3
- [ ] **W5–6:** beta with ~10 testers
