import sys; sys.path.insert(0, "../tw2"); sys.path.insert(0, "../fwdl")
import pickle, random, json, numpy as np
import jali, port
from run import load
from feature_extractor import FeatureExtractor
from quran_transcript import Aya
random.seed(7)
H = pickle.load(open('heard2.pkl', 'rb'))
refs = {}
for line in open('tajweed_ref.txt', encoding='utf-8'):
    k, body = line.rstrip('\n').split('\t'); refs[k] = body
cases = []
keys = sorted(H)
for key in keys[::3] + ['Alafasy_64kbps_002014.mp3', 'Alafasy_64kbps_018010.mp3', 'Alafasy_64kbps_002007.mp3']:
    s, a, (heard, probs, times) = H[key]
    words = Aya(s, a).get().uthmani.split(' ')
    pc = port.pieces(words)
    ph, spans, idx = port.recited_timed(pc, heard, times)
    i = random.choice([i for i in range(4, len(ph) - 4) if ph[i] in 'َُِ' and ph[i-1] != ph[i] and ph[i+1] != ph[i]])
    mod = ph[:i] + ('ُ' if ph[i] != 'ُ' else 'َ') + ph[i + 1:]
    cases.append(dict(key=f'{s}:{a}', line=refs[f'{s}:{a}'], heard=heard, probs=probs, times=times, ph=ph, spans=spans, index=idx,
                      mistakes=[list(m) for m in jali.mistakes(ph, spans, heard, probs, 0.9, opcodes=port.opcodes)],
                      mod=mod, mod_mistakes=[list(m) for m in jali.mistakes(mod, spans, heard, probs, 0.9, opcodes=port.opcodes)]))
x = load('../audio/Husary_64kbps_112001.mp3')
mel = FeatureExtractor(feature_size=80)(np.concatenate([np.zeros(6400, np.float32), x, np.zeros(6400, np.float32)]), padding=0)
json.dump(dict(cases=cases, pcm=[float(v) for v in x], mel_shape=list(mel.shape), mel_sum=float(mel.sum()),
               mel_head=[float(v) for v in mel[:, :5].ravel()], mel_cols=[float(v) for v in mel[:, 100]]),
          open('fixtures.json', 'w', encoding='utf-8'), ensure_ascii=False)
print(len(cases), mel.shape)
