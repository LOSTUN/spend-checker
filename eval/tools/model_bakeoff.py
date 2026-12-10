"""Model bake-off (laptop only): which small model names the category of shops the dictionary doesn't know?

Two kinds of candidate, both judged on the unknown-shop rows of the REAL set:
  * embedding models: shop name vs. every category phrase from Categories.kt (nearest phrase wins, same
    rule as EmbeddingCategorizer: best score >= min_score AND ahead of the runner-up by >= min_margin,
    else uncategorised). Thresholds are tuned on train.
  * chat models (GGUF via llama-cpp-python): pick one category id under a grammar, prompt from
    llm_trial.py. Scored alone and as a fallback when shipped MiniLM is unsure ("hybrid").

Input: eval/data/real/unknown_shops.tsv (columns: dataset, split, id, display, gold, minilm, e2e), written by
    ./gradlew :eval:run --args="--dump-unknown eval/data/real/unknown_shops.tsv"
Models: models/embed/<name>/{model.onnx,tokenizer.json} and models/llm/<name>/model.gguf (see docs/MODEL_BAKEOFF.md).

Usage (venv with numpy onnxruntime tokenizers jinja2 llama-cpp-python):
    python -I eval/tools/model_bakeoff.py tune              # TRAIN only: search settings, print them
    python -I eval/tools/model_bakeoff.py report            # frozen SETTINGS below: train + locked test table
    python -I eval/tools/model_bakeoff.py tune --only gte-small --misses   # misses are printed for train only
Settings are chosen with `tune` on train, copied into SETTINGS, and only then is `report` run on test.
Shop names never leave the console; only aggregate numbers go in the doc.
"""
import argparse, csv, os, re, statistics, sys, time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
CATEGORIES_KT = os.path.join(ROOT, 'core/categorize/src/main/kotlin/com/spendchecker/core/categorize/Categories.kt')
DATA = os.path.join(ROOT, 'eval/data/real/unknown_shops.tsv')

# End-to-end counting from docs/ARCHITECTURE.md, Round 2 (locked test): 86 categorised test transactions,
# 54 right today, of which 40 are unknown shops with 13 right. A model changes only the unknown-shop rows.
E2E_TOTAL, E2E_BASE_RIGHT, UNKNOWN_BASE_RIGHT = 86, 54, 13
APK_TODAY_MB = 40.6
MINILM_BYTES = 23_026_053  # models/minilm/model.onnx, already inside today's APK

# ---------------------------------------------------------------- embedding models

# name: (dir under models/embed, onnx path, pooling, query prefix, phrase prefix)
EMBED_MODELS = {
    'all-MiniLM-L6-v2': ('minilm', os.path.join(ROOT, 'models/minilm/model.onnx'), 'mean', '', ''),
    'bge-small-en-v1.5': ('bge-small-en-v1.5', None, 'cls', '', ''),
    'e5-small-v2': ('e5-small-v2', None, 'mean', 'query: ', 'query: '),
    'gte-small': ('gte-small', None, 'mean', '', ''),
    'multilingual-e5-small': ('multilingual-e5-small', None, 'mean', 'query: ', 'query: '),
}

# ---------------------------------------------------------------- chat models

CHAT_MODELS = {  # name: dir under models/llm
    'Qwen3-0.6B': 'qwen3-0.6b', 'Qwen3-1.7B': 'qwen3-1.7b',
    'Gemma-3-270M-it': 'gemma3-270m', 'Gemma-3-1B-it': 'gemma3-1b',
    'Llama-3.2-1B-Instruct': 'llama3.2-1b', 'SmolLM2-1.7B-Instruct': 'smollm2-1.7b',
}

