"""Pure-Python mirror of what the app will run (no phonetizer, no Levenshtein lib): per-ayah reference pieces,
the breath split (waqf / ibtida / repeats) and the alignment. Ported 1:1 to Kotlin."""
import sys; sys.path.insert(0, "../tw2")
import imam


def pieces(words):
    """per word: connected form C (inside the whole ayah), pause form P (stopped on it), start form S (started on it),
    alone form A. P / S / A are None when equal to C."""
    n = len(words)
    full = imam.expected(words)
    C = [full.phonemes[a:z] for a, z in full.spans]
    assert ''.join(C) == full.phonemes, 'spans not contiguous'
    P, S, A = [None] * n, [None] * n, [None] * n
    for k in range(n - 1):  # a stop after word k (the last word is already in its pause form in C)
        r = imam.expected(words[max(0, k - 1):k + 1])
        p = r.phonemes[r.spans[-1][0]:r.spans[-1][1]]
        P[k] = None if p == C[k] else p
    for k in range(1, n):  # a start at word k
        r = imam.expected(words[k:k + 2])
        s = r.phonemes[r.spans[0][0]:r.spans[0][1]]
        S[k] = None if s == C[k] else s
    for k in range(n):
        r = imam.expected(words[k:k + 1])
        a = r.phonemes
        A[k] = None if a == (P[k] or C[k]) else a
    return C, P, S, A


def breath(pc, a, b):
    """script and word spans of words[a:b] read in one breath"""
    C, P, S, A = pc
    n = len(C)
    parts = []
    for k in range(a, b):
        start, stop = k == a and a > 0, k == b - 1 and b < n
        if start and stop: parts.append(A[k] or P[k] or C[k])
        elif start: parts.append(S[k] or C[k])
        elif stop: parts.append(P[k] or C[k])
        else: parts.append(C[k])
    spans, o = [], 0
    for p in parts: spans.append((o, o + len(p))); o += len(p)
    return ''.join(parts), spans


def lev(a, b):
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        for j in range(1, len(b) + 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] != b[j - 1]))
        prev = cur
    return prev[-1]


def opcodes(a, b):
    """edit script as (tag, i1, i2, j1, j2), like Levenshtein.opcodes"""
    n, m = len(a), len(b)
    d = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n + 1): d[i][0] = i
    for j in range(m + 1): d[0][j] = j
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            d[i][j] = min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (a[i - 1] != b[j - 1]))
    ops, i, j = [], n, m
    while i > 0 or j > 0:
        if i > 0 and j > 0 and d[i][j] == d[i - 1][j - 1] + (a[i - 1] != b[j - 1]):
            ops.append('equal' if a[i - 1] == b[j - 1] else 'replace'); i -= 1; j -= 1
        elif i > 0 and d[i][j] == d[i - 1][j] + 1:
            ops.append('delete'); i -= 1
        else:
            ops.append('insert'); j -= 1
    ops.reverse()
    out, i, j = [], 0, 0
    for op in ops:
        di, dj = (op != 'insert'), (op != 'delete')
        if out and out[-1][0] == op:
            t, i1, i2, j1, j2 = out[-1]; out[-1] = (t, i1, i2 + di, j1, j2 + dj)
        elif out and {out[-1][0], op} <= {'replace', 'delete', 'insert'} and out[-1][0] != 'equal' and op != 'equal':
            t, i1, i2, j1, j2 = out[-1]; out[-1] = ('replace', i1, i2 + di, j1, j2 + dj)
        else:
            out.append((op, i, i + di, j, j + dj))
        i += di; j += dj
    return out


def recited(pc, heard, back=4, margin=3):
    """→ (script, spans, word index per span) of the passage as read: stops, restarts and repeats"""
    n = len(pc[0])
    cache = {}
    def ref(a, b):
        if (a, b) not in cache: cache[(a, b)] = breath(pc, a, b)
        return cache[(a, b)]
    def cost(phr): return lev(''.join(ref(a, b)[0] for a, b in phr), heard)
    phr = [(0, n)]
    best = cost(phr)
    while True:
        cands = []
        for i, (a, b) in enumerate(phr):
            for k in range(a + 1, b):
                for j in range(max(a + 1, k - back), k + 1):
                    cands.append(phr[:i] + [(a, k), (j, b)] + phr[i + 1:])
        if not cands: break
        c, new = min((cost(x), x) for x in cands)
        if c > best - margin: break
        best, phr = c, new
    ph, spans, index = '', [], []
    for a, b in phr:
        s, sp = ref(a, b)
        spans += [(x + len(ph), y + len(ph)) for x, y in sp]; index += list(range(a, b)); ph += s
    return ph, spans, index


PAUSE = 0.2


def bounds(ref, heard):
    b = [0] * (len(ref) + 1)
    for tag, i1, i2, j1, j2 in opcodes(ref, heard):
        for k in range(i1, i2 + 1):
            b[k] = j1 + (round((k - i1) * (j2 - j1) / (i2 - i1)) if i2 > i1 else 0)
    b[len(ref)] = len(heard)
    return b


def recited_timed(pc, heard, times, back=4, margin=3, near=4):
    """recited(), but a breath may only end at a word that ends where the reciter paused (from the symbol times):
    the same answer for ordinary recitations, much less work on long ayat"""
    n = len(pc[0])
    pauses = [j for j in range(1, len(heard)) if times[j] - times[j - 1] >= PAUSE]
    full, spans = breath(pc, 0, n)
    b = bounds(full, heard)
    ks = sorted({k for k in range(1, n) if any(abs(b[spans[k - 1][1]] - j) <= near for j in pauses)})
    cache = {}
    def ref(a, c):
        if (a, c) not in cache: cache[(a, c)] = breath(pc, a, c)
        return cache[(a, c)]
    def cost(phr): return lev(''.join(ref(a, c)[0] for a, c in phr), heard)
    phr = [(0, n)]
    best = cost(phr)
    while True:
        cands = []
        for i, (a, c) in enumerate(phr):
            for k in ks:
                if not a < k < c: continue
                for j in range(max(a + 1, k - back), k + 1):
                    cands.append(phr[:i] + [(a, k), (j, c)] + phr[i + 1:])
        if not cands: break
        cst, new = min((cost(x), x) for x in cands)
        if cst > best - margin: break
        best, phr = cst, new
    ph, sp, index = '', [], []
    for a, c in phr:
        s, x = ref(a, c)
        sp += [(u + len(ph), v + len(ph)) for u, v in x]; index += list(range(a, c)); ph += s
    return ph, sp, index
