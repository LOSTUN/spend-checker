#!/usr/bin/env python3
"""Turn a phone SMS export ("SMS Exporter" text format) into MASKED JSON lines for the eval.

Usage:
  python3 -I eval/tools/import_sms_export.py <export.txt> [out.jsonl] [names.txt]
  defaults: out = eval/data/real/raw_masked.jsonl, names = eval/data/real/names.txt

Privacy rules (eval/data/real/ is git-ignored; this script is committed, the data never is):
  * Only received messages from DLT business senders (XX-HEADER[-S/P/T/G]) are read. Personal
    numbers, saved contacts and RCS chats are skipped and never written anywhere.
  * Phone numbers, refs, UTRs and other long digit runs -> same-length 9s. Card/account numbers
    keep the last 4 digits only.
  * People's names -> PERSON A, PERSON B... (names.txt plus context: "Dear X", "from X Ref",
    "by X. Total Bal", "to MR X").
  * UPI IDs: phone numbers -> 9999999999@handle; personal-looking IDs -> personNN@handle (stable per ID);
    merchant/QR codes are kept (they are business IDs).
  * Emails -> email@masked.
Each row gets a stable id: first 12 hex chars of SHA-256(sender|time|original body).
"""
import hashlib
import json
import re
import sys
from pathlib import Path

DLT = re.compile(r'^[A-Z]{2}-[A-Z0-9]{3,8}(-[SPTG])?$')
HEADER = re.compile(r'^(Received from|Sent to) (\S+) on (\d{4}-\d{2}-\d{2} \d{2}:\d{2})\s*\n\n(.*)$', re.S | re.M)

# PSP handles that individuals use. A letters-only ID on one of these is probably a person.
PERSONAL_HANDLES = {
    'okaxis', 'oksbi', 'okicici', 'okhdfcbank', 'axl', 'ibl', 'ybl', 'apl', 'upi', 'paytm',
    'ptys', 'pty', 'ptsbi', 'ptaxis', 'ptyes', 'ptybl', 'ptyesbank', 'jupiteraxis', 'fam', 'slc',
    'naviaxis', 'yapl', 'superyes', 'kotak', 'sbi', 'icici', 'barodampay', 'freecharge',
}
# Words that mark an ID as a business even on a personal handle.
BUSINESS_HINT = re.compile(
    r'(rzp|payu|pay|qr|store|stores|shop|mart|medical|pharma|bbps|recharge|gpay|upi|paytm|'
    r'swiggy|zomato|blinkit|zepto|amazon|flipkart|merchant|enterprise|traders|services|'
    r'foods|cafe|restaurant|hotel|llp|ltd|limited|pvt|india|tech|bank|card|club|deals|'
    r'store|bmtc|dmrc|nhai|irctc|jio|airtel|google|spotify|netflix)', re.I)
QR_LIKE = re.compile(r'^(paytmqr|q|bharatpe|ombk|mab|qr|yespay|ezetap|pos)[a-z0-9.]*\d', re.I)

SALUTATION_OK = {
    'customer', 'member', 'user', 'sir', 'madam', 'bob', 'sbi', 'hdfc', 'bata', 'swiggy', 'upi',
    'cardmember', 'cardholder', 'valued', 'investor', 'patron', 'subscriber', 'xxxxx', 'all',
    'friend', 'shopper', 'guest', 'policyholder', 'applicant', 'team', 'jio', 'airtel', 'icici',
    'axis', 'kotak', 'yes', 'idfc', 'indusind', 'paytm', 'mobikwik', 'amazon', 'flipkart',
}