# Same prompt as llm_trial.py (kept in sync by hand; that script is the Round 2 record).
CHAT_CATEGORIES = {
    'food': 'restaurants, cafes, bakeries, sweet shops, bars, pubs, breweries, food delivery, ice cream',
    'groceries': 'supermarkets, kirana and provision stores, dairy, vegetables, quick-commerce grocery apps',
    'shopping': 'clothes, fashion, electronics, accessories, watches, gifts, pet stores, liquor and wine shops, department stores',
    'transport': 'cabs, fuel, petrol pumps, parking, tolls, metro, city buses, rapid rail, vehicle service, tyres, car rental, courier delivery',
    'travel': 'flights, trains, hotels and stays, hostels, travel agencies, holiday bookings',
    'bills': 'electricity, water, gas, phone and internet bills, recharges, subscriptions to software, government fees and taxes',
    'entertainment': 'movies, streaming, music, games, events',
    'health': 'pharmacies, medical stores, doctors, clinics, labs, gyms, salons',
    'housing': 'rent, society maintenance, home cleaning and repair services, furniture',
    'education': 'schools, colleges, coaching, courses, books',
    'investments': 'mutual funds, stocks, insurance premiums',
    'uncategorised': 'use only when the name gives no clue at all what is sold (a generic company name, initials, an address)',
}
SYSTEM = ("You label Indian shop names that appear in bank SMS. Names may be cut off, squashed together, or carry "
          "legal suffixes (Pvt, Ltd, Enterprises). Pick the single best category id.\n" +
          "\n".join(f"- {k}: {v}" for k, v in CHAT_CATEGORIES.items()) +
          "\nAnswer with the category id only.")
# Invented names only (never names from the labelled set).
EXAMPLES = [
    ('Rajdhani Wines And Spirits', 'shopping'), ('Moonlight Brew Pub', 'food'), ('Ace Hair Salon', 'health'),
    ('City Hostel Stays', 'travel'), ('Metro Tyres Pvt', 'transport'), ('Kumar Fashion House', 'shopping'),
    ('Sri Balaji Provision Store', 'groceries'), ('A B Enterprises', 'uncategorised'),
]
GRAMMAR = 'root ::= ' + ' | '.join(f'"{k}"' for k in CHAT_CATEGORIES)

# ---------------------------------------------------------------- frozen settings (chosen by `tune` on TRAIN)

SETTINGS = {
    # embedding: shipped MiniLM thresholds, the baseline (EmbeddingCategorizer defaults)
    'all-MiniLM-L6-v2 (shipped)': {'model': 'all-MiniLM-L6-v2', 'min_score': 0.40, 'min_margin': 0.02},
    # `tune` on train, 2026-12-10 (accuracy-best thresholds; ties keep the lowest):
    'all-MiniLM-L6-v2 (retuned)': {'model': 'all-MiniLM-L6-v2', 'min_score': 0.0, 'min_margin': 0.0},
    'bge-small-en-v1.5': {'model': 'bge-small-en-v1.5', 'min_score': 0.0, 'min_margin': 0.0},
    'e5-small-v2': {'model': 'e5-small-v2', 'min_score': 0.8166, 'min_margin': 0.0},
    'gte-small': {'model': 'gte-small', 'min_score': 0.0, 'min_margin': 0.0041},
    'multilingual-e5-small': {'model': 'multilingual-e5-small', 'min_score': 0.0, 'min_margin': 0.0},
    # chat: shots = 'zero' | 'few' (llm_trial's 8 examples) | 'few-unc-first' (same, with the 'uncategorised'
    # example moved first: small models tend to copy the last example's answer)
    # `tune` on train, 2026-12-10: best hybrid accuracy, then best alone, then zero-shot
    'Qwen3-0.6B': {'shots': 'zero'}, 'Qwen3-1.7B': {'shots': 'few-unc-first'},
    'Gemma-3-270M-it': {'shots': 'zero'}, 'Gemma-3-1B-it': {'shots': 'few'},
    'Llama-3.2-1B-Instruct': {'shots': 'few'}, 'SmolLM2-1.7B-Instruct': {'shots': 'zero'},
}


def load_rows(split):
    rows = [r for r in csv.DictReader(open(DATA), delimiter='\t') if r['dataset'] == 'REAL' and r['split'] == split]
    if not rows:
        raise SystemExit(f'no REAL {split} rows in {DATA}')
    return rows


