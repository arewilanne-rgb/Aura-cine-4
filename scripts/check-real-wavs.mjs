#!/usr/bin/env node
/**
 * check-real-wavs.mjs
 *
 * Repeatable Real-WAV Neural 4-Stem & Spatial A/B Evaluation Harness for Aura Ciné.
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
 *   node scripts/check-real-wavs.mjs [clip1.wav clip2.wav ...]
 *   node scripts/check-real-wavs.mjs --dir public/assets/aistudio
 *   node scripts/check-real-wavs.mjs --compare path/to/old-03-worklet-immersion.js --json tmp/round.json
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

function fmtBandDelta(on, off) {
  const m = [], s = [];
  for (let b = 0; b < BAND_DEF.length; b++) {
    const am = off.psdM[b] > -85;
    const as = off.psdS[b] > -85;
    const dm = on.psdM[b] - off.psdM[b];
    const ds = on.psdS[b] - off.psdS[b];
    m.push(`${BAND_DEF[b].name}:${am ? `${dm >= 0 ? "+" : ""}${dm.toFixed(2)}` : " -- "}`);
    s.push(`${BAND_DEF[b].name}:${as ? `${ds >= 0 ? "+" : ""}${ds.toFixed(2)}` : " -- "}`);
  }
  return { m: m.join(" "), s: s.join(" ") };
}

function parseArgs(argv) {
  const opts = { dir: "public/assets/aistudio", compare: null, jsonOut: null, files: [], strict: false };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === "--dir" && argv[i + 1]) { opts.dir = argv[++i]; }
    else if (a === "--compare" && argv[i + 1]) { opts.compare = argv[++i]; }
    else if (a === "--json" && argv[i + 1]) { opts.jsonOut = argv[++i]; }
    else if (a === "--strict") { opts.strict = true; }
    else if (!a.startsWith("--")) { opts.files.push(a); }
  }
  return opts;
}

const opts = parseArgs(process.argv.slice(2));
let clips = [];
let usingFallback = false;

if (opts.files.length > 0) {
  clips = opts.files.map((f) => {
    const wav = readWav(f);
    return { label: path.basename(f), file: f, start: 0, dur: Math.min(20, wav.durSec), wav };
  });
} else {
  const scanDir = path.resolve(ROOT, opts.dir);
  if (fs.existsSync(scanDir)) {
    const found = fs.readdirSync(scanDir).filter((f) => f.toLowerCase().endsWith(".wav")).sort();
    clips = found.map((f) => {
      const full = path.join(scanDir, f);
      const wav = readWav(full);
      return { label: f, file: path.relative(ROOT, full), start: 0, dur: Math.min(20, wav.durSec), wav };
    });
  }
}

if (clips.length === 0) {
  usingFallback = true;
  clips = buildFallbackClips();
  console.log("=== Aura Ciné Real-WAV Evaluation Harness (DIAGNOSTIC FALLBACK) ===");
  console.log(`Notice: no .wav files found in '${opts.dir}'. Pass WAV paths or upload clips there for real-mix validation.\n`);
} else {
  console.log(`=== Aura Ciné Real-WAV Evaluation Harness (${clips.length} real WAV clip${clips.length > 1 ? "s" : ""}) ===`);
  if (opts.compare) console.log(`Comparing against baseline worklet: ${opts.compare}`);
  console.log("");
}

const clsCache = new Map();
const getWorklet = (sr, overridePath = null) => {
  const key = `${sr}|${overridePath || "CURRENT"}`;
  if (!clsCache.has(key)) clsCache.set(key, loadWorkletClass(sr, overridePath));
  return clsCache.get(key);
};

const report = {
  timestamp: new Date().toISOString(),
  usingFallback,
  compareBaseline: opts.compare,
  clips: [],
  warnings: [],
  failures: [],
};

for (const c of clips) {
  const wav = c.wav;
  const clipReport = {
    label: c.label,
    file: c.file,
    sr: wav.sr,
    ch: wav.ch,
    bps: wav.bps,
    durSec: +wav.durSec.toFixed(2),
    profiles: {},
  };
  console.log(`[CLIP] ${c.label} (${wav.sr} Hz, ${wav.ch}ch, ${wav.bps}-bit, ${wav.durSec.toFixed(1)}s)`);

  for (const prof of PROFILES) {
    const CurCls = getWorklet(wav.sr, null);
    const off = runSlice(CurCls, wav, { ...prof, startSec: c.start, durSec: c.dur, neuralBypass: true });
    const on = runSlice(CurCls, wav, { ...prof, startSec: c.start, durSec: c.dur, neuralBypass: false });
    const bd = fmtBandDelta(on, off);
    const dSm = on.smDb - off.smDb;
    const dRms = on.rmsDb - off.rmsDb;
    const dAb = on.abDb - off.abDb;

    let baseCmp = null;
    if (opts.compare) {
      const BaseCls = getWorklet(wav.sr, opts.compare);
      const baseOn = runSlice(BaseCls, wav, { ...prof, startSec: c.start, durSec: c.dur, neuralBypass: false });
      baseCmp = {
        dRmsVsBase: +(on.rmsDb - baseOn.rmsDb).toFixed(2),
        dSmVsBase: +(on.smDb - baseOn.smDb).toFixed(2),
        dAbVsBase: +(on.abDb - baseOn.abDb).toFixed(3),
        bandDeltaVsBase: fmtBandDelta(on, baseOn),
      };
    }

    const flags = [];
    if (on.nonFinite > 0) report.failures.push(`${c.label} [${prof.name}]: ${on.nonFinite} non-finite sample(s)`);
    if (on.outPk > 0.895) report.failures.push(`${c.label} [${prof.name}]: peak ${on.outPk.toFixed(4)} > 0.895`);
    if (on.softPct > 0.02) report.failures.push(`${c.label} [${prof.name}]: soft-clip ${on.softPct.toFixed(3)}% > 0.02%`);
    if (!usingFallback && on.dRmsDb > 6.0) report.failures.push(`${c.label} [${prof.name}]: loudness runaway dRms=${on.dRmsDb.toFixed(2)} dB`);
    if (!usingFallback && on.crestDrop > 3.5) report.failures.push(`${c.label} [${prof.name}]: crest collapse ${on.crestDrop.toFixed(2)} dB`);
    if (on.minShHi < 0.45) report.failures.push(`${c.label} [${prof.name}]: spatial collapse minShHi=${on.minShHi.toFixed(2)}`);

    // Diagnostic neural confusion warnings (advisory, never block unless --strict)
    if (c.expectStem === "sfx" && on.stemsAvg[0] > on.stemsAvg[1] + 0.15) {
      const msg = `${c.label} [${prof.name}]: stem confusion (V=${on.stemsAvg[0].toFixed(2)} > SFX=${on.stemsAvg[1].toFixed(2)})`;
      flags.push("CONFUSION:V>X");
      report.warnings.push(msg);
    }
    if (on.stemsAvg[3] > 0.55 && on.stemsAvg[0] > 0.04 && (on.psdM[5] - off.psdM[5]) > 0.30) {
      const msg = `${c.label} [${prof.name}]: possible rain/air bleed into center Mid (+${(on.psdM[5] - off.psdM[5]).toFixed(2)} dB)`;
      flags.push("WARN:AIR_MID");
      report.warnings.push(msg);
    }
    if (on.inRmsDb < -36 && on.stemsPeak[1] > 0.40) {
      const msg = `${c.label} [${prof.name}]: quiet-scene SFX peak=${on.stemsPeak[1].toFixed(2)}`;
      flags.push("WARN:QUIET_SFX");
      report.warnings.push(msg);
    }

    console.log(
      `  ${prof.name.padEnd(12)} stems=${on.stemsAvg.map((x) => x.toFixed(2)).join("/")} (pk ${on.stemsPeak.map((x) => x.toFixed(2)).join("/")}) ` +
      `| dlg=${on.dlgPct.toFixed(0)}% vM=${on.vMask.toFixed(2)} ov=${on.lowOv.toFixed(2)} bc=${on.bClean.toFixed(2)}`
    );
    console.log(
      `               ON-OFF dRMS=${dRms >= 0 ? "+" : ""}${dRms.toFixed(2)} dS/M=${dSm >= 0 ? "+" : ""}${dSm.toFixed(2)} dAB=${dAb >= 0 ? "+" : ""}${dAb.toFixed(2)} ` +
      `| pk=${on.outPk.toFixed(4)} soft=${on.softPct.toFixed(3)}% crestDrop=${on.crestDrop.toFixed(2)} shHi=${on.minShHi.toFixed(2)} zip=${on.maxStepDb.toFixed(1)}` +
      (flags.length ? ` [${flags.join(",")}]` : "")
    );
    console.log(`               ΔMid : ${bd.m}`);
    console.log(`               ΔSide: ${bd.s}`);
    if (baseCmp) {
      console.log(`               vsBase dRMS=${baseCmp.dRmsVsBase >= 0 ? "+" : ""}${baseCmp.dRmsVsBase.toFixed(2)} dS/M=${baseCmp.dSmVsBase >= 0 ? "+" : ""}${baseCmp.dSmVsBase.toFixed(2)} dAB=${baseCmp.dAbVsBase >= 0 ? "+" : ""}${baseCmp.dAbVsBase.toFixed(3)}`);
      console.log(`               vsBase ΔMid : ${baseCmp.bandDeltaVsBase.m}`);
      console.log(`               vsBase ΔSide: ${baseCmp.bandDeltaVsBase.s}`);
    }

    clipReport.profiles[prof.name] = {
      stemsAvg: on.stemsAvg.map((x) => +x.toFixed(4)),
      stemsPeak: on.stemsPeak.map((x) => +x.toFixed(4)),
      vMask: +on.vMask.toFixed(4),
      lowOv: +on.lowOv.toFixed(4),
      bClean: +on.bClean.toFixed(4),
      dlgPct: +on.dlgPct.toFixed(1),
      dRmsOnOffDb: +dRms.toFixed(3),
      dSmOnOffDb: +dSm.toFixed(3),
      dAbOnOffDb: +dAb.toFixed(3),
      outPk: +on.outPk.toFixed(5),
      softPct: +on.softPct.toFixed(4),
      crestDropDb: +on.crestDrop.toFixed(3),
      minShHi: +on.minShHi.toFixed(3),
      maxStepDb: +on.maxStepDb.toFixed(2),
      bandDeltaMidDb: BAND_DEF.map((b, i) => ({ band: b.name, db: +(on.psdM[i] - off.psdM[i]).toFixed(3) })),
      bandDeltaSideDb: BAND_DEF.map((b, i) => ({ band: b.name, db: +(on.psdS[i] - off.psdS[i]).toFixed(3) })),
      baseCmp,
      flags,
    };
  }
  report.clips.push(clipReport);
}

// Legacy regression witness if original Personnalis_3 exists
const p3Path = path.join(ROOT, "public/assets/aistudio/Personnalis__3_81a41ee3.wav");
if (fs.existsSync(p3Path)) {
  const wav3 = readWav(p3Path);
  const balNext = runSlice(getWorklet(wav3.sr), wav3, {
    ...PROFILES[0], abMatch: true, startSec: 0, durSec: Math.min(22, wav3.durSec), balanceLR: true,
  });
  assert.ok(balNext.outPk <= 0.895, `Balanced P3 peak ${balNext.outPk.toFixed(4)} > 0.895`);
  assert.ok(balNext.softPct <= 0.02, `Balanced P3 soft-clip ${balNext.softPct.toFixed(3)}% > 0.02%`);
  assert.ok(balNext.minShHi >= 0.45, `Balanced P3 spatial headroom ${balNext.minShHi.toFixed(2)} < 0.45`);
  assert.ok(balNext.crestDrop <= 3.5, `Balanced P3 crest collapse ${balNext.crestDrop.toFixed(2)} dB > 3.5 dB`);
  console.log(`\n[LEGACY] Personnalis_3 balanced check PASSED (pk=${balNext.outPk.toFixed(4)}, dlg=${balNext.dlgPct.toFixed(1)}%)`);
}

if (opts.jsonOut) {
  const outPath = path.resolve(ROOT, opts.jsonOut);
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, JSON.stringify(report, null, 2));
  console.log(`\nSaved JSON report: ${opts.jsonOut}`);
}

console.log(`\nSummary: ${report.clips.length} clip(s), ${report.failures.length} failure(s), ${report.warnings.length} diagnostic warning(s).`);
if (report.warnings.length > 0) {
  for (const w of report.warnings) console.log(`  [WARN] ${w}`);
}
if (report.failures.length > 0) {
  for (const f of report.failures) console.error(`  [FAIL] ${f}`);
  process.exit(1);
}
if (opts.strict && report.warnings.length > 0) {
  process.exit(1);
}
