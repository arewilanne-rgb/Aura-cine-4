#!/usr/bin/env node
/**
 * bench-neural-4stem.mjs
 *
 * Dedicated WebView JS benchmark & verification suite for Pillar 1 (L10_neural4Stem):
 * On-Device Real-Time AI 4-Stem Separation (AuraStemNet-v1 INT8).
 *
 * Verifies:
 *   1. All 4 Stems separation accuracy (Pure Voice, Pure SFX, Pure Orchestra/Music, Pure Ambience/Rain)
 *   2. Battle scene (Voice + Explosions/SFX): Voice protected, zero collapse, zero music bleed
 *   3. Level invariance (-30 dBFS vs -10 dBFS) & black-silence floor gating (< -54 dBFS)
 *   4. 4-Stem clean DSP routing (Voice micro-ER, SFX XTC/lateral ER, Music width/grain/bloom, Ambience FDN/Dome)
 *   5. 1 kHz pure sine transparency (THD <= 0.15%)
 *   6. Strict 0.00e+0 bit-identity isolation on frozen reference modes `v66` and `current`
 */

import fs from "node:fs";
import path from "node:path";

const ASSERT = process.argv.includes("--assert");
const FORCE_HERITAGE = process.argv.includes("--heritage");
const ROOT = process.cwd();
const FS = 48000;
const BLK = 128;

