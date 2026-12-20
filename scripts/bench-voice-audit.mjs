#!/usr/bin/env node
/**
 * bench-voice-audit.mjs
 *
 * Forensic Voice Audit & Blind A/B WAV Generator (Aura-Cine-Next9-Correction-Voix-IA):
 *  - Exact 100 ms Hann-windowed 6-band spectral comparison (120-250, 250-500, 1.5-3k, 3-4.5k, 4.5-8k, 8-14k Hz)
 *  - Exact latency compensation (512 samples v66, 584 samples Next @ 48 kHz)
 *  - Before (voiceNaturalSpk=false) vs After (voiceNaturalSpk=true) against v66
 *  - Separate Mid & Side deltas, BOTH fixed-gain (abMatch=false) AND A/B matched (abMatch=true)
 *  - Real human dialogue (Standard_1, Standard_2 @ -22.4 LUFS & native), synthetic baritone & thin/whisper,
 *    real human singing (Standard_3), real wide mix (Personnalis__2), and 8-signal non-voice torture battery
 *  - Strict bit-identity verification for v66, current, custom, and headphones (0.00e+0)
 *  - Optional --export-wav generating out/Aura-Voix-Blind-AB-Test.wav (-22.0 LUFS fixed scalar gain, zero extra compression)
 *
 * Usage:
 *   node scripts/bench-voice-audit.mjs [--assert] [--export-wav]
 */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { execFileSync } from "node:child_process";

const ROOT = process.cwd();
const ASSERT = process.argv.includes("--assert");
const EXPORT_WAV = process.argv.includes("--export-wav");

const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

function getWorkletSource() {
  const full = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  const wStart = full.indexOf("var WORKLET = `");
  const clsStart = full.indexOf("class TraverseeImmersionWorklet");
  const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
  const regEnd = full.indexOf(regStr);
  const rawPrefix = full.slice(wStart + "var WORKLET = `".length, clsStart);
  const scopeIdx = rawPrefix.indexOf("// === TRAVERSEE_IMMERSION_SCOPE ===");
  return (scopeIdx >= 0 ? rawPrefix.slice(scopeIdx) + "\n" : "") + full.slice(clsStart, regEnd + regStr.length);
}

