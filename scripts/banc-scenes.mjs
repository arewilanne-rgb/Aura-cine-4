#!/usr/bin/env node
/**
 * banc-scenes.mjs
 *
 * Real-WAV scene evaluation harness for Aura Ciné (Mid/Side band deltas, stems, safety & L/R metrics).
 * Evaluates user-uploaded short tablet/movie WAV clips (16-bit, 24-bit, or 32-bit float; mono/stereo)
 * across landscape tablet speaker profiles (Next10-Std & Heritage-D20) with:
 *   - Neural ON vs Neural OFF exact 1024-pt Hann FFT PSD Mid/Side band deltas
 *   - Optional --compare <baseline-worklet.js> for Baseline vs Candidate regression diffing
 *   - Stem activity averages/peaks (Voice / SFX / Music / Ambience) + masking/overlap/bass cues
 *   - BS.1770 loudness delta, True-Peak / soft-clip safety, crest preservation & pumping check
 *   - Automated stem-confusion & safety warnings (e.g. quiet-room SFX spikes, center rain wash)
 *   - Optional --json <report.json> output for round-over-round tracking
 *
 * Usage:
 *   node scripts/banc-scenes.mjs [clip1.wav clip2.wav ...]
 *   node scripts/banc-scenes.mjs --dir public/assets/aistudio
 *   node scripts/banc-scenes.mjs --compare path/to/old-03-worklet-immersion.js --json tmp/round.json
 */

import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const BLK = 128;
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

const BAND_DEF = [
  { name: "sub", lo: 40, hi: 120 },
  { name: "mud", lo: 120, hi: 320 },
  { name: "lmid", lo: 320, hi: 900 },
  { name: "pres", lo: 900, hi: 2800 },
  { name: "edge", lo: 2800, hi: 5200 },
  { name: "air", lo: 5200, hi: 12000 },
];

const PROFILES = [
  {
    name: "Next10-Std",
    mode: "next",
    heritage: false,
    abMatch: false,
    dolby20: 0,
    immersion: 0.80,
    voice: 0.65,
    bloom: 0.70,
    reflections: 0.22,
    subBody: 0.24,
    volNorm: 0.60,
    look: 0,
  },
  {
    name: "Heritage-D20",
    mode: "next",
    heritage: true,
    abMatch: true,
    dolby20: 1,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    look: 0,
  },
];

// Fast radix-2 1024-pt Hann FFT for exact PSD band measurements (zero biquad skirt bleed)
const PSD_N = 1024;
const PSD_H = PSD_N >> 1;
const psdWin = new Float64Array(PSD_N);
const psdBr = new Uint16Array(PSD_N);
const psdCos = new Float64Array(PSD_H);
const psdSin = new Float64Array(PSD_H);
{
  let bits = 0;
  while ((1 << bits) < PSD_N) bits++;
  for (let i = 0; i < PSD_N; i++) {
    let x = i, y = 0;
    for (let b = 0; b < bits; b++) { y = (y << 1) | (x & 1); x >>= 1; }
    psdBr[i] = y;
    psdWin[i] = 0.5 * (1 - Math.cos((2 * Math.PI * i) / PSD_N));
  }
  for (let k = 0; k < PSD_H; k++) {
    psdCos[k] = Math.cos((-2 * Math.PI * k) / PSD_N);
    psdSin[k] = Math.sin((-2 * Math.PI * k) / PSD_N);
  }
}

function fftInPlace(re, im) {
  for (let i = 0; i < PSD_N; i++) {
    const j = psdBr[i];
    if (j > i) {
      let t = re[i]; re[i] = re[j]; re[j] = t;
      t = im[i]; im[i] = im[j]; im[j] = t;
    }
  }
  for (let len = 2; len <= PSD_N; len <<= 1) {
    const half = len >> 1;
    const step = PSD_N / len;
    for (let i = 0; i < PSD_N; i += len) {
      for (let k = 0; k < half; k++) {
        const idx = k * step;
        const c = psdCos[idx], s = psdSin[idx];
        const rr = re[i + k + half] * c - im[i + k + half] * s;
        const ii = re[i + k + half] * s + im[i + k + half] * c;
        re[i + k + half] = re[i + k] - rr;
        im[i + k + half] = im[i + k] - ii;
        re[i + k] += rr;
        im[i + k] += ii;
      }
    }
  }
}