function loadWorkletClass() {
  const src = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/03-worklet-immersion.js"), "utf8");
  const trimmed = src.replace(/`;\s*$/, "");
  let Cls = null;
  class MockAudioWorkletProcessor {
    constructor() {
      this.port = { onmessage: null, postMessage() {} };
    }
  }
  const loader = new Function("sampleRate", "AudioWorkletProcessor", "registerProcessor", trimmed);
  loader(FS, MockAudioWorkletProcessor, (_name, c) => {
    Cls = c;
  });
  if (!Cls) throw new Error("Failed to extract TraverseeImmersionWorklet");
  return Cls;
}

const WorkletClass = loadWorkletClass();

function mkRng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6D2B79F5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 2147483648 - 1;
  };
}

function genVoice(N, gain = 0.16) {
  const L = new Float32Array(N), R = new Float32Array(N), rng = mkRng(101);
  let ph = 0, f1 = 0, f2 = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const syll = 0.5 + 0.5 * Math.sin(2 * Math.PI * 4.2 * t);
    const env = syll > 0.25 ? (syll - 0.25) / 0.75 : 0;
    const f0 = 148 + 18 * Math.sin(2 * Math.PI * 2.1 * t);
    ph += (2 * Math.PI * f0) / FS;
    let src = 0;
    for (let h = 1; h <= 12; h++) {
      const fh = h * f0;
      const g1 = Math.exp(-0.5 * ((fh - 580) / 140) ** 2);
      const g2 = 0.75 * Math.exp(-0.5 * ((fh - 1820) / 280) ** 2);
      const g3 = 0.35 * Math.exp(-0.5 * ((fh - 2750) / 360) ** 2);
      src += (0.25 / h + g1 + g2 + g3) * Math.sin(h * ph);
    }
    const n = rng() * 0.04;
    f1 += 0.18 * (src - f1);
    f2 += 0.35 * (n - f2);
    const v = gain * 0.22 * env * (f1 + 0.25 * (n - f2));
    L[i] = v;
    R[i] = v;
  }
  return { L, R };
}

function genSfx(N, gain = 0.25) {
  const L = new Float32Array(N), R = new Float32Array(N), rng = mkRng(202);
  const period = Math.round(FS * 0.22);
  let age = 0, side = 1, lp = 0;
  for (let i = 0; i < N; i++) {
    if (i % period === 0) { age = 0; side = -side; }
    const dt = age / FS;
    const eFast = Math.exp(-dt / 0.018), eSub = Math.exp(-dt / 0.045);
    const n = rng();
    lp += 0.22 * (n - lp);
    const crack = (n - lp) * eFast * 1.15;
    const punch = Math.sin(2 * Math.PI * (68 + 45 * Math.exp(-dt / 0.012)) * dt) * eSub * 0.85;
    L[i] = gain * (0.5 * punch + crack * (side > 0 ? 1.0 : 0.12));
    R[i] = gain * (0.5 * punch + crack * (side < 0 ? 1.0 : 0.12));
    age++;
  }
  return { L, R };
}

function genMusic(N, gain = 0.16) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const fL = [130.81, 196.0, 261.63, 329.63, 392.0, 523.25, 659.25, 783.99, 1046.5, 1318.5];
  const fR = [130.81, 196.4, 262.1, 330.3, 392.8, 524.2, 660.5, 785.5, 1048.5, 1321.0];
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const swell = 0.72 + 0.28 * Math.sin(2 * Math.PI * 0.35 * t);
    let sL = 0, sR = 0;
    for (let k = 0; k < fL.length; k++) {
      const w = 1 / (1 + 0.25 * k);
      sL += w * Math.sin(2 * Math.PI * fL[k] * t + 0.3 * k);
      sR += w * Math.sin(2 * Math.PI * fR[k] * t + 1.4 * k);
    }
    L[i] = gain * 0.26 * swell * sL;
    R[i] = gain * 0.26 * swell * sR;
  }
  return { L, R };
}

function genAmbience(N, gain = 0.14) {
  const L = new Float32Array(N), R = new Float32Array(N), rL = mkRng(303), rR = mkRng(404);
  let lpL = 0, lpR = 0, hpL = 0, hpR = 0;
  for (let i = 0; i < N; i++) {
    lpL += 0.38 * (rL() - lpL);
    lpR += 0.38 * (rR() - lpR);
    hpL += 0.05 * (lpL - hpL);
    hpR += 0.05 * (lpR - hpR);
    L[i] = gain * (lpL - hpL);
    R[i] = gain * (lpR - hpR);
  }
  return { L, R };
}

function runWorklet(sig, opts = {}) {
  const mode = opts.mode ?? "next";
  const wantHeritage = FORCE_HERITAGE || !!opts.heritage;
  const w = new WorkletClass({ processorOptions: { heritage: wantHeritage, streamAdapt: !!opts.streamAdapt } });
  if (w.port.onmessage) {
    w.port.onmessage({
      data: {
        cal: { mode },
        abMatch: opts.abMatch ?? false,
        neuralBassDepth: opts.neuralBassDepth ?? 1.0,
        neuralVoiceRemix: opts.neuralVoiceRemix ?? 1.0,
        neuralBypass: !!opts.neuralBypass,
      },
    });
  }
  const N = sig.L.length;
  const outL = new Float32Array(N), outR = new Float32Array(N);
  const inL = new Float32Array(BLK), inR = new Float32Array(BLK);
  const oL = new Float32Array(BLK), oR = new Float32Array(BLK);
  const params = {
    immersion: [opts.immersion ?? 0.80],
    voice: [opts.voice ?? 0.65],
    bloom: [opts.bloom ?? 0.70],
    reflections: [opts.reflections ?? 0.22],
    subBody: [opts.subBody ?? 0.24],
    speakerMode: [opts.speakerMode ?? 1],
    dolby20: [opts.dolby20 ?? 0],
    volNorm: [opts.volNorm ?? 0.60],
    lookMode: [opts.lookMode ?? 0],
  };

  let sV = 0, sX = 0, sM = 0, sA = 0, dlgSum = 0, cnt = 0, actCnt = 0;
  let aV = 0, aX = 0, aM = 0, aA = 0;
  let simX = 0, simD = 0, simMaxX = 0, simMaxD = 0;
  let v2BassCleanMax = 0, v2LowOverlapMax = 0, v2VoiceMaskMax = 0;
  const startBlk = Math.floor((N / BLK) / 3);
  for (let pos = 0, b = 0; pos + BLK <= N; pos += BLK, b++) {
    inL.set(sig.L.subarray(pos, pos + BLK));
    inR.set(sig.R.subarray(pos, pos + BLK));
    w.process([[inL, inR]], [[oL, oR]], params);
    outL.set(oL, pos);
    outR.set(oR, pos);
    if (b >= startBlk) {
      sV += w.stemVoice;
      sX += w.stemSfx;
      sM += w.stemMusic;
      sA += w.stemAmb;
      const sx = w.nsSfxSimult || 0;
      const sd = w.nsAmbDomeSimult || 0;
      simX += sx;
      simD += sd;
      if (sx > simMaxX) simMaxX = sx;
      if (sd > simMaxD) simMaxD = sd;
      if (!Number.isFinite(w.nsBassClean) || !Number.isFinite(w.nsLowOverlap) || !Number.isFinite(w.nsVoiceMasking)) {
        throw new Error(`Mesure neurale v2 absente au bloc ${b}`);
      }
      if (w.nsBassClean > v2BassCleanMax) v2BassCleanMax = w.nsBassClean;
      if (w.nsLowOverlap > v2LowOverlapMax) v2LowOverlapMax = w.nsLowOverlap;
      if (w.nsVoiceMasking > v2VoiceMaskMax) v2VoiceMaskMax = w.nsVoiceMasking;
      dlgSum += w.dlgConf;
      cnt++;
      if (w.stemVoice + w.stemSfx + w.stemMusic + w.stemAmb > 0.25) {
        aV += w.stemVoice;
        aX += w.stemSfx;
        aM += w.stemMusic;
        aA += w.stemAmb;
        actCnt++;
      }
    }
  }
  const inv = 1 / Math.max(1, cnt);
  const aInv = 1 / Math.max(1, actCnt);
  return {
    outL,
    outR,
    stems: { voice: sV * inv, sfx: sX * inv, music: sM * inv, amb: sA * inv },
    activeStems: { voice: aV * aInv, sfx: aX * aInv, music: aM * aInv, amb: aA * aInv },
    simult: { sfxAvg: simX * inv, domeAvg: simD * inv, sfxMax: simMaxX, domeMax: simMaxD },
    v2: { bassCleanMax: v2BassCleanMax, lowOverlapMax: v2LowOverlapMax, voiceMaskMax: v2VoiceMaskMax },
    avgDlg: dlgSum * inv,
    worklet: w,
  };
}

function sideRms(L, R, start) {
  let acc = 0;
  for (let i = start; i < L.length; i++) {
    const s = 0.5 * (L[i] - R[i]);
    acc += s * s;
  }
  return Math.sqrt(acc / Math.max(1, L.length - start));
}

function compute1kHzThd(L, start) {
  const len = L.length - start;
  let fRe = 0, fIm = 0;
  const hRe = new Float64Array(6), hIm = new Float64Array(6);
  for (let i = 0; i < len; i++) {
    const x = L[start + i];
    const w = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / len);
    const xw = x * w;
    for (let h = 1; h <= 5; h++) {
      const ang = (2 * Math.PI * 1000 * h * i) / FS;
      const c = Math.cos(ang), s = Math.sin(ang);
      if (h === 1) { fRe += xw * c; fIm += xw * s; }
      else { hRe[h] += xw * c; hIm[h] += xw * s; }
    }
  }
  const fundP = fRe * fRe + fIm * fIm + 1e-24;
  let harmP = 0;
  for (let h = 2; h <= 5; h++) harmP += hRe[h] * hRe[h] + hIm[h] * hIm[h];
  return 100 * Math.sqrt(harmP / fundP);
}

console.log(`=== AURA CINE WEBVIEW — L10 NEURAL 4-STEM SEPARATION BENCHMARK (${FORCE_HERITAGE ? "HERITAGE" : "STANDARD"}) ===`);
const failures = [];
let totalChecks = 0;
function check(name, cond, detail) {
  totalChecks++;
  console.log(`  [${cond ? "PASS" : "FAIL"}] ${name} — ${detail}`);
  if (!cond) failures.push(`${name}: ${detail}`);
}

const N = Math.round(FS * 1.4);
const start = Math.round(FS * 0.45);
const sigVoice = genVoice(N);
const sigSfx = genSfx(N);
const sigMusic = genMusic(N);
const sigAmb = genAmbience(N);
const sigBattle = {
  L: Float32Array.from(sigVoice.L, (v, i) => Math.max(-0.95, Math.min(0.95, v + sigSfx.L[i]))),
  R: Float32Array.from(sigVoice.R, (v, i) => Math.max(-0.95, Math.min(0.95, v + sigSfx.R[i]))),
};

const rVoice = runWorklet(sigVoice, { mode: "next" });
const rSfx = runWorklet(sigSfx, { mode: "next" });
const rMusic = runWorklet(sigMusic, { mode: "next" });
const rAmb = runWorklet(sigAmb, { mode: "next" });
const rBattle = runWorklet(sigBattle, { mode: "next" });

check(
  "1. Pure Voice classification (active frames)",
  rVoice.activeStems.voice > 0.70 && rVoice.activeStems.voice > rVoice.activeStems.music && rVoice.activeStems.voice > rVoice.activeStems.sfx,
  `V=${rVoice.activeStems.voice.toFixed(3)} SFX=${rVoice.activeStems.sfx.toFixed(3)} M=${rVoice.activeStems.music.toFixed(3)} A=${rVoice.activeStems.amb.toFixed(3)}`,
);
check(
  "2. Pure SFX classification (active frames)",
  rSfx.activeStems.sfx > 0.60 && rSfx.activeStems.sfx > rSfx.activeStems.voice && rSfx.activeStems.sfx > rSfx.activeStems.music,
  `V=${rSfx.activeStems.voice.toFixed(3)} SFX=${rSfx.activeStems.sfx.toFixed(3)} M=${rSfx.activeStems.music.toFixed(3)} A=${rSfx.activeStems.amb.toFixed(3)}`,
);
check(
  "3. Pure Orchestra/Music classification",
  rMusic.activeStems.music > 0.65 && rMusic.activeStems.music > rMusic.activeStems.voice && rMusic.activeStems.music > rMusic.activeStems.sfx,
  `V=${rMusic.activeStems.voice.toFixed(3)} SFX=${rMusic.activeStems.sfx.toFixed(3)} M=${rMusic.activeStems.music.toFixed(3)} A=${rMusic.activeStems.amb.toFixed(3)}`,
);
check(
  "4. Pure Ambience/Rain classification",
  rAmb.activeStems.amb > 0.75 && rAmb.activeStems.amb > rAmb.activeStems.voice && rAmb.activeStems.amb > rAmb.activeStems.music,
  `V=${rAmb.activeStems.voice.toFixed(3)} SFX=${rAmb.activeStems.sfx.toFixed(3)} M=${rAmb.activeStems.music.toFixed(3)} A=${rAmb.activeStems.amb.toFixed(3)}`,
);
check(
  "5. Battle (Voice + SFX) dialogue protection",
  rBattle.avgDlg > 0.40 && (rBattle.activeStems.voice + rBattle.activeStems.sfx) > 0.60,
  `avgDlg=${rBattle.avgDlg.toFixed(3)} V=${rBattle.activeStems.voice.toFixed(3)} SFX=${rBattle.activeStems.sfx.toFixed(3)}`,
);

// 6. Level invariance (true -30 dBFS RMS vs -10 dBFS RMS) & silence floor
const baseV = genVoice(N, 1.0);
let sq = 0;
for (let i = 0; i < N; i++) sq += baseV.L[i] * baseV.L[i];
const baseRms = Math.sqrt(sq / N);
const scaleSig = (s, g) => ({ L: Float32Array.from(s.L, v => v * g), R: Float32Array.from(s.R, v => v * g) });
const rVoiceQuiet = runWorklet(scaleSig(baseV, 0.0316227766 / baseRms), { mode: "next" });
const rVoiceLoud = runWorklet(scaleSig(baseV, 0.316227766 / baseRms), { mode: "next" });
const lvlDelta = Math.max(
  Math.abs(rVoiceQuiet.activeStems.voice - rVoiceLoud.activeStems.voice),
  Math.abs(rVoiceQuiet.activeStems.sfx - rVoiceLoud.activeStems.sfx),
  Math.abs(rVoiceQuiet.activeStems.music - rVoiceLoud.activeStems.music),
  Math.abs(rVoiceQuiet.activeStems.amb - rVoiceLoud.activeStems.amb),
);
check(
  "6. Level invariance (-30 dBFS vs -10 dBFS)",
  lvlDelta < 0.05,
  `quietV=${rVoiceQuiet.activeStems.voice.toFixed(3)} loudV=${rVoiceLoud.activeStems.voice.toFixed(3)} maxDelta=${lvlDelta.toFixed(4)}`,
);

const silSig = { L: new Float32Array(N).fill(1e-4), R: new Float32Array(N).fill(1e-4) };
const rSil = runWorklet(silSig, { mode: "next" });
const silSum = rSil.stems.voice + rSil.stems.sfx + rSil.stems.music + rSil.stems.amb;
check("7. Silence floor gate (< -54 dBFS)", silSum < 0.01, `stemSum=${silSum.toFixed(5)}`);

// 8. Spatial routing verification vs v66
const rSfxV66 = runWorklet(sigSfx, { mode: "v66" });
const rAmbV66 = runWorklet(sigAmb, { mode: "v66" });
const sfxWideRatio = sideRms(rSfx.outL, rSfx.outR, start) / (sideRms(rSfxV66.outL, rSfxV66.outR, start) + 1e-12);
const ambWideRatio = sideRms(rAmb.outL, rAmb.outR, start) / (sideRms(rAmbV66.outL, rAmbV66.outR, start) + 1e-12);
check("8. SFX off-screen XTC & lateral ER projection (Next vs v66)", sfxWideRatio > 1.15, `ratio=${sfxWideRatio.toFixed(3)}x`);
check("9. Ambience FDN + Dome spatial field (Next vs v66)", ambWideRatio > 1.05, `ratio=${ambWideRatio.toFixed(3)}x`);

// 9. Pure 1 kHz transparency
const sine1k = {
  L: Float32Array.from({ length: N }, (_, i) => 0.15 * Math.sin((2 * Math.PI * 1000 * i) / FS)),
  R: Float32Array.from({ length: N }, (_, i) => 0.15 * Math.sin((2 * Math.PI * 1000 * i) / FS)),
};
const rSine = runWorklet(sine1k, { mode: "next" });
const thd = compute1kHzThd(rSine.outL, start);
check("10. Pure 1 kHz transparency THD", thd <= 0.15, `THD=${thd.toFixed(4)}%`);

// 10. Strict V66 & Current zero neural activation
for (const m of ["v66", "current"]) {
  const rRef = runWorklet(sigMusic, { mode: m });
  const sumRef = rRef.stems.voice + rRef.stems.sfx + rRef.stems.music + rRef.stems.amb;
  check(`11. Strict ${m} isolation (zero neural state)`, sumRef === 0, `stemSum=${sumRef}`);
}

// 12. Centered solo cello (L=R, harmonic, slow vibrato, no syllabic mod) must classify as Music, NOT Voice
const sigCenteredCello = (() => {
  const L = new Float32Array(N), R = new Float32Array(N);
  let ph = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const vib = 1 + 0.008 * Math.sin(2 * Math.PI * 5.2 * t);
    ph += (2 * Math.PI * 196.0 * vib) / FS;
    const swell = 0.75 + 0.25 * Math.sin(2 * Math.PI * 0.4 * t);
    const s = 0.12 * swell * (
      Math.sin(ph) + 0.55 * Math.sin(2 * ph + 0.4) +
      0.30 * Math.sin(3 * ph + 0.9) + 0.18 * Math.sin(4 * ph + 1.3)
    );
    L[i] = s;
    R[i] = s;
  }
  return { L, R };
})();
const rCello = runWorklet(sigCenteredCello, { mode: "next" });
check(
  "12. Centered solo cello classified as Music (zero Voice false positive)",
  rCello.activeStems.music > rCello.activeStems.voice && rCello.activeStems.voice < 0.35,
  `V=${rCello.activeStems.voice.toFixed(3)} SFX=${rCello.activeStems.sfx.toFixed(3)} M=${rCello.activeStems.music.toFixed(3)} A=${rCello.activeStems.amb.toFixed(3)}`,
);

// 13. Off-center whisper panned right during lateral explosion
const sigOffCenterWhisperBattle = {
  L: Float32Array.from(sigVoice.L, (v, i) => Math.max(-0.95, Math.min(0.95, 0.35 * v + sigSfx.L[i]))),
  R: Float32Array.from(sigVoice.R, (v, i) => Math.max(-0.95, Math.min(0.95, 0.85 * v + sigSfx.R[i]))),
};
const rOffBattle = runWorklet(sigOffCenterWhisperBattle, { mode: "next" });
check(
  "13. Off-center whisper over explosion detects active Voice + SFX",
  (rOffBattle.activeStems.voice + rOffBattle.activeStems.sfx) > 0.55 && rOffBattle.activeStems.voice > 0.20,
  `V=${rOffBattle.activeStems.voice.toFixed(3)} SFX=${rOffBattle.activeStems.sfx.toFixed(3)} M=${rOffBattle.activeStems.music.toFixed(3)}`,
);

// 14. Full Complex 4-Stem Cinema Battle Mix (Voice + Epic Music + Heavy Impacts + Combat Ambience simultaneously)
const N_COMPLEX = Math.round(FS * 3.0);
const startComplex = Math.round(FS * 0.5);
const cVoice = genVoice(N_COMPLEX, 0.20);
const cSfx = genSfx(N_COMPLEX, 0.26);
const cMusic = genMusic(N_COMPLEX, 0.17);
const cAmb = genAmbience(N_COMPLEX, 0.11);
const sigComplexBattle = {
  L: new Float32Array(N_COMPLEX),
  R: new Float32Array(N_COMPLEX),
};
const cGtSum = [0, 0, 0, 0];
let cGtCnt = 0;
for (let i = 0; i < N_COMPLEX; i++) {
  const t = i / FS;
  const impactMod = 0.65 + 0.55 * Math.max(0, Math.sin(2 * Math.PI * 1.25 * t));
  const musicMod = 0.75 + 0.35 * Math.sin(2 * Math.PI * 0.55 * t);
  const voiceMod = 0.70 + 0.45 * Math.max(0, Math.sin(2 * Math.PI * 0.85 * t + 0.4));
  const l = cVoice.L[i] * voiceMod * 0.92 + cSfx.L[i] * impactMod + cMusic.L[i] * musicMod + cAmb.L[i];
  const r = cVoice.R[i] * voiceMod * 1.08 + cSfx.R[i] * impactMod + cMusic.R[i] * musicMod + cAmb.R[i];
  sigComplexBattle.L[i] = Math.max(-0.96, Math.min(0.96, l));
  sigComplexBattle.R[i] = Math.max(-0.96, Math.min(0.96, r));
}
for (let pos = startComplex; pos + BLK <= N_COMPLEX; pos += BLK) {
  let eV = 0, eX = 0, eM = 0, eA = 0;
  for (let j = 0; j < BLK; j++) {
    const idx = pos + j, t = idx / FS;
    const im = 0.65 + 0.55 * Math.max(0, Math.sin(2 * Math.PI * 1.25 * t));
    const mm = 0.75 + 0.35 * Math.sin(2 * Math.PI * 0.55 * t);
    const vm = 0.70 + 0.45 * Math.max(0, Math.sin(2 * Math.PI * 0.85 * t + 0.4));
    eV += 0.5 * ((cVoice.L[idx] * vm * 0.92) ** 2 + (cVoice.R[idx] * vm * 1.08) ** 2);
    eX += 0.5 * ((cSfx.L[idx] * im) ** 2 + (cSfx.R[idx] * im) ** 2);
    eM += 0.5 * ((cMusic.L[idx] * mm) ** 2 + (cMusic.R[idx] * mm) ** 2);
    eA += 0.5 * (cAmb.L[idx] ** 2 + cAmb.R[idx] ** 2);
  }
  const tot = eV + eX + eM + eA;
  if (tot > 1e-12) {
    cGtSum[0] += eV / tot; cGtSum[1] += eX / tot; cGtSum[2] += eM / tot; cGtSum[3] += eA / tot;
    cGtCnt++;
  }
}
const cGt = cGtSum.map((v) => v / Math.max(1, cGtCnt));

const rComplex = runWorklet(sigComplexBattle, { mode: "next" });
let cAllFinite = true, cPeak = 0, cSq = 0;
for (let i = startComplex; i < N_COMPLEX; i++) {
  const lv = rComplex.outL[i], rv = rComplex.outR[i];
  if (!Number.isFinite(lv) || !Number.isFinite(rv)) cAllFinite = false;
  const a = Math.max(Math.abs(lv), Math.abs(rv));
  if (a > cPeak) cPeak = a;
  cSq += 0.5 * (lv * lv + rv * rv);
}
const cRms = Math.sqrt(cSq / Math.max(1, N_COMPLEX - startComplex));
const cCrestDb = 20 * Math.log10((cPeak + 1e-12) / (cRms + 1e-12));
const cPeakDb = 20 * Math.log10(cPeak + 1e-12);
const cPred = [rComplex.activeStems.voice, rComplex.activeStems.sfx, rComplex.activeStems.music, rComplex.activeStems.amb];
const cMae = cPred.reduce((acc, v, i) => acc + Math.abs(v - cGt[i]), 0) / 4;
const rComplexV66 = runWorklet(sigComplexBattle, { mode: "v66" });
const cV66StemSum = rComplexV66.stems.voice + rComplexV66.stems.sfx + rComplexV66.stems.music + rComplexV66.stems.amb;
check(
  "14. Complex 4-stem battle mix GT accuracy, headroom, clarity & isolation",
  cAllFinite && cPeak <= 0.96 && cCrestDb >= 5.0 && rComplex.avgDlg > 0.25 && cMae < 0.12 && cV66StemSum === 0,
  `MAE=${cMae.toFixed(3)} GT=${cGt.map(x => x.toFixed(2)).join("/")} PR=${cPred.map(x => x.toFixed(2)).join("/")} peak=${cPeakDb.toFixed(2)}dBFS crest=${cCrestDb.toFixed(1)}dB avgDlg=${rComplex.avgDlg.toFixed(3)} v66=${cV66StemSum}`,
);

// 15. Real-time AudioWorklet CPU performance guard on complex 4-stem battle mix (verifies TurboFan JIT stays active)
{
  const wPerf = new WorkletClass({ processorOptions: { heritage: FORCE_HERITAGE, streamAdapt: false } });
  if (wPerf.port.onmessage) wPerf.port.onmessage({ data: { cal: { mode: "next" }, abMatch: false } });
  const inL = new Float32Array(BLK), inR = new Float32Array(BLK);
  const oL = new Float32Array(BLK), oR = new Float32Array(BLK);
  const inp = [[inL, inR]], out = [[oL, oR]];
  const params = {
    immersion: [0.80], voice: [0.65], bloom: [0.70], reflections: [0.22],
    subBody: [0.24], speakerMode: [1], dolby20: [0], volNorm: [0.60], lookMode: [0],
  };
  const warmBlks = Math.floor(FS / BLK);
  for (let b = 0; b < warmBlks; b++) {
    const pos = (b * BLK) % (N_COMPLEX - BLK);
    inL.set(sigComplexBattle.L.subarray(pos, pos + BLK));
    inR.set(sigComplexBattle.R.subarray(pos, pos + BLK));
    wPerf.process(inp, out, params);
  }
  const audioSec = 4.0;
  const runBlks = Math.floor((FS * audioSec) / BLK);
  const t0 = performance.now();
  for (let b = 0; b < runBlks; b++) {
    const pos = (b * BLK) % (N_COMPLEX - BLK);
    inL.set(sigComplexBattle.L.subarray(pos, pos + BLK));
    inR.set(sigComplexBattle.R.subarray(pos, pos + BLK));
    wPerf.process(inp, out, params);
  }
  const elapsedMs = performance.now() - t0;
  const rtPct = (elapsedMs / (audioSec * 1000)) * 100;
  check(
    "15. Real-time Worklet CPU budget on complex battle mix (< 55% RT)",
    rtPct < 55.0,
    `${elapsedMs.toFixed(1)} ms for ${audioSec.toFixed(1)} s audio (${rtPct.toFixed(1)}% RT)`,
  );
}

// 16. Dense multi-stem mixture ground-truth accuracy (Voice + Bass + Music + SFX + Ambience matrix)
{
  const N_MIX = Math.round(FS * 1.8);
  const mV = genVoice(N_MIX, 0.16);
  const mX = genSfx(N_MIX, 0.25);
  const mM = genMusic(N_MIX, 0.16);
  const mA = genAmbience(N_MIX, 0.14);
  const mB = (() => {
    const L = new Float32Array(N_MIX), R = new Float32Array(N_MIX);
    let ph = 0;
    const step = Math.round(FS * 0.6);
    for (let i = 0; i < N_MIX; i++) {
      const f = (Math.floor(i / step) & 1) ? 65.4 : 55.0;
      ph += (2 * Math.PI * f) / FS;
      const s = 0.22 * 0.42 * (0.75 * Math.sin(ph) + 0.22 * Math.sin(2 * ph + 0.3) + 0.08 * Math.sin(3 * ph));
      L[i] = s; R[i] = s;
    }
    return { L, R };
  })();
  const mMB = {
    L: Float32Array.from(mM.L, (v, i) => v + mB.L[i]),
    R: Float32Array.from(mM.R, (v, i) => v + mB.R[i]),
  };
  const evalGtMix = (stems) => {
    const L = new Float32Array(N_MIX), R = new Float32Array(N_MIX);
    for (let s = 0; s < 4; s++) {
      if (!stems[s]) continue;
      for (let i = 0; i < N_MIX; i++) { L[i] += stems[s].L[i]; R[i] += stems[s].R[i]; }
    }
    for (let i = 0; i < N_MIX; i++) {
      L[i] = Math.max(-0.96, Math.min(0.96, L[i]));
      R[i] = Math.max(-0.96, Math.min(0.96, R[i]));
    }
    const r = runWorklet({ L, R }, { mode: "next" });
    const startBlk = Math.floor((N_MIX / BLK) / 3);
    const gtSum = [0, 0, 0, 0];
    let cnt = 0;
    for (let pos = startBlk * BLK; pos + BLK <= N_MIX; pos += BLK) {
      const fe = [0, 0, 0, 0];
      for (let s = 0; s < 4; s++) {
        if (!stems[s]) continue;
        let e = 0;
        for (let j = 0; j < BLK; j++) e += 0.5 * (stems[s].L[pos + j] ** 2 + stems[s].R[pos + j] ** 2);
        fe[s] = e;
      }
      const tot = fe[0] + fe[1] + fe[2] + fe[3];
      if (tot / BLK > 1e-5) {
        for (let s = 0; s < 4; s++) gtSum[s] += fe[s] / tot;
        cnt++;
      }
    }
    const gt = gtSum.map((v) => v / Math.max(1, cnt));
    const pr = [r.activeStems.voice, r.activeStems.sfx, r.activeStems.music, r.activeStems.amb];
    const mae = pr.reduce((a, v, i) => a + Math.abs(v - gt[i]), 0) / 4;
    return { gt, pr, mae, dlg: r.avgDlg };
  };

  const rBass = evalGtMix([null, null, mB, null]);
  const rVB = evalGtMix([mV, null, mB, null]);
  const rVBM = evalGtMix([mV, null, mMB, null]);
  const rVXM = evalGtMix([mV, mX, mM, null]);
  const r4B = evalGtMix([mV, mX, mMB, mA]);
  check(
    "16a. Pure Sub/Bass classified as Music (zero Voice/SFX/Amb bleed)",
    rBass.pr[2] > 0.92 && rBass.pr[0] < 0.05 && rBass.pr[1] < 0.05 && rBass.pr[3] < 0.05,
    `PR=${rBass.pr.map(x => x.toFixed(2)).join("/")}`,
  );
  check(
    "16b. Voice + Bass keeps exact share, strong dialogue & zero Ambience hallucination",
    rVB.mae < 0.05 && rVB.dlg > 0.50 && rVB.pr[3] < 0.03,
    `MAE=${rVB.mae.toFixed(3)} GT=${rVB.gt.map(x => x.toFixed(2)).join("/")} PR=${rVB.pr.map(x => x.toFixed(2)).join("/")} dlg=${rVB.dlg.toFixed(2)}`,
  );
  check(
    "16c. Voice + Bass + Music keeps exact share & zero SFX/Amb hallucination",
    rVBM.mae < 0.06 && rVBM.pr[1] < 0.04 && rVBM.pr[3] < 0.04,
    `MAE=${rVBM.mae.toFixed(3)} GT=${rVBM.gt.map(x => x.toFixed(2)).join("/")} PR=${rVBM.pr.map(x => x.toFixed(2)).join("/")}`,
  );
  check(
    "16d. Voice + SFX + Music keeps zero Ambience hallucination & detects all 3 stems",
    rVXM.mae < 0.10 && rVXM.pr[3] < 0.06 && rVXM.pr[0] > 0.12 && rVXM.pr[1] > 0.08 && rVXM.pr[2] > 0.50,
    `MAE=${rVXM.mae.toFixed(3)} GT=${rVXM.gt.map(x => x.toFixed(2)).join("/")} PR=${rVXM.pr.map(x => x.toFixed(2)).join("/")}`,
  );
  check(
    "16e. 4-Stem + Bass tracks all 4 simultaneous stems accurately",
    r4B.mae < 0.10 && r4B.pr[0] > 0.06 && r4B.pr[1] > 0.05 && r4B.pr[2] > 0.40 && r4B.pr[3] > 0.15,
    `MAE=${r4B.mae.toFixed(3)} GT=${r4B.gt.map(x => x.toFixed(2)).join("/")} PR=${r4B.pr.map(x => x.toFixed(2)).join("/")}`,
  );
}

// 17. Simultaneous per-band 3D object routing: Centered Dialogue + Lateral SFX + Overhead Rain
{
  const N_SIM = Math.round(FS * 1.6);
  const startSim = Math.round(FS * 0.45);
  const sV = genVoice(N_SIM, 0.20);
  const sX = genSfx(N_SIM, 0.24);
  const sA = genAmbience(N_SIM, 0.16);
  const sigSim = {
    L: Float32Array.from(sV.L, (v, i) => Math.max(-0.95, Math.min(0.95, v + sX.L[i] + sA.L[i]))),
    R: Float32Array.from(sV.R, (v, i) => Math.max(-0.95, Math.min(0.95, v + sX.R[i] + sA.R[i]))),
  };
  const rSimNext = runWorklet(sigSim, { mode: "next" });
  const rSimV66 = runWorklet(sigSim, { mode: "v66" });
  const simSideRatio = sideRms(rSimNext.outL, rSimNext.outR, startSim) / (sideRms(rSimV66.outL, rSimV66.outR, startSim) + 1e-12);
  const v66SimZero = (rSimV66.simult.sfxMax === 0 && rSimV66.simult.domeMax === 0);
  const monoVoiceSimZero = (rVoice.simult.sfxMax < 0.01 && rVoice.simult.domeMax < 0.01);
  check(
    "17. Simultaneous 3D routing (Voice + Lateral SFX + Overhead Rain without mutual collapse)",
    rSimNext.avgDlg > 0.30 && rSimNext.simult.sfxMax > 0.15 && rSimNext.simult.domeAvg > 0.15 && simSideRatio > 1.08 && v66SimZero && monoVoiceSimZero,
    `dlg=${rSimNext.avgDlg.toFixed(3)} sfxSimMax=${rSimNext.simult.sfxMax.toFixed(3)} domeSimAvg=${rSimNext.simult.domeAvg.toFixed(3)} sideRatio=${simSideRatio.toFixed(3)}x monoZero=${monoVoiceSimZero} v66Zero=${v66SimZero}`,
  );
}

// 18. Neural Engine v2 Clean Deep Tablet Bass (60-138 Hz) + Zero < 55 Hz Excursion + Strict v66 Isolation
{
  const N_V2 = Math.round(FS * 1.4);
  const stV2 = Math.round(FS * 0.45);
  const sub78 = {
    L: Float32Array.from({ length: N_V2 }, (_, i) => {
      const t = i / FS;
      const env = 0.72 + 0.28 * Math.sin(2 * Math.PI * 1.1 * t);
      return 0.24 * env * (Math.sin(2 * Math.PI * 78 * t) + 0.35 * Math.sin(2 * Math.PI * 117 * t));
    }),
    R: null,
  };
  sub78.R = Float32Array.from(sub78.L);
  const exc38 = {
    L: Float32Array.from({ length: N_V2 }, (_, i) => 0.24 * Math.sin(2 * Math.PI * 38 * (i / FS))),
    R: null,
  };
  exc38.R = Float32Array.from(exc38.L);

  const toneMagDb = (buf, freqHz, startIdx) => {
    let re = 0, im = 0, len = buf.length - startIdx;
    for (let i = startIdx; i < buf.length; i++) {
      const ang = (2 * Math.PI * freqHz * i) / FS;
      re += buf[i] * Math.cos(ang);
      im += buf[i] * Math.sin(ang);
    }
    return 20 * Math.log10((2 * Math.hypot(re, im)) / Math.max(1, len) + 1e-12);
  };

  const rBassOff = runWorklet(sub78, { mode: "next", neuralBassDepth: 0.0, neuralVoiceRemix: 1.0 });
  const rBassOn = runWorklet(sub78, { mode: "next", neuralBassDepth: 1.25, neuralVoiceRemix: 1.0 });
  const bassLiftDb = toneMagDb(rBassOn.outL, 78, stV2) - toneMagDb(rBassOff.outL, 78, stV2);

  const rExcOff = runWorklet(exc38, { mode: "next", neuralBassDepth: 0.0 });
  const rExcOn = runWorklet(exc38, { mode: "next", neuralBassDepth: 1.25 });
  const excDeltaDb = Math.abs(toneMagDb(rExcOn.outL, 38, stV2) - toneMagDb(rExcOff.outL, 38, stV2));

  const rV66Off = runWorklet(sub78, { mode: "v66", neuralBassDepth: 0.0 });
  const rV66On = runWorklet(sub78, { mode: "v66", neuralBassDepth: 1.5 });
  let v66Diff = 0;
  for (let i = stV2; i < N_V2; i++) {
    v66Diff = Math.max(v66Diff, Math.abs(rV66Off.outL[i] - rV66On.outL[i]));
  }
  check(
    "18. Neural v2 Clean Deep Tablet Bass (78 Hz lift, zero 38 Hz excursion, v66 0.00e+0)",
    rBassOn.v2.bassCleanMax > 0.25 && bassLiftDb >= 0.45 && bassLiftDb <= 3.6 && excDeltaDb <= 0.12 && v66Diff === 0,
    `bassCleanMax=${rBassOn.v2.bassCleanMax.toFixed(3)} lift78Hz=+${bassLiftDb.toFixed(2)}dB exc38Delta=${excDeltaDb.toFixed(3)}dB v66Diff=${v66Diff}`,
  );

  // 19a. Neural v2 225 Hz Anti-Mud (measured band-level delta on Voice+Bass+Music overlap vs Solo Voice preserved)
  const bpRmsDb = (buf, fc, q, startIdx) => {
    const w0 = (2 * Math.PI * fc) / FS;
    const al = Math.sin(w0) / (2 * q);
    const a0 = 1 + al;
    const b0 = al / a0, b2 = -al / a0, a1 = (-2 * Math.cos(w0)) / a0, a2 = (1 - al) / a0;
    let x1 = 0, x2 = 0, y1 = 0, y2 = 0, acc = 0;
    for (let i = startIdx; i < buf.length; i++) {
      const x = buf[i];
      const y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2;
      x2 = x1; x1 = x; y2 = y1; y1 = y;
      acc += y * y;
    }
    return 10 * Math.log10(acc / Math.max(1, buf.length - startIdx) + 1e-18);
  };
  const vMix = genVoice(N_V2, 0.20);
  const mMix = genMusic(N_V2, 0.18);
  const mixVBM = {
    L: Float32Array.from(vMix.L, (v, i) => Math.max(-0.95, Math.min(0.95, v + 0.85 * mMix.L[i] + 0.55 * sub78.L[i]))),
    R: Float32Array.from(vMix.R, (v, i) => Math.max(-0.95, Math.min(0.95, v + 0.85 * mMix.R[i] + 0.55 * sub78.R[i]))),
  };
  const rRemixOff = runWorklet(mixVBM, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 0.0 });
  const rRemixOn = runWorklet(mixVBM, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 1.25 });
  const rSoloOff = runWorklet(vMix, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 0.0 });
  const rSoloOn = runWorklet(vMix, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 1.25 });
  let soloRmsOff = 0, soloRmsOn = 0;
  for (let i = stV2; i < N_V2; i++) {
    soloRmsOff += rSoloOff.outL[i] * rSoloOff.outL[i];
    soloRmsOn += rSoloOn.outL[i] * rSoloOn.outL[i];
  }
  const soloDeltaDb = Math.abs(10 * Math.log10((soloRmsOn + 1e-12) / (soloRmsOff + 1e-12)));
  const mudSideOff = Float32Array.from(rRemixOff.outL, (v, i) => 0.5 * (v - rRemixOff.outR[i]));
  const mudSideOn = Float32Array.from(rRemixOn.outL, (v, i) => 0.5 * (v - rRemixOn.outR[i]));
  const mud225DeltaDb = bpRmsDb(mudSideOn, 225, 1.4, stV2) - bpRmsDb(mudSideOff, 225, 1.4, stV2);
  check(
    "19a. Neural v2 225 Hz Anti-Mud (real band cut on Voice+Bass+Music, Solo Voice intact)",
    rRemixOn.v2.lowOverlapMax > 0.18 && mud225DeltaDb < -0.05 && soloDeltaDb < 0.25 && rRemixOn.avgDlg > 0.35,
    `lowOvMax=${rRemixOn.v2.lowOverlapMax.toFixed(3)} mud225Side=${mud225DeltaDb.toFixed(2)}dB dlg=${rRemixOn.avgDlg.toFixed(3)} soloDelta=${soloDeltaDb.toFixed(3)}dB`,
  );

  // 19b. Neural v2 1650 Hz Voice De-Masker (real band lift on masked Voice+Music/SFX, Solo Voice intact)
  const rngMask = mkRng(909);
  const bedMask = { L: new Float32Array(N_V2), R: new Float32Array(N_V2) };
  let lpML = 0, lpMR = 0;
  for (let i = 0; i < N_V2; i++) {
    const nL = rngMask() * 0.22, nR = rngMask() * 0.22;
    lpML += 0.32 * (nL - lpML);
    lpMR += 0.32 * (nR - lpMR);
    bedMask.L[i] = lpML;
    bedMask.R[i] = lpMR;
  }
  const mixMasked = {
    L: Float32Array.from(vMix.L, (v, i) => Math.max(-0.95, Math.min(0.95, 0.85 * v + bedMask.L[i]))),
    R: Float32Array.from(vMix.R, (v, i) => Math.max(-0.95, Math.min(0.95, 0.85 * v + bedMask.R[i]))),
  };
  const rMaskOff = runWorklet(mixMasked, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 0.0 });
  const rMaskOn = runWorklet(mixMasked, { mode: "next", neuralBassDepth: 1.0, neuralVoiceRemix: 1.25 });
  const midMaskOff = Float32Array.from(rMaskOff.outL, (v, i) => 0.5 * (v + rMaskOff.outR[i]));
  const midMaskOn = Float32Array.from(rMaskOn.outL, (v, i) => 0.5 * (v + rMaskOn.outR[i]));
  const pres1650DeltaDb = bpRmsDb(midMaskOn, 1650, 1.5, stV2) - bpRmsDb(midMaskOff, 1650, 1.5, stV2);
  check(
    "19b. Neural v2 1650 Hz Voice De-Masker (real band response on masked voice, Solo Voice intact)",
    rMaskOn.v2.voiceMaskMax > 0.05 && pres1650DeltaDb > 0.02 && soloDeltaDb < 0.25,
    `vocMaskMax=${rMaskOn.v2.voiceMaskMax.toFixed(3)} pres1650Mid=${pres1650DeltaDb >= 0 ? "+" : ""}${pres1650DeltaDb.toFixed(2)}dB soloDelta=${soloDeltaDb.toFixed(3)}dB`,
  );

  // 20. Real Heritage Protocol + Neural-Bypass Witness (raw vs v66 vs Heritage-NoNet vs Heritage-Full)
  const realCfg = {
    mode: "next", heritage: true, speakerMode: 1, dolby20: 1, abMatch: true,
    immersion: 0.54, voice: 0.66, bloom: 0.49, reflections: 0.07, subBody: 0.1584, volNorm: 0.60, lookMode: 0,
  };
  const rNoNet = runWorklet(mixVBM, { ...realCfg, neuralBypass: true });
  const rFull = runWorklet(mixVBM, { ...realCfg, neuralBypass: false });
  const rV66Real = runWorklet(mixVBM, { ...realCfg, mode: "v66", heritage: false });
  let nnStemSum = rNoNet.stems.voice + rNoNet.stems.sfx + rNoNet.stems.music + rNoNet.stems.amb;
  let fullPeak = 0;
  for (let i = stV2; i < N_V2; i++) {
    fullPeak = Math.max(fullPeak, Math.abs(rFull.outL[i]), Math.abs(rFull.outR[i]));
  }
  const fullSideMid = (r) => {
    let ms = 0, ss = 0;
    for (let i = stV2; i < N_V2; i++) {
      const m = 0.5 * (r.outL[i] + r.outR[i]), s = 0.5 * (r.outL[i] - r.outR[i]);
      ms += m * m; ss += s * s;
    }
    return 10 * Math.log10((ss + 1e-18) / (ms + 1e-18));
  };
  const smDeltaNet = fullSideMid(rFull) - fullSideMid(rNoNet);
  const smDeltaV66 = fullSideMid(rFull) - fullSideMid(rV66Real);
  const herFlagOk = rFull.worklet.heritage === true && rNoNet.worklet.heritage === true && rV66Real.worklet.heritage === false;
  check(
    "20. Real Heritage profile & neural-bypass witness (profile isolated, zero leak when bypassed)",
    herFlagOk && nnStemSum === 0 && fullPeak <= 0.90 && Number.isFinite(smDeltaNet),
    `herOk=${herFlagOk} noNetStems=${nnStemSum} fullPk=${fullPeak.toFixed(3)} S/M(full-noNet)=${smDeltaNet >= 0 ? "+" : ""}${smDeltaNet.toFixed(2)}dB S/M(full-v66)=${smDeltaV66 >= 0 ? "+" : ""}${smDeltaV66.toFixed(2)}dB`,
  );
}

console.log(`\nSummary: ${failures.length === 0 ? `ALL PASS (${totalChecks}/${totalChecks})` : `${failures.length} FAILED (${totalChecks - failures.length}/${totalChecks})`}`);
if (ASSERT && failures.length > 0) process.exit(1);