function compileWorklet(src, fsRate = 48000) {
  let Cls = null;
  const wrapped = `(function(sampleRate, AudioWorkletProcessor, registerProcessor, Math, Float32Array, Float64Array, Int32Array, Uint32Array, Int8Array, Uint16Array, Array, Object, Number, isFinite, isNaN, console){\n${src}\n})`;
  const fn = vm.runInNewContext(wrapped, {});
  class BaseProc {
    constructor() {
      this.port = { onmessage: null, postMessage: () => {} };
    }
  }
  fn(
    fsRate, BaseProc, (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int32Array, Uint32Array, Int8Array, Uint16Array,
    Array, Object, Number, isFinite, isNaN, console
  );
  return Cls;
}

function mkRng(seed = 1337) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function analyzeEbu(L, R, fs = 48000) {
  const N = L.length;
  const K1 = Math.tan((Math.PI * 1681.974450955533) / fs);
  const Vh = 1.584864701130855, Vb = Math.pow(Vh, 0.4996667741545416), Q1 = 0.7071752369554196;
  const d1 = 1 + K1 / Q1 + K1 * K1;
  const b10 = (Vh + (Vb * K1) / Q1 + K1 * K1) / d1, b11 = (2 * (K1 * K1 - Vh)) / d1, b12 = (Vh - (Vb * K1) / Q1 + K1 * K1) / d1;
  const a11 = (2 * (K1 * K1 - 1)) / d1, a12 = (1 - K1 / Q1 + K1 * K1) / d1;
  const K2 = Math.tan((Math.PI * 38.13547087602444) / fs), Q2 = 0.5003270373238773;
  const d2 = 1 + K2 / Q2 + K2 * K2;
  const b20 = 1 / d2, b21 = -2 / d2, b22 = 1 / d2, a21 = (2 * (K2 * K2 - 1)) / d2, a22 = (1 - K2 / Q2 + K2 * K2) / d2;

  const kPwr = new Float64Array(N);
  let x1L = 0, x2L = 0, y1L = 0, y2L = 0, u1L = 0, u2L = 0, v1L = 0, v2L = 0;
  let x1R = 0, x2R = 0, y1R = 0, y2R = 0, u1R = 0, u2R = 0, v1R = 0, v2R = 0;
  let midSq = 0, sideSq = 0, tpMax = 1e-9;
  const mkK = (u) => {
    const c = new Float64Array(8); let s = 0;
    for (let j = 0; j < 8; j++) { const d = (3 + u) - j; const sc = Math.abs(d) < 1e-12 ? 1 : Math.sin(Math.PI * d) / (Math.PI * d); c[j] = sc * (0.5 + 0.5 * Math.cos((Math.PI * d) / 4)); s += c[j]; }
    for (let j = 0; j < 8; j++) c[j] /= s; return c;
  };
  const c25 = mkK(0.25), c50 = mkK(0.5), c75 = mkK(0.75);
  for (let i = 0; i < N; i++) {
    const l = L[i], r = R[i], m = 0.5 * (l + r), s = 0.5 * (l - r);
    midSq += m * m; sideSq += s * s;
    const yl = b10 * l + b11 * x1L + b12 * x2L - a11 * y1L - a12 * y2L;
    x2L = x1L; x1L = l; y2L = y1L; y1L = yl;
    const vl = b20 * yl + b21 * u1L + b22 * u2L - a21 * v1L - a22 * v2L;
    u2L = u1L; u1L = yl; v2L = v1L; v1L = vl;
    const yr = b10 * r + b11 * x1R + b12 * x2R - a11 * y1R - a12 * y2R;
    x2R = x1R; x1R = r; y2R = y1R; y1R = yr;
    const vr = b20 * yr + b21 * u1R + b22 * u2R - a21 * v1R - a22 * v2R;
    u2R = u1R; u1R = yr; v2R = v1R; v1R = vr;
    kPwr[i] = vl * vl + vr * vr;
    const aL = Math.abs(l), aR = Math.abs(r);
    if (aL > tpMax) tpMax = aL; if (aR > tpMax) tpMax = aR;
    if (i >= 7 && (aL > tpMax * 0.62 || aR > tpMax * 0.62 || aL > 0.45 || aR > 0.45)) {
      let p25L = 0, p50L = 0, p75L = 0, p25R = 0, p50R = 0, p75R = 0;
      for (let j = 0; j < 8; j++) {
        const sl = L[i - 7 + j], sr_ = R[i - 7 + j];
        p25L += c25[j] * sl; p50L += c50[j] * sl; p75L += c75[j] * sl;
        p25R += c25[j] * sr_; p50R += c50[j] * sr_; p75R += c75[j] * sr_;
      }
      const pk = Math.max(Math.abs(p25L), Math.abs(p50L), Math.abs(p75L), Math.abs(p25R), Math.abs(p50R), Math.abs(p75R));
      if (pk > tpMax) tpMax = pk;
    }
  }
  const pref = new Float64Array(N + 1);
  for (let i = 0; i < N; i++) pref[i + 1] = pref[i] + kPwr[i];
  const blk400 = Math.round(0.4 * fs), hop100 = Math.round(0.1 * fs), blk3s = Math.round(3.0 * fs);
  const momZ = [];
  for (let s = 0; s + blk400 <= N; s += hop100) {
    const z = (pref[s + blk400] - pref[s]) / blk400;
    if (-0.691 + 10 * Math.log10(z + 1e-18) > -70) momZ.push(z);
  }
  const absMean = momZ.reduce((a, b) => a + b, 0) / Math.max(1, momZ.length);
  const relThresh = -0.691 + 10 * Math.log10(absMean + 1e-18) - 10.0;
  const relZ = momZ.filter((z) => -0.691 + 10 * Math.log10(z + 1e-18) > relThresh);
  const intZ = relZ.reduce((a, b) => a + b, 0) / Math.max(1, relZ.length);
  const lufs = -0.691 + 10 * Math.log10(intZ + 1e-18);
  const stL = [];
  for (let s = 0; s + blk3s <= N; s += hop100) {
    const z = (pref[s + blk3s] - pref[s]) / blk3s;
    const l = -0.691 + 10 * Math.log10(z + 1e-18);
    if (l > -70) stL.push(l);
  }
  const stAbsZ = stL.reduce((a, l) => a + Math.pow(10, (l + 0.691) / 10), 0) / Math.max(1, stL.length);
  const lraRelThresh = -0.691 + 10 * Math.log10(stAbsZ + 1e-18) - 20.0;
  const lraVals = stL.filter((l) => l > lraRelThresh).sort((a, b) => a - b);
  const p10 = lraVals[Math.floor(0.10 * (lraVals.length - 1))] ?? 0;
  const p95 = lraVals[Math.floor(0.95 * (lraVals.length - 1))] ?? 0;
  return {
    lufs, lra: p95 - p10, tpDb: 20 * Math.log10(tpMax),
    sideMidDb: 10 * Math.log10((sideSq + 1e-18) / (midSq + 1e-18)),
  };
}

function buildDialogueScene(opts = {}) {
  const fs = opts.fs || 48000, dur = opts.dur || 10, N = fs * dur;
  const L = new Float32Array(N), R = new Float32Array(N), rng = mkRng(opts.seed || 4242);
  const f0Base = opts.f0 || 122, lowWeight = opts.lowWeight ?? 1.25, amp = opts.amp || 0.22;
  let lpRoomL = 0, lpRoomR = 0, lpAsp = 0, hpAsp = 0, bpSib1 = 0, bpSib2 = 0, prevN = 0;
  const phraseEnds = [];
  for (let p = 0; p * 4.5 + 3.4 < dur; p++) phraseEnds.push([p * 4.5 + 3.15, p * 4.5 + 3.55]);
  for (let i = 0; i < N; i++) {
    const t = i / fs, nL = rng() * 2 - 1, nR = rng() * 2 - 1, nC = rng() * 2 - 1;
    lpRoomL += 0.045 * (nL - lpRoomL); lpRoomR += 0.045 * (nR - lpRoomR);
    const dN = nC - prevN; prevN = nC;
    lpAsp += 0.48 * (dN - lpAsp); hpAsp += 0.22 * (lpAsp - hpAsp);
    const breathNoise = lpAsp - hpAsp;
    const sRes = 0.22 * nC + 1.24 * bpSib1 - 0.80 * bpSib2;
    bpSib2 = bpSib1; bpSib1 = sRes;
    const sibNoise = sRes * 0.18;
    const ph = t % 4.5;
    let v = 0;
    if (ph >= 0.28 && ph < 0.48) v += amp * 0.14 * Math.sin(Math.PI * (ph - 0.28) / 0.20) * breathNoise;
    if (ph >= 0.50 && ph < 3.55) {
      const pIdx = Math.floor(t / 4.5);
      const isWhisperPhrase = opts.whisperSecond && pIdx === 1;
      const lvl = isWhisperPhrase ? amp * 0.34 : amp;
      const f0 = f0Base + 14 * Math.sin(2 * Math.PI * 1.15 * t) - 18 * Math.max(0, (ph - 2.6) / 0.95);
      const inTail = ph >= 3.10;
      const tailFade = inTail ? Math.max(0, 1 - (ph - 3.10) / 0.45) : 1;
      const attack = Math.min(1, (ph - 0.50) / 0.08);
      const syll = Math.pow(Math.max(0, Math.sin(2 * Math.PI * 3.8 * (ph - 0.50))), 0.75);
      const vEnv = lvl * attack * (inTail ? (0.18 + 0.52 * tailFade * tailFade) : (0.18 + 0.82 * syll));
      if (!isWhisperPhrase) {
        const wPh = 2 * Math.PI * f0 * t;
        let vh = 0;
        const maxH = Math.min(36, Math.floor(11000 / Math.max(80, f0)));
        for (let h = 1; h <= maxH; h++) {
          const fh = f0 * h;
          const w = (0.14 / Math.pow(h, 0.78)) * (fh < 260 ? lowWeight : 1) +
            0.45 * lowWeight * Math.exp(-0.5 * Math.pow((fh - 180) / 75, 2)) +
            0.52 * Math.exp(-0.5 * Math.pow((fh - 520) / 170, 2)) +
            0.44 * Math.exp(-0.5 * Math.pow((fh - 1650) / 340, 2)) +
            0.32 * Math.exp(-0.5 * Math.pow((fh - 2850) / 480, 2)) +
            0.16 * Math.exp(-0.5 * Math.pow((fh - 4100) / 650, 2)) +
            0.07 * Math.exp(-0.5 * Math.pow((fh - 6200) / 1400, 2));
          vh += w * Math.sin(h * wPh + 0.41 * h * h);
        }
        v += vEnv * vh * 0.24;
      }
      v += lvl * (isWhisperPhrase ? 0.58 : (inTail ? 0.30 * tailFade : 0.14)) * (0.35 + 0.65 * syll) * breathNoise;
      for (const sPos of [1.25, 2.30, 3.22]) {
        const sd = ph - sPos;
        if (sd >= 0 && sd < 0.085) v += lvl * (sPos > 3.0 ? 0.32 : 0.65) * Math.sin(Math.PI * sd / 0.085) * sibNoise;
      }
    }
    L[i] = Math.max(-0.98, Math.min(0.98, 0.014 * lpRoomL + v));
    R[i] = Math.max(-0.98, Math.min(0.98, 0.014 * lpRoomR + v));
  }
  return { L, R, fs, phraseEnds, name: opts.name || "dialogue" };
}

function loadM4a(relPath, durSec = 12, targetLufs = null, label = null) {
  const fullPath = path.join(ROOT, relPath);
  if (!fs.existsSync(fullPath)) return null;
  try {
    const pcm = execFileSync("ffmpeg", [
      "-v", "error", "-i", fullPath, "-t", String(durSec),
      "-ar", "48000", "-ac", "2", "-f", "f32le", "pipe:1",
    ], { maxBuffer: 80 * 1024 * 1024 });
    const f32 = new Float32Array(pcm.buffer, pcm.byteOffset, pcm.byteLength / 4);
    const N = f32.length >> 1;
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) { L[i] = f32[2 * i]; R[i] = f32[2 * i + 1]; }
    if (targetLufs !== null) {
      const cur = analyzeEbu(L, R, 48000).lufs;
      const g = Math.pow(10, (targetLufs - cur) / 20);
      for (let i = 0; i < N; i++) {
        L[i] = Math.max(-0.98, Math.min(0.98, L[i] * g));
        R[i] = Math.max(-0.98, Math.min(0.98, R[i] * g));
      }
    }
    return { L, R, fs: 48000, phraseEnds: [], name: label || path.basename(relPath) };
  } catch {
    return null;
  }
}

