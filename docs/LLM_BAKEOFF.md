# Summary model bake-off: who writes the Insights summary (2026-12-11)

Two on-device models, two jobs:
- **Model 1:** bge-small (shipped, 34 MB) categorises each payment.
- **Model 2:** an optional chat model (a separate file the tester imports) writes the month's summary and
  saving tips.

The questions:
- Which model 2 is best on quality, file size and time?
- Does it help when model 1 passes it more than categories?

Laptop: M-series Mac, ONNX Runtime 1.32 (JVM), 4 threads. The engine is the same Kotlin code
(`core/llm`) the phone runs. Data: months of the REAL labelled set (git-ignored) that have a previous month
and ≥ 5 payments, **12 train months and 4 locked test months**. No shop names from that data appear here.

## Candidates (all Apache-2.0, int8 ONNX, pinned in `scripts/fetch_llm.sh`)

| Model | File testers copy | Family |
|---|---|---|
| Qwen2.5-0.5B-Instruct | 0.52 GB | Qwen2.5 |
| Qwen3-0.6B | 0.63 GB | Qwen3, thinking turned off |
| Qwen2.5-1.5B-Instruct | 1.59 GB | Qwen2.5 |
| Qwen3-1.7B | 1.75 GB | Qwen3, thinking turned off |
| SmolLM2-1.7B-Instruct | 1.72 GB | Llama-style, Hugging Face |

Not tried:
- **Gemma 3 1B and Llama 3.2 1B:** their licences need accepting first.
- **Phi-3.5-mini:** 3.8B parameters, too big for phones.

## Hand-off: what model 1 passes to model 2

