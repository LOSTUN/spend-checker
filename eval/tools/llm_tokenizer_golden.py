"""Reference token ids for core/llm's tokenizer test, from the Hugging Face `tokenizers` library.

Same 11 texts for every model (prices, Hindi, emoji, chat tokens); only the ids differ per tokenizer.

    python3 eval/tools/llm_tokenizer_golden.py models/llm/<name> core/llm/golden/<name>/tokenizer_golden.tsv
"""
import json, sys
from tokenizers import Tokenizer

model_dir, out = sys.argv[1], sys.argv[2]
texts = [json.loads(l.split("\t")[0]) for l in open("core/llm/golden/qwen0.5b/tokenizer_golden.tsv", encoding="utf-8")
         if l.strip() and not l.startswith("#")]
tok = Tokenizer.from_file(f"{model_dir}/tokenizer.json")
with open(out, "w", encoding="utf-8") as f:
    f.write(f"# text (JSON string) \\t token ids from the reference HF tokenizers library, {model_dir.rstrip('/').split('/')[-1]} tokenizer.json\n")
    for t in texts:
        f.write(json.dumps(t, ensure_ascii=False) + "\t" + " ".join(map(str, tok.encode(t, add_special_tokens=False).ids)) + "\n")
print(f"{len(texts)} texts -> {out}")