class Masker:
    def __init__(self, names):
        self.names = [n for n in names if len(n) >= 3]
        self.persons = {}
        self.payees = {}
        self.name_re = (re.compile(r'\b(' + '|'.join(map(re.escape, self.names)) + r')\b', re.I)
                        if self.names else None)

    def person(self, name):
        key = ' '.join(name.upper().split())
        if key not in self.persons:
            i = len(self.persons)
            label = chr(ord('A') + i % 26) + (str(i // 26) if i >= 26 else '')
            self.persons[key] = 'PERSON ' + label
        return self.persons[key]

    def vpa(self, m):
        user, handle = m.group(1), m.group(2)
        u = user.lower()
        digits = re.sub(r'\D', '', user)
        if re.fullmatch(r'(\+?91)?[6-9]\d{9}', user) or (len(digits) >= 10 and re.fullmatch(r'[\d-]+', user)):
            return '9999999999@' + handle
        if QR_LIKE.match(u):
            return user + '@' + handle  # merchant QR sticker code: keep
        named = bool(self.name_re and self.name_re.search(u))
        if BUSINESS_HINT.search(u) and not named:
            return user + '@' + handle
        if named or handle.lower() in PERSONAL_HANDLES:
            # a person, or a code that may hide one: stable stand-in so repeat payees stay distinct
            key = u
            if key not in self.payees:
                self.payees[key] = 'person%02d' % (len(self.payees) + 1)
            return self.payees[key] + '@' + handle
        return user + '@' + handle

    def mask(self, body):
        s = body
        # emails before UPI IDs (emails have a dot in the domain)
        s = re.sub(r'\b[\w.+-]+@[A-Za-z0-9-]+\.[A-Za-z.]{2,}\b', 'email@masked', s)
        # UPI IDs -> masked or kept, then protected from the digit masking below
        kept = []

        def keep_vpa(m):
            kept.append(self.vpa(m))
            return f'\x00{len(kept) - 1}\x00'
        s = re.sub(r'\b([A-Za-z0-9][A-Za-z0-9._-]*)@([A-Za-z]{2,})\b', keep_vpa, s)

        s = re.sub(r'\b(password|Password|PASSWORD|PIN)(\s+(?:is|:|-))?\s*:?\s+\S+', r'\1 XXXX', s)
        # names from context
        s = re.sub(r'(?<![\w.])([A-Z][a-z]+(?:[ \t]+[A-Z][a-z]+)?)(?=\s+has\s+(?:approved|placed|sent|requested|invited|shared)\b)',
                   lambda m: self.person(m.group(1)), s)
        # NAME = 1-6 capitalised words or initials, ended by a word that follows names in bank SMS
        name = r'([A-Z][A-Za-z]*(?:[ \t]+[A-Z][A-Za-z]*){0,5})'
        not_names = {'UPI', 'NEFT', 'IMPS', 'RTGS', 'ATM', 'POS', 'NACH', 'ACH', 'BOB', 'SBI', 'HDFC', 'VPA'}

        def ctx_name(m):
            before = s_ctx[max(0, m.start() - 12):m.start()].lower()
            if m.group(2).split()[0].upper() in not_names or 'refunded' in before or 'reversed' in before:
                return m.group(0)  # a payment rail or a shop (card refunds name the shop), not a person
            return m.group(1) + ' ' + self.person(m.group(2))
        s_ctx = s
        s = re.sub(r'\b(from|by|BY|FROM|trf to|transfer to|payee)\s+' + name +
                   r'(?=\s+Ref|\s*Refno|\.\s*Total|\s+on\b|\s+through\b|\s+with A/c|\s+via\b)', ctx_name, s)
        s = re.sub(r'\b(Hi|Call|call),?\s+' + name + r'(?=\s+(?:has|on)\b)',
                   lambda m: m.group(1) + ' ' + self.person(m.group(2)), s)
        s = re.sub(r'\b(to|To|TO)\s+(MRS?|MS|SMT|SHRI)\.?\s+([A-Z][A-Z]+(?:\s+[A-Z][A-Z]+){0,3})',
                   lambda m: m.group(1) + ' ' + self.person(m.group(3)), s)

        def salutation(m):
            words = m.group(2).split()
            if words[0].lower().strip('.,') in SALUTATION_OK:
                return m.group(0)
            return m.group(1) + ' ' + self.person(m.group(2))
        s = re.sub(r'\b(Dear|Hi|Hello|DEAR|HI|HELLO)\s+([A-Z][A-Za-z]+(?:[ \t]+[A-Z][A-Za-z]+){0,3})', salutation, s)
        if self.name_re:
            # runs of listed names ("Asha Rao", "AshaRao", "ASHA1990") become one person
            alt = self.name_re.pattern[3:-3]
            run = re.compile(r'(?:' + alt + r')(?:[ \t]*(?:' + alt + r'))*', re.I)
            out, last = [], 0
            for m in run.finditer(s):
                before = s[m.start() - 1] if m.start() > 0 else ' '
                after = s[m.end()] if m.end() < len(s) else ' '
                word_start = not before.isalpha() or (before.islower() and m.group(0)[0].isupper())
                word_end = not after.isalpha() or (after.isupper() and m.group(0)[-1].islower())
                if word_start and word_end:
                    out.append(s[last:m.start()] + self.person(m.group(0)))
                    last = m.end()
            s = ''.join(out) + s[last:]
        # partly hidden phone/card numbers ("98XXXXX210", "4532XXXXXXXX1234"): only a last 4 may stay
        s = re.sub(r'\b(\d{2,6})([Xx*]{2,8})(\d{2,4})\b', lambda m: '9' * len(m.group(1)) + m.group(2) + (m.group(3) if len(m.group(3)) == 4 else '9' * len(m.group(3))), s)
        s = re.sub(r'\b\d{4,6}[Xx]{4,6}\b', lambda m: '9' * 5 + 'X' * (len(m.group(0)) - 5), s)

        # account / card numbers: keep the last 4 of any masked or full number
        s = re.sub(r'\b([Xx*#.]{2,})(\d{4,})\b', lambda m: m.group(1) + m.group(2)[-4:], s)
        # long digit runs (phones, refs, UTRs, ids) -> same-length 9s; also inside alnum tokens
        s = re.sub(r'\d{9,}', lambda m: '9' * len(m.group(0)), s)
        # vehicle numbers (MP09AB1234), long hex auth codes, ids mixing letters and 6+ digits, 7-8 digit
        # ids that are not amounts (SR No., application numbers)
        s = re.sub(r'\b[A-Z]{2}\d{2}[A-Z]{1,3}\d{4}\b', 'XX99XX9999', s)
        s = re.sub(r'\b[0-9a-f]{16,}\b', lambda m: 'x' * len(m.group(0)), s)
        s = re.sub(r'\b(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*\d{6})[A-Z0-9]{10,}\b', lambda m: re.sub(r'\d', '9', m.group(0)), s)
        s = re.sub(r'(?<!Rs)(?<!Rs\.)(?<!INR)(?<!INR )(?<!Rs )(?<!Rs\. )(?<![\d,.])\b\d{7,8}\b(?![.,]\d)', lambda m: '9' * len(m.group(0)), s)
        s = re.sub(r'(?<=[A-Za-z])\d{6,8}\b', lambda m: '9' * len(m.group(0)), s)
        s = re.sub(r'\b[6-9]\d{9}\b', '9999999999', s)

        s = re.sub(r'\x00(\d+)\x00', lambda m: kept[int(m.group(1))], s)
        return s


def parse_export(path):
    text = Path(path).read_text(encoding='utf-8', errors='replace')
    for block in re.split(r'\n-{20,}\n', text):
        tail = block.strip('\n').split('=' * 50)[-1].strip('\n')
        m = HEADER.search(tail)
        if not m or m.group(1) != 'Received from':
            continue
        sender = m.group(2)
        if not DLT.match(sender.upper()):
            continue
        yield sender.upper(), m.group(3), m.group(4).strip()


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    src = sys.argv[1]
    out = Path(sys.argv[2] if len(sys.argv) > 2 else 'eval/data/real/raw_masked.jsonl')
    names_file = Path(sys.argv[3] if len(sys.argv) > 3 else 'eval/data/real/names.txt')
    names = []
    if names_file.exists():
        names = [l.strip() for l in names_file.read_text().splitlines() if l.strip() and not l.startswith('#')]
    masker = Masker(names)
    out.parent.mkdir(parents=True, exist_ok=True)
    n = 0
    seen = set()
    with out.open('w', encoding='utf-8') as f:
        for sender, ts, body in parse_export(src):
            rid = hashlib.sha256(f'{sender}|{ts}|{body}'.encode()).hexdigest()[:12]
            if rid in seen:
                continue
            seen.add(rid)
            f.write(json.dumps({'id': rid, 'sender': sender, 'ts': ts, 'body': masker.mask(body)}, ensure_ascii=False) + '\n')
            n += 1
    listed = sorted({masker.persons[k] for k in masker.persons if masker.name_re and masker.name_re.fullmatch(k.split()[0])})
    # labels only (no names): lets the labeller treat money from these PERSONs as self/family transfers
    (out.parent / 'listed_persons.txt').write_text('\n'.join(listed) + '\n')
    print(f'{n} DLT messages written to {out} ({len(masker.persons)} distinct names masked)')


if __name__ == '__main__':
    main()