function computeBandPsdDb(sig, startIdx, sr) {
  const re = new Float64Array(PSD_N);
  const im = new Float64Array(PSD_N);
  const acc = new Float64Array(BAND_DEF.length);
  const binHz = sr / PSD_N;
  const hop = PSD_N >> 1;
  let winPow = 0;
  for (let i = 0; i < PSD_N; i++) winPow += psdWin[i] * psdWin[i];
  let frames = 0;
  for (let pos = startIdx; pos + PSD_N <= sig.length; pos += hop) {
    for (let i = 0; i < PSD_N; i++) {
      re[i] = sig[pos + i] * psdWin[i];
      im[i] = 0;
    }
    fftInPlace(re, im);
    for (let k = 1; k < PSD_H; k++) {
      const f = k * binHz;
      const p = (re[k] * re[k] + im[k] * im[k]) / (winPow * PSD_H);
      for (let b = 0; b < BAND_DEF.length; b++) {
        if (f >= BAND_DEF[b].lo && f < BAND_DEF[b].hi) {
          acc[b] += p;
          break;
        }
      }
    }
    frames++;
  }
  const out = new Float64Array(BAND_DEF.length);
  const inv = 1 / Math.max(1, frames);
  for (let b = 0; b < BAND_DEF.length; b++) {
    out[b] = 10 * Math.log10(acc[b] * inv + 1e-18);
  }
  return out;
}