function loadRealWav(relPath, startSec, durSec) {
  const filePath = path.join(ROOT, relPath);
  if (!fs.existsSync(filePath)) return null;
  const buf = fs.readFileSync(filePath);
  let off = 12, fmt = null, dataOff = 0, dataLen = 0;
  while (off + 8 <= buf.length) {
    const id = buf.toString("ascii", off, off + 4), sz = buf.readUInt32LE(off + 4);
    if (id === "fmt ") fmt = { ch: buf.readUInt16LE(off + 10), sr: buf.readUInt32LE(off + 12), bits: buf.readUInt16LE(off + 22) };
    else if (id === "data") { dataOff = off + 8; dataLen = sz; }
    off += 8 + sz + (sz & 1);
  }
  const stride = (fmt.bits / 8) * fmt.ch, totalFrames = Math.floor(dataLen / stride);
  const s0 = Math.min(totalFrames, Math.floor(startSec * fmt.sr)), cnt = Math.min(totalFrames - s0, Math.floor(durSec * fmt.sr));
  const L = new Float32Array(cnt), R = new Float32Array(cnt);
  for (let i = 0; i < cnt; i++) {
    const p = dataOff + (s0 + i) * stride;
    L[i] = fmt.bits === 16 ? buf.readInt16LE(p) / 32768 : buf.readFloatLE(p);
    R[i] = fmt.ch > 1 ? (fmt.bits === 16 ? buf.readInt16LE(p + 2) / 32768 : buf.readFloatLE(p + 4)) : L[i];
  }
  return { L, R, fs: fmt.sr, phraseEnds: [], name: path.basename(relPath) };
}

