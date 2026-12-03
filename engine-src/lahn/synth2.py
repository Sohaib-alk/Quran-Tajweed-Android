# same as synth.py, with the app pipeline (port.py) instead of imam + Levenshtein
import sys; sys.path.insert(0, "../tw2")
import pickle, random, time
import jali, port
from quran_transcript import Aya
random.seed(1)
import os; H = pickle.load(open(os.environ.get('LAHN_CACHE', 'heard2.pkl'), 'rb'))
VOW = 'َُِ'
NEAR = {'ق': 'ك', 'ك': 'ق', 'س': 'ص', 'ص': 'س', 'ذ': 'ز', 'ز': 'ذ', 'ت': 'ط', 'ط': 'ت', 'ح': 'ه', 'ه': 'ح', 'ع': 'ء', 'ء': 'ع',
        'د': 'ض', 'ض': 'د', 'ث': 'س', 'ظ': 'ذ', 'غ': 'خ', 'خ': 'غ', 'ر': 'ل', 'ل': 'ر', 'ب': 'م', 'ف': 'ث', 'ج': 'ش', 'ش': 'ج'}
PC = {}
t0 = time.time()
for thr in (0.7, 0.85, 0.95):
    clean_fp = trials = hit = other = 0; fps = []
    for key, (s, a, (heard, probs, times)) in sorted(H.items()):
        if (s, a) not in PC: PC[(s, a)] = port.pieces(Aya(s, a).get().uthmani.split(' '))
        ph, spans, idx = port.recited_timed(PC[(s, a)], heard, times)
        m = jali.mistakes(ph, spans, heard, probs, thr, opcodes=port.opcodes)
        clean_fp += len({w for w, *_ in m}); fps += [(key, *x) for x in m]
        for kind in ('vowel', 'letter'):
            for _ in range(4):
                cand = [i for i in range(4, len(ph) - 4) if (ph[i] in VOW if kind == 'vowel' else ph[i] in NEAR) and ph[i - 1] != ph[i] and ph[i + 1] != ph[i]]
                if not cand: continue
                i = random.choice(cand)
                new = random.choice([v for v in VOW if v != ph[i]]) if kind == 'vowel' else NEAR[ph[i]]
                mod = ph[:i] + new + ph[i + 1:]
                w = next(k for k, (x, z) in enumerate(spans) if x <= i < z)
                ws = {k for k, *_ in jali.mistakes(mod, spans, heard, probs, thr, opcodes=port.opcodes)}
                trials += 1; hit += w in ws; other += len(ws - {w})
    print(f'thr={thr}: false flags on {len(H)} correct clips={clean_fp}; synthetic detected {hit}/{trials} ({hit/trials:.0%}), extra {other}')
    if thr == 0.85:
        for f in fps: print('   FP', f)
print('time', time.time() - t0)
