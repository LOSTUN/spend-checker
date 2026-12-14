# Spend Checker

**Learn about your finances in 60 seconds, without your data ever leaving your phone.**

Spend Checker is a private, offline Android expense tracker for India. It reads the bank, card and UPI SMS
already on your phone and pulls out each payment. It sorts them into categories with rules plus a small
on-device AI model, and shows where your money went this month. It can also write a short AI summary of
the month with ideas to spend less, using a language model that runs entirely on the phone.

<p>
  <img src="docs/screenshots/tabs-0.4/home_light.png" width="200" alt="Home tab">
  <img src="docs/screenshots/tabs-0.4/payments_light.png" width="200" alt="Payments tab">
  <img src="docs/screenshots/insights-0.4/insights_light.png" width="200" alt="Insights tab">
  <img src="docs/screenshots/ai-0.4/4-summary-dark.png" width="200" alt="On-device AI summary, dark theme">
</p>

<sub>Screenshots use made-up test data.</sub>

## Privacy by design

- **No internet permission.** The app physically cannot upload anything. The build fails if any
  dependency tries to add `INTERNET` through manifest merging (`verifyNoInternetPermission`).
- **No raw SMS is stored.** Each message is filtered and parsed in memory. Only the extracted fields are
  kept (amount, debit/credit, shop, date, last 4 digits). OTPs, promos and personal texts are dropped
  straight away.
- **Encrypted storage.** Room + SQLCipher, with a random key wrapped by a non-exportable Android Keystore
  key. Backups are off.
- **No personal data in logs.** Only counts and timings are logged, never SMS text, payee ids or summary
  text.

## How it works

```
SMS ─▶ SmsFilter ─▶ SmsParser ─▶ MerchantNormalizer ─▶ Categorizer ─▶ encrypted DB ─▶ Compose UI
       is it a       per-bank       "UPI-SWIGGY-98@ybl"   your fixes → rules →          Home · Payments
       bank txn?     regex          → "Swiggy"            dictionary → embedding model   · Insights
                                                                                          │
                                         optional: month facts ─▶ on-device LLM ─▶ fact check ─▶ AI summary
```

1. **Parsing:** templates for 9 Indian banks plus a generic fallback, all pure Kotlin with fast JVM unit
   tests built from real, masked SMS.
2. **Categorising:** cheapest first. Your own corrections, then rules, then a ~75-brand merchant
   dictionary, then **bge-small-en-v1.5** (int8 ONNX, 34 MB) matching the shop name to category phrases.
   The app also learns from fixes: correcting "Gupta Kirana" also covers similar shop names.
3. **Insights:** month-on-month changes, a 6-month trend and rule-based saving tips.
4. **AI summary (optional):** **Qwen3-0.6B** (int8 ONNX, imported as a separate 627 MB file and
   SHA-256 checked) writes a short summary from the month's totals and categories. A fact-check layer
   removes any sentence with a number that isn't in your data, a wrong up/down claim, or financial-product
   advice.

## Results

Measured with `./gradlew :eval:run` on hand-labelled, masked real SMS. 20% is a **locked test split**
that is never used for tuning.

| | Locked test |
|---|---|
| Transaction filter precision / recall | 100% / 100% |
| Amount + direction parsed exactly | 100% |
| Merchant name match | 91% |
| Category, end-to-end | 70.9% (65.1% before the embedding-model bake-off) |

**Choosing the summary model.** 5 on-device LLMs were tested, each with 4 ways of passing the categoriser's
output to it ([LLM_BAKEOFF.md](docs/LLM_BAKEOFF.md)):

| Model | Score (train) | Laptop time / summary | File size |
|---|---|---|---|
| **Qwen3-0.6B** (shipped) | **93.9** | **6.1 s** | **0.63 GB** |
| Qwen3-1.7B | 91.1 | 13.9 s | 1.75 GB |
| Qwen2.5-1.5B | 75.4 | | 1.59 GB |
| Qwen2.5-0.5B | 52.5 | | 0.52 GB |
| SmolLM2-1.7B | 49.7 | | 1.72 GB |

Both Qwen3 models scored 95/100 on the locked test months. The 0.6B model is a third of the size and
twice as fast. The embedding model was chosen the same way ([MODEL_BAKEOFF.md](docs/MODEL_BAKEOFF.md)).

## Tech stack

Kotlin · Jetpack Compose (Material 3) · Room + SQLCipher · Hilt · WorkManager · Coroutines/Flow ·
ONNX Runtime (one engine on the phone and in the laptop eval). The tokenizers (WordPiece, byte-level
BPE) and the LLM decode loop with KV cache are written in Kotlin and checked against Hugging Face
reference outputs.

## Project layout

```
app/              Compose UI, DI, SMS receiver, WorkManager jobs, AI model import
core/parsing/     SmsFilter, SmsParser, MerchantNormalizer (pure Kotlin)
core/categorize/  Categorizer, merchant dictionary, embedding matcher, learning from fixes
core/embedding/   ONNX embedding provider (bge-small, MiniLM)
core/llm/         On-device text generation: tokenizer, decode loop, prompt, fact checks
core/data/        Room entities, DAOs, repository, month comparison
eval/             Eval runner with locked test split (the real SMS set stays off git)
docs/             PRD, architecture, model bake-offs, tester guide
```

## Build and run

Requires Android Studio (its bundled JDK) and an Android 12+ (API 31) device or emulator.

```bash
./scripts/fetch_model.sh                          # embedding models, checksum-verified
./gradlew test lint verifyNoInternetPermission    # unit tests, lint, no-network check
./gradlew :app:assembleDebug                      # APKs in app/build/outputs/apk/debug/
./gradlew :eval:run                               # accuracy report
./scripts/fetch_llm.sh qwen3-0.6b                 # optional: builds the AI summary model zip
```

More detail: [Architecture](docs/ARCHITECTURE.md) · [Product spec](docs/PRD.md) ·
[Tester guide](docs/TESTERS.md)