function runEngine(WorkletClass, L, R, mode, opts = {}) {
  const proc = new WorkletClass();
  const abMatch = opts.abMatch !== undefined ? opts.abMatch : true;
  const speakerMode = opts.speakerMode !== undefined ? opts.speakerMode : 1;
  const voiceBody = opts.voiceBody !== undefined ? opts.voiceBody : 1;
  const sighDetail = opts.sighDetail !== undefined ? opts.sighDetail : 1;
  const voiceNaturalSpk = opts.voiceNaturalSpk !== undefined ? opts.voiceNaturalSpk : true;
  proc.port.onmessage({
    data: {
      dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch, voiceNaturalSpk,
      cal: { mode, voiceBody, sighDetail, planeSep: 1, ambClarity: 1, subImpact: 1 },
    },
  });
  const params = {
    immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]),
    bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]),
    subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([speakerMode]),
    dolby20: new Float32Array([speakerMode ? 1 : 0]), volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  const N = L.length, outL = new Float32Array(N), outR = new Float32Array(N), nBlks = Math.floor(N / 128);
  const dlgBlk = new Float32Array(nBlks), sibBlk = new Float32Array(nBlks), harshBlk = new Float32Array(nBlks);
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  for (let b = 0; b < nBlks; b++) {
    const i = b * 128;
    iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
    proc.process([[iL, iR]], [[oL, oR]], params);
    outL.set(oL, i); outR.set(oR, i);
    dlgBlk[b] = proc.dlgConf; sibBlk[b] = proc.cSibCut; harshBlk[b] = proc.cHarshCut;
  }
  return { outL, outR, dlgBlk, sibBlk, harshBlk };
}

