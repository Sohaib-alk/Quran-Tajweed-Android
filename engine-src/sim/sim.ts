/**
 * Offline simulator for the Android recitation pipeline: synthetic phoneme evidence (as the CTC model would decode it)
 * is pushed through the real tracker + checker with the same policy the app uses, and the resulting events are
 * replayed through a model of the app's mistake-highlight state (TilawaRecitationEngine.kt).
 *
 * Run: npx tsx engine-src/sim/sim.ts [scenario-name]
 */
import { readFileSync } from "node:fs";
import { gunzipSync } from "node:zlib";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { createChecker, createTracker, trackerInput, TRACKER_ACQUIRE_MS, loadReferenceIndex } from "../tilawa-core/engine/index.js";
import type { CheckerEvent, EngineEvent, PositionEvent, WordRef } from "../tilawa-core/engine/index.js";
import type { DecodedPhoneme, PhonemeEvidence } from "../tilawa-core/engine/evidence.js";
import { BUNDLED_PHRASES } from "../tilawa-core/tilawa.js";
import { RecitationGuard } from "../recitation-guard.js";

const here = dirname(fileURLToPath(import.meta.url));
const refPath = join(here, "../../android-app/app/src/main/assets/tilawa/ref-v3.bin");
const asset = JSON.parse(gunzipSync(readFileSync(refPath)).toString("utf8"));
export const index = loadReferenceIndex(asset);

const FRAME_MS = 40;
const key = (r: WordRef) => `${r.surah}:${r.ayah}:${r.word}`;
const wi = (s: number, a: number, w: number) => index.words.findIndex((x) => x.surah === s && x.ayah === a && x.word === w);
export const wordText = (s: number, a: number, w: number) => {
  const x = index.words[wi(s, a, w)];
  return index.phonemes.slice(x.start, x.end);
};
export const wordsOf = (s: number, a: number) => index.words.filter((x) => x.surah === s && x.ayah === a).map((x) => x.word);

/** A recitation script: reference words, arbitrary phoneme text, silence, or off-script speech. */
export type Seg =
  | { words: [number, number, number, number?] } // surah, ayah, fromWord, toWord (inclusive; default last)
  | { text: string }
  | { silence: number } // ms
  | { babble: number; seed?: number }; // ms of non-Quran speech (random phonemes)

function babble(ms: number, seed: number): string {
  const toks = [...index.tokens].filter((t) => t !== index.boundary);
  let s = seed >>> 0 || 7;
  let out = "";
  const n = Math.round(ms / 110);
  for (let i = 0; i < n; i++) {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
    out += toks[s % toks.length];
    if (i % 5 === 4 && index.boundary) out += index.boundary;
  }
  return out;
}

export function render(script: Seg[]): DecodedPhoneme[] {
  const out: DecodedPhoneme[] = [];
  let frame = 10;
  const emit = (text: string) => {
    for (const p of text) {
      out.push({ p, start: frame, end: frame + 1, conf: 0.95 });
      frame += 3;
    }
  };
  for (const seg of script) {
    if ("words" in seg) {
      const [s, a, from, to] = seg.words;
      const last = to ?? Math.max(...wordsOf(s, a));
      const st = index.words[wi(s, a, from)].start;
      const en = index.words[wi(s, a, last)].end;
      emit(index.phonemes.slice(st, en));
    } else if ("text" in seg) emit(seg.text);
    else if ("silence" in seg) frame += Math.round(seg.silence / FRAME_MS);
    else emit(babble(seg.babble, seg.seed ?? 11));
  }
  return out;
}

