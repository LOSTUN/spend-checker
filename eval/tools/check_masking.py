#!/usr/bin/env python3
"""Leak check for masked SMS files. Prints things a human must look at before the file is used:
  * digit runs of 10+ outside kept merchant/QR UPI IDs
  * capitalised 2-4 word phrases with a word that is not an English word or a known brand/bank term
    (people's names look like this; most hits will be shop names, which are fine)

Usage: python3 -I eval/tools/check_masking.py [eval/data/real/raw_masked.jsonl]
Exit code 1 if any long digit run is found.
"""
import collections
import json
import re
import sys
from pathlib import Path

KNOWN = set("""
hdfc sbi bob icici axis kotak yes idfc indusind baroda bank upi neft imps rtgs nach ach atm pos emi
avl bal ref utr vpa txn amt inr rs dr cr ac acct card bobcard netbanking fastag mandate autopay
swiggy zomato blinkit zepto instamart bigbasket amazon flipkart myntra uber ola rapido irctc paytm
phonepe gpay google gemini jio airtel vi bsnl netflix spotify hotstar sonyliv playstore apple
razorpay payu cashfree billdesk ccavenue cred mobikwik navi groww zerodha jiomart shiprocket
gyftr zoomcar bata dmart reliance tata croma decathlon nykaa ajio meesho lenskart pharmeasy
person masked email nhai cibil kyc otp pin sms dlt ltd pvt llp limited private india digital
bengaluru bangalore mumbai delhi indore pune hyderabad chennai gurgaon noida kolkata bhopal
""".split())


def load_words():
    p = Path('/usr/share/dict/words')
    return {w.strip().lower() for w in p.read_text().splitlines()} if p.exists() else set()


def main():
    path = Path(sys.argv[1] if len(sys.argv) > 1 else 'eval/data/real/raw_masked.jsonl')
    words = load_words() | KNOWN
    digits = collections.Counter()
    phrases = collections.Counter()
    for line in path.read_text(encoding='utf-8').splitlines():
        body = json.loads(line)['body']
        no_vpa = re.sub(r'\S+@\S+', ' ', body)
        for d in re.findall(r'\d{10,}', no_vpa):
            if set(d) != {'9'}:
                digits[d[:2] + '…' + str(len(d))] += 1
        for p in re.findall(r'\b[A-Z][A-Za-z]+(?:[ \t]+[A-Z][A-Za-z]+){1,3}\b', body):
            if p.startswith('PERSON'):
                continue
            if any(w.lower() not in words for w in p.split()):
                phrases[p] += 1
    print(f'== unmasked digit runs (10+): {sum(digits.values())}')
    for k, v in digits.most_common():
        print(f'  {v:4d}  {k}')
    print(f'== capitalised phrases with unknown words: {len(phrases)} distinct')
    for k, v in sorted(phrases.items(), key=lambda kv: (-kv[1], kv[0])):
        print(f'  {v:4d}  {k}')
    sys.exit(1 if digits else 0)


if __name__ == '__main__':
    main()
