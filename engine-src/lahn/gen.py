# Reference pieces for every ayah (Hafs): one line per ayah, words separated by \x1f, forms by \x1e (C, P, S, A; empty = same as C)
import sys; sys.path.insert(0, "../tw2")
import port, time
from quran_transcript import Aya
t = time.time(); lines = []; bad = 0
for s in range(1, 115):
    for a in range(1, Aya(s, 1).get().num_ayat_in_sura + 1):
        words = Aya(s, a).get().uthmani.split(' ')
        try:
            C, P, S, A = port.pieces(words)
        except Exception as e:
            bad += 1; print('fail', s, a, e); C = P = S = A = None
        if C is None: lines.append(f'{s}:{a}\t'); continue
        lines.append(f'{s}:{a}\t' + '\x1f'.join('\x1e'.join([C[k], P[k] or '', S[k] or '', A[k] or '']).rstrip('\x1e') for k in range(len(words))))
open('tajweed_ref.txt', 'w', encoding='utf-8', newline='\n').write('\n'.join(lines) + '\n')
print(len(lines), 'ayat', bad, 'failed', round(time.time() - t), 's')