/** Same top-k posterior shape the listener attaches: the decoded token on its frames, blank elsewhere. */
function withPosteriors(e: PhonemeEvidence, startFrame: number, endFrame: number): PhonemeEvidence {
  const ids = [...index.tokens];
  const id = (t: string) => ids.indexOf(t) + 1;
  const k = 5;
  const n = Math.max(0, endFrame - startFrame);
  const rows: [number, number][][] = Array.from({ length: n }, () => [[0, 0.95]]);
  for (const ph of e.phonemes) for (let f = ph.start; f <= ph.end; f++) if (f - startFrame < n && f >= startFrame) rows[f - startFrame] = [[id(ph.p), 0.9], [0, 0.05]];
  const flatIds: number[] = [];
  const flatProbs: number[] = [];
  for (const row of rows) {
    const sorted = [...row].sort((a, b) => b[1] - a[1]);
    for (let t = 1; sorted.length < k; t++) if (!sorted.some(([i]) => i === t)) sorted.push([t, 0]);
    for (const [i, p] of sorted.slice(0, k)) {
      flatIds.push(i);
      flatProbs.push(p);
    }
  }
  return { ...e, posteriors: { k, startFrame, nFrames: n, ids: flatIds, probs: flatProbs } };
}

/** Model of TilawaRecitationEngine.kt's handling of checker events (which marks are visible). */
export interface AppView {
  marks: Map<string, { id: string; cls: string; state: string }>;
  log: string[];
  vibrations: number;
}

export function run(
  script: Seg[],
  passage: { surah: number; fromAyah: number; toAyah: number } | null,
  opts: { verbose?: boolean; endSession?: boolean } = {},
) {
  const phonemes = render(script);
  const tracker = createTracker(index, { mode: passage ? "memorization" : "free", phrases: BUNDLED_PHRASES, acquireMs: TRACKER_ACQUIRE_MS });
  const words = (ay: number) => index.words.filter((w) => w.surah === passage?.surah && w.ayah === ay);
  const checker = createChecker(index, {
    phrases: BUNDLED_PHRASES,
    policy: { countResolved: false, confirm: { after: "next-word" }, minConfidence: 0.3 },
    ...(passage && {
      passage: {
        from: { surah: passage.surah, ayah: passage.fromAyah, word: words(passage.fromAyah)[0].word },
        to: { surah: passage.surah, ayah: passage.toAyah, word: words(passage.toAyah).at(-1)!.word },
      },
    }),
  });
  const events: EngineEvent[] = [];
  // Cells of ~160 ms, like the app's audio chunks, with decodedTo so the grid advances through silence too.
  const lastFrame = (phonemes.at(-1)?.end ?? 0) + 30;
  let p = 0;
  for (let f0 = 0; f0 < lastFrame; f0 += 4) {
    const f1 = f0 + 4;
    const chunk: DecodedPhoneme[] = [];
    while (p < phonemes.length && phonemes[p].start < f1) chunk.push(phonemes[p++]);
    const ev = withPosteriors({ inventory: index.inventoryId, frameMs: FRAME_MS, phonemes: chunk, decodedTo: f1 }, f0, f1);
    const out = tracker.push(trackerInput(ev));
    events.push(...out, ...checker.push(ev, out));
  }
  if (opts.endSession) {
    const out = tracker.end();
    events.push(...out, ...checker.end(out));
  }
  const guard = new RecitationGuard(index.words, { surah: passage?.surah ?? null });
  // Delay of each shown mark: from the moment the tracker first reached the marked word to the moment it is shown.
  const reached = new Map<string, number>();
  const delays: string[] = [];
  const guarded = events.flatMap((e) => {
    if (e.type === "position" && (e as PositionEvent).state === "locked") {
      const w = (e as PositionEvent).observed[0]?.word ?? (e as PositionEvent).expected;
      if (w && !reached.has(key(w))) reached.set(key(w), e.timeMs);
    }
    const out = guard.push(e);
    for (const o of out) if (o.type === "checker" && (o as CheckerEvent).state === "confirmed") {
      const c = o as CheckerEvent;
      const loc = key((c.location as unknown as { from?: WordRef }).from ?? c.location);
      const t0 = reached.get(loc);
      delays.push(`${loc} ${c.errorClass} shown +${t0 === undefined ? "?" : ((e.timeMs - t0) / 1000).toFixed(2)}s`);
    }
    return out;
  });
  if (delays.length) console.log("  delays:", delays.join("; "));
  return { events, view: appView(events, opts.verbose), guarded: appView(guarded, opts.verbose) };
}

