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
| `category_anchor_embeddings` | category_id PK, model_version, vector BLOB |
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
| `core:ml` *(Weekend 3)* | Android lib | `LiteRtEmbeddingProvider` running MiniLM |

## Third-party tools (all offline)

| Need | Choice |
|---|---|
| Build | Gradle 9.9.3 wrapper, AGP 9.5.3 (built-in Kotlin), Kotlin 2.4.21, KSP 2.3.15 |
| UI | Jetpack Compose (BOM **2026.09.00**, pinned: newer BOMs need SDK platform 37.1), Material 3 |
| Storage | Room 2.8.5 + `net.zetetic:sqlcipher-android` 4.21.0 + Android Keystore |
| Background | WorkManager 2.12 + Hilt-Work; BroadcastReceiver for `SMS_RECEIVED` |
| DI / async | Hilt 2.61, Coroutines + Flow |
| On-device ML *(Weekend 3)* | LiteRT 2.4 running **all-MiniLM-L6-v2 int8** (~23 MB, 384-dim, Apache-2.0); our own Kotlin WordPiece tokenizer (already built and tested). LiteRT-LM chat model only as a fallback if model-only accuracy is under 70% |
| Eval model runner *(Weekend 3)* | ONNX Runtime Java with the same MiniLM weights, used in `eval` only and never shipped |
| Tests | JUnit 5 + Truth (JVM), Robolectric + in-memory Room, Turbine, AndroidX Test, Compose UI test, Espresso 3.7 (required on Android 17) |
| Charts *(Weekend 4)* | Compose Canvas, no chart library |

## Commands

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew test lint verifyNoInternetPermission   # all JVM/Robolectric tests, lint, no-network check
./gradlew :eval:run                              # metrics on eval/data/labelled.csv
./gradlew connectedDebugAndroidTest              # device tests (encryption, UI) — emulator running
./gradlew :app:assembleDebug                     # APK in app/build/outputs/apk/debug/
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
- [ ] **W3:** add `core:ml` + MiniLM `.tflite`, anchors in `category_anchor_embeddings`, model-only eval. Gate: 85% end-to-end
- [ ] **W4:** dashboard (category breakdown chart), fix-a-category UI, exclude-transaction, signed release APK. Gate: installs on Android 12+
- [ ] **W5–6:** beta with ~10 testers
