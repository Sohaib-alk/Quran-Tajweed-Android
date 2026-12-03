"""Clear mistakes (لحن جلي) only: another letter, another vowel, a dropped or added sound, a skipped word.
Tajweed (madd length, ghunnah, ikhfa, idgham, qalqalah, shadda) is never judged."""
import Levenshtein

LONG = set('اۥۦ')
HARAKAT = set('َُِ')
NASAL = set('نمں۾')
MERGE = set('يرملون')  # idgham letters: a nun heard where it merges (or the reverse) is tajweed, not a clear mistake
SOFT = LONG | {'ڇ', 'ں', '۾', 'ـ', '۪', 'ٲ', 'ۜ', 'ؙ'}  # length / ghunnah / qalqalah / imala / tas-hil marks
ONSET = 3


def core(s):
    out = []
    for c in s:
        if out and out[-1] == c: continue
        out.append(c)
    return ''.join(c for c in out if c not in SOFT)


def mistakes(ref_ph, spans, heard, probs, min_prob=0.7, opcodes=Levenshtein.opcodes):
    """ref_ph: expected script; spans: per word [s, e); heard + per-symbol probs.
    → list of (word index, kind, expected, heard)"""
    out = []
    word_at = lambda i: next((k for k, (a, z) in enumerate(spans) if a <= i < z), len(spans) - 1)
    def unsure(j1, j2):
        seg = probs[max(0, j1 - 1):min(len(probs), j2 + 1)]
        return bool(seg) and min(seg) < min_prob
    ops = opcodes(ref_ph, heard)
    bound = [0] * (len(ref_ph) + 1)
    for tag, i1, i2, j1, j2 in ops:
        for k in range(i1, i2 + 1):
            bound[k] = j1 + (round((k - i1) * (j2 - j1) / (i2 - i1)) if i2 > i1 else 0)
    bound[len(ref_ph)] = len(heard)
    skipped = set()
    for k, (a, z) in enumerate(spans):
        if 0 < k < len(spans) - 1 and z > a and bound[z] - bound[a] <= max(0, (z - a) // 4):
            skipped.add(k); out.append((k, 'word', ref_ph[a:z], ''))
    for tag, i1, i2, j1, j2 in ops:
        if tag == 'equal' or i1 < ONSET: continue
        exp, got = ref_ph[i1:i2], heard[j1:j2]
        w = word_at(min(i1, len(ref_ph) - 1))
        if w in skipped: continue
        e, g = core(exp), core(got)
        if e == g: continue
        if set(e + g) <= NASAL | MERGE and (set(e) <= NASAL or set(g) <= NASAL): continue  # idgham / ikhfa / iqlab
        if tag == 'insert' and (i1 == 0 or i1 == len(ref_ph)): continue
        # a stop on this word (waqf): its last vowel, tanween or ta marbuta change; that is how a stop is read
        we = spans[w][1]
        if i2 >= we - 2 and i1 < we and set(e) <= HARAKAT | {'ن', 'ت'} and set(g) <= LONG | {'ه'}: continue
        # a word or a few sounds said again (a repeat to restart or correct): the tracker follows repeats
        if tag == 'insert' and len(g) >= 3 and g in core(ref_ph): continue
        if tag == 'delete':
            if i2 >= len(ref_ph) - 1 or j1 >= len(heard): continue  # the recording stops early: the tracker judges a missing end
            if len(e) <= 1 and set(e) <= HARAKAT: continue
            if unsure(j1 - 1, j1 + 1): continue
            out.append((w, 'dropped', exp, ''))
            continue
        if unsure(j1, j2): continue
        if tag == 'insert':
            if not g or (len(g) == 1 and g in HARAKAT): continue
            out.append((w, 'added', '', got))
        elif len(e) == len(g) == 1 and e in HARAKAT and g in HARAKAT:
            out.append((w, 'vowel', exp, got))
        else:
            out.append((w, 'letter', exp, got))
    return out