function loadWorkletClass(sr = 48000, workletOverridePath = null) {
  const full = workletOverridePath
    ? fs.readFileSync(path.resolve(ROOT, workletOverridePath), "utf8").replace(/`;\s*$/, "") +
      '\nregisterProcessor("traversee-immersion", TraverseeImmersionWorklet);'
    : MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  let src = full;
  if (!workletOverridePath) {
    const workletMarker = "var WORKLET = `";
    const wStart = full.indexOf(workletMarker);
    const clsStart = full.indexOf("class TraverseeImmersionWorklet");
    const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
    const regEnd = full.indexOf(regStr);
    if (clsStart < 0 || regEnd < 0) throw new Error("TraverseeImmersionWorklet not found");
    const rawPrefix = full.slice(wStart + workletMarker.length, clsStart);
    const scopeIdx = rawPrefix.indexOf("// === TRAVERSEE_IMMERSION_SCOPE ===");
    const prelude = scopeIdx >= 0 ? rawPrefix.slice(scopeIdx) + "\n" : "";
    src = prelude + full.slice(clsStart, regEnd + regStr.length);
  }
  let Cls = null;
  const ctx = {
    sampleRate: sr,
    AudioWorkletProcessor: class {
      constructor() {
        this.port = { onmessage: null, postMessage: () => {} };
      }
    },
    registerProcessor: (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int8Array, Int16Array, Int32Array, Uint8Array, Uint16Array, Uint32Array,
    Array, Object, Number, Boolean, String, JSON, isFinite, isNaN, Infinity, NaN, console, atob,
  };
  vm.runInNewContext(src, ctx);
  if (!Cls) throw new Error("Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function readWav(filePath) {
  const fullPath = path.resolve(ROOT, filePath);
  const buf = fs.readFileSync(fullPath);
  if (buf.length < 44 || buf.toString("ascii", 0, 4) !== "RIFF" || buf.toString("ascii", 8, 12) !== "WAVE") {
    throw new Error(`Invalid WAV container: ${filePath}`);
  }
  let off = 12, audioFormat = 1, ch = 2, sr = 48000, bps = 16, dataOff = 0, dataLen = 0;
  while (off + 8 <= buf.length) {
    const id = buf.toString("ascii", off, off + 4);
    const sz = buf.readUInt32LE(off + 4);
    if (id === "fmt ") {
      audioFormat = buf.readUInt16LE(off + 8);
      ch = buf.readUInt16LE(off + 10);
      sr = buf.readUInt32LE(off + 12);
      bps = buf.readUInt16LE(off + 22);
    } else if (id === "data") {
      dataOff = off + 8;
      dataLen = Math.min(sz, buf.length - dataOff);
      break;
    }
    off += 8 + sz + (sz & 1);
  }
  const bytesPerSample = bps / 8;
  if (!bytesPerSample || !ch) throw new Error(`Unsupported WAV format (${audioFormat}/${bps}-bit/${ch}ch): ${filePath}`);
  const nFrames = Math.floor(dataLen / (ch * bytesPerSample));
  const L = new Float32Array(nFrames);
  const R = new Float32Array(nFrames);
  const readSample = (p) => {
    if (audioFormat === 3 && bps === 32) return buf.readFloatLE(p);
    if (bps === 16) return buf.readInt16LE(p) / 32768;
    if (bps === 24) {
      const b0 = buf[p], b1 = buf[p + 1], b2 = buf[p + 2];
      let v = (b2 << 16) | (b1 << 8) | b0;
      if (v & 0x800000) v |= ~0xffffff;
      return v / 8388608;
    }
    if (bps === 32) return buf.readInt32LE(p) / 2147483648;
    throw new Error(`Unsupported bit depth ${bps} (format ${audioFormat})`);
  };
  for (let i = 0; i < nFrames; i++) {
    const p = dataOff + i * ch * bytesPerSample;
    const l = readSample(p);
    const r = ch > 1 ? readSample(p + bytesPerSample) : l;
    L[i] = Number.isFinite(l) ? Math.max(-1, Math.min(1, l)) : 0;
    R[i] = Number.isFinite(r) ? Math.max(-1, Math.min(1, r)) : 0;
  }
  return { L, R, sr, ch, bps, audioFormat, nFrames, durSec: nFrames / sr };
}

function mkRng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6D2B79F5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function buildFallbackClips() {
  const sr = 48000;
  const n = sr * 4;
  const mk = (fn) => {
    const L = new Float32Array(n);
    const R = new Float32Array(n);
    fn(L, R, n, sr);
    return { L, R, sr, ch: 2, bps: 32, audioFormat: 3, nFrames: n, durSec: n / sr };
  };
  return [
    {
      label: "[SYNTH-DIAG] Calm_Whisper+Room",
      file: null,
      start: 0,
      dur: 4,
      wav: mk((L, R) => {
        const rng = mkRng(101), rL = mkRng(201), rR = mkRng(278);
        let ph = 0, lp = 0, lpL = 0, lpR = 0, hpL = 0, hpR = 0;
        for (let i = 0; i < n; i++) {
          const t = i / sr;
          const env = (t % 1.1 < 0.72) ? (0.55 + 0.45 * Math.sin(2 * Math.PI * 3.4 * t)) : 0.02;
          ph += (2 * Math.PI * 155) / sr;
          lp += 0.25 * ((rng() * 2 - 1) - lp);
          const v = 0.045 * env * (0.65 * lp + 0.35 * Math.sin(ph));
          lpL += 0.06 * ((rL() * 2 - 1) - lpL);
          lpR += 0.06 * ((rR() * 2 - 1) - lpR);
          hpL += 0.01 * (lpL - hpL);
          hpR += 0.01 * (lpR - hpR);
          L[i] = v + 0.015 * (lpL - hpL);
          R[i] = v + 0.015 * (lpR - hpR);
        }
      }),
    },
    {
      label: "[SYNTH-DIAG] Dialogue+HeavyRain",
      file: null,
      start: 0,
      dur: 4,
      wav: mk((L, R) => {
        const rL = mkRng(5001), rR = mkRng(5078);
        let lpL = 0, lpR = 0, hpL = 0, hpR = 0, ph = 0;
        for (let i = 0; i < n; i++) {
          const t = i / sr;
          lpL += 0.42 * ((rL() * 2 - 1) - lpL);
          lpR += 0.42 * ((rR() * 2 - 1) - lpR);
          hpL += 0.06 * (lpL - hpL);
          hpR += 0.06 * (lpR - hpR);
          const env = (t % 1.2 < 0.80) ? (0.6 + 0.4 * Math.sin(2 * Math.PI * 3.2 * t)) : 0.03;
          ph += (2 * Math.PI * 132) / sr;
          const v = 0.13 * env * (0.48 * Math.sin(ph) + 0.30 * Math.sin(2 * ph) + 0.20 * Math.sin(3 * ph) + 0.14 * Math.sin(4 * ph) + 0.09 * Math.sin(10 * ph));
          L[i] = 0.12 * (lpL - hpL) + v;
          R[i] = 0.12 * (lpR - hpR) + v;
        }
      }),
    },
    {
      label: "[SYNTH-DIAG] PannedEngineSfx_Only",
      file: null,
      start: 0,
      dur: 4,
      expectStem: "sfx",
      wav: mk((L, R) => {
        const rng = mkRng(4002);
        let lpL = 0, lpR = 0, ph = 0;
        for (let i = 0; i < n; i++) {
          const t = i / sr;
          const pan = Math.sin(2 * Math.PI * 0.38 * t);
          ph += (2 * Math.PI * 190 * (1 + 0.15 * Math.cos(2 * Math.PI * 0.38 * t))) / sr;
          lpL += 0.22 * ((rng() * 2 - 1) - lpL);
          lpR += 0.22 * ((rng() * 2 - 1) - lpR);
          const eng = 0.35 * Math.sin(ph) + 0.25 * Math.sin(2 * ph) + 0.15 * Math.sin(3 * ph) + 0.55 * (lpL - lpR * 0.2);
          L[i] = 0.10 * eng * Math.cos((pan + 1) * Math.PI * 0.25);
          R[i] = 0.10 * eng * Math.sin((pan + 1) * Math.PI * 0.25);
        }
      }),
    },
  ];
}

function runSlice(WorkletClass, wav, opts) {
  const startSec = opts.startSec ?? 0;
  const durSec = opts.durSec ?? wav.durSec;
  const balanceLR = !!opts.balanceLR;
  const s0 = Math.max(0, Math.min(wav.nFrames - BLK, Math.floor(startSec * wav.sr)));
  const n = Math.max(BLK, Math.min(wav.nFrames - s0, Math.floor(durSec * wav.sr)));
  const warmup = Math.min(Math.floor(n * 0.25), Math.floor(wav.sr * 0.6));

  let rScale = 1.0;
  if (balanceLR) {
    let sL = 0, sR = 0;
    for (let i = 0; i < n; i++) {
      const l = wav.L[s0 + i], r = wav.R[s0 + i];
      sL += l * l; sR += r * r;
    }
    rScale = Math.min(6.0, Math.sqrt((sL + 1e-12) / (sR + 1e-12)));
  }

  const proc = new WorkletClass({
    processorOptions: { heritage: !!opts.heritage, streamAdapt: !!opts.streamAdapt },
  });
  proc.port.onmessage({
    data: {
      cal: { mode: opts.mode, active: true, abMatch: !!opts.abMatch, speakerMode: true, sceneRespiration: "natural" },
      abMatch: !!opts.abMatch,
      landscape: true,
      s8uCal: true,
      neuralBypass: !!opts.neuralBypass,
      neuralBassDepth: opts.neuralBassDepth ?? 1.0,
      neuralVoiceRemix: opts.neuralVoiceRemix ?? 1.0,
      lookMode: opts.look ?? 0,
    },
  });

  const params = {
    immersion: new Float32Array([opts.immersion ?? 0.80]),
    voice: new Float32Array([opts.voice ?? 0.65]),
    bloom: new Float32Array([opts.bloom ?? 0.70]),
    reflections: new Float32Array([opts.reflections ?? 0.22]),
    subBody: new Float32Array([opts.subBody ?? 0.24]),
    speakerMode: new Float32Array([1.0]),
    dolby20: new Float32Array([opts.dolby20 ?? 0]),
    volNorm: new Float32Array([opts.volNorm ?? 0.60]),
    lookMode: new Float32Array([opts.look ?? 0]),
  };

  const outL = new Float32Array(n);
  const outR = new Float32Array(n);
  const inL = new Float32Array(BLK), inR = new Float32Array(BLK);
  const oL = new Float32Array(BLK), oR = new Float32Array(BLK);

  let inSq = 0, outSq = 0, inPk = 0, outPk = 0, softCnt = 0, totS = 0;
  let midSq = 0, sideSq = 0, minShHi = 1, maxStepDb = 0, prevRms = 0;
  let dlgActive = 0, maxDlg = 0, blocks = 0;
  let sV = 0, sX = 0, sM = 0, sA = 0;
  let pV = 0, pX = 0, pM = 0, pA = 0;
  let vMask = 0, lowOv = 0, bClean = 0;
  let nonFinite = 0;

  for (let i = 0; i + BLK <= n; i += BLK) {
    for (let k = 0; k < BLK; k++) {
      inL[k] = wav.L[s0 + i + k];
      inR[k] = balanceLR ? Math.max(-0.98, Math.min(0.98, wav.R[s0 + i + k] * rScale)) : wav.R[s0 + i + k];
    }
    proc.process([[inL, inR]], [[oL, oR]], params);
    outL.set(oL, i);
    outR.set(oR, i);

    if (i >= warmup) {
      let bSq = 0;
      for (let k = 0; k < BLK; k++) {
        const il = inL[k], ir = inR[k], ol = oL[k], or_ = oR[k];
        if (!Number.isFinite(ol) || !Number.isFinite(or_)) { nonFinite++; continue; }
        inSq += il * il + ir * ir;
        const o2 = ol * ol + or_ * or_;
        outSq += o2;
        bSq += o2;
        const m = 0.5 * (ol + or_), sd = 0.5 * (ol - or_);
        midSq += m * m;
        sideSq += sd * sd;
        const ip = Math.max(Math.abs(il), Math.abs(ir));
        const op = Math.max(Math.abs(ol), Math.abs(or_));
        if (ip > inPk) inPk = ip;
        if (op > outPk) outPk = op;
        if (op > 0.875) softCnt++;
        totS++;
      }
      const r = Math.sqrt(bSq / (BLK * 2));
      if (prevRms > 1e-3 && r > 1e-3) {
        const d = Math.abs(20 * Math.log10(r / prevRms));
        if (d > maxStepDb) maxStepDb = d;
      }
      prevRms = r;

      blocks++;
      if ((proc.shareHi ?? 1) < minShHi) minShHi = proc.shareHi;
      if ((proc.dlgConf ?? 0) > maxDlg) maxDlg = proc.dlgConf;
      if ((proc.dlgConf ?? 0) > 0.20) dlgActive++;

      const sv = proc.stemVoice || 0, sx = proc.stemSfx || 0, sm = proc.stemMusic || 0, sa = proc.stemAmb || 0;
      sV += sv; sX += sx; sM += sm; sA += sa;
      if (sv > pV) pV = sv;
      if (sx > pX) pX = sx;
      if (sm > pM) pM = sm;
      if (sa > pA) pA = sa;
      vMask += proc.nsVoiceMasking || 0;
      lowOv += proc.nsLowOverlap || 0;
      bClean += proc.nsBassClean || 0;
    }
  }

  const inRms = Math.sqrt(inSq / Math.max(1, totS * 2));
  const outRms = Math.sqrt(outSq / Math.max(1, totS * 2));
  const inCrest = 20 * Math.log10((inPk + 1e-9) / (inRms + 1e-9));
  const outCrest = 20 * Math.log10((outPk + 1e-9) / (outRms + 1e-9));
  const mid = Float32Array.from(outL, (v, idx) => 0.5 * (v + outR[idx]));
  const side = Float32Array.from(outL, (v, idx) => 0.5 * (v - outR[idx]));
  const invB = 1 / Math.max(1, blocks);

  return {
    nonFinite,
    inRmsDb: 20 * Math.log10(inRms + 1e-12),
    dRmsDb: 20 * Math.log10((outRms + 1e-9) / (inRms + 1e-9)),
    rmsDb: 10 * Math.log10(((midSq + sideSq) / Math.max(1, totS)) + 1e-18),
    smDb: 10 * Math.log10((sideSq + 1e-18) / (midSq + 1e-18)),
    crestDrop: inCrest - outCrest,
    outPk,
    softPct: (softCnt / Math.max(1, totS)) * 100,
    minShHi,
    maxStepDb,
    abDb: proc.abGainDb || 0,
    dlgPct: (dlgActive / Math.max(1, blocks)) * 100,
    maxDlg,
    stemsAvg: [sV * invB, sX * invB, sM * invB, sA * invB],
    stemsPeak: [pV, pX, pM, pA],
    vMask: vMask * invB,
    lowOv: lowOv * invB,
    bClean: bClean * invB,
    psdM: computeBandPsdDb(mid, warmup, wav.sr),
    psdS: computeBandPsdDb(side, warmup, wav.sr),
  };
}


// =====================================================================
// banc-scenes.mjs — Banc de scènes multi-contextes (mesure, ne modifie rien)
// Mesure toutes les boucles du moteur sur des fenêtres réparties dans les
// 6 enregistrements réels, en mode par défaut (Next+Héritage HP), avec et
// sans moteur neuronal, pour calibrer les seuils sur distributions réelles.
// Usage : node scripts/banc-scenes.mjs [--json docs/scenes-baseline.json]
// =====================================================================

const WAVS = [
  { file: "public/assets/aistudio/Personnalis__1_5cd724c0.wav", note: "haute-dynamique (ancre action)" },
  { file: "public/assets/aistudio/Personnalis__2_c831cf42.wav", note: "dialogue/musique (ancre dialogue)" },
  { file: "public/assets/aistudio/Personnalis__3_81a41ee3.wav", note: "haute-dynamique (ancre action)" },
  { file: "public/assets/aistudio/Personnalis__4_6599061e.wav", note: "contenu libre" },
  { file: "public/assets/aistudio/Personnalis__5_ce562749.wav", note: "contenu libre" },
  { file: "public/assets/aistudio/Personnalis__6_77396a68.wav", note: "calme equilibre (ancre calme)" },
];
const HER = { mode: "next", heritage: true, abMatch: true, dolby20: 1, immersion: 0.54, voice: 0.66, bloom: 0.49, reflections: 0.07, subBody: 0.1584, volNorm: 0.60, look: 0 };
const WIN = 12, FRACS = [0.15, 0.50, 0.85];
const jsonOut = (() => {
  const i = process.argv.indexOf("--json");
  return i > 0 ? process.argv[i + 1] : null;
})();

const rows = [];
for (const w of WAVS) {
  const wav = readWav(path.resolve(ROOT, w.file));
  const cls = loadWorkletClass(wav.sr);
  const starts = FRACS.map((f) => Math.min(Math.max(0, wav.durSec - WIN), Math.max(1, f * (wav.durSec - WIN))));
  for (let wi = 0; wi < starts.length; wi++) {
    const s0 = starts[wi];
    const on = runSlice(cls, wav, { ...HER, startSec: s0, durSec: WIN });
    const off = runSlice(cls, wav, { ...HER, startSec: s0, durSec: WIN, neuralBypass: true });
    const totDb = 20 * Math.log10(10 ** (on.rmsDb / 20) + 1e-12);
    const ctx = {
      voix: Math.max(on.maxDlg / 0.20, on.stemsPeak[0] / 0.45),
      musique: on.stemsAvg[2] / 0.40,
      action: Math.max(on.stemsAvg[1] / 0.55, Math.min(1.5, Math.max(0, (on.psdM[0] - 30) / 25)) * 0.5 + Math.max(0, on.crestDrop) / 4 * 0.5),
      calme: Math.max(0, 1 - (on.stemsAvg[1] + on.stemsAvg[2]) / 0.7) * Math.max(0.1, 1 - on.maxDlg / 0.2),
    };
    rows.push({
      file: path.basename(w.file), note: w.note, start: Math.round(s0), dur: WIN,
      contexte: Object.fromEntries(Object.entries(ctx).map(([k, v]) => [k, +(Math.max(0, v)).toFixed(2)])),
      dRmsDb: +on.dRmsDb.toFixed(2), abDb: +on.abDb.toFixed(2), crestDrop: +on.crestDrop.toFixed(2),
      minShHi: +on.minShHi.toFixed(2), dlgPct: +on.dlgPct.toFixed(1), maxDlg: +on.maxDlg.toFixed(3),
      stems: on.stemsAvg.map((x) => +x.toFixed(3)), stemsPk: on.stemsPeak.map((x) => +x.toFixed(2)),
      vMask: +on.vMask.toFixed(3), lowOv: +on.lowOv.toFixed(3), bClean: +on.bClean.toFixed(3),
      maxStepDb: +on.maxStepDb.toFixed(2), smDb: +on.smDb.toFixed(2),
      psdM: Array.from(on.psdM, (x) => +x.toFixed(1)), psdS: Array.from(on.psdS, (x) => +x.toFixed(1)),
      neur: { dRms: +(on.dRmsDb - off.dRmsDb).toFixed(2), dMid: Array.from(on.psdM, (x, i) => +(x - off.psdM[i]).toFixed(2)) },
    });
  }
}

const f2 = (x) => x.toFixed(2).padStart(6);
console.log("\n=== BANC DE SCENES — distributions reelles (defaut Next+Heritage HP) ===");
for (const r of rows) {
  const c = r.contexte;
  const dom = Object.entries(c).sort((a, b) => b[1] - a[1])[0][0].toUpperCase();
  console.log(`\n[${dom}] ${r.file} @${r.start}s (${r.note})`);
  console.log(`  ctx V/M/A/C=${c.voix}/${c.musique}/${c.action}/${c.calme} | dRms=${f2(r.dRmsDb)} ab=${f2(r.abDb)} crest=${f2(r.crestDrop)} shHi=${f2(r.minShHi)} maxStep=${f2(r.maxStepDb)} | dlg=${r.dlgPct}% maxDlg=${r.maxDlg}`);
  console.log(`  stems=${r.stems.join("/")} pk=${r.stemsPk.join("/")} | vMask=${r.vMask} lowOv=${r.lowOv} bClean=${r.bClean} | S/M=${f2(r.smDb)}dB`);
  console.log(`  MID : ${Array.from(r.psdM, (x, i) => `${BAND_DEF[i].name}:${x.toFixed(1)}`).join(" ")}`);
  console.log(`  NEUR: dRms=${r.neur.dRms} dMid=${r.neur.dMid.join(" ")}`);
}
if (jsonOut) {
  fs.mkdirSync(path.dirname(path.resolve(ROOT, jsonOut)), { recursive: true });
  fs.writeFileSync(path.resolve(ROOT, jsonOut), JSON.stringify({ genBy: "banc-scenes.mjs", profile: "Heritage-D20", winSec: WIN, rows }, null, 1));
  console.log(`\nJSON: ${jsonOut} (${rows.length} fenetres)`);
}