const FFT_N = 8192;
const BR = new Uint16Array(FFT_N), COS = new Float64Array(FFT_N >> 1), SIN = new Float64Array(FFT_N >> 1);
{
  let bits = 0; while ((1 << bits) < FFT_N) bits++;
  for (let j = 0; j < FFT_N; j++) { let x = j, y = 0; for (let b = 0; b < bits; b++) { y = (y << 1) | (x & 1); x >>= 1; } BR[j] = y; }
  for (let j = 0; j < (FFT_N >> 1); j++) { COS[j] = Math.cos(2 * Math.PI * j / FFT_N); SIN[j] = Math.sin(2 * Math.PI * j / FFT_N); }
}
function fftReal(re, im) {
  for (let i = 0; i < FFT_N; i++) { const j = BR[i]; if (j > i) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  for (let size = 2, step = FFT_N >> 1; size <= FFT_N; size <<= 1, step >>= 1) {
    const half = size >> 1;
    for (let s0 = 0; s0 < FFT_N; s0 += size) {
      for (let k = 0, tw = 0; k < half; k++, tw += step) {
        const a = s0 + k, b = a + half, wr = COS[tw], wi = -SIN[tw];
        const xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
      }
    }
  }
}

const BANDS = [
  ["120-250", 120, 250], ["250-500", 250, 500], ["1.5-3k", 1500, 3000],
  ["3-4.5k", 3000, 4500], ["4.5-8k", 4500, 8000], ["8-14k", 8000, 14000],
];

function compare6Bands(src, rV66, rNext, eqGainNext = 1.0, latV66 = 512, latNext = 584) {
  const fs = src.fs || 48000, winLen = Math.round(0.100 * fs), hop = Math.round(0.050 * fs);
  const hann = new Float64Array(winLen); let winSq = 0;
  for (let i = 0; i < winLen; i++) { hann[i] = 0.5 * (1 - Math.cos(2 * Math.PI * i / (winLen - 1))); winSq += hann[i] * hann[i]; }
  const binHz = fs / FFT_N, re = new Float64Array(FFT_N), im = new Float64Array(FFT_N), norm = 2 / (FFT_N * winSq);
  const bandE = (L, R, off, scale, isSide) => {
    re.fill(0); im.fill(0);
    for (let i = 0; i < winLen; i++) {
      const idx = off + i;
      const v = idx < L.length ? (isSide ? 0.5 * (L[idx] - R[idx]) : 0.5 * (L[idx] + R[idx])) * scale : 0;
      re[i] = v * hann[i];
    }
    fftReal(re, im);
    const out = new Float64Array(BANDS.length); let voiceBandE = 0;
    for (let k = 1; k < (FFT_N >> 1); k++) {
      const f = k * binHz, p = (re[k] * re[k] + im[k] * im[k]) * norm;
      if (f >= 120 && f <= 4500) voiceBandE += p;
      for (let b = 0; b < BANDS.length; b++) if (f >= BANDS[b][1] && f < BANDS[b][2]) out[b] += p;
    }
    return { out, voiceBandE };
  };
  const sumV66M = new Float64Array(6), sumNextM = new Float64Array(6), sumV66S = new Float64Array(6), sumNextS = new Float64Array(6);
  const endV66M = new Float64Array(6), endNextM = new Float64Array(6);
  let nVoiceWin = 0, nEndWin = 0;
  const maxStart = src.L.length - winLen - Math.max(latV66, latNext);
  for (let s = Math.round(0.4 * fs); s <= maxStart; s += hop) {
    const tMid = (s + winLen * 0.5) / fs;
    const srcM = bandE(src.L, src.R, s, 1, false), srcS = bandE(src.L, src.R, s, 1, true);
    const midDb = 10 * Math.log10(srcM.voiceBandE + 1e-18);
    const smDb = 10 * Math.log10((srcS.voiceBandE + 1e-18) / (srcM.voiceBandE + 1e-18));
    const bV = Math.min(rV66.dlgBlk.length - 1, Math.floor((s + latV66 + winLen * 0.5) / 128));
    const bN = Math.min(rNext.dlgBlk.length - 1, Math.floor((s + latNext + winLen * 0.5) / 128));
    if (midDb > -43 && smDb < -10 && rV66.dlgBlk[bV] > 0.5 && rNext.dlgBlk[bN] > 0.5) {
      const vM = bandE(rV66.outL, rV66.outR, s + latV66, 1, false), nM = bandE(rNext.outL, rNext.outR, s + latNext, eqGainNext, false);
      const vS = bandE(rV66.outL, rV66.outR, s + latV66, 1, true), nS = bandE(rNext.outL, rNext.outR, s + latNext, eqGainNext, true);
      for (let b = 0; b < 6; b++) { sumV66M[b] += vM.out[b]; sumNextM[b] += nM.out[b]; sumV66S[b] += vS.out[b]; sumNextS[b] += nS.out[b]; }
      nVoiceWin++;
    }
    if ((src.phraseEnds || []).some(([a, b]) => tMid >= a && tMid <= b) && midDb > -52) {
      const vM = bandE(rV66.outL, rV66.outR, s + latV66, 1, false), nM = bandE(rNext.outL, rNext.outR, s + latNext, eqGainNext, false);
      for (let b = 0; b < 6; b++) { endV66M[b] += vM.out[b]; endNextM[b] += nM.out[b]; }
      nEndWin++;
    }
  }
  const midDelta = {}, sideDelta = {}, endDelta = {};
  for (let b = 0; b < 6; b++) {
    const k = BANDS[b][0];
    midDelta[k] = +(10 * Math.log10((sumNextM[b] + 1e-18) / (sumV66M[b] + 1e-18))).toFixed(2);
    sideDelta[k] = +(10 * Math.log10((sumNextS[b] + 1e-18) / (sumV66S[b] + 1e-18))).toFixed(2);
    endDelta[k] = +(10 * Math.log10((endNextM[b] + 1e-18) / (endV66M[b] + 1e-18))).toFixed(2);
  }
  return { nVoiceWin, nEndWin, midDelta, sideDelta, endDelta };
}

function fmtBands(obj) {
  return BANDS.map(([k]) => `${k}:${obj[k] >= 0 ? "+" : ""}${obj[k].toFixed(2)}`).join(" | ");
}

function writeStereoWav16(filePath, L, R, sampleRate = 48000) {
  const N = L.length, dataSize = N * 4;
  const buf = Buffer.alloc(44 + dataSize);
  buf.write("RIFF", 0, 4, "ascii");
  buf.writeUInt32LE(36 + dataSize, 4);
  buf.write("WAVE", 8, 4, "ascii");
  buf.write("fmt ", 12, 4, "ascii");
  buf.writeUInt32LE(16, 16);
  buf.writeUInt16LE(1, 20);
  buf.writeUInt16LE(2, 22);
  buf.writeUInt32LE(sampleRate, 24);
  buf.writeUInt32LE(sampleRate * 4, 28);
  buf.writeUInt16LE(4, 32);
  buf.writeUInt16LE(16, 34);
  buf.write("data", 36, 4, "ascii");
  buf.writeUInt32LE(dataSize, 40);
  let off = 44;
  for (let i = 0; i < N; i++) {
    const l = Math.max(-1, Math.min(1, L[i]));
    const r = Math.max(-1, Math.min(1, R[i]));
    buf.writeInt16LE(Math.round(l * 32767), off);
    buf.writeInt16LE(Math.round(r * 32767), off + 2);
    off += 4;
  }
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  fs.writeFileSync(filePath, buf);
}

function buildTortureSignals(fs = 48000) {
  const dur = 2.5, N = fs * dur;
  const mk = (name, fn) => {
    const rng = mkRng(808), L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) { const [l, r] = fn(i / fs, rng); L[i] = l; R[i] = r; }
    return { name, L, R, fs };
  };
  let rLpL = 0, rLpR = 0, cPrev = 0;
  return [
    mk("Centered_Cello", (t) => { const s = 0.16 * (0.7 + 0.3 * Math.sin(0.9 * t)) * (Math.sin(2 * Math.PI * 130.8 * t) + 0.65 * Math.sin(2 * Math.PI * 261.6 * t) + 0.35 * Math.sin(2 * Math.PI * 392.4 * t) + 0.18 * Math.sin(2 * Math.PI * 523.2 * t)); return [s, s]; }),
    mk("Contrabass_55Hz", (t) => { const s = 0.22 * Math.sin(2 * Math.PI * 55 * t) * Math.min(1, t / 0.25); return [s, s]; }),
    mk("Singing_Vibrato", (t) => { const f0 = 262 * (1 + 0.015 * Math.sin(2 * Math.PI * 5.6 * t)); let v = 0; for (let h = 1; h <= 12; h++) v += (0.20 / Math.sqrt(h)) * Math.sin(2 * Math.PI * f0 * h * t); return [0.18 * v, 0.18 * v]; }),
    mk("Rain_Wide", (_t, rng) => { const wL = rng() * 2 - 1, wR = rng() * 2 - 1; rLpL += 0.25 * (wL - rLpL); rLpR += 0.25 * (wR - rLpR); return [0.09 * (wL - 0.5 * rLpL), 0.09 * (wR - 0.5 * rLpR)]; }),
    mk("Cymbal_Shimmer", (t, rng) => { const c = t % 1.2, env = c < 0.7 ? Math.exp(-c / 0.25) : 0, w = rng() * 2 - 1, hp = w - cPrev; cPrev = w; const s = 0.16 * env * (hp * 0.5 + 0.3 * Math.sin(2 * Math.PI * 6350 * t) + 0.2 * Math.sin(2 * Math.PI * 8420 * t)); return [s, s * 0.9]; }),
    mk("Engine_70Hz", (t) => { const s = 0.20 * (Math.sin(2 * Math.PI * 70 * t) + 0.4 * Math.sin(2 * Math.PI * 140 * t)); return [s, s]; }),
    mk("Room_Tone_Quiet", (_t, rng) => [0.008 * (rng() * 2 - 1), 0.008 * (rng() * 2 - 1)]),
    mk("Explosion_burst", (t, rng) => { const c = t - 0.8, v = (c >= 0 && c < 0.9) ? (0.42 * Math.exp(-c / 0.22) * Math.sin(2 * Math.PI * 42 * c) + 0.22 * Math.exp(-c / 0.08) * (rng() * 2 - 1)) : 0; return [v, v]; }),
  ];
}

