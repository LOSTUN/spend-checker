"""Chat-model fallback trial (laptop only): can a small instruct model name the category of shops the
dictionary doesn't know, better than MiniLM?

Input: the unknown-shop rows the eval writes with
    ./gradlew :eval:run --args="--dump-unknown eval/data/real/unknown_shops.tsv"
(columns: dataset, split, id, display, gold, minilm, e2e). Only the shop's display name goes to the model.

Usage (needs `pip install llama-cpp-python` and a GGUF model, see docs/ARCHITECTURE.md):
    python3 eval/tools/llm_trial.py <model.gguf> [--split train|test] [--misses]
Tune the prompt with --split train only; run --split test once, at the end.
"""
import argparse, csv, collections, time

CATEGORIES = {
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
          "\n".join(f"- {k}: {v}" for k, v in CATEGORIES.items()) +
          "\nAnswer with the category id only.")

# Worked examples with invented names (never names from the labelled set), one per house rule the model tends to miss.
EXAMPLES = [
    ('Rajdhani Wines And Spirits', 'shopping'), ('Moonlight Brew Pub', 'food'), ('Ace Hair Salon', 'health'),
    ('City Hostel Stays', 'travel'), ('Metro Tyres Pvt', 'transport'), ('Kumar Fashion House', 'shopping'),
    ('Sri Balaji Provision Store', 'groceries'), ('A B Enterprises', 'uncategorised'),
]

GRAMMAR = 'root ::= ' + ' | '.join(f'"{k}"' for k in CATEGORIES)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('model')
    ap.add_argument('--data', default='eval/data/real/unknown_shops.tsv')
    ap.add_argument('--split', default='train', choices=['train', 'test'])
    ap.add_argument('--zero-shot', action='store_true', help='no worked examples')
    ap.add_argument('--misses', action='store_true', help='print wrong answers (train only)')
    a = ap.parse_args()
    if a.misses and a.split != 'train':
        raise SystemExit('--misses is for the train split only')

    from llama_cpp import Llama, LlamaGrammar
    llm = Llama(model_path=a.model, n_ctx=1024, n_gpu_layers=-1, verbose=False, seed=0)
    grammar = LlamaGrammar.from_string(GRAMMAR, verbose=False)

    shots = [] if a.zero_shot else [m for name, cat in EXAMPLES for m in
                                    ({'role': 'user', 'content': f'Shop: {name}'}, {'role': 'assistant', 'content': cat})]
    rows = [r for r in csv.DictReader(open(a.data), delimiter='\t') if r['split'] == a.split]
    by_ds = collections.defaultdict(list)
    for r in rows:
        by_ds[r['dataset']].append(r)

    for ds, rs in by_ds.items():
        hit = {'minilm': 0, 'llm': 0, 'hybrid': 0}
        times = []
        misses = []
        for r in rs:
            t = time.perf_counter()
            out = llm.create_chat_completion(
                messages=[{'role': 'system', 'content': SYSTEM}] + shots + [{'role': 'user', 'content': f'Shop: {r["display"]}'}],
                temperature=0, max_tokens=8, grammar=grammar)
            times.append(time.perf_counter() - t)
            ans = out['choices'][0]['message']['content'].strip()
            # hybrid: keep MiniLM's answer when it was confident enough to give one, else ask the chat model
            hyb = r['e2e'] if r['e2e'] != 'uncategorised' else ans
            hit['minilm'] += r['e2e'] == r['gold']
            hit['llm'] += ans == r['gold']
            hit['hybrid'] += hyb == r['gold']
            if ans != r['gold']:
                misses.append(f"  {r['display']!r}: gold={r['gold']} llm={ans} minilm={r['e2e']}")
        n = len(rs)
        times.sort()
        print(f"== {ds} {a.split.upper()} unknown shops: {n}")
        for k, v in hit.items():
            print(f"  {k:7}: {100 * v / n:5.1f}% ({v}/{n})")
        print(f"  llm time per shop (laptop, Metal): median {1000 * times[n // 2]:.0f} ms, p90 {1000 * times[int(n * 0.9)]:.0f} ms")
        if a.misses:
            print('\n'.join(misses))


if __name__ == '__main__':
    main()