export function appView(events: EngineEvent[], verbose = false): AppView {
  const marks = new Map<string, { id: string; cls: string; state: string }>();
  const byId = new Map<string, string>();
  const log: string[] = [];
  let vibrations = 0;
  let lastPos = "";
  for (const e of events) {
    if (e.type === "position") {
      const pe = e as PositionEvent;
      const w = pe.observed[0]?.word ?? (pe.state === "locked" ? pe.expected : null);
      const s = `${pe.state}${w ? " " + key(w) : ""}${pe.hold ? " HOLD" : ""}`;
      if (s !== lastPos) {
        if (verbose) log.push(`  ${(pe.timeMs / 1000).toFixed(2)}s pos ${s}`);
        lastPos = s;
      }
    } else if (e.type === "checker") {
      const c = e as CheckerEvent;
      const loc = (c.location as unknown as { from?: WordRef }).from ?? c.location;
      log.push(`  ${(c.timeMs / 1000).toFixed(2)}s chk ${c.state.padEnd(9)} ${c.errorClass.padEnd(15)} ${key(loc)} conf=${c.confidence.toFixed(2)} ${c.expected ?? ""}→${c.observed ?? ""}`);
      if (c.state === "resolved") {
        const k = byId.get(c.id);
        if (k) marks.delete(k);
      } else {
        if (c.state === "uncertain" && !byId.has(c.id) && c.confidence < 0.28) continue;
        if (!byId.has(c.id)) vibrations++;
        byId.set(c.id, key(loc));
        marks.set(key(loc), { id: c.id, cls: c.errorClass, state: c.state });
      }
    }
  }
  return { marks, log, vibrations };
}

