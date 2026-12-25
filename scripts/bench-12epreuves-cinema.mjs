#!/usr/bin/env node
/**
 * bench-6epreuves-cinema.mjs
 *
 * Master 6-criteria real cinematic mix evaluation bench for Aura Ciné.
 * Uses held-out 48 kHz studio recordings from /tmp/aura_cinema_corpus/manifest.json
 * (EARS p003/p008 studio speech, ESC-50 SFX/ambience, MUSDB18-7 test instrumental stems).
 *
 * Compares:
 *   - Aura Next + Héritage HP (default production profile)
 *   - v66 Pur (reference)
 *   - Next10 HP (non-heritage)
 *   - Sur-Mesure HP (custom)
 *   - Dry Source
 *
 * Usage:
 *   node scripts/bench-6epreuves-cinema.mjs [--assert] [--json path] [--only 1,2,3] [--compare old.js]
 */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const FS = 48000;
const BLK = 128;
const CORPUS_DIR = process.env.AURA_CORPUS_DIR || "/tmp/aura_cinema_corpus";
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

const args = process.argv.slice(2);
const ASSERT = args.includes("--assert");
const jsonIdx = args.indexOf("--json");
const JSON_OUT = jsonIdx >= 0 ? args[jsonIdx + 1] : null;
const onlyIdx = args.indexOf("--only");
const ONLY = onlyIdx >= 0 && args[onlyIdx + 1] ? new Set(args[onlyIdx + 1].split(",").map(Number)) : null;
const cmpIdx = args.indexOf("--compare");
const COMPARE_JS = cmpIdx >= 0 ? args[cmpIdx + 1] : null;