def model_targets():
    """(id, phrases) for DefaultCategories.MODEL_TARGETS, parsed from Categories.kt so they never drift."""
    src = open(CATEGORIES_KT).read()
    consts = dict(re.findall(r'const val (\w+) = "([^"]*)"', src))
    out = []
    for cid, name, desc in re.findall(
            r'CategoryDef\(\s*("[^"]*"|\w+)\s*,\s*"([^"]*)"\s*,\s*CategoryKind\.\w+\s*,\s*"[^"]*"\s*,\s*"[^"]*"\s*,\s*"([^"]*)"\s*\)', src):
        cid = cid.strip('"') if cid.startswith('"') else consts[cid]
        if cid in ('uncategorised', 'income'):
            continue
        phrases = []
        for p in [name] + desc.split(','):  # EmbeddingCategorizer.phrases()
            p = p.strip()
            if p and p not in phrases:
                phrases.append(p)
        out.append((cid, phrases))
    if len(out) < 10:
        raise SystemExit('could not parse Categories.kt')
    return out


class Embedder:
    def __init__(self, name, threads=2, max_len=32):
        import numpy as np, onnxruntime as ort
        from tokenizers import Tokenizer
        d, onnx, self.pooling, self.qprefix, self.pprefix = EMBED_MODELS[name]
        base = os.path.join(ROOT, 'models/embed', d)
        self.onnx = onnx or os.path.join(base, 'model.onnx')
        self.np = np
        self.tok = Tokenizer.from_file(os.path.join(base, 'tokenizer.json'))
        self.tok.no_padding()
        self.tok.enable_truncation(max_len)
        so = ort.SessionOptions()
        so.intra_op_num_threads = threads
        so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self.sess = ort.InferenceSession(self.onnx, so, providers=['CPUExecutionProvider'])
        self.inputs = {i.name for i in self.sess.get_inputs()}

    def size_bytes(self):
        return os.path.getsize(self.onnx)

    def embed(self, text):
        np = self.np
        e = self.tok.encode(text)
        ids = np.array([e.ids], dtype=np.int64)
        feed = {'input_ids': ids, 'attention_mask': np.ones_like(ids)}
        if 'token_type_ids' in self.inputs:
            feed['token_type_ids'] = np.zeros_like(ids)
        h = self.sess.run(None, feed)[0][0]  # [len, dim]
        v = h[0] if self.pooling == 'cls' else h.mean(axis=0)
        return v / (np.linalg.norm(v) or 1.0)


def embed_scores(name, rows):
    """For each row: ranked (category, score) list, plus median ms per shop name."""
    emb = Embedder(name)
    anchors = [(cid, [emb.embed(emb.pprefix + p) for p in ps]) for cid, ps in model_targets()]
    out, times = [], []
    for r in rows:
        t = time.perf_counter()
        v = emb.embed(emb.qprefix + r['display'])
        ranked = sorted(((cid, max(float(v @ a) for a in vs)) for cid, vs in anchors), key=lambda x: -x[1])
        times.append(time.perf_counter() - t)
        out.append(ranked)
    return emb, out, 1000 * statistics.median(times)


def decide(ranked, min_score, min_margin):
    (best, s1), (_, s2) = ranked[0], ranked[1]
    return best if s1 >= min_score and s1 - s2 >= min_margin else 'uncategorised'


def grid(values):
    """Candidate thresholds: 0 plus midpoints between consecutive observed values (never on a train point)."""
    v = sorted(set(round(x, 6) for x in values))
    return [0.0] + [(a + b) / 2 for a, b in zip(v, v[1:])]


def tune_embedding(name, rows):
    _, ranked, ms = embed_scores(name, rows)
    gold = [r['gold'] for r in rows]
    best = None
    for ms_ in grid([rk[0][1] for rk in ranked]):
        for mm in grid([rk[0][1] - rk[1][1] for rk in ranked]):
            acc = sum(decide(rk, ms_, mm) == g for rk, g in zip(ranked, gold))
            if best is None or acc > best[0]:  # ties keep the lowest thresholds (searched in ascending order)
                best = (acc, round(ms_, 4), round(mm, 4))
    return best, len(rows), ms


# ---------------------------------------------------------------- chat