const WorkletCls = compileWorklet(getWorkletSource(), 48000);
const scenes = [];
const s1_22 = loadM4a("public/assets/aistudio/Standard_1_1e3e2734.m4a", 12, -22.4, "Real_Dialogue_1@-22.4");
const s2_22 = loadM4a("public/assets/aistudio/Standard_2_1fbcd076.m4a", 12, -22.4, "Real_Dialogue_2@-22.4");
const s1_nat = loadM4a("public/assets/aistudio/Standard_1_1e3e2734.m4a", 12, null, "Real_Dialogue_1@quiet");
if (s1_22) scenes.push(s1_22);
if (s2_22) scenes.push(s2_22);
if (s1_nat) scenes.push(s1_nat);
scenes.push(buildDialogueScene({ name: "V1_Baritone_Rich", f0: 118, lowWeight: 1.45, amp: 0.24, seed: 101 }));
scenes.push(buildDialogueScene({ name: "V2_Thin_Bright_Whisper", f0: 218, lowWeight: 0.42, amp: 0.16, whisperSecond: true, seed: 202 }));

console.log("=== AURA CINE NEXT — VOICE REFINEMENT BEFORE vs AFTER AUDIT (100ms HANN, MID/SIDE, FIXED & A/B) ===");
const fails = [];
const chk = (ok, msg) => { if (!ok) fails.push(msg); };

for (const sc of scenes) {
  const rV66Ab = runEngine(WorkletCls, sc.L, sc.R, "v66", { abMatch: true });
  const rBaseAb = runEngine(WorkletCls, sc.L, sc.R, "next", { abMatch: true, voiceNaturalSpk: false });
  const rNewAb = runEngine(WorkletCls, sc.L, sc.R, "next", { abMatch: true, voiceNaturalSpk: true });
  const rV66Fix = runEngine(WorkletCls, sc.L, sc.R, "v66", { abMatch: false });
  const rBaseFix = runEngine(WorkletCls, sc.L, sc.R, "next", { abMatch: false, voiceNaturalSpk: false });
  const rNewFix = runEngine(WorkletCls, sc.L, sc.R, "next", { abMatch: false, voiceNaturalSpk: true });

  const mV66 = analyzeEbu(rV66Ab.outL, rV66Ab.outR, sc.fs);
  const mBase = analyzeEbu(rBaseAb.outL, rBaseAb.outR, sc.fs);
  const mNew = analyzeEbu(rNewAb.outL, rNewAb.outR, sc.fs);
  const mNewFix = analyzeEbu(rNewFix.outL, rNewFix.outR, sc.fs);

  const cBaseAb = compare6Bands(sc, rV66Ab, rBaseAb, Math.pow(10, (mV66.lufs - mBase.lufs) / 20));
  const cNewAb = compare6Bands(sc, rV66Ab, rNewAb, Math.pow(10, (mV66.lufs - mNew.lufs) / 20));
  const cBaseFix = compare6Bands(sc, rV66Fix, rBaseFix, 1.0);
  const cNewFix = compare6Bands(sc, rV66Fix, rNewFix, 1.0);

  console.log(`\n[${sc.name}] (wins=${cNewAb.nVoiceWin}, TP=${mNew.tpDb.toFixed(2)} / noAB=${mNewFix.tpDb.toFixed(2)} dBTP, LRA v66=${mV66.lra.toFixed(2)} base=${mBase.lra.toFixed(2)} new=${mNew.lra.toFixed(2)})`);
  console.log(`  BEFORE A/B Mid  : ${fmtBands(cBaseAb.midDelta)} (ab=${(mBase.lufs - mV66.lufs).toFixed(2)} LU)`);
  console.log(`  AFTER  A/B Mid  : ${fmtBands(cNewAb.midDelta)} (ab=${(mNew.lufs - mV66.lufs).toFixed(2)} LU)`);
  console.log(`  BEFORE Fix Mid  : ${fmtBands(cBaseFix.midDelta)}`);
  console.log(`  AFTER  Fix Mid  : ${fmtBands(cNewFix.midDelta)}`);
  console.log(`  BEFORE A/B Side : ${fmtBands(cBaseAb.sideDelta)}`);
  console.log(`  AFTER  A/B Side : ${fmtBands(cNewAb.sideDelta)}`);
  if (cNewAb.nEndWin > 0) {
    console.log(`  BEFORE End Mid  : ${fmtBands(cBaseAb.endDelta)}`);
    console.log(`  AFTER  End Mid  : ${fmtBands(cNewAb.endDelta)}`);
  }

  chk(mNew.tpDb <= -1.0 && mNewFix.tpDb <= -1.0, `${sc.name}: TruePeak exceeded -1.0 dBTP`);
  chk(cNewAb.midDelta["4.5-8k"] > cBaseAb.midDelta["4.5-8k"] + 0.4, `${sc.name}: 4.5-8k did not improve >= 0.4 dB`);
  chk(Math.abs(cNewAb.midDelta["250-500"] - cBaseAb.midDelta["250-500"]) <= 0.35, `${sc.name}: 250-500 timbre drifted > 0.35 dB`);
}