function loadWorkletClass(overrideWorkletPath = null) {
  const workletPath = overrideWorkletPath
    ? path.resolve(ROOT, overrideWorkletPath)
    : path.join(ROOT, "app/src/main/assets/aura/03-worklet-immersion.js");
  const src = fs.readFileSync(workletPath, "utf8").replace(/`;\s*$/, "");
  let Cls = null;
  class MockAudioWorkletProcessor {
    constructor() { this.port = { onmessage: null, postMessage: () => {} }; }
  }
  const loader = new Function("sampleRate", "AudioWorkletProcessor", "registerProcessor", src);
  loader(FS, MockAudioWorkletProcessor, (_n, c) => { Cls = c; });
  if (!Cls) throw new Error("Failed to load TraverseeImmersionWorklet");
  return Cls;
}

function readWav(filePath) {
  const buf = fs.readFileSync(filePath);
  let off = 12, audioFormat = 1, ch = 1, sr = FS, bps = 16, dataOff = 0, dataLen = 0;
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
  const stride = bps / 8;
  const n = Math.floor(dataLen / (ch * stride));
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  const rd = (p) => {
    if (audioFormat === 3 && bps === 32) return buf.readFloatLE(p);
    if (bps === 16) return buf.readInt16LE(p) / 32768;
    if (bps === 24) {
      let v = (buf[p + 2] << 16) | (buf[p + 1] << 8) | buf[p];
      if (v & 0x800000) v |= ~0xffffff;
      return v / 8388608;
    }
    return buf.readInt32LE(p) / 2147483648;
  };
  for (let i = 0; i < n; i++) {
    const p = dataOff + i * ch * stride;
    const l = rd(p);
    L[i] = l;
    R[i] = ch > 1 ? rd(p + stride) : l;
  }
  return { L, R, sr, ch, n };
}

function loadCorpus() {
  const mf = path.join(CORPUS_DIR, "manifest.json");
  if (!fs.existsSync(mf)) {
    throw new Error(`Missing ${mf}. Run: node scripts/prepare-cinema-6epreuves-corpus.mjs`);
  }
  const manifest = JSON.parse(fs.readFileSync(mf, "utf8"));
  const cache = new Map();
  const load = (rel) => {
    const full = path.join(CORPUS_DIR, rel);
    if (!cache.has(full)) cache.set(full, readWav(full));
    return cache.get(full);
  };
  return { manifest, load };
}

// Deterministic PRNG for room floor noise (only -55 dBFS subtle floor, all audio stems are real recordings)
function mkRng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6D2B79F5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 2147483648 - 1;
  };
}

function rms(arr, s0 = 0, s1 = arr.length) {
  let acc = 0;
  const n = Math.max(1, s1 - s0);
  for (let i = s0; i < s1; i++) acc += arr[i] * arr[i];
  return Math.sqrt(acc / n);
}

function rmsDb(arr, s0 = 0, s1 = arr.length) {
  return 20 * Math.log10(rms(arr, s0, s1) + 1e-12);
}

function maxAbs(arr, s0 = 0, s1 = arr.length) {
  let mx = 0;
  for (let i = s0; i < s1; i++) {
    const a = arr[i] < 0 ? -arr[i] : arr[i];
    if (a > mx) mx = a;
  }
  return mx;
}

function normToRms(buf, targetDb) {
  const r = rms(buf);
  if (r < 1e-8) return buf;
  const g = Math.pow(10, targetDb / 20) / r;
  const out = new Float32Array(buf.length);
  for (let i = 0; i < buf.length; i++) out[i] = buf[i] * g;
  return out;
}

function fitLenLoop(src, N, offset = 0) {
  const out = new Float32Array(N);
  const fade = Math.min(2400, Math.floor(src.length * 0.08));
  for (let i = 0; i < N; i++) {
    const idx = (i + offset) % src.length;
    let v = src[idx];
    if (idx < fade) v *= idx / fade;
    else if (src.length - idx < fade) v *= (src.length - idx) / fade;
    out[i] = v;
  }
  return out;
}

function fitLenTrim(src, N, skip = 0) {
  const out = new Float32Array(N);
  const avail = Math.min(N, Math.max(0, src.length - skip));
  for (let i = 0; i < avail; i++) out[i] = src[skip + i];
  return out;
}

function onePoleLp(src, cutoffHz) {
  const a = 1 - Math.exp((-2 * Math.PI * cutoffHz) / FS);
  const out = new Float32Array(src.length);
  let y = 0;
  for (let i = 0; i < src.length; i++) { y += a * (src[i] - y); out[i] = y; }
  return out;
}

function hpf60(src) {
  const w0 = (2 * Math.PI * 60) / FS, cs = Math.cos(w0), sn = Math.sin(w0);
  const alpha = sn / (2 * Math.SQRT1_2);
  const a0 = 1 + alpha, b0 = (1 + cs) * 0.5 / a0, b1 = -(1 + cs) / a0, b2 = b0;
  const a1 = (-2 * cs) / a0, a2 = (1 - alpha) / a0;
  const out = new Float32Array(src.length);
  let x1 = 0, x2 = 0, y1 = 0, y2 = 0;
  for (let i = 0; i < src.length; i++) {
    const x = src[i];
    const y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
    x2 = x1; x1 = x; y2 = y1; y1 = y; out[i] = y;
  }
  return out;
}

function delayArr(src, samples, gain = 1) {
  const out = new Float32Array(src.length);
  const d = Math.max(0, Math.round(samples));
  for (let i = d; i < src.length; i++) out[i] = src[i - d] * gain;
  return out;
}

function panLR(mono, pan /* -1..+1 */, targetL, targetR, gain = 1) {
  const ang = ((Math.max(-1, Math.min(1, pan)) + 1) * Math.PI) / 4;
  const gL = Math.cos(ang) * gain * Math.SQRT2;
  const gR = Math.sin(ang) * gain * Math.SQRT2;
  for (let i = 0; i < mono.length; i++) {
    targetL[i] += mono[i] * gL;
    targetR[i] += mono[i] * gR;
  }
}

// Fast radix-2 1024-pt Hann FFT for PSD measurements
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
    if (j > i) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
  }
  for (let len = 2; len <= PSD_N; len <<= 1) {
    const half = len >> 1, step = PSD_N / len;
    for (let i = 0; i < PSD_N; i += len) {
      for (let k = 0; k < half; k++) {
        const idx = k * step, c = psdCos[idx], s = psdSin[idx];
        const rr = re[i + k + half] * c - im[i + k + half] * s;
        const ii = re[i + k + half] * s + im[i + k + half] * c;
        re[i + k + half] = re[i + k] - rr; im[i + k + half] = im[i + k] - ii;
        re[i + k] += rr; im[i + k] += ii;
      }
    }
  }
}
function bandEnergy(sig, loHz, hiHz, s0 = 0, s1 = sig.length) {
  const re = new Float64Array(PSD_N), im = new Float64Array(PSD_N);
  const k0 = Math.max(1, Math.round((loHz * PSD_N) / FS));
  const k1 = Math.min(PSD_H - 1, Math.round((hiHz * PSD_N) / FS));
  let acc = 0, frames = 0;
  for (let p = s0; p + PSD_N <= s1; p += PSD_H) {
    for (let i = 0; i < PSD_N; i++) { re[i] = sig[p + i] * psdWin[i]; im[i] = 0; }
    fftInPlace(re, im);
    for (let k = k0; k <= k1; k++) acc += re[k] * re[k] + im[k] * im[k];
    frames++;
  }
  return acc / Math.max(1, frames * PSD_N * PSD_N * 0.375);
}
function bandDb(sig, loHz, hiHz, s0 = 0, s1 = sig.length) {
  return 10 * Math.log10(bandEnergy(sig, loHz, hiHz, s0, s1) + 1e-24);
}
function thirdOctSmoothSpectrum(L, R, s0, s1) {
  const re = new Float64Array(PSD_N), im = new Float64Array(PSD_N);
  const pwr = new Float64Array(PSD_H);
  let frames = 0;
  for (let p = s0; p + PSD_N <= s1; p += PSD_H) {
    for (let i = 0; i < PSD_N; i++) { re[i] = (L[p + i] + R[p + i]) * 0.5 * psdWin[i]; im[i] = 0; }
    fftInPlace(re, im);
    for (let k = 1; k < PSD_H; k++) pwr[k] += re[k] * re[k] + im[k] * im[k];
    frames++;
  }
  const db = new Float64Array(PSD_H);
  for (let k = 1; k < PSD_H; k++) db[k] = 10 * Math.log10(pwr[k] / Math.max(1, frames) + 1e-24);
  // Measure local notch depth in 1/3-octave windows from 300 Hz to 10 kHz
  const kStart = Math.round((300 * PSD_N) / FS), kEnd = Math.round((10000 * PSD_N) / FS);
  let maxNotch = 0;
  for (let k = kStart; k <= kEnd; k++) {
    const lo = Math.max(1, Math.floor(k / 1.122)), hi = Math.min(PSD_H - 1, Math.ceil(k * 1.122));
    let avg = 0, cnt = 0;
    for (let j = lo; j <= hi; j++) { avg += db[j]; cnt++; }
    avg /= cnt;
    const notch = avg - db[k];
    if (notch > maxNotch) maxNotch = notch;
  }
  return maxNotch;
}

function midSide(L, R, s0 = 0, s1 = L.length) {
  const n = s1 - s0;
  const M = new Float32Array(n), S = new Float32Array(n);
  for (let i = 0; i < n; i++) { M[i] = 0.5 * (L[s0 + i] + R[s0 + i]); S[i] = 0.5 * (L[s0 + i] - R[s0 + i]); }
  return { M, S };
}
function smRatioDb(L, R, s0 = 0, s1 = L.length) {
  let eM = 0, eS = 0;
  for (let i = s0; i < s1; i++) {
    const m = 0.5 * (L[i] + R[i]), s = 0.5 * (L[i] - R[i]);
    eM += m * m; eS += s * s;
  }
  return 10 * Math.log10((eS + 1e-18) / (eM + 1e-18));
}
function ildDb(L, R, s0 = 0, s1 = L.length) {
  let eL = 0, eR = 0;
  for (let i = s0; i < s1; i++) { eL += L[i] * L[i]; eR += R[i] * R[i]; }
  return 10 * Math.log10((eL + 1e-18) / (eR + 1e-18));
}
function lrCorr(L, R, s0 = 0, s1 = L.length) {
  let lr = 0, ll = 0, rr = 0;
  for (let i = s0; i < s1; i++) { lr += L[i] * R[i]; ll += L[i] * L[i]; rr += R[i] * R[i]; }
  return lr / (Math.sqrt(ll * rr) + 1e-18);
}
function pearson(a, b) {
  const n = a.length;
  let ma = 0, mb = 0;
  for (let i = 0; i < n; i++) { ma += a[i]; mb += b[i]; }
  ma /= n; mb /= n;
  let num = 0, da = 0, db = 0;
  for (let i = 0; i < n; i++) { const x = a[i] - ma, y = b[i] - mb; num += x * y; da += x * x; db += y * y; }
  return num / (Math.sqrt(da * db) + 1e-18);
}
const tpC25 = new Float64Array(8), tpC50 = new Float64Array(8), tpC75 = new Float64Array(8);
function fillTpPhase(u, dst) {
  let sum = 0;
  for (let j = 0; j < 8; j++) {
    const d = (3.0 + u) - j;
    const sinc = Math.abs(d) < 1e-12 ? 1.0 : Math.sin(Math.PI * d) / (Math.PI * d);
    const win = 0.5 + 0.5 * Math.cos((Math.PI * d) / 4.0);
    const c = sinc * win;
    dst[j] = c; sum += c;
  }
  const inv = 1.0 / sum;
  for (let j = 0; j < 8; j++) dst[j] *= inv;
}
fillTpPhase(0.25, tpC25); fillTpPhase(0.50, tpC50); fillTpPhase(0.75, tpC75);
function evalTp4x(buf, i) {
  let p25 = 0, p50 = 0, p75 = 0;
  const maxIdx = buf.length - 1;
  for (let j = 0; j < 8; j++) {
    const idx = i - 3 + j;
    const s = buf[idx < 0 ? 0 : idx > maxIdx ? maxIdx : idx];
    p25 += tpC25[j] * s;
    p50 += tpC50[j] * s;
    p75 += tpC75[j] * s;
  }
  const a0 = Math.abs(buf[i]), a25 = Math.abs(p25), a50 = Math.abs(p50), a75 = Math.abs(p75);
  return Math.max(a0, a25, a50, a75);
}
function alignDelay(ref, sig, maxLag = 1200) {
  const s0 = Math.min(ref.length - 8000, Math.floor(ref.length * 0.25));
  const len = Math.min(8000, ref.length - s0 - maxLag);
  if (len <= 512) return 0;
  let bestLag = 0, bestC = -1;
  for (let lag = 0; lag <= maxLag; lag += 4) {
    let acc = 0, e0 = 0, e1 = 0;
    for (let i = 0; i < len; i += 2) {
      const a = ref[s0 + i], b = sig[s0 + i + lag];
      acc += a * b; e0 += a * a; e1 += b * b;
    }
    const c = Math.abs(acc) / (Math.sqrt(e0 * e1) + 1e-18);
    if (c > bestC) { bestC = c; bestLag = lag; }
  }
  return bestLag;
}

const PROFILES = {
  heritage: { name: "Heritage", mode: "next", heritage: true, abMatch: true, d20: 1, imm: 0.54, voice: 0.66, bloom: 0.49, refl: 0.07, sub: 0.1584, vol: 0.60, look: 0 },
  v66:      { name: "v66",      mode: "v66",  heritage: false, abMatch: true, d20: 1, imm: 0.54, voice: 0.66, bloom: 0.49, refl: 0.07, sub: 0.1584, vol: 0.60, look: 0 },
  next10:   { name: "Next10",   mode: "next", heritage: false, abMatch: true, d20: 1, imm: 0.54, voice: 0.66, bloom: 0.49, refl: 0.07, sub: 0.1584, vol: 0.60, look: 0 },
  custom:   { name: "Custom",   mode: "custom", heritage: false, abMatch: true, d20: 1, imm: 0.54, voice: 0.66, bloom: 0.49, refl: 0.07, sub: 0.1584, vol: 0.60, look: 0 },
};

function runProfile(Cls, L, R, prof, ctrl = null) {
  const proc = new Cls({ processorOptions: { heritage: prof.heritage } });
  proc.port.onmessage({
    data: {
      cal: { mode: prof.mode, voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1, impactAttack: 1, impactBody: 1 },
      abMatch: prof.abMatch, abLock: false, s8uCal: true, landscape: true, respiration: 1,
      nightMode: false, cpuQualityTier: 2, streamAdapt: prof.heritage || prof.mode === "custom",
    },
  });
  const params = {
    immersion: new Float32Array([prof.imm]),
    voice: new Float32Array([prof.voice]),
    bloom: new Float32Array([prof.bloom]),
    reflections: new Float32Array([prof.refl]),
    subBody: new Float32Array([prof.sub]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([prof.d20]),
    volNorm: new Float32Array([prof.vol]),
    lookMode: new Float32Array([prof.look]),
  };
  const N = L.length;
  const oL = new Float32Array(N), oR = new Float32Array(N);
  const inL = new Float32Array(BLK), inR = new Float32Array(BLK);
  const outL = new Float32Array(BLK), outR = new Float32Array(BLK);
  const hopTrace = [];
  let tpMax = 0, softClip = 0, minShHi = 1, nonFinite = 0;
  let ctrlBufs = null;
  if (ctrl) {
    ctrlBufs = Array.from({ length: 6 }, () => new Float32Array(BLK));
  }
  let winMaxTdA = 0, winMaxBAtt = 0;
  for (let i = 0; i + BLK <= N; i += BLK) {
    inL.set(L.subarray(i, i + BLK));
    inR.set(R.subarray(i, i + BLK));
    const inputs = ctrlBufs ? [[inL, inR], ctrlBufs] : [[inL, inR]];
    if (ctrlBufs) {
      for (let c = 0; c < 6; c++) {
        if (ctrl[c]) ctrlBufs[c].set(ctrl[c].subarray(i, i + BLK));
        else ctrlBufs[c].fill(0);
      }
    }
    proc.process(inputs, [[outL, outR]], params);
    oL.set(outL, i); oR.set(outR, i);
    for (let k = 0; k < BLK; k++) {
      const a = outL[k], b = outR[k];
      if (!Number.isFinite(a) || !Number.isFinite(b)) nonFinite++;
      const pk = Math.max(Math.abs(a), Math.abs(b));
      if (pk > 0.875) softClip++;
      if (pk > tpMax) tpMax = pk;
    }
    if (proc.shareHi < minShHi) minShHi = proc.shareHi;
    if ((proc.tdA || 0) > winMaxTdA) winMaxTdA = proc.tdA || 0;
    if ((proc.bAtt || 0) > winMaxBAtt) winMaxBAtt = proc.bAtt || 0;
    if ((i & 2047) === 0) {
      hopTrace.push({
        t: i / FS,
        ab: proc.abGainDb || 0,
        dlg: proc.dlgConf || 0,
        v: proc.stemVoice || 0,
        x: proc.stemSfx || 0,
        m: proc.stemMusic || 0,
        a: proc.stemAmb || 0,
        tdA: winMaxTdA,
        bAtt: winMaxBAtt,
        shHi: proc.shareHi || 1,
        panAbs: proc.panAbs || 0,
      });
      winMaxTdA = 0;
      winMaxBAtt = 0;
    }
  }
  if (tpMax > 0.70) {
    for (let k = 0; k < N; k++) {
      const a = oL[k] < 0 ? -oL[k] : oL[k], b = oR[k] < 0 ? -oR[k] : oR[k];
      if (a > 0.70 || b > 0.70) {
        const ltp = evalTp4x(oL, k), rtp = evalTp4x(oR, k);
        if (ltp > tpMax) tpMax = ltp;
        if (rtp > tpMax) tpMax = rtp;
      }
    }
  }
  const lag = alignDelay(L, oL, 1024);
  return {
    L: oL, R: oR, lag,
    tpDb: 20 * Math.log10(tpMax + 1e-12),
    tpLin: tpMax,
    softPct: (100 * softClip) / N,
    minShHi, nonFinite,
    latencySamp: (proc.vfN || 0) + (proc.laLen || 0),
    trace: hopTrace,
  };
}

function clamp01(x) { return Math.max(0, Math.min(1, x)); }
function scoreRange(val, lo, hi, softMargin) {
  if (val >= lo && val <= hi) return 100;
  const dist = val < lo ? lo - val : val - hi;
  return Math.round(100 * clamp01(1 - dist / softMargin));
}
function scoreMin(val, target, floor) {
  if (val >= target) return 100;
  return Math.round(100 * clamp01((val - floor) / (target - floor)));
}
function scoreMax(val, target, ceil) {
  if (val <= target) return 100;
  return Math.round(100 * clamp01((ceil - val) / (ceil - target)));
}
function mean(arr) { return arr.reduce((a, x) => a + x, 0) / Math.max(1, arr.length); }

function buildVoiceTake(corpus, spkId, cat, targetDb, N, skipSec = 0) {
  let list = corpus.manifest.voice[spkId]?.[cat] || [];
  if (!list.length) list = corpus.manifest.voice[spkId]?.freeform || corpus.manifest.voice[spkId]?.emo || [];
  if (!list.length) throw new Error(`No EARS take for ${spkId}/${cat}`);
  const out = new Float32Array(N);
  let pos = 0, idx = 0;
  while (pos < N) {
    const w = corpus.load(list[idx % list.length]);
    const skip = idx === 0 ? Math.min(Math.floor(skipSec * FS), Math.floor(w.n * 0.25)) : 0;
    const take = w.L.subarray(skip);
    const n = Math.min(take.length, N - pos);
    out.set(take.subarray(0, n), pos);
    pos += n + Math.floor(0.25 * FS); // natural 250ms breath gap
    idx++;
  }
  return normToRms(hpf60(out), targetDb);
}

function getEsc(corpus, cat, idx = 0) {
  let list = corpus.manifest.esc50[cat] || [];
  if (!list.length && cat === "applause") list = corpus.manifest.esc50.rain || corpus.manifest.esc50.wind || [];
  if (!list.length) throw new Error(`Missing ESC-50 category: ${cat}`);
  return corpus.load(list[idx % list.length]).L;
}

function decorrelatePair(mono, delayMs = 17) {
  const d = Math.round((delayMs * FS) / 1000);
  const L = new Float32Array(mono.length), R = new Float32Array(mono.length);
  for (let i = 0; i < mono.length; i++) {
    L[i] = mono[i];
    R[i] = i >= d ? mono[i - d] : -mono[i];
  }
  return { L, R };
}

function makeRoomFloor(N, db = -55) {
  const rng = mkRng(4242);
  const g = Math.pow(10, db / 20) * Math.sqrt(3);
  const rawL = new Float32Array(N), rawR = new Float32Array(N);
  for (let i = 0; i < N; i++) { rawL[i] = rng() * g; rawR[i] = rng() * g; }
  return { L: onePoleLp(rawL, 2800), R: onePoleLp(rawR, 2800) };
}

function simulateHeadShift(L, R, offsetM, spkHalf = 0.159, dist = 0.55) {
  // Exact acoustic 2-speaker ITD + inverse-distance ILD sum at listener's ears
  const c = 343, headR = 0.0875;
  const dL = Math.hypot(offsetM + spkHalf, dist);
  const dR = Math.hypot(offsetM - spkHalf, dist);
  const delaySampL = Math.round(((dL - Math.min(dL, dR)) / c) * FS);
  const delaySampR = Math.round(((dR - Math.min(dL, dR)) / c) * FS);
  const gL = dist / dL, gR = dist / dR;
  const N = L.length;
  const sum = new Float32Array(N);
  for (let i = Math.max(delaySampL, delaySampR); i < N; i++) {
    sum[i] = L[i - delaySampL] * gL + R[i - delaySampR] * gR;
  }
  return sum;
}

// ---------- ÉPREUVE 1 : L'INCARNATION HUMAINE ----------
function runEpreuve1(Cls, corpus) {
  const dur = 10, N = dur * FS;
  const vEmo = buildVoiceTake(corpus, "p003", "emo", -22, N, 0.2);
  const vWhi = buildVoiceTake(corpus, "p003", "whisper", -26, N, 0.1);
  const voice = new Float32Array(N);
  for (let i = 0; i < N; i++) voice[i] = i < 5 * FS ? vEmo[i] : vWhi[i];
  const fl = makeRoomFloor(N, -55);
  const L = new Float32Array(N), R = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const er = (i > 580 ? 0.06 * voice[i - 580] : 0) + (i > 1120 ? 0.03 * voice[i - 1120] : 0);
    L[i] = voice[i] + fl.L[i] + er;
    R[i] = voice[i] + fl.R[i] + er * 0.92;
  }
  const warm = FS * 1;
  const h = runProfile(Cls, L, R, PROFILES.heritage);
  const v66 = runProfile(Cls, L, R, PROFILES.v66);
  const msDry = midSide(L, R, warm, N - h.lag);
  const msH = midSide(h.L, h.R, warm + h.lag, N);
  const msV = midSide(v66.L, v66.R, warm + v66.lag, N);

  const dChest = bandDb(msH.M, 120, 250) - bandDb(msDry.M, 120, 250);
  const dAir = bandDb(msH.M, 3500, 9000) - bandDb(msDry.M, 3500, 9000);
  const dHarsh = bandDb(msH.M, 3000, 4500) - bandDb(msDry.M, 3000, 4500);
  // Emotional micro-dynamics (20 ms envelope correlation)
  const win20 = Math.round(0.02 * FS);
  const eDry = [], eH = [];
  let sumTailDry = 0, sumTailH = 0, tailCnt = 0;
  let sumFloorDry = 0, sumFloorH = 0, floorCnt = 0;
  for (let p = warm; p + win20 < N - h.lag; p += win20) {
    const rd = rms(msDry.M, p - warm, p - warm + win20);
    const rh = rms(msH.M, p - warm, p - warm + win20);
    eDry.push(rd); eH.push(rh);
    const db = 20 * Math.log10(rd + 1e-12);
    if (db >= -45 && db <= -28) { sumTailDry += rd * rd; sumTailH += rh * rh; tailCnt++; }
    if (db < -48) { sumFloorDry += rd * rd; sumFloorH += rh * rh; floorCnt++; }
  }
  const envCorr = pearson(eDry, eH);
  const tailDeltaDb = tailCnt ? 10 * Math.log10((sumTailH + 1e-18) / (sumTailDry + 1e-18)) : 0;
  const floorLiftDb = floorCnt ? 10 * Math.log10((sumFloorH + 1e-18) / (sumFloorDry + 1e-18)) : 0;
  const crestDry = 20 * Math.log10(maxAbs(msDry.M) / (rms(msDry.M) + 1e-12));
  const crestH = 20 * Math.log10(maxAbs(msH.M) / (rms(msH.M) + 1e-12));
  const crestDrop = crestDry - crestH;
  const smH = smRatioDb(h.L, h.R, warm + h.lag, N);
  const smV = smRatioDb(v66.L, v66.R, warm + v66.lag, N);
  const abDrift = Math.max(...h.trace.filter((x) => x.t > 1).map((x) => Math.abs(x.ab)));

  const subs = {
    chest: scoreRange(dChest, -0.4, 2.2, 2.0),
    breathAir: scoreRange(dAir, 0.2, 3.0, 2.0),
    noHarsh: scoreMax(dHarsh, 1.5, 4.0),
    microDyn: scoreMin(envCorr, 0.96, 0.85),
    crest: scoreMax(crestDrop, 1.2, 3.5),
    syllTail: scoreRange(tailDeltaDb, -1.5, 2.5, 3.0),
    roomDist: scoreRange(smH - smV, -2.5, 2.5, 3.0),
    quietFloor: scoreMax(floorLiftDb, 1.0, 4.0),
    abStable: scoreMax(abDrift, 1.5, 3.5),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 1, title: "L'incarnation humaine", score, subs,
    metrics: {
      dChestDb: +dChest.toFixed(2), dAirDb: +dAir.toFixed(2), dHarshDb: +dHarsh.toFixed(2),
      envCorr: +envCorr.toFixed(4), crestDropDb: +crestDrop.toFixed(2),
      tailDeltaDb: +tailDeltaDb.toFixed(2), floorLiftDb: +floorLiftDb.toFixed(2),
      smVsV66Db: +(smH - smV).toFixed(2), abDriftDb: +abDrift.toFixed(2),
      tpDb: +h.tpDb.toFixed(2),
    },
  };
}

// ---------- ÉPREUVE 2 : LE DIALOGUE MASQUÉ ----------
function runEpreuve2(Cls, corpus) {
  const dur = 8, N = dur * FS, warm = 1 * FS;
  const spkA = buildVoiceTake(corpus, "p003", "regular", -20, N, 0.1);
  const spkB = buildVoiceTake(corpus, "p008", "freeform", -21, N, 0.2);
  // Alternate A (center) & B (off-center +0.28) with overlap so both center stability & 2-speaker separation are tested
  const aL = new Float32Array(N), aR = new Float32Array(N);
  const bL = new Float32Array(N), bR = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const gA = (t < 4.5) ? 1 : (t > 6 ? 0.6 : 0.0);
    const gB = (t > 3.0) ? 1 : 0.0;
    aL[i] = spkA[i] * gA; aR[i] = spkA[i] * gA;
    const ang = ((0.28 + 1) * Math.PI) / 4;
    bL[i] = spkB[i] * gB * Math.cos(ang) * Math.SQRT2;
    bR[i] = spkB[i] * gB * Math.sin(ang) * Math.SQRT2;
  }
  const musW = corpus.load(corpus.manifest.music[0]);
  const scenes = [
    {
      name: "Bataille",
      bgL: fitLenLoop(normToRms(getEsc(corpus, "thunderstorm", 0), -18), N),
      bgR: fitLenLoop(normToRms(getEsc(corpus, "fireworks", 0), -19), N),
    },
    {
      name: "Pluie",
      ...(() => { const d = decorrelatePair(fitLenLoop(normToRms(getEsc(corpus, "rain", 0), -19), N), 19); return { bgL: d.L, bgR: d.R }; })(),
    },
    {
      name: "Orchestre",
      bgL: fitLenLoop(normToRms(musW.L, -18), N),
      bgR: fitLenLoop(normToRms(musW.R, -18), N),
    },
  ];

  const details = {};
  const subScores = [];
  for (const sc of scenes) {
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) {
      L[i] = aL[i] + bL[i] + sc.bgL[i];
      R[i] = aR[i] + bR[i] + sc.bgR[i];
    }
    const h = runProfile(Cls, L, R, PROFILES.heritage);
    const v66 = runProfile(Cls, L, R, PROFILES.v66);
    const bgOnlyH = runProfile(Cls, sc.bgL, sc.bgR, PROFILES.heritage);

    // Measure SNR improvement in 1-3.5 kHz by comparing (Voice+BG) - (BG only) vs Dry
    const msBgH = midSide(bgOnlyH.L, bgOnlyH.R, warm + bgOnlyH.lag, N);
    const msMixH = midSide(h.L, h.R, warm + h.lag, N);
    const msMixV = midSide(v66.L, v66.R, warm + v66.lag, N);
    const msBgDry = midSide(sc.bgL, sc.bgR, warm, N - h.lag);
    const msMixDry = midSide(L, R, warm, N - h.lag);

    const eMixH = bandDb(msMixH.M, 1000, 3500);
    const eBgH = bandDb(msBgH.M, 1000, 3500);
    const eMixV = bandDb(msMixV.M, 1000, 3500);
    const eMixDry = bandDb(msMixDry.M, 1000, 3500);
    const eBgDry = bandDb(msBgDry.M, 1000, 3500);
    const snrDry = eMixDry - eBgDry;
    const snrH = eMixH - eBgH;
    const snrV = eMixV - eBgH;
    const snrGainVsDry = snrH - snrDry;
    const snrGainVsV66 = snrH - snrV;

    // Out-of-voice music/rain preservation (80-280 Hz & 4-10 kHz)
    const bgLowDelta = bandDb(msMixH.M, 80, 280) - bandDb(msMixDry.M, 80, 280);
    const bgHiDelta = bandDb(msMixH.S, 4000, 10000) - bandDb(msMixDry.S, 4000, 10000);
    // Center speaker A stability (1.0..2.8s solo A over BG vs BG only)
    const ildMixA = ildDb(h.L, h.R, Math.round(1.2 * FS) + h.lag, Math.round(2.8 * FS) + h.lag);
    const ildDryA = ildDb(L, R, Math.round(1.2 * FS), Math.round(2.8 * FS));
    const centerShift = Math.abs(ildMixA - ildDryA);
    // Speaker B (4.7..5.9s solo B over BG) ILD preservation vs Dry
    const ildDryB = ildDb(L, R, Math.round(4.7 * FS), Math.round(5.9 * FS));
    const ildMixB = ildDb(h.L, h.R, Math.round(4.7 * FS) + h.lag, Math.round(5.9 * FS) + h.lag);
    const bSepKeep = Math.abs(ildDryB) > 0.3 ? (ildMixB / ildDryB) : 1.0;

    // Check active voice detection (either dlg or stemVoice)
    const tr = h.trace.filter((x) => x.t > 1.0 && x.t < 4.5);
    const maxDet = Math.max(...tr.map((x) => Math.max(x.dlg, x.v)));

    const scSubs = {
      snrDry: scoreMin(snrGainVsDry, 0.5, -2.5),
      snrV66: scoreMin(snrGainVsV66, 0.0, -2.0),
      bgKeepLow: scoreRange(bgLowDelta, -1.5, 2.5, 3.0),
      bgKeepHi: scoreMin(bgHiDelta, -1.0, -4.0),
      centerLock: scoreMax(centerShift, 0.8, 3.0),
      spkBSep: scoreRange(bSepKeep, 0.70, 1.45, 0.50),
      detect: scoreMin(maxDet, 0.18, 0.02),
    };
    const scScore = Math.round(mean(Object.values(scSubs)));
    subScores.push(scScore);
    details[sc.name] = {
      score: scScore,
      snrGainVsDry: +snrGainVsDry.toFixed(2), snrGainVsV66: +snrGainVsV66.toFixed(2),
      bgLowDelta: +bgLowDelta.toFixed(2), bgHiDelta: +bgHiDelta.toFixed(2),
      centerShiftDb: +centerShift.toFixed(2), bSepKeep: +bSepKeep.toFixed(2),
      maxDet: +maxDet.toFixed(3),
    };
  }
  const score = Math.round(mean(subScores));
  return { id: 2, title: "Le dialogue masqué", score, scenes: details };
}

// ---------- ÉPREUVE 3 : LA PROFONDEUR TRIDIMENSIONNELLE (Réf. v66) ----------
function runEpreuve3(Cls, corpus) {
  const dur = 10, N = dur * FS, warm = 1 * FS;
  const p1 = buildVoiceTake(corpus, "p003", "regular", -20, N, 0.0); // close center
  const p2 = fitLenLoop(normToRms(getEsc(corpus, "footsteps", 0), -25), N); // near objects ±20%
  const p3 = buildVoiceTake(corpus, "p008", "regular", -30, N, 0.4); // secondary voice -10 dB ±45%
  const p4 = onePoleLp(fitLenLoop(normToRms(getEsc(corpus, "engine", 0), -28), N), 2200); // background vehicle
  const p5 = decorrelatePair(fitLenLoop(normToRms(getEsc(corpus, "applause", 0), -34), N), 29); // distant ambience

  const L = new Float32Array(N), R = new Float32Array(N);
  panLR(p1, 0.0, L, R, 1.0);
  panLR(p2, -0.20, L, R, 1.0);
  panLR(p3, 0.45, L, R, 0.85);
  panLR(delayArr(p3, 0.018 * FS, 0.35), -0.45, L, R, 0.5);
  panLR(p4, -0.35, L, R, 1.0);
  for (let i = 0; i < N; i++) { L[i] += p5.L[i]; R[i] += p5.R[i]; }

  const h = runProfile(Cls, L, R, PROFILES.heritage);
  const v66 = runProfile(Cls, L, R, PROFILES.v66);
  const msH = midSide(h.L, h.R, warm + h.lag, N);
  const msV = midSide(v66.L, v66.R, warm + v66.lag, N);
  const msDry = midSide(L, R, warm, N - h.lag);

  const dMidLmid = bandDb(msH.M, 320, 900) - bandDb(msV.M, 320, 900);
  const dMidPres = bandDb(msH.M, 900, 2800) - bandDb(msV.M, 900, 2800);
  const smDry = smRatioDb(L, R, warm, N - h.lag);
  const smV = smRatioDb(v66.L, v66.R, warm + v66.lag, N);
  const smH = smRatioDb(h.L, h.R, warm + h.lag, N);
  const dSidePres = bandDb(msH.S, 900, 3200) - bandDb(msV.S, 900, 3200);
  const dSideAir = bandDb(msH.S, 4500, 11000) - bandDb(msV.S, 4500, 11000);
  const dSideLo = bandDb(msH.S, 120, 320) - bandDb(msV.S, 120, 320);

  // Measure secondary plane (L vs R balance when p1 pauses) and micro-attacks (>2kHz crest)
  const crestObjDry = 20 * Math.log10(maxAbs(msDry.S) / (rms(msDry.S) + 1e-12));
  const crestObjH = 20 * Math.log10(maxAbs(msH.S) / (rms(msH.S) + 1e-12));
  const sideCrestDrop = crestObjDry - crestObjH;

  const subs = {
    midLmidVsV66: scoreRange(dMidLmid, -0.35, 1.0, 1.0),
    midPresVsV66: scoreRange(dMidPres, -0.35, 1.5, 1.2),
    smVsV66: scoreMin(smH - smV, 0.2, -1.0),
    sidePresDepth: scoreMin(dSidePres, 0.1, -1.5),
    sideAirDepth: scoreMin(dSideAir, 0.2, -1.5),
    sideWarmDepth: scoreRange(dSideLo, -0.5, 2.5, 2.0),
    objMicroAtt: scoreMax(sideCrestDrop, 1.5, 4.0),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 3, title: "La profondeur 3D (réf. v66)", score, subs,
    metrics: {
      dMidLmidVsV66: +dMidLmid.toFixed(2), dMidPresVsV66: +dMidPres.toFixed(2),
      smDry: +smDry.toFixed(2), smV66: +smV.toFixed(2), smHer: +smH.toFixed(2),
      dSidePres: +dSidePres.toFixed(2), dSideAir: +dSideAir.toFixed(2), dSideLo: +dSideLo.toFixed(2),
      sideCrestDrop: +sideCrestDrop.toFixed(2),
    },
  };
}

// ---------- ÉPREUVE 4 : L'ENVELOPPEMENT ----------
function runEpreuve4(Cls, corpus) {
  const dur = 8, N = dur * FS, warm = 1 * FS;
  const envs = [
    { name: "Forêt",       a: getEsc(corpus, "wind", 0),        b: getEsc(corpus, "chirping_birds", 0) },
    { name: "Pluie",       a: getEsc(corpus, "rain", 0),        b: getEsc(corpus, "thunderstorm", 0) },
    { name: "Foule",       a: getEsc(corpus, "applause", 0),    b: getEsc(corpus, "applause", 1) },
    { name: "Souterrain",  a: getEsc(corpus, "water_drops", 0), b: delayArr(onePoleLp(getEsc(corpus, "wind", 0), 900), 0.045 * FS, 0.8) },
  ];
  const details = {}, subScores = [];
  for (const e of envs) {
    const a = fitLenLoop(normToRms(e.a, -22), N);
    const b = fitLenLoop(normToRms(e.b, -25), N, 5000);
    const da = decorrelatePair(a, 13), db = decorrelatePair(b, 23);
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) {
      const sh = (a[i] + b[i]) * 0.26;
      L[i] = (da.L[i] + db.R[i]) * 0.74 + sh;
      R[i] = (da.R[i] + db.L[i]) * 0.74 + sh;
    }

    const h = runProfile(Cls, L, R, PROFILES.heritage);
    const v66 = runProfile(Cls, L, R, PROFILES.v66);
    const smDry = smRatioDb(L, R, warm, N - h.lag);
    const smV = smRatioDb(v66.L, v66.R, warm + v66.lag, N);
    const smH = smRatioDb(h.L, h.R, warm + h.lag, N);
    const corr = lrCorr(h.L, h.R, warm + h.lag, N);
    const maxComb = thirdOctSmoothSpectrum(h.L, h.R, warm + h.lag, N);
    // Head movement stability ±8 cm / ±12 cm
    const s0 = simulateHeadShift(h.L.subarray(warm + h.lag), h.R.subarray(warm + h.lag), 0);
    const s8 = simulateHeadShift(h.L.subarray(warm + h.lag), h.R.subarray(warm + h.lag), 0.08);
    const s12 = simulateHeadShift(h.L.subarray(warm + h.lag), h.R.subarray(warm + h.lag), -0.12);
    const headVarDb = Math.max(Math.abs(rmsDb(s8) - rmsDb(s0)), Math.abs(rmsDb(s12) - rmsDb(s0)));
    // Overhead height cue (> 4.2 kHz side/mid elevation vs Dry)
    const msDry = midSide(L, R, warm, N - h.lag);
    const msH = midSide(h.L, h.R, warm + h.lag, N);
    const domeLift = bandDb(msH.S, 4200, 11000) - bandDb(msDry.S, 4200, 11000);
    const midDip = bandDb(msH.M, 300, 1200) - bandDb(msDry.M, 300, 1200);

    const scSubs = {
      extDry: scoreMin(smH - smDry, 1.0, -1.0),
      extV66: scoreMin(smH - smV, 0.3, -1.0),
      comb: scoreMax(maxComb, 6.0, 12.0),
      headStab: scoreMax(headVarDb, 1.5, 4.0),
      corr: scoreMin(corr, -0.15, -0.60),
      height: scoreRange(domeLift, 0.5, 5.5, 2.5),
      midKeep: scoreRange(midDip, -0.8, 1.5, 2.0),
    };
    const scScore = Math.round(mean(Object.values(scSubs)));
    subScores.push(scScore);
    details[e.name] = {
      score: scScore,
      smVsDry: +(smH - smDry).toFixed(2), smVsV66: +(smH - smV).toFixed(2),
      corr: +corr.toFixed(3), maxCombDb: +maxComb.toFixed(2),
      headVarDb: +headVarDb.toFixed(2), domeLiftDb: +domeLift.toFixed(2),
      midDipDb: +midDip.toFixed(2),
    };
  }
  const score = Math.round(mean(subScores));
  return { id: 4, title: "L'enveloppement", score, envs: details };
}

// ---------- ÉPREUVE 5 : LA TRAVERSÉE STÉRÉO ----------
function runEpreuve5(Cls, corpus) {
  const dur = 6, N = dur * FS, warm = Math.round(0.4 * FS);
  const car = fitLenLoop(normToRms(getEsc(corpus, "engine", 0), -18), N);
  const heli = fitLenLoop(normToRms(getEsc(corpus, "helicopter", 0), -19), N);
  const foot = fitLenLoop(normToRms(getEsc(corpus, "footsteps", 0), -20), N);
  const amb = decorrelatePair(fitLenLoop(normToRms(getEsc(corpus, "wind", 0), -34), N), 19);

  // 1) Continuous L -> C -> R car sweep on fixed diffuse bed (object movement)
  const L1 = new Float32Array(N), R1 = new Float32Array(N);
  const cLat = new Float32Array(N), cDepth = new Float32Array(N), cCut = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const t = i / N;
    const pan = -0.9 + 1.8 * t;
    const ang = ((pan + 1) * Math.PI) / 4;
    L1[i] = car[i] * Math.cos(ang) * Math.SQRT2 + amb.L[i];
    R1[i] = car[i] * Math.sin(ang) * Math.SQRT2 + amb.R[i];
    cLat[i] = pan * 0.8;
    cDepth[i] = 1 - Math.abs(pan) * 0.5;
  }
  const hNoCtrl = runProfile(Cls, L1, R1, PROFILES.heritage, null);
  const hCtrl = runProfile(Cls, L1, R1, PROFILES.heritage, [cDepth, null, null, cLat, null, cCut]);

  const step = Math.round(0.2 * FS);
  const ildIn = [], ildNo = [], ildAv = [];
  let maxStepNo = 0, maxStepAv = 0;
  for (let p = warm; p + step <= N - hNoCtrl.lag; p += step) {
    const a = ildDb(L1, R1, p, p + step);
    const b = ildDb(hNoCtrl.L, hNoCtrl.R, p + hNoCtrl.lag, p + hNoCtrl.lag + step);
    const c = ildDb(hCtrl.L, hCtrl.R, p + hCtrl.lag, p + hCtrl.lag + step);
    if (ildNo.length) {
      maxStepNo = Math.max(maxStepNo, Math.abs(b - ildNo[ildNo.length - 1]));
      maxStepAv = Math.max(maxStepAv, Math.abs(c - ildAv[ildAv.length - 1]));
    }
    ildIn.push(a); ildNo.push(b); ildAv.push(c);
  }
  const corrNo = pearson(ildIn, ildNo);
  const corrAv = pearson(ildIn, ildAv);
  const avDiff = Math.sqrt(mean(ildNo.map((v, i) => (v - ildAv[i]) ** 2)));
  const ildErrNo = Math.sqrt(mean(ildIn.map((v, i) => (v - ildNo[i]) ** 2)));

  // 2) Obstacle traversal (LPF 800 Hz + -6 dB in middle third) + Helicopter R->L
  const L2 = new Float32Array(N), R2 = new Float32Array(N);
  const heliLp = onePoleLp(heli, 800);
  for (let i = 0; i < N; i++) {
    const t = i / N;
    const pan = 0.85 - 1.7 * t;
    const ang = ((pan + 1) * Math.PI) / 4;
    const occ = (t > 0.35 && t < 0.65) ? Math.sin(((t - 0.35) / 0.30) * Math.PI) : 0;
    const sig = heli[i] * (1 - occ) + heliLp[i] * occ * 0.50;
    L2[i] = sig * Math.cos(ang) * Math.SQRT2 + amb.L[i] * 0.6;
    R2[i] = sig * Math.sin(ang) * Math.SQRT2 + amb.R[i] * 0.6;
  }
  const hObs = runProfile(Cls, L2, R2, PROFILES.heritage, null);
  const oIn = [], oOut = [];
  for (let p = warm; p + step <= N - hObs.lag; p += step) {
    oIn.push(ildDb(L2, R2, p, p + step));
    oOut.push(ildDb(hObs.L, hObs.R, p + hObs.lag, p + hObs.lag + step));
  }
  const obsCorr = pearson(oIn, oOut);

  // 3) Shot-cut ctrl[5] reaction check
  const L3 = new Float32Array(N), R3 = new Float32Array(N), cut3 = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const before = i < 3 * FS;
    L3[i] = before ? foot[i] : amb.L[i];
    R3[i] = before ? foot[i] * 0.15 : amb.R[i];
    if (i >= 3 * FS && i < 3 * FS + 128) cut3[i] = 1;
  }
  const hCut = runProfile(Cls, L3, R3, PROFILES.heritage, [null, null, null, null, null, cut3]);
  const panPre = hCut.trace.find((x) => x.t >= 2.8)?.panAbs || 0;
  const panPost = hCut.trace.find((x) => x.t >= 3.15)?.panAbs || 0;
  const cutResetRatio = panPre > 0.05 ? panPost / panPre : 0;

  const latencyMs = (hNoCtrl.latencySamp / FS) * 1000;
  const subs = {
    trackNoCtrl: scoreMin(corrNo, 0.96, 0.80),
    trackCtrl: scoreMin(corrAv, 0.96, 0.80),
    ildErr: scoreMax(ildErrNo, 2.0, 6.0),
    eyesClosedVsAV: scoreMax(avDiff, 1.2, 4.0),
    smoothNo: scoreMax(maxStepNo, 3.0, 7.0),
    smoothAv: scoreMax(maxStepAv, 3.0, 7.0),
    obstacle: scoreMin(obsCorr, 0.94, 0.75),
    latency: scoreMax(latencyMs, 15.0, 25.0),
    shotCut: scoreMax(cutResetRatio, 0.65, 1.15),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 5, title: "La traversée stéréo", score, subs,
    metrics: {
      corrNoCtrl: +corrNo.toFixed(4), corrAV: +corrAv.toFixed(4),
      ildErrDb: +ildErrNo.toFixed(2), avDiffDb: +avDiff.toFixed(2),
      maxStepNoDb: +maxStepNo.toFixed(2), maxStepAvDb: +maxStepAv.toFixed(2),
      obstacleCorr: +obsCorr.toFixed(4), latencyMs: +latencyMs.toFixed(2),
      cutResetRatio: +cutResetRatio.toFixed(3),
    },
  };
}

// ---------- ÉPREUVE 6 : LE CONTRASTE CINÉMATOGRAPHIQUE ----------
function runEpreuve6(Cls, corpus) {
  const N = 24 * FS;
  const fl = makeRoomFloor(N, -52);
  const whi = buildVoiceTake(corpus, "p003", "whisper", -34, 6 * FS, 0.1);
  const whi2 = buildVoiceTake(corpus, "p003", "whisper", -40, 6 * FS, 0.5);
  const th = fitLenLoop(normToRms(getEsc(corpus, "thunderstorm", 0), -10), 6 * FS);
  const fw = fitLenLoop(normToRms(getEsc(corpus, "fireworks", 0), -10), 6 * FS);
  const L = new Float32Array(N), R = new Float32Array(N);
  // 0-4s eerie silence (-52 dBFS), 4-10s whisper (-34 dBFS), 10-16s explosion (-1 dBFS peak), 16-24s calm (-48 dBFS + whisper)
  let maxExpPk = 0;
  for (let i = 0; i < 6 * FS; i++) {
    const p = Math.max(Math.abs(th[i] + fw[i]), Math.abs(th[i] - fw[i]));
    if (p > maxExpPk) maxExpPk = p;
  }
  const expGain = 0.89 / Math.max(0.01, maxExpPk);
  for (let i = 0; i < N; i++) {
    let l = fl.L[i], r = fl.R[i];
    if (i >= 4 * FS && i < 10 * FS) { l += whi[i - 4 * FS]; r += whi[i - 4 * FS]; }
    else if (i >= 10 * FS && i < 16 * FS) {
      const k = i - 10 * FS;
      const env = k < 1200 ? 1 : Math.exp(-Math.max(0, (k - 4.5 * FS) / (0.6 * FS)));
      l += (th[k] + 0.5 * fw[k]) * expGain * env;
      r += (th[k] - 0.5 * fw[k]) * expGain * env;
    } else if (i >= 18 * FS && i < 24 * FS) {
      l += whi2[i - 18 * FS]; r += whi2[i - 18 * FS];
    }
    L[i] = l; R[i] = r;
  }
  const h = runProfile(Cls, L, R, PROFILES.heritage);
  const lag = h.lag;

  const dSilPre = rmsDb(h.L, 1 * FS + lag, 3.8 * FS + lag) - rmsDb(L, 1 * FS, 3.8 * FS);
  const dWhisper = rmsDb(h.L, 5 * FS + lag, 9.8 * FS + lag) - rmsDb(L, 5 * FS, 9.8 * FS);
  // First 50 ms explosion attack
  const atkLen = Math.round(0.05 * FS);
  const pkInAtk = maxAbs(L, 10 * FS, 10 * FS + atkLen);
  const pkOutAtk = maxAbs(h.L, 10 * FS + lag, 10 * FS + lag + atkLen);
  const atkRatio = pkOutAtk / (pkInAtk + 1e-12);
  // Sustained power 50-120 Hz during explosion
  const subDelta = bandDb(h.L, 50, 120, 10 * FS + lag, 14.5 * FS + lag) - bandDb(L, 50, 120, 10 * FS, 14.5 * FS);
  // Return to calm 16.5-18s vs pre-silence 1-3.8s
  const dSilPost = rmsDb(h.L, 16.5 * FS + lag, 17.8 * FS + lag) - rmsDb(L, 16.5 * FS, 17.8 * FS);
  const calmMismatch = Math.abs(dSilPost - dSilPre);
  // Post-explosion whisper vs pre-explosion whisper
  const dWhiPost = rmsDb(h.L, 19 * FS + lag, 23.5 * FS + lag) - rmsDb(L, 19 * FS, 23.5 * FS);
  const abArr = h.trace.filter((x) => x.t > 1.5).map((x) => x.ab);
  const abSpan = Math.max(...abArr) - Math.min(...abArr);
  const maxTdA = Math.max(...h.trace.filter((x) => x.t >= 9.9 && x.t <= 15.0).map((x) => Math.max(x.tdA, x.bAtt)));

  const subs = {
    silenceTension: scoreMax(Math.abs(dSilPre), 1.5, 4.5),
    whisperNatural: scoreRange(dWhisper, -0.5, 4.0, 3.0),
    attackKeep: scoreMin(atkRatio, 0.85, 0.55),
    tpSafe: scoreMax(h.tpDb, -1.15, -0.5),
    noClip: scoreMax(h.softPct, 0.005, 0.05),
    sustSub: scoreRange(subDelta, -1.0, 3.5, 2.5),
    spatialKeep: scoreMin(h.minShHi, 0.40, 0.15),
    calmReturn: scoreMax(calmMismatch, 1.5, 4.5),
    whiPostKeep: scoreRange(dWhiPost, -1.0, 4.5, 3.0),
    abSpan: scoreMax(abSpan, 1.8, 4.0),
    impactDet: scoreMin(maxTdA, 0.35, 0.05),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 6, title: "Le contraste cinématographique", score, subs,
    metrics: {
      dSilPreDb: +dSilPre.toFixed(2), dWhisperDb: +dWhisper.toFixed(2),
      atkRatio: +atkRatio.toFixed(3), tpDb: +h.tpDb.toFixed(2), softPct: +h.softPct.toFixed(4),
      subDeltaDb: +subDelta.toFixed(2), minShHi: +h.minShHi.toFixed(3),
      dSilPostDb: +dSilPost.toFixed(2), calmMismatchDb: +calmMismatch.toFixed(2),
      dWhiPostDb: +dWhiPost.toFixed(2), abSpanDb: +abSpan.toFixed(2), maxTdA: +maxTdA.toFixed(3),
    },
  };
}

// ---------- ÉPREUVE 7 : L'IMPACT PHYSIQUE ET LE GRAVE (7 MATIÈRES DISTINCTES TAB S8U) ----------
function runEpreuve7(Cls, corpus) {
  const dur = 5, N = dur * FS, warm = 1 * FS;
  // Build 7 distinct real-source low-end textures
  const th = fitLenLoop(normToRms(getEsc(corpus, "thunderstorm", 0), -18), N);
  const fw = fitLenLoop(normToRms(getEsc(corpus, "fireworks", 0), -18), N);
  const eng = fitLenLoop(normToRms(getEsc(corpus, "engine", 0), -18), N);
  const glass = fitLenLoop(normToRms(getEsc(corpus, "glass_breaking", 0), -18), N);
  const musW = corpus.load(corpus.manifest.music[1] || corpus.manifest.music[0]);
  const bassRaw = onePoleLp(fitLenLoop(normToRms(musW.L, -18), N), 220);
  const maleRaw = buildVoiceTake(corpus, "p003", "freeform", -20, N, 1.0);

  // Shape distinct real envelopes/bands for percussion, gunshot, rumble
  const makeBurst = (src, periodS, decayS) => {
    const out = new Float32Array(N);
    const p = Math.round(periodS * FS);
    for (let i = 0; i < N; i++) {
      const dt = (i % p) / FS;
      out[i] = src[i] * Math.exp(-dt / decayS);
    }
    return normToRms(out, -19);
  };
  const expSig = new Float32Array(N);
  for (let i = 0; i < N; i++) expSig[i] = 0.65 * th[i] + 0.35 * fw[i];
  const items = [
    { name: "Explosion",  sig: normToRms(expSig, -18) },
    { name: "Percussion", sig: makeBurst(onePoleLp(th, 180), 0.75, 0.14) },
    { name: "Moteur",     sig: eng },
    { name: "CoupDeFeu",  sig: makeBurst(glass, 0.9, 0.015) },
    { name: "Grondement", sig: normToRms(onePoleLp(th, 95), -20) },
    { name: "Contrebasse", sig: normToRms(bassRaw, -19) },
    { name: "VoixGrave",  sig: maleRaw },
  ];

  const vecsDry = [], vecsOut = [], details = {};
  let maxExc52Delta = -99, maleSubBoom = 0;
  for (const it of items) {
    const L = it.sig, R = it.sig;
    const h = runProfile(Cls, L, R, PROFILES.heritage);
    const sDry = L.subarray(warm, N - h.lag);
    const sOut = h.L.subarray(warm + h.lag, N);
    const bands = [[40, 60], [60, 95], [95, 140], [140, 220], [220, 450], [450, 1200]];
    const vd = bands.map(([a, b]) => bandDb(sDry, a, b) - rmsDb(sDry));
    const vo = bands.map(([a, b]) => bandDb(sOut, a, b) - rmsDb(sOut));
    const cDry = 20 * Math.log10(maxAbs(sDry) / (rms(sDry) + 1e-12));
    const cOut = 20 * Math.log10(maxAbs(sOut) / (rms(sOut) + 1e-12));
    vd.push(cDry); vo.push(cOut);
    vecsDry.push(vd); vecsOut.push(vo);
    const exc52 = bandDb(sOut, 28, 52) - bandDb(sDry, 28, 52);
    if (it.name === "Explosion" || it.name === "Grondement") maxExc52Delta = Math.max(maxExc52Delta, exc52);
    if (it.name === "VoixGrave") {
      maleSubBoom = bandDb(sOut, 45, 95) - bandDb(sDry, 45, 95);
    }
    details[it.name] = {
      dSub60_120: +(bandDb(sOut, 60, 120) - bandDb(sDry, 60, 120)).toFixed(2),
      dExc52: +exc52.toFixed(2),
      dCrest: +(cOut - cDry).toFixed(2),
      tpDb: +h.tpDb.toFixed(2),
    };
  }
  // Pairwise mean spectral-temporal distance diversity retention (prevents generic "same bass"!)
  const avgDist = (vecs) => {
    let sum = 0, cnt = 0;
    for (let i = 0; i < vecs.length; i++) {
      for (let j = i + 1; j < vecs.length; j++) {
        let d2 = 0;
        for (let k = 0; k < vecs[i].length; k++) d2 += (vecs[i][k] - vecs[j][k]) ** 2;
        sum += Math.sqrt(d2); cnt++;
      }
    }
    return sum / Math.max(1, cnt);
  };
  const divRatio = avgDist(vecsOut) / (avgDist(vecsDry) + 1e-12);
  const subs = {
    diversity: scoreMin(divRatio, 0.88, 0.55),
    excGuard52: scoreMax(maxExc52Delta, 2.0, 6.0),
    maleVoiceNoBoom: scoreMax(maleSubBoom, 1.5, 4.5),
    safeTp: scoreMax(Math.max(...Object.values(details).map((x) => x.tpDb)), -1.15, -0.5),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 7, title: "L'impact physique et le grave (Tab S8U)", score, subs,
    metrics: { divRatio: +divRatio.toFixed(3), maxExc52Delta: +maxExc52Delta.toFixed(2), maleSubBoom: +maleSubBoom.toFixed(2) },
    details,
  };
}

// ---------- ÉPREUVE 8 : L'ÉMOTION MUSICALE (CRESCENDO ORCHESTRAL 60 s) ----------
function runEpreuve8(Cls, corpus) {
  const dur = 60, N = dur * FS;
  const musA = corpus.load(corpus.manifest.music[0]);
  const musB = corpus.load(corpus.manifest.music[2] || corpus.manifest.music[0]);
  const L = new Float32Array(N), R = new Float32Array(N);
  // Build realistic 60s crescendo: -30 -> -14 -> -11 (climax 38-48s) -> -26 dBFS
  for (let i = 0; i < N; i++) {
    const t = i / dur / FS;
    let envDb;
    if (t < 0.65) envDb = -30 + 18 * (t / 0.65) ** 1.3;
    else if (t < 0.82) envDb = -12 + 2 * Math.sin(((t - 0.65) / 0.17) * Math.PI);
    else envDb = -12 - 14 * ((t - 0.82) / 0.18);
    const g = Math.pow(10, envDb / 20);
    const idx = i % musA.n;
    const xfade = Math.min(1, Math.max(0, (t - 0.35) / 0.25));
    const idxB = i % musB.n;
    L[i] = ((1 - xfade) * musA.L[idx] + xfade * musB.L[idxB]) * g * 4.5;
    R[i] = ((1 - xfade) * musA.R[idx] + xfade * musB.R[idxB]) * g * 4.5;
  }
  const h = runProfile(Cls, L, R, PROFILES.heritage);
  const lag = h.lag;
  // Measure dynamic range (quiet 5-15s vs climax 39-48s)
  const dryQuiet = rmsDb(L, 5 * FS, 15 * FS), dryClim = rmsDb(L, 39 * FS, 48 * FS);
  const outQuiet = rmsDb(h.L, 5 * FS + lag, 15 * FS + lag), outClim = rmsDb(h.L, 39 * FS + lag, 48 * FS + lag);
  const dynRatio = (outClim - outQuiet) / (dryClim - dryQuiet + 1e-12);
  // Width bloom from quiet to climax
  const smQuiet = smRatioDb(h.L, h.R, 5 * FS + lag, 15 * FS + lag);
  const smClim = smRatioDb(h.L, h.R, 39 * FS + lag, 48 * FS + lag);
  const smDryClim = smRatioDb(L, R, 39 * FS, 48 * FS);
  // Strings balance at climax (harsh 3-5k vs body 300-2k)
  const harshDelta = (bandDb(h.L, 3000, 5000, 39 * FS + lag, 48 * FS + lag) - bandDb(h.L, 300, 2000, 39 * FS + lag, 48 * FS + lag))
    - (bandDb(L, 3000, 5000, 39 * FS, 48 * FS) - bandDb(L, 300, 2000, 39 * FS, 48 * FS));
  const abArr = h.trace.filter((x) => x.t > 2).map((x) => x.ab);
  const abSpan = Math.max(...abArr) - Math.min(...abArr);
  const widthBloom = smClim - smDryClim;

  const subs = {
    dynSlope: scoreMin(dynRatio, 0.85, 0.55),
    widthAtClimax: scoreMin(widthBloom, 0.4, -1.0),
    stringsSmooth: scoreRange(harshDelta, -1.5, 1.0, 2.0),
    abSteady: scoreMax(abSpan, 2.0, 4.5),
    tpSafe: scoreMax(h.tpDb, -1.15, -0.5),
    noClip: scoreMax(h.softPct, 0.005, 0.05),
    spatialKeep: scoreMin(h.minShHi, 0.40, 0.15),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 8, title: "L'émotion musicale (crescendo 60 s)", score, subs,
    metrics: {
      dynRatio: +dynRatio.toFixed(3), drySpanDb: +(dryClim - dryQuiet).toFixed(2), outSpanDb: +(outClim - outQuiet).toFixed(2),
      smQuiet: +smQuiet.toFixed(2), smClim: +smClim.toFixed(2), widthBloomDb: +widthBloom.toFixed(2),
      harshDeltaDb: +harshDelta.toFixed(2), abSpanDb: +abSpan.toFixed(2), tpDb: +h.tpDb.toFixed(2),
    },
  };
}

// ---------- ÉPREUVE 9 : LES MICRODÉTAILS (SCÈNE CALME) ----------
function runEpreuve9(Cls, corpus) {
  const dur = 12, N = dur * FS;
  const fl = makeRoomFloor(N, -52);
  const L = new Float32Array(fl.L), R = new Float32Array(fl.R);
  const events = [
    { name: "Vêtement",   t0: 1.2, dur: 1.1, src: onePoleLp(normToRms(getEsc(corpus, "wind", 0), -36), 6000), pan: -0.25 },
    { name: "Respiration", t0: 2.8, dur: 1.2, src: normToRms(buildVoiceTake(corpus, "p003", "emo", -35, Math.round(1.2 * FS), 1.6), -35), pan: 0.10 },
    { name: "PasDiscret", t0: 4.5, dur: 1.2, src: normToRms(hpf60(getEsc(corpus, "footsteps", 0)), -33), pan: 0.35 },
    { name: "GoutteEau",  t0: 6.2, dur: 1.1, src: normToRms(getEsc(corpus, "water_drops", 0), -31), pan: -0.40 },
    { name: "ObjetManip", t0: 7.8, dur: 1.2, src: normToRms(getEsc(corpus, "can_opening", 0), -32), pan: 0.18 },
    { name: "Resonance",  t0: 9.5, dur: 1.8, src: normToRms(getEsc(corpus, "door_wood_creaks", 0), -34), pan: -0.10 },
  ];
  for (const ev of events) {
    const s0 = Math.round(ev.t0 * FS), len = Math.min(ev.src.length, Math.round(ev.dur * FS));
    const ang = ((ev.pan + 1) * Math.PI) / 4;
    const gL = Math.cos(ang) * Math.SQRT2, gR = Math.sin(ang) * Math.SQRT2;
    for (let i = 0; i < len && s0 + i < N; i++) {
      let v = ev.src[i];
      if (ev.name === "Resonance") v *= Math.exp(-i / (0.55 * FS));
      L[s0 + i] += v * gL; R[s0 + i] += v * gR;
    }
  }
  const h = runProfile(Cls, L, R, PROFILES.heritage);
  const lag = h.lag;
  const evDeltas = {}, dryLevels = [], outLevels = [];
  let minEvDelta = 99, maxEvDelta = -99;
  for (const ev of events) {
    const s0 = Math.round(ev.t0 * FS), s1 = Math.round((ev.t0 + ev.dur) * FS);
    const dIn = Math.max(rmsDb(L, s0, s1), rmsDb(R, s0, s1));
    const dOut = Math.max(rmsDb(h.L, s0 + lag, s1 + lag), rmsDb(h.R, s0 + lag, s1 + lag));
    const delta = dOut - dIn;
    dryLevels.push(dIn); outLevels.push(dOut);
    evDeltas[ev.name] = +delta.toFixed(2);
    minEvDelta = Math.min(minEvDelta, delta);
    maxEvDelta = Math.max(maxEvDelta, delta);
  }
  const bgLift = rmsDb(h.L, Math.round(0.2 * FS) + lag, Math.round(1.0 * FS) + lag) - rmsDb(L, Math.round(0.2 * FS), Math.round(1.0 * FS));
  const hierarchyCorr = pearson(dryLevels, outLevels);
  const subs = {
    perceptible: scoreMin(minEvDelta, -1.5, -5.0),
    notOverboosted: scoreMax(maxEvDelta, 3.8, 7.5),
    hierarchy: scoreMin(hierarchyCorr, 0.90, 0.65),
    quietFloor: scoreMax(bgLift, 1.5, 4.5),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 9, title: "Les microdétails (scène calme)", score, subs,
    metrics: { minEvDelta: +minEvDelta.toFixed(2), maxEvDelta: +maxEvDelta.toFixed(2), hierarchyCorr: +hierarchyCorr.toFixed(3), bgLiftDb: +bgLift.toFixed(2) },
    evDeltas,
  };
}

// ---------- ÉPREUVE 10 : LA CRÉDIBILITÉ ACOUSTIQUE (6 ESPACES) ----------
function applyRoomIR(mono, rt60, erMsList, lpHz, wetMix) {
  const N = mono.length;
  const L = new Float32Array(N), R = new Float32Array(N);
  // Early reflections
  for (let i = 0; i < N; i++) { L[i] = mono[i]; R[i] = mono[i]; }
  if (wetMix > 0) {
    const revL = new Float32Array(N), revR = new Float32Array(N);
    for (let e = 0; e < erMsList.length; e++) {
      const d = Math.round((erMsList[e] * FS) / 1000);
      const g = wetMix * 0.35 * Math.pow(0.75, e);
      const sgn = e % 2 === 0 ? 1 : -1;
      for (let i = d; i < N; i++) { revL[i] += mono[i - d] * g; revR[i] += mono[i - d] * g * sgn; }
    }
    if (rt60 > 0.05) {
      const dec = Math.exp(-6.9078 / (rt60 * FS));
      let stL = 0, stR = 0;
      const dL = Math.round(0.031 * FS), dR = Math.round(0.037 * FS);
      const a = 1 - Math.exp((-2 * Math.PI * lpHz) / FS);
      for (let i = 0; i < N; i++) {
        const fbL = i >= dL ? revL[i - dL] * dec * 0.45 : 0;
        const fbR = i >= dR ? revR[i - dR] * dec * 0.45 : 0;
        stL += a * (fbL - stL); stR += a * (fbR - stR);
        revL[i] += stL; revR[i] += stR;
      }
    }
    for (let i = 0; i < N; i++) { L[i] += revL[i]; R[i] += revR[i]; }
  }
  return { L, R };
}

function runEpreuve10(Cls, corpus) {
  const dur = 6, N = dur * FS;
  const drySrc = new Float32Array(N);
  const v = buildVoiceTake(corpus, "p003", "freeform", -21, 3 * FS, 0.3);
  const f = normToRms(getEsc(corpus, "footsteps", 0), -25);
  drySrc.set(v, 0);
  for (let i = 0; i < Math.min(f.length, 3 * FS); i++) drySrc[i] += f[i] * 0.45;
  // Trailing silence 3.2..6.0s exposes exact room tail decay per environment!
  const spaces = [
    { name: "Exterieur", rt60: 0.0,  er: [],                    lp: 12000, wet: 0.0 },
    { name: "Chambre",   rt60: 0.25, er: [4, 7, 11],            lp: 5500,  wet: 0.28 },
    { name: "Couloir",   rt60: 0.60, er: [8, 16, 24, 32],       lp: 4500,  wet: 0.45 },
    { name: "Foret",     rt60: 0.35, er: [28, 46, 72],          lp: 3200,  wet: 0.35 },
    { name: "Grotte",    rt60: 1.80, er: [15, 31, 49, 77],      lp: 1800,  wet: 0.72 },
    { name: "Eglise",    rt60: 2.40, er: [25, 42, 68, 95, 130], lp: 3800,  wet: 0.85 },
  ];
  const tailDry = [], tailOut = [], details = {};
  for (const sp of spaces) {
    const r = applyRoomIR(drySrc, sp.rt60, sp.er, sp.lp, sp.wet);
    const h = runProfile(Cls, r.L, r.R, PROFILES.heritage);
    const refD = rmsDb(r.L, 0.5 * FS, 2.8 * FS);
    const refO = rmsDb(h.L, 0.5 * FS + h.lag, 2.8 * FS + h.lag);
    const rawTailD = rmsDb(r.L, Math.round(3.15 * FS), Math.round(4.6 * FS));
    const rawTailO = rmsDb(h.L, Math.round(3.15 * FS) + h.lag, Math.round(4.6 * FS) + h.lag);
    const td = Math.max(-90, rawTailD) - refD;
    const to = Math.max(-90, rawTailO) - refO;
    tailDry.push(td); tailOut.push(to);
    details[sp.name] = { tailDryDb: +td.toFixed(2), tailOutDb: +to.toFixed(2), deltaDb: +(to - td).toFixed(2) };
  }
  const sigCorr = pearson(tailDry, tailOut);
  const extAdded = details.Exterieur.deltaDb;
  const maxErr = Math.max(...Object.values(details).map((x) => Math.abs(x.deltaDb)));
  const subs = {
    spaceSignatureCorr: scoreMin(sigCorr, 0.94, 0.75),
    exteriorDry: scoreMax(extAdded, 2.0, 6.0),
    tailFaithfulness: scoreMax(maxErr, 2.5, 6.5),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 10, title: "La crédibilité acoustique (6 espaces)", score, subs,
    metrics: { sigCorr: +sigCorr.toFixed(4), extAddedDb: +extAdded.toFixed(2), maxTailErrDb: +maxErr.toFixed(2) },
    details,
  };
}

// ---------- ÉPREUVE 11 : LA TRANSPARENCE DU TRAITEMENT (10 ARTEFACTS) ----------
function runEpreuve11(Cls, corpus) {
  const dur = 6, N = dur * FS, warm = 1 * FS;
  // 1) Pure 1 kHz THD (Heritage)
  const sL = new Float32Array(N), sR = new Float32Array(N);
  for (let i = 0; i < N; i++) { const v = 0.25 * Math.sin((2 * Math.PI * 1000 * i) / FS); sL[i] = v; sR[i] = v; }
  const hSin = runProfile(Cls, sL, sR, PROFILES.heritage);
  const M = 4800, sOff = 2 * FS + hSin.lag;
  const mag = (f) => {
    let re = 0, im = 0;
    for (let n = 0; n < M; n++) { const a = (2 * Math.PI * f * n) / FS; re += hSin.L[sOff + n] * Math.cos(a); im -= hSin.L[sOff + n] * Math.sin(a); }
    return Math.hypot(re, im);
  };
  const f1 = mag(1000), thdPct = (100 * Math.hypot(mag(2000), mag(3000), mag(4000), mag(5000))) / (f1 + 1e-18);

  // 2) Real voice probe (metallic comb, sibilance, tunnel, phasing, dry tail, bloated bass)
  const v = buildVoiceTake(corpus, "p003", "emo", -20, N, 0.2);
  const hV = runProfile(Cls, v, v, PROFILES.heritage);
  const combMid = thirdOctSmoothSpectrum(hV.L, hV.R, warm + hV.lag, N - 1024);
  const sibDelta = bandDb(hV.L, 5500, 9000, warm + hV.lag, N) - bandDb(v, 5500, 9000, warm, N - hV.lag);
  const tunDry = bandDb(v, 250, 600, warm, N - hV.lag) - bandDb(v, 1000, 3000, warm, N - hV.lag);
  const tunOut = bandDb(hV.L, 250, 600, warm + hV.lag, N) - bandDb(hV.L, 1000, 3000, warm + hV.lag, N);
  const tunnelShift = Math.abs(tunOut - tunDry);
  const bassBloat = bandDb(hV.L, 80, 220, warm + hV.lag, N) - bandDb(v, 80, 220, warm, N - hV.lag);
  const voiceCorr = lrCorr(hV.L, hV.R, warm + hV.lag, N);

  // 3) Real music mix probe (width jumps, clicks, pumping)
  const m = corpus.load(corpus.manifest.music[0]);
  const mL = fitLenLoop(normToRms(m.L, -18), N), mR = fitLenLoop(normToRms(m.R, -18), N);
  const hM = runProfile(Cls, mL, mR, PROFILES.heritage);
  let maxSmJump = 0, prevSm = null, maxSmJumpDry = 0, prevSmDry = null;
  const w200 = Math.round(0.2 * FS);
  for (let p = warm + hM.lag; p + w200 < N; p += w200) {
    const sm = smRatioDb(hM.L, hM.R, p, p + w200);
    if (prevSm !== null) maxSmJump = Math.max(maxSmJump, Math.abs(sm - prevSm));
    prevSm = sm;
    const pD = p - hM.lag;
    if (pD >= warm && pD + w200 <= N) {
      const smD = smRatioDb(mL, mR, pD, pD + w200);
      if (prevSmDry !== null) maxSmJumpDry = Math.max(maxSmJumpDry, Math.abs(smD - prevSmDry));
      prevSmDry = smD;
    }
  }
  const addedSmJump = Math.max(0, maxSmJump - maxSmJumpDry);
  const abSpanM = Math.max(...hM.trace.filter((x) => x.t > 1).map((x) => x.ab)) - Math.min(...hM.trace.filter((x) => x.t > 1).map((x) => x.ab));

  const subs = {
    noPumping: scoreMax(abSpanM, 1.2, 3.0),
    noSaturation: scoreMax(hM.tpDb, -1.15, -0.5),
    noClicks: scoreMax(hM.nonFinite + (hM.softPct > 0 ? 1 : 0), 0, 1),
    noMetallic: scoreMax(combMid, 9.0, 16.0),
    noSibilance: scoreMax(sibDelta, 2.0, 5.0),
    noTunnel: scoreMax(tunnelShift, 1.5, 4.0),
    noBloat: scoreMax(bassBloat, 2.0, 5.0),
    noPhase: scoreMin(voiceCorr, 0.92, 0.60),
    thdClean: scoreMax(thdPct, 0.06, 0.20),
    widthSteady: scoreMax(addedSmJump, 1.5, 4.0),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 11, title: "La transparence (10 artefacts)", score, subs,
    metrics: {
      thd1kPct: +thdPct.toFixed(4), abSpanMusDb: +abSpanM.toFixed(2),
      combMidDb: +combMid.toFixed(2), sibDeltaDb: +sibDelta.toFixed(2),
      tunnelShiftDb: +tunnelShift.toFixed(2), bassBloatDb: +bassBloat.toFixed(2),
      voiceCorr: +voiceCorr.toFixed(4), maxSmJumpDb: +maxSmJump.toFixed(2),
      maxSmJumpDryDb: +maxSmJumpDry.toFixed(2), addedSmJumpDb: +addedSmJump.toFixed(2),
      tpDb: +hM.tpDb.toFixed(2), softPct: +hM.softPct.toFixed(4),
    },
  };
}

// ---------- ÉPREUVE 12 : LA FATIGUE AUDITIVE (ENDURANCE 60 s TAB S8U) ----------
function runEpreuve12(Cls, corpus) {
  const dur = 60, N = dur * FS;
  const th = fitLenLoop(normToRms(getEsc(corpus, "thunderstorm", 0), -14), N);
  const fw = fitLenLoop(normToRms(getEsc(corpus, "fireworks", 0), -15), N);
  const gl = fitLenLoop(normToRms(getEsc(corpus, "glass_breaking", 0), -16), N);
  const v1 = buildVoiceTake(corpus, "p003", "emo", -16, N, 0.1);
  const m = corpus.load(corpus.manifest.music[0]);
  const mL = fitLenLoop(normToRms(m.L, -16), N), mR = fitLenLoop(normToRms(m.R, -16), N);
  const L = new Float32Array(N), R = new Float32Array(N);
  // Demanding 60s rotation: action -> tense dialogue -> harsh glass/fireworks -> dense music -> calm breathing
  for (let i = 0; i < N; i++) {
    const t = (i / FS) % 60;
    if (t < 15) { L[i] = th[i] + 0.6 * fw[i]; R[i] = th[i] - 0.6 * fw[i]; }
    else if (t < 30) { L[i] = v1[i] + 0.35 * mL[i]; R[i] = v1[i] + 0.35 * mR[i]; }
    else if (t < 42) { L[i] = 0.7 * gl[i] + 0.5 * fw[i] + 0.4 * v1[i]; R[i] = 0.5 * gl[i] + 0.7 * fw[i] + 0.4 * v1[i]; }
    else if (t < 54) { L[i] = mL[i]; R[i] = mR[i]; }
    else { L[i] = v1[i] * 0.25; R[i] = v1[i] * 0.25; }
  }
  // Realistic stereo mastering peak limiter (0.2 ms atk / 45 ms rel, -1.0 dBFS ceiling)
  // so raw unmastered ESC-50 transients (+12..+15 dBFS) form a valid hot cinema master
  const mCeil = 0.89, aMAtk = 1 - Math.exp(-1 / (0.0002 * FS)), aMRel = 1 - Math.exp(-1 / (0.045 * FS));
  let mEnv = 1;
  for (let i = 0; i < N; i++) {
    const pk = Math.max(Math.abs(L[i]), Math.abs(R[i]));
    const tgt = pk > mCeil ? mCeil / pk : 1;
    mEnv += (tgt < mEnv ? aMAtk : aMRel) * (tgt - mEnv);
    L[i] *= mEnv;
    R[i] *= mEnv;
  }
  const profLoud = { ...PROFILES.heritage, vol: 0.72 };
  const h = runProfile(Cls, L, R, profLoud);
  const lag = h.lag;
  // Harshness control in demanding glass/fireworks zone (30..42s)
  const harshCut = bandDb(h.L, 2800, 5500, 31 * FS + lag, 41 * FS + lag) - bandDb(L, 2800, 5500, 31 * FS, 41 * FS);
  // Preserve intelligibility 1-2.5 kHz in dialogue zone (15..30s)
  const intellDelta = bandDb(h.L, 1000, 2500, 16 * FS + lag, 29 * FS + lag) - bandDb(L, 1000, 2500, 16 * FS, 29 * FS);
  // Preserve silky air > 7 kHz in music zone (42..54s)
  const airDelta = bandDb(h.L, 7000, 12000, 43 * FS + lag, 53 * FS + lag) - bandDb(L, 7000, 12000, 43 * FS, 53 * FS);
  // Average loudness neutrality
  const rmsDelta = rmsDb(h.L, 2 * FS + lag, 54 * FS + lag) - rmsDb(L, 2 * FS, 54 * FS);

  const subs = {
    harshControl: scoreRange(harshCut, -4.0, 0.2, 2.0),
    notMuffled: scoreMin(harshCut, -4.0, -6.5),
    intellKeep: scoreRange(intellDelta, -1.0, 2.5, 2.0),
    airKeep: scoreRange(airDelta, -2.5, 2.5, 2.5),
    loudnessNeutral: scoreRange(rmsDelta, -1.5, 1.5, 2.0),
    tpSafe: scoreMax(h.tpDb, -1.15, -0.5),
    noClip: scoreMax(h.softPct, 0.005, 0.05),
  };
  const score = Math.round(mean(Object.values(subs)));
  return {
    id: 12, title: "La fatigue auditive (endurance 60 s)", score, subs,
    metrics: {
      harshCutDb: +harshCut.toFixed(2), intellDeltaDb: +intellDelta.toFixed(2),
      airDeltaDb: +airDelta.toFixed(2), rmsDeltaDb: +rmsDelta.toFixed(2),
      tpDb: +h.tpDb.toFixed(2), softPct: +h.softPct.toFixed(4),
    },
  };
}

const corpus = loadCorpus();
const Cls = loadWorkletClass(COMPARE_JS);
const runners = [
  runEpreuve1, runEpreuve2, runEpreuve3, runEpreuve4, runEpreuve5, runEpreuve6,
  runEpreuve7, runEpreuve8, runEpreuve9, runEpreuve10, runEpreuve11, runEpreuve12,
];
const results = [];
console.log(`=== AURA CINÉ — BANC MAÎTRE DES 12 ÉPREUVES (GALAXY TAB S8 ULTRA) ===`);
console.log(`Corpus: ${CORPUS_DIR} | Mode: Heritage HP (vs v66 & Dry)\n`);
for (const fn of runners) {
  const id = runners.indexOf(fn) + 1;
  if (ONLY && !ONLY.has(id)) continue;
  const r = fn(Cls, corpus);
  results.push(r);
  const tag = r.score >= 95 ? "PASS" : r.score >= 85 ? "WARN" : "FAIL";
  console.log(`[${tag}] Épreuve ${String(r.id).padStart(2)} — ${r.title}: ${r.score}/100`);
  if (r.metrics) console.log(`  metrics:`, JSON.stringify(r.metrics));
  if (r.subs) console.log(`  subs   :`, JSON.stringify(r.subs));
  if (r.scenes) for (const [k, v] of Object.entries(r.scenes)) console.log(`  ${k.padEnd(10)}: ${v.score}/100`, JSON.stringify(v));
  if (r.envs) for (const [k, v] of Object.entries(r.envs)) console.log(`  ${k.padEnd(10)}: ${v.score}/100`, JSON.stringify(v));
  if (r.details) console.log(`  details:`, JSON.stringify(r.details));
  if (r.evDeltas) console.log(`  evDelta:`, JSON.stringify(r.evDeltas));
}
const globalScore = results.reduce((a, r) => a + r.score, 0) / Math.max(1, results.length);
console.log(`\nSCORE GLOBAL: ${globalScore.toFixed(1)}/100 (cible: >= 95/100 sur chacune des 12 épreuves simultanément)`);

if (JSON_OUT) {
  fs.mkdirSync(path.dirname(path.resolve(ROOT, JSON_OUT)), { recursive: true });
  fs.writeFileSync(path.resolve(ROOT, JSON_OUT), JSON.stringify({ globalScore, results }, null, 2));
}
if (ASSERT) {
  const fails = results.filter((r) => r.score < 95);
  if (fails.length) {
    console.error(`ASSERT FAILED: ${fails.map((f) => `Épreuve ${f.id} (${f.score}/100)`).join(", ")}`);
    process.exit(1);
  }
  console.log("ALL 12 ÉPREUVES >= 95/100!");
}
