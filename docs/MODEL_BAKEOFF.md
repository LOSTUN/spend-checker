# Model bake-off: unknown Indian shops (2026-12-10)

Which small on-device model names the category of a shop the merchant dictionary doesn't know, within an
APK budget of about **120 MB** (today's APK: 40.6 MB, of which MiniLM is 23.0 MB)?

Laptop only (M-series Mac; ONNX Runtime 1.19.2 on CPU with 2 threads; llama-cpp-python 0.3.38 on Metal).
Data: the unknown-shop rows of the REAL set (`eval/data/real/unknown_shops.tsv`, git-ignored): **124 train,
40 locked test**. Only the shop's display name goes to a model. No shop names appear in this doc.

## Method

- **Embedding models**: shop name vs. every category phrase in `Categories.kt` (the same nearest-phrase rule
  as `EmbeddingCategorizer`: best score ≥ `min_score` and ahead of the runner-up by ≥ `min_margin`, else
  Uncategorised). Thresholds searched on train (accuracy-best; ties keep the lowest). int8 ONNX: shipped
  MiniLM file; the others are the Xenova int8 exports (`onnx/model_quantized.onnx`). Pooling and prefixes
  per model card: bge CLS pooling, no instruction; e5 and multilingual-e5 `query: ` on both sides; gte mean.
- **Chat models** (Q4_K_M GGUF): `llm_trial.py`'s prompt and category grammar, rendered with each model's
  own chat template (Qwen3 with `enable_thinking=False`, i.e. non-thinking mode). Prompt choice per model on
  train from: zero-shot, the 8 invented examples, or the same examples with the "uncategorised" one moved
  first (small models copied the last example's answer: Qwen3-0.6B said "uncategorised" to every shop).
  Picked by best "+ MiniLM" train score. **"+ MiniLM"** = Round 2's rule: keep shipped MiniLM's answer when it
  gives one, ask the chat model only when MiniLM says Uncategorised.
- Settings were frozen in `SETTINGS` in the script before the test rows were scored, once.
- **End-to-end** uses ARCHITECTURE.md Round 2 counting: 86 test transactions, 54 right today, 40 of them
  unknown shops with 13 right. A model only changes the unknown-shop rows: e2e = (54 − 13 + test right) / 86.
- **Test wrong guesses**: unknown shops given a *wrong* category (Uncategorised is not counted as a guess).

## Results

| Model | Type | Size added to APK | Train unknown (124) | Test unknown (40) | End-to-end test (computed) | Test wrong guesses | Laptop ms/payee |
|---|---|---|---|---|---|---|---|
| all-MiniLM-L6-v2, shipped thresholds (Kotlin eval) | embedding | 0 (in APK, 23.0 MB) | 54.0% | 32.5% (13) | **62.8%** (54) | – | ~1 |
| all-MiniLM-L6-v2, shipped thresholds (this script) | embedding | 0 | 53.2% | 35.0% (14) | 64.0% (55) | 7 | 0.9 |
| all-MiniLM-L6-v2, retuned (0 / 0) | embedding | 0 | 57.3% | 42.5% (17) | 67.4% (58) | 23 | 0.9 |
| **bge-small-en-v1.5** (0 / 0) | embedding | +11.0 MB (34.0 MB file) | 58.9% | **50.0%** (20) | **70.9%** (61) | 20 | 1.5 |
| e5-small-v2 (0.8166 / 0) | embedding | +11.0 MB (34.0 MB file) | 61.3% | 42.5% (17) | 67.4% (58) | 15 | 1.9 |
| gte-small (0 / 0.0041) | embedding | +11.0 MB (34.0 MB file) | 61.3% | 40.0% (16) | 66.3% (57) | 12 | 1.5 |
| multilingual-e5-small (0 / 0) | embedding | +95.3 MB (118.3 MB file) ✗ budget | 62.1% | 45.0% (18) | 68.6% (59) | 22 | 2.1 |
| Gemma-3-270M-it, zero-shot, alone | chat | +253 MB ✗ | 47.6% | 42.5% (17) | 67.4% (58) | 23 | 48 |
| Gemma-3-270M-it, zero-shot, + MiniLM | chat fallback | +253 MB ✗ | 61.3% | 55.0% (22) | 73.3% (63) | 18 | 48 |
| Qwen3-0.6B, zero-shot, alone | chat | +397 MB ✗ | 50.0% | 45.0% (18) | 68.6% (59) | 21 | 37 |
| Qwen3-0.6B, zero-shot, + MiniLM | chat fallback | +397 MB ✗ | 62.9% | 55.0% (22) | 73.3% (63) | 17 | 37 |
| Qwen2.5-0.5B, 8 examples, alone (Round 2) | chat | +491 MB ✗ | 55.6% | 50.0% (20) | 70.9% (61) | – | ~35 |
| Qwen2.5-0.5B, 8 examples, + MiniLM (Round 2) | chat fallback | +491 MB ✗ | 64.5% | 57.5% (23) | 74.4% (64) | – | ~35 |
| Gemma-3-1B-it, 8 examples, alone | chat | +806 MB ✗ | 51.6% | 40.0% (16) | 66.3% (57) | 19 | 60 |
| Gemma-3-1B-it, 8 examples, + MiniLM | chat fallback | +806 MB ✗ | 63.7% | 52.5% (21) | 72.1% (62) | 15 | 60 |
| Llama-3.2-1B-Instruct, 8 examples, alone | chat | +808 MB ✗ | 41.1% | 52.5% (21) | 72.1% (62) | 18 | 40 |
| Llama-3.2-1B-Instruct, 8 examples, + MiniLM | chat fallback | +808 MB ✗ | 59.7% | **60.0%** (24) | **75.6%** (65) | 15 | 40 |
| SmolLM2-1.7B-Instruct, zero-shot, alone | chat | +1056 MB ✗ | 60.5% | 52.5% (21) | 72.1% (62) | 19 | 40 |
| SmolLM2-1.7B-Instruct, zero-shot, + MiniLM | chat fallback | +1056 MB ✗ | 63.7% | 57.5% (23) | 74.4% (64) | 17 | 40 |
| Qwen3-1.7B, examples ("uncategorised" first), alone | chat | +1107 MB ✗ | 46.0% | 25.0% (10) | 59.3% (51) | 1 | 92 |
| Qwen3-1.7B, examples ("uncategorised" first), + MiniLM | chat fallback | +1107 MB ✗ | 57.3% | 37.5% (15) | 65.1% (56) | 7 | 92 |
| Qwen2.5-1.5B, zero-shot, alone (Round 2) | chat | +1117 MB ✗ | 61.3% | 45.0% (18) | 68.6% (59) | – | ~50 |
| Qwen2.5-1.5B, zero-shot, + MiniLM (Round 2) | chat fallback | +1117 MB ✗ | 62.9% | 50.0% (20) | 70.9% (61) | – | ~50 |

Notes on the table:

- Embedding thresholds are shown as (min_score / min_margin). "Size added" for an embedding model assumes it
  **replaces** MiniLM (int8 ONNX barely compresses, so APK ≈ 40.6 − 23.0 + file). Chat sizes are the GGUF
  alone; llama.cpp's native libraries would add a few MB more (not measured). ✗ = over the 120 MB budget.
- The Python MiniLM run differs from the Kotlin eval on 4 of 164 rows, all within ~0.002 of a threshold
  (int8 rounding differs between ONNX Runtime versions): +1 on test, −1 on train. Compare embedding rows
  with the "this script" MiniLM row. "+ MiniLM" chat rows use the Kotlin MiniLM answers, as Round 2 did.
- Round 2 Qwen2.5 rows are copied from ARCHITECTURE.md, not re-run.
- **40 test rows is a small sample**: one row is 2.5 points, and a 95% interval on ~50% is about ±15 points.
  Gaps of 1–3 rows between models are noise. Train and test also disagree: on train e5-small-v2 and gte-small
  tie at the top of the in-budget models (76/124) and bge is 3 rows behind; on test bge is 3–4 rows ahead.
- Retuning thresholds on accuracy drives them to ~0 (always guess), because only 6 of 124 train shops are
  truly Uncategorised. That buys right answers at the cost of more wrong labels shown (MiniLM: 7 → 23
  wrong guesses on 40 shops). Whether a wrong guess is worse than "Uncategorised" is a product call.

### Learning-layer proxy (1-NN over fixes)

To judge each embedding for the planned learning layer (kNN over user fixes + small logistic head): label
each test shop with the category of its nearest **train** shop, as if the user had fixed all 124 once. No
settings, so nothing is tuned.

| Model | Test unknown shops right |
|---|---|
| bge-small-en-v1.5 | **47.5%** (19/40) |
| all-MiniLM-L6-v2 | 45.0% (18/40) |
| e5-small-v2 | 45.0% (18/40) |
| multilingual-e5-small | 45.0% (18/40) |
| gte-small | 40.0% (16/40) |

## Recommendation

1. **No chat model fits the budget.** The smallest, Gemma-3-270M (253 MB), alone would put the APK near
   270 MB. Chat fallbacks top out at 60% of unknown shops (Llama-3.2-1B + MiniLM, 75.6% end-to-end computed,
   +808 MB, and its licence would need the user's acceptance), so none reaches the 70% unknown-shop rule or
   the 85% end-to-end gate either. The Round 2 decision stands.
2. **multilingual-e5-small is over budget** (118 MB file, APK ≈ 136 MB) and is not clearly better on Indian
   names than the English models (45.0% test, 1-NN 45.0%).
3. **Within budget: swap MiniLM for bge-small-en-v1.5** (+11 MB, APK ≈ 52 MB, 1.5 ms/payee on the laptop,
   MIT licence). It is the best embedding on both unseen-data checks (50.0% unknown-shop test vs 32.5% today,
   70.9% end-to-end computed vs 62.8%; best 1-NN at 47.5%). Caveat, stated plainly: train ranked e5-small-v2
   and gte-small 3 rows higher, and all three 34 MB models are within noise of each other on 40 test rows.
   If fewer wrong labels matter more than coverage, gte-small showed the fewest wrong guesses (12/40).
   The cheapest change, retuning MiniLM's thresholds alone, gets 42.5% test at no size cost but 23 wrong guesses.
4. **Best embedding for the learning layer: bge-small-en-v1.5** (top 1-NN score, 384-dim like MiniLM so
   storage and head size stay the same). Its scores are not on MiniLM's scale, so the Kotlin thresholds and
   golden vectors must be re-made with it (CLS pooling, not mean). Unknown shops are where fixes pay off:
   even a 1-NN over one user's fixes gets ~45–48% of never-seen shops, and every fixed shop is right after.
5. Before shipping a swap: re-run the full Kotlin eval with the new model (thresholds on train), since this
   bake-off only covers unknown-shop rows; confirm the APK size on a real build.

## Reproduce

Models (all ungated downloads; nothing accepted), saved under the git-ignored `models/`:

| Model | Source (Hugging Face) | Local file | sha256 |
|---|---|---|---|
| all-MiniLM-L6-v2 | `scripts/fetch_model.sh` + tokenizer.json at the same revision | models/minilm/model.onnx, models/embed/minilm/tokenizer.json | see models/minilm.sha256; tokenizer `be50c362…` |
| bge-small-en-v1.5 | Xenova/bge-small-en-v1.5 `onnx/model_quantized.onnx` | models/embed/bge-small-en-v1.5/ | `6c9c6101…` |
| e5-small-v2 | Xenova/e5-small-v2 `onnx/model_quantized.onnx` | models/embed/e5-small-v2/ | `7d9092cb…` |
| gte-small | Xenova/gte-small `onnx/model_quantized.onnx` | models/embed/gte-small/ | `18dec105…` |
| multilingual-e5-small | Xenova/multilingual-e5-small `onnx/model_quantized.onnx` | models/embed/multilingual-e5-small/ | `f80102d3…` |
| Qwen3-0.6B | unsloth/Qwen3-0.6B-GGUF `Qwen3-0.6B-Q4_K_M.gguf` | models/llm/qwen3-0.6b/model.gguf | `ac2d9771…` |
| Qwen3-1.7B | unsloth/Qwen3-1.7B-GGUF `Qwen3-1.7B-Q4_K_M.gguf` | models/llm/qwen3-1.7b/model.gguf | `b139949c…` |
| Gemma-3-270M-it | unsloth/gemma-3-270m-it-GGUF `gemma-3-270m-it-Q4_K_M.gguf` | models/llm/gemma3-270m/model.gguf | `b1baabd6…` |
| Gemma-3-1B-it | unsloth/gemma-3-1b-it-GGUF `gemma-3-1b-it-Q4_K_M.gguf` | models/llm/gemma3-1b/model.gguf | `8270790f…` |
| Llama-3.2-1B-Instruct | bartowski/Llama-3.2-1B-Instruct-GGUF `Llama-3.2-1B-Instruct-Q4_K_M.gguf` | models/llm/llama3.2-1b/model.gguf | `6f85a640…` |
| SmolLM2-1.7B-Instruct | bartowski/SmolLM2-1.7B-Instruct-GGUF `SmolLM2-1.7B-Instruct-Q4_K_M.gguf` | models/llm/smollm2-1.7b/model.gguf | `77665ea4…` |

Gemma (Gemma Terms) and Llama 3.2 (Llama Community License) were only run on the laptop from ungated
mirrors; shipping either would need the user to accept their licence. Qwen3 and SmolLM2 are Apache-2.0;
the embedding models are MIT.

```bash
python3 -m venv venv && venv/bin/pip install numpy onnxruntime tokenizers jinja2 llama-cpp-python
venv/bin/python -I eval/tools/model_bakeoff.py tune      # train only: prints the settings frozen in SETTINGS
venv/bin/python -I eval/tools/model_bakeoff.py report --knn   # train + locked test table, 1-NN proxy
```

`report` takes ~5 minutes (chat models dominate). Chat timings are median per shop on Metal, embedding
timings are median per shop on CPU, both after the category anchors are built.
