# Spend Checker — Architecture

Private, offline Android expense tracker. Everything below runs on the phone; the APK has no
`INTERNET` permission and the build fails if any dependency adds one.

## How it works (plain English)

1. **Permission.** On first launch the user grants SMS read/receive. APKs installed outside the Play
   Store on Android 13+ can hit "restricted settings"; the app then shows a 4-step guide and a button to
   App info.
2. **Back-fill.** `InboxScanWorker` reads the last 180 days of inbox SMS once, then only newer ones
   (cursor stored in `scan_state`).
3. **Live.** `SmsReceiver` gets every new SMS within seconds.
4. **In-memory pipeline.** Each SMS goes filter → parser → merchant normaliser. Non-transactions (OTP,
   promos, mandates, failed transactions, personal texts) are dropped right away. For transactions only
   the extracted fields are kept. The SMS text is never written anywhere.
5. **Store.** `TransactionRepository` writes the fields into an encrypted Room/SQLCipher DB, marked
   *uncategorised*. A SHA-256 dedupe hash stops the receiver and the inbox scan from counting one SMS twice.
6. **Categorise.** `CategorizeWorker` runs cheapest-first: your corrections → built-in rules (ATM → Cash,
   P2P UPI → Transfers) → merchant dictionary → cached model answer → embedding model → Uncategorised.
   The model (MiniLM, 23 MB) loads lazily in the worker, not at app start. It turns the shop name into
   384 numbers and finds the closest category *phrase* ("pathology lab", "dhaba", ...). If the best score
   is under 0.40, or less than 0.02 ahead of the runner-up, the transaction stays Uncategorised rather
   than guessing.
7. **Show.** The UI observes Room `Flow`s: month chips, money in / money out, and the transaction list.
   "Fix a category" (Weekend 4) writes `category_overrides` and re-applies it to every past transaction
   of that merchant.
8. **Measure.** `./gradlew :eval:run` scores every stage on a labelled CSV, with a locked test split.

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
     4 Categorizer: override → rules → dictionary → model cache → embedding → uncategorised
                         │
       Room Flow ────────▼──► Compose UI (month totals, list, fix-a-category)