class Chat:
    def __init__(self, name):
        from llama_cpp import Llama, LlamaGrammar
        from jinja2.sandbox import ImmutableSandboxedEnvironment
        self.path = os.path.join(ROOT, 'models/llm', CHAT_MODELS[name], 'model.gguf')
        self.llm = Llama(model_path=self.path, n_ctx=2048, n_gpu_layers=-1, verbose=False, seed=0)
        self.grammar = LlamaGrammar.from_string(GRAMMAR, verbose=False)
        md = self.llm.metadata
        env = ImmutableSandboxedEnvironment(trim_blocks=True, lstrip_blocks=True)
        env.globals['raise_exception'] = lambda m: (_ for _ in ()).throw(ValueError(m))
        env.globals['strftime_now'] = lambda fmt: time.strftime(fmt)
        self.template = env.from_string(md['tokenizer.chat_template'])
        self.bos = self.llm.detokenize([self.llm.token_bos()], special=True).decode() if self.llm.token_bos() >= 0 else ''
        self.eos = self.llm.detokenize([self.llm.token_eos()], special=True).decode() if self.llm.token_eos() >= 0 else ''

    def size_bytes(self):
        return os.path.getsize(self.path)

    def prompt(self, messages):
        # Render the model's own chat template; enable_thinking=False puts Qwen3 in non-thinking mode.
        p = self.template.render(messages=messages, add_generation_prompt=True, enable_thinking=False,
                                 bos_token=self.bos, eos_token=self.eos)
        if self.bos and p.startswith(self.bos):
            p = p[len(self.bos):]  # llama.cpp adds BOS itself when the model wants one
        return p

    def ask(self, shop, shots):
        msgs = [{'role': 'system', 'content': SYSTEM}]
        if shots in ('few', 'few-unc-first'):
            ex = EXAMPLES if shots == 'few' else EXAMPLES[-1:] + EXAMPLES[:-1]
            for n, c in ex:
                msgs += [{'role': 'user', 'content': f'Shop: {n}'}, {'role': 'assistant', 'content': c}]
        msgs.append({'role': 'user', 'content': f'Shop: {shop}'})
        out = self.llm.create_completion(self.prompt(msgs), temperature=0, max_tokens=8, grammar=self.grammar)
        return out['choices'][0]['text'].strip()


def chat_run(chat, rows, shots):
    answers, times = [], []
    for r in rows:
        t = time.perf_counter()
        answers.append(chat.ask(r['display'], shots))
        times.append(time.perf_counter() - t)
    # hybrid (as Round 2): keep shipped MiniLM's answer when it gave one, else ask the chat model
    hybrid = [r['e2e'] if r['e2e'] != 'uncategorised' else a for a, r in zip(answers, rows)]
    alone, hyb = score(answers, rows), score(hybrid, rows)
    return answers, alone, hyb, 1000 * statistics.median(times[1:] or times)


def score(preds, rows):
    """Right answers, and wrong guesses (a wrong category shown; 'uncategorised' is not a guess)."""
    right = sum(p == r['gold'] for p, r in zip(preds, rows))
    wrong = sum(p != r['gold'] and p != 'uncategorised' for p, r in zip(preds, rows))
    return Score(right, wrong)


class Score(int):
    def __new__(cls, right, wrong):
        o = super().__new__(cls, right)
        o.wrong = wrong
        return o


# ---------------------------------------------------------------- commands

def pct(k, n):
    return f'{100 * k / n:.1f}% ({k}/{n})'


def cmd_tune(a):
    rows = load_rows('train')
    n = len(rows)
    for name in EMBED_MODELS:
        if a.only and a.only != name:
            continue
        (acc, s, m), _, ms = tune_embedding(name, rows)
        print(f'EMBED {name:24} train {pct(acc, n):16} min_score={s} min_margin={m}  {ms:.1f} ms', flush=True)
    for name in CHAT_MODELS:
        if a.only and a.only != name:
            continue
        chat = Chat(name)
        res = {}
        for shots in ('zero', 'few', 'few-unc-first'):
            ans, alone, hyb, ms = chat_run(chat, rows, shots)
            res[shots] = (hyb, alone)
            print(f'CHAT  {name:24} {shots:4} train alone {pct(alone, n):16} hybrid {pct(hyb, n):16} {ms:.0f} ms', flush=True)
            if a.misses:
                for x, r in zip(ans, rows):
                    if x != r['gold']:
                        print(f"    {r['display']!r}: gold={r['gold']} llm={x}")
        pick = max(res, key=lambda k: (res[k], k == 'zero'))  # best hybrid, then alone, then zero-shot
        print(f'      -> {name}: shots={pick!r}', flush=True)
        del chat