console.log("\n=== SECTION 4 : NON-VOICE, SINGING & WIDE-MIX TORTURE BATTERY (Next HP vs Custom HP, fixed-gain noAB) ===");
const tortures = buildTortureSignals(48000);
const s3Sing = loadM4a("public/assets/aistudio/Standard_3_b88a332f.m4a", 8, null, "Real_Singing_3");
const wav2Wide = loadRealWav("public/assets/aistudio/Personnalis__2_c831cf42.wav", 20, 8);
if (s3Sing) tortures.push(s3Sing);
if (wav2Wide) tortures.push(wav2Wide);

for (const tc of tortures) {
  const rNext = runEngine(WorkletCls, tc.L, tc.R, "next", { abMatch: false, voiceNaturalSpk: true });
  const rCust = runEngine(WorkletCls, tc.L, tc.R, "custom", { abMatch: false, voiceNaturalSpk: true });
  const mN = analyzeEbu(rNext.outL, rNext.outR, tc.fs);
  const mC = analyzeEbu(rCust.outL, rCust.outR, tc.fs);
  let maxDiff = 0;
  for (let i = 0; i < rNext.outL.length; i++) {
    const d = Math.max(Math.abs(rNext.outL[i] - rCust.outL[i]), Math.abs(rNext.outR[i] - rCust.outR[i]));
    if (d > maxDiff) maxDiff = d;
  }
  const dLufs = +(mN.lufs - mC.lufs).toFixed(4);
  const dSm = +(mN.sideMidDb - mC.sideMidDb).toFixed(4);
  console.log(`  ${tc.name.padEnd(28)} dLUFS=${(dLufs >= 0 ? "+" : "") + dLufs.toFixed(4)} LU | dS/M=${(dSm >= 0 ? "+" : "") + dSm.toFixed(4)} dB | maxDiff=${maxDiff.toExponential(2)} | TP=${mN.tpDb.toFixed(2)}`);
  chk(Math.abs(dLufs) < 0.06, `${tc.name}: non-voice drift |dLUFS|=${Math.abs(dLufs)} >= 0.06 LU`);
  chk(Math.abs(dSm) < 0.08, `${tc.name}: non-voice drift |dS/M|=${Math.abs(dSm)} >= 0.08 dB`);
}