```

## Storage (Room + SQLCipher, `spendchecker.db`)

Money is `Long` paise. Times are epoch millis. `year_month` is computed in the device zone at insert.

| Table | What it holds |
|---|---|
| `categories` | id (slug PK), name (unique), kind EXPENSE/INCOME/TRANSFER, icon, color_hex, sort_order, is_system, description (the embedding anchor text) |
| `transactions` | id, dedupe_hash (unique), amount_paise, direction, instrument, account_last4, bank_code, sender_id, merchant_key, merchant_display, occurred_at, received_at, year_month, category_id → categories (SET DEFAULT 'uncategorised'), category_source USER/DICTIONARY/MODEL/NONE, category_confidence, is_excluded, categorized_at, created_at, updated_at |
| `category_overrides` | merchant_key PK → category_id (CASCADE), updated_at |
| `merchant_category_cache` | merchant_key PK → category_id, confidence, model_version |
| `category_anchor_embeddings` | category_id PK, model_version (= model + phrase hash), vector BLOB (one 384-float vector per phrase, back-to-back). Recomputed automatically when the model or phrases change |
| `scan_state` | key/value: `last_sms_id`, `last_scan_at` |
| view `monthly_totals` | year_month, direction, category_id, total_paise, txn_count (excludes `is_excluded`) |

Schema JSON is exported to `core/data/schemas/` for migrations.

**Encryption.** On first launch a random 32-byte passphrase is generated and wrapped with AES-GCM using a
non-exportable Android Keystore key. Only the wrapped bytes are stored, in app-private prefs.
`allowBackup=false`, and the data-extraction rules exclude everything.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `core:model` | pure Kotlin | `RawSms`, `ParsedTxn`, enums, `Money` (paise), `Masking` |
| `core:parsing` | pure Kotlin | `SenderId`/`BankRegistry`, `SmsFilter`, `SmsDateParser`, `BankTemplates` (HDFC, ICICI, SBI, Axis, Kotak, IDFC First, Yes, IndusInd + generic), `SmsParser`, `MerchantNormalizer`, `SmsPipeline` |
| `core:categorize` | pure Kotlin | `DefaultCategories`, `MerchantDictionary` (+ `merchant_dictionary.json`), `Categorizer`, `EmbeddingProvider`, `EmbeddingCategorizer`, `WordPieceTokenizer`, `VectorMath` |
| `core:data` | Android lib | entities, DAOs, `SpendDatabase`, `DatabaseKeyManager`, `TransactionRepository` |
| `app` | Android app | Hilt DI, `SmsReceiver`, `SmsIngestor`, `InboxScanWorker`, `CategorizeWorker`, `SafeLog`, Compose UI |
| `eval` | JVM app | CSV loader, locked 80/20 split, metrics report |
| `core:embedding` | pure Kotlin | `MiniLmEmbeddingProvider` (ONNX Runtime, mean pooling, L2), golden vectors. Compiles against ORT's Java API; `eval` adds the JVM runtime, `app` adds `onnxruntime-android` |

## Third-party tools (all offline)

| Need | Choice |
|---|---|
| Build | Gradle 9.9.3 wrapper, AGP 9.5.3 (built-in Kotlin), Kotlin 2.4.21, KSP 2.3.15 |
| UI | Jetpack Compose (BOM **2026.09.00**, pinned: newer BOMs need SDK platform 37.1), Material 3 |
| Storage | Room 2.8.5 + `net.zetetic:sqlcipher-android` 4.21.0 + Android Keystore |
| Background | WorkManager 2.12 + Hilt-Work; BroadcastReceiver for `SMS_RECEIVED` |
| DI / async | Hilt 2.61, Coroutines + Flow |
| On-device ML | **ONNX Runtime 1.32** running the official **all-MiniLM-L6-v2 int8 ONNX** (23 MB, 384-dim, Apache-2.0, pinned revision `1110a24`, SHA-256 checked by `scripts/fetch_model.sh`) + our Kotlin WordPiece tokenizer. A chat-model fallback isn't needed: unknown-merchant accuracy is 93% vs the 70% rule |
| Eval model runner | The same ONNX file and Kotlin code on the laptop JVM, so the eval numbers are the phone's numbers (checked by golden-vector device test: cosine 1.0) |
| Tests | JUnit 5 + Truth (JVM), Robolectric + in-memory Room, Turbine, AndroidX Test, Compose UI test, Espresso 3.7 (required on Android 17) |
| Charts *(Weekend 4)* | Compose Canvas, no chart library |

## Weekend 3 results (synthetic data — re-run on real SMS)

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
./scripts/fetch_model.sh                         # once per machine: model + vocab, checksum-verified
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew test lint verifyNoInternetPermission   # all JVM/Robolectric tests, lint, no-network check
./gradlew :eval:run                              # metrics on eval/data/labelled.csv (--tune, --details: train only)
./gradlew connectedDebugAndroidTest              # device tests (encryption, UI) — emulator running
./gradlew :app:assembleDebug                     # per-ABI APKs in app/build/outputs/apk/debug/
```

To test on the emulator, send synthetic bank SMS with
`adb emu sms send AD-ICICIB "ICICI Bank Acct XX123 debited for Rs 500.00 on 05-Jan-25; SWIGGY credited. UPI:1."`.

## Build plan status

- [x] Skeleton, Gradle, git
- [x] Parsing for 8 banks + generic (synthetic samples; **re-check against your masked real SMS**)
- [x] Categoriser chain + dictionary (~75 merchants) + tokenizer
- [x] Encrypted DB, repository, monthly totals
- [x] Eval runner with locked test split (synthetic seed of 48 rows)
- [x] App skeleton: permission + restricted-settings guide, receiver, back-fill, list + monthly in/out
- [ ] **W1 remainder:** label 300+ masked real SMS in `eval/data/labelled.csv`, fix templates against the train split, relock
- [x] **W3:** MiniLM on device, per-phrase anchors in the DB, model-only + unknown-merchant eval. Gate 85% e2e: **passed on synthetic data (95.7% test)**
- [ ] **W4:** dashboard (category breakdown chart), fix-a-category UI, exclude-transaction, signed release APK. Gate: installs on Android 12+
- [ ] **W5–6:** beta with ~10 testers