| Variant | Model 2 is given |
|---|---|
| A | Gold categories (upper bound; a phone can't have these) |
| B | Model 1's categories: what the phone does today |
| C | B, but model 1's low-confidence answers (score < 0.70) become one "Category not sure: ₹X" line. On train, model 1's answers below 0.70 were right 37% of the time (17/46), above it 78% (49/63). |
| D | C + 3 saving ideas model 1 picks from a hand-written tip bank (`core/llm/src/main/resources/tips.csv`, 42 tips). The month's biggest areas and shops are embedded and the closest tips taken. |

## Score

**Score** (0–100) = 40 × usable + 30 × (1 − dropped) + 30 × specific tips.
- **Usable:** a summary and ≥ 2 tips survive the checks. Otherwise the card shows the app's own written tips.
- **Dropped:** sentences the phone's checks remove: a number not in the facts, a $ amount, an up/down claim that contradicts the facts, loan or investment advice.
- **Specific:** the tip names this month's category or shop.
- **Wrong:** shown sentences that are false against the gold facts. These passed the phone's checks but rest on a wrong category.

## Results (train months; prompt as committed)

| Model | Var | Score | Usable | Dropped | Specific | Wrong | Laptop median / worst | Load | Peak memory |
|---|---|---|---|---|---|---|---|---|---|
| Qwen2.5-0.5B | B | 52.5 | 25% | 3% | 44% | 22% | 6.3 / 7.9 s | 0.6 s | 2.6 GB |
| Qwen2.5-0.5B | D | 59.6 | 58% | 7% | 28% | 11% | 5.3 / 7.4 s | | |
| **Qwen3-0.6B** | A | 98.0 | 100% | 1% | 94% | 0% | 6.1 / 8.5 s | 0.7 s | 2.8 GB |
| **Qwen3-0.6B** | **B** | **93.9** | 100% | 4% | 83% | 13% | 6.1 / 7.8 s | | |
| Qwen3-0.6B | C | 88.9 | 100% | 5% | 69% | 13% | 6.1 / 7.6 s | | |
| Qwen3-0.6B | D | 71.8 | 100% | 8% | 14% | 12% | 5.5 / 8.4 s | | |
| Qwen2.5-1.5B | C | 75.4 | 92% | 1% | 30% | 9% | 9.8 / 12.9 s | 2.0 s | 4.2 GB |
| **Qwen3-1.7B** | B | 90.0 | 100% | 3% | 69% | 10% | 14.7 / 18.7 s | 1.4 s | 4.8 GB |
| **Qwen3-1.7B** | **C** | **91.1** | 100% | 2% | 72% | 9% | 13.9 / 16.9 s | | |
| Qwen3-1.7B | D | 73.9 | 100% | 1% | 14% | 11% | 15.2 / 18.7 s | | |
| SmolLM2-1.7B | B | 49.7 | 42% | 23% | 33% | 3% | 12.6 / 12.9 s | 2.1 s | 4.0 GB |

The full 5 × 4 table comes from `--llm-bakeoff` (reproduce below).

**Locked test** (4 months, run once):
- Qwen3-0.6B (B): score 95.0, usable 4/4, wrong 4/24, 6.5 s.
- Qwen3-1.7B (C): score 95.0, usable 4/4, wrong 4/24, 15.5 s.

**On a phone CPU** (arm64 emulator, 1 core, 4 GB; `LlmOnDeviceTest`): Qwen3-0.6B loads in 11.7 s, then
writes 107 tokens in 12.5 s (8.5 tokens/s). That's a slow worst case: real phones have 4–8 cores.
Qwen3-1.7B wasn't timed: it needs ~4.8 GB and the emulator (like many budget phones) has 4 GB.

## What reading the outputs showed (both finalists, all 12 train months, by hand)

- **Qwen3-0.6B:** correct totals and changes almost every month.
  - Its high "specific" share is partly a format trick: "Food & Dining: cook at home" is the generic tip with a label in front.
  - 5 of 12 months had an odd or wrong line: a cooking tip under a clothes shop, "cancel your existing car" for a car rental, "impressive financial performance" for a tax payment.
- **Qwen3-1.7B:** reads more naturally, and its tips fit the month.
  - 4 of 12 months had an error: the biggest payment given to the wrong shop, money in called "saving", a shop called a category.
- **Neither is error-free.** Errors here are wrong wording or pairings, not invented amounts; the number checks catch those.

## Hand-off findings

- **B vs A (model 1's categories instead of perfect ones):** about 10% of shown sentences become wrong against the truth for every model. Most are category totals that are off because model 1 put a payment in the wrong category.
- **C (the "not sure" line):** removes model 1's least reliable answers from the categories. It helped the bigger models (Qwen2.5-1.5B +3.8, Qwen3-1.7B +1.1) but cost Qwen3-0.6B 5 points, and the wrong share barely moved.
- **D (picked ideas):** **hurt every Qwen model.** They copy the idea text word for word, so tips name fewer of the month's shops and categories (specific tips fell from about 70–90% to 14%). The retrieval itself works: the ideas fit the month. Small models just don't adapt them.
- **Prompt sensitivity is large.** The first prompt used `<placeholder>` lines. SmolLM2 copied them literally, and Qwen2.5 did better with it (0.5B usable 83%) than with the final wording (25%). Qwen3 did better with the final wording. The ranking at the top (Qwen3-0.6B, then Qwen3-1.7B) held under both prompts.

## Recommendation

**Qwen3-0.6B with hand-off B** (categories only):
- the best score on train and test;
- the smallest usable file (0.63 GB);
- about 6 s on the laptop, roughly 10–15 s on a mid-range phone;
- fits phones with 4 GB.

Qwen3-1.7B (C) writes better English and fitter tips at the same test score. The costs:
- 2.8× the file;
- 2.3× the time;
- about 5 GB of memory, which rules out 4 GB phones.

Keep D's tip bank for the no-model fallback card, not the prompt.

## Reproduce

```bash
scripts/fetch_llm.sh qwen3-0.6b        # also qwen0.5b, qwen1.5b, qwen3-1.7b, smollm2-1.7b
./gradlew :eval:run --args="--llm-bakeoff"                                  # all fetched models × A–D, train
./gradlew :eval:run --args="--insights --llm qwen3-0.6b --variant B"       # read the train outputs
./gradlew :eval:run --args="--insights --llm qwen3-0.6b --variant B --with-test"   # locked test, once
```

Golden tests:
- Tokenizers match Hugging Face `tokenizers` for all five models.
- Generation of Qwen2.5-0.5B matches a Python onnxruntime run.
- The other four are locked against our own engine. Python 3.9's onnxruntime 1.19 can't load the Qwen3/SmolLM2 attention op, and for Qwen2.5-1.5B it flips a near-tie first token.
