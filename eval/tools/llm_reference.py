"""Reference greedy generation for core/llm's golden test (Python onnxruntime + tokenizers, laptop only).

Same rule as OnnxTextGenerator: prompt fed in 32-token chunks, greedy, repetition penalty 1.1 over prompt +
generated tokens, stop at <|im_end|> / <|endoftext|>. Writes core/llm/golden/generate_golden.json.

The chunk size is part of the recipe: the int8 export quantizes activations per call, so feeding the prompt
in one go, in chunks or token by token gives slightly different logits (enough to change a greedy pick).

    python3 eval/tools/llm_reference.py models/llm/<name> core/llm/golden/<name>/generate_golden.json

Chat format per config.json model_type (see core/llm ChatTemplate): ChatML; Qwen3 adds an empty think block.
"""
import json, sys, time
import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

model_dir, out = sys.argv[1], sys.argv[2]
SYSTEM = "You are a helpful assistant. Answer in plain English."
USER = "In two short sentences, why is it useful to track monthly spending?"
MAX_NEW = 40
CHUNK = 32
model_type = json.load(open(f"{model_dir}/config.json"))["model_type"]
prompt = f"<|im_start|>system\n{SYSTEM}<|im_end|>\n<|im_start|>user\n{USER}<|im_end|>\n<|im_start|>assistant\n"
if model_type == "qwen3":
    prompt += "<think>\n\n</think>\n\n"

tok = Tokenizer.from_file(f"{model_dir}/tokenizer.json")
s = ort.InferenceSession(f"{model_dir}/model.onnx", providers=["CPUExecutionProvider"])
layers = sum(1 for i in s.get_inputs() if i.name.startswith("past_key_values.") and i.name.endswith(".key"))
ids = tok.encode(prompt, add_special_tokens=False).ids
stop = {t for t in (tok.token_to_id("<|im_end|>"), tok.token_to_id("<|endoftext|>")) if t is not None}
kv = next(i for i in s.get_inputs() if i.name == "past_key_values.0.key").shape  # [batch, heads, seq, dim]
past = {f"past_key_values.{l}.{k}": np.zeros((1, kv[1], 0, kv[3]), np.float32) for l in range(layers) for k in ("key", "value")}
has_pos = any(i.name == "position_ids" for i in s.get_inputs())
seen, gen, past_len = set(ids), [], 0
# Prefill chunks first, then one token per step; `pending` holds what still has to be fed.
pending = [ids[i:i + CHUNK] for i in range(0, len(ids), CHUNK)]
t0 = time.time()
while len(gen) < MAX_NEW:
    cur = pending.pop(0)
    n = len(cur)
    feeds = dict(past)
    feeds["input_ids"] = np.array([cur], np.int64)
    feeds["attention_mask"] = np.ones((1, past_len + n), np.int64)
    if has_pos:
        feeds["position_ids"] = np.arange(past_len, past_len + n, dtype=np.int64)[None, :]
    outs = s.run(None, feeds)
    names = [o.name for o in s.get_outputs()]
    logits = outs[0][0, -1].copy()
    for i in seen:
        logits[i] = logits[i] / 1.1 if logits[i] > 0 else logits[i] * 1.1
    past = {nm.replace("present", "past_key_values"): v for nm, v in zip(names[1:], outs[1:])}
    past_len += n
    if pending:  # still prefilling: the logits of a non-final chunk are not used
        continue
    nxt = int(np.argmax(logits))
    if nxt in stop:
        break
    gen.append(nxt); seen.add(nxt); pending.append([nxt])
text = tok.decode(gen, skip_special_tokens=True).strip()
json.dump({"system": SYSTEM, "user": USER, "prompt": prompt, "max_new_tokens": MAX_NEW, "token_ids": gen, "text": text},
          open(out, "w"), ensure_ascii=False, indent=1)
print(f"{len(gen)} tokens in {time.time() - t0:.1f}s: {text}")
