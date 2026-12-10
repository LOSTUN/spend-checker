# Spend Checker

Private, offline Android expense tracker. Reads bank, card and UPI SMS on the phone,
extracts transactions, categorises them with rules plus a small on-device embedding
model, and shows a monthly money-in / money-out dashboard.
Tagline: "Learn about your finances in 60 seconds."

Full product spec (PRD): docs/PRD.md — read it before starting any new feature.

## Hard rules (never break these)

- NO `android.permission.INTERNET` in the manifest. The app must be physically unable to upload data.
  If a dependency pulls INTERNET in via manifest merge, remove it with `tools:node="remove"`.
- Never store raw SMS text. Store only extracted fields (amount, direction, merchant, date, account last 4, sender).
- Drop non-transaction SMS (OTPs, promos, personal messages) immediately after classification.
- Mask/avoid full account numbers, names and phone numbers anywhere in logs. No SMS content in Logcat.
- Android only. minSdk 31 (Android 12). Distributed as an APK only (no Play Store).
- Track both debits and credits.

## Stack

- Kotlin, Jetpack Compose, Material 3
- Room + SQLCipher for local encrypted storage
- WorkManager for background categorisation; BroadcastReceiver for new SMS
- ONNX Runtime (Java API, `onnxruntime-android`) for on-device inference — runs bge-small-en-v1.5 int8
  ONNX (MIT, 34 MB; won the 2026-12-10 bake-off, `docs/MODEL_BAKEOFF.md`). MiniLM is kept for eval
  comparisons only (`--model minilm`). Fetch both with `scripts/fetch_model.sh`.
- Categorisation model: small embedding model + nearest-category match (decided): one anchor vector per
  category phrase, thresholds per model (`EmbeddingModel`) tuned on the eval train split. Plus learning
  from user fixes (`PersonalLearner`: similar-shop memory; the learned head is off for bge-small).
  Chat model fallback: trialled 2026-12-09 (Qwen2.5 0.5B/1.5B, `eval/tools/llm_trial.py`), still under 70%
  on unknown merchants and +490 MB APK, so NOT shipped (user decision). Revisit only if beta feedback asks.
- AI month summary (0.4.0): optional second model, Qwen3-0.6B int8 ONNX (Apache-2.0), imported by the tester
  as a separate zip (not in the APK), run by `core/llm` on the same ONNX Runtime. Chosen from 5 candidates
  (`docs/LLM_BAKEOFF.md`, user decision 2026-12-11). Fed model 1's categories only; output passes
  `FactGuard` before it is shown. Fetch with `scripts/fetch_llm.sh qwen3-0.6b`.
- Dependency injection: Hilt. Async: coroutines + Flow.

## Pipeline (keep stages separate and unit-testable)

1. `SmsFilter` — is this a bank/card/UPI transaction SMS? (DLT sender IDs like `XX-HDFCBK`)
2. `SmsParser` — per-bank regex templates -> amount, debit/credit, account last 4, date, raw merchant
3. `MerchantNormalizer` — "UPI-SWIGGY-9876@ybl" -> "Swiggy" (string rules + alias table)
4. `Categorizer` — cheapest first: user corrections -> built-in merchant dictionary -> embedding model
5. `TransactionRepository` — persist extracted fields only

Pure-Kotlin stages (1–3, and the rule parts of 4) live in a module with no Android
dependencies so they run as fast JVM unit tests.

## Suggested layout

```
app/                 Compose UI, DI, Android glue (receiver, WorkManager)
core/parsing/        SmsFilter, SmsParser, MerchantNormalizer (pure Kotlin)
core/categorize/     Categorizer, merchant dictionary, embedding matcher, tokenizer
core/embedding/      ONNX embedding provider, bge-small + MiniLM specs (pure Kotlin; same code on laptop + phone)
core/llm/            On-device text generation for the AI summary: tokenizer, decode loop, prompt, checks
core/data/           Room entities, DAO, repository
eval/                Labelled SMS set + eval runner (JVM)
docs/PRD.md          Product spec
```

## Eval (the numbers that go on the resume)

- Labelled set lives in `eval/data/` as CSV: sms_text_masked, is_txn, amount, direction, merchant, category.
- 20% is a locked test set — never tune rules or prompts against it.
- `./gradlew :eval:run` prints: filter precision/recall, parse exact-match, merchant match,
  category accuracy (dictionary-only, model-only, end-to-end), and timing.
- Run the eval before and after every parser or categoriser change; paste the summary in the PR/commit message.

## Working conventions

- Start each feature in plan mode: propose the plan, wait for approval, then code.
- Small, focused commits. One stage or one screen per change.
- Every parser change ships with unit tests built from real (masked) SMS examples.
- Run `./gradlew test` and `./gradlew lint` before saying a task is done.
- When unsure about a bank's SMS format, ask for a masked sample instead of guessing.

## Build plan (from the PRD)

- Weekend 1: data + parser — label 300+ SMS, regex for 8 banks, lock the test set
- Weekend 2: app skeleton — SMS permission flow (incl. "Allow restricted settings" guide), Room, transaction list
- Weekend 3: categorise — merchant dictionary, embedding model, eval run 1. Gate: 85% end-to-end accuracy
- Weekend 4: dashboard — monthly view, fix-a-category, APK to testers. Gate: installs on Android 12+
- Weeks 5–6: beta with ~10 testers, 2 interview rounds