console.log("\n=== STRICT BIT-IDENTITY ISOLATION (0.00e+0) & SWITCH SMOOTHNESS ===");
{
  const sc = scenes[0];
  const diffMax = (a, b) => {
    let mx = 0;
    for (let i = 0; i < a.outL.length; i++) {
      const d = Math.max(Math.abs(a.outL[i] - b.outL[i]), Math.abs(a.outR[i] - b.outR[i]));
      if (d > mx) mx = d;
    }
    return mx;
  };
  const dV66 = diffMax(runEngine(WorkletCls, sc.L, sc.R, "v66", { abMatch: false, voiceNaturalSpk: true }), runEngine(WorkletCls, sc.L, sc.R, "v66", { abMatch: false, voiceNaturalSpk: false }));
  const dCur = diffMax(runEngine(WorkletCls, sc.L, sc.R, "current", { abMatch: false, voiceNaturalSpk: true }), runEngine(WorkletCls, sc.L, sc.R, "current", { abMatch: false, voiceNaturalSpk: false }));
  const dCus = diffMax(runEngine(WorkletCls, sc.L, sc.R, "custom", { abMatch: false, voiceNaturalSpk: true, voiceBody: 1.5, sighDetail: 1.4 }), runEngine(WorkletCls, sc.L, sc.R, "custom", { abMatch: false, voiceNaturalSpk: false, voiceBody: 1.5, sighDetail: 1.4 }));
  const dHp = diffMax(runEngine(WorkletCls, sc.L, sc.R, "next", { speakerMode: 0, abMatch: false, voiceNaturalSpk: true }), runEngine(WorkletCls, sc.L, sc.R, "custom", { speakerMode: 0, abMatch: false, voiceNaturalSpk: false }));

  // Switch smoothness: next <-> custom & spk <-> hp
  const swProc = new WorkletCls();
  swProc.port.onmessage({ data: { dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch: false, cal: { mode: "next" } } });
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  let maxSwStep = 0, prevL = 0, prevR = 0, nonFinite = 0;
  for (let i = 0; i + 128 <= 48000 * 3; i += 128) {
    if (i === 48000) swProc.port.onmessage({ data: { cal: { mode: "custom" } } });
    if (i === 96000) swProc.port.onmessage({ data: { cal: { mode: "next" } } });
    const spk = (i >= 72000 && i < 120000) ? 0 : 1;
    const p = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([spk]), dolby20: new Float32Array([spk]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
    iL.set(sc.L.subarray(i, i + 128)); iR.set(sc.R.subarray(i, i + 128));
    swProc.process([[iL, iR]], [[oL, oR]], p);
    const near = Math.abs(i - 48000) < 512 || Math.abs(i - 72000) < 512 || Math.abs(i - 96000) < 512 || Math.abs(i - 120000) < 512;
    for (let k = 0; k < 128; k++) {
      if (!Number.isFinite(oL[k]) || !Number.isFinite(oR[k])) nonFinite++;
      if (near && i + k > 0) { const st = Math.max(Math.abs(oL[k] - prevL), Math.abs(oR[k] - prevR)); if (st > maxSwStep) maxSwStep = st; }
      prevL = oL[k]; prevR = oR[k];
    }
  }
  console.log(`  v66=${dV66.toExponential(2)} | current=${dCur.toExponential(2)} | custom=${dCus.toExponential(2)} | Next-HP(headphones)=${dHp.toExponential(2)} | Switch nonFinite=${nonFinite} maxStep=${maxSwStep.toFixed(4)}`);
  chk(dV66 === 0, `v66 changed (${dV66})`);
  chk(dCur === 0, `current changed (${dCur})`);
  chk(dCus === 0, `custom changed (${dCus})`);
  chk(dHp === 0, `Headphones Next changed (${dHp})`);
  chk(nonFinite === 0 && maxSwStep < 0.25, `Mode/output switch click (${maxSwStep})`);
}

if (EXPORT_WAV && s1_22 && s2_22) {
  console.log("\n=== GENERATING LEVEL-MATCHED (-22.0 LUFS, FIXED SCALAR GAIN) BLIND LISTENING WAV ===");
  const fs = 48000, gapN = fs * 1, targetLufs = -22.0;
  // Blind order per phrase: Phrase 1 (Standard_1, 3.0s..9.5s) -> [B: Next base, A: v66, C: Next corrigee]
  //                         Phrase 2 (Standard_2, 2.0s..8.5s) -> [C: Next corrigee, B: Next base, A: v66]
  const renderNorm = (src, startS, endS, mode, vns, lat) => {
    const r = runEngine(WorkletCls, src.L, src.R, mode, { abMatch: false, voiceNaturalSpk: vns });
    const i0 = Math.round(startS * fs) + lat, len = Math.round((endS - startS) * fs);
    const L = r.outL.slice(i0, i0 + len), R = r.outR.slice(i0, i0 + len);
    const fade = Math.round(0.025 * fs);
    for (let i = 0; i < fade; i++) { const g = i / fade; L[i] *= g; R[i] *= g; L[len - 1 - i] *= g; R[len - 1 - i] *= g; }
    const pre = analyzeEbu(L, R, fs);
    const scalar = Math.pow(10, (targetLufs - pre.lufs) / 20);
    for (let i = 0; i < len; i++) { L[i] *= scalar; R[i] *= scalar; }
    const post = analyzeEbu(L, R, fs);
    return { L, R, pre, post, gainDb: 20 * Math.log10(scalar) };
  };
  const clips = [
    { slot: "Extrait 1 - Version 1", key: "Next (base)",     ...renderNorm(s1_22, 3.0, 9.5, "next", false, 584) },
    { slot: "Extrait 1 - Version 2", key: "v66 Pur",         ...renderNorm(s1_22, 3.0, 9.5, "v66",  false, 512) },
    { slot: "Extrait 1 - Version 3", key: "Next (corrigee)", ...renderNorm(s1_22, 3.0, 9.5, "next", true,  584) },
    { slot: "Extrait 2 - Version 1", key: "Next (corrigee)", ...renderNorm(s2_22, 2.0, 8.5, "next", true,  584) },
    { slot: "Extrait 2 - Version 2", key: "Next (base)",     ...renderNorm(s2_22, 2.0, 8.5, "next", false, 584) },
    { slot: "Extrait 2 - Version 3", key: "v66 Pur",         ...renderNorm(s2_22, 2.0, 8.5, "v66",  false, 512) },
  ];
  const totalN = clips.reduce((s, c) => s + c.L.length + gapN, gapN);
  const outL = new Float32Array(totalN), outR = new Float32Array(totalN);
  let pos = gapN;
  const manifest = [];
  for (const c of clips) {
    const t0 = pos / fs, t1 = (pos + c.L.length) / fs;
    outL.set(c.L, pos); outR.set(c.R, pos);
    manifest.push({ slot: c.slot, key: c.key, t0, t1, preLufs: c.pre.lufs, postLufs: c.post.lufs, tpDb: c.post.tpDb, gainDb: c.gainDb });
    pos += c.L.length + gapN;
  }
  const outPath = path.join(ROOT, "out/Aura-Voix-Blind-AB-Test.wav");
  writeStereoWav16(outPath, outL, outR, fs);
  console.log(`  Wrote: out/Aura-Voix-Blind-AB-Test.wav (${(totalN / fs).toFixed(1)}s, 48 kHz 16-bit PCM stereo)`);
  for (const m of manifest) {
    console.log(`  ${m.t0.toFixed(1)}s - ${m.t1.toFixed(1)}s | ${m.slot.padEnd(22)} | pre=${m.preLufs.toFixed(2)} -> post=${m.postLufs.toFixed(2)} LUFS (gain=${m.gainDb >= 0 ? "+" : ""}${m.gainDb.toFixed(2)} dB, TP=${m.tpDb.toFixed(2)} dBTP) | KEY=${m.key}`);
  }
}

if (ASSERT) {
  if (fails.length) {
    console.error("\n[VOICE AUDIT ASSERTIONS FAILED]:");
    for (const f of fails) console.error("  - " + f);
    process.exit(1);
  }
  console.log("\nAll Voice Audit assertions PASSED.");
}
