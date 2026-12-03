"""Evaluate HisnLabs tajweed-v2 for clear mistakes (لحن جلي) only."""
import sys, os, json, glob, time
import numpy as np, soundfile as sf, soxr, onnxruntime as ort
HERE = os.path.dirname(os.path.abspath(__file__))
TW2 = os.path.join(HERE, '..', 'tw2')
sys.path.insert(0, TW2); sys.path.insert(0, os.path.join(HERE, '..', 'fwdl'))
from feature_extractor import FeatureExtractor
import imam
from quran_transcript import Aya

META = json.load(open(os.path.join(TW2, 'config.json'), encoding='utf-8'))
SESS = ort.InferenceSession(os.path.join(TW2, os.environ.get('LAHN_MODEL', 'onnx/model-int8.onnx')), providers=['CPUExecutionProvider'])
FE = FeatureExtractor(feature_size=80)
LEAD = int(16000 * 0.4)


def load(path):
    x, sr = sf.read(path, dtype='float32', always_2d=True)
    x = x.mean(1)
    return soxr.resample(x, sr, 16000) if sr != 16000 else x


def hear(audio):
    audio = np.concatenate([np.zeros(LEAD, np.float32), audio.astype(np.float32), np.zeros(LEAD, np.float32)])
    mel = FE(audio, padding=0)
    mel = mel[:, : min(3000, mel.shape[1] // 2 * 2)]
    lp = SESS.run(None, {'mel': mel[None].astype(np.float32), 'riwaya': np.array([0], np.int64)})[0][0]
    ids, step = lp.argmax(-1), len(audio) / 16000 / lp.shape[0]
    out, probs, times, prev = [], [], [], 0
    for t, i in enumerate(ids):
        if i != prev and i != 0:
            out.append(META['phonemes'][i - 1]); probs.append(float(np.exp(lp[t, i]))); times.append((t + 0.5) * step - LEAD / 16000)
        prev = i
    last = [t for t, i in enumerate(ids) if i != 0]
    times.append(((last[-1] + 1) * step - LEAD / 16000) if last else 0.0)
    return ''.join(out), probs, times


def check(audio, surah, ayah, jali_prob=0.7):
    words = Aya(surah, ayah).get().uthmani.split(' ')
    heard, probs, times = hear(audio)
    ref = imam.recited(words, heard)
    res = imam.listen(ref, heard, heard_probs=probs, min_prob=0.3, min_prob_jali=jali_prob, langs=('ar',), heard_times=times)
    jali = [(w['word'], n['rule'], n['msg']['ar']) for w in res for n in w['notes'] if n['severity'] == 'jali']
    return heard, ref, jali


if __name__ == '__main__':
    files = sys.argv[1:] or sorted(glob.glob(os.path.join(HERE, '..', 'audio', '*.mp3')))
    for f in files:
        name = os.path.basename(f)
        s, a = int(name[-10:-7]), int(name[-7:-4])
        x = load(f)
        t = time.time()
        heard, ref, jali = check(x, s, a)
        print(f"{name}: {len(x)/16000:.1f}s in {time.time()-t:.2f}s, ref={len(ref.phonemes)} heard={len(heard)} jali={len(jali)}")
        for j in jali: print('   ', *j)