def mb(b):
    return b / 1e6


def cmd_report(a):
    tr, te = load_rows('train'), load_rows('test')
    if sum(r['e2e'] == r['gold'] for r in te) != UNKNOWN_BASE_RIGHT or len(te) != 40:
        print('WARNING: test rows differ from the Round 2 counts; end-to-end figure may be off', file=sys.stderr)
    out = []
    for label, s in SETTINGS.items():
        if a.only and a.only not in label:
            continue
        if 'model' in s:
            if s['min_score'] is None:
                print(f'skip {label}: not tuned yet'); continue
            emb = None
            res = {}
            for split, rows in (('train', tr), ('test', te)):
                emb, ranked, ms = embed_scores(s['model'], rows)
                res[split] = score([decide(rk, s['min_score'], s['min_margin']) for rk in ranked], rows)
            size = emb.size_bytes()
            add = f'{mb(size):.1f} MB file, {mb(size - MINILM_BYTES):+.1f} MB vs MiniLM'
            row = (label, 'embedding', add, pct(res['train'], len(tr)), pct(res['test'], len(te)),
                   e2e(res['test']), str(res['test'].wrong), f'{ms:.1f}')
            out.append(row)
        else:
            if s['shots'] is None:
                print(f'skip {label}: not tuned yet'); continue
            chat = Chat(label)
            _, a_tr, h_tr, _ = chat_run(chat, tr, s['shots'])
            _, a_te, h_te, ms = chat_run(chat, te, s['shots'])
            add = f'+{mb(chat.size_bytes()):.0f} MB'
            out.append((f"{label} ({s['shots']}-shot) alone", 'chat', add, pct(a_tr, len(tr)), pct(a_te, len(te)), e2e(a_te), str(a_te.wrong), f'{ms:.0f}'))
            out.append((f"{label} ({s['shots']}-shot) + MiniLM", 'chat fallback', add, pct(h_tr, len(tr)), pct(h_te, len(te)), e2e(h_te), str(h_te.wrong), f'{ms:.0f}'))
            del chat
        print(' | '.join(out[-1]), flush=True)
    print('\n| Model | Type | Size added to APK | Train unknown | Test unknown | End-to-end test (computed) | Test wrong guesses | Laptop ms/payee |')
    print('|---|---|---|---|---|---|---|---|')
    for r in out:
        print('| ' + ' | '.join(r) + ' |')
    if a.knn:
        knn_report(tr, te)


def e2e(test_right):
    right = E2E_BASE_RIGHT - UNKNOWN_BASE_RIGHT + test_right
    return pct(right, E2E_TOTAL)


def knn_report(tr, te):
    """Learning-layer proxy: label each test shop with its nearest TRAIN shop's category, as if the user had
    fixed every train shop once. No settings, so nothing is tuned on test."""
    print('\nNearest-fix (1-NN over train shops) on test unknown shops:')
    for name in EMBED_MODELS:
        emb = Embedder(name)
        tv = [emb.embed(emb.qprefix + r['display']) for r in tr]
        right = 0
        for r in te:
            v = emb.embed(emb.qprefix + r['display'])
            j = max(range(len(tr)), key=lambda i: float(v @ tv[i]))
            right += tr[j]['gold'] == r['gold']
        print(f'  {name:24} {pct(right, len(te))}')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('cmd', choices=['tune', 'report'])
    ap.add_argument('--only', help='one model name (substring for report)')
    ap.add_argument('--misses', action='store_true', help='tune only: print wrong chat answers on train')
    ap.add_argument('--knn', action='store_true', help='report only: add the 1-NN learning-layer proxy')
    a = ap.parse_args()
    cmd_tune(a) if a.cmd == 'tune' else cmd_report(a)


if __name__ == '__main__':
    main()