// ---------------------------------------------------------------------------------------------------------------
const all = (s: number, a: number): Seg => ({ words: [s, a, 1] });
const scenarios: Record<string, { passage: { surah: number; fromAyah: number; toAyah: number } | null; script: Seg[]; want: string }> = {
  clean: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, all(2, 4), { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  // وبالآخرة هم يؤمنون  (instead of يوقنون)
  yuminun: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, { words: [2, 4, 1, 11] }, { text: wordText(2, 4, 2) }, { silence: 1200 }, all(2, 5)],
    want: "red on 2:4:10, no jump back to 2:4:2",
  },
  // إن الذين أشركوا  (instead of كفروا), then continue the ayah and the next one
  ashraku: {
    passage: { surah: 2, fromAyah: 5, toAyah: 10 },
    script: [all(2, 5), { silence: 800 }, { words: [2, 6, 1, 2] }, { text: wordText(6, 148, 3) }, { words: [2, 6, 4] }, { silence: 800 }, all(2, 7)],
    want: "red on 2:6:3 that stays",
  },
  // wrong word then re-read correctly → mark must go away
  selfcorrect: {
    passage: { surah: 2, fromAyah: 5, toAyah: 10 },
    script: [all(2, 5), { silence: 800 }, { words: [2, 6, 1, 2] }, { text: wordText(6, 148, 3) }, { silence: 600 }, { words: [2, 6, 1] }, { silence: 800 }, all(2, 7)],
    want: "no marks at the end",
  },
  // stop mid-ayah, talk to someone, come back and continue
  talk: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, { words: [2, 4, 1, 6] }, { silence: 1500 }, { babble: 6000, seed: 3 }, { silence: 2000 }, { words: [2, 4, 7] }, { silence: 800 }, all(2, 5)],
    want: "no marks, no jumps",
  },
  // wrong word confirmed (read on 3 words), then back to the ayah start and read it right → mark cleared
  correctLater: {
    passage: { surah: 2, fromAyah: 5, toAyah: 10 },
    script: [all(2, 5), { silence: 800 }, { words: [2, 6, 1, 2] }, { text: wordText(6, 148, 3) }, { words: [2, 6, 4, 6] }, { silence: 700 }, all(2, 6), { silence: 800 }, all(2, 7)],
    want: "red shown, then cleared after re-reading",
  },
  // repeat the last few words mid-ayah (common when memorising)
  repeatMid: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 3), { silence: 800 }, { words: [2, 4, 1, 9] }, { silence: 600 }, { words: [2, 4, 6] }, { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  // restart the ayah from its start
  restartAyah: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 3), { silence: 800 }, { words: [2, 4, 1, 7] }, { silence: 900 }, all(2, 4), { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  // skip one word (إليك)
  omitWord: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 3), { silence: 800 }, { words: [2, 4, 1, 4] }, { words: [2, 4, 6] }, { silence: 800 }, all(2, 5)],
    want: "omitted 2:4:5",
  },
  // skip a whole ayah
  skipAyah: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, all(2, 5), { silence: 800 }, all(2, 6)],
    want: "skip of 2:4",
  },
  // long silence mid-ayah
  silenceMid: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 3), { silence: 800 }, { words: [2, 4, 1, 6] }, { silence: 9000 }, { words: [2, 4, 7] }, { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  // talking in Arabic that the model hears as Quran-like text from elsewhere (words of 18:10 and 3:8)
  talkQuranLike: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 3), { silence: 800 }, { words: [2, 4, 1, 6] }, { silence: 1500 }, { words: [18, 10, 3, 6] }, { silence: 700 }, { words: [3, 8, 1, 4] }, { silence: 2500 }, { words: [2, 4, 7] }, { silence: 800 }, all(2, 5)],
    want: "no marks, no jumps",
  },
  // another surah, substitution in the middle (al-Mulk 67:2 الموت → الحياة order swapped words)
  mulkSwap: {
    passage: { surah: 67, fromAyah: 1, toAyah: 5 },
    script: [all(67, 1), { silence: 800 }, { words: [67, 2, 1, 2] }, { text: wordText(67, 2, 5) }, { text: wordText(67, 2, 4) }, { words: [67, 2, 5] }, { silence: 800 }, all(67, 3)],
    want: "red on 67:2:3",
  },
  mulkClean: {
    passage: { surah: 67, fromAyah: 1, toAyah: 5 },
    script: [all(67, 1), { silence: 800 }, all(67, 2), { silence: 800 }, all(67, 3), { silence: 800 }, all(67, 4)],
    want: "no marks",
  },
  freeClean: {
    passage: null,
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, all(2, 4), { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  freeYuminun: {
    passage: null,
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, { words: [2, 4, 1, 11] }, { text: wordText(2, 4, 2) }, { silence: 1200 }, all(2, 5), { silence: 800 }, all(2, 6)],
    want: "red on 2:4:12",
  },
  freeTalk: {
    passage: null,
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 800 }, { words: [2, 4, 1, 6] }, { silence: 1500 }, { babble: 6000, seed: 9 }, { silence: 2000 }, { words: [2, 4, 7] }, { silence: 800 }, all(2, 5)],
    want: "no marks",
  },
  // talk at the end of an ayah
  talkEnd: {
    passage: { surah: 2, fromAyah: 1, toAyah: 10 },
    script: [all(2, 2), { silence: 800 }, all(2, 3), { silence: 1500 }, { babble: 8000, seed: 5 }, { silence: 2000 }, all(2, 4), { silence: 800 }, all(2, 5)],
    want: "no marks, no jumps",
  },
};

const isMain = process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1];
if (isMain) {
  const pick = process.argv[2];
  const verbose = process.argv.includes("-v");
  for (const [name, sc] of Object.entries(scenarios)) {
    if (pick && pick !== "-v" && name !== pick) continue;
    const { view, guarded } = run(sc.script, sc.passage, { verbose });
    console.log(`\n=== ${name}  (want: ${sc.want})`);
    if (verbose) for (const l of guarded.log) console.log(l);
    const fmt = (v: AppView) => `${[...v.marks].map(([k, m]) => `${k}=${m.cls}/${m.state}`).join(", ") || "none"}   vibrations=${v.vibrations}`;
    console.log(`  engine : ${fmt(view)}`);
    console.log(`  guarded: ${fmt(guarded)}`);
  }
}
